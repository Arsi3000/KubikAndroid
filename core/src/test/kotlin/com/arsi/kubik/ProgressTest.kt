package com.arsi.kubik

import com.arsi.kubik.game.LevelProgress
import com.arsi.kubik.game.MemoryProgressStore
import com.arsi.kubik.game.Progress
import com.arsi.kubik.game.ProgressRules
import com.arsi.kubik.level.LevelSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Прогресс и разблокировка — правила из `12-levels.js:17-45`. */
class ProgressTest {

    private val levels = LevelSet.LEVELS

    private fun store(vararg pairs: Pair<Int, LevelProgress>) =
        MemoryProgressStore(pairs.associate { levels[it.first].id to it.second })

    @Test
    fun `пустая запись по умолчанию`() {
        assertEquals(LevelProgress(false, 0, 0), MemoryProgressStore().get("dust"))
    }

    @Test
    fun `done не снимается повторным забегом`() {
        val cur = LevelProgress(done = true, best = 100, attempts = 4)
        val next = ProgressRules.record(cur, done = false, progress = 40, attempts = 5)
        assertTrue(next.done, "пройденный уровень остаётся пройденным")
        assertEquals(100, next.best, "худший результат не стирает рекорд")
        assertEquals(5, next.attempts, "счётчик попыток накопительный")
    }

    @Test
    fun `лучший результат берётся максимумом`() {
        val next = ProgressRules.record(LevelProgress(best = 40), done = false, progress = 87, attempts = 3)
        assertEquals(87, next.best)
        // после рекорда 87 слабый забег на 12 ничего не понижает
        assertEquals(87, ProgressRules.record(next, false, 12, 3).best)
    }

    @Test
    fun `попытки не уменьшаются`() {
        assertEquals(9, ProgressRules.record(LevelProgress(attempts = 9), false, 0, 2).attempts)
    }

    @Test
    fun `процент зажимается в 0 до 100`() {
        assertEquals(100, ProgressRules.record(LevelProgress(), false, 140, 1).best)
        assertEquals(0, ProgressRules.record(LevelProgress(), false, -5, 1).best)
    }

    @Test
    fun `первый уровень открыт, остальные закрыты`() {
        val p = Progress(levels, MemoryProgressStore())
        assertTrue(p.isUnlocked(0))
        assertFalse(p.isUnlocked(1))
        assertFalse(p.isUnlocked(3))
    }

    @Test
    fun `следующий открывается только после прохождения предыдущего`() {
        val p = Progress(levels, MemoryProgressStore())
        p.record(0, done = false, progress = 95, attempts = 3)
        assertFalse(p.isUnlocked(1), "95 процентов — ещё не пройдено")
        p.record(0, done = true, progress = 100, attempts = 3)
        assertTrue(p.isUnlocked(1))
        assertFalse(p.isUnlocked(2), "третий открывается только после второго")
    }

    @Test
    fun `прохождение растёт по цепочке`() {
        val p = Progress(levels, store(0 to LevelProgress(done = true), 1 to LevelProgress(done = true)))
        assertTrue(p.isUnlocked(2))
        assertEquals(2, p.doneCount())
    }

    @Test
    fun `неизвестный индекс закрыт`() {
        assertFalse(ProgressRules.isUnlocked(9, levels, emptyMap()))
        assertFalse(ProgressRules.isUnlocked(-1, levels, emptyMap()))
    }

    @Test
    fun `прогресс пишется и читается через хранилище`() {
        val store = MemoryProgressStore()
        val p = Progress(levels, store)
        p.record(2, done = true, progress = 100, attempts = 7)
        assertEquals(LevelProgress(true, 100, 7), store.get(levels[2].id))
        assertEquals(LevelProgress(true, 100, 7), p.of(2))
    }
}
