package com.arsi.kubik

import com.arsi.kubik.level.LevelSet
import com.arsi.kubik.level.generateLevelData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Набор уровней: метаданные из оригинала, детерминированность генерации. */
class LevelSetTest {

    @Test
    fun `четыре уровня в порядке оригинала`() {
        assertEquals(listOf("dust", "pochinki", "military", "school"), LevelSet.LEVELS.map { it.id })
    }

    @Test
    fun `названия сложность и локации совпадают с GD_LEVELS`() {
        val l = LevelSet.LEVELS
        assertEquals(listOf("ПУСТЫНЯ", "ЛЕС", "ЗАВОД", "ШКОЛА"), l.map { it.name })
        assertEquals(listOf("Легко", "Средне", "Сложно", "Босс"), l.map { it.diff })
        assertEquals(listOf(0, 1, 2, 3), l.map { it.loc })
    }

    @Test
    fun `длина и сид совпадают с levelProfile`() {
        assertEquals(listOf(150, 178, 175, 185), LevelSet.LEVELS.map { it.beats })
        assertEquals(listOf(1301L, 2207L, 3313L, 4429L), LevelSet.LEVELS.map { it.seed })
    }

    @Test
    fun `уровень генерируется детерминированно`() {
        val a = LevelSet.generate(1).objects
        val b = LevelSet.generate(1).objects
        assertEquals(a, b, "один и тот же уровень — один и тот же набор объектов")
    }

    @Test
    fun `уровни отличаются между собой`() {
        val ids = LevelSet.LEVELS.indices.map { LevelSet.generate(it).objects.hashCode() }
        assertEquals(ids.size, ids.toSet().size, "четыре уровня не должны быть копиями")
    }

    @Test
    fun `длина уровня соответствует профилю`() {
        for ((i, meta) in LevelSet.LEVELS.withIndex()) {
            val objs = LevelSet.generate(i).objects
            val maxBeat = objs.maxOf { it.beat }
            // Уровень ЛЕС оригинал растягивает в 1.35, поэтому его последний объект
            // законно выходит за `beats` профиля: так в эталоне (237 против 178).
            val limit = if (meta.id == "pochinki") meta.beats * 1.35 + 4 else meta.beats + 1.0
            assertTrue(maxBeat <= limit, "бит $maxBeat вышел за предел $limit на уровне ${meta.id}")
            assertTrue(maxBeat >= meta.beats - 8, "уровень ${meta.id} короче заявленного: $maxBeat из ${meta.beats}")
        }
    }

    @Test
    fun `объекты уровня приходят из настоящего генератора`() {
        val objs = LevelSet.generate(0).objects
        // демо-генератор давал 69 объектов из пяти типов; настоящий — полки, ковры,
        // шестерни, пилы, орбы, порталы, реликвия и монеты
        val types = objs.map { it.type }.toSet()
        assertTrue("platform" in types, "полки должны быть")
        assertTrue("spike_carpet" in types, "ковры шипов должны быть")
        assertTrue("relic" in types, "реликвия должна быть")
        assertTrue("portal" in types, "порталы должны быть")
        assertTrue(objs.size > 100, "настоящий уровень длиннее демо: ${objs.size} объектов")
    }

    @Test
    fun `плотность повышает число объектов`() {
        val свободно = generateLevelData(1301L, beats = 150, density = 1.0).objects.size
        val тесно = generateLevelData(1301L, beats = 150, density = 1.45).objects.size
        assertTrue(тесно > свободно, "плотность 1.45 должна дать больше объектов: $тесно против $свободно")
    }

    @Test
    fun `плотность по умолчанию не меняет генератор`() {
        assertEquals(
            generateLevelData(77L, beats = 64).objects,
            generateLevelData(77L, beats = 64, density = 1.0).objects,
            "умолчание обязано оставить золотые эталоны нетронутыми",
        )
    }

    @Test
    fun `у уровня своя палитра локации`() {
        val лес = LevelSet.generate(1)
        assertEquals(1, лес.locations.size, "локация у уровня одна")
        assertEquals("ЛЕС", лес.locations[0].name)
        // BPM — родной у каждого уровня, как в оригинале: 112 / 104 / 144 / 124.
        // Раньше стояло 128 у всех: синтез не умел другой темп, и музыка
        // разъезжалась с уровнем. Это исправлено, эталон — music-tempos-reference.json.
        assertEquals(104, лес.bpm)
    }

    @Test
    fun `уровни идут на своих BPM оригинала`() {
        assertEquals(listOf(112, 104, 144, 124), LevelSet.LEVELS.map { it.bpm })
    }

    @Test
    fun `последний уровень без следующего`() {
        assertTrue(LevelSet.hasNext(0))
        assertTrue(LevelSet.hasNext(2))
        assertTrue(!LevelSet.hasNext(3), "после ШКОЛЫ следующего уровня нет")
    }
}
