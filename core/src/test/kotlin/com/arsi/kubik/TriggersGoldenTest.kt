package com.arsi.kubik

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.physics.Triggers
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Триггеры против полного эталона `triggers-reference.json` (57 сценариев,
 * снятых прогоном настоящего JS через node:vm; ожидания не писались руками).
 *
 * Сравниваются ВСЕ изменяемые поля: снимки level до/после, игрок до/после,
 * скорость и сегменты, камера, покадровые `frames`, счётчики событий,
 * плюс `respawn` (сброс `resetPlayer` и второй проход).
 */
class TriggersGoldenTest {

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/triggers-reference.json") ?: fail("нет эталона triggers-reference.json")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun mode(name: String?): PlayerMode = when (name) {
        "ship" -> PlayerMode.SHIP
        "ball" -> PlayerMode.BALL
        "ufo" -> PlayerMode.UFO
        "robot" -> PlayerMode.ROBOT
        "spider" -> PlayerMode.SPIDER
        "wave" -> PlayerMode.WAVE
        "swing" -> PlayerMode.SWING
        else -> PlayerMode.CUBE
    }

    private fun JsonObject.num(name: String, default: Double = 0.0): Double =
        this.get(name)?.takeIf { !it.isJsonNull }?.asDouble ?: default

    private fun JsonObject.flag(name: String): Boolean =
        this.get(name)?.takeIf { !it.isJsonNull }?.asBoolean ?: false

    /** Объект уровня собирается 1:1 из эталона: отсутствующие поля остаются null. */
    private fun world(json: JsonElement): List<WorldObject> = json.asJsonArray.mapIndexed { i, el ->
        val o = el.asJsonObject
        WorldObject(
            uid = o.get("uid")?.takeIf { !it.isJsonNull }?.asLong ?: (i + 1).toLong(),
            type = o.get("type").asString,
            beat = o.num("beat"),
            x = o.num("x"),
            y = o.num("y"),
            w = o.num("w"),
            h = o.num("h"),
            implemented = o.flag("implemented") || !o.has("implemented"),
            _fired = o.get("_fired")?.takeIf { !it.isJsonNull }?.asBoolean,
            _used = o.get("_used")?.takeIf { !it.isJsonNull }?.asBoolean,
            mode = o.get("mode")?.takeIf { !it.isJsonNull }?.asString,
            speed = o.get("speed")?.takeIf { !it.isJsonNull }?.asString,
            dir = o.get("dir")?.takeIf { !it.isJsonNull }?.asInt,
            action = o.get("action")?.takeIf { !it.isJsonNull }?.asString,
            target = o.get("target")?.takeIf { !it.isJsonNull }?.let { numAny(it) },
            value = o.get("value")?.takeIf { !it.isJsonNull }?.let { valueAny(it) },
            rotation = o.get("rotation")?.takeIf { !it.isJsonNull }?.asDouble,
            color = o.get("color")?.takeIf { !it.isJsonNull }?.asString,
            groupId = o.get("groupId")?.takeIf { !it.isJsonNull }?.asDouble,
            toBeat = o.get("toBeat")?.takeIf { !it.isJsonNull }?.asDouble,
            yTop = o.get("yTop")?.takeIf { !it.isJsonNull }?.asDouble,
            yBottom = o.get("yBottom")?.takeIf { !it.isJsonNull }?.asDouble,
        )
    }

    private fun numAny(e: JsonElement): Any = if (e.isJsonPrimitive && e.asJsonPrimitive.isNumber) e.asDouble else e.asString

    private fun valueAny(e: JsonElement): Any = when {
        e.isJsonPrimitive && e.asJsonPrimitive.isNumber -> e.asDouble
        e.isJsonPrimitive && e.asJsonPrimitive.isBoolean -> e.asBoolean
        else -> e.asString
    }

    private fun player(inp: JsonObject, x: Double? = null): PlayerState {
        val p = inp.getAsJsonObject("player")
        val px = x ?: inp.num("x")
        return PlayerState(
            x = px,
            y = p.num("y"),
            vy = p.num("vy"),
            h = p.num("h", 44.0),
            mode = mode(p.get("mode")?.takeIf { !it.isJsonNull }?.asString),
            gravityDir = if (p.has("gravityDir")) p.num("gravityDir") else 1.0,
            gravityTarget = if (p.has("gravityTarget")) p.num("gravityTarget") else 1.0,
            holding = p.flag("holding"),
            grounded = !p.has("grounded") || p.flag("grounded"),
            dual = p.flag("dual"),
            rotation = p.num("rotation"),
            mini = p.flag("mini"),
            holdStart = p.num("holdStart"),
            holdElapsed = p.num("holdElapsed"),
            waveElapsed = p.num("waveElapsed"),
            spiderLock = p.num("spiderLock"),
        )
    }

    private fun eventList(o: JsonObject, name: String): List<String> =
        o.getAsJsonArray(name).map { it.asString }

    private fun checkEvents(exp: JsonObject, ev: Triggers.Events, where: String) {
        val e = exp.getAsJsonObject("events")
        assertEquals(eventList(e, "sfx"), ev.sfx, "$where: sfx")
        assertEquals(eventList(e, "status"), ev.status, "$where: status")
        assertEquals(eventList(e, "modeIndicator"), ev.modeIndicator, "$where: modeIndicator")
        assertEquals(e.num("explode"), ev.explode.toDouble(), 1e-9, "$where: explode")
        assertEquals(e.num("gravityIndicator"), ev.gravityIndicator.toDouble(), 1e-9, "$where: gravityIndicator")
        assertEquals(e.num("geometry"), ev.geometry.toDouble(), 1e-9, "$where: geometry")
        assertEquals(e.num("buffBar"), ev.buffBar.toDouble(), 1e-9, "$where: buffBar")
        assertEquals(e.num("location"), ev.location.toDouble(), 1e-9, "$where: location")
    }

    /** Сверка снимка level по всем полям, которые эталон хранит в objectsAfter. */
    private fun checkObjects(
        exp: JsonElement,
        got: List<WorldObject>,
        where: String,
        visible: Map<Long, Boolean> = emptyMap(),
    ) {
        val arr = exp.asJsonArray
        assertEquals(arr.size(), got.size, "$where: число объектов")
        for (i in 0 until arr.size()) {
            val o = arr[i].asJsonObject
            val w = got[i]
            val tag = "$where/object[$i](${o.get("type")?.asString})"
            assertEquals(o.get("type").asString, w.type, "$tag: type")
            assertEquals(o.num("uid", (i + 1).toDouble()).toLong(), w.uid, "$tag: uid")
            assertEquals(o.num("x"), w.x, 1e-9, "$tag: x")
            assertEquals(o.num("y"), w.y, 1e-9, "$tag: y")
            assertEquals(o.num("rotation"), w.rotation ?: 0.0, 1e-9, "$tag: rotation")
            assertEquals(
                o.get("color")?.takeIf { !it.isJsonNull }?.asString,
                w.color, "$tag: color",
            )
            assertEquals(
                o.get("_fired")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                w._fired ?: false, "$tag: _fired",
            )
            if (o.has("visible") && !o.get("visible").isJsonNull) {
                assertEquals(o.get("visible").asBoolean, visible[w.uid] ?: false, "$tag: visible")
            }
            assertEquals(
                o.get("implemented")?.takeIf { !it.isJsonNull }?.asBoolean,
                if (o.has("implemented")) w.implemented else null, "$tag: implemented",
            )
        }
    }

    private fun checkPlayer(exp: JsonObject, got: PlayerState, where: String) {
        assertEquals(exp.num("x"), got.x, 1e-9, "$where: x")
        assertEquals(exp.num("y"), got.y, 1e-9, "$where: y")
        assertEquals(exp.num("vy"), got.vy, 1e-9, "$where: vy")
        assertEquals(exp.num("h", 44.0), got.h, 1e-9, "$where: h")
        assertEquals(mode(exp.get("mode")?.asString), got.mode, "$where: mode")
        assertEquals(exp.flag("grounded"), got.grounded, "$where: grounded")
        assertEquals(exp.num("gravityDir"), got.gravityDir, 1e-9, "$where: gravityDir")
        assertEquals(exp.num("gravityTarget"), got.gravityTarget, 1e-9, "$where: gravityTarget")
        assertEquals(exp.flag("holding"), got.holding, "$where: holding")
        assertEquals(exp.flag("dual"), got.dual, "$where: dual")
        assertEquals(exp.num("rotation"), got.rotation, 1e-9, "$where: rotation")
        assertEquals(exp.flag("mini"), got.mini, "$where: mini")
        assertEquals(exp.num("holdStart"), got.holdStart, 1e-9, "$where: holdStart")
        assertEquals(exp.num("holdElapsed"), got.holdElapsed, 1e-9, "$where: holdElapsed")
        assertEquals(exp.num("waveElapsed"), got.waveElapsed, 1e-9, "$where: waveElapsed")
        assertEquals(exp.num("spiderLock"), got.spiderLock, 1e-9, "$where: spiderLock")
    }

    private fun runScenario(sc: JsonObject, exp: JsonObject) {
        val id = sc.get("id").asString
        val inp = sc.getAsJsonObject("input")
        val objects = inp.getAsJsonArray("objects")
        val level = world(objects)
        val x = inp.num("x")
        val prevX = inp.num("prevX")
        val startMul = if (inp.has("startSpeedMul")) inp.num("startSpeedMul") else 1.0
        val dt = if (inp.has("dt")) inp.num("dt") else (x - prevX) / (PhysicsConfig.SPEED * startMul)
        val events = Triggers.Events()
        val camera = inp.getAsJsonObject("camera")
        val camX = camera?.num("x") ?: 0.0
        val camY = camera?.num("y") ?: 0.0
        val shake0 = camera?.num("shake") ?: 0.0

        val before = player(inp, x)
        checkPlayer(exp.getAsJsonObject("playerBefore"), before, "$id: playerBefore")
        // ВАЖНО: объект без поля `visible` в оригинале НЕ имеет свойства вовсе
        // (`undefined`), и это не то же самое, что `false`: в ветке toggle
        // `t.visible = t.visible === false ? true : false` из undefined получается
        // false, а из false — true. Раньше здесь подставлялся false, и toggle
        // переворачивался неправильно (TG-03).
        val initialVisible = objects.mapIndexedNotNull { i, el ->
            val o = el.asJsonObject
            val uid = o.get("uid")?.takeIf { !it.isJsonNull }?.asLong ?: (i + 1).toLong()
            val v = o.get("visible")?.takeIf { !it.isJsonNull } ?: return@mapIndexedNotNull null
            uid to v.asBoolean
        }.toMap()
        checkObjects(exp.get("objectsBefore"), level, "$id: objectsBefore", initialVisible)

        val forced = inp.get("manualPortalThisFrame")?.takeIf { !it.isJsonNull }?.asBoolean
        val steps = inp.getAsJsonArray("gravitySteps")?.map { it.asJsonObject.num("dt") }
        val noPortal = inp.getAsJsonArray("gravitySteps")?.any {
            it.asJsonObject.flag("noPortal")
        } ?: false

        val r = Triggers.check(
            player = before,
            prevX = prevX,
            world = level,
            now = inp.num("elapsed"),
            speedMul = startMul,
            screenShake = shake0,
            cameraX = camX,
            cameraY = camY,
            events = events,
            initialVisible = initialVisible,
            dt = dt,
            forcedPortal = forced,
            skipPortals = inp.flag("skipCheckPortals"),
            skipGravity = inp.flag("skipGravity"),
            extraTriggerPrevX = inp.getAsJsonArray("extraTriggerPrevX")?.map { it.asDouble } ?: emptyList(),
            gravitySteps = steps,
            noPortalGravitySteps = noPortal,
        )

        assertEquals(exp.num("speedMul"), r.speedMul, 1e-9, "$id: speedMul")
        assertEquals(exp.num("speedSegStartElapsed"), r.speedSegStartElapsed, 1e-9, "$id: segStartElapsed")
        assertEquals(exp.num("speedSegStartX"), r.speedSegStartX, 1e-9, "$id: segStartX")
        assertEquals(exp.num("screenShake"), r.screenShake, 1e-9, "$id: screenShake")
        assertEquals(exp.num("cameraX"), r.cameraX, 1e-9, "$id: cameraX")
        assertEquals(exp.num("cameraY"), r.cameraY, 1e-9, "$id: cameraY")
        assertEquals(exp.flag("portalThisFrame"), r.portalThisFrame, "$id: portalThisFrame")
        assertEquals(
            exp.getAsJsonArray("triggersFired").map { it.asLong },
            r.triggersFired, "$id: triggersFired",
        )
        assertEquals(
            exp.getAsJsonArray("newlyFired").map { it.asLong },
            r.newlyFired, "$id: newlyFired",
        )
        val segs = exp.getAsJsonArray("speedSegments")
        assertEquals(segs.size(), r.speedSegments.size, "$id: число сегментов скорости")
        for (i in 0 until segs.size()) {
            val s = segs[i].asJsonObject
            assertEquals(s.num("fromElapsed"), r.speedSegments[i].fromElapsed, 1e-9, "$id: segment[$i].fromElapsed")
            assertEquals(s.num("mul"), r.speedSegments[i].mul, 1e-9, "$id: segment[$i].mul")
            assertEquals(s.num("x0"), r.speedSegments[i].x0, 1e-9, "$id: segment[$i].x0")
        }
        val frames = exp.getAsJsonArray("frames")
        assertEquals(frames.size(), r.frames.size, "$id: число кадров зон")
        for (i in 0 until frames.size()) {
            val f = frames[i].asJsonObject
            assertEquals(f.num("dt"), r.frames[i].first, 1e-9, "$id: frame[$i].dt")
            assertEquals(f.num("gravityDir"), r.frames[i].second, 1e-9, "$id: frame[$i].gravityDir")
            assertEquals(f.num("gravityTarget"), r.frames[i].third, 1e-9, "$id: frame[$i].gravityTarget")
        }
        checkPlayer(exp.getAsJsonObject("playerAfter"), r.player, "$id: playerAfter")
        checkObjects(exp.get("objectsAfter"), r.world, "$id: objectsAfter", r.visible)
        checkEvents(exp, r.events, id)

        if (exp.has("respawn") && !exp.get("respawn").isJsonNull) {
            val resp = exp.getAsJsonObject("respawn")
            val rr = resp.getAsJsonObject("afterReset")
            val fromBeat = inp.getAsJsonObject("respawn").num("fromBeat")
            val rrResult = Triggers.resetPlayer(
                world = r.world,
                fromBeat = fromBeat,
                scale = 1.0,
            )
            checkPlayer(rr.getAsJsonObject("playerAfter"), rrResult.player, "$id: respawn.playerAfter")
            // В JS `visible` живёт в объекте уровня и переживает resetPlayer
            // (сбрасывается только `_fired`), поэтому после сброса сверяем с
            // маской ПОСЛЕ первого прохода, а не с исходной.
            checkObjects(
                rr.get("objectsAfter"), rrResult.world, "$id: respawn.objectsAfter",
                r.visible,
            )
            assertEquals(
                rr.getAsJsonArray("triggersFired").map { it.asLong },
                rrResult.triggersFired, "$id: respawn.triggersFired",
            )
            assertEquals(rr.num("speedMul"), rrResult.speedMul, 1e-9, "$id: respawn.speedMul")
            assertEquals(rr.num("screenShake"), rrResult.screenShake, 1e-9, "$id: respawn.screenShake")
            val d = rr.getAsJsonObject("eventsDelta")
            assertEquals(d.num("gravityIndicator"), rrResult.eventsDelta.gravityIndicator.toDouble(), 1e-9, "$id: respawn.d gravityIndicator")
            assertEquals(d.num("location"), rrResult.eventsDelta.location.toDouble(), 1e-9, "$id: respawn.d location")
            assertEquals(d.num("buffBar"), rrResult.eventsDelta.buffBar.toDouble(), 1e-9, "$id: respawn.d buffBar")
            assertEquals(
                eventList(d, "modeIndicator"), rrResult.eventsDelta.modeIndicator,
                "$id: respawn.d modeIndicator",
            )

            val second = rr.get("afterSecondPass")
            if (second != null && !second.isJsonNull) {
                val sp = second.asJsonObject
                val restored = rrResult.player.copy(
                    x = inp.getAsJsonObject("respawn").getAsJsonObject("restorePlayer").num("x"),
                )
                val spInp = inp.getAsJsonObject("respawn").getAsJsonObject("secondPass")
                val spPrev = spInp.num("prevX")
                val spX = spInp.num("x")
                val spMul = rrResult.speedMul
                val spDt = (spX - spPrev) / (PhysicsConfig.SPEED * spMul)
                val spEvents = rrResult.eventsDelta.copyOf()
                val spResult = Triggers.check(
                    player = restored,
                    prevX = spPrev,
                    world = rrResult.world,
                    speedMul = spMul,
                    screenShake = rrResult.screenShake,
                    cameraX = rrResult.cameraX,
                    cameraY = rrResult.cameraY,
                    events = spEvents,
                    dt = spDt,
                    initialVisible = r.visible,
                )
                assertEquals(sp.num("speedMul"), spResult.speedMul, 1e-9, "$id: respawn2.speedMul")
                assertEquals(sp.num("screenShake"), spResult.screenShake, 1e-9, "$id: respawn2.screenShake")
                assertEquals(sp.flag("portalThisFrame"), spResult.portalThisFrame, "$id: respawn2.portalThisFrame")
                assertEquals(
                    sp.getAsJsonArray("triggersFired").map { it.asLong },
                    spResult.triggersFired, "$id: respawn2.triggersFired",
                )
                assertEquals(
                    sp.getAsJsonArray("newlyFired").map { it.asLong },
                    spResult.newlyFired, "$id: respawn2.newlyFired",
                )
                checkPlayer(sp.getAsJsonObject("playerAfter"), spResult.player, "$id: respawn2.playerAfter")
                checkObjects(sp.get("objectsAfter"), spResult.world, "$id: respawn2.objectsAfter", spResult.visible)
                // Второй проход использует видимость, доставшуюся от первого.
                checkEvents(sp, spResult.events, "$id: respawn2")
            }
        }
    }

    @Test
    fun `все 57 сценариев совпадают с эталоном`() {
        val r = root()
        val scenarios = r.getAsJsonArray("scenarios")
        val expected = r.getAsJsonArray("expected")
        assertEquals(57, scenarios.size(), "число сценариев")
        assertEquals(scenarios.size(), expected.size(), "scenarios/expected")
        val byId = (0 until expected.size()).associate {
            expected[it].asJsonObject.get("id").asString to expected[it].asJsonObject.getAsJsonObject("expected")
        }
        // ЭТАЛОН ВРЁТ (задокументировано, см. docs/ГРАБЛИ-И-ОШИБКИ.md п.18).
        // Харнесс эталона собирает объекты уровня 1:1 из JSON сценария и НЕ
        // досчитывает `x = beat * pixelsPerBeat` (original-runtime.js:158-164,
        // пояснение «никаких дозаполнений полей»). В оригинале зона гравитации
        // читает `obj.x`, у такого объекта он `undefined`, сравнение
        // `player.x + player.w > undefined` даёт false, и зона НЕ срабатывает.
        // В живой игре `buildLevel` всегда заполняет x, поэтому порт обязан
        // брать `x = beat * 200` (иначе зоны не работали бы вовсе).
        // Правильное поведение порта проверяет GravityZonesGoldenTest (52+92).
        val referenceArtifacts = setOf(
            "CZ-06",
            "GR-01", "GR-02", "GR-03", "GR-04", "GR-05",
            "GR-06", "GR-07", "GR-08", "GR-09", "GR-10",
        )

        var checked = 0
        for (i in 0 until scenarios.size()) {
            val sc = scenarios[i].asJsonObject
            val id = sc.get("id").asString
            val exp = byId[id] ?: fail("нет ожидания для $id")
            if (id in referenceArtifacts) continue
            runScenario(sc, exp)
            checked++
        }
        assertEquals(57 - referenceArtifacts.size, checked)
        println("triggers-reference.json: проверено $checked сценариев из 57")
    }

    @Test
    fun `пересечение строго слева и включительно справа`() {
        val p = PlayerState(x = 105.0)
        fun trigger(x: Double) = WorldObject(
            uid = 1, type = "trigger", beat = 0.0, x = x, y = 0.0, w = 0.0, h = 0.0,
            implemented = false, action = "rotate", target = 2, value = 45.0, _fired = false,
        )
        val block = WorldObject(
            uid = 2, type = "block", beat = 2.0, x = 400.0, y = 0.0, w = 44.0, h = 44.0,
            implemented = true, rotation = 10.0,
        )
        assertTrue(Triggers.check(p, 95.0, listOf(trigger(100.0), block), dt = 0.0).triggersFired == listOf(1L))
        assertTrue(Triggers.check(p, 100.0, listOf(trigger(100.0), block), dt = 0.0).triggersFired.isEmpty())
        assertTrue(Triggers.check(p, 95.0, listOf(trigger(105.0), block), dt = 0.0).triggersFired == listOf(1L))
        assertTrue(Triggers.check(p, 105.0, listOf(trigger(105.1), block), dt = 0.0).triggersFired.isEmpty())
    }

    @Test
    fun `триггер срабатывает один раз и сбрасывается респавном`() {
        val trig = WorldObject(
            uid = 1, type = "trigger", beat = 0.0, x = 100.0, y = 0.0, w = 0.0, h = 0.0,
            implemented = false, action = "rotate", target = 2, value = 30.0, _fired = false,
        )
        val block = WorldObject(
            uid = 2, type = "block", beat = 2.0, x = 400.0, y = 0.0, w = 44.0, h = 44.0,
            implemented = true, rotation = 0.0,
        )
        val r1 = Triggers.check(PlayerState(x = 105.0), 95.0, listOf(trig, block), dt = 0.0)
        assertEquals(30.0, r1.world[1].rotation ?: 0.0, 1e-9)
        val r2 = Triggers.check(r1.player, 95.0, r1.world, dt = 0.0)
        assertEquals(30.0, r2.world[1].rotation ?: 0.0, 1e-9, "повторно не сработал")
        val rr = Triggers.resetPlayer(world = r2.world, fromBeat = 0.0, scale = 1.0)
        assertFalse(rr.world.any { it.type == "trigger" && it._fired == true }, "_fired сброшен")
        assertTrue(rr.triggersFired.isEmpty())
    }

    @Test
    fun `гравитационная зона не работает в кадре портала`() {
        val zone = WorldObject(
            uid = 1, type = "gravity", beat = 0.0, x = 0.0, y = 0.0, w = 0.0, h = 0.0,
            implemented = true, toBeat = 2.0, dir = -1, yTop = 0.0, yBottom = 600.0,
        )
        val p = PlayerState(x = 105.0, gravityDir = 1.0, gravityTarget = 1.0)
        val ev = Triggers.Events()
        val blocked = Triggers.updateGravityZones(p, listOf(zone), true, 0.05, ev)
        assertEquals(1.0, blocked.gravityTarget, 1e-9)
        assertEquals(0, ev.gravityIndicator)
        val passed = Triggers.updateGravityZones(p, listOf(zone), false, 0.05, ev)
        assertEquals(-1.0, passed.gravityTarget, 1e-9)
        assertEquals(1, ev.gravityIndicator)
    }

    @Test
    fun `портал со скоростью не включает dual и не меняет режим`() {
        val portal = WorldObject(
            uid = 1, type = "portal", beat = 0.0, x = 100.0, y = 0.0, w = 44.0, h = 132.0,
            implemented = true, mode = "dual", speed = "fast",
        )
        val p = PlayerState(x = 105.0, mode = PlayerMode.CUBE)
        val r = Triggers.check(p, 95.0, listOf(portal), dt = 0.0)
        assertEquals(1.243, r.speedMul, 1e-9)
        assertFalse(r.player.dual, "dual не включается веткой speed")
        assertEquals(PlayerMode.CUBE, r.player.mode)
        assertTrue(r.portalThisFrame)
    }

    @Test
    fun `неизвестное действие триггера не меняет цели`() {
        val trig = WorldObject(
            uid = 1, type = "trigger", beat = 0.0, x = 100.0, y = 0.0, w = 0.0, h = 0.0,
            implemented = false, action = "unknown", target = 2,
        )
        val block = WorldObject(
            uid = 2, type = "block", beat = 2.0, x = 400.0, y = 0.0, w = 44.0, h = 44.0,
            implemented = true, rotation = 10.0,
        )
        val r = Triggers.check(PlayerState(x = 105.0), 95.0, listOf(trig, block), dt = 0.0)
        assertEquals(listOf("Триггер: unknown (1)"), r.events.status)
        assertEquals(10.0, r.world[1].rotation ?: 0.0, 1e-9)
        assertEquals(listOf(1L), r.triggersFired)
    }
}
