package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject

/**
 * Порталы: смена режима и множителя скорости по пересечению.
 *
 * Порт `checkPortals()` из `06-physics.js:595-623` и `setMode()` из `03-fx.js:954-972`.
 *
 * До этого порталы в порте **не работали вовсе**: генератор ставит их в уровень
 * (`LevelGen` пишет `mode = "ship"`/`"ball"`), а `Collision.check` их просто пропускал.
 * В итоге игрок весь уровень бежал кубом там, где оригинал летит кораблём или катится
 * шаром — то есть половина замысла уровня пропадала.
 *
 * Три правила, каждое важно:
 *
 * 1. **Срабатывание — по пересечению X, а не по пересечению прямоугольников.**
 *    `obj.x > prevX && obj.x <= player.x`: портал срабатывает ровно в том кадре, когда
 *    игрок его переступил. Проверка прямоугольников сработала бы и на «стою внутри»,
 *    и после телепорта — а портал должен пропустить игрока насквозь.
 * 2. **Порядок ветвей: сначала скорость, потом режим.** У портала может быть и то и другое,
 *    но в оригинале ветка `if (obj.speed)` возвращает управление раньше, чем `obj.mode`.
 * 3. **`setMode` сбрасывает вертикальную скорость и гравитацию.** Иначе игрок влетал бы
 *    в режим корабля с накопленной скоростью падения и мгновенно разбивался о потолок.
 *    `grounded` у летающих режимов — false, у остальных true.
 */
object Portals {

    /** `SPEED_STEPS` из `03-fx.js:263`. */
    val SPEED_STEPS: List<Pair<String, Double>> = listOf(
        "slow" to 0.807,
        "normal" to 1.000,
        "fast" to 1.243,
        "veryfast" to 1.502,
        "extreme" to 1.849,
    )

    /** `CONFIG.miniScale` из `02-dom-state.js:155`. */
    const val MINI_SCALE: Double = 0.6

    /** Режимы, в которых игрок не стоит на земле. `setMode`, строка 963. */
    private val AIRBORNE = setOf("ship", "ufo", "wave", "swing", "robot")

    /**
     * Что случилось при пересечении порталов за кадр.
     *
     * @param player игрок после применения порталов
     * @param speedMul новый множитель скорости
     * @param fired uid сработавших порталов (для звука и эффектов)
     * @param modeChanged режим сменился — нужен звук `mode`
     */
    data class Result(
        val player: PlayerState,
        val speedMul: Double,
        val fired: List<Long> = emptyList(),
        val modeChanged: Boolean = false,
    )

    /**
     * Проверить порталы между [prevX] и текущей позицией игрока.
     *
     * @param now игровое время (для звука не нужно, но пригодится для эффектов)
     */
    fun check(
        player: PlayerState,
        prevX: Double,
        world: List<WorldObject>,
        speedMul: Double,
        now: Double = 0.0,
    ): Result {
        var p = player
        var mul = speedMul
        val fired = ArrayList<Long>()
        var modeChanged = false

        for (obj in world) {
            if (obj.type != "portal") continue
            // ровно пересечение: портал слева от игрока, но правее, чем он был в прошлом кадре
            if (!(obj.x > prevX && obj.x <= p.x)) continue
            fired += obj.uid

            val speedName = (obj.speed as? String)
            if (speedName != null) {
                val step = SPEED_STEPS.firstOrNull { it.first == speedName }
                if (step != null && step.second != mul) {
                    mul = step.second
                    modeChanged = true   // в оригинале здесь тоже `music.sfx('mode')`
                }
                continue                  // ветка скорости возвращается раньше режима
            }
            // D7 (найдено эталоном агента): в оригинале ветка `else if (obj.mode)` —
            // портал без `mode` и без `speed` только «считается пересечённым» и ничего не меняет.
            // Раньше здесь стояло `?: "cube"`, и пустой портал сбрасывал игрока в куб.
            val mode = obj.mode as? String ?: continue
            if (mode == "dual") {
                // `obj.mode === 'dual'` → `player.dual = true` (06-physics.js:614-616).
                // Второго игрока нет: флаг только для отрисовки зеркальной иконки
                // (07-render.js:1386-1402) и сбрасывается лишь полным рестартом.
                // Если у портала есть И speed, и mode — срабатывает ветка speed выше,
                // и dual не включается: так в оригинале.
                p = p.copy(dual = true)
                continue
            }
            if (mode == "mini" || mode == "full") {
                // `applyPlayerSize()` из `03-fx.js:948-952`: не только флаг, но и хитбокс —
                // `player.w = player.h = playerSize * (mini ? 0.6 : 1)`. Без этого мини-куб
                // рисовался маленьким, а сталкивался как обычный.
                p = applySize(p, mode == "mini")
                continue
            }
            val next = modeOf(mode)
            if (next == null || p.mode == next) continue
            p = applyMode(p, next)
            modeChanged = true
        }
        return Result(p, mul, fired, modeChanged)
    }

    /** Строка режима из объекта → `PlayerMode`. Неизвестное имя — null (портал ничего не делает). */
    fun modeOf(name: String): PlayerMode? = when (name) {
        "cube" -> PlayerMode.CUBE
        "ship" -> PlayerMode.SHIP
        "ball" -> PlayerMode.BALL
        "ufo" -> PlayerMode.UFO
        "robot" -> PlayerMode.ROBOT
        "spider" -> PlayerMode.SPIDER
        "wave" -> PlayerMode.WAVE
        "swing" -> PlayerMode.SWING
        else -> null
    }

    /** `setMode()` из `03-fx.js:954-972`, в части, которая влияет на физику. */
    fun applyMode(p: PlayerState, mode: PlayerMode): PlayerState = p.copy(
        mode = mode,
        vy = 0.0,
        gravityDir = 1.0,
        gravityTarget = 1.0,
        holding = false,
        grounded = mode.name.lowercase() !in AIRBORNE,
        rotation = 0.0,
        spiderLock = 0.0,
        holdStart = 0.0,
        // `holdElapsed` НЕ сбрасывается: в оригинале `setMode` (`03-fx.js:954-978`) его
        // не трогает, а в порте он копит бонус удержания робота (`PhysicsCore`).
        // Эталон агента (сценарий F03) поймал лишний сброс.
        waveElapsed = 0.0,
    )

    /** `applyPlayerSize()` из `03-fx.js:948-952`. */
    fun applySize(p: PlayerState, mini: Boolean): PlayerState {
        val size = PhysicsConfig.PLAYER_SIZE * (if (mini) MINI_SCALE else 1.0)
        return p.copy(mini = mini, h = size)
    }
}
