package com.arsi.kubik

import com.arsi.kubik.level.LevelSet
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.Palette
import com.arsi.kubik.render.Particles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Палитры локаций и частицы: разбор цвета, воспроизводимость, затухание, переиспользование. */
class PaletteParticlesTest {

    @Test
    fun `hex разбирается в компоненты`() {
        val c = Palette.rgb("#ff8000")
        assertEquals(1f, c[0], 1e-6f)
        assertEquals(128f / 255f, c[1], 1e-6f)
        assertEquals(0f, c[2], 1e-6f)
    }

    @Test
    fun `кривой цвет даёт серый, а не падение`() {
        for (bad in listOf("", "#12", "не цвет", "#zzzzzz")) {
            val c = Palette.rgb(bad)
            assertEquals(3, c.size)
            assertTrue(c.all { it.isFinite() }, "цвет $bad дал не-число")
        }
    }

    @Test
    fun `небо интерполируется от низа к верху`() {
        val p = Palette(
            skyTop = floatArrayOf(0f, 0f, 0f),
            skyBottom = floatArrayOf(1f, 1f, 1f),
            ground = floatArrayOf(0.5f, 0.5f, 0.5f),
            accent = floatArrayOf(1f, 0f, 0f),
        )
        assertEquals(1f, p.sky(0f)[0], 1e-6f)
        assertEquals(0f, p.sky(1f)[0], 1e-6f)
        assertEquals(0.5f, p.sky(0.5f)[0], 1e-6f)
    }

    @Test
    fun `у четырёх уровней разные палитры`() {
        val skies = LevelSet.LEVELS.indices.map { i ->
            val loc = LevelSet.generate(i).locations.first()
            Palette.of(loc).sky(0f).joinToString()
        }
        assertEquals(4, skies.toSet().size, "каждый уровень должен отличаться цветом неба")
    }

    @Test
    fun `частицы воспроизводимы при одинаковом вызове`() {
        fun run(): List<Float> {
            val p = Particles(64)
            p.burst(100f, 200f, count = 12, color = floatArrayOf(1f, 0.5f, 0.2f))
            p.update(0.016f)
            return p.positions()
        }
        assertEquals(run(), run(), "один и тот же вызов даёт одни и те же частицы")
    }

    @Test
    fun `частицы умирают по времени и освобождают место`() {
        val p = Particles(8)
        p.burst(0f, 0f, count = 8, color = floatArrayOf(1f, 1f, 1f))
        assertEquals(8, p.alive)
        repeat(60) { p.update(0.02f) }   // 1,2 с — верхняя граница жизни из эталона
        assertEquals(0, p.alive, "все частицы должны умереть")
        // после смерти место переиспользуется, а не теряется
        p.burst(0f, 0f, count = 8, color = floatArrayOf(1f, 1f, 1f))
        assertEquals(8, p.alive)
    }

    @Test
    fun `больше ёмкости не набирается`() {
        val p = Particles(4)
        p.burst(0f, 0f, count = 50, color = floatArrayOf(1f, 1f, 1f))
        assertEquals(4, p.alive, "буфер не переполняется")
    }

    @Test
    fun `частицы уходят в буфер инстансов`() {
        val p = Particles(16)
        p.burst(50f, 50f, count = 6, color = floatArrayOf(1f, 1f, 1f))
        val buf = InstanceBuffer(32)
        val added = p.emitTo(buf)
        assertEquals(6, added)
        assertEquals(6, buf.count)
    }

    @Test
    fun `гравитация уменьшает вертикальную скорость`() {
        // В оригинале у частиц есть подброс вверх на 100 px/с, поэтому первые доли секунды
        // они ЛЕТЯТ ВВЕРХ. Проверять «центр масс опустился» на коротком отрезке неверно —
        // проверяем саму гравитацию: средняя вертикальная скорость обязана убывать.
        val p = Particles(64)
        p.burst(0f, 500f, count = 60, color = floatArrayOf(1f, 1f, 1f))
        val before = p.averageVy()
        p.update(0.1f)
        val after = p.averageVy()
        assertTrue(after < before, "гравитация должна уменьшать vy: $before -> $after")
        // 400 px/с² за 0,1 с — это примерно −40 px/с
        assertTrue(before - after > 25f, "убыль слишком мала: $before -> $after")
    }

    @Test
    fun `частица смерти соответствует эталону оригинала`() {
        // эталон tools/fx/fx-reference.json: скорость 150..450, жизнь 0.5..1.2, размер 3..8
        val p = Particles(64)
        p.burst(0f, 0f, count = 64, color = floatArrayOf(1f, 0f, 0f))
        assertEquals(64, p.alive)
        // после 1,3 с не должно остаться ни одной: максимальная жизнь 1,2 с
        repeat(90) { p.update(0.015f) }
        assertEquals(0, p.alive, "все частицы обязаны умереть за 1,2 с")
    }
}
