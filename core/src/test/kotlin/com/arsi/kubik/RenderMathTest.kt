package com.arsi.kubik

import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.Camera25D
import com.arsi.kubik.render.CubeMesh
import com.arsi.kubik.render.DemoScene
import com.arsi.kubik.render.InstanceBuffer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки рендера, которые можно сделать без GL: математика камеры, раскладка
 * инстансов в буфере, состав сцены и геометрия куба.
 *
 * GL-часть (шейдер, VAO, делители атрибутов) этим не проверяется — её проверяет
 * отдельный прогон на компьютере со скриншотом.
 */
class RenderMathTest {

    // ---------- камера ----------

    @Test
    fun `камера не искажает объект на плоскости игры`() {
        val cam = Camera25D(x = 0f, y = 0f)
        assertEquals(1f, cam.scaleAt(0f), "на глубине 0 масштаб обязан быть ровно 1")
        assertEquals(1f, cam.scaleAt(-500f), "отрицательная глубина не должна увеличивать блок")
    }

    @Test
    fun `дальние объекты уменьшаются по слабой перспективе`() {
        val cam = Camera25D()
        val near = cam.scaleAt(0f)
        val far = cam.scaleAt(1000f)
        assertTrue(far < near, "дальний блок должен быть меньше")
        // 1400 / (1400 + 1000) = 0.5833…
        assertTrue(abs(far - 1400f / 2400f) < 1e-6)
    }

    @Test
    fun `точка под камерой проецируется в центр экрана`() {
        val cam = Camera25D(x = 300f, y = 200f)
        val (sx, sy) = cam.project(300f, 200f, 0f, 1280f, 720f)
        assertEquals(640f, sx)
        assertEquals(360f, sy)
    }

    @Test
    fun `смещение камеры сдвигает мир в обратную сторону`() {
        val cam = Camera25D(x = 100f, y = 0f)
        val (sx, _) = cam.project(200f, 0f, 0f, 1280f, 720f)
        assertEquals(640f + 100f, sx, "игрок правее камеры на 100 px → правее центра на 100 px")
    }

    // ---------- раскладка инстансов ----------

    @Test
    fun `инстанс ложится в буфер в порядке атрибутов шейдера`() {
        val buf = InstanceBuffer(4)
        buf.add(Brick(x = 1f, y = 2f, w = 3f, h = 4f, z = 5f, depthZ = 6f, r = 0.1f, g = 0.2f, b = 0.3f, a = 0.4f))

        assertEquals(1, buf.count)
        assertEquals(InstanceBuffer.STRIDE, 10, "шаг обязан совпадать с описанием в шейдере")
        // позиция
        assertEquals(1f, buf.data[0]); assertEquals(2f, buf.data[1]); assertEquals(5f, buf.data[2])
        // размер
        assertEquals(3f, buf.data[3]); assertEquals(4f, buf.data[4]); assertEquals(6f, buf.data[5])
        // цвет
        assertEquals(0.1f, buf.data[6]); assertEquals(0.2f, buf.data[7])
        assertEquals(0.3f, buf.data[8]); assertEquals(0.4f, buf.data[9])
    }

    @Test
    fun `буфер не переполняется`() {
        val buf = InstanceBuffer(2)
        assertTrue(buf.add(Brick(0f, 0f, 1f, 1f)))
        assertTrue(buf.add(Brick(0f, 0f, 1f, 1f)))
        assertFalse(buf.add(Brick(0f, 0f, 1f, 1f)), "третий блок в буфер на два не влезает")
        assertEquals(2, buf.count)
    }

    @Test
    fun `truncate убирает хвост и не портит остальное`() {
        val buf = InstanceBuffer(4)
        buf.add(Brick(1f, 0f, 1f, 1f))
        buf.add(Brick(2f, 0f, 1f, 1f))
        buf.truncate(1)
        assertEquals(1, buf.count)
        assertEquals(1f, buf.data[0], "первый инстанс не тронут")
        buf.truncate(999)
        assertEquals(1, buf.count, "truncate больше текущего размера ничего не делает")
    }

    // ---------- сцена ----------

    @Test
    fun `сцена влезает в буфер и содержит все слои`() {
        val buf = InstanceBuffer(KubikGame.MAX_INSTANCES)
        val bg = buf.addAll(DemoScene.background())
        val fl = buf.addAll(DemoScene.floor())
        val ob = buf.addAll(DemoScene.obstacles())

        println("сцена: дальний план $bg, пол $fl, препятствия $ob, всего ${buf.count}")
        assertTrue(bg > 0 && fl > 0 && ob > 0, "все три слоя должны быть непустыми")
        assertTrue(buf.count < KubikGame.MAX_INSTANCES, "сцена не должна упираться в потолок буфера")
        assertEquals(bg + fl + ob, buf.count)
    }

    @Test
    fun `дальний план лежит глубже игровой плоскости`() {
        val bg = DemoScene.background()
        assertTrue(bg.isNotEmpty())
        assertTrue(bg.all { it.z > 0f }, "декор обязан быть за плоскостью игры, иначе закроет трассу")
        val play = DemoScene.obstacles() + DemoScene.floor()
        assertTrue(play.all { it.z == 0f }, "трасса — в плоскости z = 0")
    }

    @Test
    fun `игрок рисуется перед трассой`() {
        val p = DemoScene.player(100f, 0f)
        val trackZ = DemoScene.floor().first().z
        assertTrue(p.z < trackZ, "игрок обязан быть ближе плоскости трассы (z меньше), иначе трасса его закроет")
        assertEquals(1f, Camera25D().scaleAt(p.z), "ближний план не должен менять масштаб")
    }

    // ---------- геометрия куба ----------

    @Test
    fun `куб собран из трёх граней по шесть вершин`() {
        val mesh = CubeMesh()
        assertEquals(CubeMesh.VERTEX_COUNT * CubeMesh.STRIDE, mesh.vertices.size)
        assertEquals(18 * 4, mesh.vertices.size)

        // все локальные координаты внутри единичного куба
        var i = 0
        while (i < mesh.vertices.size) {
            for (k in 0..2) {
                val v = mesh.vertices[i + k]
                assertTrue(v in 0f..1f, "координата вершины вне [0..1]: $v")
            }
            val shade = mesh.vertices[i + 3]
            assertTrue(shade > 0f, "затемнение должно быть положительным")
            i += CubeMesh.STRIDE
        }
    }

    @Test
    fun `передняя грань светлее правой`() {
        val mesh = CubeMesh()
        // первые 6 вершин — передняя грань, последние 6 — правая
        val front = mesh.vertices[3]
        val right = mesh.vertices[mesh.vertices.size - 1]
        assertTrue(front > right, "передняя грань ($front) должна быть светлее правой ($right)")
    }
}
