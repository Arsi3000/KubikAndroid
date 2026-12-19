package com.arsi.kubik

import com.arsi.kubik.render.Hero3DModels
import com.arsi.kubik.ui.ModelShowcase
import com.arsi.kubik.ui.SkinSelect
import kotlin.math.abs
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Витрина 3D-моделей в главном меню: подписи, геометрия, вращение, смена
 * модели и прозрачность. Всё считается без Gdx, поэтому тесты запускаются на JVM.
 */
class ModelShowcaseTest {

    private companion object {
        const val EPS = 1e-9
        const val W = 1280f
        const val H = 720f
    }

    @Test
    fun `карточек столько же, сколько моделей в каталоге`() {
        assertEquals(Hero3DModels.ALL.size, ModelShowcase.slots(W, H).size)
    }

    @Test
    fun `подпись первой карточки начинается с названия и содержит автора`() {
        val slot = ModelShowcase.slots(W, H).first()
        val model = Hero3DModels.ALL.first()
        assertEquals(model.key, slot.key)
        assertEquals(model.title, slot.title)
        assertTrue(slot.caption.startsWith(model.title), "подпись должна начинаться с названия")
        assertTrue("Alex gt" in slot.caption, "в подписи должен быть автор из credit")
        assertEquals("Куб — Alex gt", slot.caption)
    }

    @Test
    fun `рамка на 1280x720 квадратная с отступом 24 справа и центром по вертикали`() {
        val rect = ModelShowcase.frameRect(W, H)
        assertEquals(340f, rect.width)
        assertEquals(340f, rect.height)
        assertEquals((W - 24f) - rect.width, rect.x)
        assertEquals(W - 24f, rect.x + rect.width)
        assertEquals(H / 2f, rect.y + rect.height / 2f)
    }

    @Test
    fun `на узком экране витрина не показывается и рамка нулевая`() {
        assertFalse(ModelShowcase.visible(480f))
        val rect = ModelShowcase.frameRect(480f, 320f)
        assertEquals(0f, rect.x)
        assertEquals(0f, rect.y)
        assertEquals(0f, rect.width)
        assertEquals(0f, rect.height)
        assertEquals(SkinSelect.Rect(0f, 0f, 0f, 0f), rect)
    }

    @Test
    fun `витрина видна на 1280 и скрыта на 700`() {
        assertTrue(ModelShowcase.visible(1280f))
        assertFalse(ModelShowcase.visible(700f))
    }

    @Test
    fun `размер модели равен 0 целых 52 сотых от стороны рамки`() {
        val side = ModelShowcase.frameRect(W, H).width
        assertEquals((0.52 * side.toDouble()).toFloat(), ModelShowcase.modelSize(W, H))
        assertEquals(176.8f, ModelShowcase.modelSize(W, H))
    }

    @Test
    fun `угол поворота делает оборот за шесть секунд`() {
        assertEquals(0.0, ModelShowcase.spin(0.0), EPS)
        assertEquals(PI / 2.0, ModelShowcase.spin(1.5), EPS)
        assertTrue(abs(ModelShowcase.spin(6.0)) < EPS, "оборот должен вернуть в ноль")
        assertEquals(0.0, ModelShowcase.spin(-1.0), EPS)
    }

    @Test
    fun `модель меняется каждые восемь секунд по кругу`() {
        val first = ModelShowcase.current(0.0)
        val second = ModelShowcase.current(9.0)
        assertFalse(first == null)
        assertFalse(second == null)
        assertEquals(Hero3DModels.ALL[0].key, first!!.key)
        assertEquals(Hero3DModels.ALL[1].key, second!!.key)

        val n = Hero3DModels.ALL.size
        val again = ModelShowcase.current(8.0 * n)
        assertFalse(again == null)
        assertEquals(Hero3DModels.ALL[0].key, again!!.key)
        assertEquals(Hero3DModels.ALL[0].key, ModelShowcase.current(-5.0)!!.key)
    }

    @Test
    fun `прозрачность линейно входит в начале и в конце слота`() {
        assertEquals(0.0, ModelShowcase.crossfade(0.0), EPS)
        assertEquals(0.5, ModelShowcase.crossfade(0.25), EPS)
        assertEquals(1.0, ModelShowcase.crossfade(1.0), EPS)
        assertEquals(0.8, ModelShowcase.crossfade(7.9), EPS)
        assertEquals(0.0, ModelShowcase.crossfade(-1.0), EPS)
    }

    @Test
    fun `плашка подписи той же ширины и лежит под рамкой`() {
        val frame = ModelShowcase.frameRect(W, H)
        val caption = ModelShowcase.captionRect(W, H)
        assertEquals(frame.width, caption.width)
        assertEquals(32f, caption.height)
        assertEquals((frame.y - 40f), caption.y)
        assertEquals(frame.x, caption.x)
    }
}
