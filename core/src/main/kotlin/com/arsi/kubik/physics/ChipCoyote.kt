package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject
import kotlin.math.PI
import kotlin.math.round
import kotlin.math.sin

/**
 * Чип-бафф и coyote time — порт двух механик из оригинального JS Kubil.
 *
 * Источники (проверены по исходнику, не по описанию):
 *  - `src/06-physics/06-physics.js:426` — ветка `block` в `checkCollisions`:
 *    `if (hasBuff('chip') && useBuff('chip')) { obj.implemented = false; …; continue; }`.
 *    ЧИП — это НЕ отдельный объект уровня, а счётчик `player.activeBuffs.chip`.
 *    Заряд даёт реликвия с `key === 'chip'` (первая в RELICS, `rIdx = 0`),
 *    тратится на первом же блоке, с которым пересекся игрок.
 *  - `src/02-dom-state/02-dom-state.js:214` — RELICS/newBuffs/hasBuff/useBuff/relicInfo.
 *  - `src/06-physics/06-physics.js:145` — coyote в кубической ветке
 *    `updatePlayerPhysics`: `coyoteUntil = now + 0.1`,
 *    `canHop = grounded || (now < coyoteUntil && vy <= 0)`, сброс в 0 после прыжка.
 *  - `src/03-fx/03-fx.js:838` — инициализация `player.coyoteUntil = 0`.
 *
 * Правила порта, соблюдённые буквально:
 *  - только Double для всех физических величин; порядок операций и скобки как в JS;
 *  - хитбокс игрока полный: `[x, x+h] × [y, y+h]`, без отступов;
 *  - состояние игрока возвращается через `copy()`; [`PlayerState`] НЕ расширяется;
 *  - новых полей в `PlayerState` нет: `activeBuffs`, `coyoteUntil`, `alive`,
 *    `slowUntil`, `slowCharged` хранятся отдельными параметрами/результатами;
 *  - объекты уровня неизменяемы, поэтому `obj.implemented = false` возвращается
 *    новым списком `WorldObject`;
 *  - никаких Gdx/GL/Android/DOM/звука/таймеров.
 *
 * Имена `checkCollisions` и `cubeStep` совпадают с полем `func` в
 * `tools/physics/chip-coyote-reference.json`, поэтому Kotlin-тест может
 * сравнивать результат с эталоном напрямую.
 */
object ChipCoyote {

    /** RELICS из 02-dom-state.js. Порядок важен: chip — первый. */
    private val RELIC_KEYS = listOf("chip", "key", "core", "cell", "sign", "clover")

    /**
     * Аналог `newBuffs()` — все шесть зарядов, как в оригинале.
     *
     * Double, а не Int: в JS заряд может быть дробным (`chip: 0.5` — так его
     * выставляет сценарий эталона), и `hasBuff` проверяет `> 0`, а `useBuff`
     * вычитает ровно 1. С Int дробный заряд округлился бы до нуля и блок не сломался.
     */
    data class Buffs(
        val chip: Double = 0.0,
        val key: Double = 0.0,
        val core: Double = 0.0,
        val cell: Double = 0.0,
        val sign: Double = 0.0,
        val clover: Double = 0.0,
    ) {
        /** Порт `hasBuff(k)`; в JS проверка `(obj && obj[k]) > 0`. */
        fun has(name: String): Boolean = when (name) {
            "chip" -> chip > 0
            "key" -> key > 0
            "core" -> core > 0
            "cell" -> cell > 0
            "sign" -> sign > 0
            "clover" -> clover > 0
            else -> false
        }

        /** Порт `useBuff(k)`: decrement ТОЛЬКО если заряд есть. */
        fun use(name: String): Pair<Boolean, Buffs> = when {
            !has(name) -> false to this
            name == "chip" -> true to copy(chip = chip - 1.0)
            name == "key" -> true to copy(key = key - 1.0)
            name == "core" -> true to copy(core = core - 1.0)
            name == "cell" -> true to copy(cell = cell - 1.0)
            name == "sign" -> true to copy(sign = sign - 1.0)
            name == "clover" -> true to copy(clover = clover - 1.0)
            else -> false to this
        }

        fun grant(name: String): Buffs = when (name) {
            "chip" -> copy(chip = chip + 1)
            "key" -> copy(key = key + 1)
            "core" -> copy(core = core + 1)
            "cell" -> copy(cell = cell + 1)
            "sign" -> copy(sign = sign + 1)
            "clover" -> copy(clover = clover + 1)
            else -> this
        }
    }

    /** Что произошло в кадре — для отладки и сопоставления с JS. */
    enum class Event { NONE, DEATH, LAND, CEILING, STOMP, CHIP_BREAK, PICKUP }

    data class CollisionResult(
        val player: PlayerState,
        val objects: List<WorldObject>,
        val buffs: Buffs,
        val alive: Boolean,
        val coyoteUntil: Double,
        val slowUntil: Double,
        val slowCharged: Boolean,
        val collected: Set<Long>,
        val relicCombo: Int,
        val event: Event,
    )

    data class StepResult(
        val player: PlayerState,
        val buffs: Buffs,
        val coyoteUntil: Double,
        val slowUntil: Double,
        val slowCharged: Boolean,
    )

    /**
     * Порт `checkCollisions(dt)` (06-physics.js:358) — только физическая часть.
     *
     * @param state состояние игрока
     * @param world объекты уровня; обход идёт В ПОРЯДКЕ СПИСКА, как `for (const obj of level)`
     * @param buffs заряды (`player.activeBuffs`) — отдельно, т.к. поля нет в PlayerState
     * @param dt шаг времени
     * @param now `music.ctx.currentTime` — используется для coyote/slow
     * @param alive `player.alive` — отдельным параметром (поля нет в PlayerState)
     * @param coyoteUntil текущий `player.coyoteUntil`
     * @param slowUntil текущий `player.slowUntil`
     * @param slowCharged текущий `player.slowCharged`
     * @param collected уже собранные uid (аналог `collectedCoins`)
     * @param relicCombo текущий счётчик реликвий
     * @param beat доля бита — только для качания `spike_chain`, как в оригинале
     */
    fun checkCollisions(
        state: PlayerState,
        world: List<WorldObject>,
        buffs: Buffs = Buffs(),
        dt: Double,
        now: Double,
        alive: Boolean = true,
        coyoteUntil: Double = 0.0,
        slowUntil: Double = 0.0,
        slowCharged: Boolean = false,
        collected: Set<Long> = emptySet(),
        relicCombo: Int = 0,
        beat: Double = 0.0,
    ): CollisionResult {
        // СТРАННОСТЬ ОРИГИНАЛА СОХРАНЕНА: мёртвый игрок НЕ собирает предметы —
        // первая строка checkCollisions: `if (!player.alive) return;`.
        if (!alive) {
            return CollisionResult(state, world, buffs, false, coyoteUntil,
                                   slowUntil, slowCharged, collected, relicCombo, Event.NONE)
        }

        val px = state.x
        val py = state.y
        val pw = state.h          // в оригинале pw = player.w; в порте w == h
        val ph = state.h
        var p = state
        var b = buffs
        var isAlive = true
        var coy = coyoteUntil
        var slowT = slowUntil
        var slowC = slowCharged
        var combo = relicCombo
        val got = LinkedHashSet<Long>(collected)
        val brokenUids = LinkedHashSet<Long>()
        var event = Event.NONE
        fun finish(p: PlayerState, alive: Boolean, ev: Event): CollisionResult {
            val out = world.map { o ->
                if (brokenUids.contains(o.uid)) o.copy(implemented = false) else o
            }
            return CollisionResult(p, out, b, alive, coy, slowT, slowC,
                                   got, combo, ev)
        }

        for (obj in world) {
            if (!obj.implemented) continue

            // БАГ 4 оригинала сохранён: качание spike_chain следует за визуалом.
            val cx = if (obj.type == "spike_chain") {
                obj.x + sin(beat * (obj.swingSpeed ?: 2.0) * PI * 2) * (obj.swingAmp ?: 24.0)
            } else obj.x
            val overlapX = (px + pw) > cx && px < (cx + obj.w)
            val overlapY = py < (obj.y + obj.h) && (py + ph) > obj.y
            if (!overlapX || !overlapY) continue

            if (obj.type == "orb" || obj.type == "pad") continue
            if (obj.type == "spike" || obj.type == "spike_small" || obj.type == "spike_chain") {
                isAlive = false
                event = Event.DEATH
                return finish(p, isAlive, event)
            }
            if (obj.type == "saw" || obj.type == "gear" || obj.type == "chain_saw") {
                val scx = obj.x + obj.w / 2
                val scy = obj.y + obj.h / 2
                val ppx = px + pw / 2
                val ppy = py + ph / 2
                val ddx = ppx - scx
                val ddy = ppy - scy
                val rr = (obj.radius ?: (obj.w / 2)) + minOf(pw, ph) / 2
                if (ddx * ddx + ddy * ddy < rr * rr) {
                    isAlive = false
                    event = Event.DEATH
                    return finish(p, isAlive, event)
                }
                continue
            }
            if (obj.type == "chain_block" || obj.type == "arrow_block" || obj.type == "spike_carpet") {
                isAlive = false
                event = Event.DEATH
                return finish(p, isAlive, event)
            }
            if (obj.type == "enemy") {
                // Сбивается прыжком сверху: vy < 0 и контакт в верхней половине.
                if (p.vy < 0 && py + ph - obj.y < obj.h * 0.5) {
                    // В оригинале ещё `obj.alive = false`. У WorldObject такого поля
                    // нет; implemented = false — единственный доступный аналог.
                    // music.sfx/scoreRhythm — визуал/звук, опущены.
                    p = p.copy(vy = PhysicsConfig.JUMP_IMPULSE * 0.6)
                    event = Event.STOMP
                    continue
                }
                isAlive = false
                event = Event.DEATH
                return finish(p, isAlive, event)
            }
            if (obj.type == "floor" || obj.type == "ceiling") {
                val top = obj.y + obj.h
                val prevBottom = py - p.vy * dt
                if (obj.type == "floor" && p.vy < 0 && prevBottom >= top - 1) {
                    p = p.copy(y = top, vy = 0.0, grounded = true)
                    event = Event.LAND
                } else if (obj.type == "ceiling" && p.vy > 0 && prevBottom <= obj.y + 1) {
                    p = p.copy(y = obj.y - ph, vy = 0.0)
                    event = Event.CEILING
                } else {
                    isAlive = false
                    event = Event.DEATH
                    return finish(p, isAlive, event)
                }
                continue
            }
            if (obj.type == "platform" || obj.type == "platform_half" || obj.type == "platform_oneway") {
                val objTop = obj.y + obj.h
                val prevBottom = py - p.vy * dt
                val land = p.vy < 0 && prevBottom >= objTop - 1
                if (land) {
                    p = p.copy(y = objTop, vy = 0.0, grounded = true)
                    coy = now + 0.1       // СТРАННОСТЬ: на блоке coyote НЕ обновляется
                    event = Event.LAND
                } else if (obj.oneway != true) {
                    isAlive = false
                    event = Event.DEATH
                    return finish(p, isAlive, event)
                }
                continue
            }
            if (obj.type == "block") {
                // #9: ЧИП ломает первый блок на пути (рантайм, без undo).
                // `hasBuff('chip') && useBuff('chip')` — ПОРЯДОК ВАЖЕН: сначала проверка.
                val used = b.use("chip")
                if (used.first) {
                    b = used.second
                    // obj.implemented = false — возвращаем новым списком в конце.
                    brokenUids += obj.uid
                    event = Event.CHIP_BREAK
                    // explode/music.sfx — визуал/звук, на физику не влияют.
                    continue
                }
                val objTop = obj.y + obj.h
                val prevBottom = py - p.vy * dt
                if (p.vy < 0 && prevBottom >= objTop) {
                    p = p.copy(y = objTop, vy = 0.0, grounded = true)
                    event = Event.LAND
                } else {
                    isAlive = false
                    event = Event.DEATH
                    return finish(p, isAlive, event)
                }
                continue
            }
            if (obj.type == "coin" || obj.type == "relic") {
                if (got.contains(obj.uid)) continue
                got.add(obj.uid)
                combo++
                // rIdx = (obj.id == null ? relicCombo - 1 : obj.id - 1)
                val id: Double? = when (val v = obj.id) {
                    null -> null
                    is Number -> v.toDouble()
                    is String -> v.toDoubleOrNull()
                    else -> null
                }
                val rIdx: Double = if (id == null) combo.toDouble() - 1 else id - 1
                val buffKey = relicKey(rIdx)
                if (obj.type == "relic") {
                    b = b.grant(buffKey)
                    // СТРАННОСТЬ ОРИГИНАЛА: sign даёт ещё slowUntil = now + 2.
                    if (buffKey == "sign") {
                        slowT = now + 2
                        slowC = true
                    }
                }
                event = Event.PICKUP
                continue
            }
            // trigger/gravity/portal/ring/secret/slope/deco — в этой ветке
            // оригинала тоже ничего не делают; next объект.
        }

        return finish(p, isAlive, event)
    }

    /**
     * Порт кубической ветки `updatePlayerPhysics(dt)` (06-physics.js:128).
     *
     * Оригинал вырезан харнессом до `applySlopes(dt)` — склоны обрабатываются
     * отдельно в `Collision.slopeSupport` и сюда не входят.
     *
     * @param now `music.ctx.currentTime`
     * @param tempo темп уровня (TEMPO.gravity / TEMPO.jumpImpulse)
     */
    fun cubeStep(
        state: PlayerState,
        now: Double,
        dt: Double,
        tempo: Tempo = Tempo(),
        buffs: Buffs = Buffs(),
        coyoteUntil: Double = 0.0,
        slowUntil: Double = 0.0,
        slowCharged: Boolean = false,
    ): StepResult {
        var p = state.copy()
        var b = buffs
        var coy = coyoteUntil
        var slowT = slowUntil
        var slowC = slowCharged

        // Преамбула оригинала (slowActive/slowMul) сохранена дословно.
        val slowActive = slowT != 0.0 && now < slowT
        if (slowActive && slowC) {
            b = b.use("sign").second
            slowC = false
        }
        val slowMul = if (slowActive) 0.4 else 1.0

        // В оригинале эта ветка — `if (player.mode === 'cube')`.
        // В порту режим задан типом PlayerState; не-куб не меняется.
        if (p.mode != PlayerMode.CUBE) {
            return StepResult(p, b, coy, slowT, slowC)
        }

        p = p.copy(vy = p.vy - tempo.gravity * p.gravityDir * slowMul * dt)
        p = p.copy(y = p.y + p.vy * dt)
        if (p.y <= 0.0) {
            p = p.copy(y = 0.0)
            if (p.vy < 0) p = p.copy(vy = 0.0)
            // wasVy < -300 → spawnP/screenShake — визуал, в эталон не входит.
            p = p.copy(grounded = true)
            p = p.copy(rotation = round(p.rotation / (PI / 2)) * (PI / 2))
        } else {
            p = p.copy(grounded = false)
        }
        if (p.grounded) {
            p = p.copy(rotation = round(p.rotation / (PI / 2)) * (PI / 2))
        }
        val nowT = now
        if (p.grounded) coy = nowT + 0.1
        val canHop = p.grounded || (nowT < coy && p.vy <= 0.0)
        if (canHop && p.holding) {
            // `comboJumps || 0` — в Kotlin Int не nullable, но оригинал
            val nextCombo = (p.comboJumps) + 1
            val mul = if (nextCombo % 2 == 0) 1.15 else 1.0
            p = p.copy(
                comboJumps = nextCombo,
                vy = tempo.jumpImpulse * mul * p.gravityDir,
                grounded = false,
                rotation = p.rotation + PI / 2,
            )
            coy = 0.0
            // music.sfx('jump') — звук, опущен.
        }
        return StepResult(p, b, coy, slowT, slowC)
    }

    /** Порт `relicInfo(r)`: остаток по модулю 6 с поправкой отрицательных. */
    private fun relicKey(r: Double): String {
        val size = RELIC_KEYS.size.toDouble()
        val n = (((r % size) + size) % size).toInt()
        return RELIC_KEYS[n]
    }
}
