package com.arsi.kubik.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Процедурная музыка — порт `MusicEngine.playEighth()` и пяти инструментов
 * из `01-music/01-music.js`.
 *
 * Почему лупом, а не в реальном времени: рисунок повторяется. Смотрим `playEighth`:
 * `pos = eighth % 16`, а единственное, что выходит за бар, — `lead`, у которого нота зависит
 * от `floor(currentEighth / 32)`. Значит **полный цикл = 32 восьмых** (4 бара). Считаем его
 * один раз в PCM, отдаём `Music` с зацикливанием — и получаем ровно ту же музыку,
 * без планировщика с lookahead.
 *
 * Рисунок (дословно из оригинала):
 * ```
 * pos = eighth % 16
 * kick  — pos чётная
 * snare — pos == 4 || pos == 12
 * hihat — всегда, громкость 0.22 на чётной и 0.1 на нечётной
 * bass  — pos % 4 == 0, нота из [55, 55, 65.41, 73.42][floor(pos/4) % 4]
 * lead  — pos чётная, нота из шкалы по номеру бара
 * ```
 *
 * Два сознательных отличия от браузера, оба вынужденные:
 * 1. **Шум детерминированный** (`mulberry32` с фиксированным сидом). В оригинале
 *    `Math.random()` — повторить его нельзя, а без повторяемости музыку не проверить.
 *    На слух это тот же шум.
 * 2. **Фильтры — биквадратные по формулам RBJ** с `Q = 1`, как у WebAudio по умолчанию.
 *    Точного совпадения с браузерным DSP не гарантирую, но это тот же класс фильтра.
 */
object MusicSynth {

    const val SAMPLE_RATE: Int = SfxSynth.SAMPLE_RATE

    /**
     * Восьмых в полном цикле — **224**, не 32 и не 64.
     *
     * Считать надо по `lead()`:
     * ```
     * pos = eighth % 16                              // период 16
     * bar = floor(pos / 2) + floor(currentEighth/32) // +1 каждые 32 восьмые
     * note = scale[bar % 7]                          // по модулю 7
     * ```
     * `currentEighth` — номер восьмой от начала трека. Чтобы луп замкнулся, сдвиг
     * `L/32` обязан быть кратен 7, а сам `L` — кратен 16 (ради `pos`). Наименьшее
     * такое `L = 7 × 32 = 224`; оно же делится на 16, так что ударные и бас (период 16)
     * внутри укладываются ровно.
     *
     * Мою первую ошибку — 32, потом 64 — поймала ревизия по коду: 64 кратно 16 и 32,
     * но НЕ кратно 224, поэтому на 65-й восьмой порт начинал третий проход с баров 0–1,
     * а оригинал играет бары 2–3. На слух это ловится только после ~15 секунд.
     */
    const val LOOP_EIGHTHS: Int = 224

    /** BPM по умолчанию — `Number(bpm) || 128` из оригинала. */
    const val DEFAULT_BPM: Double = 128.0

    /** Ноты баса: `[55, 55, 65.41, 73.42]` из `bass()`. */
    private val BASS_NOTES = doubleArrayOf(55.0, 55.0, 65.41, 73.42)

    /** Шкала лида: `[220, 261.63, 293.66, 329.63, 392, 440, 523.25]` из `lead()`. */
    private val LEAD_SCALE = doubleArrayOf(220.0, 261.63, 293.66, 329.63, 392.0, 440.0, 523.25)

    /** Детерминированный генератор шума: `Math.random` неповторим, а тест требует повторяемости. */
    private class Rng(seed: Int) {
        private var s: Int = seed
        fun next(): Double {
            s += 0x6D2B79F5
            var t = s
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            val v = (t xor (t ushr 14)).toLong() and 0xFFFFFFFFL
            return v.toDouble() / 4294967296.0
        }
        /** Белый шум в диапазоне [-1; 1]. */
        fun noise(): Double = next() * 2.0 - 1.0
    }

    /** Биквадратный фильтр (RBJ cookbook) — тот же класс, что `BiquadFilterNode`. */
    private class Biquad {
        private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0
        private var a1 = 0.0; private var a2 = 0.0
        private var x1 = 0.0; private var x2 = 0.0
        private var y1 = 0.0; private var y2 = 0.0

        fun lowpass(f0: Double, q: Double = 1.0) {
            val w0 = 2.0 * PI * (f0 / SAMPLE_RATE).coerceIn(1e-6, 0.49)
            val alpha = sin(w0) / (2.0 * q)
            val cw = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cw) / 2.0) / a0
            b1 = (1.0 - cw) / a0
            b2 = b0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun highpass(f0: Double, q: Double = 1.0) {
            val w0 = 2.0 * PI * (f0 / SAMPLE_RATE).coerceIn(1e-6, 0.49)
            val alpha = sin(w0) / (2.0 * q)
            val cw = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cw) / 2.0) / a0
            b1 = (-(1.0 + cw)) / a0
            b2 = ((1.0 + cw) / 2.0) / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }
    }

    /**
     * Полный цикл музыки (32 восьмых) в PCM. Все значения — до мастер-громкости.
     *
     * @param seed сид шума: фиксированный по умолчанию, чтобы результат был повторяем
     */
    fun renderLoop(seed: Int = 0x5EED, bpm: Double = DEFAULT_BPM): DoubleArray {
        // Длительность восьмой зависит от темпа: 30 / BPM (01-music.js:247,418).
        // Раньше здесь стояла константа от 128, и уровень на 104 BPM играл бы
        // музыку быстрее себя: удар на экране расходился со звуком.
        val eighthSec = TempoGrid.eighthSec(if (bpm > 0.0) bpm else DEFAULT_BPM)
        val n = kotlin.math.round(LOOP_EIGHTHS * eighthSec * SAMPLE_RATE).toInt()
        val out = DoubleArray(n)
        val rng = Rng(seed)

        // инструменты пишутся в общий буфер; смещение — номер восьмой
        for (eighth in 0 until LOOP_EIGHTHS) {
            val pos = eighth % 16
            val at = (eighth * eighthSec * SAMPLE_RATE).toInt()
            if (pos % 2 == 0) kick(out, at)
            if (pos == 4 || pos == 12) snare(out, at, rng)
            hihat(out, at, if (pos % 2 == 0) 0.22 else 0.1, rng)
            if (pos % 4 == 0) bass(out, at, pos)
            if (pos % 2 == 0) lead(out, at, pos, eighth)
        }
        return out
    }

    /** Записать `value` в буфер со смещением, обрезая по длине (луп может не вместить хвост). */
    private fun put(out: DoubleArray, index: Int, value: Double) {
        val i = ((index % out.size) + out.size) % out.size   // хвост перетекает в начало лупа
        out[i] += value
    }

    /** `kick(t)`: синус 150 → 40 Гц за 0.1 с, огибающая 0.8 → 0.001 за 0.15 с. */
    private fun kick(out: DoubleArray, at: Int) {
        val len = (0.2 * SAMPLE_RATE).toInt()
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val f = expRamp(150.0, 40.0, 0.0, 0.1, t)
            phase += f / SAMPLE_RATE
            val g = expRamp(0.8, 0.001, 0.0, 0.15, t)
            put(out, at + i, sin(2.0 * PI * phase) * g)
        }
    }

    /** `snare(t)`: шум с огибающей `(1 - i/len)^2`, прогон через хайпасс 1500 Гц, 0.4 → 0.001. */
    private fun snare(out: DoubleArray, at: Int, rng: Rng) {
        val len = (0.2 * SAMPLE_RATE).toInt()
        val hp = Biquad().apply { highpass(1500.0) }
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val shape = Math.pow(1.0 - i.toDouble() / len, 2.0)
            val noise = rng.noise() * shape
            val g = expRamp(0.4, 0.001, 0.0, 0.15, t)
            put(out, at + i, hp.process(noise) * g)
        }
    }

    /** `hihat(t, vol)`: белый шум через хайпасс 7000 Гц, огибающая vol → 0.001 за 0.04 с. */
    private fun hihat(out: DoubleArray, at: Int, vol: Double, rng: Rng) {
        val len = (0.05 * SAMPLE_RATE).toInt()
        val hp = Biquad().apply { highpass(7000.0) }
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val g = expRamp(vol, 0.001, 0.0, 0.04, t)
            put(out, at + i, hp.process(rng.noise()) * g)
        }
    }

    /** `bass(t, pos)`: пила, лоупасс 800 → 200 Гц за 0.3 с, огибающая 0.25 → 0.001. */
    private fun bass(out: DoubleArray, at: Int, pos: Int) {
        val freq = BASS_NOTES[(pos / 4) % BASS_NOTES.size]
        val len = (0.35 * SAMPLE_RATE).toInt()
        val lp = Biquad()
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            // частота среза ползёт — коэффициенты пересчитываем часто, но не на каждом сэмпле
            if (i % 32 == 0) lp.lowpass(expRamp(800.0, 200.0, 0.0, 0.3, t))
            phase += freq / SAMPLE_RATE
            val frac = phase - floor(phase)
            val g = expRamp(0.25, 0.001, 0.0, 0.3, t)
            put(out, at + i, lp.process(2.0 * frac - 1.0) * g)
        }
    }

    /**
     * `lead(t, pos)`: квадрат, лоупасс 2000 Гц, огибающая 0.06 → 0.001 за 0.15 с.
     *
     * Нота: `scale[(floor(pos/2) + floor(currentEighth/32)) % 7]`. В оригинале там
     * `this.currentEighth` — номер восьмой от НАЧАЛА трека. У нас номер восьмой в лупе
     * и есть этот номер (луп = полный период), поэтому передаём [eighth] как есть.
     */
    private fun lead(out: DoubleArray, at: Int, pos: Int, eighth: Int) {
        val bar = (pos / 2) + (eighth / 32)
        val freq = LEAD_SCALE[bar % LEAD_SCALE.size]
        val len = (0.2 * SAMPLE_RATE).toInt()
        val lp = Biquad().apply { lowpass(2000.0) }
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            phase += freq / SAMPLE_RATE
            val frac = phase - floor(phase)
            val square = if (frac < 0.5) 1.0 else -1.0
            val g = expRamp(0.06, 0.001, 0.0, 0.15, t)
            put(out, at + i, lp.process(square) * g)
        }
    }

    /**
     * Экспоненциальная рампа WebAudio: `v0 * (v1/v0)^u`, `u = (t - t0)/(t1 - t0)`.
     * До `t0` — `v0`, после `t1` — `v1`.
     */
    private fun expRamp(v0: Double, v1: Double, t0: Double, t1: Double, t: Double): Double = when {
        t <= t0 -> v0
        t >= t1 -> v1
        v0 <= 0.0 || v1 <= 0.0 -> v0 + (v1 - v0) * (t - t0) / (t1 - t0)
        else -> v0 * Math.pow(v1 / v0, (t - t0) / (t1 - t0))
    }

    /** Длительность лупа в секундах — для проверки и для HUD. */
    fun loopSeconds(bpm: Double = DEFAULT_BPM): Double =
        TempoGrid.loopSeconds(if (bpm > 0.0) bpm else DEFAULT_BPM)
}
