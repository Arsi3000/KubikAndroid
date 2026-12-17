package com.arsi.kubik.audio

/**
 * Музыкальные часы: «на каком мы бите».
 *
 * Порт `getLevelBeat` / `getBeatFloat` из `01-music/01-music.js`. Оригинал знает
 * три источника времени, и порядок между ними — часть геймплея, а не деталь:
 *
 * 1. **часы трека** — если `<audio>` готов (`readyState >= 2`), у него есть
 *    `duration` и он не на паузе: `beat = currentTime * bpm / 60`. Это
 *    присваивание, а не максимум: бит может отскочить назад, если трек отстал.
 * 2. **накопление по dt** — во всех остальных случаях: `beat += dt * bpm / 60`,
 *    причём `dt = 0` не прибавляет ничего.
 * 3. **ноль** — если трека нет вовсе.
 *
 * Класс чистый: он не знает ни про libGDX, ни про Android. Состояние трека
 * подаётся через [TrackState], поэтому вся логика проверяется в JVM-тестах
 * на эталоне `beat-reference.json`, снятом с настоящего JS.
 *
 * @param levelBpm BPM уровня (`Number(level.bpm) || 128` в оригинале)
 */
class BeatClock(
    levelBpm: Double = DEFAULT_BPM,
    /** Включены ли часы трека (`musicV2`); при `false` всегда идёт накопление. */
    var trackClockEnabled: Boolean = true,
    /** `music.bpm` — BPM процедурки; в оригинале именно он идёт в ветку часов AudioContext. */
    var musicBpm: Double = DEFAULT_BPM,
) {

    /** `levelBpm || 128` — ноль и NaN превращаются в 128, как в JS. null = трека нет. */
    var levelBpm: Double? = sanitize(levelBpm)
        private set

    // --- часы AudioContext: третья ветка оригинала, нужна когда трека нет, а контекст есть
    var ctxTime: Double = 0.0
    var ctxPresent: Boolean = false
    var isPlaying: Boolean = false
    var startTime: Double = 0.0

    /** `levelBpm || 128` без null: для накопления по dt. */
    private fun bpm(): Double = levelBpm ?: DEFAULT_BPM

    /** `fallbackBeat` — наше накопленное значение бита. */
    var fallbackBeat: Double = 0.0
        private set

    /** `gridBpm` — BPM физики; пока всегда равен BPM уровня. */
    var gridBpm: Double? = null
        private set

    /** Есть ли вообще трек: в оригинале это `this.levelAudio != null`. */
    var hasTrack: Boolean = false
        private set

    /**
     * Запуск уровня: как `ensureLevelAudio`.
     * Сбрасывает накопление — новый забег начинается с нулевого бита.
     */
    fun startLevel(bpm: Double?, hasAudio: Boolean = true) {
        hasTrack = hasAudio && trackClockEnabled
        // null = у уровня не задан bpm: трек играет, а накопление идёт от 128
        levelBpm = if (bpm == null) null else sanitize(bpm)
        gridBpm = levelBpm
        fallbackBeat = 0.0
    }

    /**
     * Остановка трека: как `stopLevelAudio`.
     * Внимание: `fallbackBeat` здесь НЕ сбрасывается — только в [startLevel].
     * Это поведение оригинала, и оно проверено сценарием эталона.
     */
    fun stopLevel() {
        hasTrack = false
        levelBpm = null
        gridBpm = null
    }

    /**
     * Бит текущего кадра.
     *
     * @param dt шаг кадра в секундах; `0.0` означает «ничего не прибавлять»
     * @param track состояние трека (null — трека нет)
     */
    fun beat(dt: Double, track: TrackState? = null): Double? {
        // нет трека вовсе — в оригинале это `return null`, а не ноль:
        // вызывающий сам решает, что делать (getBeatFloat в этом случае даёт 0)
        if (!trackClockEnabled || !hasTrack || track == null) return null
        if (track.readyState >= 2 && track.duration != 0.0 && !track.paused) {
            // присваивание: если трек отстал от накопленного, бит отскочит назад
            fallbackBeat = track.currentTime * bpm() / 60.0
            return fallbackBeat
        }
        if (dt != 0.0) fallbackBeat += dt * bpm() / 60.0
        return fallbackBeat
    }

    /**
     * Бит, когда трека нет: накопление по `dt`.
     * Отдельный метод, потому что [beat] в этом случае честно отдаёт null (как оригинал),
     * а игровому циклу нужно число.
     */
    fun beatOrZero(dt: Double, track: TrackState? = null): Double = beat(dt, track) ?: fallbackBeat

    /**
     * `getBeatFloat()`: `dt` всегда 0 — только чтение часов, без накопления.
     * Если трека нет, оригинал уходит в ветку AudioContext и отдаёт 0 — у нас трека
     * нет значит и часов нет, поэтому 0.
     */
    fun beatFloat(track: TrackState? = null): Double =
        beat(0.0, track) ?: ctxBeat()

    /**
     * Ветка часов AudioContext: `(ctx.currentTime - startTime) * music.bpm / 60`.
     * Работает только когда контекст есть и процедурка «играет» — иначе 0.
     * Заметь: здесь именно [musicBpm], а не BPM уровня — так в оригинале.
     */
    fun ctxBeat(): Double =
        if (!ctxPresent || !isPlaying) 0.0 else (ctxTime - startTime) * musicBpm / 60.0

    /** Состояние трека, как его видит оригинал у `<audio>`. */
    data class TrackState(
        val readyState: Int,
        val duration: Double,
        val currentTime: Double,
        val paused: Boolean,
    )

    companion object {
        const val DEFAULT_BPM: Double = 128.0

        /** `Number(x) || 128`: ноль, NaN и отрицательная бесконечность невозможны — отдаём 128. */
        fun sanitize(bpm: Double?): Double =
            if (bpm == null || bpm.isNaN() || bpm == 0.0) DEFAULT_BPM else bpm
    }
}
