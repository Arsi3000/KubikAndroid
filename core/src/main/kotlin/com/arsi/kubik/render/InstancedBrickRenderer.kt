package com.arsi.kubik.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Application
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.BufferUtils

/**
 * Отрисовка сцены ОДНИМ вызовом: инстансинг.
 *
 * Идея: весь уровень — это один и тот же куб, размноженный сотни раз со своими
 * положением, размером и цветом. Значит, геометрию (18 вершин трёх видимых граней)
 * грузим в видео память один раз, а данные блоков кладём в отдельный буфер с
 * делителем 1 на атрибут и рисуем `glDrawArraysInstanced`.
 *
 * Почему руками, а не через libGDX Mesh+instanced: у Mesh нет публичного API для
 * делителей атрибутов, а лезть в его внутренности ради этого — лишний риск.
 * Здесь всё явно: VAO, два VBO, три атрибута с делителем.
 *
 * Ворота этапа: не больше 3 вызовов отрисовки на кадр. Здесь их 2:
 * один — вся сцена, второй — текст HUD (SpriteBatch).
 */
class InstancedBrickRenderer(private val maxInstances: Int) {

    private val cube = CubeMesh()
    private var vao = 0
    private var cubeVbo = 0
    private var instVbo = 0

    private lateinit var shader: ShaderProgram
    private val floatBuffer = BufferUtils.newFloatBuffer(maxInstances * InstanceBuffer.STRIDE)

    private var aLocal = 0
    private var aShade = 0
    private var aPos = 0
    private var aSize = 0
    private var aColor = 0

    /** Сколько раз за последний кадр позвали настоящую отрисовку геометрии. */
    var drawCalls: Int = 0
        private set

    /** Сколько инстансов ушло в последний кадр (для HUD и для проверки «ничего не потерялось»). */
    var lastInstanceCount: Int = 0
        private set

    /** Сколько статичных инстансов уже залито в видео память — чтобы не гнать их каждый кадр */
    private var uploadedStatic = -1

    private var ready = false
    private var error: String? = null

    val isReady: Boolean get() = ready

    /** Текст последней ошибки инициализации — чтобы показать её на экране, а не молча падать. */
    val initError: String? get() = error

    fun init() {
        try {
            val gl = Gdx.gl
            if (gl !is GL30) throw IllegalStateException("нужен OpenGL ES 3.0, получено ${gl?.javaClass?.simpleName}")

            shader = ShaderProgram(BrickShaders.vertex(), BrickShaders.fragment())
            if (!shader.isCompiled) throw IllegalStateException("шейдер не собрался:\n" + shader.log)

            aLocal = shader.getAttributeLocation("a_local")
            aShade = shader.getAttributeLocation("a_shade")
            aPos = shader.getAttributeLocation("a_pos")
            aSize = shader.getAttributeLocation("a_size")
            aColor = shader.getAttributeLocation("a_color")
            if (aLocal < 0 || aShade < 0 || aPos < 0 || aSize < 0 || aColor < 0) {
                throw IllegalStateException(
                    "шейдер не отдал атрибуты: local=$aLocal shade=$aShade pos=$aPos size=$aSize color=$aColor"
                )
            }

            vao = genVao(gl)
            cubeVbo = genBuffer(gl)
            instVbo = genBuffer(gl)

            gl.glBindVertexArray(vao)

            // --- геометрия: один куб, 18 вершин (3 грани по 2 треугольника)
            gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, cubeVbo)
            val cubeBuf = BufferUtils.newFloatBuffer(cube.vertices.size)
            cubeBuf.put(cube.vertices).position(0)
            gl.glBufferData(GL20.GL_ARRAY_BUFFER, cube.vertices.size * 4, cubeBuf, GL20.GL_STATIC_DRAW)

            gl.glEnableVertexAttribArray(aLocal)
            gl.glVertexAttribPointer(aLocal, 3, GL20.GL_FLOAT, false, CubeMesh.STRIDE * 4, 0)
            gl.glEnableVertexAttribArray(aShade)
            gl.glVertexAttribPointer(aShade, 1, GL20.GL_FLOAT, false, CubeMesh.STRIDE * 4, 3 * 4)

            // --- инстансы: позиция, размер, цвет — по одному значению на блок
            gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, instVbo)
            gl.glBufferData(
                GL20.GL_ARRAY_BUFFER,
                maxInstances * InstanceBuffer.STRIDE * 4,
                null,
                GL20.GL_DYNAMIC_DRAW
            )
            val strideBytes = InstanceBuffer.STRIDE * 4
            gl.glEnableVertexAttribArray(aPos)
            gl.glVertexAttribPointer(aPos, 3, GL20.GL_FLOAT, false, strideBytes, InstanceBuffer.OFF_POS * 4)
            gl.glEnableVertexAttribArray(aSize)
            gl.glVertexAttribPointer(aSize, 3, GL20.GL_FLOAT, false, strideBytes, InstanceBuffer.OFF_SIZE * 4)
            gl.glEnableVertexAttribArray(aColor)
            gl.glVertexAttribPointer(aColor, 4, GL20.GL_FLOAT, false, strideBytes, InstanceBuffer.OFF_COLOR * 4)

            // делитель 1 = «новое значение на каждый блок»
            gl.glVertexAttribDivisor(aPos, 1)
            gl.glVertexAttribDivisor(aSize, 1)
            gl.glVertexAttribDivisor(aColor, 1)

            gl.glBindVertexArray(0)

            ready = true
            Gdx.app.log("Kubik", "рендер готов: ${gl.glGetString(GL20.GL_VERSION)} / ${gl.glGetString(GL20.GL_RENDERER)}")
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
            ready = false
            Gdx.app.error("Kubik", "рендер не поднялся: $error")
        }
    }

    /**
     * Рисует все блоки буфера одним вызовом.
     *
     * @param resW resH размер экрана в px (без перевода в мировые единицы — сцена в px)
     */
    /**
     * @param staticCount сколько первых инстансов неподвижны. Они заливаются в видео память
     *        один раз (при смене сцены), а дальше каждый кадр уходит только хвост —
     *        на практике один блок игрока, 40 байт вместо сотен килобайт.
     */
    fun draw(buffer: InstanceBuffer, camera: Camera25D, resW: Float, resH: Float, staticCount: Int = buffer.count) {
        drawCalls = 0
        lastInstanceCount = 0
        if (!ready || buffer.count == 0) return
        val gl = Gdx.gl30

        gl.glEnable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDisable(GL20.GL_CULL_FACE)      // грани куба смотрят в разные стороны — отсечение не нужно
        gl.glDisable(GL20.GL_BLEND)

        shader.bind()
        shader.setUniformf("u_res", resW, resH)
        shader.setUniformf("u_cam", camera.x, camera.y)
        shader.setUniformf("u_persp", camera.perspective)

        gl.glBindVertexArray(vao)
        gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, instVbo)

        val fixed = staticCount.coerceIn(0, buffer.count)
        if (uploadedStatic != fixed) {
            // сцена сменилась (или это первый кадр после reinit): заливаем статику целиком
            if (fixed > 0) {
                floatBuffer.clear()
                floatBuffer.put(buffer.data, 0, fixed * InstanceBuffer.STRIDE).flip()
                gl.glBufferSubData(GL20.GL_ARRAY_BUFFER, 0, fixed * InstanceBuffer.STRIDE * 4, floatBuffer)
            }
            uploadedStatic = fixed
        }
        // хвост (игрок и всё, что движется) — каждый кадр, это единицы блоков.
        // flip() обязателен: put() двигает position, но не limit, а LWJGL отправляет
        // ровно remaining() байт — без flip ушёл бы весь буфер и GL ответил бы INVALID_VALUE.
        val dynamic = buffer.count - fixed
        if (dynamic > 0) {
            val off = fixed * InstanceBuffer.STRIDE
            floatBuffer.clear()
            floatBuffer.put(buffer.data, off, dynamic * InstanceBuffer.STRIDE).flip()
            gl.glBufferSubData(GL20.GL_ARRAY_BUFFER, off * 4, dynamic * InstanceBuffer.STRIDE * 4, floatBuffer)
        }
        gl.glDrawArraysInstanced(GL20.GL_TRIANGLES, 0, CubeMesh.VERTEX_COUNT, buffer.count)
        gl.glBindVertexArray(0)

        drawCalls++
        lastInstanceCount = buffer.count

        // вернуть состояние, которого ждут остальные (SpriteBatch): глубина выключена,
        // запись в неё включена, смешивание — как было по умолчанию у libGDX
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDepthMask(true)
    }

    /**
     * Пересоздать все GL-объекты. Нужно после сворачивания приложения: Android
     * уничтожает GL-контекст, а VAO/VBO/шейдеры, созданные руками, libGDX не восстанавливает
     * (он восстанавливает только свои managed-ресурсы: Mesh, Texture, SpriteBatch).
     *
     * Старые объекты сначала пытаемся удалить — но контекст может быть уже мёртв,
     * поэтому ошибки глушим: цель не прибраться, а подняться заново.
     */
    fun reinit() {
        runCatching { dispose() }
        ready = false
        error = null
        uploadedStatic = -1
        init()
    }

    fun dispose() {
        if (ready) {
            val ids = BufferUtils.newIntBuffer(1).put(vao).position(0)
            Gdx.gl30.glDeleteVertexArrays(1, ids)
            Gdx.gl20.glDeleteBuffer(cubeVbo)
            Gdx.gl20.glDeleteBuffer(instVbo)
            shader.dispose()
            ready = false
        }
    }

    private fun genVao(gl: GL30): Int {
        val id = BufferUtils.newIntBuffer(1)
        gl.glGenVertexArrays(1, id)
        return id.get(0)
    }

    private fun genBuffer(gl: GL30): Int {
        val id = BufferUtils.newIntBuffer(1)
        gl.glGenBuffers(1, id)
        return id.get(0)
    }
}

/**
 * Куб из трёх видимых граней в локальных координатах [0..1]³.
 * Передняя грань (z=0) — самая светлая, верхняя светлее, правая в тени:
 * за счёт этого плоский прямоугольник читается как объёмный блок.
 */
class CubeMesh {
    val vertices: FloatArray = build()

    private fun build(): FloatArray {
        val v = ArrayList<Float>(VERTEX_COUNT * STRIDE)
        fun face(vararg pts: Float, shade: Float) {
            var i = 0
            while (i < pts.size) {
                v += pts[i]; v += pts[i + 1]; v += pts[i + 2]; v += shade
                i += 3
            }
        }
        // передняя грань, z = 0
        face(
            0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f,
            0f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f,
            shade = 1.0f
        )
        // верхняя грань, y = 1
        face(
            0f, 1f, 0f, 1f, 1f, 0f, 1f, 1f, 1f,
            0f, 1f, 0f, 1f, 1f, 1f, 0f, 1f, 1f,
            shade = 1.28f
        )
        // правая грань, x = 1
        face(
            1f, 0f, 0f, 1f, 0f, 1f, 1f, 1f, 1f,
            1f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 0f,
            shade = 0.62f
        )
        return v.toFloatArray()
    }

    companion object {
        const val VERTEX_COUNT = 18
        const val STRIDE = 4      // x, y, z, shade
    }
}

/**
 * Шейдеры держим строками, а не файлами в assets: один и тот же код должен
 * подняться и в APK, и в десктопной сборке для проверки, без пляски с путями
 * к ассетам. Версия GLSL подставляется по платформе.
 */
object BrickShaders {

    private fun isEs(): Boolean = when (Gdx.app?.type) {
        Application.ApplicationType.Android, Application.ApplicationType.iOS -> true
        else -> false
    }

    fun vertex(): String = (if (isEs()) "#version 300 es\nprecision highp float;\n" else "#version 330 core\n") + """
        in vec3 a_local;    // вершина единичного куба 0..1
        in float a_shade;   // затемнение грани
        in vec3 a_pos;      // инстанс: положение в мире
        in vec3 a_size;     // инстанс: ширина, высота, глубина
        in vec4 a_color;    // инстанс: цвет

        uniform vec2 u_res;      // размер экрана в px
        uniform vec2 u_cam;      // камера в мировых px
        uniform float u_persp;   // «расстояние до глаза» для слабой перспективы

        out vec4 v_color;

        void main() {
            vec3 p = a_pos + a_local * a_size;
            float s = u_persp / (u_persp + max(p.z, 0.0));
            vec2 sp = (p.xy - u_cam) * s;
            gl_Position = vec4(sp.x * 2.0 / u_res.x, sp.y * 2.0 / u_res.y, clamp((p.z + 20.0) / 8000.0, 0.0, 1.0), 1.0);
            v_color = vec4(a_color.rgb * a_shade, a_color.a);
        }
    """.trimIndent()

    fun fragment(): String = (if (isEs()) "#version 300 es\nprecision mediump float;\n" else "#version 330 core\n") + """
        in vec4 v_color;
        out vec4 fragColor;

        void main() {
            fragColor = v_color;
        }
    """.trimIndent()
}
