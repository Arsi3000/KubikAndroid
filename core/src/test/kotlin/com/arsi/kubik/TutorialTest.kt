package com.arsi.kubik

import com.arsi.kubik.game.Tutorial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Обучение новичка. Ожидания взяты из эталона агента
 * (`tools/tutorial/tutorial-reference.json`, 40 сценариев против живого JS).
 */
class TutorialTest {

    private val zone = 16.0 * 200.0        // 3200 px — граница «начала уровня»

    @Test
    fun `подсказка появляется на второй смерти в начале уровня`() {
        val t = Tutorial()
        t.onDeath(100.0)
        assertFalse(t.shown, "одной смерти мало")
        t.onDeath(200.0)
        assertTrue(t.shown)
        assertEquals(Tutorial.HINT_JUMP, t.hint)
        assertEquals(2, t.deaths)
    }

    @Test
    fun `смерти в середине уровня не учат`() {
        val t = Tutorial()
        repeat(10) { t.onDeath(zone + 500.0) }
        assertFalse(t.shown)
        assertEquals(0, t.deaths, "счётчик не растёт вне зоны обучения")
    }

    @Test
    fun `граница зоны строгая`() {
        val t = Tutorial()
        t.onDeath(zone - 1.0); t.onDeath(zone - 1.0)
        assertTrue(t.shown, "чуть ближе 16 бит — ещё зона обучения")

        val u = Tutorial()
        u.onDeath(zone); u.onDeath(zone)
        assertFalse(u.shown, "ровно на границе уже не считаем: x < 16*pixelsPerBeat")
    }

    @Test
    fun `прыжок скрывает подсказку, но не сбрасывает счётчик`() {
        // Это самое важное правило эталона: после прыжка счётчик остаётся,
        // и следующая смерть снова покажет подсказку — без ещё одной смерти.
        val t = Tutorial()
        t.onDeath(10.0); t.onDeath(20.0)
        assertTrue(t.shown)
        t.onJump()
        assertFalse(t.shown)
        assertNull(t.hint)
        assertEquals(2, t.deaths, "счётчик сохранился")
        t.onDeath(30.0)
        assertTrue(t.shown, "следующая смерть снова показывает подсказку")
    }

    @Test
    fun `пока подсказка на экране, повторно она не включается`() {
        val t = Tutorial()
        repeat(5) { t.onDeath(10.0) }
        assertEquals(5, t.deaths)
        assertTrue(t.shown)
        // счётчик растёт, но текст один и тот же — мигания нет
        assertEquals(Tutorial.HINT_JUMP, t.hint)
    }

    @Test
    fun `новый забег сбрасывает всё`() {
        val t = Tutorial()
        t.onDeath(10.0); t.onDeath(20.0)
        t.resetOnNewRun()
        assertEquals(0, t.deaths)
        assertFalse(t.shown)
        t.onDeath(10.0)
        assertFalse(t.shown, "после сброса нужны снова две смерти")
        t.onDeath(10.0)
        assertTrue(t.shown)
    }

    @Test
    fun `в тренировке подсказка не показывается`() {
        val t = Tutorial()
        repeat(5) { t.onDeath(10.0, practice = true) }
        assertFalse(t.shown)
        assertEquals(0, t.deaths)
    }
}
