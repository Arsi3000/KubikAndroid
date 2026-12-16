package com.arsi.kubik

import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.generateLevelData
import com.arsi.kubik.level.normalizeObject
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.LevelScene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Связка «уровень → картинка».
 *
 * Проверяется то, что не видно в коде, но видно на экране: все ли объекты доехали
 * до рендера, влезает ли уровень в буфер инстансов, тянется ли дальний план до конца.
 */
class LevelSceneTest {

    private fun world(seed: Long = 7L) = generateLevelData(seed, beats = 64).objects.mapIndexed { i, o ->
        normalizeObject(
            RawObject(
                type = o.type, beat = o.beat, y = o.y?.toDouble(),
                height = o.height?.toDouble(), color = o.color, mode = o.mode,
                flip = o.flip ?: false, artId = o.artId, id = o.id,
            ),
            worldHeight = 1000.0, uid = (i + 1).toLong(),
        )
    }

    @Test
    fun `все объекты уровня попадают в блоки`() {
        val w = world()
        val bricks = LevelScene.bricks(w)
        println("уровень seed=7: объектов ${w.size}, блоков ${bricks.size}")

        assertTrue(w.isNotEmpty())
        val drawable = w.count { it.type != "floor" && it.implemented }
        assertEquals(drawable, bricks.size, "ни один обрабатываемый объект не потерян")
        assertTrue(bricks.all { it.w > 0f && it.h > 0f }, "у всех блоков есть размер")
        assertTrue(bricks.all { it.r in 0f..1f && it.g in 0f..1f && it.b in 0f..1f })
    }

    @Test
    fun `уровень влезает в буфер инстансов`() {
        val w = world()
        val end = LevelScene.trackEnd(w, fallback = 12800f)
        val floor = LevelScene.floorBricks(-800f, end + 400f)
        val objects = LevelScene.bricks(w)
        val total = floor.size + objects.size
        println("пол: ${floor.size}, объекты: ${objects.size}, конец: ${end.toInt()}, всего: $total")
        assertTrue(total < KubikGame.MAX_INSTANCES, "сцена ($total) не должна превышать буфер ${KubikGame.MAX_INSTANCES}")
    }

    @Test
    fun `разные сиды дают разные уровни`() {
        val a = world(seed = 7L)
        val b = world(seed = 8L)
        assertTrue(a.size != b.size || a.zip(b).any { it.first.x != it.second.x || it.first.type != it.second.type },
            "разные сиды обязаны давать разные уровни")
    }

    @Test
    fun `дальний план тянется на всю длину уровня`() {
        val bg = com.arsi.kubik.render.DemoScene.background(20000.0)
        assertTrue(bg.isNotEmpty())
        val maxX = bg.maxOf { it.x + it.w }
        assertTrue(maxX > 19000f, "дошёл только до $maxX")
    }

    @Test
    fun `шип получает красный цвет`() {
        val spike = normalizeObject(RawObject("spike", beat = 3.0), worldHeight = 1000.0)
        val brick = LevelScene.bricks(listOf(spike)).single()
        assertTrue(brick.r > 0.8f, "шип красный")
        assertTrue(brick.g < 0.5f)
    }

    @Test
    fun `конец трассы считается по последнему объекту`() {
        val objs = listOf(
            normalizeObject(RawObject("spike", beat = 10.0), worldHeight = 1000.0, uid = 1),
            normalizeObject(RawObject("block", beat = 40.0), worldHeight = 1000.0, uid = 2),
        )
        assertEquals(8044f, LevelScene.trackEnd(objs, 100f))
    }

    @Test
    fun `на переполненном уровне игрок всё равно попадает в буфер`() {
        // Регрессия к находке ревизии №7: раньше add() возвращал false, и игрок
        // просто исчезал с экрана, пока физика продолжала работать.
        val buf = InstanceBuffer(maxInstances = 5)
        val wall = Brick(x = 0f, y = 0f, w = 10f, h = 10f)
        repeat(5) { buf.add(wall) }                 // буфер полон под завязку
        var staticCount = buf.count
        assertEquals(5, staticCount)

        val player = Brick(x = 100f, y = 0f, w = 44f, h = 44f, r = 1f, g = 0.78f, b = 0.16f)
        staticCount = buf.putEssential(player, staticCount)

        assertEquals(4, staticCount, "один декоративный блок уступил место игроку")
        assertEquals(5, buf.count)
        // игрок лежит последним инстансом — ровно там, откуда его забирает хвостовая заливка
        val o = (buf.count - 1) * InstanceBuffer.STRIDE
        assertEquals(100f, buf.data[o], 1e-6f)
        assertEquals(44f, buf.data[o + 3], 1e-6f)
        assertEquals(1f, buf.data[o + 6], 1e-6f)
    }

    @Test
    fun `место есть — статика не страдает`() {
        val buf = InstanceBuffer(maxInstances = 8)
        repeat(3) { buf.add(Brick(x = 0f, y = 0f, w = 10f, h = 10f)) }
        val staticCount = buf.putEssential(Brick(x = 1f, y = 2f, w = 3f, h = 4f), buf.count)
        assertEquals(3, staticCount)
        assertEquals(4, buf.count)
    }
}
