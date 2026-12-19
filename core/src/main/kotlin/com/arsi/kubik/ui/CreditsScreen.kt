package com.arsi.kubik.ui

import com.arsi.kubik.render.Hero3DModels

/**
 * Экран «Авторы»: чистая разметка строк и геометрия кнопки «Назад».
 *
 * Здесь НЕТ Gdx, Android и OpenGL — вызывающий сам рисует текст по этим данным.
 * Система координат совпадает с libGDX: (0, 0) — левый нижний угол,
 * ось Y направлена вверх, [Row.y] — baseline строки.
 *
 * Юридический смысл экрана: модель куба распространяется по CC-BY 4.0,
 * поэтому указание автора обязательно. Строки моделей не дублируются,
 * а берутся из [Hero3DModels.CREDITS] — один источник правды.
 *
 * Все вычисления идут в Double (как число в JS оригинала); наружу геометрия
 * отдаётся Float, потому что так устроены SkinSelect.Rect и libGDX.
 */
object CreditsScreen {

    /** Тип строки: отрисовщик выбирает по нему шрифт и цвет. */
    enum class Kind { TITLE, SECTION, CREDIT, LINK, HINT }

    /** Одна строка экрана. [align] привязывает [Row.x] по горизонтали. */
    data class Row(
        val text: String,
        val x: Float,
        val y: Float,
        val align: Align,
        val kind: Kind,
    )

    /** Отступ от края экрана — кратен 8. */
    private const val PAD: Double = 24.0

    /** Заголовок: верхняя строка под ним не ближе 56 от верха экрана. */
    private const val TITLE_TOP: Double = 56.0

    /** Шаг между обычными строками и перед разделом. */
    private const val LINE: Double = 24.0
    private const val SECTION_GAP: Double = 32.0

    /** Кнопка «Назад»: 160x48, левый нижний угол (24, 24). */
    private const val CLOSE_W: Double = 160.0
    private const val CLOSE_H: Double = 48.0
    private const val CLOSE_X: Double = 24.0
    private const val CLOSE_Y: Double = 24.0

    /** Запас вокруг кнопки, чтобы палец не промахивался по пикселю. */
    private const val DEFAULT_SLOP: Float = 16f

    /** Подсказка о выходе — внизу экрана. */
    private const val HINT_TEXT: String = "Тап по кнопке «Назад» — в меню"

    /**
     * Все строки в порядке сверху вниз.
     *
     * Порядок: заголовок, раздел 3D-модели и его строки из [Hero3DModels.CREDITS],
     * затем звук, движок, лицензии, подсказка. Для ссылок внутриCredit-строк
     * отдельный [Kind.LINK] не заводится: это цельная строка с адресом,
     * поэтому она помечена как [Kind.CREDIT] — лицензионный текст не рвётся.
     *
     * Если блок не влезает по высоте, лишние строки отбрасываются, а последней
     * становится подсказка «…и ещё N» с числом скрытых строк. Ни одна строка
     * не выходит за прямоугольник 0..w, 0..h.
     */
    fun rows(w: Float, h: Float): List<Row> {
        val width = w.toDouble()
        val height = h.toDouble()

        /** Черновик строки: отступ от верха экрана до baseline. */
        data class Draft(val top: Double, val text: String, val align: Align, val kind: Kind)

        val drafts = mutableListOf<Draft>()
        var top = TITLE_TOP
        drafts.add(Draft(top, "Авторы", Align.CENTER, Kind.TITLE))
        top += SECTION_GAP

        fun section(title: String) {
            drafts.add(Draft(top, title, Align.LEFT, Kind.SECTION))
            top += LINE
        }

        fun credit(text: String) {
            drafts.add(Draft(top, text, Align.LEFT, Kind.CREDIT))
            top += LINE
        }

        section("3D-модели")
        for (line in Hero3DModels.CREDITS) {
            credit(line)
        }

        // Перед разделом шаг 32 вместо обычных 24: section() само добавит 24.
        top += SECTION_GAP - LINE
        section("Звук")
        credit("Генератор звука: libGDX (CC0-совместимые эффекты проекта)")

        // Перед разделом шаг 32 вместо обычных 24.
        top += SECTION_GAP - LINE
        section("Движок")
        credit("libGDX — Apache License 2.0 — https://libgdx.com")

        // Перед разделом шаг 32 вместо обычных 24.
        top += SECTION_GAP - LINE
        section("Лицензии")
        credit("Модели Quaternius — CC0, атрибуция не требуется, но указана с благодарностью.")
        credit("Модель куба — Alex gt, CC-BY 4.0: указание автора обязательно.")

        // Подсказка о выходе всегда последняя, с обычным межстрочным шагом.
        val hint = Draft(top, HINT_TEXT, Align.CENTER, Kind.HINT)

        // Граница: baseline не ниже нижнего поля, чтобы текст не уходил за экран.
        val limit = height - PAD
        val kept = mutableListOf<Draft>()
        for (draft in drafts) {
            if (draft.top > limit) break
            kept.add(draft)
        }

        // Сколько строк не поместилось. Подсказка о выходе — не строка списка,
        // а его хвост: она добавляется, только если весь список влез. Раньше она
        // считалась в «скрытых», и на полном экране вместо неё появлялось
        // «…и ещё 1» — то есть лицензия показывалась целиком, а кнопка объяснения
        // так и не появлялась.
        val hidden = drafts.size - kept.size
        if (hidden > 0) {
            val more = Draft(
                top = if (kept.isEmpty()) limit else kept.last().top + LINE,
                text = "…и ещё $hidden",
                align = Align.CENTER,
                kind = Kind.HINT,
            )
            if (more.top <= limit) {
                kept.add(more)
            } else if (kept.isNotEmpty()) {
                // Заменяем последнюю строку на «…и ещё», чтобы число осталось честным.
                val last = kept.removeAt(kept.lastIndex)
                kept.add(
                    Draft(
                        top = last.top,
                        text = "…и ещё ${hidden + 1}",
                        align = Align.CENTER,
                        kind = Kind.HINT,
                    )
                )
            }
        } else if (hint.top <= limit) {
            kept.add(hint)
        }

        return kept.map { d ->
            val x = when (d.align) {
                Align.LEFT -> PAD
                Align.CENTER -> width / 2.0
                Align.RIGHT -> width - PAD
            }
            Row(
                text = d.text,
                x = x.toFloat(),
                y = (height - d.top).toFloat(),
                align = d.align,
                kind = d.kind,
            )
        }
    }

    /** Прямоугольник кнопки «Назад» в координатах экрана. */
    fun closeRect(w: Float, h: Float): SkinSelect.Rect = SkinSelect.Rect(
        CLOSE_X.toFloat(),
        CLOSE_Y.toFloat(),
        CLOSE_W.toFloat(),
        CLOSE_H.toFloat(),
    )

    /** Попадание по кнопке «Назад» с допуском для пальца. */
    fun isCloseTap(
        w: Float,
        h: Float,
        px: Float,
        py: Float,
        slop: Float = DEFAULT_SLOP,
    ): Boolean = closeRect(w, h).contains(px, py, slop)

}
