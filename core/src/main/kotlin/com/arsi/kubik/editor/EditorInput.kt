package com.arsi.kubik.editor

import kotlin.math.hypot

/**
 * Жесты редактора уровня — чистые функции над экранными координатами.
 *
 * Никакого Gdx, Android, DOM и таймеров: часы передаются в [down]/[up]/[checkLongPress]
 * параметром, поэтому тест детерминирован. Вся геометрия берётся из [EditorScreen],
 * все изменения уровня — из [EditorModel.Session]; здесь нет дублей place/undo/камеры.
 *
 * Порядок вызовов:
 *   1) `val input = EditorInput(screen, session)`;
 *   2) `input.down(x, y, nowMs)` — классификация цели (кнопка/вкладка/палитра/объект/поле);
 *   3) `input.move(x, y)` — перетаскивание объекта или панорама;
 *   4) `input.up(x, y, nowMs)` — завершение: тап, постановка, выделение или долгое нажатие;
 *   5) при желании `input.checkLongPress(nowMs)` в игровом цикле — как в оригинале.
 */
class EditorInput(
    val screen: EditorScreen,
    val session: EditorModel.Session,
) {
    /** Что оказалось под пальцем в момент нажатия. */
    enum class Target { NONE, BUTTON, TAB, PALETTE, OBJECT, PAN }

    companion object {
        /** e2OnDown/e2OnMove/e2OnUp: dist > 20 — драг, dist < 20 — тап. */
        const val MOVE_THRESHOLD_PX: Double = 20.0

        /** checkEditor2LongPress: палец не должен уйти дальше 12 px. */
        const val LONG_PRESS_CANCEL_PX: Double = 12.0

        /** due = now + 0.5 секунды AudioContext в оригинале, то есть 500 мс. */
        const val LONG_PRESS_MS: Long = 500L

        /** Пределы масштаба из pinch-ветки: Math.max(0.5, Math.min(3, ...)). */
        const val ZOOM_MIN: Double = 0.5
        const val ZOOM_MAX: Double = 3.0

        /** Пункты меню в порядке разметки #e2-context (body.html). */
        val LONG_PRESS_ACTIONS: List<String> = listOf(
            "Дублировать", "Удалить", "Свойства", "Применить", "Артефакт", "Закрыть",
        )
    }

    /** Идентификатор активного пальца; вызывающий код может выставить его перед [down]. */
    var pointerId: Int = 0

    /** Текущая цель жеста. */
    var target: Target = Target.NONE
        private set

    /** Индекс объекта под пальцем в `session.levelObjects`, либо -1. */
    var objectIndex: Int = -1
        private set

    /** Сработало ли долгое нажатие; в этом случае UI показывает [longPressMenu]. */
    var longPressMenuOpen: Boolean = false
        private set

    val isActive: Boolean get() = target != Target.NONE

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTimeMs = 0L
    private var moved = false
    private var longPressArmed = false
    private var longPressIndex = -1

    /** Перевод мира в экран для [EditorScreen.cellAt] — ровно screenFromWorld модели. */
    private val worldToScreen: (Double, Double) -> Pair<Float, Float> = { wx, wy ->
        val p = session.screenFromWorld(wx, wy)
        p.first.toFloat() to p.second.toFloat()
    }

    /** Расстояние от точки нажатия в экранных пикселях. */
    private fun distance(x: Float, y: Float): Double =
        hypot((x - downX).toDouble(), (y - downY).toDouble())

    /**
     * Начало жеста. Приоритет целей повторяет оригинал: кнопки, вкладки, палитра,
     * объект под пальцем, пустое место (панорама). Возвращает false, если редактор
     * закрыт и событие нас не касается.
     */
    fun down(x: Float, y: Float, timeMs: Long): Boolean {
        longPressMenuOpen = false
        longPressArmed = false
        longPressIndex = -1
        moved = false
        objectIndex = -1
        target = Target.NONE
        if (!screen.open) return false

        downX = x
        downY = y
        lastX = x
        lastY = y
        downTimeMs = timeMs

        // Геометрию не дублируем: берём свежую раскладку экрана.
        val layout = screen.layout(screen.screenW, screen.screenH)
        target = when {
            layout.buttons.values.any { it.contains(x, y) } -> Target.BUTTON
            layout.tabs.any { it.contains(x, y) } -> Target.TAB
            layout.cells.any { it.contains(x, y) } -> Target.PALETTE
            else -> {
                val hit = screen.cellAt(x, y, worldToScreen)
                if (hit == null) {
                    Target.PAN
                } else {
                    objectIndex = hit
                    Target.OBJECT
                }
            }
        }

        // В оригинале long-press ставится только в режиме панорамы (нет выбранного
        // инструмента) и только над объектом.
        if (target == Target.OBJECT && session.state.selected == null) {
            longPressArmed = true
            longPressIndex = objectIndex
        }
        return true
    }

    /**
     * Движение пальца. При выбранном инструменте объект не таскается — там панорама,
     * как в e2OnMove. Перетаскивание объекта идёт через applyProps модели, то есть
     * с её gridSnap и с записью в undo.
     */
    fun move(x: Float, y: Float) {
        if (!isActive) return
        val dist = distance(x, y)
        if (dist > MOVE_THRESHOLD_PX) moved = true
        if (longPressArmed && dist > LONG_PRESS_CANCEL_PX) longPressArmed = false

        when (target) {
            Target.OBJECT -> if (moved && session.state.selected == null && objectIndex >= 0) {
                val (wx, wy) = session.worldFromClient(x.toDouble(), y.toDouble())
                val (beat, _) = session.snap(wx, wy)
                val (groupId, layer) = objectProps(objectIndex)
                session.state.selectedIdx = objectIndex
                session.applyProps(beat, groupId, layer, layer)
            }
            Target.PAN -> if (moved && session.state.selected == null) {
                // Инкрементальный pan: d.x обновляется на каждом move в оригинале.
                val dx = (x - lastX).toDouble()
                session.setCameraX(session.state.camX - dx / session.state.zoom)
            }
            else -> Unit
        }
        lastX = x
        lastY = y
    }

    /**
     * Завершение жеста. Долгое нажатие имеет приоритет над тапом: если оно сработало,
     * открывается меню и остальные действия не выполняются (как в e2OnUp).
     */
    fun up(x: Float, y: Float, timeMs: Long) {
        if (!isActive) return
        val isTap = distance(x, y) < MOVE_THRESHOLD_PX

        if (checkLongPressInternal(timeMs)) {
            reset()
            return
        }

        when (target) {
            Target.BUTTON -> if (isTap) runButton(screen.tapButton(x, y))
            Target.TAB -> if (isTap) screen.tapTab(x, y)
            Target.PALETTE -> if (isTap) screen.tapPalette(x, y)
            Target.OBJECT, Target.PAN -> if (isTap) finishCanvasTap(x, y)
            Target.NONE -> Unit
        }
        reset()
    }

    /**
     * Проверка долгого нажатия из игрового цикла — аналог checkEditor2LongPress.
     * Возвращает true в момент срабатывания; меню кладётся в [longPressMenuOpen].
     */
    fun checkLongPress(timeMs: Long): Boolean = checkLongPressInternal(timeMs)

    /** Масштаб в границах оригинала: 0.5 .. 3.0. */
    fun zoom(delta: Float) {
        val next = session.state.zoom + delta.toDouble()
        session.setZoom(next.coerceIn(ZOOM_MIN, ZOOM_MAX))
    }

    /** Действия контекстного меню в том порядке, в каком они лежат в разметке. */
    fun longPressMenu(): List<String> = LONG_PRESS_ACTIONS

    // ---- Внутреннее ----

    private fun checkLongPressInternal(timeMs: Long): Boolean {
        if (!longPressArmed || longPressMenuOpen || moved) return false
        if (timeMs - downTimeMs < LONG_PRESS_MS) return false
        if (hypot((lastX - downX).toDouble(), (lastY - downY).toDouble()) > LONG_PRESS_CANCEL_PX) {
            longPressArmed = false
            return false
        }
        session.state.selectedIdx = longPressIndex
        longPressMenuOpen = true
        return true
    }

    /** Тап по полю: без инструмента выделяем объект, с инструментом ставим/стираем. */
    private fun finishCanvasTap(x: Float, y: Float) {
        val (wx, wy) = session.worldFromClient(x.toDouble(), y.toDouble())
        val tool = session.state.selected
        if (tool == null) {
            session.state.selectedIdx = session.findHit(wx, wy, EditorModel.E2_UNIT)
            return
        }
        val (beat, yWorld) = session.snap(wx, wy)
        if (tool.type == "erase") session.eraseAt(beat, yWorld)
        else session.place(tool, beat, yWorld)
        session.state.ghost = null
    }

    /** Кнопки тулбара: действие выполняет вызывающий код через модель. */
    private fun runButton(name: String?) {
        when (name) {
            "play" -> session.startEditor2Test(session.state.camX / EditorModel.PIXELS_PER_BEAT)
            "save" -> session.saveLevel()
            "back" -> session.close()
            "grid" -> session.cycleGrid()
            "undo" -> session.undo()
            "redo" -> session.redo()
        }
    }

    /** Группа и слой объекта нужны applyProps, чтобы не сбросить их при перетаскивании. */
    private fun objectProps(idx: Int): Pair<Double, Double> {
        val o = session.level.objectsOrNull()?.getOrNull(idx)
        fun num(key: String): Double = (o?.get(key) as? Number)?.toDouble() ?: 0.0
        return num("groupId") to num("layer")
    }

    private fun reset() {
        target = Target.NONE
        objectIndex = -1
        longPressArmed = false
        longPressIndex = -1
        moved = false
    }
}
