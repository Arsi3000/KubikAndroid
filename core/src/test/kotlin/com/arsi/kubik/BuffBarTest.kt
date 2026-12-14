package com.arsi.kubik

import com.arsi.kubik.game.BuffBar
import com.arsi.kubik.physics.ChipCoyote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Полоса баффов. Правила — из `updateBuffBar()` и `RELICS` оригинала.
 */
class BuffBarTest {

    @Test
    fun `пустой инвентарь не показывает карточек`() {
        assertTrue(BuffBar.cards(ChipCoyote.Buffs()).isEmpty())
    }

    @Test
    fun `порядок карточек фиксирован порядком RELICS, а не подбором`() {
        // Подобрали ядро, потом чип — но на экране чип должен стоять первым:
        // иначе карточки прыгают местами и игрок теряет их из виду.
        val b = ChipCoyote.Buffs(core = 1.0, chip = 2.0)
        val cards = BuffBar.cards(b)
        assertEquals(listOf("chip", "core"), cards.map { it.key })
        assertEquals(listOf(2, 1), cards.map { it.count })
    }

    @Test
    fun `все шесть реликвий показываются в исходном порядке`() {
        val b = ChipCoyote.Buffs(chip = 1.0, key = 1.0, core = 1.0, cell = 1.0, sign = 1.0, clover = 1.0)
        val keys = BuffBar.cards(b).map { it.key }
        assertEquals(listOf("chip", "key", "core", "cell", "sign", "clover"), keys)
    }

    @Test
    fun `дробный заряд не показывается как пустой и не округляется вверх`() {
        // В оригинале заряд может быть 0.5 (chip: 0.5 в эталоне). Печатать «1» нельзя:
        // игрок решит, что у него целый чип.
        val cards = BuffBar.cards(ChipCoyote.Buffs(chip = 0.5))
        assertEquals(0, cards.count { it.key == "chip" }, "0,5 до нуля — карточки нет")
        val full = BuffBar.cards(ChipCoyote.Buffs(chip = 1.5))
        assertEquals(1, full.first { it.key == "chip" }.count, "1,5 → «1»")
    }

    @Test
    fun `вспышка включается от траты и гаснет через 0,35 секунды`() {
        val b = ChipCoyote.Buffs(core = 1.0)
        val flashes = HashMap<String, Double>()
        BuffBar.onSpent(flashes, "core", now = 10.0)
        assertEquals(10.35, flashes["core"]!!, 1e-9)
        assertTrue(BuffBar.cards(b, flashes, now = 10.1).first().flash)
        assertFalse(BuffBar.cards(b, flashes, now = 10.35).first().flash, "на границе уже погасла")
        assertFalse(BuffBar.cards(b, flashes, now = 20.0).first().flash)
    }

    @Test
    fun `подбор не включает вспышку`() {
        // В оригинале updateBuffBar() после подбора flash не ставит — только useBuff.
        val cards = BuffBar.cards(ChipCoyote.Buffs(core = 1.0), emptyMap(), now = 5.0)
        assertFalse(cards.first().flash)
    }

    @Test
    fun `у каждой реликвии есть глиф и цвет из оригинала`() {
        assertEquals(6, BuffBar.RELICS.size)
        val expected = mapOf(
            "chip" to 0x22d3ee, "key" to 0xa78bfa, "core" to 0xf472b6,
            "cell" to 0x4ade80, "sign" to 0xfbbf24, "clover" to 0x34d399,
        )
        BuffBar.RELICS.forEach { r ->
            assertEquals(expected[r.key], r.color, "цвет ${r.key} из RELICS")
            assertTrue(r.symbol.isNotEmpty(), "у ${r.key} нет глифа")
        }
        // глифы не должны повторяться, иначе карточки неразличимы
        assertEquals(6, BuffBar.RELICS.map { it.symbol }.toSet().size)
    }
}
