package com.arsi.kubik

import com.arsi.kubik.level.generateLevelData
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonElement
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.fail

class LevelGenGoldenTest {
    @Test
    fun `generated levels match original JS`() {
        val stream = javaClass.getResourceAsStream("/levelgen-reference.json") ?: fail("Missing reference")
        val root = stream.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
        val cases = root.getAsJsonArray("cases")
        if (cases.size() != 25) fail("Expected 25 seeds, got ${cases.size()}")
        val gson = Gson()
        for (entry in cases) {
            val case = entry.asJsonObject
            val seed = case.get("seed").asLong
            val level = generateLevelData(seed, root.get("beats").asInt)
            fun compare(expected: JsonElement, actual: JsonElement, label: String) {
                if (expected != actual) fail("seed=$seed $label: JS=$expected Kotlin=$actual")
            }
            compare(case.get("bpm"), gson.toJsonTree(level.bpm), "bpm")
            compare(case.get("locations"), gson.toJsonTree(level.locations), "locations")
            val expected = case.getAsJsonArray("objects")
            compare(case.get("count"), gson.toJsonTree(level.objects.size), "count")
            if (expected.size() != level.objects.size) fail("seed=$seed objects: JS=${expected.size()} Kotlin=${level.objects.size}")
            for (i in level.objects.indices) {
                val e = expected[i].asJsonObject
                val a = gson.toJsonTree(level.objects[i]).asJsonObject
                for (field in e.keySet() + a.keySet()) {
                    val x = e.get(field); val y = a.get(field)
                    val equal = if (x != null && y != null && x.isJsonPrimitive && y.isJsonPrimitive &&
                        x.asJsonPrimitive.isNumber && y.asJsonPrimitive.isNumber)
                        abs(x.asDouble - y.asDouble) <= 1e-9 else x == y
                    if (!equal) fail("seed=$seed object=$i field=$field: JS=$x Kotlin=$y")
                }
            }
        }
        println("Levelgen: ${cases.size()} seeds matched")
    }
}
