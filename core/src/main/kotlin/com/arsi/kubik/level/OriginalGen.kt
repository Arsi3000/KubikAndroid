package com.arsi.kubik.level

import kotlin.math.floor

/**
 * Генератор уровней оригинала — порт `generateLevelObjects()`, `levelProfile()` и
 * `levelRng()` из `12-levels.js:47-180`.
 *
 * Это **не** тот генератор, что был в порте раньше ([generateLevelData], порт `11-levelgen`).
 * Тот делал короткую демо-трассу из шипов и блоков. Настоящие четыре уровня игры строятся
 * здесь: полки с ярусами, ковры шипов, шестерни, пилы, враги, стрелочные блоки, орбы,
 * порталы смены режима, реликвия и монеты.
 *
 * ## Что здесь важно не «улучшить»
 *
 * 1. **Порядок вызовов `rnd()` — это и есть уровень.** Любая перестановка (например,
 *    посчитать `width` до `h`) сдвигает всю последовательность и даёт другую трассу.
 *    Поэтому код повторяет оригинал строка в строку, включая порядок аргументов.
 * 2. **Округление бита до сотых** (`+beat.toFixed(2)`) — часть формата, а не косметика:
 *    по этим числам сверяется эталон и режется сетка в редакторе.
 * 3. **Уровень `ЛЕС` (idx 1) — особый**: восемь дополнительных `spike_small` (только вне
 *    занятых мест), затем растяжение всех битов на 1.35, затем сдвиг первой полки и
 *    разведение двух шипов у второй. Эти шаги идут именно в таком порядке —
 *    иначе растяжение сдвинет пороги проверки «занято/не занято».
 * 4. **`Math.round` в JS** округляет .5 вверх — здесь [jsRound], а не [Math.round].
 */
object OriginalGen {

    /** Профиль сложности — `levelProfile()` (`12-levels.js:57-63`). */
    data class Profile(
        val beats: Int,
        val spikeGap: Double,
        val platEvery: Double,
        val hazards: Double,
        val highChance: Double,
        val seed: Long,
    )

    fun profile(idx: Int): Profile = when (idx) {
        0 -> Profile(beats = 150, spikeGap = 5.5, platEvery = 1.285, hazards = 0.55, highChance = 0.35, seed = 1301)
        1 -> Profile(beats = 178, spikeGap = 4.2, platEvery = 1.5, hazards = 0.75, highChance = 0.5, seed = 2207)
        2 -> Profile(beats = 175, spikeGap = 3.3, platEvery = 1.28, hazards = 0.95, highChance = 0.6, seed = 3313)
        else -> Profile(beats = 185, spikeGap = 3.0, platEvery = 1.2, hazards = 1.05, highChance = 0.65, seed = 4429)
    }

    /**
     * `levelRng()`: xorshift32, а не mulberry32 — у оригинала здесь другой генератор,
     * и подменить его нельзя: последовательность сразу разойдётся.
     */
    class XorShift32(seed: Long) {
        private var s: Int = if (seed.toInt() == 0) 1 else seed.toInt()

        fun next(): Double {
            // Три шага xorshift32. Вторая строка — `s ^= s >> 17` со ЗНАКОВЫМ сдвигом:
            // без `xor` и с беззнаковым `ushr` состояние обнулялось до 17 бит, генератор
            // вырождался в мусор и выдавал почти нули. Из-за этого полок и шипов
            // выходило вдвое больше эталона (325 объектов против 167).
            s = s xor (s shl 13)
            s = s xor (s shr 17)
            s = s xor (s shl 5)
            return (s.toLong() and 0xFFFFFFFFL) / 4294967296.0
        }
    }

    /** JS `Math.round` для положительных чисел: 0.5 вверх. */
    private fun jsRound(v: Double): Int = floor(v + 0.5).toInt()

    /** `+v.toFixed(2)`: округление до сотых без отрицательного нуля. */
    private fun to2(v: Double): Double {
        val r = floor(v * 100.0 + 0.5) / 100.0
        return if (r == 0.0) 0.0 else r
    }

    /** Объекты уровня `idx` — дословный порт `generateLevelObjects()`. */
    fun objects(idx: Int): List<LevelObject> {
        val pr = profile(idx)
        val rnd = XorShift32(pr.seed)
        val objs = ArrayList<LevelObject>(256)

        fun add(
            type: String, beat: Double,
            v: Double? = null, w: Double? = null, color: String? = null, mode: String? = null,
            fromBeat: Double? = null, toBeat: Double? = null, r: Double? = null,
        ) {
            objs += LevelObject(
                type = type, beat = to2(beat), v = v, w = w, color = color, mode = mode,
                fromBeat = fromBeat?.let { to2(it) }, toBeat = toBeat?.let { to2(it) }, r = r,
            )
        }

        // ---- Полки: высота 2..10, подъём между соседями не больше 2 блоков (прыжок 2.88)
        var beat = 3.0
        var lastH = 0
        while (beat < pr.beats - 3) {
            var h = 2 + floor(rnd.next() * 5).toInt()                  // 2..6 база
            if (rnd.next() < pr.highChance) h = 7 + floor(rnd.next() * 4).toInt()  // 7..10 верхний ярус
            if (kotlin.math.abs(h - lastH) > 2) h = lastH + if (h > lastH) 2 else -2
            h = maxOf(1, minOf(10, h))
            val width = if (rnd.next() < 0.6) 3 else 2
            add("platform", beat, v = h.toDouble(), w = width.toDouble())
            // верхняя полоса остаётся чистой; отдельный шип — у края полки
            if (width >= 3 && rnd.next() < 0.18) {
                add("spike", beat + width - 0.65, v = h + 0.5)
            }
            lastH = h
            beat += pr.platEvery + rnd.next() * 0.7
        }

        // ---- Шипы на земле: шаг не меньше spikeGap
        beat = 4.5
        while (beat < pr.beats - 2) {
            add(if (rnd.next() < 0.65) "spike" else "spike_small", beat)
            if (rnd.next() < 0.12) add("spike_small", beat + 0.55)
            beat += pr.spikeGap + rnd.next() * 1.6
        }

        // ---- Ковры шипов: редкие, не шире 2 битов
        val forestCarpetBeat = 62
        val forestGapHalf = 0.35
        var carpet = 34.0
        while (carpet < pr.beats - 10) {
            val hasGap = idx == 1 && kotlin.math.abs(carpet - forestCarpetBeat) < 0.5
            if (hasGap) {
                val gapA = to2(carpet + 1 - forestGapHalf)
                val gapB = to2(carpet + 1 + forestGapHalf)
                add("spike_carpet", carpet, fromBeat = carpet, toBeat = gapA)
                add("spike_carpet", gapB, fromBeat = gapB, toBeat = carpet + 2)
            } else {
                // ЛЕС: после растяжения 2 бита стали бы 2.7 — длиннее прыжка (1.39)
                val width = if (idx == 1) 0.65 else 2.0
                add("spike_carpet", carpet, fromBeat = carpet, toBeat = carpet + width)
            }
            carpet += 26 + floor(rnd.next() * 8).toInt()
        }
        // Лес: шипы из прохода переносим правее, не удаляя их с карты
        if (idx == 1) {
            val gapA = forestCarpetBeat + 1 - forestGapHalf
            val gapB = forestCarpetBeat + 1 + forestGapHalf
            for (i in objs.indices) {
                val o = objs[i]
                if ((o.type == "spike" || o.type == "spike_small") && o.beat > gapA && o.beat < gapB) {
                    objs[i] = o.copy(beat = to2(gapB + 0.5))
                }
            }
        }

        // ---- Опасная механика по сложности
        val hazardEvery = 22 - idx * 4
        var hz = 18.0
        while (hz < pr.beats - 8) {
            val r = rnd.next()
            when {
                r < 0.3 * pr.hazards -> add("gear", hz, v = (3 + floor(rnd.next() * 3)).toDouble(), r = 34.0)
                r < 0.5 * pr.hazards -> add("chain_saw", hz, v = (5 + floor(rnd.next() * 3)).toDouble())
                r < 0.7 * pr.hazards -> add("enemy", hz, v = 1.0)
                r < 0.85 * pr.hazards -> add("arrow_block", hz, v = 2.0, w = 2.0)
                else -> add("chain_block", hz, v = 4.0, w = 2.0)
            }
            hz += hazardEvery + rnd.next() * 6
        }

        // ---- Орбы: по одному примерно каждые 15 битов
        var orb = 12.0
        while (orb < pr.beats - 6) {
            val colors = listOf("yellow", "blue", "red")
            add(
                "orb", orb,
                v = (3 + floor(rnd.next() * 4)).toDouble(),
                color = colors[floor(rnd.next() * 3).toInt()],
            )
            orb += 13 + rnd.next() * 5
        }

        // ---- Порталы смены режима: два на уровень
        add("portal", jsRound(pr.beats * 0.42).toDouble(), mode = if (idx == 0) "ship" else "ball")
        add("portal", jsRound(pr.beats * 0.74).toDouble(), mode = "cube")

        // ---- Реликвия и монеты
        add("relic", jsRound(pr.beats * 0.62).toDouble(), v = 4.0)
        var coin = 6.0
        while (coin < pr.beats - 4) {
            add("coin", coin, v = (1 + floor(rnd.next() * 4)).toDouble())
            coin += 7 + rnd.next() * 3
        }

        // ---- ЛЕС: восемь дополнительных наземных шипов там, где не занято
        if (idx == 1) {
            for (b in listOf(10.5, 27.5, 48.5, 83.5, 108.5, 132.5, 165.5, 172.0)) {
                val crowded = objs.any { o ->
                    when (o.type) {
                        "coin", "orb", "relic" -> false
                        // в оригинале `o.beat + (o.w||1)*blockUnit/pixelsPerBeat`, а blockUnit/pixelsPerBeat = 1
                        "platform" -> b > o.beat - 1.4 && b < o.beat + (o.w ?: 1.0) + 1.4
                        "spike_carpet" -> b > o.beat - 1.4 && b < (o.toBeat ?: o.beat) + 1.4
                        else -> b > o.beat - 1.4 && b < o.beat + 1.4
                    }
                }
                if (!crowded) add("spike_small", b)
            }

            // Растяжение сетки в 1.35: шире проходы, шаг между полками больше
            val stretch = 1.35
            for (i in objs.indices) {
                val o = objs[i]
                objs[i] = o.copy(
                    beat = to2(o.beat * stretch),
                    fromBeat = o.fromBeat?.let { to2(it * stretch) },
                    toBeat = o.toBeat?.let { to2(it * stretch) },
                )
            }
            // Больше разбега перед первой полкой
            val firstShelf = objs.indexOfFirst { it.type == "platform" }
            if (firstShelf >= 0) objs[firstShelf] = objs[firstShelf].copy(beat = to2(objs[firstShelf].beat + 2.8))
            // Разводим два наземных шипа у второй полки
            for (i in objs.indices) {
                val o = objs[i]
                if (o.type != "spike_small") continue
                if (kotlin.math.abs(o.beat - 20.17) < 0.01) objs[i] = o.copy(beat = 19.7)
                else if (kotlin.math.abs(o.beat - 20.91) < 0.01) objs[i] = o.copy(beat = 21.4)
            }

            // ---- Постобработка ЛЕС (12-levels.js:186-207). В первой версии порта её не
            // было, и уровень собирался по старому генератору: 191 объект вместо 138,
            // 51 наземный шип и 94 жёсткие полки.
            // Жёсткие полки → проходимые снизу: в лесу везде нужен проход снизу.
            for (i in objs.indices) {
                if (objs[i].type == "platform") objs[i] = objs[i].copy(type = "platform_oneway")
            }
            // Наземные одиночные шипы убираем, ковры после бита 150 (зона шара) — тоже,
            // оставшиеся ковры сужаем до 0,65 бита: проходимая ширина.
            var i = objs.size - 1
            while (i >= 0) {
                val o = objs[i]
                if (o.type == "spike_carpet" && o.beat >= 150) { objs.removeAt(i); i--; continue }
                if (o.type == "spike_carpet" && o.fromBeat != null && o.toBeat != null) {
                    objs[i] = o.copy(toBeat = to2(o.fromBeat + 0.65))
                }
                val cur = objs[i]
                // в оригинале `o.y === undefined || o.y === 0 || o.y === null` —
                // у наземных объектов высота не задана (в порте это y = null или 0)
                val onGround = (cur.y ?: 0) == 0
                if ((cur.type == "spike" || cur.type == "spike_small") && onGround) {
                    objs.removeAt(i)
                }
                i--
            }
        }
        return objs
    }
}
