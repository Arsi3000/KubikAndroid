package com.arsi.kubik.ui

import com.arsi.kubik.render.Hero3DModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Экран «Авторы»: раскладка без Gdx и лицензионные строчки.
 *
 * Тесты написаны с помощью kotlin.test — это то, что реально подключено
 * в core/build.gradle.kts (JUnit 5 через kotlin-test-junit5). Зависимости
 * org.junit.Test здесь нет, поэтому импортировать её нельзя: сборка упадёт.
 */
class CreditsScreenTest {

    @Test
    fun `заголовок Авторы есть и стоит по центру`() {
        val w = 1280f
        val h = 720f
        val title = CreditsScreen.rows(w, h).first { it.kind == CreditsScreen.Kind.TITLE }
        assertEquals("Авторы", title.text)
        assertEquals(w / 2f, title.x)
        assertEquals(Align.CENTER, title.align)
    }

    @Test
    fun `все строки Hero3DModels CREDITS попали в разметку`() {
        val texts = CreditsScreen.rows(1280f, 720f).map { it.text }
        val cube = Hero3DModels.CREDITS.first { "Куб:" in it }
        val quaternius = Hero3DModels.CREDITS.first { "Quaternius" in it }
        assertTrue(texts.any { cube in it }, "в разметке нет строки про куба")
        assertTrue(texts.any { quaternius in it }, "в разметке нет строки про Quaternius")
        assertEquals(
            Hero3DModels.CREDITS.size,
            texts.count { text -> Hero3DModels.CREDITS.any { it in text } },
        )
    }

    @Test
    fun `лицензионное требование CC-BY не потеряно`() {
        val texts = CreditsScreen.rows(1280f, 720f).map { it.text }
        assertTrue(texts.any { "CC-BY" in it }, "нет ни одной строки с CC-BY")
        assertTrue(
            texts.any { "указание автора обязательно" in it },
            "нет явного указания про обязательность атрибуции",
        )
    }

    @Test
    fun `на экране 1280x720 все строки внутри границ`() {
        val w = 1280f
        val h = 720f
        val rows = CreditsScreen.rows(w, h)
        assertTrue(rows.isNotEmpty())
        for (row in rows) {
            assertTrue(row.x >= 0f && row.x <= w, "x вне границ: ${row.x}")
            assertTrue(row.y >= 0f && row.y <= h, "y вне границ: ${row.y}")
        }
    }

    @Test
    fun `на маленьком экране добавлена подсказка о скрытых строках`() {
        val rows = CreditsScreen.rows(480f, 320f)
        val last = rows.last()
        assertEquals(CreditsScreen.Kind.HINT, last.kind)
        assertTrue(last.text.startsWith("…и ещё"), "последняя строка: ${last.text}")
    }

    @Test
    fun `тап внутри кнопки Назад засчитан, выше на 100 пикселей — нет`() {
        val w = 1280f
        val h = 720f
        val rect = CreditsScreen.closeRect(w, h)
        assertEquals(160f, rect.width)
        assertEquals(48f, rect.height)
        assertTrue(CreditsScreen.isCloseTap(w, h, rect.x + rect.width / 2f, rect.y + rect.height / 2f))
        assertFalse(CreditsScreen.isCloseTap(w, h, rect.x + rect.width / 2f, rect.y + rect.height + 100f))
    }

    @Test
    fun `rows детерминирован — два вызова дают одинаковый список`() {
        val w = 480f
        val h = 320f
        val first = CreditsScreen.rows(w, h)
        val second = CreditsScreen.rows(w, h)
        assertEquals(first, second)
    }

    @Test
    fun `на узком экране строк не больше, чем влезает`() {
        val rows = CreditsScreen.rows(480f, 320f)
        // Плюс две строки на заголовок и подсказку о скрытых.
        assertTrue(rows.size <= 12, "слишком много строк: ${rows.size}")
        assertTrue(rows.all { it.y >= 0f && it.y <= 320f })
    }
}
