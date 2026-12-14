package com.arsi.kubik

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.physics.Portals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Порталы. Правила — из `checkPortals()` и `setMode()` оригинала.
 */
class PortalsTest {

    private fun portal(uid: Long, x: Double, mode: String? = null, speed: String? = null) = WorldObject(
        uid = uid, type = "portal", beat = x / 200.0, x = x, y = 0.0, w = 44.0, h = 132.0,
        implemented = true, mode = mode, speed = speed,
    )

    private val p = PlayerState(mode = PlayerMode.CUBE)

    @Test
    fun `портал срабатывает ровно при пересечении`() {
        val w = listOf(portal(1, 100.0, mode = "ship"))
        // игрок был на 90 и дошёл до 110 — портал на 100 переступил
        val r = Portals.check(p.copy(x = 110.0), prevX = 90.0, world = w, speedMul = 1.0)
        assertEquals(PlayerMode.SHIP, r.player.mode)
        assertEquals(listOf(1L), r.fired)
        assertTrue(r.modeChanged)
    }

    @Test
    fun `портал не срабатывает, если игрок ещё не дошёл`() {
        val w = listOf(portal(1, 100.0, mode = "ship"))
        val r = Portals.check(p.copy(x = 99.0), prevX = 90.0, world = w, speedMul = 1.0)
        assertEquals(PlayerMode.CUBE, r.player.mode)
        assertTrue(r.fired.isEmpty())
    }

    @Test
    fun `портал не срабатывает дважды, когда игрок уже за ним`() {
        val w = listOf(portal(1, 100.0, mode = "ship"))
        val r = Portals.check(p.copy(x = 200.0, mode = PlayerMode.SHIP), prevX = 150.0, world = w, speedMul = 1.0)
        assertTrue(r.fired.isEmpty(), "портал остался позади — второй раз не срабатывает")
    }

    @Test
    fun `смена режима сбрасывает скорость и гравитацию`() {
        // влетаем в портал падая и вниз головой — после смены режима всё с нуля
        val falling = p.copy(x = 110.0, vy = -900.0, gravityDir = -1.0, gravityTarget = -1.0, rotation = 3.0)
        val r = Portals.check(falling, prevX = 90.0, world = listOf(portal(1, 100.0, mode = "ship")), speedMul = 1.0)
        assertEquals(0.0, r.player.vy, 1e-9)
        assertEquals(1.0, r.player.gravityDir, 1e-9)
        assertEquals(1.0, r.player.gravityTarget, 1e-9)
        assertEquals(0.0, r.player.rotation, 1e-9)
    }

    @Test
    fun `летающие режимы не стоят на земле, остальные стоят`() {
        val ship = Portals.applyMode(p, PlayerMode.SHIP)
        assertFalse(ship.grounded, "корабль не касается земли")
        val wave = Portals.applyMode(p, PlayerMode.WAVE)
        assertFalse(wave.grounded)
        val cube = Portals.applyMode(ship, PlayerMode.CUBE)
        assertTrue(cube.grounded, "куб снова на земле")
        val ball = Portals.applyMode(p, PlayerMode.BALL)
        assertTrue(ball.grounded, "шар катается по земле")
    }

    @Test
    fun `портал скорости меняет множитель и не трогает режим`() {
        val r = Portals.check(
            p.copy(x = 110.0), prevX = 90.0,
            world = listOf(portal(1, 100.0, mode = "ball", speed = "fast")),
            speedMul = 1.0,
        )
        assertEquals(1.243, r.speedMul, 1e-9)
        assertEquals(PlayerMode.CUBE, r.player.mode, "ветка скорости возвращается раньше режима")
        assertTrue(r.modeChanged, "в оригинале здесь тоже звук mode")
    }

    @Test
    fun `все пять ступеней скорости совпадают с оригиналом`() {
        assertEquals(
            listOf("slow", "normal", "fast", "veryfast", "extreme"),
            Portals.SPEED_STEPS.map { it.first },
        )
        assertEquals(listOf(0.807, 1.0, 1.243, 1.502, 1.849), Portals.SPEED_STEPS.map { it.second })
    }

    @Test
    fun `неизвестный режим ничего не ломает`() {
        val r = Portals.check(
            p.copy(x = 110.0), prevX = 90.0,
            world = listOf(portal(1, 100.0, mode = "телепорт-в-космос")),
            speedMul = 1.0,
        )
        assertEquals(PlayerMode.CUBE, r.player.mode)
        assertFalse(r.modeChanged)
        assertEquals(listOf(1L), r.fired, "портал всё равно считается пересечённым")
    }

    @Test
    fun `портал mini уменьшает и хитбокс, full возвращает`() {
        val mini = Portals.check(
            p.copy(x = 110.0), prevX = 90.0,
            world = listOf(portal(1, 100.0, mode = "mini")), speedMul = 1.0,
        ).player
        assertEquals(44.0 * 0.6, mini.h, 1e-9)
        val full = Portals.check(
            mini.copy(x = 210.0), prevX = 190.0,
            world = listOf(portal(2, 200.0, mode = "full")), speedMul = 1.0,
        ).player
        assertEquals(44.0, full.h, 1e-9)
    }

    @Test
    fun `портал без mode и speed ничего не меняет`() {
        val r = Portals.check(
            p.copy(x = 110.0, mode = PlayerMode.BALL), prevX = 90.0,
            world = listOf(portal(1, 100.0)), speedMul = 1.243,
        )
        assertEquals(PlayerMode.BALL, r.player.mode, "пустой портал режим не сбрасывает")
        assertEquals(1.243, r.speedMul, 1e-9)
        assertEquals(listOf(1L), r.fired)
    }

    @Test
    fun `смена режима не сбрасывает накопленное удержание робота`() {
        val robot = p.copy(x = 110.0, holdElapsed = 8.5)
        val r = Portals.check(robot, prevX = 90.0, world = listOf(portal(1, 100.0, mode = "ball")), speedMul = 1.0)
        assertEquals(8.5, r.player.holdElapsed, 1e-9, "в оригинале setMode holdElapsed не трогает")
    }

    @Test
    fun `портал mini уменьшает игрока`() {
        val r = Portals.check(
            p.copy(x = 110.0), prevX = 90.0,
            world = listOf(portal(1, 100.0, mode = "mini")),
            speedMul = 1.0,
        )
        assertTrue(r.player.mini)
        assertEquals(PlayerMode.CUBE, r.player.mode, "размер — не режим")
    }

    @Test
    fun `два портала в одном кадре применяются по порядку`() {
        val w = listOf(portal(1, 95.0, mode = "ball"), portal(2, 105.0, mode = "cube"))
        val r = Portals.check(p.copy(x = 110.0), prevX = 90.0, world = w, speedMul = 1.0)
        assertEquals(PlayerMode.CUBE, r.player.mode, "последний портал решает")
        assertEquals(listOf(1L, 2L), r.fired)
    }
}
