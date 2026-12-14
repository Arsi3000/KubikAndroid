package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject

/**
 * Пэды и кольца — порт `checkPads` / `checkRings` из оригинала
 * (src/06-physics/06-physics.js:88 и :490).
 *
 * Правила порта, соблюдённые здесь буквально:
 *  - только Double, порядок операций и скобки как в JS;
 *  - хитбокс игрока ПОЛНЫЙ: [x, x+h] × [y, y+h], без отступов. В оригинале
 *    pw = player.w, ph = player.h; в порту ширина равна высоте (см. Collision),
 *    поэтому везде берётся state.h;
 *  - состояние игрока — PlayerState, результат возвращается через copy();
 *  - объекты уровня неизменяемы (val-поля), поэтому мутации оригинала
 *    `obj._used = true` и `obj._cooldownUntil = now + 0.3` возвращаются
 *    в новом списке WorldObject — это тот же эффект, но без побочного изменения;
 *  - никаких GL/Gdx/Android: только чистая логика.
 *
 * ВАЖНО: обе функции в оригинале mutate objects напрямую. Порядок обхода level
 * (по uid) и первое совпадение в checkRings имеют значение — он сохранён.
 */
object PadsRings {

    /** Аналог `TEMPO.jumpImpulse` с базовым BPM 128 (= CONFIG.jumpImpulse). */
    private const val JUMP_IMPULSE: Double = PhysicsConfig.JUMP_IMPULSE

    /** CONFIG.miniScale — во сколько раз сжимается хитбокс фиолетовым падом. */
    private const val MINI_SCALE: Double = 0.6

    /** CONFIG.groundHeight — участвует в расстановке spider-пада. */
    private const val GROUND_HEIGHT: Double = PhysicsConfig.GROUND_HEIGHT

    /** Порог кулдауна колец: now + 0.3 секунды игрового времени AudioContext. */
    private const val RING_COOLDOWN: Double = 0.3

    /**
     * Пэды: автоматический прыжок при касании, один раз за забег.
     * Порт `checkPads(dt)` из 06-physics.js:88.
     *
     * @param state состояние игрока
     * @param world объекты уровня (порядок = порядок uid в оригинале)
     * @param viewportHeight `window.innerHeight`. В оригинале участвует ТОЛЬКО
     *        в визуале (explode) и в расстановке spider-пада:
     *        `gy = window.innerHeight - CONFIG.groundHeight`, затем
     *        `player.y = gravityDir > 0 ? gy - player.h : 0`. Передаётся параметром,
     *        потому что в Android-порте нет DOM. Значение по умолчанию 900 — как
     *        в normalizeObject() и в эталоне.
     * @param speedMul исходный `speedState.mul` — нужен dash-палу, который
     *        умножает его на 1.15 (в оригинале это отдельный глобальный объект).
     * @return обновлённая пара (игрок, объекты). Объекты меняются только у пада,
     *         у которого сработал `_used`.
     */
    fun checkPads(
        state: PlayerState,
        world: List<WorldObject>,
        viewportHeight: Double = 900.0,
        speedMul: Double = 1.0,
    ): PadResult {
        var p = state
        val px = p.x
        val py = p.y
        val pw = p.h
        val ph = p.h
        val gy = viewportHeight - GROUND_HEIGHT
        val changed = HashMap<Long, WorldObject>()
        val objects = ArrayList<WorldObject>(world.size)
        var currentSpeedMul = speedMul

        for (obj in world) {
            var o = obj
            if (o.type != "pad" || !o.implemented || o._used == true) {
                objects += o
                continue
            }
            // Полное пересечение прямоугольников, строго как в оригинале.
            if ((px + pw) <= o.x || px >= (o.x + o.w)) {
                objects += o
                continue
            }
            if (py >= (o.y + o.h) || (py + ph) <= o.y) {
                objects += o
                continue
            }

            // СТРАННОСТЬ ОРИГИНАЛА СОХРАНЕНА: _used ставится ДО применения эффекта.
            // Если эффект выбросит исключение, пад всё равно считается использованным.
            o = o.copy(_used = true)
            changed[o.uid] = o

            when (o.color) {
                "yellow" -> {
                    p = p.copy(vy = JUMP_IMPULSE * 1.5, grounded = false)
                }
                "red" -> {
                    // ПЛАН 8 / B: супер-прыжок
                    p = p.copy(vy = JUMP_IMPULSE * 2.2, grounded = false)
                }
                "purple" -> {
                    // Мини + небольшой прыжок. Оригинал зовёт applyPlayerSize(true):
                    // player.mini = true; player.w = player.h = size * miniScale(0.6).
                    val s = PhysicsConfig.PLAYER_SIZE * MINI_SCALE
                    p = p.copy(mini = true, h = s, vy = JUMP_IMPULSE * 0.85, grounded = false)
                }
                "blue" -> {
                    // flipGravity(): меняется ТОЛЬКО гравитация, grounded НЕ трогается.
                    p = flipGravity(p)
                }
                "dash" -> {
                    // speedState.mul — не часть PlayerState. Возвращаем отдельным полем.
                    p = p.copy(vy = JUMP_IMPULSE * 2, grounded = false)
                    currentSpeedMul = minOf(1.849, currentSpeedMul * 1.15)
                }
                "black" -> {
                    // flipGravity(), затем импульс в сторону НОВОЙ гравитации.
                    // grounded тоже не трогается — странность оригинала.
                    p = flipGravity(p)
                    p = p.copy(vy = JUMP_IMPULSE * 0.8 * p.gravityDir)
                }
                "spider" -> {
                    // Сначала поставить Y по СТАРОЙ гравитации, потом перевернуть.
                    p = p.copy(y = if (p.gravityDir > 0) gy - p.h else 0.0)
                    p = flipGravity(p)
                }
                else -> Unit
            }
            // music.sfx('jump') и explode(...) — визуал/звук, в чистом порте опущены.
            objects += o
        }
        return PadResult(p, objects, changed, currentSpeedMul)
    }

    /**
     * Кольца/порталы: телепорт по toId.
     * Порт `checkRings()` из 06-physics.js:490.
     *
     * @param state состояние игрока
     * @param world объекты уровня
     * @param now игровое время (`music.ctx.currentTime`), секунды
     * @param alive флаг `player.alive`. В PlayerState его нет, поэтому отдельный
     *        параметр (по умолчанию true) — ровно та же проверка, что в оригинале.
     * @param ctxEnabled аналог `!!music.ctx`: если false, функция сразу возвращает
     *        состояние без изменений (как при выключенном AudioContext).
     */
    fun checkRings(
        state: PlayerState,
        world: List<WorldObject>,
        now: Double,
        alive: Boolean = true,
        ctxEnabled: Boolean = true,
    ): RingResult {
        if (!alive || !ctxEnabled) return RingResult(state, world, emptyMap())
        val changed = HashMap<Long, WorldObject>()

        for (obj in world) {
            // СТРАННОСТЬ ОРИГИНАЛА СОХРАНЕНА: implemented здесь НЕ проверяется.
            if (obj.type != "ring" || obj.id == null || obj.id == 0.0) continue
            if (now < (obj._cooldownUntil ?: 0.0)) continue
            val toId = obj.toId
            if (toId == null || toId == 0.0) continue  // console.warn в оригинале

            val cx = obj.x + obj.w / 2
            val cy = obj.y + obj.h / 2
            val dx = (state.x + state.h / 2) - cx
            val dy = (state.y + state.h / 2) - cy
            if (dx * dx + dy * dy > obj.radius!! * obj.radius!!) continue

            // В оригинале ищется кольцо с id === obj.toId (НЕ obj.id!).
            val exit = world.find { r ->
                val rid = (r.id as? Number)?.toDouble()
                    ?: (r.id as? String)?.toDoubleOrNull()
                    ?: 0.0
                r.type == "ring" && rid == toId && r !== obj
            }
            if (exit == null) continue  // console.warn в оригинале

            val keepVy = state.vy
            var p = state.copy(
                y = exit.y + exit.h / 2 - state.h / 2,
                vy = keepVy,
                grounded = false,
            )
            // `_cooldownUntil = exit._cooldownUntil = now + 0.3`
            val cd = now + RING_COOLDOWN
            val from = obj.copy(_cooldownUntil = cd)
            val to = exit.copy(_cooldownUntil = cd)
            changed[from.uid] = from
            changed[to.uid] = to

            val objects = world.map { when (it.uid) {
                from.uid -> from
                to.uid -> to
                else -> it
            } }
            // music.sfx('relic'), screenShake и два explode — визуал, опущены.
            return RingResult(p, objects, changed)   // break после первого кольца
        }
        return RingResult(state, world, emptyMap())
    }

    /** Аналог `flipGravity()` из 03-fx/03-fx.js:979. */
    private fun flipGravity(p: PlayerState): PlayerState {
        val target = -p.gravityTarget
        return p.copy(gravityTarget = target.toDouble(), gravityDir = target.toDouble())
    }

    data class PadResult(
        val player: PlayerState,
        val objects: List<WorldObject>,
        val changed: Map<Long, WorldObject>,
        val speedMul: Double,
    )

    data class RingResult(
        val player: PlayerState,
        val world: List<WorldObject>,
        val changed: Map<Long, WorldObject>,
    )
}
