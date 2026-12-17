package com.arsi.kubik.audio

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Оффлайн-синтез звуковых эффектов — порт `sfx()` из оригинала
 * (`01-music/01-music.js:484`).
 *
 * Почему оффлайн: в браузере эффект собирается из осцилляторов WebAudio и играет сам.
 * На Android проще один раз посчитать PCM и отдать его `Sound`, чем поднимать свой
 * синтезатор на ходу. Но тогда единственный способ не разойтись с оригиналом —
 * посчитать **те же числа**, что посчитал бы WebAudio. Эталон снят харнессом
 * `tools/audio/sfx-harness.js`, который исполняет настоящий JS и рендерит его
 * огибающие в массив: `sfx-reference.json`.
 *
 * Правила рендера (совпадают с эталоном дословно):
 *  - фаза интегральная: `phase += f / sampleRate` (а не `2π f t` — при меняющейся
 *    частоте это разные вещи);
 *  - `set@T` — до T держим прежнее значение, с T новое;
 *  - `lin@T` — линейно от предыдущего события до T;
 *  - `exp@T` — `v0 * (v1/v0)^u`, работает только при положительных v0, v1;
 *  - длительность = `round(max(stop) * sampleRate)` сэмплов;
 *  - сэмпл `i` — момент `i / sampleRate`; до `start` и после `stop` вклад нулевой.
 *
 * Уровень громкости (`master.gain`, `userVolume`) сюда НЕ входит: эталон снимался
 * с заглушкой без автоматизации master. Громкость применяется при воспроизведении.
 */
object SfxSynth {

    const val SAMPLE_RATE: Int = 44100

    /** Ноты реликвий: `RELIC_SCALE` из `02-dom-state.js`. Порядок важен — от него зависит шаг. */
    val RELIC_SCALE: DoubleArray = doubleArrayOf(523.25, 659.25, 783.99, 987.77, 1174.66)

    enum class Wave { SINE, SQUARE, SAWTOOTH, TRIANGLE }

    enum class Kind { SET, LIN, EXP }

    /** Событие автоматизации параметра: тип, момент времени, значение. */
    data class Event(val kind: Kind, val time: Double, val value: Double)

    /** Один голос эффекта: осциллятор + две автоматизации. */
    data class Voice(
        val wave: Wave,
        val frequency: List<Event>,
        val gain: List<Event>,
        val start: Double,
        val stop: Double,
    )

    /**
     * Значение параметра в момент [t] по списку событий.
     *
     * `set` — ступенька; `lin`/`exp` — интерполяция от предыдущего события.
     * До первого события берётся значение первого (`set@0` в оригинале всегда есть).
     */
    fun valueAt(events: List<Event>, t: Double): Double {
        if (events.isEmpty()) return 0.0
        if (t <= events[0].time) return events[0].value
        var prev = events[0]
        for (i in 1 until events.size) {
            val e = events[i]
            if (t < e.time) return interpolate(prev, e, t)
            if (e.kind == Kind.SET && t == e.time) return e.value
            prev = e
        }
        // после последнего события держим последнее значение (так делает и WebAudio)
        return events.last().value
    }

    private fun interpolate(from: Event, to: Event, t: Double): Double = when (to.kind) {
        Kind.SET -> from.value
        Kind.LIN -> {
            val v0 = from.value
            val v1 = to.value
            if (to.time == from.time) v1 else v0 + (v1 - v0) * (t - from.time) / (to.time - from.time)
        }
        Kind.EXP -> {
            val v0 = from.value
            val v1 = to.value
            when {
                to.time == from.time -> v1
                v0 <= 0.0 || v1 <= 0.0 -> v1   // экспонента не определена — ступенька
                else -> v0 * Math.pow(v1 / v0, (t - from.time) / (to.time - from.time))
            }
        }
    }

    private fun shape(wave: Wave, phase: Double): Double {
        val frac = phase - floor(phase)
        return when (wave) {
            Wave.SINE -> sin(2.0 * PI * phase)
            Wave.SQUARE -> if (frac < 0.5) 1.0 else -1.0
            Wave.SAWTOOTH -> 2.0 * frac - 1.0
            Wave.TRIANGLE -> (2.0 / PI) * asin(sin(2.0 * PI * phase))
        }
    }

    /** Голоса эффекта. Числа — из `sfx()` построчно. */
    fun voices(type: String, arg: Int = 0): List<Voice> = when (type) {
        "jump" -> listOf(
            Voice(
                Wave.SQUARE,
                listOf(Event(Kind.SET, 0.0, 400.0), Event(Kind.EXP, 0.10, 800.0)),
                listOf(Event(Kind.SET, 0.0, 0.12), Event(Kind.EXP, 0.10, 0.001)),
                0.0, 0.15,
            )
        )
        "death" -> listOf(
            Voice(
                Wave.SAWTOOTH,
                listOf(Event(Kind.SET, 0.0, 300.0), Event(Kind.EXP, 0.50, 50.0)),
                listOf(Event(Kind.SET, 0.0, 0.25), Event(Kind.EXP, 0.50, 0.001)),
                0.0, 0.60,
            )
        )
        "mode" -> listOf(600.0, 800.0, 1000.0).mapIndexed { i, f ->
            val ts = i * 0.05
            Voice(
                Wave.SINE,
                listOf(Event(Kind.SET, 0.0, f)),
                listOf(
                    Event(Kind.SET, ts, 0.0),
                    Event(Kind.LIN, ts + 0.02, 0.08),
                    Event(Kind.EXP, ts + 0.10, 0.001),
                ),
                ts, ts + 0.15,
            )
        }
        "coin" -> listOf(880.0, 1320.0).mapIndexed { i, f ->
            val ts = i * 0.05
            Voice(
                Wave.TRIANGLE,
                listOf(Event(Kind.SET, 0.0, f)),
                listOf(
                    Event(Kind.SET, ts, 0.0),
                    Event(Kind.LIN, ts + 0.01, 0.07),
                    Event(Kind.EXP, ts + 0.12, 0.001),
                ),
                ts, ts + 0.14,
            )
        }
        "relic" -> {
            val base = RELIC_SCALE[((arg % RELIC_SCALE.size) + RELIC_SCALE.size) % RELIC_SCALE.size]
            val muls = doubleArrayOf(1.0, 1.5, 2.0)
            muls.mapIndexed { i, mul ->
                val ts = i * 0.045
                Voice(
                    if (i == 0) Wave.TRIANGLE else Wave.SINE,
                    listOf(Event(Kind.SET, 0.0, base * mul)),
                    listOf(
                        Event(Kind.SET, ts, 0.0),
                        Event(Kind.LIN, ts + 0.015, 0.1 - i * 0.02),
                        Event(Kind.EXP, ts + 0.28, 0.001),
                    ),
                    ts, ts + 0.30,
                )
            }
        }
        "artifact" -> listOf(523.0, 659.0, 784.0, 1047.0).mapIndexed { i, f ->
            val ts = i * 0.08
            Voice(
                Wave.SINE,
                listOf(Event(Kind.SET, 0.0, f)),
                listOf(
                    Event(Kind.SET, ts, 0.0),
                    Event(Kind.LIN, ts + 0.03, 0.1),
                    Event(Kind.EXP, ts + 0.15, 0.001),
                ),
                ts, ts + 0.20,
            )
        }
        else -> emptyList()
    }

    /** Сколько сэмплов в полном PCM эффекта. */
    fun sampleCount(type: String, arg: Int = 0): Int {
        val v = voices(type, arg)
        if (v.isEmpty()) return 0
        return (v.maxOf { it.stop } * SAMPLE_RATE).roundToInt()
    }

    /** Полный PCM эффекта: сумма голосов, диапазон примерно [-1; 1] (до master-громкости). */
    fun render(type: String, arg: Int = 0): DoubleArray {
        val vs = voices(type, arg)
        val n = sampleCount(type, arg)
        val out = DoubleArray(n)
        for (v in vs) {
            var phase = 0.0
            for (i in 0 until n) {
                val t = i.toDouble() / SAMPLE_RATE
                if (t < v.start || t >= v.stop) {
                    // до старта и после стопа голос молчит; фаза считается с нуля
                    // на старте — так же, как в эталонном харнессе
                    if (t < v.start) continue
                } else {
                    out[i] += shape(v.wave, phase) * valueAt(v.gain, t)
                }
                // фаза — интеграл частоты, шаг за сэмпл; считается после выборки
                phase += valueAt(v.frequency, t) / SAMPLE_RATE
            }
        }
        return out
    }

    /**
     * Прореживание по формуле эталона: `index(k) = floor(k*(N-1)/(M-1))`.
     * Нужно только для сверки с эталоном — в игру идёт полный PCM.
     */
    fun decimate(pcm: DoubleArray, storedLength: Int): DoubleArray {
        if (pcm.isEmpty() || storedLength <= 0) return DoubleArray(0)
        if (storedLength == 1) return doubleArrayOf(pcm[0])
        return DoubleArray(storedLength) { k ->
            val idx = floor(k.toDouble() * (pcm.size - 1) / (storedLength - 1)).toInt()
            pcm[idx]
        }
    }
}
