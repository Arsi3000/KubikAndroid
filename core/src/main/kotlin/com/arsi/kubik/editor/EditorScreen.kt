package com.arsi.kubik.editor

import kotlin.math.max

/**
 * Прямоугольник раскладки редактора. Координаты — в "экранной" системе оригинала:
 * x идёт вправо, y идёт вниз, начало в левом верхнем углу (как clientX/clientY в 08-editor.js).
 *
 * KubikGame держит прямоугольники как FloatArray(4), но здесь нужен именованный тип:
 * тест должен обращаться к сторонам по именам, не зная индекс в массиве.
 */
data class Rect(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
) {
    val left: Float get() = x
    val top: Float get() = y
    val right: Float get() = x + w
    val bottom: Float get() = y + h

    /** Полуоткрытая проверка: правая и нижняя границы не считаются попаданием. */
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px < right && py >= y && py < bottom
}

/**
 * Экран редактора уровня: геометрия, палитра категорий и попадания.
 *
 * Никакого GL, Gdx, ShapeRenderer и спрайтов: только прямоугольники и индексы.
 * Вызывающий код сам рисует по [Layout] и сам же определяет, что делать с
 * результатом tapPalette/tapTab/tapButton/cellAt. Жесты и операции над уровнем
 * остаются в [EditorModel.Session] — здесь нет дублей place/undo/redo.
 *
 * Порядок работы:
 *   1) `val screen = EditorScreen(session)`;
 *   2) на каждом кадре/изменении размера — `screen.layout(w, h)` (необязательно
 *      для рисования, но обязательно перед tap*, чтобы прямоугольники были свежими);
 *   3) тап → `tapTab` / `tapPalette` / `tapButton` / `cellAt`.
 */
class EditorScreen(val session: EditorModel.Session) {

    /**
     * Открыт ли редактор. Не дублируем флаг из модели: [EditorModel.State.open]
     * уже читается автосохранением и операциями выхода, поэтому пишем прямо туда.
     */
    var open: Boolean
        get() = session.state.open
        set(value) { session.state.open = value }

    /** Активная вкладка. Через switchTab, чтобы ключ проверялся по CATALOG. */
    var tab: String
        get() = session.state.tab
        set(value) {
            if (value == session.state.tab) return
            session.switchTab(value)
            paletteScroll = 0f
            cached = null
        }

    /**
     * Горизонтальная прокрутка палитры в пикселях (в оригинале `overflow-x: auto`).
     * Своя переменная: в EditorModel.State её нет, а модель менять запрещено.
     */
    var paletteScroll: Float = 0f
        set(value) {
            field = max(0f, value)
            cached = null
        }

    /** Последний переданный размер экрана — нужен tap*, у которых нет аргументов w/h. */
    var screenW: Float = 0f
        private set
    var screenH: Float = 0f
        private set

    private var cached: Layout? = null

    /**
     * Раскладка экрана заданного размера.
     *
     * Повторяет сетку `#editor2` из head.html: `48px 1fr 50px 66px`, то есть
     * сверху панель кнопок, посередине игровая область, снизу вкладки и палитра.
     * Палитра НЕ перекрывает canvas: это отдельные полосы, не оверлей.
     */
    data class Layout(
        val palette: Rect,
        val tabs: List<Rect>,
        val cells: List<Rect>,
        val canvas: Rect,
        val buttons: Map<String, Rect>,
    )

    /** Канонические имена кнопок — [tapButton] возвращает только их. */
    companion object {
        val BUTTON_NAMES: List<String> = listOf("play", "save", "back", "grid", "undo", "redo")

        private const val TOOLBAR_H = 48f
        private const val TABS_H = 50f
        private const val PALETTE_H = 66f

        // Размеры из CSS #editor2-toolbar / #editor2-tabs / #editor2-palette.
        private const val BTN_W = 44f
        private const val BTN_H = 40f
        private const val BTN_GAP = 6f
        private const val BTN_PAD = 8f
        private const val TAB_MIN_W = 28f
        private const val TAB_H = 42f
        private const val TAB_GAP = 4f
        private const val TAB_PAD = 6f
        private const val CELL_W = 56f
        private const val CELL_H = 52f
        private const val CELL_GAP = 6f
        private const val CELL_PAD = 6f

        /** Русские подписи из задания — алиасы канонических имён в [Layout.buttons]. */
        private val BUTTON_ALIASES: Map<String, String> = linkedMapOf(
            "играть" to "play",
            "сохранить" to "save",
            "назад" to "back",
            "сетка" to "grid",
            "отмена" to "undo",
            "повтор" to "redo",
        )
    }

    /** Пересчитать и запомнить раскладку. Вызывать при изменении размера экрана. */
    fun layout(w: Float, h: Float): Layout {
        screenW = max(0f, w)
        screenH = max(0f, h)
        val result = buildLayout(screenW, screenH)
        cached = result
        return result
    }

    private fun buildLayout(w: Float, h: Float): Layout {
        val canvasH = max(0f, h - TOOLBAR_H - TABS_H - PALETTE_H)
        val canvas = Rect(0f, TOOLBAR_H, w, canvasH)
        val tabsTop = TOOLBAR_H + canvasH
        val paletteTop = tabsTop + TABS_H

        // Кнопки toolbar: шесть штук слева направо, как в body.html.
        val buttons = LinkedHashMap<String, Rect>()
        BUTTON_NAMES.forEachIndexed { i, name ->
            buttons[name] = Rect(
                BTN_PAD + i * (BTN_W + BTN_GAP),
                (TOOLBAR_H - BTN_H) / 2f,
                BTN_W,
                BTN_H,
            )
        }
        BUTTON_ALIASES.forEach { (ru, en) -> buttons[ru] = buttons[en]!! }

        // Вкладки: делим доступную ширину поровну. На узком экране 9 вкладок
        // физически не влезают в 52 px каждую, поэтому сжимаем, но не ниже 28 px.
        val tabCount = EditorModel.CATALOG.size
        val tabW = max(
            TAB_MIN_W,
            (w - 2f * TAB_PAD - (tabCount - 1) * TAB_GAP) / tabCount,
        )
        val tabs = EditorModel.CATALOG.mapIndexed { i, _ ->
            Rect(
                TAB_PAD + i * (tabW + TAB_GAP),
                tabsTop + (TABS_H - TAB_H) / 2f,
                tabW,
                TAB_H,
            )
        }

        val palette = Rect(0f, paletteTop, w, PALETTE_H)
        val items = EditorModel.CATALOG.firstOrNull { it.key == tab }?.items ?: emptyList()
        val cells = items.mapIndexed { i, _ ->
            Rect(
                CELL_PAD + i * (CELL_W + CELL_GAP) - paletteScroll,
                paletteTop + (PALETTE_H - CELL_H) / 2f,
                CELL_W,
                CELL_H,
            )
        }

        return Layout(palette, tabs, cells, canvas, buttons)
    }

    private fun currentLayout(): Layout = cached ?: layout(screenW, screenH)

    /**
     * По какой ячейке палитры попали. Индекс ячейки совпадает с индексом
     * элемента в `EditorModel.CATALOG[tab].items`. Попадание также выбирает
     * инструмент через модель — отдельно `setSelected` вызывать не нужно.
     */
    fun tapPalette(x: Number, y: Number): EditorModel.PaletteItem? {
        val px = x.toFloat()
        val py = y.toFloat()
        val r = currentLayout()
        val idx = r.cells.indexOfFirst { it.contains(px, py) }
        if (idx < 0) return null
        val item = EditorModel.CATALOG.firstOrNull { it.key == tab }?.items?.getOrNull(idx)
            ?: return null
        session.setSelected(tab, item)
        return item
    }

    /**
     * Какая вкладка выбрана. Ключ берётся из CATALOG в том же порядке, в каком
     * построены [Layout.tabs]. При смене вкладки состояние модели обновляется
     * и прокрутка палитры сбрасывается — как при клике по табу в оригинале.
     */
    fun tapTab(x: Number, y: Number): String? {
        val px = x.toFloat()
        val py = y.toFloat()
        val r = currentLayout()
        val idx = r.tabs.indexOfFirst { it.contains(px, py) }
        if (idx < 0) return null
        val key = EditorModel.CATALOG[idx].key
        tab = key
        return key
    }

    /**
     * Имя кнопки под пальцем: play / save / back / grid / undo / redo.
     * Только возвращает имя — действие выполняет вызывающий код через модель
     * (`startEditor2Test`, `saveLevel`, `close`, `cycleGrid`, `undo`, `redo`).
     */
    fun tapButton(x: Number, y: Number): String? {
        val px = x.toFloat()
        val py = y.toFloat()
        val r = currentLayout()
        for (name in BUTTON_NAMES) {
            val rect = r.buttons[name] ?: continue
            if (rect.contains(px, py)) return name
        }
        return null
    }

    /**
     * Какой объект уровня под пальцем — индекс в `session.levelObjects`.
     * Прямоугольник объекта задан мировыми координатами x/y/w/h; перевод в
     * экран делает переданная функция (она учитывает camX/zoom из модели).
     * Идём с конца массива: последний объект считается верхним, как в
     * `e2FindHit` оригинала. Оба угла нормализуются, чтобы работал и выбор
     * координат с y вверх.
     */
    fun cellAt(
        x: Number,
        y: Number,
        worldToScreen: (Double, Double) -> Pair<Float, Float>,
    ): Int? {
        val px = x.toFloat()
        val py = y.toFloat()
        val objects = session.levelObjects
        for (i in objects.indices.reversed()) {
            val o = objects[i]
            val a = worldToScreen(o.x, o.y)
            val b = worldToScreen(o.x + o.w, o.y + o.h)
            val minX = minOf(a.first, b.first)
            val maxX = maxOf(a.first, b.first)
            val minY = minOf(a.second, b.second)
            val maxY = maxOf(a.second, b.second)
            if (px >= minX && px <= maxX && py >= minY && py <= maxY) return i
        }
        return null
    }
}
