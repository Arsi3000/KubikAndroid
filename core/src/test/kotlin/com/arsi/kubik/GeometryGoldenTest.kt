package com.arsi.kubik

import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.normalizeObject
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ ГЕОМЕТРИИ ОБЪЕКТОВ УРОВНЯ.
 *
 * geometry-reference.json снят харнессом tools/levelgen/geometry-harness.js
 * напрямую с normalizeObject из 03-fx/03-fx.js (node:vm, исходник без правок).
 * 90 входов покрывают все ветки switch и граничные случаи. Поле uid заменено
 * порядковым номером (счётчик вызовов зависит от порядка).
 *
 * Допуск 1e-9. Перед компиляцией порт проверен JS-зеркалом
 * (tools/levelgen/mirror-check.js): расхождений 0.
 */
class GeometryGoldenTest {

    private val tolerance = 1e-9

    /** Жесткая проверка: тип, индекс, поле, оба значения. Одна строка на ошибку. */
    private fun eq(a: JsonElement?, b: Any?, type: String, ordinal: Int, field: String) {
        val equal = when {
            a == null || a.isJsonNull -> b == null
            b == null -> false
            a.isJsonPrimitive && a.asJsonPrimitive.isNumber && b is Number ->
                abs(a.asDouble - b.toDouble()) <= tolerance
            a.isJsonPrimitive && a.asJsonPrimitive.isBoolean && b is Boolean ->
                a.asBoolean == b
            a.isJsonPrimitive && b is String -> a.asString == b
            else -> false
        }
        if (!equal) fail("type=$type case=$ordinal field=$field: JS=$a Kotlin=$b")
    }

    private fun JsonObject.num(name: String) = this[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
    private fun JsonObject.str(name: String) = this[name]?.takeIf { it.isJsonPrimitive && !it.asJsonPrimitive.isBoolean }?.let {
        if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else null
    }
    /** Any-typed JS values (id/artId/target/value/dir/speed) — number or string. */
    private fun JsonObject.any(name: String): Any? = this[name]?.let { el ->
        if (el.isJsonNull) null
        else if (el.isJsonPrimitive && el.asJsonPrimitive.isNumber) el.asDouble
        else if (el.isJsonPrimitive && el.asJsonPrimitive.isBoolean) el.asBoolean
        else if (el.isJsonPrimitive && el.asJsonPrimitive.isString) el.asString
        else el.toString()
    }

    @Test
    fun `геометрия объектов совпадает с оригинальной JS-функцией`() {
        val stream = javaClass.getResourceAsStream("/geometry-reference.json")
            ?: fail("нет geometry-reference.json в test/resources")
        val root = stream.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
        val meta = root.getAsJsonObject("meta")
        val unit = meta.get("unit").asDouble
        val ppb = meta.get("pixelsPerBeat").asDouble
        val worldHeight = meta.get("worldHeight").asDouble
        val viewportHeight = meta.get("viewportHeight").asDouble
        val groundHeight = meta.get("groundHeight").asDouble

        val cases = root.getAsJsonArray("cases")
        var checked = 0
        for (entry in cases) {
            val c = entry.asJsonObject
            val i = c.get("ordinal").asInt
            val raw = c.getAsJsonObject("input")
            val obj = RawObject(
                type = raw.str("type") ?: fail("case=$i: нет type"),
                beat = raw.num("beat") ?: fail("case=$i: нет beat"),
                v = raw.num("v"), y = raw.num("y"), height = raw.num("height"),
                r = raw.num("r"), color = raw.str("color"), mode = raw.str("mode"),
                speed = raw.num("speed"), dir = raw.any("dir"), letter = raw.str("letter"),
                id = raw.any("id"), artId = raw.any("artId"), toId = raw.num("toId"),
                fromBeat = raw.num("fromBeat"), toBeat = raw.num("toBeat"),
                w = raw.num("w"), h = raw.num("h"), rotSpeed = raw.num("rotSpeed"),
                action = raw.str("action"), target = raw.any("target"),
                value = raw.any("value"), dx = raw.num("dx"), dy = raw.num("dy"),
                flip = raw["flip"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean,
                z = raw.num("z"), groupId = raw.num("groupId"), layer = raw.num("layer"),
                rotation = raw.num("rotation"), hitPadX = raw.num("hitPadX"),
                ease = raw.num("ease"), yTop = raw.num("yTop"), yBottom = raw.num("yBottom"),
                opacity = raw.num("opacity"), swingAmp = raw.num("swingAmp"),
                swingSpeed = raw.num("swingSpeed"), hp = raw.num("hp"), bars = raw.num("bars"),
                kind = raw.str("kind"),
            )
            val actual = normalizeObject(raw = obj, unit = unit, pixelsPerBeat = ppb,
                worldHeight = worldHeight, viewportHeight = viewportHeight,
                groundHeight = groundHeight, uid = (i + 1).toLong()).withoutUid()
            val expected = c.getAsJsonObject("result")
            val type = obj.type
            for (field in meta.getAsJsonArray("fields")) {
                val name = field.asString
                eq(expected.get(name), actual[name], type, i, name)
                checked++
            }
        }
        println("Geometry: ${cases.size()} cases × ${meta.getAsJsonArray("fields").size()} fields = $checked проверок; UUID исключён")
    }
}
