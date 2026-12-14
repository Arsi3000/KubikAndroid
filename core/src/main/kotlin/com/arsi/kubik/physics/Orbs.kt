package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject
import kotlin.math.min

/**
 * Активация орбов — порт `tryActivateOrb()` из `05-input.js:4-45` оригинала.
 *
 * В порте этой ветки не было вовсе: орбы генерировались (по одному на каждые
 * ~15 битов), рисовались жёлтыми квадратиками — и не делали ничего. Нажатие в воздухе
 * просто игнорировалось, то есть кусок уровня, рассчитанный на орб, был непроходим
 * иначе как прыжком с полки.
 *
 * ## Правила, которые легко сделать «лучше» и сломать
 *
 * 1. **Орб съедает нажатие.** `if (type === 'down' && tryActivateOrb()) return;` —
 *    если орб сработал, обычный прыжок не выполняется. Иначе в кубе получался бы
 *    двойной импульс.
 * 2. **Попадание — пересечение AABB, причём строгое.** `>` и `<`, не `>=`.
 *    Орб ровно на касании не срабатывает — так в оригинале.
 * 3. **Первый подходящий в порядке массива уровня**, а не ближайший: порядок в
 *    `level` — это порядок генерации.
 * 4. **Орб помечается собранным до применения эффекта** — повторно не сработает,
 *    даже если эффект не дал ничего (неизвестный цвет).
 * 5. **`purple` в оригинале не существует.** Орб срабатывает как пустой: помечен
 *    собранным, звук и поворот есть, импульса нет. Это баг оригинала, сохранён.
 * 6. **`red` переписывает `vy`, а не прибавляет**: `vy=-1000` → `780`.
 */
object Orbs {

    /** Цвета, которые оригинал обрабатывает. Порядок важен только для читаемости. */
    val KNOWN_COLORS = listOf("yellow", "red", "green", "blue", "dash", "black", "spider")

    /** Что произошло при нажатии. */
    data class Result(
        val hit: Boolean,
        val player: PlayerState,
        /** Новый множитель скорости (меняет только `dash`). */
        val speedMul: Double,
        /** uid сработавшего орба — для звука и частиц. */
        val orbUid: Long = 0,
        val color: String = "",
    ) {
        companion object {
            val MISS = Result(false, PlayerState(), 1.0)
        }
    }

    /**
     * Попытка активировать орб.
     *
     * @param collected уже собранные объекты (множится вызывающим — здесь только проверка)
     * @param ceiling высота потолка мира
     */
    fun tryActivate(
        player: PlayerState,
        world: List<WorldObject>,
        collected: Set<Long>,
        speedMul: Double,
        tempo: Tempo = Tempo(),
        ceiling: Double = 1000.0,
    ): Result {
        for (o in world) {
            if (o.type != "orb") continue
            if (!o.implemented) continue
            if (o.uid in collected) continue
            // строгое пересечение AABB: касание стороной — промах, как в оригинале
            val px = player.x
            val py = player.y
            val ph = player.h
            val pw = player.h          // ширина игрока равна высоте (CONFIG.playerSize)
            if (!((px + pw) > o.x && px < (o.x + o.w) && py < (o.y + o.h) && (py + ph) > o.y)) continue

            var s = player
            var mul = speedMul
            val color = (o.color ?: "").lowercase()

            when (color) {
                // ВАЖНО: у жёлтого, красного и dash знака гравитации НЕТ — в оригинале
                // `player.vy = TEMPO.jumpImpulse` (05-input.js:14). При перевёрнутой
                // гравитации орб всё равно бьёт вверх экрана.
                "yellow" -> { s = s.copy(vy = tempo.jumpImpulse, grounded = false) }
                "red" -> { s = s.copy(vy = tempo.jumpImpulse * 1.5, grounded = false) }
                "green" -> {
                    s = flipGravity(s)
                    s = s.copy(vy = tempo.jumpImpulse * 0.9 * s.gravityDir, grounded = false)
                }
                "blue" -> { s = flipGravity(s) }   // только переворот, vy не трогаем
                "dash" -> {
                    s = s.copy(vy = tempo.jumpImpulse * 0.5, grounded = false)
                    mul = min(1.849, mul * 1.15)    // тот же потолок, что у extreme
                }
                "black" -> {
                    s = flipGravity(s)
                    s = s.copy(vy = tempo.jumpImpulse * 0.6 * s.gravityDir, grounded = false)
                }
                "spider" -> {
                    // прижим к полу или потолку, затем переворот
                    s = if (s.gravityDir > 0) {
                        s.copy(y = ceiling - PhysicsConfig.GROUND_HEIGHT - s.h, vy = 0.0)
                    } else {
                        s.copy(y = 0.0, vy = 0.0)
                    }
                    s = flipGravity(s)
                }
                // purple и пустой цвет: эффекта нет, но орб всё равно считается собранным
                else -> Unit
            }

            // общие действия для любого цвета, включая неизвестный
            s = s.copy(rotation = s.rotation + Math.PI / 2)
            return Result(true, s, mul, o.uid, color)
        }
        return Result.MISS
    }

    /** `flipGravity()`: направление и цель меняются вместе. */
    private fun flipGravity(p: PlayerState): PlayerState =
        p.copy(gravityDir = -p.gravityDir, gravityTarget = -p.gravityTarget)
}
