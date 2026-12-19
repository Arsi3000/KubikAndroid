package com.arsi.kubik

import com.arsi.kubik.render.Hero3DModels
import com.arsi.kubik.ui.Align
import com.arsi.kubik.ui.GalleryScreen
import com.arsi.kubik.ui.Hud
import com.arsi.kubik.ui.SkinSelect
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Экран «Галерея»: сетка карточек 3D-моделей без Gdx и OpenGL.
 *
 * Аннотации и assertions — из kotlin.test (в core подключён только
 * kotlin-test-junit5; org.junit.Test здесь отсутствует и не импортируется).
 */
class GalleryScreenTest {

    /** Состояние общее, поэтому каждый тест начинаем с первого ключа. */
    @BeforeTest
    fun resetSelection() {
        GalleryScreen.select(Hero3DModels.ALL.first().key)
    }

    @Test
    fun `карточек столько же сколько моделей в каталоге`() {
        val cards = GalleryScreen.layout(1280f, 720f)
        assertEquals(Hero3DModels.ALL.size, cards.size)
        assertEquals(Hero3DModels.ALL.map { it.key }, cards.map { it.key })
    }

    @Test
    fun `по умолчанию выбран cube и ровно одна карточка отмечена`() {
        assertEquals("cube", GalleryScreen.selected)
        val cards = GalleryScreen.layout(1280f, 720f)
        assertEquals(1, cards.count { it.selected })
        assertTrue(cards.first { it.key == "cube" }.selected)
    }

    @Test
    fun `select ship меняет выбор и отмечает ship а не cube`() {
        assertTrue(GalleryScreen.select("ship"))
        assertEquals("ship", GalleryScreen.selected)
        val cards = GalleryScreen.layout(1280f, 720f)
        assertTrue(cards.first { it.key == "ship" }.selected)
        assertFalse(cards.first { it.key == "cube" }.selected)
        assertEquals(1, cards.count { it.selected })
    }

    @Test
    fun `неизвестный ключ не меняет выбор`() {
        val before = GalleryScreen.selected
        assertFalse(GalleryScreen.select("нет-такого"))
        assertEquals(before, GalleryScreen.selected)
        assertEquals(1, GalleryScreen.layout(1280f, 720f).count { it.selected })
    }

    @Test
    fun `на экране 1280x720 карточки внутри экрана и не пересекаются`() {
        val cards = GalleryScreen.layout(1280f, 720f)
        assertTrue(cards.isNotEmpty())
        for (card in cards) {
            val r: SkinSelect.Rect = card.rect
            assertTrue(r.x >= 0f, "${card.key}: x")
            assertTrue(r.y >= 0f, "${card.key}: y")
            assertTrue(r.x + r.width <= 1280f, "${card.key}: right")
            assertTrue(r.y + r.height <= 720f, "${card.key}: top")
            assertTrue(r.width == r.height, "${card.key}: квадрат")
        }
        for (i in cards.indices) {
            for (j in i + 1 until cards.size) {
                assertFalse(overlap(cards[i].rect, cards[j].rect), "${cards[i].key} и ${cards[j].key} пересекаются")
            }
        }
    }

    @Test
    fun `на узком экране 480x320 карточки переносятся и не выходят за экран`() {
        val cards = GalleryScreen.layout(480f, 320f)
        val rows = cards.map { it.rect.y }.distinct().size
        assertTrue(rows > 1, "рядов должно быть больше одного")
        for (card in cards) {
            val r: SkinSelect.Rect = card.rect
            assertTrue(r.x >= 0f, "${card.key}: x")
            assertTrue(r.y >= 0f, "${card.key}: y")
            assertTrue(r.x + r.width <= 480f, "${card.key}: right")
            assertTrue(r.y + r.height <= 320f, "${card.key}: top")
        }
    }

    @Test
    fun `tap в центр карточки возвращает ключ а в пустое место null`() {
        val card = GalleryScreen.layout(1280f, 720f).first { it.key == "ship" }
        val r: SkinSelect.Rect = card.rect
        assertEquals("ship", GalleryScreen.tap(1280f, 720f, r.x + r.width / 2f, r.y + r.height / 2f))
        assertNull(GalleryScreen.tap(1280f, 720f, 2f, 300f))
    }

    @Test
    fun `selectedSlot для ship содержит Корабль в заголовке`() {
        assertTrue(GalleryScreen.select("ship"))
        val slot: GalleryScreen.Slot? = GalleryScreen.selectedSlot()
        assertNotNull(slot)
        // Локальная копия: не полагаемся на умное приведение nullable из другого source set.
        val local: GalleryScreen.Slot = slot as GalleryScreen.Slot
        assertTrue("Корабль" in local.title)
        assertTrue(local.credit.isNotBlank())
        assertTrue(local.url.startsWith("https://"))
    }

    @Test
    fun `title это Галерея по центру`() {
        val item = GalleryScreen.title(1280f, 720f)
        assertEquals("Галерея", item.text)
        assertEquals(Align.CENTER, item.align)
        assertEquals(640f, item.x)
        assertTrue(item.y in 72f..720f)
    }

    @Test
    fun `closeRect это 160x48 в левом нижнем углу с отступом 24`() {
        val r: SkinSelect.Rect = GalleryScreen.closeRect(1280f, 720f)
        assertEquals(24f, r.x)
        assertEquals(648f, r.y)
        assertEquals(160f, r.width)
        assertEquals(48f, r.height)
    }

    @Test
    fun `layout не зависит от тапа и выбор сохраняется`() {
        val before = GalleryScreen.layout(1280f, 720f).map { it.rect }
        GalleryScreen.tap(1280f, 720f, 2f, 300f)
        val after = GalleryScreen.layout(1280f, 720f).map { it.rect }
        assertEquals(before, after)
        assertFalse(GalleryScreen.select("нет-такого-снова"))
        assertNotNull(GalleryScreen.selectedSlot())
    }

    /** Пересечение двух прямоугольников с общей площадью больше нуля. */
    private fun overlap(a: SkinSelect.Rect, b: SkinSelect.Rect): Boolean {
        val dx = minOf(a.x + a.width, b.x + b.width) - maxOf(a.x, b.x)
        val dy = minOf(a.y + a.height, b.y + b.height) - maxOf(a.y, b.y)
        return dx > 0f && dy > 0f
    }
}
