package com.arsi.kubik

import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.generateLevelData
import com.arsi.kubik.level.normalizeObject
import com.arsi.kubik.render.DemoScene
import com.arsi.kubik.render.LevelScene
import kotlin.test.Test

class TmpDebugTest {
    @Test
    fun dump() {
        val level = generateLevelData(7L, beats = 64)
        val world = level.objects.mapIndexed { i, o ->
            normalizeObject(RawObject(o.type, o.beat, y = o.y?.toDouble(), height = o.height?.toDouble(),
                color = o.color, mode = o.mode, flip = o.flip ?: false, artId = o.artId, id = o.id),
                worldHeight = 1000.0, uid = (i + 1).toLong())
        }
        println("объектов: ${world.size}")
        world.take(8).forEach { println("  ${it.type} x=${it.x} y=${it.y} w=${it.w} h=${it.h} impl=${it.implemented}") }
        val bricks = LevelScene.bricks(world)
        println("блоков из объектов: ${bricks.size}")
        bricks.take(6).forEach { println("  brick x=${it.x} y=${it.y} w=${it.w} h=${it.h} r=${it.r} g=${it.g} b=${it.b} z=${it.z}") }
        val end = LevelScene.trackEnd(world, 12800f)
        println("конец трассы: $end")
        println("пол: ${LevelScene.floorBricks(-800f, end + 400f).size}")
        println("дальний план: ${DemoScene.background(end.toDouble()).size}")
        println("масса: ${DemoScene.groundMass(end.toDouble() + 600.0).size}")
    }
}
