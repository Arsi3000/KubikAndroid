package com.arsi.kubik

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.utils.ScreenUtils
import java.util.zip.Deflater
import com.arsi.kubik.physics.PhysicsCore
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.Camera25D
import com.arsi.kubik.render.DemoScene
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.InstancedBrickRenderer

/**
 * Этап 2: 2.5D сцена одним вызовом отрисовки.
 *
 * Сцена: земля, препятствия и дальний декор из блоков; игрок — такой же блок,
 * поэтому идёт в тот же вызов. Сверху — HUD (fps, вызовы отрисовки, режим).
 *
 * Тач: касание = нажатие (прыжок куба), отпускание = отпускание. Физика та же,
 * что в золотом тесте: KubikGame ничего не считает сам, только зовёт PhysicsCore.
 */
class KubikGame(
    /** Если задано — после N кадров сохранит PNG и выйдет (нужно для проверки рендера без телефона). */
    private val capturePath: String? = null,
    private val captureFrame: Int = 0,
) : ApplicationAdapter() {

    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont

    private lateinit var renderer: InstancedBrickRenderer
    private val instances = InstanceBuffer(MAX_INSTANCES)
    private val camera = Camera25D()

    private val floor = DemoScene.floor()
    private val ground = DemoScene.groundMass()
    private val obstacles = DemoScene.obstacles()
    private val background = DemoScene.background()

    private var player = PlayerState(mode = PlayerMode.CUBE)
    private var holding = false
    private var gameTime = 0.0

    private var frames = 0
    private var fpsTimer = 0f
    private var fps = 0

    /** Сколько инстансов занимает неподвижная часть сцены (пол, препятствия, дальний план) */
    private var staticCount = 0

    override fun create() {
        batch = SpriteBatch()
        font = BitmapFont()
        font.color = Color(0.72f, 0.78f, 0.86f, 1f)

        renderer = InstancedBrickRenderer(MAX_INSTANCES)
        renderer.init()

        player = player.copy(x = 0.0, y = 0.0, grounded = true)
        Gdx.gl.glClearColor(0.05f, 0.06f, 0.09f, 1f)
    }

    override fun render() {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        val dt = Gdx.graphics.deltaTime.toDouble().coerceAtMost(1.0 / 30.0)
        stepGame(dt)

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()

        // камера держит игрока примерно в трети экрана слева
        camera.x = (player.x - w * 0.30).toFloat()
        camera.y = h * 0.34f

        if (staticCount == 0) {
            instances.clear()
            instances.addAll(background)
            instances.addAll(ground)
            instances.addAll(floor)
            instances.addAll(obstacles)
            staticCount = instances.count
        }
        // игрок — последним: он всегда на переднем плане по глубине
        instances.truncate(staticCount)
        instances.add(DemoScene.player(player.x.toFloat(), player.y.toFloat()))

        renderer.draw(instances, camera, w, h)

        frames++
        fpsTimer += Gdx.graphics.deltaTime
        if (fpsTimer >= 1f) {
            fps = frames
            frames = 0
            fpsTimer = 0f
        }

        drawHud(w, h)

        if (capturePath != null && Gdx.graphics.frameId >= captureFrame) {
            val pm = ScreenUtils.getFrameBufferPixmap(0, 0, Gdx.graphics.width, Gdx.graphics.height)
            try {
                // буфер GL читается снизу вверх, а PNG пишется сверху вниз — иначе кадр выйдет перевёрнутым
                PixmapIO.writePNG(Gdx.files.absolute(capturePath), pm, Deflater.DEFAULT_COMPRESSION, true)
            } finally {
                pm.dispose()
            }
            Gdx.app.log("Kubik", "кадр сохранён: $capturePath (инстансов ${renderer.lastInstanceCount})")
            Gdx.app.exit()
        }
    }

    /** Игровой шаг: время, тач → нажатие, физика. Ровно те же функции, что в золотом тесте. */
    private fun stepGame(dt: Double) {
        gameTime += dt

        val touched = Gdx.input.isTouched
        if (touched && !holding) {
            player = PhysicsCore.action(player, press = true, time = gameTime, ceiling = CEILING)
        } else if (!touched && holding) {
            player = PhysicsCore.action(player, press = false, time = gameTime, ceiling = CEILING)
        }
        holding = touched

        player = PhysicsCore.step(player, hold = holding, dt = dt, ceiling = CEILING)

        // упал за пол — начинаем сначала (на этапе 2 смертей ещё нет)
        if (player.x > DemoScene.TRACK_LENGTH) {
            player = PlayerState(mode = PlayerMode.CUBE)
            gameTime = 0.0
        }
    }

    private fun drawHud(w: Float, h: Float) {
        val calls = renderer.drawCalls + 1   // +1: сам SpriteBatch ниже
        batch.begin()
        font.draw(batch, "fps $fps | draws $calls | inst ${renderer.lastInstanceCount}", 20f, h - 20f)
        font.draw(batch, "x ${player.x.toInt()} | y ${player.y.toInt()} | vy ${player.vy.toInt()}", 20f, h - 44f)
        if (!renderer.isReady) {
            font.draw(batch, "RENDER FAILED: ${renderer.initError}", 20f, h - 68f)
        } else if (Gdx.graphics.frameId < 3) {
            font.draw(batch, "kubik android - stage 2", 20f, 28f)
        }
        batch.end()
    }

    override fun resize(width: Int, height: Int) {
        // размер экрана в шейдер уходит каждый кадр, пересборка буфера не нужна
    }

    override fun dispose() {
        renderer.dispose()
        batch.dispose()
        font.dispose()
    }

    companion object {
        const val MAX_INSTANCES = 4000
        const val CEILING = 1000.0
    }
}
