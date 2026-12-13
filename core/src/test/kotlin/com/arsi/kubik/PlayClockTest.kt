package com.arsi.kubik

import com.arsi.kubik.audio.PlayClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * Часы забега на позиции трека.
 *
 * Шаги в тестах — по 1/60 с, как в настоящем кадре: на больших шагах часы
 * намеренно не верят позиции, и проверять на них нечего.
 */
class PlayClockTest {

    private val frame = 1.0 / 60.0

    @Test
    fun `время идёт по позиции трека`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        // трек играет ровно по кадрам, но чуть быстрее: 0,02 с на кадр вместо 0,0167
        var sum = c.advance(0.0, frame)      // первый кадр тоже входит в сумму
        repeat(10) {
            sum += c.advance(0.02 * (it + 1), frame)
        }
        // первый кадр задаёт точку отсчёта и идёт по dt, дальше — по позиции
        assertEquals(frame + 0.02 * 10, sum, 1e-9, "сумма шагов = пройденная позиция")
        assertEquals(frame + 0.02 * 10, c.elapsed, 1e-9)
    }

    @Test
    fun `оборот лупа не откатывает время назад`() {
        val c = PlayClock(loopSeconds = 52.5, maxStep = 1.0 / 30.0)
        c.advance(52.49, frame)              // почти конец лупа, первый кадр задаёт точку
        val d = c.advance(0.01, frame)       // завернулись
        assertEquals(1, c.laps)
        assertTrue(d > 0, "прирост положительный, шаг $d")
        assertEquals(52.5 - 52.49 + 0.01, d, 1e-9, "прирост = остаток лупа + новая позиция")
        assertTrue(c.elapsed > 0, "время не ушло в минус")
    }

    @Test
    fun `три оборота подряд считаются верно`() {
        val c = PlayClock(loopSeconds = 52.5, maxStep = 1.0 / 30.0)
        c.advance(52.4, frame)
        for (lap in 1..3) {
            c.advance(0.05, frame)           // завернулись
            assertEquals(lap, c.laps, "оборот $lap")
            c.advance(52.4, frame)           // прокрутили луп до конца
        }
        assertEquals(3, c.laps, "три оборота: каждый — переход 52,4 → 0,05")
    }

    @Test
    fun `без позиции трека идём по кадрам`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(null, 0.016)
        val d = c.advance(null, 0.02)
        assertEquals(0.02, d, 1e-9)
        assertEquals(0.036, c.elapsed, 1e-9)
    }

    @Test
    fun `откат позиции не телепортирует игрока`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(10.0, frame)
        val d = c.advance(7.0, frame)        // трек дёрнулся назад на 3 секунды
        assertEquals(frame, d, 1e-9, "шаг по кадру, а не -3 секунды")
        assertTrue(c.elapsed >= 0.0, "время не откатывается")
    }

    @Test
    fun `рывок после сворачивания отсекается`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(1.0, frame)
        val d = c.advance(41.0, frame)       // вернулись из свёрнутого приложения
        assertEquals(frame, d, 1e-9, "шаг не может быть 40 секунд")
        assertTrue(c.elapsed < 1.0, "игрок не перелетает пол-уровня")
        // и после этого часы продолжают работать нормально, а не отстают навсегда
        val d2 = c.advance(41.02, frame)
        assertEquals(0.02, d2, 1e-9, "часы догнали позицию на следующем кадре")
    }

    @Test
    fun `стоящая позиция трека не останавливает игру`() {
        // Так было на стенде: звукового устройства нет, позиция всё время 0,
        // и игрок стоял на месте — часы выдавали нулевой шаг.
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(0.0, frame)
        var moved = 0.0
        repeat(10) { moved += c.advance(0.0, frame) }   // позиция не двигается
        assertTrue(moved > 0.1, "игра должна идти по кадрам, прошло $moved")
        assertEquals(0.0, c.laps.toDouble(), 1e-9)
    }

    @Test
    fun `reset обнуляет время и обороты`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(0.0, frame); c.advance(52.6, frame); c.advance(0.15, frame)
        c.reset()
        assertEquals(0.0, c.elapsed, 1e-9)
        assertEquals(0, c.laps)
        // после сброса первый кадр снова задаёт точку отсчёта
        assertEquals(frame, c.advance(30.0, frame), 1e-9)
    }

    @Test
    fun `resync после паузы продолжает с нужного места`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(0.0, frame)
        c.advance(0.02, frame)
        // пауза: трек поставили на 10-ю секунду, забег продолжается с 4,0 с
        c.resync(10.0, 4.0)
        val d = c.advance(10.02, frame)
        assertEquals(0.02, d, 1e-9)
        assertEquals(4.02, c.elapsed, 1e-9)
    }

    @Test
    fun `бит считается как в оригинале`() {
        val c = PlayClock(maxStep = 1.0 / 30.0)
        c.advance(0.0, frame)
        // прокручиваем позицию трека ровно до 1,875 с = 4 бита при 128 BPM
        var t = 0.0
        while (t + 0.0125 < 1.875) { t += 0.0125; c.advance(t, frame) }
        c.advance(1.875, frame)
        // бит — линейная функция времени; проверяем саму формулу, а не попадание в кадр
        assertEquals(c.elapsed * 128.0 / 60.0, c.beat(128.0), 1e-9)
        assertTrue(abs(c.beat(128.0) - 4.0) < 0.05, "около 4 бит, вышло ${c.beat(128.0)}")
        assertEquals(c.beat(128.0) / 2.0, c.beat(64.0), 1e-9, "BPM вдвое меньше — битов вдвое меньше")
    }
}
