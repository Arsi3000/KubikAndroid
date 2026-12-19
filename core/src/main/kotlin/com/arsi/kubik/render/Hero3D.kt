package com.arsi.kubik.render

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.BufferUtils
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * Настоящий трёхмерный герой поверх 2.5D-сцены.
 *
 * Сцена рисуется инстансами по «слабой перспективе»: `screen = (world - cam) * persp / (persp + z)`.
 * Это ровно та же формула, что у обычной перспективной камеры, стоящей в точке `z = -persp`
 * и смотрящей в +Z, если вертикальный угол обзора взять `2 * atan(h / (2 * persp))`.
 * Поэтому 3D-модель не «висит» над миром, а живёт в тех же координатах: на глубине z = 0
 * один пиксель мира равен одному пикселю экрана.
 *
 * Почему не libGDX `ModelBatch`: он тянет за собой целый пайплайн материалов, а нам нужен
 * один шейдер и один меш. Здесь всё явно — VAO, VBO, IBO, один `glDrawElements`.
 *
 * Требования к мешу: из [MeshFile] — низ в y = 0, центр по x/z в нуле, наибольший габарит 1.0.
 */
class Hero3D {

    private var vao = 0
    private var vbo = 0
    private var ibo = 0
    private lateinit var shader: ShaderProgram
    private var texture: Texture? = null
    private var indexCount = 0

    private var aPos = 0
    private var aNorm = 0
    private var aUv = 0
    private var aColor = 0

    /** Сколько треугольников в модели — для лога и HUD. */
    var triangles: Int = 0
        private set

    /**
     * Высота модели в её единицах (наибольший габарит = 1.0, поэтому 0.33 у паука
     * и 0.89 у куба). Нужна как ось вращения: крутить вокруг центра земли нельзя,
     * иначе плоский паук при повороте начинает загребать землю.
     */
    var height: Float = 1f
        private set

    /** Чем кончилась инициализация: текст ошибки или null. */
    var error: String? = null
        private set

    val isReady: Boolean get() = error == null && indexCount > 0

    private val proj = Matrix4()
    private val view = Matrix4()
    private val model = Matrix4()
    private val mvp = Matrix4()

    /** Загрузить меш из байтов .kmesh. Текстура (если есть) поднимается в видеопамять. */
    fun load(bytes: ByteArray) {
        try {
            val mesh = MeshFile.parse(bytes)
            indexCount = mesh.indices.size
            triangles = indexCount / 3
            var maxY = 0f
            var i = 1
            while (i < mesh.positions.size) { if (mesh.positions[i] > maxY) maxY = mesh.positions[i]; i += 3 }
            height = if (maxY > 0f) maxY else 1f
            upload(mesh)
            if (mesh.texture.isNotEmpty()) uploadTexture(mesh.texture)
        } catch (t: Throwable) {
            error = "модель не загрузилась: ${t.message}"
        }
    }

    private fun upload(mesh: MeshData) {
        // Межвершинный формат: pos(3) + normal(3) + uv(2) + color(3) = 11 float.
        val n = mesh.positions.size / 3
        val stride = STRIDE_FLOATS
        val data = FloatArray(n * stride)
        val hasUv = mesh.uvs != null
        val hasCol = mesh.colors != null
        for (i in 0 until n) {
            val o = i * stride
            data[o + 0] = mesh.positions[i * 3 + 0]
            data[o + 1] = mesh.positions[i * 3 + 1]
            data[o + 2] = mesh.positions[i * 3 + 2]
            data[o + 3] = mesh.normals[i * 3 + 0]
            data[o + 4] = mesh.normals[i * 3 + 1]
            data[o + 5] = mesh.normals[i * 3 + 2]
            data[o + 6] = if (hasUv) mesh.uvs!![i * 2 + 0] else 0f
            data[o + 7] = if (hasUv) mesh.uvs!![i * 2 + 1] else 0f
            data[o + 8] = if (hasCol) mesh.colors!![i * 3 + 0] else 1f
            data[o + 9] = if (hasCol) mesh.colors!![i * 3 + 1] else 1f
            data[o + 10] = if (hasCol) mesh.colors!![i * 3 + 2] else 1f
        }

        shader = ShaderProgram(HeroShaders.vertex(), HeroShaders.fragment())
        if (!shader.isCompiled) {
            error = "шейдер героя не собрался: ${shader.log}"
            return
        }
        aPos = shader.getAttributeLocation("a_pos")
        aNorm = shader.getAttributeLocation("a_norm")
        aUv = shader.getAttributeLocation("a_uv")
        aColor = shader.getAttributeLocation("a_col")

        // VAO — это GL30: Gdx.gl типизирован как GL20, поэтому берём gl30
        // (ровно как в InstancedBrickRenderer).
        val gl30 = Gdx.gl30
        vao = genVao(gl30)
        gl30.glBindVertexArray(vao)

        vbo = Gdx.gl.glGenBuffer()
        Gdx.gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, vbo)
        val fb = BufferUtils.newFloatBuffer(data.size)
        fb.put(data).flip()
        Gdx.gl.glBufferData(GL20.GL_ARRAY_BUFFER, data.size * 4, fb, GL20.GL_STATIC_DRAW)
        val strideBytes = stride * 4
        shader.bind()
        Gdx.gl.glEnableVertexAttribArray(aPos)
        Gdx.gl.glVertexAttribPointer(aPos, 3, GL20.GL_FLOAT, false, strideBytes, 0)
        Gdx.gl.glEnableVertexAttribArray(aNorm)
        Gdx.gl.glVertexAttribPointer(aNorm, 3, GL20.GL_FLOAT, false, strideBytes, 12)
        Gdx.gl.glEnableVertexAttribArray(aUv)
        Gdx.gl.glVertexAttribPointer(aUv, 2, GL20.GL_FLOAT, false, strideBytes, 24)
        Gdx.gl.glEnableVertexAttribArray(aColor)
        Gdx.gl.glVertexAttribPointer(aColor, 3, GL20.GL_FLOAT, false, strideBytes, 32)

        ibo = Gdx.gl.glGenBuffer()
        Gdx.gl.glBindBuffer(GL20.GL_ELEMENT_ARRAY_BUFFER, ibo)
        val ib = BufferUtils.newIntBuffer(mesh.indices.size)
        ib.put(mesh.indices).flip()
        Gdx.gl.glBufferData(GL20.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, ib, GL20.GL_STATIC_DRAW)

        gl30.glBindVertexArray(0)
        Gdx.gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, 0)
        Gdx.gl.glBindBuffer(GL20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun uploadTexture(bytes: ByteArray) {
        val pixmap = Pixmap(bytes, 0, bytes.size)
        val tex = Texture(pixmap)
        // Герой мелкий: сглаживание по краям важнее резкости, иначе текстура «мылит» грани.
        tex.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        pixmap.dispose()
        texture = tex
    }

    /**
     * Нарисовать модель в мире.
     *
     * @param camX,camY камера мира (как у [Camera25D])
     * @param resW,resH размер кадра в пикселях
     * @param worldX,worldY положение низа модели в мире
     * @param size наибольший габарит в пикселях мира
     * @param rotation поворот вокруг оси Z в радианах (куб крутится в плоскости экрана)
     */
    fun draw(
        camX: Float,
        camY: Float,
        resW: Float,
        resH: Float,
        worldX: Float,
        worldY: Float,
        size: Float,
        rotation: Float,
        clearDepth: Boolean = true,
    ) {
        if (!isReady) return

        // Камера ровно там, где её подразумевает шейдер сцены (см. KDoc класса).
        val fovDeg = (2.0 * atan(resH / 2.0 / PERSPECTIVE) * 180.0 / Math.PI).toFloat()
        proj.setToProjection(1f, 8000f, fovDeg, resW / resH)
        // Вид считаем руками, а не через setToLookAt: камера смотрит в +Z, а libGDX
        // по умолчанию смотрит в -Z, и единственное, что нужно, — сдвинуть мир
        // к глазу и отразить Z. Так формула видна целиком и не зависит от
        // того, какой из перегрузок setToLookAt воспользуется компилятор.
        // Порядок важен: Matrix4.translate/scale домножают СПРАВА, то есть вектор
        // сперва отражается по Z, потом сдвигается к глазу. Знак у z — минус:
        // точка мира z=0 должна попасть в z_глаза = -PERSPECTIVE, иначе камера
        // смотрит мимо и героя на экране нет вовсе.
        view.idt().translate(-camX, -camY, -PERSPECTIVE).scale(1f, 1f, -1f)
        // Поворот — вокруг центра модели, а не вокруг точки касания земли:
        // иначе куб при вращении «загребает» землю углом.
        model.idt()
            .translate(worldX, worldY + size * height * 0.5f, 0f)
            .rotate(0f, 0f, 1f, rotation * 180f / Math.PI.toFloat())
            .scale(size, size, size)
            .translate(0f, -height * 0.5f, 0f)
        mvp.set(proj).mul(view).mul(model)

        val gl = Gdx.gl
        // Кадр сцены рисуется без теста глубины, поэтому в буфере глубины лежит
        // мусор от прошлого кадра. Чистим перед героем, иначе он «проваливается».
        // Несколько моделей в одном кадре (галерея) чистят буфер один раз, до первой:
        // иначе каждая следующая стирала бы нарисованные до неё.
        if (clearDepth) {
            gl.glDepthMask(true)
            gl.glClear(GL20.GL_DEPTH_BUFFER_BIT)
        }
        gl.glEnable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDepthMask(true)
        gl.glDisable(GL20.GL_BLEND)
        gl.glDisable(GL20.GL_CULL_FACE)

        shader.bind()
        shader.setUniformMatrix("u_mvp", mvp)
        shader.setUniformf("u_rot", cos(rotation), sin(rotation))
        shader.setUniformf("u_ambient", 0.55f)
        shader.setUniformf("u_key", 0.45f, 0.80f, 0.48f)
        shader.setUniformf("u_fill", 0.42f, 0.12f, -0.55f)
        val tex = texture
        shader.setUniformi("u_useTex", if (tex != null) 1 else 0)
        if (tex != null) {
            tex.bind(0)
            shader.setUniformi("u_tex", 0)
        }

        val gl30 = Gdx.gl30
        gl30.glBindVertexArray(vao)
        gl.glDrawElements(GL20.GL_TRIANGLES, indexCount, GL20.GL_UNSIGNED_INT, 0)
        gl30.glBindVertexArray(0)

        // SpriteBatch интерфейса ждёт глубину выключенной: иначе текст HUD начнёт
        // проваливаться под сцену по z.
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDepthMask(true)
    }

    fun dispose() {
        if (vao != 0) {
            Gdx.gl30.glDeleteVertexArrays(1, BufferUtils.newIntBuffer(1).put(vao).position(0))
            vao = 0
        }
        if (vbo != 0) { Gdx.gl.glDeleteBuffer(vbo); vbo = 0 }
        if (ibo != 0) { Gdx.gl.glDeleteBuffer(ibo); ibo = 0 }
        texture?.dispose()
        texture = null
        if (this::shader.isInitialized) shader.dispose()
        indexCount = 0
    }

    /** VAO в libGDX 1.12 выдаётся через буфер, а не возвратом значения. */
    private fun genVao(gl: com.badlogic.gdx.graphics.GL30): Int {
        val id = BufferUtils.newIntBuffer(1)
        gl.glGenVertexArrays(1, id)
        return id.get(0)
    }

    companion object {
        /** То же «расстояние до глаза», что у [Camera25D.DEFAULT_PERSPECTIVE]. */
        const val PERSPECTIVE: Float = 1400f

        /** pos 3 + normal 3 + uv 2 + color 3. */
        const val STRIDE_FLOATS: Int = 11
    }
}

/**
 * Шейдеры героя. Версия GLSL подставляется по платформе, как у сцены:
 * на Android нужен `#version 300 es`, на десктопе — `#version 330 core`.
 */
object HeroShaders {

    private fun isEs(): Boolean = when (Gdx.app?.type) {
        Application.ApplicationType.Android, Application.ApplicationType.iOS -> true
        else -> false
    }

    fun vertex(): String = (if (isEs()) "#version 300 es\nprecision highp float;\n" else "#version 330 core\n") + """
        in vec3 a_pos;
        in vec3 a_norm;
        in vec2 a_uv;
        in vec3 a_col;

        uniform mat4 u_mvp;
        uniform vec2 u_rot;   // cos и sin поворота героя вокруг Z

        out vec3 v_norm;
        out vec2 v_uv;
        out vec3 v_col;

        void main() {
            // Нормаль поворачиваем тем же углом, что и модель: масштаб у нас
            // равномерный, поэтому обратная транспонированная не нужна.
            vec3 n = vec3(u_rot.x * a_norm.x - u_rot.y * a_norm.y,
                          u_rot.y * a_norm.x + u_rot.x * a_norm.y,
                          a_norm.z);
            v_norm = n;
            v_uv = a_uv;
            v_col = a_col;
            gl_Position = u_mvp * vec4(a_pos, 1.0);
        }
    """.trimIndent()

    fun fragment(): String = (if (isEs()) "#version 300 es\nprecision mediump float;\n" else "#version 330 core\n") + """
        in vec3 v_norm;
        in vec2 v_uv;
        in vec3 v_col;

        uniform sampler2D u_tex;
        uniform int u_useTex;
        uniform float u_ambient;
        uniform vec3 u_key;
        uniform vec3 u_fill;

        out vec4 fragColor;

        void main() {
            vec3 n = normalize(v_norm);
            vec3 base = v_col;
            if (u_useTex == 1) base *= texture(u_tex, v_uv).rgb;
            // Два источника: основной сверху-слева, слабый подсвет справа-сзади.
            float key = max(dot(n, normalize(u_key)), 0.0);
            float fill = max(dot(n, normalize(u_fill)), 0.0) * 0.35;
            vec3 c = base * (u_ambient + 0.75 * key + fill);
            fragColor = vec4(c, 1.0);
        }
    """.trimIndent()
}
