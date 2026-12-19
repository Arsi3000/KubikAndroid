package com.arsi.kubik.ui

import com.arsi.kubik.render.Hero3DModels

/**
 * Экран «Галерея»: сетка карточек всех 3D-моделей героя.
 *
 * Это чистый слой разметки: внутри нет Gdx, Android и OpenGL. Геометрия
 * считается из размеров экрана по требованию, поэтому [layout] можно звать
 * в любом порядке и до любого тапа. Попадание проверяется готовым
 * [SkinSelect.Rect.contains], подписи и ссылки берутся из [Hero3DModels].
 * Никакой записи в Preferences здесь нет — сохранение делает вызывающий слой.
 *
 * Состояние выбора хранится прямо в объекте-одиночке и общее для всех
 * вызовов: это допустимо по условию задачи и повторяет подход
 * [SkinSelectScreen]. Сброс к defaults между тестами делается явным
 * вызовом [select] с ключом первой модели.
 *
 * Внутри все вычисления идут в Double, наружу возвращаются Float, потому что
 * [SkinSelect.Rect] и [Item] объявлены на Float.
 */
object GalleryScreen {

    /** Одна карточка галереи в координатах экрана. */
    data class Card(
        val rect: SkinSelect.Rect,
        val key: String,
        val title: String,
        val credit: String,
        val selected: Boolean,
    )

    /** Заголовок и подпись большой области предпросмотра. */
    data class Slot(val title: String, val credit: String, val url: String)

    /** Отступы и шаг сетки — кратные 8. */
    private const val PAD: Double = 8.0
    private const val GAP: Double = 8.0

    /** Карточка квадратная и не шире 160; шаг колонки — 168 (160 + 8). */
    private const val MAX_CARD: Double = 160.0
    private const val STEP: Double = 168.0

    /** Верхняя полоса заголовка и нижняя полоса кнопки «Назад». */
    private const val BAR: Double = 72.0

    /** Кнопка «Назад»: 160x48 в левом нижнем углу с отступом 24. */
    private const val BACK_W: Double = 160.0
    private const val BACK_H: Double = 48.0
    private const val BACK_PAD: Double = 24.0

    /** Ключ по умолчанию — первая модель каталога. */
    private val DEFAULT_KEY: String = Hero3DModels.ALL.firstOrNull()?.key ?: "cube"

    /** Выбранная модель. Начальное значение — первая из [Hero3DModels.ALL]. */
    var selected: String = DEFAULT_KEY

    /**
     * Выбрать модель по ключу. Неизвестный ключ ничего не меняет и даёт false.
     * Проверка идёт по каталогу [Hero3DModels.byKey], без обращения к хранилищу.
     */
    fun select(key: String): Boolean {
        if (Hero3DModels.byKey(key) == null) return false
        selected = key
        return true
    }

    /** Сетка карточек в порядке [Hero3DModels.ALL]. */
    fun layout(w: Float, h: Float): List<Card> {
        val width = w.toDouble()
        val height = h.toDouble()
        val models = Hero3DModels.ALL
        if (models.isEmpty()) return emptyList()

        val availableW = width - PAD * 2.0
        // Колонок не больше, чем карточек: иначе четыре модели стояли бы
        // в левой части восьмиколоночной сетки и весь ряд уезжал влево
        // от центра (видно на первом снимке галереи).
        val columns = minOf(
            maxOf(1, Math.floor(availableW / STEP).toInt()),
            models.size,
        )
        val rows = (models.size + columns - 1) / columns

        // Ряд центрируется по горизонтали, вся сетка — по вертикали между
        // верхней полосой заголовка и нижней полосой кнопки «Назад».
        val areaTop = BAR
        val areaBottom = height - BAR
        val areaH = areaBottom - areaTop
        // Основной предел — 160 и доступная ширина на колонку. Дополнительно
        // ограничиваем сторону по высоте: на узком экране несколько рядов
        // по 160 не помещаются между полосами и уходили бы за экран.
        val byHeight = if (rows > 0) (areaH - (rows - 1) * GAP) / rows else 0.0
        val card = minOf(MAX_CARD, availableW / columns, byHeight)
        val gridH = rows * card + (rows - 1) * GAP
        val top = areaTop + (areaH - gridH) / 2.0

        return models.mapIndexed { i, model ->
            val row = i / columns
            val col = i % columns
            val rowW = columns * card + (columns - 1) * GAP
            val left = (width - rowW) / 2.0 + col * (card + GAP)
            Card(
                rect = SkinSelect.Rect(
                    left.toFloat(),
                    (top + row * (card + GAP)).toFloat(),
                    card.toFloat(),
                    card.toFloat(),
                ),
                key = model.key,
                title = model.title,
                credit = model.credit,
                selected = model.key == selected,
            )
        }
    }

    /**
     * Подписи для области предпросмотра. Null, если выбранного ключа нет
     * в каталоге (например, после внешнего сброса состояния).
     */
    fun selectedSlot(): Slot? {
        val model = Hero3DModels.byKey(selected) ?: return null
        return Slot(model.title, model.credit, model.url)
    }

    /**
     * Тап по карточке: возвращает её ключ или null при промахе.
     * Геометрия пересчитывается заново, независимо от прошлых вызовов.
     */
    fun tap(w: Float, h: Float, px: Float, py: Float, slop: Float = 16f): String? {
        for (card in layout(w, h)) {
            if (card.rect.contains(px, py, slop)) return card.key
        }
        return null
    }

    /** Прямоугольник кнопки «Назад»: 160x48, отступ 24 слева и снизу. */
    fun closeRect(w: Float, h: Float): SkinSelect.Rect {
        val width = w.toDouble()
        val height = h.toDouble()
        return SkinSelect.Rect(
            BACK_PAD.toFloat(),
            (height - BACK_PAD - BACK_H).toFloat(),
            BACK_W.toFloat(),
            BACK_H.toFloat(),
        )
    }

    /**
     * Заголовок «Галерея» по центру верхней полосы.
     * [Item.y] — baseline, расположена на 24 px ниже верхнего края полосы.
     */
    fun title(w: Float, h: Float): Item {
        val width = w.toDouble()
        val height = h.toDouble()
        return Item(
            key = "gallery-title",
            text = "Галерея",
            x = (width / 2.0).toFloat(),
            y = (height - BAR + 24.0).toFloat(),
            align = Align.CENTER,
        )
    }
}
