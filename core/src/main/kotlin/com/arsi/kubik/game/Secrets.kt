package com.arsi.kubik.game

/**
 * Механика секретов уровня — порт ветки `obj.type === 'secret'` без DOM/Gdx/звука.
 *
 * Источники (ссылки `файл:строка` ведут в `GD/gd-core/src/`):
 *  - `06-physics.js:473-481` — сбор: guard по UID, `collectedSecrets.add`,
 *    `secretsEl.textContent = size + '/' + total`, `relicCombo++`,
 *    `pulseLayer('lead', 4)`, `sfx('relic', relicCombo - 1)`,
 *    `explode(..., '#fbbf24', 18)`, `screenShake = max(..., 5)`;
 *  - `03-fx.js:1069,1072-1075` — `resetPlayer`: `collectedSecrets.clear()` и
 *    перерисовка HUD в `'0/' + total`;
 *  - `02-dom-state.js:294` — `const collectedSecrets = new Set()` (UID за забег);
 *  - `Score.kt:248-256,319-325` — `State.collectedSecretUids` и `Hud.secrets`.
 *
 * ЛОВУШКИ, сохранённые дословно:
 *  1. Сбор секрета инкрементирует `relicCombo`, но НЕ `coinsCollected`
 *     (06-physics.js:478; Score.kt:248-256 фиксирует то же).
 *  2. `total` считается по объектам уровня с `type === 'secret'`, а НЕ по
 *     размеру множества — повторный сбор знаменатель не меняет.
 *  3. Повторный сбор того же `uid` ничего не делает: ни счётчика, ни звука,
 *     ни эффекта, ни обновления HUD (`if (collectedSecrets.has(obj.uid)) continue`).
 *  4. `sfx('relic', relicCombo - 1)` — аргумент берётся ПОСЛЕ инкремента,
 *     то есть для первого секрета это `relic0` (score-reference.json S08:
 *     `{"name":"relic","arg":0}`).
 *  5. `explode(..., '#fbbf24', 18)` — жёстко 18 частиц и цвет `#fbbf24`.
 *     Формула `14 + relicCombo * 2` относится к ветке coin/relic
 *     (06-physics.js:462), к секрету НЕ применяется (06-physics.js:480).
 *  6. `reset()` не трогает `total` — уровень тот же, обнуляется только набор
 *     UID и HUD-строковое представление (03-fx.js:1069,1074).
 *
 * Чистая модель: никаких Gdx, GL, Android, DOM, таймеров и прямых вызовов
 * звука/частиц. Звук, эффект и «надо ли обновить HUD» возвращаются структурой
 * [CollectResult], чтобы вызывающий код сам решил, что с ними делать.
 */
class Secrets(
    /** `total` из 06-physics.js:476 — число объектов уровня с `type === 'secret'`. */
    private val totalSecrets: Int,
    /** Уже собранные UID за текущий забег (`collectedSecrets`, 02-dom-state.js:294). */
    private val collected: MutableSet<Long> = LinkedHashSet(),
    /** Текущий `relicCombo` до сборов этим экземпляром (06-physics.js:478). */
    private var comboStart: Int = 0,
) {

    /** `collectedSecrets.size` — число собранных секретов за забег. */
    val collectedCount: Int get() = collected.size

    /** `total` из 06-physics.js:476. */
    val total: Int get() = totalSecrets

    /** Что нужно сделать вызывающему коду после сбора. */
    data class CollectResult(
        /** `false`, если `uid` уже был в `collectedSecrets` (06-physics.js:474). */
        val isNew: Boolean,
        /** Имя звука. Для нового секрета — `relic`, иначе `null`. */
        val sfx: String?,
        /** Аргумент `music.sfx('relic', relicCombo - 1)`; -1 = звук не играет. */
        val sfxArg: Int = -1,
        /** Цвет `explode(..., '#fbbf24', ...)` (06-physics.js:480). */
        val effectColor: String? = null,
        /** `explode(..., 18)` — частиц 18, не `14 + combo * 2`. */
        val particleCount: Int = 0,
        /** `screenShake = Math.max(screenShake, 5)` (06-physics.js:481). */
        val shake: Double = 0.0,
        /** Слой и длительность `music.pulseLayer('lead', 4)` (06-physics.js:479). */
        val pulseLayer: String? = null,
        val pulseBeats: Int = 0,
        /** Новый `relicCombo` (инкремент только при новом сборе). */
        val relicCombo: Int,
        /** Нужно ли перерисовать HUD: только при новом сборе (06-physics.js:477). */
        val updateHud: Boolean,
    )

    /**
     * Порт `06-physics.js:473-481`.
     *
     * @param uid `obj.uid` собранного секрета
     * @param beat доля бита; в оригинале в ветке secret НЕ используется —
     *             параметр сохранён для единообразия API сбора предметов
     *             (ср. `ChipCoyote.checkCollisions(..., beat)`)
     */
    @Suppress("UNUSED_PARAMETER")
    fun collect(uid: Long, beat: Double): CollectResult {
        // 06-physics.js:474: `if (collectedSecrets.has(obj.uid)) continue;`
        // Ранний выход БЕЗ сайд-эффектов: счётчик, звук, эффект и HUD не трогаем.
        if (uid in collected) {
            return CollectResult(
                isNew = false,
                sfx = null,
                relicCombo = comboStart + collected.size,
                updateHud = false,
            )
        }

        // 06-physics.js:475: collectedSecrets.add(obj.uid)
        collected.add(uid)
        // 06-physics.js:478: relicCombo++ (ДО чтения аргумента для sfx).
        val combo = comboStart + collected.size
        // 06-physics.js:477: secretsEl.textContent = size + '/' + total.
        // Перерисовку HUD выполняет вызывающая сторона; здесь только флаг.
        return CollectResult(
            isNew = true,
            sfx = "relic",
            sfxArg = combo - 1,
            effectColor = "#fbbf24",
            particleCount = 18,
            shake = 5.0,
            pulseLayer = "lead",
            pulseBeats = 4,
            relicCombo = combo,
            updateHud = true,
        )
    }

    /**
     * Порт `resetPlayer()` (`03-fx.js:1069,1072-1075`): обнуляется ТОЛЬКО
     * `collectedSecrets` и HUD. `total` и уровень остаются теми же.
     *
     * В оригинале тут же обнуляются монеты, комбо и ритм — но это ответственность
     * `Score.resetPlayer`, данный класс их не хранит и не трогает.
     */
    fun reset() {
        collected.clear()
    }

    /** `secretsEl.textContent` (06-physics.js:477, 03-fx.js:1074): `'собрано/всего'`. */
    fun text(): String = "$collectedCount/$totalSecrets"

    /**
     * Доля собранных секретов 0..1 (`collectedSecrets.size / total`).
     *
     * В оригинале отдельной функции нет; используется для отчёта/прогресса.
     * При `total == 0` возвращает 0.0, чтобы не делить на ноль (пустой уровень).
     * Возвращает `1.0` ровно когда собраны все секреты.
     */
    fun progress(): Double =
        if (totalSecrets == 0) 0.0 else collectedCount.toDouble() / totalSecrets.toDouble()

    /** Снимок для отладки/сверки с эталоном: неизменяемое множество UID. */
    fun collectedUids(): Set<Long> = collected.toSet()
}
