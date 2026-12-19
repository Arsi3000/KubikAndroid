package com.arsi.kubik.game

import kotlin.math.floor
import kotlin.math.max

/**
 * Состояния интерфейса и правила переходов — порт того, что в вебе размазано
 * по `04-loop` (пауза), `05-input` (кнопки, Esc, старт забега),
 * `06-physics` (`die`, `processRespawn`) и `12-levels` (загрузка уровня, `nextLevel`).
 *
 * В браузере это набор глобальных флагов (`isRunning`, `paused`, `player.alive`,
 * `respawnAt`, `finishPending`) и DOM-классов; здесь — одна машина состояний.
 * Правила перенесены дословно, включая странности:
 *
 * * **`attempts` при загрузке уровня = 1, а первый старт забега делает 2.** Так в
 *   `loadLevelById` (`attempts = 1`) и в обработчике кнопки «Начать» (`attempts++`).
 *   Первый забег на новом уровне идёт со счётчиком «2» — это не опечатка порта.
 * * **Смерть поднимает `attempts` только вне тренировки** и не поднимает, если
 *   смерть поглотила ячейка (`savedByCell`). Падение с обрыва и шип считаются одинаково.
 * * **Пауза невозможна мёртвому**: в `togglePause` стоит `if (!player.alive ...) return`.
 * * **`resumeFromPause` считает бит из чистого времени паузы**: `fromBeat = pausedElapsed * BPM / 60`,
 *   а не из общего счётчика — иначе после паузы игрок прыгнул бы вперёд на длительность паузы.
 *
 * Класс чистый: ни libGDX, ни Android, ни таймеров — всё проверяется тестами.
 */
class GameState(
    /**
     * BPM уровня. Не `val`: темп задаётся при загрузке карты, а часы и пауза
     * считают от него (`fromBeat = pausedElapsed * bpm / 60`).
     */
    var bpm: Double = 128.0,
    /** `CONFIG.pixelsPerBeat`, нужен только для отчёта о бите. */
    private val pixelsPerBeat: Double = 200.0,
) {

    enum class Phase {
        /** Уровень загружен, но забег не начат: висит меню с кнопкой «Начать». */
        MENU,
        /** Идёт забег: физика шагает, ввод работает. */
        PLAYING,
        /** Пауза из игры (Esc / кнопка / сворачивание окна). */
        PAUSED,
        /** Игрок умер, ждём `respawnAt` (0.6 с в оригинале). */
        DEAD,
        /** Уровень пройден, висит экран финиша со звёздами. */
        FINISH,
    }

    var phase: Phase = Phase.MENU
        private set

    /** Счётчик попыток, как `attempts` в `03-fx`. Виден в HUD и на экране финиша. */
    var attempts: Int = 0
        private set

    /** `respawnAt` — игровое время, когда оживём. 0 = респавн не назначен. */
    var respawnAt: Double = 0.0
        private set

    /** `startTime` забега: от него считается `pausedElapsed`. */
    private var startTime: Double = 0.0

    /** Сколько длился забег на момент паузы — из этого считается бит возврата. */
    var pausedElapsed: Double = 0.0
        private set

    /** Бит, с которого надо продолжить после паузы (или с которого стартовал забег). */
    var startBeat: Double = 0.0
        private set

    /** Жив ли игрок по мнению машины (`player.alive`). */
    val alive: Boolean get() = phase != Phase.DEAD

    /** Идёт ли физика — прямой аналог `isRunning`. */
    val isRunning: Boolean get() = phase == Phase.PLAYING

    /** `paused` в оригинале. */
    val isPaused: Boolean get() = phase == Phase.PAUSED

    /** Звёзды за прохождение: `max(1, 5 - max(0, attempts - 1))` из `showFinishOverlay`. */
    val stars: Int get() = max(1, 5 - max(0, attempts - 1))

    /** Строка звёзд для экрана финиша: `★★★★☆`. */
    fun starsText(): String = "★".repeat(stars) + "☆".repeat(5 - stars)

    // ---------------------------------------------------------------- уровень

    /**
     * Загрузка уровня (`loadLevelById`): попытки сбрасываются в 1, забег не начат.
     * Возврат в меню — сознательно: в вебе после загрузки карты игрок видит
     * карту и кнопку «Начать», а не бегущего персонажа.
     */
    fun loadLevel() {
        attempts = 1
        phase = Phase.MENU
        respawnAt = 0.0
        pausedElapsed = 0.0
        startBeat = 0.0
    }

    /**
     * Нажатие «Начать» (обработчик `startBtn` в `05-input`).
     * Поднимает попытку — так в оригинале, поэтому первый забег на уровне идёт как «2».
     *
     * @param now игровое время (в вебе `music.ctx.currentTime`)
     * @param practice тренировочный режим (`practiceMode`) — там попытки не считаются
     */
    fun start(now: Double, practice: Boolean = false) {
        if (isRunning) return          // в оригинале ранний выход: `if (isRunning) return`
        if (!practice) attempts += 1
        respawnAt = 0.0
        pausedElapsed = 0.0
        startBeat = 0.0
        startTime = now
        phase = Phase.PLAYING
    }

    // ----------------------------------------------------------------- смерть

    /**
     * `die()`: игрок мёртв, назначен момент респавна.
     *
     * @param now игровое время
     * @param savedByCell смерть поглотила ячейка (`hasBuff('cell')`) — попытка не тратится
     * @param practice тренировка: смерти считаются отдельно, `attempts` не растёт
     * @param respawnDelay задержка респавна, в оригинале 0.6 с
     */
    fun die(
        now: Double,
        savedByCell: Boolean = false,
        practice: Boolean = false,
        respawnDelay: Double = 0.6,
    ) {
        if (phase == Phase.DEAD || phase == Phase.FINISH) return   // `if (!player.alive) return`
        if (!practice && !savedByCell) attempts += 1
        phase = Phase.DEAD
        respawnAt = now + respawnDelay
    }

    /**
     * `processRespawn()`: если время пришло — игрок оживает и забег продолжается.
     *
     * @param now игровое время
     * @param practice в тренировке респавн идёт с чекпоинта (`respawnBeat`), иначе с 0
     * @param respawnBeat чекпоинт тренировки
     * @return true, если респавн случился в этом кадре
     */
    fun processRespawn(now: Double, practice: Boolean = false, respawnBeat: Double = 0.0): Boolean {
        if (respawnAt == 0.0) return false
        if (now < respawnAt) return false
        respawnAt = 0.0
        startBeat = if (practice) respawnBeat else 0.0
        startTime = now - startBeat * 60.0 / bpm
        phase = Phase.PLAYING
        return true
    }

    // ------------------------------------------------------------------ пауза

    /** `pauseGame()`: только из идущего забега, повторный вызов ничего не делает. */
    fun pause(now: Double) {
        if (!isRunning) return
        pausedElapsed = now - startTime
        phase = Phase.PAUSED
    }

    /**
     * `togglePause()`: Esc и кнопка паузы. У мёртвого и в меню — ничего.
     * Дословно из оригинала: `if (!player.alive || !isRunning && !paused) return`.
     */
    fun togglePause(now: Double) {
        if (!alive || (!isRunning && !isPaused)) return
        if (isPaused) resume(now) else pause(now)
    }

    /**
     * `resumeFromPause()`: возвращаемся на тот же бит, на котором ушли.
     * `fromBeat = pausedElapsed * BPM / 60` — время паузы в прогресс не идёт.
     */
    fun resume(now: Double) {
        if (!isPaused) return
        phase = Phase.PLAYING
        startBeat = pausedElapsed * bpm / 60.0
        // сдвигаем начало забега так, чтобы «прошло» ровно pausedElapsed
        startTime = now - pausedElapsed
    }

    // ------------------------------------------------------------------ финиш

    /** `showFinishOverlay()`: уровень пройден. */
    fun finish() {
        if (phase == Phase.FINISH) return
        phase = Phase.FINISH
        respawnAt = 0.0
    }

    /** `finishRestart()` — кнопка «Заново» на экране финиша: попытка +1, забег с нуля. */
    fun finishRestart(now: Double, practice: Boolean = false) {
        if (!practice) attempts += 1
        respawnAt = 0.0
        pausedElapsed = 0.0
        startBeat = 0.0
        startTime = now
        phase = Phase.PLAYING
    }

    /**
     * `finishNextLevel()`: сначала пробуем следующий уровень; если его нет —
     * повышаем сложность текущего и перезапускаем (`finishRestart`).
     *
     * @return true, если перешли на следующий уровень (у него `attempts = 1`, ждём «Начать»)
     */
    fun finishNext(now: Double, hasNextLevel: Boolean): Boolean {
        if (hasNextLevel) {
            loadLevel()
            return true
        }
        // сложность повышает вызывающий: она живёт в данных уровня, не в состоянии
        finishRestart(now)
        return false
    }

    /** `hideFinishOverlay()` без запуска — экран финиша закрыт, состояние в меню. */
    fun backToMenu() {
        phase = Phase.MENU
        respawnAt = 0.0
    }

    /** Прогресс по биту — для полосы прохождения (`setLevelProgress`). */
    fun progressPercent(beat: Double, levelBeats: Double): Int {
        if (levelBeats <= 0.0) return 0
        return floor((beat / levelBeats) * 100.0).toInt().coerceIn(0, 100)
    }

    /** Позиция в пикселях для HUD — та же формула, что в оригинале (`beat * pixelsPerBeat`). */
    fun beatToX(beat: Double): Double = beat * pixelsPerBeat
}
