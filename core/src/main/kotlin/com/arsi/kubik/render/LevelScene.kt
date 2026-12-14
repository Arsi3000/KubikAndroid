package com.arsi.kubik.render

import com.arsi.kubik.level.WorldObject

/**
 * Превращает геометрию уровня в блоки для рендера.
 *
 * Уровень и картинка — разные вещи, и здесь они встречаются: физика знает объект как
 * прямоугольник с флагами, а рендер умеет рисовать только блоки (один куб, инстансинг).
 * Поэтому каждый объект получает цвет, глубину и толщину — а форма шипа или кольца
 * остаётся условностью: узкий красный блок читается как шип, круглый пока не нужен.
 *
 * Зачем вообще так: одна геометрия и один вызов отрисовки на всю сцену. Сложные формы
 * (пила, кольцо) добавим отдельным слоем, когда будет текстура, а не цвет.
 */
object LevelScene {

    /** Цвета по типам объектов. Взяты из палитры игры, чтобы экран узнавался. */
    private val COLORS: Map<String, FloatArray> = mapOf(
        "spike" to floatArrayOf(0.95f, 0.30f, 0.28f),
        "spike_chain" to floatArrayOf(0.95f, 0.30f, 0.28f),
        "spike_small" to floatArrayOf(0.98f, 0.45f, 0.35f),
        "saw" to floatArrayOf(0.75f, 0.78f, 0.84f),
        "block" to floatArrayOf(0.22f, 0.62f, 0.95f),
        "floor" to floatArrayOf(0.16f, 0.32f, 0.34f),
        "ceiling" to floatArrayOf(0.16f, 0.30f, 0.40f),
        "platform" to floatArrayOf(0.20f, 0.78f, 0.66f),
        "platform_half" to floatArrayOf(0.20f, 0.78f, 0.66f),
        "platform_oneway" to floatArrayOf(0.24f, 0.72f, 0.62f),
        "slope" to floatArrayOf(0.30f, 0.68f, 0.58f),
        "portal" to floatArrayOf(0.72f, 0.42f, 0.95f),
        "orb" to floatArrayOf(0.98f, 0.86f, 0.30f),
        "pad" to floatArrayOf(0.98f, 0.62f, 0.24f),
        "coin" to floatArrayOf(1.00f, 0.78f, 0.16f),
        "relic" to floatArrayOf(0.30f, 0.90f, 0.95f),
        "deco_block" to floatArrayOf(0.13f, 0.18f, 0.26f),
        "ring" to floatArrayOf(0.55f, 0.45f, 0.95f),
    )

    private val DEFAULT_COLOR = floatArrayOf(0.5f, 0.5f, 0.55f)

    /**
     * Собирает блоки из объектов уровня.
     *
     * @param groundY низ сцены: игровой y = 0 в мире, а блоки рисуются от этой линии
     * @param includeDeco рисовать ли декоративные блоки (они не участвуют в игре)
     */
    fun bricks(
        objects: List<WorldObject>,
        groundY: Float = 0f,
        includeDeco: Boolean = true,
    ): List<Brick> {
        val out = ArrayList<Brick>(objects.size)
        for (o in objects) {
            if (!includeDeco && o.deco == true) continue
            if (o.type == "floor") continue           // пол рисуется плиткой, отдельно
            if (o.implemented.not()) continue          // объект, который игра не обрабатывает, не рисуем
            val c = COLORS[o.type] ?: DEFAULT_COLOR

            // Толщина «в глубину»: у больших объектов она больше — иначе объём не читается
            val depth = when {
                o.type == "portal" -> 80f
                o.h >= 132.0 -> 56f          // три блока и выше
                else -> 36f
            }

            out += Brick(
                x = o.x.toFloat(),
                y = (groundY + o.y).toFloat(),
                w = o.w.toFloat(),
                h = o.h.toFloat(),
                z = if (o.deco == true) 700f else 0f,
                depthZ = depth,
                r = c[0], g = c[1], b = c[2], a = 1f,
            )
        }
        return out
    }

    /** Пол уровня плиткой: сплошная полоса от первого до последнего бита. */
    fun floorBricks(
        fromX: Float,
        toX: Float,
        unit: Float = 44f,
        groundY: Float = 0f,
        palette: Palette = Palette.DEFAULT,
    ): List<Brick> {
        val out = ArrayList<Brick>(((toX - fromX) / unit).toInt() + 2)
        val base = palette.shade(palette.ground, 1.0f)
        var x = fromX
        while (x < toX) {
            val band = ((x / unit).toInt() and 3)
            out += Brick(
                x = x, y = groundY - unit, w = unit, h = unit, z = 0f, depthZ = 60f,
                // шахматный шаг по яркости: без него пол — одна плоская полоса
                r = base[0] * (0.85f + band * 0.06f),
                g = base[1] * (0.85f + band * 0.06f),
                b = base[2] * (0.85f + band * 0.06f), a = 1f,
            )
            x += unit
        }
        return out
    }

    /** Самый правый край уровня — чтобы знать, докуда тянуть пол. */
    fun trackEnd(objects: List<WorldObject>, fallback: Float = 5200f): Float {
        var maxRight = fallback
        for (o in objects) {
            val r = (o.x + o.w).toFloat()
            if (r > maxRight) maxRight = r
        }
        return maxRight
    }
}
