package com.arsi.kubik.audio

import kotlin.math.roundToLong

/**
 * Чистая бит-сетка уровня: по BPM считать длину бита, восьмой и полного лупа.
 *
 * Формулы сняты с настоящего `01-music.js` и зафиксированы эталоном
 * `tools/music/music-reference.json` (блок `model` / `tempos`):
 * ```
 * beatSec  = 60 / BPM                  // 01-music.js:10,103
 * eighthSec = beatSec / 2 = 30 / BPM   // 01-music.js:247,418
 * loopSec  = 224 * eighthSec = 6720 / BPM
 * loopSamples = round(loopSec * SAMPLE_RATE)
 * ```
 *
 * Луп всегда из 224 восьмых: `pos = eighth % 16` даёт период 16, а лид берёт
 * ноту из `scale[(floor(pos/2) + floor(eighth/32)) % 7]`, поэтому полный период
 * обязан быть кратен `32 × 7 = 224`. Число 224 — константа оригинала, а не
 * наша оценка: в эталоне `loop.eighths = 224` и `eighthsUntilRepeat = 224`
 * для всех пяти BPM.
 *
 * Объект не знает ничего про AudioContext, libGDX и время системы — только
 * арифметику, чтобы его можно было сверить с эталоном в JVM-тесте.
 */
object TempoGrid {

    /** Число восьмых в полном цикле музыки. Из эталона, не подбирать под размер лупа. */
    const val LOOP_EIGHTHS: Int = 224

    /** Частота дискретизации эталона: `generation.sampleRate` в music-reference.json. */
    const val SAMPLE_RATE: Int = 44100

    /** Нижняя и верхняя границы BPM — из `setLevelTempo` / `applyTempo` оригинала. */
    const val MIN_BPM: Double = 60.0
    const val MAX_BPM: Double = 300.0

    /**
     * Значение по умолчанию: `Number(bpm) || BASE_BPM` в JS, BASE_BPM = 128.
     * Ноль, NaN и бесконечности превращаются в 128.
     */
    const val DEFAULT_BPM: Double = 128.0

    /** Длительность бита в секундах: `60 / BPM`. */
    fun beatSec(bpm: Double): Double = 60.0 / sanitize(bpm)

    /** Длительность восьмой в секундах: `beatSec / 2 = 30 / BPM`. */
    fun eighthSec(bpm: Double): Double = beatSec(bpm) / 2.0

    /** Длина полного лупа в секундах: `224 * eighthSec = 6720 / BPM`. */
    fun loopSeconds(bpm: Double): Double = LOOP_EIGHTHS * eighthSec(bpm)

    /**
     * Длина лупа в сэмплах при [SAMPLE_RATE].
     *
     * Округление — как `Math.round` в эталоне: сырое значение умножается на
     * SAMPLE_RATE и округляется до ближайшего целого (104 BPM → 2 849 538).
     */
    fun loopSamples(bpm: Double): Long = (loopSeconds(bpm) * SAMPLE_RATE).roundToLong()

    /** BPM, приведённый к диапазону оригинала `max(60, min(300, ...))`. */
    fun sanitize(bpm: Double): Double = when {
        bpm.isNaN() || bpm == 0.0 -> DEFAULT_BPM
        bpm.isInfinite() -> if (bpm > 0) MAX_BPM else MIN_BPM
        else -> bpm.coerceIn(MIN_BPM, MAX_BPM)
    }

    /**
     * Вся сетка сразу — удобно передать в синтез и в физику одним объектом.
     */
    data class Grid(
        val bpm: Double,
        val beatSec: Double,
        val eighthSec: Double,
        val loopSeconds: Double,
        val loopSamples: Long,
    )

    fun grid(bpm: Double): Grid {
        val v = sanitize(bpm)
        return Grid(
            bpm = v,
            beatSec = 60.0 / v,
            eighthSec = 30.0 / v,
            loopSeconds = LOOP_EIGHTHS * (30.0 / v),
            loopSamples = (LOOP_EIGHTHS * (30.0 / v) * SAMPLE_RATE).roundToLong(),
        )
    }
}
