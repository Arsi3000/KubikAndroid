package com.arsi.kubik

import com.arsi.kubik.render.MeshData
import com.arsi.kubik.render.MeshFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Тесты чистого разбора `.kmesh` (без Gdx и OpenGL).
 *
 * Реальные модели лежат в assets-src/models. Каталог может находиться либо
 * в корне проекта, либо рядом (когда ядро собирается из отдельного checkout,
 * а ассеты живут в соседнем kubik-rel). Ищем оба варианта, но ни в коем случае
 * не пропускаем тест молча: отсутствие файла — это провал с внятным сообщением.
 */
class MeshFileTest {

    private val tolerance = 1e-3f

    /**
     * Найти файл модели.
     *
     * Идём ВВЕРХ от рабочего каталога теста: Gradle запускает тесты из каталога
     * модуля (`core`), а `assets-src` лежит в корне проекта. Раньше здесь были
     * прописаны абсолютные пути сервера сборки, и локально тест проходил,
     * а на CI падал — «файл модели не найден» на всех четырёх моделях.
     */
    private fun model(name: String): ByteArray {
        val relative = File("assets-src" + File.separator + "models", "$name.kmesh")
        val tried = mutableListOf<String>()
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative.path)
            tried.add(candidate.path)
            if (candidate.isFile) return candidate.readBytes()
            dir = dir.parentFile
        }
        fail("Не найден файл модели $name.kmesh. Искали: ${tried.joinToString { it }}")
    }

    /** Загрузить модель и проверить базовые инварианты геометрии. */
    private fun loadAndCheck(name: String): MeshData {
        val bytes = model(name)
        val declared = MeshFile.vertexCount(bytes)
        val mesh = MeshFile.parse(bytes)

        assertEquals(declared, mesh.positions.size / 3, "vertexCount из заголовка должен совпадать с разбором ($name)")
        assertEquals(declared * 3, mesh.positions.size, "positions ($name)")
        assertEquals(declared * 3, mesh.normals.size, "normals ($name)")
        assertTrue(mesh.indices.isNotEmpty() && mesh.indices.size % 3 == 0, "индексы должны задавать треугольники ($name)")
        assertTrue(mesh.indices.all { it in 0 until declared }, "индекс вне диапазона вершин ($name)")

        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until declared) {
            val x = mesh.positions[i * 3]
            val y = mesh.positions[i * 3 + 1]
            val z = mesh.positions[i * 3 + 2]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
        }
        assertEquals(0f, minY, tolerance, "низ модели должен быть в y=0 ($name)")
        val extent = maxOf(maxX - minX, maxY - minY, maxZ - minZ)
        assertEquals(1f, extent, tolerance, "наибольший габарит должен быть 1.0 ($name)")
        println("$name: вершин=$declared, треугольников=${MeshFile.triangles(mesh)}, габарит=$extent, текстура=${mesh.texture.size} байт")
        return mesh
    }

    // ---------- реальные файлы ----------

    @Test
    fun `hero_cube разбирается и имеет текстуру`() {
        val bytes = model("hero_cube")
        assertEquals(372, MeshFile.vertexCount(bytes), "hero_cube: вершин по ТЗ")
        val mesh = loadAndCheck("hero_cube")
        assertEquals(900, mesh.indices.size, "hero_cube: индексов по ТЗ")
        assertEquals(300, MeshFile.triangles(mesh), "900 индексов = 300 треугольников")

        assertTrue(mesh.texture.isNotEmpty(), "у hero_cube должна быть текстура")
        val png = mesh.texture.size >= 8 &&
            mesh.texture[0] == 0x89.toByte() && mesh.texture[1] == 0x50.toByte() &&
            mesh.texture[2] == 0x4E.toByte() && mesh.texture[3] == 0x47.toByte()
        val jpeg = mesh.texture.size >= 2 &&
            mesh.texture[0] == 0xFF.toByte() && mesh.texture[1] == 0xD8.toByte()
        assertTrue(png || jpeg, "текстура должна начинаться с сигнатуры PNG (89 50 4E 47) или JPEG (FF D8)")
    }

    @Test
    fun `hero_bunny разбирается без текстуры`() {
        val mesh = loadAndCheck("hero_bunny")
        assertTrue(mesh.texture.isEmpty(), "у hero_bunny текстуры нет (textureLen = 0)")
    }

    @Test
    fun `hero_spider разбирается с базовыми инвариантами`() {
        loadAndCheck("hero_spider")
    }

    @Test
    fun `hero_ship разбирается с базовыми инвариантами`() {
        loadAndCheck("hero_ship")
    }

    // ---------- синтетический файл ----------

    @Test
    fun `синтетический kmesh с одним треугольником разбирается по полям`() {
        // 1 вершина, 3 индекса, flags = UV | COLOR, текстура 2 байта.
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 2),
            flags = 3,
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f,
            ),
            uv = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            colors = floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
            ),
            texture = byteArrayOf(0xFF.toByte(), 0xD8.toByte()),
        )
        assertEquals(3, MeshFile.vertexCount(bytes))

        val mesh = MeshFile.parse(bytes)
        assertEquals(3, mesh.positions.size / 3)
        assertEquals(9, mesh.positions.size)
        assertEquals(1f, mesh.positions[3], "вторая вершина x")
        assertEquals(1f, mesh.positions[7], "третья вершина y")
        assertEquals(9, mesh.normals.size)
        assertEquals(1f, mesh.normals[2], "нормаль первой вершины z")
        // Локальные копии: тест лежит в другом source set, и умное приведение
        // к не-null через границу модуля Kotlin не делает.
        val uvs = mesh.uvs
        val colors = mesh.colors
        assertNotNull(uvs, "UV должны быть при flags & 1")
        assertEquals(6, uvs!!.size)
        assertEquals(1f, uvs[2], "UV второй вершины u")
        assertNotNull(colors, "цвета должны быть при flags & 2")
        assertEquals(9, colors!!.size)
        assertEquals(1f, colors[0], "красный канал первой вершины")
        assertEquals(1f, colors[4], "зелёный канал второй вершины")
        assertTrue(mesh.indices.contentEquals(intArrayOf(0, 1, 2)))
        assertEquals(1, MeshFile.triangles(mesh))
        assertTrue(mesh.texture.contentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte())))
    }

    @Test
    fun `синтетический файл без UV и цвета не создаёт лишние массивы`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 2),
            flags = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            texture = ByteArray(0),
        )
        val mesh = MeshFile.parse(bytes)
        assertEquals(null, mesh.uvs, "UV не должны читаться при flags = 0")
        assertEquals(null, mesh.colors, "цвета не должны читаться при flags = 0")
        assertTrue(mesh.texture.isEmpty())
    }

    // ---------- отрицательные случаи ----------

    @Test
    fun `пустой массив отклоняется`() {
        val error = assertFailsWith<IllegalArgumentException> { MeshFile.parse(ByteArray(0)) }
        assertTrue(error.message.orEmpty().contains("коротк"), "сообщение: ${error.message}")
    }

    @Test
    fun `битая сигнатура отклоняется`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 2),
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        )
        bytes[0] = 'X'.code.toByte()
        val error = assertFailsWith<IllegalArgumentException> { MeshFile.parse(bytes) }
        assertTrue(error.message.orEmpty().contains("сигнатур"), "сообщение: ${error.message}")
    }

    @Test
    fun `обрезанный файл отклоняется`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 2),
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        )
        val truncated = bytes.copyOf(bytes.size - 4)
        val error = assertFailsWith<IllegalArgumentException> { MeshFile.parse(truncated) }
        assertTrue(error.message.orEmpty().contains("обрезан"), "сообщение: ${error.message}")
    }

    @Test
    fun `индекс за границей вершин отклоняется`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 3), // 3 >= vertexCount
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        )
        val error = assertFailsWith<IllegalArgumentException> { MeshFile.parse(bytes) }
        assertTrue(error.message.orEmpty().contains("Индекс вершины"), "сообщение: ${error.message}")
    }

    @Test
    fun `число индексов не кратное трём отклоняется`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1),
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        )
        val error = assertFailsWith<IllegalArgumentException> { MeshFile.parse(bytes) }
        assertTrue(error.message.orEmpty().contains("кратно 3"), "сообщение: ${error.message}")
    }

    @Test
    fun `vertexCount читается из заголовка без полного разбора`() {
        val bytes = buildKmesh(
            vertexCount = 3,
            indices = intArrayOf(0, 1, 2),
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        )
        // Достаточно одного заголовка — хвост не нужен.
        assertEquals(3, MeshFile.vertexCount(bytes.copyOf(24)))
    }

    // ---------- сборка синтетического файла ----------

    private fun buildKmesh(
        vertexCount: Int,
        indices: IntArray,
        flags: Int = 0,
        positions: FloatArray = FloatArray(vertexCount * 3),
        normals: FloatArray = FloatArray(vertexCount * 3),
        uv: FloatArray = FloatArray(vertexCount * 2),
        colors: FloatArray = FloatArray(vertexCount * 3),
        texture: ByteArray = ByteArray(0),
    ): ByteArray {
        val floatsSize = positions.size + normals.size +
            (if (flags and 1 != 0) uv.size else 0) +
            (if (flags and 2 != 0) colors.size else 0)
        val size = 24 + floatsSize * 4 + indices.size * 4 + texture.size
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(MeshFile.MAGIC.toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(vertexCount)
        buffer.putInt(indices.size)
        buffer.putInt(flags)
        buffer.putInt(texture.size)
        positions.forEach { buffer.putFloat(it) }
        normals.forEach { buffer.putFloat(it) }
        if (flags and 1 != 0) uv.forEach { buffer.putFloat(it) }
        if (flags and 2 != 0) colors.forEach { buffer.putFloat(it) }
        indices.forEach { buffer.putInt(it) }
        buffer.put(texture)
        assertEquals(size, buffer.position(), "тестовый файл собран полностью")
        return buffer.array()
    }
}
