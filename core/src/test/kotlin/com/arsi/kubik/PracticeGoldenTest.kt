package com.arsi.kubik

import com.arsi.kubik.game.Practice
import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.ChipCoyote
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Практика и чекпоинты против эталона `practice-reference.json` (25 сценариев).
 * Эталон снят прогоном НАСТОЯЩЕГО JS через node:vm (`practice-harness.js`),
 * ожидания не написаны руками. Тест повторяет `runOne()` харнесса:
 *   makeLevelData → buildLevel → buildCheckpoints → checkpointIndexAtBeat →
 *   setPlayer → snapshotMode → resetPlayer(fromBeat, snap) → getPlayer.
 */
class PracticeGoldenTest {

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/practice-reference.json")
            ?: fail("нет эталона practice-reference.json")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun mode(name: String): PlayerMode = when (name) {
        "ship" -> PlayerMode.SHIP
        "ball" -> PlayerMode.BALL
        "ufo" -> PlayerMode.UFO
        "robot" -> PlayerMode.ROBOT
        "spider" -> PlayerMode.SPIDER
        "wave" -> PlayerMode.WAVE
        "swing" -> PlayerMode.SWING
        else -> PlayerMode.CUBE
    }

    /**
     * `makeLevelData()` из gen-practice-reference.js.
     * Горизонт: `max(16, ceil(max(input.beat, явные, порталы)) + 2)`.
     * Объекты: порталы + спайк на горизонте. Явные чекпоинты — в `data`.
     */
    private data class LevelData(
        val objects: List<WorldObject>,
        val explicit: List<Double>?,
    )

    private fun makeLevelData(inp: JsonObject): LevelData {
        val beats = inp.getAsJsonArray("beats")
        val explicit = ArrayList<Double>()
        val portals = ArrayList<WorldObject>()
        for (e in beats) {
            if (e.isJsonPrimitive && e.asJsonPrimitive.isNumber) {
                val n = e.asDouble
                if (n.isFinite()) explicit.add(n)
            } else if (e.isJsonObject) {
                val o = e.asJsonObject
                val modeStr = o.get("mode")?.takeIf { !it.isJsonNull }?.asString
                val speedVal = o.get("speed")?.takeIf { !it.isJsonNull }?.asString
                portals.add(WorldObject(
                    uid = 0L,
                    type = "portal",
                    beat = o.get("beat").asDouble,
                    x = o.get("beat").asDouble * PhysicsConfig.PIXELS_PER_BEAT,
                    y = 0.0,
                    w = 44.0,     // normalizeObject: w = blockUnit
                    h = 0.0,
                    implemented = true,
                    mode = modeStr,
                    speed = speedVal,
                ))
            }
        }
        val allBeats = ArrayList<Double>()
        allBeats.add(inp.get("beat").asDouble)
        allBeats.addAll(explicit)
        allBeats.addAll(portals.map { it.beat })
        val horizon = maxOf(16.0, (kotlin.math.ceil(allBeats.maxOrNull() ?: 0.0) + 2.0))
        val objects = ArrayList<WorldObject>(portals)
        objects.add(WorldObject(
            uid = objects.size.toLong(),
            type = "spike",
            beat = horizon,
            x = horizon * PhysicsConfig.PIXELS_PER_BEAT,
            y = 0.0,
            w = 44.0,
            h = 0.0,
            implemented = true,
        ))
        return LevelData(objects, explicit.takeIf { it.isNotEmpty() })
    }

    private fun buffsOf(json: JsonObject?): ChipCoyote.Buffs {
        if (json == null) return ChipCoyote.Buffs()
        fun d(key: String) = json.get(key)?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
        return ChipCoyote.Buffs(
            chip = d("chip"), key = d("key"), core = d("core"),
            cell = d("cell"), sign = d("sign"), clover = d("clover"),
        )
    }

    /** Сравнение buff-массивов в формате эталона: пустой объект = все нули. */
    private fun assertBuffs(actual: ChipCoyote.Buffs, expected: JsonObject, id: String) {
        assertEquals(expected.get("chip")?.asDouble ?: 0.0, actual.chip, "$id.activeBuffs.chip")
        assertEquals(expected.get("key")?.asDouble ?: 0.0, actual.key, "$id.activeBuffs.key")
        assertEquals(expected.get("core")?.asDouble ?: 0.0, actual.core, "$id.activeBuffs.core")
        assertEquals(expected.get("cell")?.asDouble ?: 0.0, actual.cell, "$id.activeBuffs.cell")
        assertEquals(expected.get("sign")?.asDouble ?: 0.0, actual.sign, "$id.activeBuffs.sign")
        assertEquals(expected.get("clover")?.asDouble ?: 0.0, actual.clover, "$id.activeBuffs.clover")
    }

    private fun assertDoubles(expected: JsonArray, actual: List<Double>, id: String) {
        assertEquals(expected.size(), actual.size, "$id.checkpoints.size: $actual")
        for (i in 0 until expected.size()) {
            assertEquals(expected[i].asDouble, actual[i], "$id.checkpoints[$i]")
        }
    }

    /** Один прогон сценария, дословно повторяющий `runOne()` из practice-harness.js. */
    private fun runScenario(step: JsonObject) {
        val id = step.get("id").asString
        val inp = step.getAsJsonObject("input")
        val exp = step.getAsJsonObject("expected")

        // makeLevelData → buildLevel → setLevel → buildCheckpoints
        val data = makeLevelData(inp)
        val level = Practice.buildLevel(data.objects)
        val built = Practice.buildCheckpoints(data.explicit, level)

        // checkpoints
        assertDoubles(exp.getAsJsonArray("checkpoints"), built.checkpoints, id)

        // checkpointIndexAtBeat
        val beat = inp.get("beat").asDouble
        val index = Practice.indexAtBeat(built.checkpoints, beat)
        assertEquals(exp.get("index").asDouble.toInt(), index, "$id.index")

        // setPlayer
        val pj = inp.getAsJsonObject("player")
        val buffs = buffsOf(pj.getAsJsonObject("activeBuffs"))
        val player = PlayerState(
            mode = mode(pj.get("mode")?.asString ?: "cube"),
            gravityDir = pj.get("gravityDir")?.asDouble ?: 1.0,
            vy = pj.get("vy")?.asDouble ?: 0.0,
        )

        // snapshot + resetPlayer(fromBeat, snap), now = input.beat (как в харнессe)
        val fromBeat = if (index >= 0) built.checkpoints[index] else 0.0
        val snap = if (index >= 0) Practice.snapshotMode(player) else null
        val after = Practice.resetPlayer(
            fromBeat = fromBeat,
            snapshot = snap,
            objects = level,
            now = beat,
            buffs = buffs,
        )

        val pa = exp.getAsJsonObject("playerAfter")
        assertEquals(pa.get("x").asDouble, after.player.x, "$id.playerAfter.x")
        assertEquals(pa.get("y").asDouble, after.player.y, "$id.playerAfter.y")
        assertEquals(pa.get("vy").asDouble, after.player.vy, "$id.playerAfter.vy")
        assertEquals(pa.get("mode").asString, after.player.mode.name.lowercase(), "$id.playerAfter.mode")
        assertEquals(pa.get("gravityDir").asDouble, after.player.gravityDir, "$id.playerAfter.gravityDir")
        assertEquals(pa.get("invulnUntil").asDouble, after.invulnUntil, "$id.playerAfter.invulnUntil")
        assertEquals(pa.get("alive").asBoolean, after.alive, "$id.playerAfter.alive")
        assertBuffs(after.buffs, pa.getAsJsonObject("activeBuffs"), id)
    }

    @Test
    fun `25 сценариев эталона совпадают с портом`() {
        val steps = root().getAsJsonArray("steps")
        assertEquals(25, steps.size(), "в эталоне должно быть 25 сценариев")
        val ids = HashSet<String>()
        for (s in steps) {
            val step = s.asJsonObject
            val id = step.get("id").asString
            assertTrue(ids.add(id), "дублирующийся id: $id")
            try {
                runScenario(step)
            } catch (e: AssertionError) {
                fail("$id: ${e.message}")
            }
        }
    }

    @Test
    fun `метаданные эталона целы`() {
        val r = root()
        assertEquals("kubik-practice-reference/2", r.get("format").asString)
        val gen = r.getAsJsonObject("generation").getAsJsonObject("source")
        assertEquals(200.0, gen.getAsJsonObject("config").get("pixelsPerBeat").asDouble)
        assertEquals(44.0, gen.getAsJsonObject("config").get("blockUnit").asDouble)
        assertEquals(4, gen.getAsJsonArray("files").size())
    }
}
