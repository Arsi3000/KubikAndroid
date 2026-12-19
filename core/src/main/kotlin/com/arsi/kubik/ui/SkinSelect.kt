package com.arsi.kubik.ui

import com.arsi.kubik.render.Skins

/**
 * Экран выбора скина игрока: разметка карточек и логика попаданий.
 *
 * Это чистый класс: внутри нет Gdx, Android и OpenGL. Геометрия считается из
 * размеров экрана по требованию — так же, как `cardRect()` на экране выбора
 * уровней в KubikGame. Поэтому тап не зависит от того, был ли уже нарисован кадр.
 * Палитра и правила выбора не дублируются: всё берётся из [Skins].
 */
class SkinSelect(private val store: Skins.Store) {

    /** Прямоугольник карточки в координатах экрана. */
    data class Rect(val x: Float, val y: Float, val width: Float, val height: Float) {
        /**
         * Попадание с допуском по краям: палец бьёт не в пиксель.
         * По умолчанию допуск нулевой — проверка строго по прямой.
         */
        fun contains(px: Float, py: Float, slop: Float = 0f): Boolean =
            px >= x - slop && px <= x + width + slop &&
                py >= y - slop && py <= y + height + slop
    }

    /** Открыт ли экран выбора скина. */
    var open: Boolean = false

    /** Выбранный скин: ключ из [Skins.AVAILABLE]. */
    var selected: String = Skins.DEFAULT_SKIN

    init {
        // Читаем сохранённый выбор через API Skins: валидация и fallback там же.
        // При отсутствии записи остаётся cyber — как в оригинале.
        selected = Skins.load(store)
    }

    companion object {
        /** Отступы и шаг сетки — кратные 8. */
        private const val PAD: Float = 8f
        private const val GAP: Float = 8f

        /** Карточка не уже 120 и не шире 240. */
        private const val MIN_CARD_W: Float = 120f
        private const val MAX_CARD_W: Float = 240f
        private const val CARD_H: Float = 120f

        /** Допуск по краям карточки для пальца — как на экране уровней. */
        private const val SLOP: Float = 8f

        /** Короткие русские подписи. Ключ, которого нет в карте, остаётся как есть. */
        private val LABELS: Map<String, String> = mapOf(
            "cyber" to "Кибер",
            "dragon" to "Дракон",
            "racer" to "Гонщик"
        )

        /** Размеры по умолчанию, если [layout] ещё не вызывался. */
        private const val DEFAULT_W: Float = 1280f
        private const val DEFAULT_H: Float = 720f
    }

    /** Размеры последней разметки; обновляются в [layout]. */
    private var lastWidth: Float = DEFAULT_W
    private var lastHeight: Float = DEFAULT_H

    /** Ключи скинов в том порядке, в каком они объявлены в [Skins]. */
    private val keys: List<String> get() = Skins.AVAILABLE

    /**
     * Прямоугольники карточек в порядке [Skins.AVAILABLE].
     * Ряд по центру, отступы от краёв и между карточками кратны 8.
     * Ширина карточки не меньше 120.
     */
    fun layout(width: Float, height: Float): List<Rect> {
        val count = keys.size
        if (count == 0) return emptyList()

        lastWidth = width
        lastHeight = height

        val cardW = maxOf(
            MIN_CARD_W,
            minOf(MAX_CARD_W, (width - PAD * 2f - GAP * (count - 1)) / count)
        )
        val totalW = count * cardW + (count - 1) * GAP
        val left = (width - totalW) / 2f
        val top = (height - CARD_H) / 2f

        return keys.mapIndexed { i, _ ->
            Rect(left + i * (cardW + GAP), top, cardW, CARD_H)
        }
    }

    /**
     * Тап по экрану. Попадание по карточке выбирает скин, пишет его в хранилище
     * через [Skins.select] и закрывает экран. Промах ничего не меняет.
     *
     * Размеры можно передать явно; по умолчанию берётся последняя разметка
     * из [layout] (или виртуальный экран 1280x720, если её не было).
     *
     * @return true, если попали в карточку
     */
    fun tap(
        x: Float,
        y: Float,
        width: Float = lastWidth,
        height: Float = lastHeight,
    ): Boolean {
        val rects = layout(width, height)
        for (i in rects.indices) {
            if (rects[i].contains(x, y, SLOP)) {
                // Не дублируем запись в Store: Skins.select сам проверит ключ
                // и напишет под Skins.STORAGE_KEY.
                selected = Skins.select(store, selected, keys[i])
                open = false
                return true
            }
        }
        return false
    }

    /** Подписи карточек по-русски, в порядке [Skins.AVAILABLE]. */
    fun labels(): List<String> = keys.map { LABELS[it] ?: it }

    /**
     * Цвет скина как Int из палитры [Skins] — для интеграции с отрисовкой.
     * ECS/OpenGL здесь не используется: рендер сам превратит Int в Color.
     */
    fun cardColor(index: Int): Int =
        Skins.SKINS.getOrNull(index)?.cubeColors?.firstOrNull() ?: 0
}
