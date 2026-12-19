package com.arsi.kubik.game

import com.arsi.kubik.physics.PhysicsConfig

/**
 * Обёртка режима практики, готовая к вставке в игровой цикл `KubikGame.stepGame`.
 *
 * Чистая логика: только `Double`, `Int`, `String` и `Boolean` на входе/выходе,
 * ни libGDX, ни Android, ни таймеров. Всё, что нужно для расстановки чекпоинтов,
 * снимка режима, респавна и звёзд, берётся из уже готового [Practice] — здесь
 * нет ни одного дублированного правила.
 *
 * Соответствие оригиналу:
 *
 * * `practiceMode`, `deathsInPractice`, `checkpoints`, `reachedCheckpoint`,
 *   `respawnBeat`, `respawnSnapshot` живут в [Practice.State] — это те же поля,
 *   что в `03-fx.js:304-310` и `03-fx.js:759-821`.
 * * `onDeath` — пара `die()` (`06-physics.js:555-578`) + `processRespawn()`
 *   (`06-physics.js:583-591`): в практике растёт `deathsInPractice`, а не
 *   `attempts`; точка рестарта — `respawnBeat`, а не место смерти.
 * * `onCheckpointReached` — дословно `06-physics.js:743-757`: берётся последний
 *   чекпоинт, пройденный за кадр, с допуском `1e-6`; уже пройденные не считаются.
 * * `reset` — новый забег: счётчики обнуляются, но список чекпоинтов и флаг
 *   практики сохраняются (как при повторном `startRun` на том же уровне).
 *
 * ВАЖНО: обёртка не двигает игрока сама. Она возвращает X респавна; снимок
 * режима снимает вызывающий через `Practice.snapshotMode(player)` и отдаёт его
 * в `Practice.resetPlayer(...)`, который сам обновляет `respawnSnapshot` —
 * ровно так, как это делает оригинал в `03-fx.js:1037-1041`.
 */
class PracticeRun(
    /** `CONFIG.pixelsPerBeat`, нужен только для перевода бита респавна в X. */
    private val pixelsPerBeat: Double = PhysicsConfig.PIXELS_PER_BEAT,
    /** Начальное значение `practiceMode`. */
    enabled: Boolean = false,
    /** Уже расставленные чекпоинты в битах (результат `Practice.buildCheckpoints`). */
    checkpoints: List<Double> = emptyList(),
) {
    /** Единый источник правды practice-состояния — без копий полей. */
    private var state: Practice.State = Practice.State(
        checkpoints = checkpoints,
        practiceMode = enabled,
    )

    /** `attempts` из `03-fx.js`: практика его НЕ трогает. */
    var attempts: Int = 0
        private set

    /**
     * Смертей с текущего чекпоинта. В оригинале отдельного счётчика нет:
     * `deathsInPractice` растёт за весь сеанс и обнуляется только при включении
     * практики (`13-trainer.js:65-69`). Это поле — удобный HUD-срез; полный
     * оригинальный счётчик доступен как [deathsInPractice].
     */
    var deathsSinceCheckpoint: Int = 0
        private set

    /** Уровень пройден — выставляется в точке `showFinishOverlay`. */
    var levelPassed: Boolean = false
        private set

    /** `practiceMode` (`03-fx.js:304`). */
    val isPracticeMode: Boolean get() = state.practiceMode

    /** Индекс последнего достигнутого чекпоинта, `-1` — ни одного. */
    val checkpointIndex: Int get() = state.reachedCheckpoint

    /** Сколько чекпоинтов на уровне. */
    val checkpointCount: Int get() = state.checkpoints.size

    /** Бит, с которого рестартуем в практике (`respawnBeat`). */
    val respawnBeat: Double get() = Practice.respawnFrom(state).fromBeat

    /** X респавна без вызова [onDeath] — для отрисовки/тестов. */
    val respawnX: Double get() = respawnBeat * pixelsPerBeat

    /** Оригинальный счётчик смертей в практике — не влияет на звёзды. */
    val deathsInPractice: Int get() = state.deathsInPractice

    /** Снимок `{mode, gravityDir}` на момент чекпоинта; `null` = с бита 0. */
    val respawnSnapshot: Practice.ModeSnapshot? get() = Practice.respawnFrom(state).snapshot

    /**
     * Включить/выключить практику. `13-trainer.js:65-69`: при включении
     * `deathsInPractice` обнуляется — это единственное место, где он сбрасывается.
     */
    fun setEnabled(on: Boolean) {
        if (state.practiceMode == on) return
        state = state.copy(practiceMode = on, deathsInPractice = 0)
        deathsSinceCheckpoint = 0
    }

    /**
     * Нажатие «Начать» (`05-input.js`): `attempts++` только в обычном забеге.
     * В практике первая попытка не тратится, как в оригинале.
     */
    fun onStart() {
        if (!state.practiceMode) attempts += 1
    }

    /**
     * Смерть игрока — возвращает X, куда его надо поставить после респавна.
     *
     * @param playerX место смерти в мире. Оригиналу оно не нужно: `die()` не меняет
     *   `respawnBeat`, а `processRespawn()` берёт `fromBeat = practiceMode ? respawnBeat : 0`
     *   и считает `x = (fromBeat || 0) * pixelsPerBeat` (`03-fx.js:990`). Параметр
     *   оставлен в сигнатуре, чтобы точка вставки в `stepGame` не тянула лишних полей.
     * @return X респавна: бит чекпоинта × `pixelsPerBeat`, либо `0.0` вне практики.
     *
     * Что сбрасывается: сам чекпоинт НЕ сбрасывается — в практике смерть возвращает
     * игрока к последнему чекпоинту, а не в начало. Обнуление `y/vy`, режима и
     * гравитации делает `Practice.resetPlayer(...)`; баффы при респавне с чекпоинта
     * сохраняются (`03-fx.js:1002-1003`), неуязвимость `now + 2` ставится только
     * когда `fromBeat > 0`. Здесь же меняются только счётчики.
     */
    @Suppress("UNUSED_PARAMETER")
    fun onDeath(playerX: Double): Double {
        // Респавн идёт по биту чекпоинта, а не по месту смерти (см. KDoc).
        if (state.practiceMode) {
            // 06-physics.js:570-574 — deathsInPractice++, attempts не трогаем
            state = state.copy(deathsInPractice = state.deathsInPractice + 1)
        } else {
            attempts += 1
        }
        deathsSinceCheckpoint += 1

        // 06-physics.js:587-590 → Practice.respawnFrom(): fromBeat = respawnBeat | 0
        val fromBeat = Practice.respawnFrom(state).fromBeat
        // 03-fx.js:990 — `(fromBeat || 0) * pixelsPerBeat`; при 0 даёт ровно 0.0
        return if (fromBeat == 0.0) 0.0 else fromBeat * pixelsPerBeat
    }

    /**
     * Пересечение чекпоинтов за кадр. Не чаще оригинала: [Practice.crossCheckpoints]
     * идёт от `reachedCheckpoint + 1`, берёт последний подходящий и сравнивает с
     * `beat + 1e-6`. Повторный вызов на том же бите ничего не меняет.
     */
    fun onCheckpointReached(beat: Double) {
        val next = Practice.crossCheckpoints(state, beat)
        if (next.reachedCheckpoint == state.reachedCheckpoint) return
        state = next
        // новый чекпоинт — отсчёт смертей начинается заново
        deathsSinceCheckpoint = 0
    }

    /**
     * Вариант с обязательным в оригинале снимком режима (`03-fx.js:753`):
     * `Practice.crossCheckpoints` намеренно оставляет `respawnSnapshot` вызывающему,
     * поэтому сразу после пересечения нужно снять `{mode, gravityDir}` с игрока.
     * Принимает примитивы, чтобы обёртка не зависела от `PlayerState`.
     */
    fun onCheckpointReached(beat: Double, mode: String, gravityDir: Double) {
        onCheckpointReached(beat)
        if (state.reachedCheckpoint >= 0) {
            state = state.copy(respawnSnapshot = Practice.ModeSnapshot(mode, gravityDir))
        }
    }

    /** Прямая установка снимка — для вызова в точке `snapshotMode()`. */
    fun setCheckpointSnapshot(mode: String, gravityDir: Double) {
        state = state.copy(respawnSnapshot = Practice.ModeSnapshot(mode, gravityDir))
    }

    /** Новый забег: `Practice.State()` с теми же чекпоинтами и режимом. */
    fun reset() {
        state = Practice.State(
            checkpoints = state.checkpoints,
            practiceMode = state.practiceMode,
        )
        attempts = 0
        deathsSinceCheckpoint = 0
        levelPassed = false
    }

    /** Точка `showFinishOverlay` в `KubikGame.stepGame`. */
    fun onLevelFinished() {
        levelPassed = true
    }

    /**
     * Короткая строка для HUD. Формат из задания: «чекпоинт 3 · смертей 2».
     * Номер чекпоинта — `max(0, reachedCheckpoint + 1)`, как в `cpCountEl`
     * (`03-fx.js:834`): до первого чекпоинта показывается `1`, а не `0`.
     * Вне практики — `—`, как `checkpointLabel` в оригинале.
     */
    fun hudText(): String {
        if (!state.practiceMode) return "—"
        val number = maxOf(0, state.reachedCheckpoint + 1)
        return "чекпоинт $number · смертей $deathsSinceCheckpoint"
    }

    /** Счётчик `1/7` для компактного HUD — напрямую из [Practice]. */
    fun checkpointLabel(): String = Practice.checkpointLabel(state)

    /** Звёзды по попыткам: практика их не портит (`Practice.stars`). */
    fun stars(): Int = Practice.stars(attempts)
}
