package com.arsi.kubik

import com.arsi.kubik.game.GameState
import com.arsi.kubik.game.GameState.Phase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Машина состояний меню/паузы/смерти/финиша.
 *
 * Каждое правило взято из конкретного места веба — это и есть эталон:
 * * `attempts = 1` при загрузке уровня — `12-levels.js` `loadLevelById`;
 * * `attempts++` при «Начать» — `05-input.js` обработчик `startBtn`;
 * * `attempts++` при смерти, кроме тренировки и ячейки — `06-physics.js` `die`;
 * * пауза только живому — `04-loop.js` `togglePause`;
 * * звёзды `max(1, 5 - max(0, attempts-1))` — `02-dom-state.js` `showFinishOverlay`.
 */
class GameStateTest {

    @Test
    fun `новый уровень — попытки 1 и ожидание старта`() {
        val s = GameState()
        s.loadLevel()
        assertEquals(Phase.MENU, s.phase)
        assertEquals(1, s.attempts)
        assertFalse(s.isRunning)
    }

    @Test
    fun `первый старт поднимает попытку до 2 — как в оригинале`() {
        // loadLevelById ставит attempts = 1, а startBtn делает attempts++.
        // Это не наша выдумка: игрок в вебе видит именно «2» на первом забеге.
        val s = GameState()
        s.loadLevel()
        s.start(now = 10.0)
        assertEquals(Phase.PLAYING, s.phase)
        assertEquals(2, s.attempts)
        assertTrue(s.isRunning)
    }

    @Test
    fun `повторный старт из идущего забега ничего не меняет`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0)
        val a = s.attempts
        s.start(5.0)
        assertEquals(a, s.attempts, "в оригинале `if (isRunning) return`")
        assertEquals(Phase.PLAYING, s.phase)
    }

    @Test
    fun `смерть поднимает попытку и назначает респавн через 0_6 секунды`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0)          // attempts = 2
        s.die(now = 3.0)
        assertEquals(Phase.DEAD, s.phase)
        assertEquals(3, s.attempts)
        assertEquals(3.6, s.respawnAt, 1e-9)
        assertFalse(s.alive)
    }

    @Test
    fun `респавн не раньше срока, а после — снова игра`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0)
        s.die(3.0)
        assertFalse(s.processRespawn(3.59), "за 0,01 с до срока оживать нельзя")
        assertEquals(Phase.DEAD, s.phase)
        assertTrue(s.processRespawn(3.6))
        assertEquals(Phase.PLAYING, s.phase)
        assertEquals(0.0, s.respawnAt, 1e-9)
    }

    @Test
    fun `смерть при поглощении ячейкой не тратит попытку`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0)          // attempts = 2
        s.die(1.0, savedByCell = true)
        assertEquals(2, s.attempts, "#9: `if (!savedByCell) attempts++`")
        assertEquals(Phase.DEAD, s.phase)
    }

    @Test
    fun `в тренировке попытки не растут`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0, practice = true)
        s.die(1.0, practice = true)
        assertEquals(1, s.attempts, "в practiceMode смерти идут в deathsInPractice")
        // и респавн возвращает на чекпоинт, а не в начало
        s.processRespawn(1.6, practice = true, respawnBeat = 32.0)
        assertEquals(32.0, s.startBeat, 1e-9)
    }

    @Test
    fun `пауза и возврат на тот же бит — время паузы в прогресс не идёт`() {
        val s = GameState(bpm = 128.0)
        s.loadLevel(); s.start(0.0)
        s.pause(now = 1.875)                 // 1,875 с × 128/60 = 4 бита
        assertEquals(Phase.PAUSED, s.phase)
        assertEquals(1.875, s.pausedElapsed, 1e-9)
        s.resume(now = 100.0)                // пауза длиной 98 с не должна ничего ускорять
        assertEquals(Phase.PLAYING, s.phase)
        assertEquals(4.0, s.startBeat, 1e-9, "fromBeat = pausedElapsed * BPM / 60")
    }

    @Test
    fun `двойная пауза идемпотентна`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0)
        s.pause(1.0)
        val elapsed = s.pausedElapsed
        s.pause(5.0)                          // в оригинале `if (!isRunning || paused) return`
        assertEquals(elapsed, s.pausedElapsed, 1e-9)
        assertEquals(Phase.PAUSED, s.phase)
    }

    @Test
    fun `togglePause у мёртвого и в меню не срабатывает`() {
        val s = GameState()
        s.loadLevel()
        s.togglePause(1.0)                    // в меню
        assertEquals(Phase.MENU, s.phase)
        s.start(0.0); s.die(1.0)
        s.togglePause(1.2)                    // мёртв
        assertEquals(Phase.DEAD, s.phase, "`if (!player.alive ...) return`")
    }

    @Test
    fun `звёзды считаются от попыток как в оригинале`() {
        fun stars(total: Int): String {
            val s = GameState()
            s.loadLevel()                          // attempts = 1, как после загрузки уровня
            if (total >= 2) s.start(0.0)           // «Начать» делает 2
            while (s.attempts < total) {
                s.die(0.0)
                s.processRespawn(1.0)
            }
            s.finish()
            return s.starsText()
        }
        assertEquals("★★★★★", stars(1))
        assertEquals("★★★★☆", stars(2))
        assertEquals("★★★☆☆", stars(3))
        assertEquals("★★☆☆☆", stars(4))
        assertEquals("★☆☆☆☆", stars(5))
        assertEquals("★☆☆☆☆", stars(9), "ниже одной звезды не опускается")
    }

    @Test
    fun `финиш не отменяется смертью`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0); s.finish()
        val a = s.attempts
        s.die(2.0)
        assertEquals(Phase.FINISH, s.phase)
        assertEquals(a, s.attempts)
    }

    @Test
    fun `заново на финише поднимает попытку и запускает забег`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0); s.finish()   // attempts = 2
        s.finishRestart(now = 10.0)
        assertEquals(Phase.PLAYING, s.phase)
        assertEquals(3, s.attempts)
    }

    @Test
    fun `следующий уровень сбрасывает попытки, а последний перезапускает текущий`() {
        val s = GameState()
        s.loadLevel(); s.start(0.0); s.die(1.0); s.processRespawn(2.0); s.finish()
        assertTrue(s.finishNext(now = 5.0, hasNextLevel = true))
        assertEquals(Phase.MENU, s.phase)
        assertEquals(1, s.attempts)

        val t = GameState()
        t.loadLevel(); t.start(0.0); t.finish()   // attempts = 2
        assertFalse(t.finishNext(now = 5.0, hasNextLevel = false))
        assertEquals(Phase.PLAYING, t.phase)
        assertEquals(3, t.attempts, "на последнем уровне игра повышает сложность и рестартит")
    }

    @Test
    fun `прогресс уровня ограничен нулём и сотней`() {
        val s = GameState()
        assertEquals(0, s.progressPercent(-5.0, 64.0))
        assertEquals(50, s.progressPercent(32.0, 64.0))
        assertEquals(100, s.progressPercent(200.0, 64.0))
        assertEquals(0, s.progressPercent(10.0, 0.0))
    }
}
