package com.arsi.kubik

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Заготовка тестов ядра. Пока проверяет только то, что модуль собирается
 * и тестовая инфраструктура работает — на этом каркасе дальше появятся
 * золотые траектории физики (сверка порта с JS до 0.01 px).
 */
class CoreSmokeTest {

    @Test
    fun `модуль ядра доступен без Android`() {
        val cls = Class.forName("com.arsi.kubik.KubikGame")
        assertTrue(cls.name.endsWith("KubikGame"))
    }

    @Test
    fun `фиксированные шаги физики считаются как ожидалось`() {
        // 60 шагов в секунду: за 1 секунду ровно 60 шагов, остатка нет
        val steps = simulateSteps(deltaSeconds = 1.0 / 60.0, totalSeconds = 1.0)
        assertEquals(60, steps)
    }

    private fun simulateSteps(deltaSeconds: Double, totalSeconds: Double): Int {
        var t = 0.0
        var n = 0
        while (t + deltaSeconds <= totalSeconds + 1e-9) {
            t += deltaSeconds
            n++
        }
        return n
    }
}
