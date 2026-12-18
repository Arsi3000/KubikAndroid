package com.arsi.kubik.game

import com.arsi.kubik.physics.PlayerMode
import kotlin.math.floor
import kotlin.math.round

/**
 * Призрак забега — порт `recordGhost`, `ghostPoseAt`, `saveGhost`, `loadGhost`
 * и сброса из `02-dom-state.js:330-384` (точки вызова: `04-loop.js:31-37`,
 * `04-loop.js:63`, `06-physics.js:559-560,737,822`).
 *
 * В JS буфер плоский: `ghostRecording = [b, y, mode, dead, ...]` — по 4 числа
 * на кадр. Здесь он тоже плоский (`DoubleArray`): индексы те же, что в оригинале,
 * чтобы шаг записи, границы и интерполяция совпадали дословно.
 *
 * ## Что важно не «улучшить»
 *
 * 1. **Запись идёт по битам, а не по времени.** `dt` принимается, но в теле
 *    `recordGhost` не используется; один кадр на `GHOST_STEP = 0.25` бита.
 * 2. **Граница следующего кадра** — `floor(b / 0.25) * 0.25 + 0.25`, а не
 *    `b + 0.25`: кадр на 1.03 сдвигает границу в 1.25 и пропускает 1.20.
 * 3. **Интерполяция только по `y`.** `mode` и `dead` берутся от ЛЕВОГО кадра
 *    без интерполяции (ступенчато). На последнем кадре `mode` остаётся от
 *    предпоследнего — это поведение бинарного поиска, а не ошибка.
 * 4. **`ghostIndex` не участвует в поиске** — поза чистая функция бита,
 *    перемотка корректна.
 * 5. **Лимит — длина сериализованного JSON (200 000 символов)**, а не число
 *    кадров. Жёсткого лимита на число кадров в оригинале нет.
 */
object Ghost {

    /** Шаг записи в битах (`02-dom-state.js:330`). */
    const val GHOST_STEP: Double = 0.25

    /** BPM по умолчанию (`CONFIG.BPM`, `02-dom-state.js:142`). */
    const val BPM: Double = 128.0

    /** Предел длины JSON при сохранении (`02-dom-state.js:363`). */
    const val MAX_JSON_CHARS: Int = 200_000

    /** Число чисел на кадр в плоском буфере (`02-dom-state.js:373`). */
    const val FIELDS_PER_FRAME: Int = 4

    /** Kod режима: cube → 0, ship → 1, всё остальное → 2 (`02-dom-state.js:373`). */
    fun modeCode(mode: PlayerMode): Int = when (mode) {
        PlayerMode.CUBE -> 0
        PlayerMode.SHIP -> 1
        else -> 2
    }

    /** Код режима по имени — для загрузки/парсинга сценариев. */
    fun modeCode(name: String): Int = when (name) {
        "cube" -> 0
        "ship" -> 1
        else -> 2
    }

    /**
     * Кадр призрака. В эталоне — `[b, y, mode, dead]`.
     * `dead` при записи всегда 0; в загруженной записи может быть ненулевым.
     */
    data class Frame(
        val beat: Double,
        val y: Double,
        val mode: Int,
        val dead: Int = 0,
    )

    /** Поза на бите `b`: `y` интерполируется, `mode`/`dead` — от левого кадра. */
    data class Pose(
        val y: Double,
        val mode: Int,
        val dead: Int,
    )

    /**
     * Записанная запись: `{ v, bpm, frames }` из `ghostData` (`02-dom-state.js:333`).
     * `loadGhost` принимает только `v == 1` и непустой `frames`.
     */
    data class Data(
        val v: Int = 1,
        val bpm: Double = BPM,
        val frames: List<Frame> = emptyList(),
    )

    /**
     * Всё изменяемое состояние призрака. В JS это globals `ghostRecording`,
     * `ghostNextBeat`, `ghostData`, `ghostIndex`. Класс, а не object, чтобы
     * можно было держать несколько независимых забегов/уровней.
     */
    class State {
        /** Плоский буфер: [b, y, mode, dead, ...] (как в JS). */
        @JvmField
        val recording = ArrayList<Double>()

        /** Граница следующего бита записи. */
        @JvmField
        var nextBeat: Double = 0.0

        /** Загруженная запись; `null` — нет записи. */
        @JvmField
        var data: Data? = null

        /** Индекс в оригинале обнуляется, но в `ghostPoseAt` не используется. */
        @JvmField
        var index: Int = 0

        fun frameCount(): Int = recording.size / FIELDS_PER_FRAME

        fun lastBeat(): Double =
            if (recording.isEmpty()) Double.NaN else recording[recording.size - FIELDS_PER_FRAME]
    }

    /**
     * `recordGhost(dt)` (`02-dom-state.js:368-374`).
     *
     * @param beat дробный бит (`music.getBeatFloat()`)
     * @param y высота игрока над землёй
     * @param mode режим игрока; кодируется 0/1/2
     * @param isRunning флаг активного забега
     * @param alive жив ли игрок
     * @return true, если кадр записан
     *
     * `dt` намеренно отсутствует: в оригинале он принимается, но не используется.
     * Вызывающий может передавать его отдельно — на логику он не влияет.
     */
    fun record(
        state: State,
        beat: Double,
        y: Double,
        mode: PlayerMode,
        isRunning: Boolean = true,
        alive: Boolean = true,
    ): Boolean {
        if (!isRunning || !alive) return false
        if (beat < state.nextBeat) return false
        state.nextBeat = floor(beat / GHOST_STEP) * GHOST_STEP + GHOST_STEP
        state.recording.add(beat)
        state.recording.add(y)
        state.recording.add(modeCode(mode).toDouble())
        state.recording.add(0.0)
        return true
    }

    /** Вариант с `dt` для буквального соответствия сигнатуре `recordGhost(dt)`. */
    fun record(
        state: State,
        beat: Double,
        y: Double,
        mode: PlayerMode,
        dt: Double,
        isRunning: Boolean,
        alive: Boolean,
    ): Boolean {
        // dt в оригинале не используется — параметр сохранён только для совместимости вызовов.
        @Suppress("UNUSED_PARAMETER")
        val unused = dt
        return record(state, beat, y, mode, isRunning, alive)
    }

    /**
     * Читает кадры из плоского буфера (без округления) — то, что видно через
     * `getGhost().recording` в эталоне.
     */
    fun framesRaw(state: State): List<Frame> {
        val out = ArrayList<Frame>()
        var i = 0
        while (i + FIELDS_PER_FRAME <= state.recording.size) {
            out.add(
                Frame(
                    beat = state.recording[i],
                    y = state.recording[i + 1],
                    mode = state.recording[i + 2].toInt(),
                    dead = state.recording[i + 3].toInt(),
                )
            )
            i += FIELDS_PER_FRAME
        }
        return out
    }

    /**
     * Округление при сохранении (`02-dom-state.js:359`): `b → 3 знака`,
     * `y → 1 знак`, `mode`/`dead` как есть.
     */
    @JvmName("roundBeat")
    fun roundBeat(b: Double): Double = round(b * 1000.0) / 1000.0

    /** Округление `y` до 1 знака (аналог `toFixed(1)`). */
    @JvmName("roundY")
    fun roundY(y: Double): Double = round(y * 10.0) / 10.0

    /**
     * Сериализация в формате `02-dom-state.js:361`:
     * `{ "v":1, "bpm":128, "frames":[[b,y,mode,dead], ...] }`.
     * Числа пишутся как в JS `JSON.stringify`: целые без `.0`, дроби — как есть.
     */
    fun encode(data: Data): String {
        val body = data.frames.joinToString(",") { f ->
            "[${num(f.beat)},${num(f.y)},${f.mode},${f.dead}]"
        }
        return "{\"v\":${data.v},\"bpm\":${num(data.bpm)},\"frames\":[$body]}"
    }

    /** Формат числа как в `JSON.stringify`: 5.0 → "5", 14.75 → "14.75". */
    private fun num(x: Double): String {
        if (x == Math.floor(x) && !x.isInfinite() && x <= 9_007_199_254_740_992.0) {
            return x.toLong().toString()
        }
        return java.lang.Double.toString(x)
    }

    /**
     * `saveGhost()` (`02-dom-state.js:349-366`).
     *
     * @return `Data`, которое надо записать в хранилище, или `null`, если запись
     *         пропущена (пустой буфер, более короткий забег или лимит 200000).
     *         Само хранилище (localStorage) в порт не входит — вызывающий
     *         решает, куда положить результат.
     */
    fun save(state: State): Data? {
        if (state.recording.isEmpty()) return null

        val last = state.lastBeat()
        state.data?.let { saved ->
            if (saved.frames.isNotEmpty() && last < saved.frames.last().beat) return null
        }

        val frames = framesRaw(state).map { roundFrame(it) }
        val data = Data(v = 1, bpm = BPM, frames = frames)
        if (encode(data).length > MAX_JSON_CHARS) return null
        state.data = data
        return data
    }

    /** Применяет округление `toFixed(3)`/`toFixed(1)` к кадру. */
    fun roundFrame(f: Frame): Frame = Frame(roundBeat(f.beat), roundY(f.y), f.mode, f.dead)

    /**
     * `loadGhost()` (`02-dom-state.js:340-347`): разбор JSON из хранилища.
     * В оригинале ошибки глотаются — здесь возвращается `null` на любой
     * некорректный ввод (битый JSON, другая версия, пустые frames).
     *
     * Gson в складе доступен только тестам, поэтому парсер здесь свой,
     * минимальный: он читает ровно `{v, bpm, frames:[[b,y,mode,dead]]}`.
     */
    fun load(raw: String?): Data? {
        if (raw == null) return null
        return try {
            val s = JsonCursor(raw)
            s.expect('{')
            var v: Int? = null
            var bpm = BPM
            var frames: List<Frame>? = null
            while (true) {
                val key = s.string()
                s.expect(':')
                when (key) {
                    "v" -> v = s.number().toInt()
                    "bpm" -> bpm = s.number()
                    "frames" -> {
                        s.expect('[')
                        val list = ArrayList<Frame>()
                        if (!s.tryChar(']')) {
                            while (true) {
                                s.expect('[')
                                val b = s.number()
                                s.expect(',')
                                val y = s.number()
                                s.expect(',')
                                val mode = s.number().toInt()
                                s.expect(',')
                                val dead = s.number().toInt()
                                s.expect(']')
                                list.add(Frame(b, y, mode, dead))
                                if (s.tryChar(']')) break
                                s.expect(',')
                            }
                        }
                        frames = list
                    }
                    else -> s.skipValue()
                }
                if (s.tryChar('}')) break
                s.expect(',')
            }
            if (v != 1) return null
            val f = frames ?: return null
            if (f.isEmpty()) return null
            Data(v = v, bpm = bpm, frames = f)
        } catch (t: Throwable) {
            null
        }
    }

    /** Минимальный курсор по JSON: только то, что нужно для загрузки призрака. */
    private class JsonCursor(private val s: String) {
        private var i = 0

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun expect(c: Char) {
            skipWs()
            if (i >= s.length || s[i] != c) throw IllegalArgumentException("ожидалось $c в $i")
            i++
        }

        fun tryChar(c: Char): Boolean {
            skipWs()
            if (i < s.length && s[i] == c) { i++; return true }
            return false
        }

        fun string(): String {
            expect('"')
            val b = StringBuilder()
            while (i < s.length && s[i] != '"') {
                if (s[i] == '\\') { i++; b.append(s[i]) } else b.append(s[i])
                i++
            }
            expect('"')
            return b.toString()
        }

        fun number(): Double {
            skipWs()
            val start = i
            if (i < s.length && (s[i] == '-' || s[i] == '+')) i++
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '-' || s[i] == '+')) i++
            return s.substring(start, i).toDouble()
        }

        fun skipValue() {
            skipWs()
            when (s[i]) {
                '"' -> string()
                '{' -> { expect('{'); if (!tryChar('}')) { while (true) { string(); expect(':'); skipValue(); if (tryChar('}')) break; expect(',') } } }
                '[' -> { expect('['); if (!tryChar(']')) { while (true) { skipValue(); if (tryChar(']')) break; expect(',') } } }
                else -> number()
            }
        }
    }

    /**
     * `ghostPoseAt(b)` (`02-dom-state.js:375-384`), но по времени `t`.
     * Здесь `t` — это тот же дробный бит (`beat`), что и в оригинале: запись
     * хранит бит, а не секунды.
     *
     * @return `null` вне интервала записи или при её отсутствии
     */
    fun poseAt(data: Data?, beat: Double): Pose? {
        val f = data?.frames ?: return null
        if (f.isEmpty()) return null
        if (beat < f.first().beat || beat > f.last().beat) return null

        var lo = 0
        var hi = f.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (f[mid].beat <= beat) lo = mid else hi = mid
        }
        val a = f[lo]
        val c = f[hi]
        val k = if (c.beat > a.beat) (beat - a.beat) / (c.beat - a.beat) else 0.0
        return Pose(y = a.y + (c.y - a.y) * k, mode = a.mode, dead = a.dead)
    }

    /** Удобный вариант: поза по состоянию. */
    fun poseAt(state: State, beat: Double): Pose? = poseAt(state.data, beat)

    /**
     * `startRun()` (`04-loop.js:31-37`): очистить буфер, границу и индекс.
     * Загруженная запись (`data`) при этом НЕ трогается — она читается заново
     * через `loadGhost()`.
     */
    fun reset(state: State) {
        state.recording.clear()
        state.nextBeat = 0.0
        state.index = 0
    }

    /**
     * `resumeFromPause()` (`04-loop.js:63`): граница пересчитывается из текущего
     * бита, буфер не очищается.
     */
    fun resume(state: State, beat: Double) {
        state.nextBeat = floor(beat / GHOST_STEP) * GHOST_STEP
    }

    /**
     * Хеш уровня (`02-dom-state.js:335-339`),Needed для ключа `gd_ghost_<hash>`.
     * orig: `JSON.stringify({objects:[type, beat]})`, `h=(h*31+char)|0`,
     * `(h>>>0).toString(36)`.
     */
    fun levelHash(types: List<String>, beats: List<Double>): String {
        val body = types.indices.joinToString(",") { i ->
            "[\"${types[i]}\",${num(beats[i])}]"
        }
        val raw = "{\"objects\":[$body]}"
        var h = 0
        for (ch in raw) h = (h * 31 + ch.code) or 0
        return java.lang.Integer.toUnsignedString(h, 36)
    }

}
