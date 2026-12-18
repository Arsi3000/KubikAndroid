package com.arsi.kubik

import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.render.Skins
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Скины и цвета игрока против эталона из `skins-reference.json` (46 сценариев).
 *
 * Эталон снят с настоящего JS через node:vm (буквальный текст исходников),
 * ожидания не написаны руками. Здесь проверяется ТОЛЬКО данные и логика порта:
 * выбор/валидация скина, цвета по режимам, локации, ширина обводки,
 * чтение/запись `gd_skin`. Отрисовка (операции canvas, градиенты, glow,
 * а также `opsCount`/`colorsUsed`) — задача рендера и этим тестом не проверяется.
 *
 * Gson: `JsonElement.asDouble` — свойство, не метод (`asDouble`, без скобок).
 */
class SkinsGoldenTest {

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/skins-reference.json") ?: fail("нет эталона skins-reference.json")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    /** Хранилище сценария: точная копия управляемого localStorage из харнесса. */
    private class MapStore(val data: MutableMap<String, String>) : Skins.Store {
        override fun get(k: String): String? = data[k]
        override fun put(k: String, v: String) { data[k] = v }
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

    /** `#0ff` из эталона → `0x00FFFF`, `#f0f0f0` → `0xF0F0F0`. */
    private fun hex(s: String): Int {
        var v = s.removePrefix("#")
        if (v.length == 3) v = v.map { "$it$it" }.joinToString("")
        return v.toInt(16)
    }

    private fun boundaries(locs: com.google.gson.JsonArray?): List<Skins.LocationBoundary> {
        if (locs == null) return emptyList()
        return (0 until locs.size()).map { i ->
            val o = locs[i].asJsonObject
            Skins.LocationBoundary(o.get("name").asString, o.get("fromBeat")?.asDouble)
        }
    }

    /** Прогон сценария: загрузка → (change) → (forceSkin) → цвет/скин после. */
    private class Outcome(
        val skinBefore: String,
        val skinAfter: String,
        val colorBefore: Int,
        val colorAfter: Int,
        val locationName: String,
        val stored: Map<String, String>,
        val secondSkinAfter: String?,
    )

    private fun run(inp: JsonObject): Outcome {
        val storage = inp.getAsJsonObject("storage")
        val data = storage.entrySet().associate { it.key to it.value.asString }.toMutableMap()
        val store = MapStore(data)

        var skin = Skins.load(store)
        val skinBefore = skin
        val mode = mode(inp.get("mode")?.asString ?: "cube")
        val locs = inp.getAsJsonArray("locs")
        val b = boundaries(locs)
        val x = inp.get("x")?.asDouble ?: 0.0
        val loc = Skins.locationForX(x, b)
        val colorBefore = Skins.playerColor(mode, skin, loc, false, b)

        val changeTo = inp.get("changeTo")?.takeIf { !it.isJsonNull }?.asString
        if (changeTo != null) skin = Skins.select(store, skin, changeTo)

        // Прямая подмена playerSkin в памяти: валидации нет, но drawSkin fallback.
        val force = inp.get("forceSkin")?.takeIf { !it.isJsonNull }?.asString
        if (force != null) skin = force

        val colorAfter = Skins.playerColor(mode, skin, loc, false, b)

        // Перезапуск (P-PERSIST): харнест подменяет storage результатом первого
        // прогона — Object.assign({}, input.secondRun, { storage: result.storage }).
        // Пустое secondRun.storage игнорируется; грузим то, что реально записалось.
        val second = inp.get("secondRun")?.takeIf { !it.isJsonNull }?.asJsonObject
        val secondSkin = if (second != null) Skins.load(store) else null

        return Outcome(skinBefore, skin, colorBefore, colorAfter, loc, data.toMap(), secondSkin)
    }

    @Test
    fun `скины и цвета совпадают с эталоном во всех 46 сценариях`() {
        val r = root()
        val scenarios = r.getAsJsonArray("scenarios")
        val expList = r.getAsJsonArray("expected")
        assertEquals(46, scenarios.size(), "в эталоне 46 сценариев")
        assertEquals(46, expList.size(), "в эталоне 46 ожиданий")

        val expectedById = (0 until expList.size()).associate { i ->
            val o = expList[i].asJsonObject
            o.get("id").asString to o.getAsJsonObject("expected")
        }

        var checked = 0
        for (i in 0 until scenarios.size()) {
            val sc = scenarios[i].asJsonObject
            val id = sc.get("id").asString
            val inp = sc.getAsJsonObject("input")
            val e = expectedById[id] ?: fail("нет ожидания для $id")
            val got = run(inp)

            // Константы и перечисления — одинаковы в каждом сценарии.
            assertEquals(
                listOf("cyber", "dragon", "racer"),
                Skins.AVAILABLE, "$id: список скинов",
            )
            assertEquals(
                Skins.AVAILABLE, Skins.DRAW_KEYS, "$id: ключи SKIN_DRAW",
            )
            val expModeColors = e.getAsJsonObject("modeColors").entrySet()
                .associate { it.key to hex(it.value.asString) }
            assertEquals(expModeColors, Skins.MODE_COLORS, "$id: MODE_COLORS")

            // Выбор и цвет.
            assertEquals(e.get("skinBefore").asString, got.skinBefore, "$id: skinBefore")
            assertEquals(e.get("skinAfter").asString, got.skinAfter, "$id: skinAfter")
            assertEquals(hex(e.get("colorBefore").asString), got.colorBefore, "$id: colorBefore")
            assertEquals(hex(e.get("colorAfter").asString), got.colorAfter, "$id: colorAfter")
            assertEquals(e.get("locationName").asString, got.locationName, "$id: локация")

            // Хранилище: эталон хранит все ключи, в том числе посторонние.
            val expStore = e.getAsJsonObject("storage").entrySet()
                .associate { it.key to it.value.asString }
            assertEquals(expStore, got.stored, "$id: содержимое хранилища")

            // Переживание записи между запусками (P-PERSIST).
            val second = e.get("secondRun")?.takeIf { !it.isJsonNull }?.asJsonObject
            if (second != null) {
                assertEquals(
                    second.get("skinAfter").asString, got.secondSkinAfter,
                    "$id: скин после второго запуска",
                )
                val expSecondStore = second.getAsJsonObject("storage").entrySet()
                    .associate { it.key to it.value.asString }
                assertEquals(expSecondStore, got.stored, "$id: хранилище после второго запуска")
            }

            // Ширина обводки тела:
            //  cube   — по скину (dragon 1, cyber/racer 2);
            //  ship   — 2 у всех; swing идёт по ship-пути;
            //  robot  — cube-скин + глаза/антенна.
            // dragon масштабируется с размером: s*0.0227, при s=44 → 1.
            // Группа «трейл» меряет обводку ЧАСТИЦ и режимов (там бывают 1.2, 1.067
            // и пустые массивы) — это не толщина тела, здесь не проверяем.
            if (sc.get("group")?.asString != "трейл") {
                val m = mode(inp.get("mode")?.asString ?: "cube")
                val size = (inp.get("size")?.asDouble ?: 44.0)
                val expectedStroke = when (m) {
                    PlayerMode.CUBE, PlayerMode.ROBOT -> e.getAsJsonArray("strokeWidths")[0].asDouble
                    PlayerMode.SHIP, PlayerMode.SWING -> 2.0
                    else -> null
                }
                if (expectedStroke != null) {
                    val actual = Skins.strokeWidth(got.skinAfter, m, size) ?: fail("$id: нет обводки")
                    assertEquals(expectedStroke, actual, 1e-9, "$id: ширина обводки")
                }
            }

            checked++
        }
        assertEquals(46, checked, "проверено сценариев")
        println("skins-reference.json: проверено $checked сценариев из 46")
    }

    @Test
    fun `валидация ключа строгая и не делает запись при старте`() {
        val store = MapStore(mutableMapOf("gd_hero_skins" to "off"))
        assertEquals("cyber", Skins.load(store))
        assertEquals(setOf("gd_hero_skins"), store.data.keys, "при старте gd_skin не пишется")

        for (bad in listOf(null, "", "bogus", "CYBER", " cyber", "racer ")) {
            assertEquals("cyber", Skins.validate(bad), "битый ключ $bad")
        }
        for (good in Skins.AVAILABLE) {
            assertEquals(good, Skins.validate(good))
        }
    }

    @Test
    fun `change невалидного значения не меняет скин и не пишет в хранилище`() {
        val store = MapStore(mutableMapOf(Skins.STORAGE_KEY to "cyber"))
        assertEquals("cyber", Skins.select(store, "cyber", "hacker"))
        assertEquals("cyber", store.data[Skins.STORAGE_KEY])
        assertEquals("dragon", Skins.select(store, "cyber", "dragon"))
        assertEquals("dragon", store.data[Skins.STORAGE_KEY])
    }

    @Test
    fun `битое значение в памяти даёт fallback на cyber только при отрисовке`() {
        assertEquals("cyber", Skins.drawSkin("bogus").key)
        assertEquals("cyber", Skins.drawSkin("").key)
        assertEquals("dragon", Skins.drawSkin("dragon").key)
    }

    @Test
    fun `цвет режимный и не зависит от скина`() {
        for (m in PlayerMode.values()) {
            val c = Skins.modeColor(m)
            for (skin in listOf("cyber", "dragon", "racer", "bogus", null)) {
                assertEquals(c, Skins.playerColor(m, skin), "$m/$skin: цвет зависит только от режима")
            }
        }
    }

    @Test
    fun `без fromBeat все локации дают ПУСТЫНЮ`() {
        for (x in listOf(0.0, 400.0, 800.0, 1200.0)) {
            assertEquals("ПУСТЫНЯ", Skins.locationForX(x), "x=$x")
        }
    }

    @Test
    fun `с явными границами локация выбирается последней пройденной`() {
        val b = listOf(
            Skins.LocationBoundary("ПУСТЫНЯ", 0.0),
            Skins.LocationBoundary("ЛЕС", 2.0),
            Skins.LocationBoundary("ЗАВОД", 4.0),
            Skins.LocationBoundary("ШКОЛА", 6.0),
        )
        assertEquals("ПУСТЫНЯ", Skins.locationForX(0.0, b))
        assertEquals("ЛЕС", Skins.locationForX(400.0, b))
        assertEquals("ЗАВОД", Skins.locationForX(800.0, b))
        assertEquals("ШКОЛА", Skins.locationForX(1200.0, b))
    }
}
