package com.arsi.kubik

import com.arsi.kubik.game.BuffRules
import com.arsi.kubik.physics.ChipCoyote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Правила смерти с баффами. Ожидания — из эталона агента
 * (`tools/buffs/buffs-reference.json`, 43 сценария против живого JS).
 */
class BuffRulesTest {

    private val none = ChipCoyote.Buffs()

    @Test
    fun `без баффов игрок умирает`() {
        val o = BuffRules.onDeadlyHit(now = 5.0, invulnUntil = 0.0, buffs = none)
        assertEquals(BuffRules.Hit.DIED, o.hit)
        assertTrue(o.dead)
        assertFalse(o.savedByCell)
        assertNull(o.sound)
    }

    @Test
    fun `ядро поглощает смерть и подбрасывает вверх`() {
        val o = BuffRules.onDeadlyHit(now = 5.0, invulnUntil = 0.0, buffs = ChipCoyote.Buffs(core = 1.0))
        assertEquals(BuffRules.Hit.ABSORBED, o.hit)
        assertTrue(o.alive)
        assertEquals(0.0, o.buffs.core, 1e-9, "заряд потрачен ровно один")
        assertEquals(5.0 + 0.8, o.invulnUntil, 1e-9)
        assertEquals(-780.0 * 0.8, o.jumpVy!!, 1e-9, "при gravityDir=1 импульс вверх отрицательный")
        assertEquals("mode", o.sound)
    }

    @Test
    fun `импульс ядра учитывает гравитацию`() {
        val o = BuffRules.onDeadlyHit(5.0, 0.0, ChipCoyote.Buffs(core = 1.0), gravityDir = -1)
        assertEquals(624.0, o.jumpVy!!, 1e-9, "при перевёрнутой гравитации — вниз по экрану")
    }

    @Test
    fun `ядро приоритетнее ячейки и не тратит её`() {
        val o = BuffRules.onDeadlyHit(5.0, 0.0, ChipCoyote.Buffs(core = 1.0, cell = 1.0))
        assertEquals(BuffRules.Hit.ABSORBED, o.hit)
        assertEquals(1.0, o.buffs.cell, 1e-9, "ячейка осталась: ветка ядра возвращается раньше")
        assertEquals(0.0, o.buffs.core, 1e-9)
    }

    @Test
    fun `ячейка сохраняет попытку, но не жизнь`() {
        val o = BuffRules.onDeadlyHit(5.0, 0.0, ChipCoyote.Buffs(cell = 1.0))
        assertEquals(BuffRules.Hit.DIED, o.hit)
        assertTrue(o.savedByCell)
        assertEquals(0.0, o.buffs.cell, 1e-9)
    }

    @Test
    fun `два заряда ячейки дают две сохранённые попытки`() {
        val first = BuffRules.onDeadlyHit(1.0, 0.0, ChipCoyote.Buffs(cell = 2.0))
        assertTrue(first.savedByCell)
        assertEquals(1.0, first.buffs.cell, 1e-9)
        val second = BuffRules.onDeadlyHit(2.0, 0.0, first.buffs)
        assertTrue(second.savedByCell)
        assertEquals(0.0, second.buffs.cell, 1e-9)
        val third = BuffRules.onDeadlyHit(3.0, 0.0, second.buffs)
        assertFalse(third.savedByCell, "заряды кончились")
    }

    @Test
    fun `неуязвимость строгая на границе`() {
        // до 0.8 включительно... точнее: строго меньше — игнорируем
        val before = BuffRules.onDeadlyHit(4.79, invulnUntil = 4.8, buffs = none)
        assertEquals(BuffRules.Hit.IGNORED, before.hit)
        assertTrue(before.alive)
        val at = BuffRules.onDeadlyHit(4.8, invulnUntil = 4.8, buffs = none)
        assertEquals(BuffRules.Hit.DIED, at.hit, "ровно в момент окончания смерть проходит")
    }

    @Test
    fun `неуязвимость не тратит баффы`() {
        val o = BuffRules.onDeadlyHit(4.0, invulnUntil = 5.0, buffs = ChipCoyote.Buffs(core = 1.0, cell = 1.0))
        assertEquals(BuffRules.Hit.IGNORED, o.hit)
        assertEquals(1.0, o.buffs.core, 1e-9)
        assertEquals(1.0, o.buffs.cell, 1e-9)
    }
}
