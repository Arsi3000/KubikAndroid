package com.arsi.kubik

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.PadsRings
import com.arsi.kubik.physics.PlayerState
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ ПЭДОВ И КОЛЕЦ.
 *
 * `pads-rings-reference.json` снят агентом харнессом `tools/physics/pads-rings-harness.js`,
 * который исполняет НАСТОЯЩИЙ JS игры через `node:vm`. 83 сценария: все цвета пэдов,
 * повторное касание, кольца с телепортом и без, кулдаун, `alive=false`.
 *
 * Проверяем не только игрока, но и мутации объектов: `_used` у пада и `_cooldownUntil`
 * у обоих колец. Именно эти побочные эффекты легче всего потерять при переносе.
 */
class PadsRingsGoldenTest {

    private val tolerance = 1e-4

    private fun cases(): JsonArray {
        val stream = javaClass.getResourceAsStream("/pads-rings-reference.json")
            ?: fail("не найден pads-rings-reference.json в test/resources")
        return stream.bufferedReader().use { Gson().fromJson(it, JsonArray::class.java) }
    }

    /** uid в эталоне может повторяться (в модели агента его не было) — делаем уникальным по позиции. */
    private fun objects(arr: JsonArray): List<WorldObject> =
        arr.mapIndexed { i, el ->
            val o = el.asJsonObject
            WorldObject(
                uid = i.toLong(),
                type = o.str("type") ?: "object",
                beat = o.num("beat") ?: 0.0,
                x = o.num("x") ?: 0.0,
                y = o.num("y") ?: 0.0,
                w = o.num("w") ?: 44.0,
                h = o.num("h") ?: 44.0,
                implemented = o.get("implemented")?.asBoolean ?: true,
                color = o.str("color"),
                id = o.num("id"),
                toId = o.num("toId"),
                radius = o.num("radius"),
                _cooldownUntil = o.num("_cooldownUntil"),
                _used = o.get("_used")?.takeIf { !it.isJsonNull }?.asBoolean,
            )
        }

    private fun player(o: JsonObject) = PlayerState(
        x = o.num("x") ?: 0.0,
        y = o.num("y") ?: 0.0,
        vy = o.num("vy") ?: 0.0,
        grounded = o.get("grounded")?.asBoolean ?: true,
        gravityDir = o.num("gravityDir")?.toDouble() ?: 1.0,
        gravityTarget = o.num("gravityTarget")?.toDouble() ?: 1.0,
        mini = o.get("mini")?.asBoolean ?: false,
        h = o.num("h") ?: 44.0,
    )

    private fun JsonObject.num(n: String): Double? =
        this[n]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.str(n: String): String? =
        this[n]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun check(name: String, actual: Double, expected: Double?, field: String) {
        if (expected == null) return
        assertTrue(
            kotlin.math.abs(actual - expected) <= tolerance,
            "$name · $field: ожидалось $expected, получено $actual",
        )
    }

    @Test
    fun `пэды и кольца совпадают с оригинальной JS-логикой`() {
        val cases = cases()
        assertTrue(cases.size() >= 60, "эталон подозрительно мал: ${cases.size()} сценариев")

        var checked = 0
        for (el in cases) {
            val c = el.asJsonObject
            val name = c.get("name").asString
            val input = c.getAsJsonObject("input")
            val expected = c.getAsJsonObject("expected")
            val after = c.getAsJsonObject("after")

            val world = objects(input.getAsJsonArray("objects"))
            val now = input.num("time") ?: 0.0
            val speedMul = input.num("speedMul") ?: 1.0
            val alive = input.getAsJsonObject("player").get("alive")?.asBoolean ?: true

            // Эталон снимался с ОДНОЙ функцией за сценарий (поле func): в оригинале
            // checkPads живёт внутри физики, checkRings — после коллизий, и мешать их
            // в одном сравнении нельзя. Зовём ровно то, что звал харнесс.
            val func = c.get("func")?.asString ?: "checkPads"
            val pads: PadsRings.PadResult
            val rings: PadsRings.RingResult
            if (func == "checkRings") {
                pads = PadsRings.PadResult(player(input.getAsJsonObject("player")), world, emptyMap(), speedMul)
                rings = PadsRings.checkRings(pads.player, pads.objects, now = now, alive = alive)
            } else {
                pads = PadsRings.checkPads(player(input.getAsJsonObject("player")), world, speedMul = speedMul)
                rings = PadsRings.RingResult(pads.player, pads.objects, emptyMap())
            }
            val p = rings.player

            check(name, p.x, expected.num("x"), "x")
            check(name, p.y, expected.num("y"), "y")
            check(name, p.vy, expected.num("vy"), "vy")
            check(name, p.h, expected.num("h"), "h")
            check(name, p.gravityDir.toDouble(), expected.num("gravityDir"), "gravityDir")
            check(name, p.gravityTarget.toDouble(), expected.num("gravityTarget"), "gravityTarget")
            // speedState.mul — не поле игрока: эталон пишет его в after.speedMul
            check(name, pads.speedMul, after.num("speedMul"), "speedMul")
            assertEquals(expected.get("grounded").asBoolean, p.grounded, "$name · grounded")
            assertEquals(expected.get("mini").asBoolean, p.mini, "$name · mini")
            assertEquals(expected.get("mode").asString, p.mode.name.lowercase(), "$name · mode")

            // Побочные эффекты на объектах: _used и _cooldownUntil по позициям.
            val afterObjs = after.getAsJsonArray("objects")
            afterObjs.forEachIndexed { i, a ->
                val ao = a.asJsonObject
                val got = rings.world[i]
                if (ao.has("_used")) {
                    assertEquals(ao.get("_used").asBoolean, got._used == true, "$name · объект $i · _used")
                }
                check(name, got._cooldownUntil ?: 0.0, ao.num("_cooldownUntil"), "объект $i · _cooldownUntil")
            }
            checked++
        }
        assertEquals(cases.size(), checked)
    }
}
