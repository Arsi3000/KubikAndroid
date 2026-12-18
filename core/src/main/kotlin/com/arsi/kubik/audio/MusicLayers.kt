package com.arsi.kubik.audio

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/**
 * Слои музыки и интенсивность — чистый порт `01-music/01-music.js`
 * (`setLayer` :275, `pulseLayer` :285, `resetLayers` :291, `updateLayers` :301,
 * `setLayerGain` :139, `stingerDeath` :312, `getIntensity` :327,
 * `setVolume`/`setMuted`/`applyMaster` :104-114).
 *
 * Никакого WebAudio и libGDX: на вход — время и события, на выход — числа.
 * Синтез голосов живёт отдельно в [MusicSynth]; здесь только то, что
 * «надевает» на голос громкость слоя и считает визуальный intensity.
 *
 * ## Порядок применения (важно для точного совпадения с эталоном)
 *
 * 1. Событие вызывается в момент `at` (время AudioContext), а не на шаге сэмпла.
 *    Для `setLayer` точка старта огибающей — **ближайшая целая доля вперёд**
 *    (`b = ceil(beat + 1e-6)`), для `setLayerGain`/`resetLayers` — `at + 0.01`
 *    либо `at + 0.005`. Поэтому громкость слоя меняется не мгновенно, а с
 *    задержкой до следующей доли; см. `01-music.js:278-280`.
 * 2. `cancelScheduledValues(t)` в оригинале ничего не обнуляет: WebAudio
 *    продолжает держать прежнее значение до `t`. Новая огибающая стартует
 *    из прежнего «prev value» в момент `t`. Модель хранит `prev` и `t0` и считает
 *    `target + (prev - target) * exp(-(time - t0) / tau)` — ровно как
 *    WebAudio `setTargetAtTime` (original-runtime.js, param.sample).
 * 3. `updateLayers()` зовётся **до** сэмплирования огибающих в кадре
 *    (`06-physics.js:741` → `scenario-runner.js`), поэтому таймер, истёкший
 *    на текущем шаге, успевает переключить слой.
 * 4. `getIntensity()` зовётся на каждом снимке (`scenario-runner.js:snapshot`),
 *    даже когда полосы не менялись: `runningMax` затухает ×0.999 за вызов,
 *    а `intensity` сглаживается на 15% за вызов.
 *
 * Все числа сняты прогоном живого JS (`tools/layers/layers-reference.json`).
 */
object MusicLayers {

    /** Пять слоёв в порядке объявления `layerBase` (01-music.js:22). */
    val LAYERS: List<String> = listOf("kick", "snare", "hihat", "bass", "lead")

    const val DEFAULT_BPM: Double = 128.0
    const val DEFAULT_VOLUME: Double = 0.7

    /** `tau` для resetLayers/setLayerGain (01-music.js:293, :144). */
    private const val FAST_TAU: Double = 0.02

    /** Длина импульса beatPulse — 150 мс (01-music.js:357). */
    private const val PULSE_SECONDS: Double = 0.15

    /** Затухание плавающего максимума и скорость сглаживания (01-music.js:339, :346). */
    private const val MAX_DECAY: Double = 0.999
    private const val INTENSITY_ALPHA: Double = 0.15

    /**
     * Громкость одного слоя в момент [timeSec].
     *
     * [envelope] — текущее значение параметра усиления; [prev] — значение, с которого
     * стартует новая огибающая; [t0] — когда она стартует; [target]/[tau] — цель
     * и постоянная времени. До `t0` параметр держит [prev], после — экспонента.
     *
     * [tau] nullable: `null` означает «огибающей ещё не было», тогда
     * громкость равна [base]. ровно так ведёт себя заглушка в эталоне, когда
     * `p._seg === null`.
     */
    data class LayerState(
        var base: Double = 1.0,
        var target: Double = 1.0,
        var envelope: Double = 1.0,
        var prev: Double = 1.0,
        var t0: Double = 0.0,
        var tau: Double? = null,
        var untilBeat: Int? = null,
        var timerBase: Double? = null,
    ) {
        /** `target` в эталоне: без сегмента это `layerBase`, иначе цель огибающей. */
        val currentTarget: Double get() = if (tau == null) base else target

        /** `enabled` в эталоне — просто `envelope > 0.001` (scenario-runner.js). */
        val enabled: Boolean get() = envelope > 0.001

        /** Вычисляет огибающую в момент [timeSec] и фиксирует её как текущую. */
        fun sample(timeSec: Double): Double {
            val t = tau
            if (t == null) {
                envelope = base
            } else if (timeSec <= t0) {
                envelope = prev
            } else if (t <= 0.0) {
                envelope = target
            } else {
                // НЕ обрезаем по 0..1: в эталоне envelope = clamp только в snapshot,
                // а само значение огибающей может быть отрицательным при target < start.
                envelope = target + (prev - target) * exp(-(timeSec - t0) / t)
            }
            return envelope
        }

        /**
         * `setTargetAtTime`: стартующая точка — текущее значение параметра
         * (оно уже зафиксировано предыдущим `sample`), цель [newTarget].
         */
        fun setTarget(newTarget: Double, at: Double, newTau: Double) {
            prev = envelope
            target = newTarget
            t0 = at
            tau = newTau
        }
    }

    /** Результат чтения всех пяти слоёв: то, что уходит в микшер. */
    data class LayerVolumes(
        val kick: Double,
        val snare: Double,
        val hihat: Double,
        val bass: Double,
        val lead: Double,
    ) {
        operator fun get(name: String): Double = when (name) {
            "kick" -> kick
            "snare" -> snare
            "hihat" -> hihat
            "bass" -> bass
            "lead" -> lead
            else -> 0.0
        }
    }

    /** Три полосы спектра и импульс доли (01-music.js:327-358). */
    data class Intensity(
        val bass: Double = 0.0,
        val mid: Double = 0.0,
        val high: Double = 0.0,
        val beatPulse: Double = 0.0,
    )

    /**
     * Частотный спектр, поданный на анализатор (байты 0..255 по бинам).
     * Дословно повторяет `Uint8Array(256)` из scenario-runner.js: `setBands`
     * раскладывает значения по бинам 1..7 / 8..46 / 47..186, а `getIntensity`
     * читает их через **пересекающиеся** частотные диапазоны. Поэтому нельзя
     * хранить три независимых числа и раздавать их по приоритету: один и тот
     * же бин должен читаться одинаково для bass, mid и high.
     */
    data class Bands(val hasData: Boolean = false, val bins: IntArray = IntArray(256)) {
        companion object {
            /** Раскладка `setBands` из scenario-runner.js: 1..7, 8..46, 47..186. */
            fun fromValues(bass: Int, mid: Int, high: Int): Bands {
                val a = IntArray(256)
                for (i in 1..7) a[i] = bass
                for (i in 8..46) a[i] = mid
                for (i in 47..186) a[i] = high
                return Bands(true, a)
            }
        }
    }

    /** Частота дискретизации анализатора: `sampleRate / fftSize` = 44100/512. */
    const val HZ_PER_BIN: Double = 44100.0 / 512.0

    /** Диапазоны бинов: bass 1..2, mid 1..24, high 23..93 ( см. ПРАВИЛА §3). */
    private data class BinRange(val from: Int, val to: Int)

    private val BASS_BINS = bins(20.0, 160.0)
    private val MID_BINS = bins(160.0, 2000.0)
    private val HIGH_BINS = bins(2000.0, 8000.0)

    private fun bins(lo: Double, hi: Double): BinRange = BinRange(
        maxOf(1, floor(lo / HZ_PER_BIN).toInt()),
        minOf(255, ceil(hi / HZ_PER_BIN).toInt()),
    )

    /** Серверное состояние: объект потокобезопасен, состояние лежит в [State]. */
    class State(
        var bpm: Double = DEFAULT_BPM,
        /** `startTime` AudioContext: бит = (now - startTime) * bpm / 60. */
        var startTime: Double = 0.0,
        var isPlaying: Boolean = true,
        /** `master` есть только после init(); до него все layer-вызовы — no-op. */
        var initialized: Boolean = true,
        var userVolume: Double = DEFAULT_VOLUME,
        /**
         * Флаг mute. Имя свойства менять нельзя — эталон и тест читают `muted`,
         * поэтому JVM-сеттер переименован, чтобы не столкнуться с `setMuted(m)` ниже.
         */
        @get:JvmName("isMutedFlag")
        @set:JvmName("setMutedFlag")
        var muted: Boolean = false,
        var bands: Bands = Bands(),
    ) {
        val beatTime: Double get() = 60.0 / bpm

        val layers: Map<String, LayerState> = LAYERS.associateWith { LayerState() }

        val timers: MutableMap<String, Pair<Int, Double>> = linkedMapOf()

        private val runningMax = mutableMapOf("bass" to 0.05, "mid" to 0.05, "high" to 0.05)
        private val smooth = mutableMapOf("bass" to 0.0, "mid" to 0.0, "high" to 0.0)

        private var lastWholeBeat: Int? = null
        private var lastBeatAt: Double = 0.0

        /**
         * `getBeatFloat()` из 01-music.js:266-272.
         *
         * Оригинал дословно: `if (!this.ctx || !this.isPlaying) return 0;`.
         * Без `ctx` (до init) и на паузе бит обязан быть 0 — иначе
         * сценарии S27/S35/S36 (no-init) и S33/S34 (пауза) расходятся
         * с эталоном: раннер снимает `beat: 0` на каждом шаге.
         */
        fun beatFloat(nowSec: Double): Double =
            if (!initialized || !isPlaying) 0.0
            else (nowSec - startTime) * bpm / 60.0

        /** `master.gain = muted ? 0 : userVolume` (01-music.js:112-114). */
        fun masterGain(): Double = if (!initialized) Double.NaN else if (muted) 0.0 else userVolume

        /**
         * `setLayer(name, target, atBeat, fadeBeats)` — 01-music.js:275-284.
         *
         * Ловушка: b = ceil(beat + 1e-6), а не ceil(beat). Микрозазор
         * `:278` не даёт «перескочить» границу, если бит почти целый.
         * Ловушка: `t = max(when, now + 0.005)` — время не может быть
         * в прошлом (:280). Ловушка: tau = max(0.01, fadeBeats*beatTime/3)
         * (:283) — при 128 BPM и fade 0.25 это 0.0390625 с.
         */
        fun setLayer(
            name: String,
            target: Double = 1.0,
            nowSec: Double,
            atBeat: Double? = null,
            fadeBeats: Double = 0.25,
        ) {
            if (!initialized) return
            val layer = layers[name] ?: return           // :276 неизвестное имя — no-op
            val v = target.coerceIn(0.0, 1.0)            // :277
            val b = atBeat ?: ceil(beatFloat(nowSec) + 1e-6)  // :278
            val startAt = startTime + b * beatTime        // :279
            val t = max(startAt, nowSec + 0.005)          // :280
            val tau = max(0.01, fadeBeats * beatTime / 3.0)   // :283
            layer.setTarget(v, t, tau)
        }

        /**
         * `pulseLayer(name, beats, target)` — 01-music.js:285-290.
         *
         * Ловушка: untilBeat = **ceil(beat)** + beats, без 1e-6 (:288),
         * причём считается от ближайшей целой доли вперёд, а не от текущей
         * (`pulseLayer('hihat', 2)` при beat=0.213 → untilBeat=3).
         * Ловушка: на выходе возвращаемся к `layerBase[name]`, а не к 1 (:289).
         */
        fun pulseLayer(name: String, beats: Double = 2.0, target: Double = 1.0, nowSec: Double) {
            if (!initialized) return
            val layer = layers[name] ?: return           // :286
            setLayer(name, target, nowSec)               // :287
            val until = ceil(beatFloat(nowSec)).toInt() + beats.toInt()  // :288
            timers[name] = until to layer.base            // :289
            layer.untilBeat = until
            layer.timerBase = layer.base
        }

        /**
         * `resetLayers()` — 01-music.js:291-300: чистит ВСЕ таймеры и
         * возвращает все слои к базам с tau=0.02. Вызывается на старте уровня
         * и в `die()` — после стэнгера, когда музыка уже остановлена.
         */
        fun resetLayers(nowSec: Double) {
            if (!initialized) return
            timers.clear()
            for (layer in layers.values) {
                layer.untilBeat = null
                layer.timerBase = null
                layer.setTarget(layer.base, nowSec + 0.005, FAST_TAU)
            }
        }

        /**
         * `updateLayers()` — 01-music.js:301-311: поить таймеры, для каждого
         * истёкшего (`beat >= untilBeat`) зовём `setLayer(name, base)`.
         * Порядок итерации — как в JS `Object.keys`: порядок вставки; у нас
         * `linkedMapOf` даёт тот же порядок.
         */
        fun updateLayers(nowSec: Double) {
            if (!initialized) return
            val beat = beatFloat(nowSec)
            for (name in timers.keys.toList()) {
                val (until, base) = timers[name] ?: continue
                if (beat >= until) {
                    setLayer(name, base, nowSec)
                    timers.remove(name)
                    layers[name]?.untilBeat = null
                    layers[name]?.timerBase = null
                }
            }
        }

        /**
         * `setLayerGain(name, v)` — 01-music.js:139-147: меняет **базу**
         * слоя и тут же (без привязки к доле) ставит огибающую с tau=0.02
         * и стартом `now + 0.01`, а не `now + 0.005`.
         */
        fun setLayerGain(name: String, v: Double, nowSec: Double) {
            if (!initialized) return
            val layer = layers[name] ?: return
            val value = v.coerceIn(0.0, 1.0)
            layer.base = value
            if (layer.untilBeat != null) layer.timerBase = value
            layer.setTarget(value, nowSec + 0.01, FAST_TAU)
        }

        /** `setVolume(v)` — 01-music.js:104-106; mute при этом не сбрасывается. */
        fun setVolume(v: Double) {
            userVolume = v.coerceIn(0.0, 1.0)
        }

        /** `setMuted(m)` — 01-music.js:108-111; userVolume сохраняется. */
        fun setMuted(m: Boolean) {
            muted = m
        }

        /**
         * `setBands(b, m, h)` — подмена данных анализатора из сценария
         * (`setBands` в scenario-runner.js): бины 1..7 = bass, 8..46 = mid,
         * 47..186 = high. Частота 200 Гц попадает и в bass, и в mid.
         */
        fun setBands(bass: Int, mid: Int, high: Int) {
            bands = Bands.fromValues(bass, mid, high)
        }

        /** Считаем среднее байтов по бинам диапазона [range], делим на 255. */
        private fun band(range: BinRange): Double {
            if (!bands.hasData) return 0.0
            var sum = 0
            var n = 0
            for (i in range.from..range.to) {
                sum += bands.bins.getOrElse(i) { 0 }
                n++
            }
            return if (n == 0) 0.0 else (sum.toDouble() / n) / 255.0
        }

        /**
         * `getIntensity()` — 01-music.js:327-358.
         *
         * Порядок: raw → runningMax (×0.999, старт 0.05) → norm →
         * сглаживание 15% → beatPulse (150 мс после смены целого бита).
         * На паузе beatPulse = 0, даже если isPlaying был выключен.
         *
         * Важно: полосы пересекаются (mid начинается с бина 1, high — с 23),
         * поэтому синус 200 Гц поднимает и bass, и mid — это не ошибка,
         * а дословное поведение оригинала.
         */
        fun getIntensity(nowSec: Double): Intensity {
            val rawBass = band(BASS_BINS)
            val rawMid = band(MID_BINS)
            val rawHigh = band(HIGH_BINS)

            fun step(key: String, raw: Double): Double {
                val mx = max(raw, (runningMax[key] ?: 0.05) * MAX_DECAY)
                runningMax[key] = mx
                val norm = raw / (mx + 0.001)
                val prev = smooth[key] ?: 0.0
                val next = prev + (norm - prev) * INTENSITY_ALPHA
                smooth[key] = next
                return next
            }

            val b = step("bass", rawBass)
            val m = step("mid", rawMid)
            val h = step("high", rawHigh)

            var pulse = 0.0
            if (isPlaying && initialized) {
                val whole = floor(beatFloat(nowSec)).toInt()
                if (whole != lastWholeBeat) {
                    lastWholeBeat = whole
                    lastBeatAt = nowSec
                }
                pulse = max(0.0, 1.0 - (nowSec - lastBeatAt) / PULSE_SECONDS)
            }
            return Intensity(b, m, h, pulse)
        }

        /** Сэмплировать огибающие всех слоёв в момент [timeSec]. */
        fun sampleLayers(timeSec: Double): LayerVolumes {
            val e = layers.values.map { it.sample(timeSec) }
            return LayerVolumes(e[0], e[1], e[2], e[3], e[4])
        }

        /** Итоговая громкость голоса: `voice * layer * master` (ПРАВИЛА §5). */
        fun output(name: String, voice: Double, volumes: LayerVolumes): Double =
            voice * volumes[name] * masterGain()
    }
}
