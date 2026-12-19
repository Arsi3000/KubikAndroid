package com.arsi.kubik.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Разбор бинарного формата моделей `.kmesh` (little-endian).
 *
 * Модуль намеренно не зависит от libGDX и OpenGL: он работает в обычном
 * JVM-тесте. Парсер только читает байты и раскладывает их в массивы Kotlin;
 * загрузка в GPU-буферы — забота рендера.
 *
 * Формат файла:
 * ```
 *  0  : 8 байт ASCII "KMESH100"
 *  8  : u32 vertexCount
 *  12 : u32 indexCount   (число индексов, не треугольников)
 *  16 : u32 flags        бит 0 — есть UV, бит 1 — есть цвет вершины
 *  20 : u32 textureLen   0, если текстуры нет
 *  24 : f32[vertexCount*3] positions (x,y,z)
 *       f32[vertexCount*3] normals
 *       f32[vertexCount*2] uv        — только если flags & 1
 *       f32[vertexCount*3] colors    — только если flags & 2
 *       u32[indexCount]    indices
 *       u8[textureLen]     PNG или JPEG (одна текстура на модель)
 * ```
 *
 * Координаты в файле уже нормализованы: низ модели в y=0, центр по x и z
 * в нуле, наибольший габарит равен 1.0. Парсер это не проверяет и не меняет —
 * это свойство данных, а не формата.
 */
data class MeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray?,
    val colors: FloatArray?,
    val indices: IntArray,
    val texture: ByteArray,
)

object MeshFile {

    const val MAGIC = "KMESH100"

    private const val HEADER_SIZE = 24
    private const val FLAG_UV = 1
    private const val FLAG_COLOR = 2

    /** Число треугольников = число индексов / 3 (индексы уже проверены при разборе). */
    fun triangles(m: MeshData): Int = m.indices.size / 3

    /**
     * Прочитать число вершин из заголовка, не разбирая остальной файл.
     * Проверяются только длина и сигнатура — этого достаточно, чтобы безопасно
     * получить поле без полного разбора.)
     */
    fun vertexCount(bytes: ByteArray): Int {
        val buffer = header(bytes)
        return buffer.getInt(8) // u32 в диапазоне Int проверен в header()
    }

    /**
     * Разобрать файл целиком. При любой некорректности бросается
     * [IllegalArgumentException] с понятным русским сообщением.
     */
    fun parse(bytes: ByteArray): MeshData {
        // Заголовок: длина, сигнатура и четыре u32-поля уже проверены.
        val header = header(bytes)
        val vertexCount = header.getInt(8)
        val indexCount = header.getInt(12)
        val flags = header.getInt(16)
        val textureLen = header.getInt(20)

        if (indexCount % 3 != 0) {
            throw IllegalArgumentException(
                "Число индексов ($indexCount) не кратно 3: индексы должны задавать целые треугольники"
            )
        }

        // long-арифметика: исключаем переполнение при подозрительно больших
        // значениях из заголовка до выделения массивов.
        val positionsFloats = vertexCount.toLong() * 3
        val normalsFloats = positionsFloats
        val uvFloats = if (flags and FLAG_UV != 0) vertexCount.toLong() * 2 else 0
        val colorFloats = if (flags and FLAG_COLOR != 0) positionsFloats else 0

        val floatsTotal = positionsFloats + normalsFloats + uvFloats + colorFloats
        val indicesBytes = indexCount.toLong() * 4
        val expected = HEADER_SIZE.toLong() + floatsTotal * 4 + indicesBytes + textureLen.toLong()
        if (expected != bytes.size.toLong()) {
            val kind = if (expected > bytes.size) "обрезан" else "слишком длинный"
            throw IllegalArgumentException(
                "Файл $kind: заголовок обещает $expected байт, а в файле ${bytes.size} байт " +
                    "(вершин $vertexCount, индексов $indexCount, текстура $textureLen байт)"
            )
        }

        // Читаем через ByteBuffer в порядке LITTLE_ENDIAN; массивы копируем
        // в собственные FloatArray/IntArray, а не отдаём вью на буфер.
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(HEADER_SIZE)

        val positions = readFloats(buffer, positionsFloats)
        val normals = readFloats(buffer, normalsFloats)
        val uvs = if (flags and FLAG_UV != 0) readFloats(buffer, uvFloats) else null
        val colors = if (flags and FLAG_COLOR != 0) readFloats(buffer, colorFloats) else null

        val indices = IntArray(indexCount)
        for (i in indices.indices) {
            val index = buffer.getInt()
            if (index < 0 || index >= vertexCount) {
                throw IllegalArgumentException(
                    "Индекс вершины $index (позиция $i) выходит за диапазон 0..${vertexCount - 1}"
                )
            }
            indices[i] = index
        }

        val texture = ByteArray(textureLen)
        buffer.get(texture)

        return MeshData(positions, normals, uvs, colors, indices, texture)
    }

    /** Проверить длину, сигнатуру и u32-поля заголовка; вернуть буфер на смещении 0. */
    private fun header(bytes: ByteArray): ByteBuffer {
        if (bytes.size < HEADER_SIZE) {
            throw IllegalArgumentException(
                "Файл слишком короткий: нужно минимум $HEADER_SIZE байт заголовка, а получено ${bytes.size} байт"
            )
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magicBytes = ByteArray(8)
        buffer.get(magicBytes)
        val magic = String(magicBytes, StandardCharsets.US_ASCII)
        if (magic != MAGIC) {
            throw IllegalArgumentException(
                "Неверная сигнатура файла: ожидалось \"$MAGIC\", а получено \"$magic\""
            )
        }

        // u32 читаем как Int, но отклоняем значения старше Int.MAX_VALUE,
        // чтобы не получить отрицательные size/position позже.
        for (offset in intArrayOf(8, 12, 16, 20)) {
            val raw = java.lang.Integer.toUnsignedLong(buffer.getInt(offset))
            if (raw > Int.MAX_VALUE) {
                throw IllegalArgumentException(
                    "Поле заголовка со смещением $offset слишком велико ($raw): поддерживаются значения до ${Int.MAX_VALUE}"
                )
            }
        }
        return buffer
    }

    private fun readFloats(buffer: ByteBuffer, count: Long): FloatArray {
        val array = FloatArray(count.toInt())
        for (i in array.indices) array[i] = buffer.float
        return array
    }
}
