package com.arsi.kubik.ui

import com.arsi.kubik.render.Skins

/**
 * Обвязка экрана выбора скина: слой между [SkinSelect] и рендером интерфейса.
 *
 * [SkinSelect] уже умеет карточки, tap, поля open/selected. Здесь нет ни Gdx,
 * ни Android, ни OpenGL: только геометрия, русские подписи и assembling [Item]
 * для отрисовки. Решения о валидности ключа и запись в хранилище остаются
 * в [Skins] — этот слой их не дублирует.
 *
 * Ориентир — 14-menu.js. Странности оригинала сохранены и перечислены ниже:
 *
 * 1. В 14-menu.js «карточки» и подсветка относятся к экрану выбора уровня,
 *    а не скина. Сам выбор скина в JS живёт в 00-shell/body.html:158 как
 *    обычный select с полными именами. Экран скина здесь собран по образцу
 *    карточек уровней, а не скопирован с селектора.
 * 2. В select третий скин назван «Спортивный Рейсер». По заданию здесь
 *    «Гонщик» — это осознанное расхождение, а не опечатка.
 * 3. Подсказки «Выбери куб» в оригинале нет: на экране уровней пишут
 *    «Тап по карточке — играть». Здесь подсказка задана отдельно.
 * 4. Неизвестный ключ остаётся как есть, без перевода — так же, как в
 *    SkinSelect.LABELS. Fallback на cyber здесь НЕ подменяет подпись.
 * 5. [apply] сравнивает прямоугольник строго, без допуска в 8 px, хотя
 *    SkinSelect.tap прощает промах по краю. Косвенный tapped от другого
 *    размера экрана не совпадёт и вернёт текущий скин.
 * 6. Состояние последней разметки лежит в объекте-одиночке и общее для всех
 *    вызовов: [apply] опирается на последний [layout] или [items].
 * 7. Все внутренние числа объявлены Double, но [SkinSelect.Rect] хранит
 *    Float, поэтому на выходе геометрия приводится к Float. Это единственное
 *    место потери точности; в оригинале числа тоже Double (JS number).
 */
object SkinSelectScreen {

    /** Прямоугольник карточки в координатах экрана. */
    data class Item(
        val rect: SkinSelect.Rect,
        val key: String,
        val title: String,
        val selected: Boolean,
    )

    /** Отступы и шаг сетки — кратные 8, как в SkinSelect. */
    private const val PAD: Double = 8.0
    private const val GAP: Double = 8.0

    /** Карточка не уже 120 и не шире 240; высота фиксирована. */
    private const val MIN_CARD_W: Double = 120.0
    private const val MAX_CARD_W: Double = 240.0
    private const val CARD_H: Double = 120.0

    /** Размеры по умолчанию, если разметка ещё не указывалась. */
    private const val DEFAULT_W: Double = 1280.0
    private const val DEFAULT_H: Double = 720.0

    /** Короткие русские подписи. Ключа, которого нет в карте, не трогаем. */
    private val TITLES: Map<String, String> = mapOf(
        "cyber" to "Кибер",
        "dragon" to "Дракон",
        "racer" to "Гонщик",
    )

    /** Последняя разметка: нужна [apply], у которой нет параметров размера. */
    private var lastWidth: Double = DEFAULT_W
    private var lastHeight: Double = DEFAULT_H
    private var lastRects: List<SkinSelect.Rect> = emptyList()

    /**
     * Три карточки в один ряд, по центру экрана.
     *
     * Геометрия повторяет SkinSelect.layout: тот же порядок ключей, те же
     * отступы и та же ширина. Вычисления идут в Double, результат — Float,
     * потому что Rect из SkinSelect объявлен на Float.
     */
    fun layout(w: Float, h: Float): List<SkinSelect.Rect> {
        val width = w.toDouble()
        val height = h.toDouble()
        lastWidth = width
        lastHeight = height

        val keys = Skins.AVAILABLE
        val count = keys.size
        if (count == 0) {
            lastRects = emptyList()
            return lastRects
        }

        val cardW = maxOf(
            MIN_CARD_W,
            minOf(MAX_CARD_W, (width - PAD * 2.0 - GAP * (count - 1)) / count),
        )
        val totalW = count * cardW + (count - 1) * GAP
        val left = (width - totalW) / 2.0
        val top = (height - CARD_H) / 2.0

        lastRects = keys.mapIndexed { i, _ ->
            SkinSelect.Rect(
                (left + i * (cardW + GAP)).toFloat(),
                top.toFloat(),
                cardW.toFloat(),
                CARD_H.toFloat(),
            )
        }
        return lastRects
    }

    /** Название скина по-русски. Неизвестный ключ возвращается как есть. */
    fun titleFor(key: String): String = TITLES[key] ?: key

    /** Подсказка под рядом карточек. */
    fun hint(): String = "Выбери куб"

    /**
     * Карточки вместе с ключом, подписью и флагом выбранного скина.
     * Флаг — точное совпадение ключа с current, без валидации current.
     */
    fun items(w: Float, h: Float, current: String): List<Item> {
        val rects = layout(w, h)
        return rects.zip(Skins.AVAILABLE).map { (rect, key) ->
            Item(rect, key, titleFor(key), key == current)
        }
    }

    /**
     * Какой скин станет текущим после тапа по карточке.
     *
     * Промах (null или прямоугольник не из последней разметки) ничего не
     * меняет и возвращает current. Попадание пишет запись через Skins.select —
     * валидация и ключ хранилища остаются в Skins.
     */
    fun apply(store: Skins.Store, current: String, tapped: SkinSelect.Rect?): String {
        if (tapped == null) return current
        val rects = lastRects.ifEmpty { layout(lastWidth.toFloat(), lastHeight.toFloat()) }
        val index = rects.indexOf(tapped)
        if (index < 0) return current
        val key = Skins.AVAILABLE.getOrNull(index) ?: return current
        return Skins.select(store, current, key)
    }
}
