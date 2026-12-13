package com.arsi.kubik.game

/**
 * Обучение новичка: подсказка «Тап / Space — прыжок».
 *
 * Порт `tutorialDeaths / tutorialShown / showTutorial / hideTutorial` из оригинала
 * (`02-dom-state.js:53-64`, `06-physics.js:576-579`, `05-input.js:60`).
 *
 * Правила перенесены дословно, и два из них неочевидны:
 *
 * 1. **Считаются только смерти в начале уровня** — `player.x < 16 * pixelsPerBeat`
 *    (16 бит от старта). Дальше игрок уже понял, что прыгать надо.
 * 2. **Скрытие подсказки не сбрасывает счётчик смертей.** `hideTutorial()` ставит
 *    `tutorialShown = false`, но `tutorialDeaths` остаётся. Поэтому следующая смерть
 *    в начале уровня показывает подсказку снова — без ещё одной смерти. Полный сброс
 *    (`tutorialDeaths = 0`) бывает только при новом забеге.
 *
 * Это не мелочь: если «починить» пункт 2 и обнулять счётчик при скрытии, новичок
 * после первого же прыжка перестанет получать подсказку и застрянет на первом шипе.
 */
class Tutorial(
    /** `CONFIG.pixelsPerBeat` */
    private val pixelsPerBeat: Double = 200.0,
    /** `16 * CONFIG.pixelsPerBeat` — до какого бита смерть считается «в начале». */
    private val deathZone: Double = 16.0 * pixelsPerBeat,
    /** `tutorialDeaths >= 2` */
    private val threshold: Int = 2,
) {

    /** Сколько раз игрок умер в начале уровня. */
    var deaths: Int = 0
        private set

    /** Подсказка на экране (`tutorialShown`). */
    var shown: Boolean = false
        private set

    /** Текст подсказки или null. */
    var hint: String? = null
        private set

    /**
     * Смерть игрока. Вызывается из того же места, где в оригинале `die()`.
     *
     * @param x позиция игрока по горизонтали в пикселях мира
     * @param practice тренировка: там обучение не показывается (как в оригинале)
     */
    fun onDeath(x: Double, practice: Boolean = false) {
        if (practice) return
        if (x >= deathZone) return
        deaths++
        if (deaths >= threshold && !shown) {
            shown = true
            hint = HINT_JUMP
        }
    }

    /** Игрок прыгнул: `if (tutorialShown) hideTutorial()`. Счётчик НЕ сбрасывается. */
    fun onJump() {
        if (!shown) return
        shown = false
        hint = null
    }

    /** Новый забег: полный сброс — `tutorialDeaths = 0; hideTutorial()`. */
    fun resetOnNewRun() {
        deaths = 0
        shown = false
        hint = null
    }

    companion object {
        /** Текст подсказки — дословно из оригинала. */
        const val HINT_JUMP: String = "Тап / Space — прыжок"
    }
}
