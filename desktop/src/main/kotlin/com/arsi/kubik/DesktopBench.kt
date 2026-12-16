package com.arsi.kubik

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.graphics.GL20
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.Camera25D
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.InstancedBrickRenderer

/**
 * Стенд нагрузки: тот же рендерер, но сцены на заданное число инстансов.
 *
 * Отвечает на вопрос «сколько блоков уходит в один вызов отрисовки и где предел».
 * Меряет время кадра на стороне CPU+GL. Прогон на программном OpenGL (llvmpipe)
 * показывает нижнюю границу: если уж софтверный растеризатор тянет, то на телефоне
 * узким местом будет не число вызовов отрисовки.
 *
 * Свойства:
 *   -Dkubik.instances=4000  — сколько блоков рисовать
 *   -Dkubik.bench=240       — сколько кадров мерить (потом выход)
 */
fun main() {
    val instances = System.getProperty("kubik.instances")?.toIntOrNull() ?: 4000
    val frames = System.getProperty("kubik.bench")?.toIntOrNull() ?: 240

    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Kubik — стенд нагрузки")
        setWindowedMode(1280, 720)
        useVsync(false)                  // иначе fps упрётся в 60 и ничего не покажет
        setForegroundFPS(0)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 3)
    }
    Lwjgl3Application(Bench(instances, frames), config)
}

private class Bench(private val instanceCount: Int, private val frames: Int) : ApplicationAdapter() {

    private lateinit var renderer: InstancedBrickRenderer
    private lateinit var buffer: InstanceBuffer
    private val camera = Camera25D()

    override fun create() {
        renderer = InstancedBrickRenderer(instanceCount + 16)
        renderer.init()
        if (!renderer.isReady) {
            println("РЕНДЕР НЕ ПОДНЯЛСЯ: ${renderer.initError}")
            Gdx.app.exit()
            return
        }
        buffer = InstanceBuffer(instanceCount + 16)
        buffer.addAll(fill(instanceCount))
        println("инстансов в буфере: ${buffer.count}")
    }

    /**
     * Заполняет сцену блоками по сетке — так же, как настоящий уровень:
     * плотная застройка, разные цвета, дальние слои.
     */
    private fun fill(n: Int): List<Brick> {
        val out = ArrayList<Brick>(n)
        val cols = 80
        for (i in 0 until n) {
            val cx = (i % cols) * 60f
            val cy = ((i / cols) % 12) * 60f - 120f
            val z = ((i / (cols * 12)) % 4) * 250f
            val t = (i % 7) / 7f
            out += Brick(
                x = cx, y = cy, w = 44f, h = 44f, z = z, depthZ = 36f,
                r = 0.2f + t * 0.6f, g = 0.6f - t * 0.3f, b = 0.9f, a = 1f,
            )
        }
        return out
    }

    private var measured = 0
    private var sumDt = 0.0
    private var worstDt = 0.0

    override fun render() {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        camera.x = 600f
        camera.y = 300f
        renderer.draw(buffer, camera, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())

        val dt = Gdx.graphics.deltaTime.toDouble()
        if (measured >= 30) {                 // первые кадры — разогрев
            sumDt += dt
            if (dt > worstDt) worstDt = dt
        }
        measured++

        if (measured >= frames + 30) {
            val avg = sumDt / (measured - 30)
            println(
                "ИТОГ: инстансов ${buffer.count}, вызовов отрисовки ${renderer.drawCalls}, " +
                    "кадров ${measured - 30}, средний кадр ${"%.2f".format(avg * 1000)} мс " +
                    "(${"%.1f".format(1.0 / avg)} fps), худший ${"%.2f".format(worstDt * 1000)} мс"
            )
            Gdx.app.exit()
        }
    }

    override fun dispose() {
        renderer.dispose()
    }
}
