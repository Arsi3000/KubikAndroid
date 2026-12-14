package com.arsi.kubik

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.ChipCoyote
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.physics.PlayerMode
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ ЧИП-БАФФА И COYOTE TIME.
 *
 * Эталон `chip-coyote-reference.json` снят харнессом `tools/physics/chip-coyote-harness.js`,
 * исполняющим настоящий JS игры через `node:vm`. 51 сценарий: разбивание блока чипом,
 * посадка, потолок, стамп, сбор реликвии, coyote-прыжок в пределах 0,1 с и после.
 */
class ChipCoyoteGoldenTest {

    private val tolerance = 1e-4

    private fun cases(): JsonArray {
        val stream = javaClass.getResourceAsStream("/chip-coyote-reference.json")
            ?: fail("не найден chip-coyote-reference.json")
        return stream.bufferedReader().use { Gson().fromJson(it, JsonArray::class.java) }
    }

    private fun JsonObject.num(n: String): Double? =
        this[n]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.str(n: String): String? =
        this[n]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.flag(n: String): Boolean? =
        this[n]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private fun buffs(o: JsonObject): ChipCoyote.Buffs {
        val b = o.getAsJsonObject("activeBuffs") ?: return ChipCoyote.Buffs()
        return ChipCoyote.Buffs(
            chip = b.num("chip") ?: 0.0,
            key = b.num("key") ?: 0.0,
            core = b.num("core") ?: 0.0,
            cell = b.num("cell") ?: 0.0,
            sign = b.num("sign") ?: 0.0,
            clover = b.num("clover") ?: 0.0,
        )
    }

    private fun player(o: JsonObject) = PlayerState(
        x = o.num("x") ?: 0.0,
        y = o.num("y") ?: 0.0,
        vy = o.num("vy") ?: 0.0,
        grounded = o.flag("grounded") ?: true,
        mode = when (o.str("mode")) {
            "ship" -> PlayerMode.SHIP
            "ball" -> PlayerMode.BALL
            "ufo" -> PlayerMode.UFO
            "robot" -> PlayerMode.ROBOT
            "spider" -> PlayerMode.SPIDER
            "wave" -> PlayerMode.WAVE
            "swing" -> PlayerMode.SWING
            else -> PlayerMode.CUBE
        },
        gravityDir = o.num("gravityDir")?.toDouble() ?: 1.0,
        gravityTarget = o.num("gravityTarget")?.toDouble() ?: 1.0,
        mini = o.flag("mini") ?: false,
        h = o.num("h") ?: 44.0,
        holding = o.flag("holding") ?: false,
        comboJumps = o.num("comboJumps")?.toInt() ?: 0,
        rotation = o.num("rotation") ?: 0.0,
    )

    private fun objects(arr: JsonArray?): List<WorldObject> =
        (arr ?: JsonArray()).mapIndexed { i, el ->
            val o = el.asJsonObject
            WorldObject(
                uid = o.num("uid")?.toLong() ?: (i + 1).toLong(),
                type = o.str("type") ?: "block",
                beat = o.num("beat") ?: 0.0,
                x = o.num("x") ?: 0.0,
                y = o.num("y") ?: 0.0,
                w = o.num("w") ?: 44.0,
                h = o.num("h") ?: 44.0,
                implemented = o.flag("implemented") ?: true,
                color = o.str("color"),
                id = o.num("id"),
                toId = o.num("toId"),
                radius = o.num("radius"),
                _cooldownUntil = o.num("_cooldownUntil"),
                _used = o.flag("_used"),
            )
        }

    private fun check(name: String, got: Double, want: Double?, field: String) {
        if (want == null) return
        assertTrue(abs(got - want) <= tolerance, "$name · $field: ожидалось $want, получено $got")
    }

    @Test
    fun `чип-бафф и coyote time совпадают с оригиналом`() {
        val cases = cases()
        assertTrue(cases.size() >= 40, "эталон подозрительно мал: ${cases.size()}")

        for (el in cases) {
            val c = el.asJsonObject
            val name = c.get("name").asString
            val func = c.get("func").asString
            val input = c.getAsJsonObject("input")
            val expected = c.getAsJsonObject("expected")
            val p0 = player(input.getAsJsonObject("player"))
            val world = objects(input.getAsJsonArray("objects"))
            val dt = input.num("dt") ?: (1.0 / 60.0)
            val now = input.num("time") ?: 0.0
            val b0 = buffs(input.getAsJsonObject("player"))
            val coyoteUntil = input.getAsJsonObject("player").num("coyoteUntil") ?: 0.0
            val slowUntil = input.getAsJsonObject("player").num("slowUntil") ?: 0.0
            val slowCharged = input.getAsJsonObject("player").flag("slowCharged") ?: false
            val alive = input.getAsJsonObject("player").flag("alive") ?: true

            // callCount: некоторые сценарии зовут функцию несколько кадров подряд
            // («second-frame» = второй вызов), состояние переносится между вызовами
            val calls = (input.num("callCount") ?: 1.0).toInt().coerceAtLeast(1)
            val p: PlayerState
            val buf: ChipCoyote.Buffs
            val coy: Double
            if (func == "cubeStep") {
                var cur = p0
                var cb = b0
                var cc = coyoteUntil
                var cs = slowUntil
                var cch = slowCharged
                repeat(calls) {
                    val r = ChipCoyote.cubeStep(
                        cur, now = now, dt = dt, buffs = cb,
                        coyoteUntil = cc, slowUntil = cs, slowCharged = cch,
                    )
                    cur = r.player; cb = r.buffs; cc = r.coyoteUntil
                    cs = r.slowUntil; cch = r.slowCharged
                }
                p = cur; buf = cb; coy = cc
            } else {
                val r = ChipCoyote.checkCollisions(
                    p0, world, buffs = b0, dt = dt, now = now, alive = alive,
                    coyoteUntil = coyoteUntil, slowUntil = slowUntil, slowCharged = slowCharged,
                )
                p = r.player; buf = r.buffs; coy = r.coyoteUntil
            }

            check(name, p.x, expected.num("x"), "x")
            check(name, p.y, expected.num("y"), "y")
            check(name, p.vy, expected.num("vy"), "vy")
            check(name, p.h, expected.num("h"), "h")
            check(name, coy, expected.num("coyoteUntil"), "coyoteUntil")
            check(name, p.comboJumps.toDouble(), expected.num("comboJumps"), "comboJumps")
            check(name, p.gravityDir.toDouble(), expected.num("gravityDir"), "gravityDir")
            assertEquals(expected.flag("grounded"), p.grounded, "$name · grounded")
            assertEquals(expected.flag("mini"), p.mini, "$name · mini")
            assertEquals(expected.flag("holding"), p.holding, "$name · holding")
            // в сценариях cubeStep заряды не наблюдаются — сравниваем только там, где они есть
            expected.get("activeBuffs")?.takeIf { it.isJsonObject }?.let { el ->
                val expBuffs = el.asJsonObject
                assertEquals(expBuffs.num("chip") ?: 0.0, buf.chip, tolerance, "$name · chip")
                assertEquals(expBuffs.num("sign") ?: 0.0, buf.sign, tolerance, "$name · sign")
            }
        }
    }
}
