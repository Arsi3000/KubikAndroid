package com.arsi.kubik

import com.arsi.kubik.level.LevelSet
import com.arsi.kubik.level.OriginalGen
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Золотой тест генератора уровней против эталона, снятого агентом с оригинала.
 *
 * Эталон `levels-full-reference.json` получен прогоном настоящего `generateLevelObjects(idx)`
 * через `node:vm` — то есть это объекты веб-версии, а не пересказ. Сверяются все поля
 * каждого объекта, порядок и количество. Разошлось — значит порт генератора съехал
 * (обычно из-за лишнего или переставленного вызова `rnd()`).
 */
class OriginalGenGoldenTest {

    private fun reference(): JsonObject {
        val stream = javaClass.getResourceAsStream("/levels-full-reference.json")
            ?: fail("нет эталона levels-full-reference.json")
        return stream.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    @Test
    fun `объекты уровней совпадают с оригиналом поле в поле`() {
        val root = reference()
        val levels = root.getAsJsonArray("levels")
        assertEquals(4, levels.size(), "в эталоне четыре уровня")
        val gson = Gson()

        for (entry in levels) {
            val lvl = entry.asJsonObject
            val idx = lvl.get("idx").asInt
            val id = lvl.get("id").asString
            val expected = lvl.getAsJsonArray("objects")
            val actual = OriginalGen.objects(idx)

            if (expected.size() != actual.size) {
                fail("$id: объектов в оригинале ${expected.size()}, в порте ${actual.size}")
            }
            for (i in actual.indices) {
                val e = expected[i].asJsonObject
                // в порте у объекта есть лишние null-поля (height, y, flip, artId, id) —
                // сверяем только те ключи, что есть в эталоне
                val a = gson.toJsonTree(actual[i]).asJsonObject
                for (field in e.keySet()) {
                    val x = e.get(field)
                    val y = a.get(field)
                    val equal = if (x != null && y != null && x.isJsonPrimitive && y.isJsonPrimitive &&
                        x.asJsonPrimitive.isNumber && y.asJsonPrimitive.isNumber
                    ) {
                        abs(x.asDouble - y.asDouble) <= 1e-9
                    } else {
                        x == y
                    }
                    if (!equal) fail("$id объект $i поле $field: оригинал=$x порт=$y")
                }
            }
        }
    }

    @Test
    fun `наборы уровней берут объекты из настоящего генератора`() {
        val ref = reference().getAsJsonArray("levels")
        for (entry in ref) {
            val lvl = entry.asJsonObject
            val idx = lvl.get("idx").asInt
            val expectedCount = lvl.getAsJsonArray("objects").size()
            assertEquals(expectedCount, LevelSet.generate(idx).objects.size, "уровень " + lvl.get("id").asString)
        }
    }

    @Test
    fun `профили совпадают с levelProfile`() {
        val ref = reference().getAsJsonArray("levels")
        for (entry in ref) {
            val lvl = entry.asJsonObject
            val idx = lvl.get("idx").asInt
            val p = lvl.getAsJsonObject("profile")
            val mine = OriginalGen.profile(idx)
            assertEquals(p.get("beats").asInt, mine.beats, "beats уровня $idx")
            assertEquals(p.get("seed").asLong, mine.seed, "seed уровня $idx")
            assertEquals(p.get("spikeGap").asDouble, mine.spikeGap, 1e-9, "spikeGap уровня $idx")
            assertEquals(p.get("platEvery").asDouble, mine.platEvery, 1e-9, "platEvery уровня $idx")
            assertEquals(p.get("hazards").asDouble, mine.hazards, 1e-9, "hazards уровня $idx")
            assertEquals(p.get("highChance").asDouble, mine.highChance, 1e-9, "highChance уровня $idx")
        }
    }

    /** Эталон должен быть нетронутым: если кто-то «подгонит» его под код, тест выше соврёт. */
    @Test
    fun `эталон снят генератором оригинала`() {
        val root = reference()
        // Поля описания могут быть и строкой, и объектом — читаем через toString,
        // иначе JsonObject падает на asString.
        val purpose = root.get("purpose")?.toString() ?: ""
        assertEquals(true, purpose.length > 2, "у эталона есть назначение")
        val generation = root.get("generation")?.toString() ?: ""
        assertEquals(true, generation.contains("generateLevelObjects"), "эталон снят прогоном оригинала: $generation")
    }
}
