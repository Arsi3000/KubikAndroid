package com.arsi.kubik

import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.render.Hero3DModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Каталог 3D-героев: раскладка по режимам и честные авторы/лицензии.
 */
class Hero3DModelsTest {

    @Test
    fun `куб в режиме CUBE и указывает на hero_cube`() {
        val cube = Hero3DModels.forMode(PlayerMode.CUBE)
        assertNotNull(cube)
        assertEquals("models/hero_cube.kmesh", cube.file)
        assertEquals("cube", cube.key)
    }

    @Test
    fun `у режимов без модели возвращается null`() {
        assertNull(Hero3DModels.forMode(PlayerMode.UFO))
        assertNull(Hero3DModels.forMode(PlayerMode.ROBOT))
        assertNull(Hero3DModels.forMode(PlayerMode.WAVE))
        assertNull(Hero3DModels.forMode(PlayerMode.SWING))
        // сферы в наборе нет — честно возвращаем null
        assertNull(Hero3DModels.forMode(PlayerMode.BALL))
    }

    @Test
    fun `ship и spider привязаны к своим режимам`() {
        assertEquals("ship", Hero3DModels.forMode(PlayerMode.SHIP)?.key)
        assertEquals("spider", Hero3DModels.forMode(PlayerMode.SPIDER)?.key)
    }

    @Test
    fun `у всех моделей непустые credit и url и положительный размер`() {
        assertTrue(Hero3DModels.ALL.isNotEmpty())
        for (model in Hero3DModels.ALL) {
            assertTrue(model.credit.isNotBlank(), "${model.key}: пустой credit")
            assertTrue(model.url.isNotBlank(), "${model.key}: пустой url")
            assertTrue(model.size > 0f, "${model.key}: size должен быть > 0")
        }
    }

    @Test
    fun `размеры и подъём соответствуют раскладке`() {
        assertEquals(44f, Hero3DModels.forMode(PlayerMode.CUBE)?.size)
        assertEquals(44f, Hero3DModels.byKey("bunny")?.size)
        assertEquals(44f, Hero3DModels.forMode(PlayerMode.SPIDER)?.size)
        val ship = Hero3DModels.forMode(PlayerMode.SHIP)
        assertNotNull(ship)
        assertEquals(52f, ship.size)
        assertEquals(2f, ship.liftY)
        assertEquals(0f, Hero3DModels.forMode(PlayerMode.CUBE)?.liftY)
        assertEquals(0f, Hero3DModels.forMode(PlayerMode.SPIDER)?.liftY)
        assertEquals(0f, Hero3DModels.byKey("bunny")?.liftY)
    }

    @Test
    fun `неизвестный ключ возвращает null`() {
        assertNull(Hero3DModels.byKey("нет такой"))
    }

    @Test
    fun `CC-BY указан ровно у одной записи — у куба`() {
        val ccBy = Hero3DModels.CREDITS.filter { "CC-BY" in it }
        assertEquals(1, ccBy.size)
        assertTrue("CC-BY" in Hero3DModels.CREDITS.first { "Куб" in it })
    }

    @Test
    fun `describe содержит все четыре ключа`() {
        val description = Hero3DModels.describe()
        for (key in listOf("cube", "bunny", "spider", "ship")) {
            assertTrue(key in description, "в describe нет ключа $key")
        }
    }

    @Test
    fun `CREDITS по количеству совпадает со всеми моделями`() {
        assertEquals(Hero3DModels.ALL.size, Hero3DModels.CREDITS.size)
    }
}
