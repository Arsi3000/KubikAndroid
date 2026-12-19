package com.arsi.kubik.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Примитивы точного силуэта для деталей [SkinDraw].
 *
 * [SkinDraw] описывает треугольники, круги и ромбы описанными прямоугольниками:
 * рендеру, которому нужен настоящий силуэт, приходится догадываться, какие три
 * вершины задумывались. Здесь эти силуэты заданы явно. Модуль чистый: ни
 * libGDX, ни Android, ни сети — только числа, как и в остальном порту.
 *
 * ## Система координат
 *
 * Ось Y смотрит вверх, начало — в центре детали героя. В JS-эталоне canvas
 * считает Y вниз, поэтому [SkinDraw.parts] уже отражает каждую деталь по
 * вертикали (`dy' = -(dy + h)`). Функции этого объекта работают УЖЕ в портовых
 * координатах: `tri(..., "up")` ставит вершину туда, где y больше.
 *
 * ## Что сохранено из эталона
 *
 * 1. В `07-render.js:550-553` последняя ветка направлений — `else`, то есть любой
 *    неизвестный `dir` превращался в правосторонний шип. [normalizeDir] делает
 *    то же самое, а не падает и не молча берёт «вверх».
 * 2. `ctx.arc` в JS — настоящая окружность. Порт рисует n-угольник: по умолчанию
 *    12 сегментов. Первая вершина лежит на положительной полуоси X, дальше углы
 *    растут против часовой стрелки (в Y-вверх это положительный обход).
 * 3. Ромб из змеиного хвоста (`07-render.js:1242-1245`) сплющен по вертикали:
 *    горизонтальный радиус r, вертикальный r * 0.7. [diamond] держит каноническую
 *    форму ромба cyber-куба (`07-render.js:1109`) с равными радиусами; сплющивание
 *    хвоста вызывающий применяет к координате Y сам. Это не «исправление», а
 *    сохранение двух разных форм из одного эталона.
 * 4. `ctx.arc(cx, cy, r, from, to)` с `to < from` дорисовывает оборот до 2π
 *    (неявный `anticlockwise = false`). [arc] делает то же: при `to < from` конец
 *    увеличивается на полный оборот, веер всегда идёт в сторону роста угла.
 * 5. Веер [arc] возвращает центр ПЕРВОЙ вершиной, затем `segments + 1` точку
 *    дуги, включая обе границы. Рендер сам разбивает это на столько треугольников,
 *    сколько сегментов. Классический ctx.arc многоугольник не возвращал —
 *    это формат порта.
 *
 * Все промежуточные вычисления идут в Double, во Float переводятся только готовые
 * координаты вершин — по правилам порта (ср. [GhostDraw.at] и [PhysicsCore]).
 */
object Shapes {

    /** Одна вершина многоугольника в локальных координатах детали, ось Y вверх. */
    data class Vert(val x: Float, val y: Float)

    /** Число сегментов по умолчанию: 12 для круга и для дуги. */
    const val DEFAULT_SEGMENTS: Int = 12

    private val TWO_PI: Double = 2.0 * PI

    /**
     * Треугольник, вписанный в прямоугольник и указывающий в сторону [dir].
     *
     * @param left левая граница описанного прямоугольника детали
     * @param bottom нижняя граница (меньше значение Y, ось вверх)
     * @param w ширина, @param h высота
     * @param dir up/down/left/right; неизвестное значение — right (см. п. 1 выше)
     * @return ровно три вершины в обходе против часовой стрелки; пустой список,
     *         если прямоугольник вырожден
     */
    fun tri(
        left: Float,
        bottom: Float,
        w: Float,
        h: Float,
        dir: String = "up",
    ): List<Vert> {
        val x = left.toDouble()
        val y = bottom.toDouble()
        val wd = w.toDouble()
        val hd = h.toDouble()
        if (wd <= 0.0 || hd <= 0.0) return emptyList()

        val right = x + wd
        val top = y + hd
        val midX = x + wd * 0.5
        val midY = y + hd * 0.5

        return when (normalizeDir(dir)) {
            "down" -> listOf(
                Vert(right.toFloat(), top.toFloat()),
                Vert(x.toFloat(), top.toFloat()),
                Vert(midX.toFloat(), y.toFloat()),
            )
            "left" -> listOf(
                Vert(right.toFloat(), y.toFloat()),
                Vert(right.toFloat(), top.toFloat()),
                Vert(x.toFloat(), midY.toFloat()),
            )
            "right" -> listOf(
                Vert(x.toFloat(), top.toFloat()),
                Vert(x.toFloat(), y.toFloat()),
                Vert(right.toFloat(), midY.toFloat()),
            )
            else -> listOf(
                Vert(x.toFloat(), y.toFloat()),
                Vert(right.toFloat(), y.toFloat()),
                Vert(midX.toFloat(), top.toFloat()),
            )
        }
    }

    /**
     * Ромб с центром [cx, cy] и радиусом [r] — четыре вершины из
     * `07-render.js:1109`: низ, право, верх, лево.
     *
     * Порядок обхода — против часовой стрелки в портовой системе Y-вверх.
     */
    fun diamond(cx: Float, cy: Float, r: Float): List<Vert> {
        val x = cx.toDouble()
        val y = cy.toDouble()
        val rad = r.toDouble()
        if (rad <= 0.0) return emptyList()
        return listOf(
            Vert(x.toFloat(), (y - rad).toFloat()),
            Vert((x + rad).toFloat(), y.toFloat()),
            Vert(x.toFloat(), (y + rad).toFloat()),
            Vert((x - rad).toFloat(), y.toFloat()),
        )
    }

    /**
     * n-угольник, аппроксимирующий окружность с центром [cx, cy] и радиусом [r].
     *
     * @param segments число вершин; меньше трёх поднимается до трёх, иначе
     *                 многоугольника не получится
     */
    fun circle(
        cx: Float,
        cy: Float,
        r: Float,
        segments: Int = DEFAULT_SEGMENTS,
    ): List<Vert> {
        val x = cx.toDouble()
        val y = cy.toDouble()
        val rad = r.toDouble()
        val n = max(3, segments)
        if (rad <= 0.0) return emptyList()

        val out = ArrayList<Vert>(n)
        for (i in 0 until n) {
            val a = TWO_PI * i.toDouble() / n.toDouble()
            out += Vert((x + rad * cos(a)).toFloat(), (y + rad * sin(a)).toFloat())
        }
        return out
    }

    /**
     * Дуга окружности веером: сначала центр, затем точки дуги от [from] до [to].
     *
     * Углы — радианы, как в `ctx.arc`. Если [to] меньше [from], конец сдвигается
     * на полный оборот (п. 4 выше). Число точек дуги — `segments + 1`, обе
     * границы включаются; при `segments < 1` поднимается до 1.
     */
    fun arc(
        cx: Float,
        cy: Float,
        r: Float,
        from: Double,
        to: Double,
        segments: Int = DEFAULT_SEGMENTS,
    ): List<Vert> {
        val x = cx.toDouble()
        val y = cy.toDouble()
        val rad = r.toDouble()
        val n = max(1, segments)
        if (rad <= 0.0 || !from.isFinite() || !to.isFinite()) return emptyList()

        var end = to
        if (end < from) end += TWO_PI
        val span = end - from

        val out = ArrayList<Vert>(n + 2)
        out += Vert(x.toFloat(), y.toFloat())
        for (i in 0..n) {
            val a = from + span * i.toDouble() / n.toDouble()
            out += Vert((x + rad * cos(a)).toFloat(), (y + rad * sin(a)).toFloat())
        }
        return out
    }

    /**
     * Силуэт детали [part] по строковому типу [shape].
     *
     * Принимаемые ключи (регистр не важен, пробелы обрезаются):
     *  - tri, triangle, tri-up/down/left/right (и triangle_up, up, right и т. п.);
     *  - diamond, rhombus;
     *  - circle, ngon;
     *  - arc — полный оборот; для части дуги вызывайте [arc] напрямую;
     *  - rect, rectangle, quad — четыре угла описанного прямоугольника.
     *
     * Центр круга/ромба берётся из середины прямоугольника детали, радиус —
     * половина меньшей стороны. Ничего не «исправляется»: если [SkinDraw]
     * описал деталь прямоугольником, уходящим за хитбокс, силуэт уходит туда же.
     * Неизвестный тип даёт пустой список — невидимая деталь, не исключение.
     */
    fun polygonOf(part: SkinDraw.Part, shape: String): List<Vert> {
        val key = shape.trim().lowercase()
        val cx = part.dx.toDouble() + part.w.toDouble() * 0.5
        val cy = part.dy.toDouble() + part.h.toDouble() * 0.5
        val rad = min(part.w.toDouble(), part.h.toDouble()) * 0.5

        return when (key) {
            "rect", "rectangle", "quad" -> listOf(
                Vert(part.dx, part.dy),
                Vert(part.dx + part.w, part.dy),
                Vert(part.dx + part.w, part.dy + part.h),
                Vert(part.dx, part.dy + part.h),
            )
            "diamond", "rhombus" -> diamond(cx.toFloat(), cy.toFloat(), rad.toFloat())
            "circle", "ngon" -> circle(cx.toFloat(), cy.toFloat(), rad.toFloat())
            "arc" -> arc(cx.toFloat(), cy.toFloat(), rad.toFloat(), 0.0, TWO_PI)
            else -> {
                val dir = directionFrom(key) ?: return emptyList()
                tri(part.dx, part.dy, part.w, part.h, dir)
            }
        }
    }

    /** Разобрать направление из ключа: up, tri-down, triangle_left, right и т. п. */
    private fun directionFrom(key: String): String? {
        val tokens = key.split('-', '_', ' ', ':').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val head = tokens[0]
        if (head == "tri" || head == "triangle") {
            if (tokens.size == 1) return "up"
            return parseDir(tokens[1])
        }
        if (tokens.size == 1) return parseDir(head)
        return null
    }

    /** Строгое распознавание направления: для неизвестного — null. */
    private fun parseDir(token: String): String? = when (token.trim().lowercase()) {
        "up", "top", "north" -> "up"
        "down", "bottom", "south" -> "down"
        "left", "west" -> "left"
        "right", "east" -> "right"
        else -> null
    }

    /** Мягкое распознавание: неизвестное значение становится right, как в JS. */
    private fun normalizeDir(dir: String): String = parseDir(dir) ?: "right"
}
