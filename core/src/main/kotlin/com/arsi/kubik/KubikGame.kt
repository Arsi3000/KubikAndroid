package com.arsi.kubik

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import kotlin.math.min

/**
 * Этап 0: каркас. Показывает объёмный блок (задний план 2.5D) и счётчик кадров.
 *
 * Смысл не в красоте, а в проверке: движок стартует, GLES рисует,
 * кадры идут с нужной частотой, APK собирается и ставится.
 */
class KubikGame : ApplicationAdapter() {

    private lateinit var shapes: ShapeRenderer
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont

    private var frames = 0
    private var fpsTimer = 0f
    private var fps = 0

    override fun create() {
        shapes = ShapeRenderer()
        batch = SpriteBatch()
        font = BitmapFont()
        font.color = Color(0.55f, 0.62f, 0.72f, 1f)
        Gdx.gl.glClearColor(0.07f, 0.08f, 0.10f, 1f)
    }

    override fun render() {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val size = min(w, h) * 0.16f
        val depth = size * 0.42f          // смещение «в глубину» — это и есть 2.5D
        val t = Gdx.graphics.frameId * 0.03f
        val bob = kotlin.math.sin(t) * size * 0.06f

        shapes.begin(ShapeRenderer.ShapeType.Filled)

        // Верхняя грань (светлее — как будто свет сверху)
        shapes.color = Color(0.42f, 0.86f, 1f, 1f)
        shapes.triangle(
            cx - size / 2f, cy + size / 2f + bob,
            cx + size / 2f, cy + size / 2f + bob,
            cx + size / 2f + depth, cy + size / 2f + depth + bob
        )
        shapes.triangle(
            cx - size / 2f, cy + size / 2f + bob,
            cx + size / 2f + depth, cy + size / 2f + depth + bob,
            cx - size / 2f + depth, cy + size / 2f + depth + bob
        )

        // Боковая грань (темнее)
        shapes.color = Color(0.10f, 0.45f, 0.68f, 1f)
        shapes.triangle(
            cx + size / 2f, cy - size / 2f + bob,
            cx + size / 2f, cy + size / 2f + bob,
            cx + size / 2f + depth, cy + size / 2f + depth + bob
        )
        shapes.triangle(
            cx + size / 2f, cy - size / 2f + bob,
            cx + size / 2f + depth, cy + size / 2f + depth + bob,
            cx + size / 2f + depth, cy - size / 2f + depth + bob
        )

        // Передняя грань
        shapes.color = Color(0.12f, 0.75f, 0.95f, 1f)
        shapes.rect(cx - size / 2f, cy - size / 2f + bob, size, size)

        shapes.end()

        // Счётчик кадров (латиницей: встроенный шрифт без кириллицы)
        frames++
        fpsTimer += Gdx.graphics.deltaTime
        if (fpsTimer >= 1f) {
            fps = frames
            frames = 0
            fpsTimer = 0f
        }

        batch.begin()
        font.draw(batch, "fps: $fps", 24f, h - 24f)
        font.draw(batch, "kubik android • stage 0", 24f, 24f + font.capHeight)
        batch.end()
    }

    override fun dispose() {
        shapes.dispose()
        batch.dispose()
        font.dispose()
    }
}
