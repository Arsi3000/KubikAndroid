package com.arsi.kubik.ui

import com.arsi.kubik.render.Hero3DModels
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min

/**
 * Витрина 3D-моделей в главном меню.
 *
 * Чистый расчёт состояния: никакого Gdx, Android или OpenGL. Рендер сам берёт
 * отсюда прямоугольники, размер модели, угол вращения и текущую карточку.
 * Все промежуточные вычисления идут в Double, наружу отдаётся Float — так
 * принято для геометрии libGDX.
 */
object ModelShowcase {

    /** Карточка витрины: ключ модели, название, полный кредит и подпись под моделью. */
    data class Slot(
        val key: String,
        val title: String,
        val credit: String,
        val caption: String,
    )

    /** Ниже этой ширины меню занимает весь экран, витрина не показывается. */
    private const val MIN_WIDTH = 720f

    /** Верхняя граница стороны рамки. */
    private const val MAX_SIDE = 340.0

    /** Доля ширины экрана под витрину. */
    private const val WIDTH_PART = 0.30

    /** Отступ правого края рамки от правого края экрана. */
    private const val RIGHT_MARGIN = 24.0

    /** Сторона модели относительно стороны рамки. */
    /**
     * Сторона модели — 0.52 от стороны рамки, а не 0.62.
     *
     * Модель вращается, и её видимая ширина доходит до диагонали (×1.41):
     * при 0.62 куб вылезал за рамку на повороте — проверено снимком меню.
     */
    private const val MODEL_PART = 0.52

    /** Полный оборот модели за столько секунд. */
    private const val SPIN_SECONDS = 6.0

    /** Длительность показа одной модели. */
    private const val SLOT_SECONDS = 8.0

    /** Длина зоны плавного перехода в начале и в конце слота. */
    private const val FADE_SECONDS = 0.5

    /** Высота плашки подписи. */
    private const val CAPTION_H = 32f

    /** Насколько ниже нижнего края рамки лежит плашка подписи. */
    private const val CAPTION_DROP = 40.0

    /**
     * Подпись вида "Куб — Alex gt": название модели, тире и автор до первой
     * запятой в кредите. Если запятой нет, берётся весь кредит.
     */
    private fun captionOf(title: String, credit: String): String {
        val author = credit.substringBefore(',').trim().ifEmpty { credit.trim() }
        return "$title — $author"
    }

    /** Карточки в порядке [Hero3DModels.ALL]. */
    private val catalog: List<Slot> by lazy {
        Hero3DModels.ALL.map { model ->
            Slot(
                key = model.key,
                title = model.title,
                credit = model.credit,
                caption = captionOf(model.title, model.credit),
            )
        }
    }

    /**
     * Карточки витрины в порядке каталога моделей. Размеры экрана принимаются
     * для единообразия API; набор карточек от них не зависит.
     */
    @Suppress("UNUSED_PARAMETER")
    fun slots(w: Float, h: Float): List<Slot> = catalog

    /** Показывается ли витрина при такой ширине экрана. */
    fun visible(w: Float): Boolean = w >= MIN_WIDTH

    /**
     * Квадратная рамка в правой части экрана. Правый край в 24 от края экрана,
     * центр по вертикали в середине экрана. На узком экране — нулевая рамка.
     */
    fun frameRect(w: Float, h: Float): SkinSelect.Rect {
        if (!visible(w)) return SkinSelect.Rect(0f, 0f, 0f, 0f)
        val dw = w.toDouble()
        val dh = h.toDouble()
        val side = min(WIDTH_PART * dw, MAX_SIDE)
        val left = dw - RIGHT_MARGIN - side
        val top = dh / 2.0 - side / 2.0
        return SkinSelect.Rect(left.toFloat(), top.toFloat(), side.toFloat(), side.toFloat())
    }

    /** Сторона модели в пикселях мира: 0.52 от стороны рамки (с запасом на поворот). */
    fun modelSize(w: Float, h: Float): Float =
        (MODEL_PART * frameRect(w, h).width.toDouble()).toFloat()

    /**
     * Угол поворота в радианах: оборот за 6 секунд по часовой.
     * Отрицательное время даёт ноль.
     */
    fun spin(t: Double): Double {
        if (t < 0.0) return 0.0
        return 2.0 * PI * (t % SPIN_SECONDS) / SPIN_SECONDS
    }

    /**
     * Модель для момента времени: смена каждые 8 секунд по кругу.
     * Отрицательное время и пустой каталог дают первую модель и null соответственно.
     */
    fun current(t: Double): Slot? {
        if (catalog.isEmpty()) return null
        if (t < 0.0) return catalog.first()
        val step = floor(t / SLOT_SECONDS)
        val index = (step % catalog.size.toDouble()).toInt()
        return catalog[index]
    }

    /**
     * Прозрачность текущей модели: линейный вход 0..1 в первые 0.5 с слота и
     * в последние 0.5 с (переход к следующей модели), остальное время 1.0.
     */
    fun crossfade(t: Double): Double {
        if (t < 0.0) return 0.0
        val phase = t % SLOT_SECONDS
        return when {
            phase <= FADE_SECONDS -> phase / FADE_SECONDS
            phase >= SLOT_SECONDS - FADE_SECONDS ->
                (phase - (SLOT_SECONDS - FADE_SECONDS)) / FADE_SECONDS
            else -> 1.0
        }
    }

    /**
     * Плашка подписи под рамкой: та же ширина, высота 32, верх на 8 px ниже
     * нижнего края рамки.
     */
    fun captionRect(w: Float, h: Float): SkinSelect.Rect {
        val frame = frameRect(w, h)
        if (frame.width <= 0f) return SkinSelect.Rect(0f, 0f, 0f, 0f)
        val y = (frame.y.toDouble() - CAPTION_DROP).toFloat()
        return SkinSelect.Rect(frame.x, y, frame.width, CAPTION_H)
    }
}
