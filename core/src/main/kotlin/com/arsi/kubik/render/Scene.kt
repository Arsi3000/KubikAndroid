package com.arsi.kubik.render

/**
 * Камера 2.5D и её математика. Чистые числа, без GL — поэтому проверяется в JVM-тестах.
 *
 * Мир: x — вдоль трассы (px), y — вверх (px), z — «в глубину» (px, 0 — плоскость игры,
 * больше нуля — дальше от игрока). Такая же система, как в физике: y=0 — пол.
 *
 * Перспектива слабая (perspective ≈ 1400 px): дальние блоки чуть меньше и чуть смещаются
 * к центру экрана. Сильная перспектива сломала бы чтение трассы — в раннере важно,
 * чтобы препятствие было там, где кажется.
 */
class Camera25D(
    var x: Float = 0f,
    var y: Float = 0f,
    val perspective: Float = DEFAULT_PERSPECTIVE,
) {
    /** Множитель размера для объекта на глубине z. Для z = 0 всегда ровно 1. */
    fun scaleAt(z: Float): Float = perspective / (perspective + maxOf(z, 0f))

    /**
     * Экранные координаты (px, от левого нижнего угла) точки мира.
     * Используется только тестами и отладкой: в шейдере та же формула.
     */
    fun project(wx: Float, wy: Float, wz: Float, resW: Float, resH: Float): Pair<Float, Float> {
        val s = scaleAt(wz)
        val sx = (wx - x) * s
        val sy = (wy - y) * s
        // NDC → пиксели: ndc = sp * 2 / res, пиксель = (ndc + 1) / 2 * res = sp + res/2
        return (sx + resW / 2f) to (sy + resH / 2f)
    }

    companion object {
        /** Слабая перспектива: на глубине 1000 px объект уменьшается до 58%. */
        const val DEFAULT_PERSPECTIVE: Float = 1400f
    }
}

/**
 * Блок сцены: то, из чего состоит уровень. Одна запись — один инстанс в общем вызове отрисовки.
 *
 * depthZ — толщина блока «в глубину» (передняя грань в z, задняя в z+depthZ), она даёт объём.
 */
data class Brick(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val z: Float = 0f,
    val depthZ: Float = 36f,
    val r: Float = 0.3f,
    val g: Float = 0.7f,
    val b: Float = 1f,
    val a: Float = 1f,
)

/**
 * Упаковка инстансов в один плоский массив под VBO.
 *
 * Раскладка на один инстанс — 10 float: x, y, z, w, h, depthZ, r, g, b, a.
 * Порядок обязан совпадать с тем, что читает шейдер (атрибуты 2..4), иначе блоки
 * разъедутся или станут чёрными. Это проверяется тестом, а не на глаз.
 */
class InstanceBuffer(val maxInstances: Int) {
    val data = FloatArray(maxInstances * STRIDE)
    var count: Int = 0
        private set

    fun clear() {
        count = 0
    }

    /** Отрезать хвост (например, игрока прошлого кадра), не трогая статичную часть сцены. */
    fun truncate(newCount: Int) {
        if (newCount in 0..count) count = newCount
    }

    /** @return false, если буфер полон и блок не поместился (лучше потерять декор, чем кадр) */
    fun add(brick: Brick): Boolean {
        if (count >= maxInstances) return false
        val o = count * STRIDE
        data[o + 0] = brick.x
        data[o + 1] = brick.y
        data[o + 2] = brick.z
        data[o + 3] = brick.w
        data[o + 4] = brick.h
        data[o + 5] = brick.depthZ
        data[o + 6] = brick.r
        data[o + 7] = brick.g
        data[o + 8] = brick.b
        data[o + 9] = brick.a
        count++
        return true
    }

    fun addAll(bricks: List<Brick>): Int {
        var added = 0
        for (b in bricks) if (add(b)) added++ else break
        return added
    }

    /**
     * Поставить в конец буфера блок, который обязан быть на экране (игрока).
     *
     * Если места нет, вытесняется последний декоративный блок: игрок важнее камня.
     * Возвращает новое число статичных инстансов — оно может уменьшиться на один,
     * и рендереру надо перезалить статику (иначе на этом месте останется старый блок).
     *
     * @return staticCount после операции
     */
    fun putEssential(brick: Brick, staticCount: Int): Int {
        truncate(staticCount)
        if (add(brick)) return staticCount
        if (staticCount <= 0) return 0
        truncate(staticCount - 1)
        add(brick)
        return staticCount - 1
    }

    companion object {
        const val STRIDE = 10
        const val OFF_POS = 0
        const val OFF_SIZE = 3
        const val OFF_COLOR = 6
    }
}
