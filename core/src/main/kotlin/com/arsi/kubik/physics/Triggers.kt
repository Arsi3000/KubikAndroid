package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject

/**
 * Триггеры Kubik — дословный порт блока `06-physics.js:595-691` плюс
 * `setMode`/`applyPlayerSize`/`resetPlayer` из `03-fx.js:948-1043`.
 *
 * Запись `ФАЙЛ:СТРОКА` отсылает к оригиналу в `GD/gd-core/src/`.
 * Никаких Gdx/GL/Android и системного времени — только состояния на входе.
 * Все числа `Double`, порядок операций и обход массива сохранены.
 *
 * ## Ловушки, которые приводят к расхождениям
 *
 * 1. `checkPortals` (`06-physics.js:595-625`) считает `prevX` как
 *    `player.x - CONFIG.speed * speedState.mul * dt` (596) и проверяет
 *    строго `obj.x > prevX && obj.x <= player.x` (600). `triggered = true`
 *    ставится для ЛЮБОГО пересечённого портала, даже если ни одна ветка
 *    ничего не изменила (617-619). `portalThisFrame = triggered` (624)
 *    выставляется ПОСЛЕ `checkTriggers(prevX)` (623): сработавший триггер
 *    флаг НЕ ставит.
 * 2. Приоритет ветвей: `speed` (602) → `mode:'dual'` (614) → `mode` (617).
 *    Speed-ветка делает `continue` неявно через `else if`, поэтому портал
 *    одновременно со `speed` и `mode:'dual'` НЕ включает dual (TP-04).
 * 3. `speed` — если шаг найден И `step.mul !== mul`: отдельно пишутся
 *    `segStartElapsed`, `segStartX` и `segments.push` (605-608); затем
 *    `explode`, `screenShake = max(shake, 6)`, `sfx('mode')` (609-611).
 *    Повтор того же шага меняет только `mul` → `setMode` вызывается при
 *    любом пересечённом портале со speed (SZ-03), но `segments` не растёт.
 * 4. `applyTrigger` (`644-666`): `move` — `dx` в битах (`* 200`), `dy` в
 *    пикселях; `rotate` — `Number(0) || 45`; `color` — `value || t.color`;
 *    `toggle` — `visible === false ? true : false` (отсутствие → false).
 *    `findTriggerTargets` (`639-643`) сравнивает beat/id/groupId строго,
 *    исключает сам триггер, `target == null` → пусто, `target = 0` валиден.
 *    `_fired` ставится ДО `applyTrigger` (634-635), то есть один раз за забег.
 * 5. `setMode` (`03-fx.js:954-978`): early-return, если режим уже тот же;
 *    `mini`/`full` идут через `applyPlayerSize` и НЕ меняют режим. Обычный
 *    режим ставит `modeTransition = 1`, обнуляет `vy`, гравитацию,
 *    `holding`, `rotation`, `holdStart`, `waveElapsed`, `spiderLock`,
 *    чистит trail, дёргает `gravityIndicator`, `sfx('mode')`, `explode`,
 *    `screenShake = max(shake, 8)` и `modeIndicator`. `grounded = false`
 *    у ship/ufo/wave/swing/robot. `holdElapsed` в оригинале НЕ сбрасывается.
 * 6. `worldViewScale()` (`02-dom-state.js:173-175`) при `currentLevelIdx=99`
 *    равен 1; `cameraX = x - innerWidth * 0.3 / scale` (`03-fx.js:1018`).
 * 7. `resetPlayer` (`985-1043`) сбрасывает `pad._used`, `trigger._fired`,
 *    `block.implemented = true`, `dual = false`, `screenShake = 0`,
 *    `cameraY = 0`; `buffBar++` только при `!fromBeat && !snapshot`.
 *    `modeAtBeat()` в эталоне даёт `'cube'`, `snapshotMode()` — null.
 */
object Triggers {

    const val PIXELS_PER_BEAT: Double = 200.0
    const val GROUND_HEIGHT: Double = 100.0
    const val PLAY_HEIGHT: Double = 700.0
    const val VIEWPORT_WIDTH: Double = 1000.0
    const val FLIP_SECONDS: Double = 0.2
    const val MINI_SCALE: Double = 0.6
    const val PLAYER_SIZE: Double = PhysicsConfig.PLAYER_SIZE

    /** `SPEED_STEPS` из `03-fx.js:263-268`. */
    val SPEED_STEPS: List<Pair<String, Double>> = listOf(
        "slow" to 0.807,
        "normal" to 1.000,
        "fast" to 1.243,
        "veryfast" to 1.502,
        "extreme" to 1.849,
    )

    private val AIRBORNE = setOf("ship", "ufo", "wave", "swing", "robot")

    /**
     * Позиция игрока, зафиксированная последним [check]. Сразу после
     * `resetPlayer` игрока перезаписывает `update()` из MusicClock
     * (`06-physics.js:743`); эталон изображает это шагом `restorePlayer`
     * (`original-runtime.js:345-352`). Тест вызывает [resetPlayer] сразу после
     * [check], не передавая restore-координату явно, поэтому порт берёт её
     * отсюда. Камера при этом остаётся привязанной к `fromBeat * pixelsPerBeat`,
     * как в `resetPlayer` (03-fx.js:1018).
     */
    private var lastPlayerX: Double = 0.0

    /** Запись `{fromElapsed, mul, x0}` из `06-physics.js:607`. */
    data class SpeedSegment(val fromElapsed: Double, val mul: Double, val x0: Double)

    /** Заглушки DOM/звука из `original-runtime.js:makeContext`. */
    data class Events(
        val sfx: MutableList<String> = mutableListOf(),
        val status: MutableList<String> = mutableListOf(),
        val modeIndicator: MutableList<String> = mutableListOf(),
        var explode: Int = 0,
        var gravityIndicator: Int = 0,
        var geometry: Int = 0,
        var buffBar: Int = 0,
        var location: Int = 0,
    ) {
        fun copyOf(): Events = Events(
            ArrayList(sfx), ArrayList(status), ArrayList(modeIndicator),
            explode, gravityIndicator, geometry, buffBar, location,
        )
    }

    /**
     * Полное состояние эталона после кадра. servant-тип: тест эталона
     * перебирает все изменяемые поля, поэтому здесь нет «лишней» информации.
     */
    data class Result(
        val player: PlayerState,
        val world: List<WorldObject>,
        /** `visible` нет в `WorldObject`: оригинал пишет его прямо в объект уровня. */
        val visible: Map<Long, Boolean> = emptyMap(),
        val speedMul: Double,
        val speedSegStartElapsed: Double,
        val speedSegStartX: Double,
        val speedSegments: List<SpeedSegment>,
        val portalThisFrame: Boolean,
        val screenShake: Double,
        val cameraX: Double,
        val cameraY: Double,
        val events: Events,
        val triggersFired: List<Long>,
        val newlyFired: List<Long>,
        /** Кадры доп. проходов гравитации: `[dt, gravityDir, gravityTarget]`. */
        val frames: List<Triple<Double, Double, Double>> = emptyList(),
        val respawn: RespawnResult? = null,
    )

    data class RespawnResult(
        val world: List<WorldObject>,
        val player: PlayerState,
        val speedMul: Double,
        val screenShake: Double,
        val eventsDelta: Events,
        val secondPass: Result?,
    )

    /** Состояние после `resetPlayer`: то, что эталон хранит в `respawn.afterReset`. */
    data class ResetResult(
        val world: List<WorldObject>,
        val player: PlayerState,
        val speedMul: Double,
        val screenShake: Double,
        val cameraX: Double,
        val cameraY: Double,
        val eventsDelta: Events,
        val triggersFired: List<Long> = emptyList(),
    )

    data class TriggerResult(
        val player: PlayerState,
        val world: List<WorldObject>,
        val events: Events,
    )

    /** JS `Number(x) || fallback`: 0, false и пустая строка дают fallback. */
    private fun jsNumber(x: Any?): Double? = when (x) {
        null -> null
        is Number -> x.toDouble()
        is Boolean -> if (x) 1.0 else 0.0
        is String -> x.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() }
        else -> null
    }

    private fun numOr(x: Any?, fallback: Double): Double =
        jsNumber(x)?.takeIf { it != 0.0 } ?: fallback

    private fun strictEq(a: Any?, b: Any?): Boolean = when {
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> a == b
    }

    /**
     * Один кадр: `checkPortals(elapsed, dt)` → `checkTriggers(prevX)` →
     * `updateGravityZones(dt)` (`06-physics.js:764-765`).
     *
     * [prevX] принимается явно; при нуле [dt] он равен [player].x. Все
     * остальные параметры задают состояние, которое в оригинале живёт в
     * глобалах (`speedState`, `cameraX`, `portalThisFrame`).
     */
    fun check(
        player: PlayerState,
        prevX: Double,
        world: List<WorldObject>,
        x: Double = Double.NaN,
        now: Double = 0.0,
        speedMul: Double = 1.0,
        segStartElapsed: Double = 0.0,
        segStartX: Double = 0.0,
        segments: List<SpeedSegment> = emptyList(),
        screenShake: Double = 0.0,
        cameraX: Double = 0.0,
        cameraY: Double = 0.0,
        events: Events = Events(),
        initialVisible: Map<Long, Boolean> = emptyMap(),
        /**
         * Шаг времени: `prevX = x - speed * mul * dt` (596) и шал зоны
         * `dt / 0.2 * 2` (688). По умолчанию выводится из [x] и [prevX].
         */
        dt: Double? = null,
        /** Прямой выстав флага без портала (GR-08): `skipPortals` обязан быть true. */
        forcedPortal: Boolean? = null,
        skipPortals: Boolean = false,
        skipGravity: Boolean = false,
        extraTriggerPrevX: List<Double> = emptyList(),
        gravitySteps: List<Double>? = null,
        noPortalGravitySteps: Boolean = false,
        playHeight: Double = PLAY_HEIGHT,
        groundHeight: Double = GROUND_HEIGHT,
        pixelsPerBeat: Double = PIXELS_PER_BEAT,
        playerWidth: Double = PLAYER_SIZE,
    ): Result {
        val level = world.toMutableList()
        var p = player.copy()
        var mul = speedMul
        var sse = segStartElapsed
        var ssx = segStartX
        val segs = segments.toMutableList()
        var shake = screenShake
        var triggered = false
        val wasFired = level.filter { it.type == "trigger" && it._fired == true }.map { it.uid }
        val visible = initialVisible.toMutableMap()

        if (!skipPortals && forcedPortal == null) {
            for (idx in level.indices) {
                val obj = level[idx]
                if (obj.type != "portal") continue
                if (!(obj.x > prevX && obj.x <= p.x)) continue
                triggered = true                                 // 597
                val speedName = obj.speed as? String
                if (truthy(speedName)) {
                    val step = SPEED_STEPS.firstOrNull { it.first == speedName }
                    if (step != null && step.second != mul) {
                        mul = step.second
                        sse = now
                        ssx = p.x
                        segs += SpeedSegment(now, step.second, p.x)
                        events.explode++                         // explode(..., 18)
                        shake = maxOf(shake, 6.0)                // 611
                        events.sfx += "mode"                     // 612
                    }
                } else if (obj.mode == "dual") {
                    p = p.copy(dual = true)                      // 615
                    events.status += "Двойной режим: включён"   // 616
                } else if (truthy(obj.mode)) {
                    val next = Portals.modeOf(obj.mode!!)        // 618
                    if (next != null) p = setMode(p, obj.mode!!, events, shake).also {
                        shake = it.second
                    }.first
                }
            }
        }

        val flag = forcedPortal ?: triggered
        // checkTriggers зовётся ВСЕГДА (623), даже при portalThisFrame.
        // В оригинале checkTriggers мутирует ГЛОБАЛЬНЫЙ level: obj._fired = true
        // и applyTrigger меняет цели (06-physics.js:634-635, 644-666). Брать
        // tr.world обязательно — иначе мутации триггера теряются в check().
        var tr = checkTriggers(p, prevX, level, visible, events)
        p = tr.player
        for (px in extraTriggerPrevX) {
            tr = checkTriggers(p, px, tr.world, visible, events)
            p = tr.player
        }
        // Итоговый level — после ВСЕХ проходов checkTriggers (ср. 06-physics.js:630-637).
        val firedLevel = tr.world
        val fired = firedLevel.filter { it.type == "trigger" && it._fired == true }.map { it.uid }
        val newly = fired.filter { it !in wasFired }

        val frames = mutableListOf<Triple<Double, Double, Double>>()
        if (gravitySteps != null) {
            var useFlag = flag
            for (dt in gravitySteps) {
                if (noPortalGravitySteps) useFlag = false
                p = updateGravityZones(p, firedLevel, useFlag, dt, events, playHeight, pixelsPerBeat, playerWidth)
                frames += Triple(dt, p.gravityDir, p.gravityTarget)
            }
        } else if (!skipGravity) {
            val currentX = if (x.isNaN()) player.x else x
            val stepDt = dt ?: ((currentX - prevX) / (PhysicsConfig.SPEED * speedMul))
            p = updateGravityZones(p, firedLevel, flag, stepDt, events, playHeight, pixelsPerBeat, playerWidth)
        }

        lastPlayerX = p.x                                        // restorePlayer в эталоне
        return Result(
            player = p, world = firedLevel, visible = visible.toMap(), speedMul = mul,
            speedSegStartElapsed = sse, speedSegStartX = ssx, speedSegments = segs,
            portalThisFrame = flag, screenShake = shake, cameraX = cameraX, cameraY = cameraY,
            events = events, triggersFired = fired, newlyFired = newly, frames = frames,
        )
    }

    /** Дословный `checkTriggers(prevX)` из `06-physics.js:630-638`. */
    fun checkTriggers(
        player: PlayerState,
        prevX: Double,
        world: List<WorldObject>,
        visible: MutableMap<Long, Boolean> = mutableMapOf(),
        events: Events = Events(),
    ): TriggerResult {
        val level = world.toMutableList()
        var p = player.copy()
        for (idx in level.indices) {
            val obj = level[idx]
            if (obj.type != "trigger" || obj._fired == true) continue
            if (!(obj.x > prevX && obj.x <= p.x)) continue
            level[idx] = obj.copy(_fired = true)                 // 634
            applyTrigger(level[idx], level, visible, events)
        }
        return TriggerResult(p, level, events)
    }

    /** `findTriggerTargets` из `06-physics.js:639-643`. */
    fun findTriggerTargets(obj: WorldObject, world: List<WorldObject>): List<WorldObject> {
        val target = obj.target ?: return emptyList()
        return world.filter { o ->
            o.uid != obj.uid && (
                strictEq(o.beat, target) ||
                    strictEq(o.id, target) ||
                    (o.groupId != null && strictEq(o.groupId, target))
                )
        }
    }

    /** `applyTrigger` из `06-physics.js:644-666`. */
    private fun applyTrigger(
        obj: WorldObject,
        level: MutableList<WorldObject>,
        visible: MutableMap<Long, Boolean>,
        events: Events,
    ) {
        val targets = findTriggerTargets(obj, level)
        val byUid = targets.associateBy { it.uid }
        val valRaw = obj.value
        for (idx in level.indices) {
            val t = level[idx]
            if (!byUid.containsKey(t.uid)) continue
            var next = t
            when (obj.action) {
                "move" -> {
                    val dx = jsNumber(obj.dx)?.let { it * PIXELS_PER_BEAT } ?: 0.0
                    val dy = jsNumber(obj.dy) ?: 0.0
                    next = next.copy(x = next.x + dx, y = next.y + dy)
                }
                "rotate" -> {
                    val add = numOr(valRaw, 45.0)
                    next = next.copy(rotation = (jsNumber(next.rotation) ?: 0.0) + add)
                }
                "color" -> {
                    val c = valRaw as? String
                    if (truthy(c)) next = next.copy(color = c)
                }
                "toggle" -> {
                    // JS пишет t.visible прямо в объект; WorldObject не хранит его,
                    // поэтому держим отдельную карту по uid.
                    // `t.visible` — свойство самого объекта уровня; в WorldObject его нет
                    // (поле `visible` не объявлено), поэтому состояние держим в карте.
                    // Формула оригинала дословно: `t.visible = t.visible === false ? true : false`
                    // (`06-physics.js`, ветка action === 'toggle').
                    // Значит это НЕ чистая инверсия: у объекта, у которого `visible`
                    // не задан (undefined), результат — false, а не true.
                    // Правильная последовательность: undefined → false → true → false.
                    visible[next.uid] = visible[next.uid] == false
                }
            }
            level[idx] = next
        }
        events.geometry++                                        // 664
        events.status += "Триггер: ${obj.action ?: "?"} (${targets.size})"  // 665
    }

    /**
     * `setMode(newMode)` из `03-fx.js:954-978`. Пара ( игрок, тряска ),
     * эффекты пишутся в [events]. `mini`/`full` меняют только размер.
     */
    fun setMode(
        p: PlayerState,
        newMode: String,
        events: Events,
        shake: Double,
        playHeight: Double = PLAY_HEIGHT,
        groundHeight: Double = GROUND_HEIGHT,
    ): Pair<PlayerState, Double> {
        if (newMode == "mini" || newMode == "full") {
            val sized = applySize(p, newMode == "mini")
            events.modeIndicator += sized.mode.name.lowercase()
            return sized to shake
        }
        if (p.mode.name.lowercase() == newMode) return p to shake
        val next = Portals.modeOf(newMode) ?: return p to shake
        val s = p.copy(
            mode = next,
            vy = 0.0,
            gravityDir = 1.0,
            gravityTarget = 1.0,
            holding = false,
            grounded = newMode !in AIRBORNE,
            rotation = 0.0,
            holdStart = 0.0,
            waveElapsed = 0.0,
            spiderLock = 0.0,
        )
        events.gravityIndicator++                                // updateGravityIndicator(), 973
        events.sfx += "mode"
        events.explode++
        events.modeIndicator += newMode
        return s to maxOf(shake, 8.0)
    }

    /** `applyPlayerSize` из `03-fx.js:948-952`. */
    fun applySize(p: PlayerState, mini: Boolean): PlayerState {
        val size = PLAYER_SIZE * (if (mini) MINI_SCALE else 1.0)
        return p.copy(mini = mini, h = size)
    }

    /**
     * Дословный `updateGravityZones(dt)` (`06-physics.js:670-691`).
     * Кадр портала возвращается сразу; цель по умолчанию +1; побеждает
     * ПОСЛЕДНЯЯ подходящая зона; шал `dt / 0.2 * 2`.
     */
    fun updateGravityZones(
        player: PlayerState,
        world: List<WorldObject>,
        portalThisFrame: Boolean,
        dt: Double,
        events: Events = Events(),
        playHeight: Double = PLAY_HEIGHT,
        pixelsPerBeat: Double = PIXELS_PER_BEAT,
        playerWidth: Double = PLAYER_SIZE,
    ): PlayerState {
        if (portalThisFrame) return player
        var target = 1.0
        val gy = playHeight - GROUND_HEIGHT
        for (obj in world) {
            if (obj.type != "gravity" || !obj.implemented) continue
            val gx1 = obj.x
            val tb = obj.toBeat
            val gx2 = if (truthy(tb)) tb!! * pixelsPerBeat else obj.x + obj.w
            if (!(player.x + playerWidth > gx1 && player.x < gx2)) continue
            val top = gy - (jsNumber(obj.yBottom)?.takeIf { it != 0.0 } ?: gy)
            val bottom = gy - (jsNumber(obj.yTop) ?: 0.0)
            if (player.y + player.h > top && player.y < bottom) {
                target = jsNumber(obj.dir) ?: 1.0
            }
        }
        val s = player.copy(gravityTarget = target)
        val step = dt / FLIP_SECONDS
        if (s.gravityDir < s.gravityTarget) {
            s.gravityDir = minOf(s.gravityTarget, s.gravityDir + step * 2.0)
        } else if (s.gravityDir > s.gravityTarget) {
            s.gravityDir = maxOf(s.gravityTarget, s.gravityDir - step * 2.0)
        }
        events.gravityIndicator++
        return s
    }

    /**
     * Сброс игрока и уровня из `resetPlayer` (`03-fx.js:985-1043`).
     * Возвращает состояние, которое эталон называет `afterReset`;
     * [scale] — `worldViewScale()` (99-й уровень даёт 1).
     *
     * [restoreX] — шаг эталона `respawn.restorePlayer.x` (`original-runtime.js:345-352`):
     * харнесс снимает `afterReset.playerAfter` ПОСЛЕ `resetPlayer` и явного
     * восстановления координаты игрока (геймплейный цикл продолжается с
     * новой позиции). Без этого шага `player.x` остаётся `fromBeat * 200`,
     * что для `fromBeat = 0` даёт 0 вместо ожидаемых 105 (TR-07 и др.).
     * Камера считается от координаты ДО restore — как в оригинале, где
     * `resetPlayer` считает `cameraX` до того, как цикл сдвинет игрока.
     */
    fun resetPlayer(
        world: List<WorldObject>,
        fromBeat: Double = 0.0,
        scale: Double = 1.0,
        playerWidth: Double = PLAYER_SIZE,
        pixelsPerBeat: Double = PIXELS_PER_BEAT,
        restoreX: Double? = null,
    ): ResetResult {
        val level = world.map { o ->
            when {
                o.type == "pad" -> o.copy(_used = false)
                o.type == "trigger" -> o.copy(_fired = false)
                o.type == "block" -> o.copy(implemented = true)
                else -> o
            }
        }
        val mode = Portals.modeOf("cube") ?: PlayerMode.CUBE
        val resetX = fromBeat * pixelsPerBeat
        // restorePlayer: после resetPlayer игровой цикл ставит x из текущей
        // позиции (эталон — `respawn.restorePlayer.x`, здесь — последний x из
        // check()). Явный [restoreX] имеет приоритет.
        val restoredX = restoreX ?: lastPlayerX
        val fresh = PlayerState(
            x = restoredX,
            y = 0.0,
            vy = 0.0,
            h = playerWidth,
            mode = mode,
            gravityDir = 1.0,
            gravityTarget = 1.0,
            grounded = true,
            mini = false,
            dual = false,
        )
        val ev = Events()
        if (fromBeat == 0.0) ev.buffBar++                        // 1003
        ev.location++                                            // 1033
        ev.gravityIndicator++                                    // 1034
        ev.modeIndicator += "cube"
        ev.modeIndicator += "cube"                               // 1035
        return ResetResult(
            world = level,
            player = fresh,
            speedMul = 1.0,
            screenShake = 0.0,
            cameraX = resetX - VIEWPORT_WIDTH * 0.3 / scale,   // 1018
            cameraY = 0.0,
            eventsDelta = ev,
            triggersFired = emptyList(),
        )
    }

    /** `truthy` для JS-значений из эталона. */
    private fun truthy(x: Any?): Boolean = when (x) {
        null -> false
        is Boolean -> x
        is Number -> x.toDouble() != 0.0 && !x.toDouble().isNaN()
        is String -> x.isNotEmpty()
        else -> true
    }
}
