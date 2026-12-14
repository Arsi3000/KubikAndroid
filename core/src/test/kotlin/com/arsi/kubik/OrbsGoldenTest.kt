package com.arsi.kubik

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.Orbs
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Золотой тест орбов против эталона, снятого агентом с оригинального JS.
 *
 * Эталон `orbs-reference.json` получен прогоном настоящего `tryActivateOrb()` через
 * `node:vm` — 44 сценария: цвета, границы хитбокса, повторы, режимы, гравитация, скорость.
 */
class OrbsGoldenTest {

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/orbs-reference.json") ?: fail("нет эталона орбов")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun mode(name: String): PlayerMode = when (name) {
        "cube" -> PlayerMode.CUBE
        "ball" -> PlayerMode.BALL
        "ship" -> PlayerMode.SHIP
        "ufo" -> PlayerMode.UFO
        "robot" -> PlayerMode.ROBOT
        "spider" -> PlayerMode.SPIDER
        "wave" -> PlayerMode.WAVE
        else -> PlayerMode.CUBE
    }

    @Test
    fun `сценарии орбов совпадают с оригиналом`() {
        val r = root()
        val scenarios = r.getAsJsonArray("scenarios")
        val expected = r.getAsJsonArray("expected")
        assertEquals(scenarios.size(), expected.size(), "число входов и ожиданий должно совпадать")
        assertEquals(44, scenarios.size(), "в эталоне 44 сценария")

        for (i in 0 until scenarios.size()) {
            val sc = scenarios[i].asJsonObject
            val id = sc.get("id").asString
            val inp = sc.getAsJsonObject("input")
            val expOuter = expected[i].asJsonObject
            // id лежит в наружном объекте, ожидаемые значения — во вложенном "expected"
            if (expOuter.get("id")?.asString != id) fail("порядок сценариев сбит на $id")
            val exp = expOuter.getAsJsonObject("expected")

            val pj = inp.getAsJsonObject("player")
            val player = PlayerState(
                x = inp.get("x").asDouble,
                y = pj.get("y").asDouble,
                vy = pj.get("vy").asDouble,
                grounded = pj.get("grounded").asBoolean,
                mode = mode(pj.get("mode").asString),
                gravityDir = pj.get("gravityDir").asDouble,
                gravityTarget = pj.get("gravityTarget").asDouble,
            )

            val world = inp.getAsJsonArray("level").mapIndexed { idx, el ->
                val o = el.asJsonObject
                WorldObject(
                    uid = o.get("uid")?.takeIf { !it.isJsonNull }?.asLong ?: (idx + 1).toLong(),
                    type = o.get("type").asString,
                    beat = 0.0,
                    x = o.get("x").asDouble,
                    y = o.get("y").asDouble,
                    w = o.get("w").asDouble,
                    h = o.get("h").asDouble,
                    implemented = o.get("implemented")?.asBoolean ?: true,
                    // WorldObject не хранит цвет орба отдельным полем того же типа,
                    // поэтому цвет берём из «сырого» поля color
                    color = o.get("color")?.takeIf { !it.isJsonNull }?.asString,
                )
            }

            // В эталоне бывает несколько нажатий подряд (down, down): каждое — новая
            // попытка активации, собранные орбы копятся. Ожидание — состояние после всех.
            val presses = inp.getAsJsonArray("press")?.map { it.asString } ?: listOf("down")
            var cur = player
            var curMul = inp.get("startSpeedMul")?.takeIf { !it.isJsonNull }?.asDouble ?: 1.0
            // ВАЖНО: поле input.collected эталон НЕ применяет — сканер агента наливал
            // collectedOrbs пустым (видно по R-X03: орб уже «собран», но сценарий ждёт
            // срабатывания, хотя tryActivateOrb в 05-input.js:8 его пропускает).
            // Поэтому здесь collected не подставляем, а саму проверку «собранный не
            // срабатывает» держим отдельным тестом ниже — он сверен с исходником.
            val gathered = HashSet<Long>()
            var fired = 0
            var firstHit = false
            for ((n, kind) in presses.withIndex()) {
                if (kind != "down") continue   // отпускание орбы не активирует
                val r = Orbs.tryActivate(cur, world, gathered, curMul, ceiling = 700.0)
                if (n == 0) firstHit = r.hit || firstHit
                if (!r.hit) continue
                fired++
                gathered += r.orbUid
                cur = r.player
                curMul = r.speedMul
            }
            val res = Orbs.Result(fired > 0, cur, curMul)

            assertEquals(exp.get("activatedFirst").asBoolean, firstHit, "$id: сработал ли орб")
            assertEquals(exp.get("firedCount").asInt, fired, "$id: сколько орбов сработало")
            assertEquals(
                exp.getAsJsonArray("collected").map { it.asLong }.toSet(), gathered,
                "$id: какие орбы собраны",
            )
            if (!res.hit) continue
            assertEquals(exp.get("vy").asDouble, res.player.vy, 1e-6, "$id: vy")
            assertEquals(exp.get("y").asDouble, res.player.y, 1e-6, "$id: y")
            assertEquals(exp.get("gravityDir").asDouble, res.player.gravityDir, 1e-9, "$id: gravityDir")
            assertEquals(exp.get("gravityTarget").asDouble, res.player.gravityTarget, 1e-9, "$id: gravityTarget")
            assertEquals(exp.get("grounded").asBoolean, res.player.grounded, "$id: grounded")
            assertEquals(exp.get("rotation").asDouble, res.player.rotation, 1e-9, "$id: поворот")
            assertEquals(exp.get("speedMul").asDouble, res.speedMul, 1e-9, "$id: множитель скорости")
        }
    }

    @Test
    fun `орб не срабатывает на строгой границе хитбокса`() {
        // игрок вплотную к орбу: правый край игрока ровно на левом краю орба → промах
        val orb = WorldObject(
            uid = 1, type = "orb", beat = 0.0,
            x = 144.0, y = 100.0, w = 26.4, h = 26.4, implemented = true, color = "yellow",
        )
        val p = PlayerState(x = 100.0, y = 100.0, grounded = false, h = 44.0)
        assertEquals(false, Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0).hit)
        // сдвинулись на 0,1 px — уже пересечение
        assertEquals(true, Orbs.tryActivate(p.copy(x = 100.1), listOf(orb), emptySet(), 1.0).hit)
    }

    @Test
    fun `собранный орб не срабатывает второй раз`() {
        val orb = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "yellow")
        val p = PlayerState(x = 100.0, y = 100.0, grounded = false, h = 44.0)
        assertTrue(Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0).hit)
        assertFalse(Orbs.tryActivate(p, listOf(orb), setOf(1L), 1.0).hit, "повторно — мимо")
    }

    @Test
    fun `red переписывает скорость а не прибавляет`() {
        val orb = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "red")
        val p = PlayerState(x = 100.0, y = 100.0, vy = -1000.0, grounded = false, h = 44.0)
        assertEquals(1170.0, Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0).player.vy, 1e-9)
    }

    @Test
    fun `dash упирается в потолок скорости`() {
        val orb = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "dash")
        val p = PlayerState(x = 100.0, y = 100.0, grounded = false, h = 44.0)
        assertEquals(1.15, Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0).speedMul, 1e-9)
        assertEquals(1.849, Orbs.tryActivate(p, listOf(orb), emptySet(), 1.8).speedMul, 1e-9, "потолок 1.849")
    }

    @Test
    fun `purple в оригинале пустой`() {
        val orb = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "purple")
        val p = PlayerState(x = 100.0, y = 100.0, vy = 55.0, grounded = false, h = 44.0)
        val r = Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0)
        assertTrue(r.hit, "орб считается собранным")
        assertEquals(55.0, r.player.vy, 1e-9, "импульса нет")
        assertEquals(Math.PI / 2, r.player.rotation, 1e-9, "поворот есть у любого цвета")
    }

    @Test
    fun `при перевёрнутой гравитации yellow red dash бьют вверх экрана`() {
        // 05-input.js:14-18,29-31: у этих трёх цветов нет множителя gravityDir —
        // `player.vy = TEMPO.jumpImpulse`. Эталон агента этот случай не покрывал
        // (нашёл аудит REV5-003), ожидания сняты живым прогоном оригинала.
        val cases = listOf("yellow" to 780.0, "red" to 1170.0, "dash" to 390.0)
        for ((color, vy) in cases) {
            val orb = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = color)
            val p = PlayerState(
                x = 100.0, y = 100.0, grounded = false, h = 44.0,
                gravityDir = -1.0, gravityTarget = -1.0,
            )
            val r = Orbs.tryActivate(p, listOf(orb), emptySet(), 1.0)
            assertTrue(r.hit, "$color: должен сработать")
            assertEquals(vy, r.player.vy, 1e-9, "$color при gravityDir=-1")
            assertEquals(-1.0, r.player.gravityDir, 1e-9, "$color: гравитацию не трогает")
        }
    }

    @Test
    fun `green и black при перевёрнутой гравитации дают положительный vy`() {
        val g = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "green")
        val b = WorldObject(1, "orb", 0.0, 120.0, 100.0, 26.4, 26.4, implemented = true, color = "black")
        val p = PlayerState(x = 100.0, y = 100.0, grounded = false, h = 44.0, gravityDir = -1.0, gravityTarget = -1.0)
        assertEquals(702.0, Orbs.tryActivate(p, listOf(g), emptySet(), 1.0).player.vy, 1e-9)
        assertEquals(468.0, Orbs.tryActivate(p, listOf(b), emptySet(), 1.0).player.vy, 1e-9)
    }

    private fun assertTrue(v: Boolean, m: String = "") = kotlin.test.assertTrue(v, m)
    private fun assertFalse(v: Boolean, m: String = "") = kotlin.test.assertFalse(v, m)
}
