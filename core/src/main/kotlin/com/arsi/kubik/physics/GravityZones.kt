package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject

/**
 * Гравитационные зоны — порт `updateGravityZones(dt)` из `06-physics.js:670-691`.
 *
 * В порте их не было: объекты типа `gravity` генерировались, рисовались, но игрок
 * пролетал сквозь них, не меняя гравитацию. Уровни, рассчитанные на переворот
 * в воздухе, проходились только за счёт прыжков.
 *
 * ## Что важно не «улучшить»
 *
 * 1. **Портал в кадре отменяет зону целиком.** `if (portalThisFrame) return;` —
 *    причём флаг ставят только порталы: сработавший триггер его не выставляет.
 * 2. **Побеждает ПОСЛЕДНЯЯ подходящая зона в массиве**, а не первая и не «самая узкая»:
 *    в цикле присваивание без `break`.
 * 3. **Вне всех зон цель — `+1`**, всегда. Зона не «запоминается».
 * 4. **Переворот плавный**: `gravityDir` ползёт к `gravityTarget` шагом `dt/0.2*2`,
 *    полный переход 0.2 с. Сама зона `y`, `vy`, `grounded`, `mode` не трогает.
 * 5. `gx2` берётся из `toBeat * pixelsPerBeat`, если `toBeat` задан, иначе `x + w`.
 * 6. Y-границы заданы в экранных координатах и переводятся от земли:
 *    `top = gy - (yBottom || gy)`, `bottom = gy - (yTop || 0)`.
 */
object GravityZones {

    /** Длительность полного переворота, секунд (`0.2` в 06-physics.js:687). */
    const val FLIP_SECONDS: Double = 0.2

    const val PIXELS_PER_BEAT: Double = 200.0
    const val GROUND_HEIGHT: Double = 100.0

    /** Что изменилось — чтобы вызывающий знал, надо ли дёргать индикатор и звук. */
    data class Result(
        val player: PlayerState,
        /** Сработала ли хоть одна зона (в оригинале — для `updateGravityIndicator`). */
        val anyZone: Boolean,
        /** Сколько зон подошло: нужно для отладки и для теста «побеждает последняя». */
        val zonesHit: Int,
    )

    /**
     * @param portalThisFrame сработал ли портал скорости/режима в этом кадре
     * @param playHeight высота игрового поля в px (`window.innerHeight` в оригинале)
     */
    fun update(
        player: PlayerState,
        world: List<WorldObject>,
        portalThisFrame: Boolean,
        dt: Double,
        playHeight: Double,
        pixelsPerBeat: Double = PIXELS_PER_BEAT,
        groundHeight: Double = GROUND_HEIGHT,
        tempo: Tempo = Tempo(),
    ): Result {
        if (portalThisFrame) return Result(player, false, 0)

        var target = 1.0
        var hits = 0
        val gy = playHeight - groundHeight

        for (o in world) {
            if (o.type != "gravity") continue
            if (!o.implemented) continue
            val gx1 = o.x
            val tb = o.toBeat ?: 0.0
            val gx2 = if (tb != 0.0) tb * pixelsPerBeat else o.x + o.w
            if (!(player.x + player.h > gx1 && player.x < gx2)) continue

            // В JS здесь `obj.yBottom || gy` и `obj.yTop || 0` — то есть НОЛЬ тоже
            // считается «не задано» (0 — falsy). Зона с yBottom: 0 покрывает всю высоту,
            // а не вырождается в точку на потолке.
            val yb = o.yBottom ?: 0.0
            val yt = o.yTop ?: 0.0
            val top = if (yb != 0.0) gy - yb else gy - gy
            val bottom = if (yt != 0.0) gy - yt else gy - 0.0
            if (player.y + player.h > top && player.y < bottom) {
                // `dir` в объекте уровня нетипизирован (Any?), в JS это число
                target = (o.dir as? Number)?.toDouble() ?: 1.0
                hits++
            }
        }

        val s = player.copy(gravityTarget = target)
        val step = dt / FLIP_SECONDS
        if (s.gravityDir < s.gravityTarget) {
            s.gravityDir = minOf(s.gravityTarget, s.gravityDir + step * 2.0)
        } else if (s.gravityDir > s.gravityTarget) {
            s.gravityDir = maxOf(s.gravityTarget, s.gravityDir - step * 2.0)
        }
        return Result(s, hits > 0, hits)
    }

    /**
     * `flipGravity()` из `03-fx.js:979-984`: мгновенный переворот, который делают орбы
     * и триггеры. Меняет только направление и цель — `y`, `vy`, `grounded`, `dual`
     * остаются как были.
     */
    fun flip(p: PlayerState): PlayerState {
        val t = -p.gravityTarget
        return p.copy(gravityTarget = t, gravityDir = t)
    }
}
