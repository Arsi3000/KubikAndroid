package com.arsi.kubik.game

import com.arsi.kubik.level.LevelMeta
import com.badlogic.gdx.Preferences

/**
 * Прогресс по уровням — порт `getLevelProgress` / `recordLevelResult` /
 * `isLevelUnlocked` из `12-levels.js:17-45`.
 *
 * В вебе хранилище — `localStorage` под ключом `gd_progress`, значение —
 * `{ levelId: { done, best, attempts } }`. Здесь то же самое, но через
 * `Preferences` libGDX: на Android это `SharedPreferences`, на десктопе — файл
 * в домашнем каталоге, поэтому прогресс одинаково работает и на телефоне, и на стенде.
 *
 * Три правила оригинала, которые легко «улучшить» и потерять смысл:
 *
 * 1. **`done` только поднимается.** Пройденный уровень не становится непройденным,
 *    даже если потом играть хуже. `cur.done || done`.
 * 2. **`best` берётся максимумом**, а не последним результатом: неудачный забег
 *    не стирает рекорд.
 * 3. **`attempts` тоже максимум.** Это накопительный счётчик попыток за всё время,
 *    он не сбрасывается при новом заходе на уровень.
 */
data class LevelProgress(
    val done: Boolean = false,
    val best: Int = 0,
    val attempts: Int = 0,
)

/** Правила без хранилища — то, что проверяется тестами. */
object ProgressRules {

    /** `recordLevelResult()`: слить старую запись с новым результатом забега. */
    fun record(cur: LevelProgress, done: Boolean, progress: Int, attempts: Int): LevelProgress = LevelProgress(
        done = cur.done || done,
        best = maxOf(cur.best, progress.coerceIn(0, 100)),
        attempts = maxOf(cur.attempts, attempts),
    )

    /**
     * `isLevelUnlocked()`: нулевой уровень открыт всегда, каждый следующий —
     * только после прохождения предыдущего. Неизвестный индекс считаем закрытым.
     */
    fun isUnlocked(index: Int, levels: List<LevelMeta>, all: Map<String, LevelProgress>): Boolean {
        if (index <= 0) return index == 0
        val prev = levels.getOrNull(index - 1) ?: return false
        return all[prev.id]?.done == true
    }
}

/** Хранилище прогресса. Отдельный интерфейс — чтобы тесты не трогали диск. */
interface ProgressStore {
    fun get(id: String): LevelProgress
    fun put(id: String, progress: LevelProgress)
}

/** Хранилище в памяти: тесты и отладочные прогоны. */
class MemoryProgressStore(initial: Map<String, LevelProgress> = emptyMap()) : ProgressStore {
    private val data = HashMap<String, LevelProgress>(initial)
    override fun get(id: String): LevelProgress = data[id] ?: LevelProgress()
    override fun put(id: String, progress: LevelProgress) { data[id] = progress }
    fun snapshot(): Map<String, LevelProgress> = HashMap(data)
}

/**
 * Хранилище в `Preferences`. Ключи плоские — `<id>.done`, `<id>.best`, `<id>.attempts`:
 * так битая запись одного уровня не ломает чтение остальных, тогда как в вебе
 * битый JSON стирал весь прогресс целиком (`catch (e) { return {} }`).
 * Это отличие в пользу игрока и записано в граблях.
 */
class PrefsProgressStore(private val prefs: Preferences) : ProgressStore {

    override fun get(id: String): LevelProgress = LevelProgress(
        done = prefs.getBoolean("$id.done", false),
        best = prefs.getInteger("$id.best", 0),
        attempts = prefs.getInteger("$id.attempts", 0),
    )

    override fun put(id: String, progress: LevelProgress) {
        prefs.putBoolean("$id.done", progress.done)
        prefs.putInteger("$id.best", progress.best)
        prefs.putInteger("$id.attempts", progress.attempts)
        prefs.flush()
    }
}

/**
 * Прогресс игры целиком: чтение, запись результата, разблокировка.
 * Тонкая обёртка, чтобы экран не знал про формат хранения.
 */
class Progress(val levels: List<LevelMeta>, private val store: ProgressStore) {

    fun of(index: Int): LevelProgress = store.get(levels.getOrElse(index) { levels[0] }.id)

    /** Записать итог забега. Возвращает запись после слияния. */
    fun record(index: Int, done: Boolean, progress: Int, attempts: Int): LevelProgress {
        val id = levels.getOrElse(index) { levels[0] }.id
        val merged = ProgressRules.record(store.get(id), done, progress, attempts)
        store.put(id, merged)
        return merged
    }

    fun isUnlocked(index: Int): Boolean {
        val all = levels.indices.associate { levels[it].id to of(it) }
        return ProgressRules.isUnlocked(index, levels, all)
    }

    /** Сколько уровней пройдено — для строки «пройдено 2 из 4». */
    fun doneCount(): Int = levels.indices.count { of(it).done }
}
