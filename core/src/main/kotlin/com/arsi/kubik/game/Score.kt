package com.arsi.kubik.game

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/**
 * Система очков, комбо и сложности — порт трёх JS-модулей без DOM, Gdx и Android.
 *
 * Источники (ссылки `файл:строка` ведут в `GD/gd-core/src/`):
 *   `02-dom-state.js` — счётчики, ритм, множитель, HUD, звёзды, справочники;
 *   `03-fx.js`        — `analyzeDifficulty`;
 *   `06-physics.js`   — сбор предметов и `die`;
 *   `12-levels.js`    — прогресс уровня.
 *
 * Важное противоречие терминов: в порте НЕТ одного числа «счёт». Есть набор
 * независимых счётчиков: `coinsCollected`, `relicCombo`, `rhythmScore`,
 * `rhythmCombo`, `collectedSecrets`, `attempts`. Они считаются по разным правилам
 * и сбрасываются в разных местах — это главная ловушка порта.
 *
 * Все счётчики — Double: эталон снимался из JS, где числа double, и дробные
 * значения (`beat = 4.5`, `speed = 426.666…`) должны совпадать без потери точности.
 * Целые HUD-строки получаются через `Long`, как JS `String(целое)` без `.0`.
 */
object Score {

    // --------------------------------------------------------------- константы

    /** `CONFIG.BPM` (`02-dom-state.js:142`). */
    const val BPM: Double = 128.0

    /** `CONFIG.pixelsPerBeat` (`02-dom-state.js:142`). */
    const val PIXELS_PER_BEAT: Double = 200.0

    /** `CONFIG.blockUnit` (`02-dom-state.js:146`). */
    const val BLOCK_UNIT: Double = 44.0

    /** `CONFIG.groundHeight` (`02-dom-state.js:144`). */
    const val GROUND_HEIGHT: Double = 100.0

    /** `CONFIG.playerSize` (`02-dom-state.js:144`). */
    const val PLAYER_SIZE: Double = 44.0

    /** `CONFIG.worldBlocksHigh` (`02-dom-state.js:145`). */
    const val WORLD_BLOCKS_HIGH: Double = 14.0

    /** Шаг анализа сложности `step = 512` (`03-fx.js:104`), ~1 такт. */
    const val DIFFICULTY_STEP: Double = 512.0

    /** Порог PERFECT — 0.06 бита (`02-dom-state.js:319`). */
    const val PERFECT_WINDOW: Double = 0.06

    /** Порог GOOD — 0.12 бита (`02-dom-state.js:320`). */
    const val GOOD_WINDOW: Double = 0.12

    /** Ключ localStorage прогресса `gd_progress` (`12-levels.js:8`). */
    const val GD_PROGRESS_KEY: String = "gd_progress"

    // ------------------------------------------------------------ справочники

    data class Difficulty(val key: String, val name: String, val stars: Double)

    /** `DIFFICULTY_SCALE` (`02-dom-state.js:224-235`) — 10 записей, демоны дают 10. */
    val DIFFICULTY_SCALE: List<Difficulty> = listOf(
        Difficulty("easy", "Easy", 1.0),
        Difficulty("normal", "Normal", 2.0),
        /** ЛОВУШКА: `hard` — 3 звезды, `insane` — 5; 10 — только демоны. */
        Difficulty("hard", "Hard", 3.0),
        Difficulty("harder", "Harder", 4.0),
        Difficulty("insane", "Insane", 5.0),
        Difficulty("easy_demon", "Easy Demon", 10.0),
        Difficulty("medium_demon", "Medium Demon", 10.0),
        Difficulty("hard_demon", "Hard Demon", 10.0),
        Difficulty("insane_demon", "Insane Demon", 10.0),
        Difficulty("extreme_demon", "Extreme Demon", 10.0),
    )

    /**
     * `difficultyInfo(key)` (`02-dom-state.js:236-238`): точное совпадение,
     * иначе ПЕРВЫЙ элемент (`easy`), а не «ближайший».
     */
    fun difficultyInfo(key: String?): Difficulty =
        DIFFICULTY_SCALE.firstOrNull { it.key == key } ?: DIFFICULTY_SCALE.first()

    data class Artifact(val id: Double, val name: String, val icon: String, val color: String)

    /** `ARTIFACTS` (`02-dom-state.js:240-249`). */
    val ARTIFACTS: List<Artifact> = listOf(
        Artifact(1.0, "AWP", "A", "#00ff00"),
        Artifact(2.0, "AK-47", "K", "#ff6600"),
        Artifact(3.0, "Шлем 3 ур.", "H", "#00ffff"),
        Artifact(4.0, "Аптечка", "+", "#ff0000"),
        Artifact(5.0, "Бронежилет", "B", "#0066ff"),
        Artifact(6.0, "Дымовая", "D", "#aaaaaa"),
        Artifact(7.0, "Сковорода", "P", "#ffcc00"),
        /** ЛОВУШКА: `icon='↑'` (`02-dom-state.js:248`) — стрелка, не «up». */
        Artifact(8.0, "Парашют", "↑", "#ff00ff"),
    )

    data class Relic(val key: String, val name: String, val ico: String, val color: String)

    /** `RELICS` (`02-dom-state.js:214-221`) — полная шестёрка, не пять. */
    val RELICS: List<Relic> = listOf(
        Relic("chip", "ЧИП", "i-chip", "#22d3ee"),
        Relic("key", "КЛЮЧ", "i-key", "#a78bfa"),
        Relic("core", "ЯДРО", "i-star", "#f472b6"),
        Relic("cell", "ЯЧЕЙКА", "i-bolt", "#4ade80"),
        Relic("sign", "СИГНАТУРА", "i-flag", "#fbbf24"),
        Relic("clover", "КЛЕВЕР", "i-star", "#34d399"),
    )

    /**
     * `artifactInfo(id)` (`02-dom-state.js:250-253`). JS `Number(id) || 1`:
     * 0 и NaN превращаются в 1; двойное модулирование спасает отрицательные.
     */
    fun artifactInfo(id: Double?): Artifact {
        val base = if (id == null || id == 0.0 || id.isNaN()) 1.0 else id
        val n = (base - 1.0) % ARTIFACTS.size.toDouble()
        val len = ARTIFACTS.size.toDouble()
        return ARTIFACTS[((n + len) % len).toInt()]
    }

    /**
     * `objectArtifact(obj)` (`02-dom-state.js:254-256`): сначала `artId`, иначе
     * `((id || 1) - 1) % 8 + 1`. Обратите внимание на `+1` ПОСЛЕ модуля —
     * это не то же самое, что `artifactInfo(id)`.
     */
    fun objectArtifact(artId: Double?, id: Double?): Artifact {
        val idx = if (artId != null && artId != 0.0 && !artId.isNaN()) artId
                  else (((id ?: 0.0).let { if (it == 0.0 || it.isNaN()) 1.0 else it } - 1.0)
                      % ARTIFACTS.size.toDouble() + 1.0)
        return artifactInfo(idx)
    }

    /** `relicInfo(r)` (`02-dom-state.js:257-259`): индекс по модулю 6. */
    fun relicInfo(r: Double?): Relic {
        val len = RELICS.size.toDouble()
        val v = if (r == null || r == 0.0 || r.isNaN()) 0.0 else r
        return RELICS[(((v % len) + len) % len).toInt()]
    }

    // ----------------------------------------------------------------- счётчики

    /**
     * Полное состояние системы очков. В вебе это разрозненные `let` в трёх файлах;
     * здесь один неизменяемый снимок, чтобы тест сравнивал поля напрямую.
     * Все счётчики — Double, включая целые по смыслу (`coins`, `attempts`).
     */
    data class State(
        val coinsCollected: Double = 0.0,
        val relicCombo: Double = 0.0,
        val collectedSecrets: Double = 0.0,
        val rhythmCombo: Double = 0.0,
        val rhythmScore: Double = 0.0,
        /** `lastScoredBeat`; -1 = «ещё ни одного попадания». */
        val lastScoredBeat: Double = -1.0,
        val attempts: Double = 0.0,
        val collectedCoinUids: Set<Long> = emptySet(),
        val collectedSecretUids: Set<Long> = emptySet(),
        val coreCharges: Double = 0.0,
        val cellCharges: Double = 0.0,
        /** HUD-строки обновляются разными операциями; пустая строка = ещё не обновлялась. */
        val relicHudTouched: Boolean = false,
        val coinsHudTouched: Boolean = false,
        val secretsHudTouched: Boolean = false,
        /** `isRunning` в оригинале: die() останавливает забег (06-physics.js:535). */
        val runStopped: Boolean = false,
    )

    /** `rhythmMultiplier()` (`02-dom-state.js:301-303`): 5/3/2/1. */
    fun rhythmMultiplier(combo: Double): Double = when {
        combo >= 12.0 -> 5.0
        combo >= 8.0 -> 3.0
        combo >= 4.0 -> 2.0
        else -> 1.0
    }

    /** То, что `flashRhythm()` показывает игроку. */
    enum class RhythmHit { PERFECT, GOOD, MISS, SKIPPED }

    data class RhythmResult(val state: State, val hit: RhythmHit)

    /**
     * `scoreRhythm()` (`02-dom-state.js:312-323`). Порядок дословный: guard,
     * `Math.round`, debounce, запись `lastScoredBeat`, расчёт ошибки.
     *
     * ЛОВУШКА: `lastScoredBeat` обновляется ДО проверки ошибки, поэтому MISS
     * тоже «съедает» бит — повторный тап в тот же бит не даст очков (S15/S24).
     */
    fun scoreRhythm(state: State, beat: Double, isRunning: Boolean, isPlaying: Boolean): RhythmResult {
        // 06-physics.js:535 — die() выставляет isRunning=false; в оригинале scoreRhythm
        // после этого ничего не начисляет (S24). Флаг живёт в State, когда вызывающий
        // код не синхронизирует свой isRunning.
        if (!isRunning || !isPlaying || state.runStopped)
            return RhythmResult(state, RhythmHit.SKIPPED)
        // JS Math.round(x) = floor(x + 0.5): .5 округляется вверх и для отрицательных.
        val whole = Math.floor(beat + 0.5)
        if (whole == state.lastScoredBeat) return RhythmResult(state, RhythmHit.SKIPPED)
        val next = state.copy(lastScoredBeat = whole)
        val err = abs(beat - whole)
        return when {
            err <= PERFECT_WINDOW -> RhythmResult(
                next.copy(rhythmCombo = next.rhythmCombo + 1.0, rhythmScore = next.rhythmScore + 2.0),
                RhythmHit.PERFECT,
            )
            // 02-dom-state.js:320 — GOOD: `err <= 0.12`. Значение 4.12 даёт MISS
            // не из-за порога, а из-за float: |4.12-4| = 0.1200000000000001.
            err <= GOOD_WINDOW -> RhythmResult(
                next.copy(rhythmCombo = next.rhythmCombo + 1.0, rhythmScore = next.rhythmScore + 1.0),
                RhythmHit.GOOD,
            )
            else -> RhythmResult(next.copy(rhythmCombo = 0.0), RhythmHit.MISS)
        }
    }

    /** `resetRhythm()` (`02-dom-state.js:311`): только ритм, монеты не трогает. */
    fun resetRhythm(state: State): State = state.copy(
        rhythmCombo = 0.0, rhythmScore = 0.0, lastScoredBeat = -1.0,
    )

    /**
     * Сбор `coin`/`relic` (`06-physics.js:442-467`). UID защищает от дубля.
     * Реликвия дополнительно даёт заряд баффа по ключу из `relicInfo`.
     *
     * ЛОВУШКА: `relicCombo` растёт на КАЖДОМ сборе, включая монеты и секреты,
     * но НЕ растёт от ритма. Смерть его тоже не обнуляет (S36).
     */
    fun collectCoinOrRelic(state: State, uid: Long, isRelic: Boolean, relicIndex: Double): State {
        if (uid in state.collectedCoinUids) return state
        val info = relicInfo(relicIndex)
        return state.copy(
            coinsCollected = state.coinsCollected + 1.0,
            relicCombo = state.relicCombo + 1.0,
            collectedCoinUids = state.collectedCoinUids + uid,
            coreCharges = state.coreCharges + if (isRelic && info.key == "core") 1.0 else 0.0,
            cellCharges = state.cellCharges + if (isRelic && info.key == "cell") 1.0 else 0.0,
            // 06-physics.js:446-448 — сбор монеты/реликвии обновляет relic и coins HUD,
            // но НЕ трогает secrets (06-physics.js:477 и 03-fx.js:1027 обновляют его отдельно).
            relicHudTouched = true,
            coinsHudTouched = true,
        )
    }

    /**
     * Сбор `secret` (`06-physics.js:474-481`): `relicCombo++`, но
     * `coinsCollected` НЕ меняется — частая ошибка порта.
     */
    fun collectSecret(state: State, uid: Long): State {
        if (uid in state.collectedSecretUids) return state
        return state.copy(
            collectedSecrets = state.collectedSecrets + 1.0,
            relicCombo = state.relicCombo + 1.0,
            collectedSecretUids = state.collectedSecretUids + uid,
            // 06-physics.js:477-478 — секрет обновляет relic и secrets HUD, НЕ coins.
            relicHudTouched = true,
            secretsHudTouched = true,
        )
    }

    /** `die()` (`06-physics.js:519-571`). */
    data class DeathResult(
        val state: State,
        /** Смерть поглощена ядром: игрок жив, ритм и монеты не тронуты. */
        val absorbedByCore: Boolean,
        /** `savedByCell` — попытка сохранена. */
        val savedByCell: Boolean,
    )

    /**
     * Порядок проверок — часть правил:
     * 1) core поглощает (забег жив, ритм НЕ сбрасывается);
     * 2) иначе `resetRhythm()`;
     * 3) cell тратится;
     * 4) `attempts++` кроме practice/cell.
     *
     * ЛОВУШКА: НЕТ guard на `isRunning`. Смерть при `isRunning=false` всё равно
     * считает попытку и сбрасывает ритм — эталон S25 даёт `attempts: 1`.
     */
    fun die(state: State, practice: Boolean = false): DeathResult {
        // core проверяется РАНЬШЕ cell; при обоих баффах тратится только core.
        if (state.coreCharges > 0.0) {
            return DeathResult(state.copy(coreCharges = state.coreCharges - 1.0), true, false)
        }
        val afterRhythm = resetRhythm(state)
        val saved = state.cellCharges > 0.0
        val afterCell = if (saved) afterRhythm.copy(cellCharges = state.cellCharges - 1.0) else afterRhythm
        val add = if (!practice && !saved) 1.0 else 0.0
        return DeathResult(
            afterCell.copy(attempts = afterCell.attempts + add, runStopped = true), false, saved,
        )
    }

    /**
     * `resetPlayer()` (`03-fx.js:985-1041`): монеты, комбо, секреты и ритм → 0,
     * но `attempts` НЕ обнуляется — `let attempts = 0` в `03-fx.js:296` здесь
     * не встречается. Эталон S34: после reset attempts остаётся 1.
     */
    fun resetPlayer(state: State): State = state.copy(
        coinsCollected = 0.0,
        relicCombo = 0.0,
        collectedSecrets = 0.0,
        collectedCoinUids = emptySet(),
        collectedSecretUids = emptySet(),
        rhythmCombo = 0.0,
        rhythmScore = 0.0,
        lastScoredBeat = -1.0,
        // 03-fx.js:1016-1029 — resetPlayer обновляет все три HUD-строки.
        relicHudTouched = true,
        coinsHudTouched = true,
        secretsHudTouched = true,
    )

    // ---------------------------------------------------------------------- HUD

    /**
     * HUD-строки эталона: `relic-combo`, `coins`, `secrets`. Пустая строка =
     * элемент ещё не обновлялся. `String(целое Double)` в JS даёт вид без `.0`.
     */
    data class Hud(val relic: String, val coins: String, val secrets: String)

    fun hud(state: State, totalSecrets: Double): Hud = Hud(
        relic = if (state.relicHudTouched) intString(state.relicCombo) else "",
        coins = if (state.coinsHudTouched) intString(state.coinsCollected) else "",
        secrets = if (state.secretsHudTouched)
            "${intString(state.collectedSecrets)}/${intString(totalSecrets)}" else "",
    )

    private fun intString(v: Double): String = v.toLong().toString()

    /**
     * `showFinishOverlay()` (`02-dom-state.js:420-427`):
     * `stars = max(1, 5 - max(0, attempts - 1))`, строка из `★` и `☆`.
     */
    fun finishStars(attempts: Double): String {
        val stars = max(1.0, 5.0 - max(0.0, attempts - 1.0)).toInt()
        return "★".repeat(stars) + "☆".repeat(5 - stars)
    }

    // ------------------------------------------------------------------ прогресс

    /** Запись прогресса уровня (`12-levels.js:31-42`). */
    data class LevelProgress(
        val done: Boolean = false,
        val best: Double = 0.0,
        val attempts: Double = 0.0,
    )

    /**
     * `recordLevelResult()` (`12-levels.js:31-42`): `done ||`, `max`, `max`,
     * `round(progress)`. ЛОВУШКА: ничего никогда не уменьшается.
     */
    fun recordLevelResult(cur: LevelProgress, done: Boolean, progress: Double, attempts: Double) =
        LevelProgress(
            done = cur.done || done,
            best = max(cur.best, round(progress)),
            attempts = max(cur.attempts, attempts),
        )

    /** `getLevelProgress()` (`12-levels.js:23-27`): нет записи = нули. */
    fun getLevelProgress(all: Map<String, LevelProgress>, id: String): LevelProgress =
        all[id] ?: LevelProgress()

    // ----------------------------------------------------------------- сложность

    /** Объект уровня, участвующий в анализе (`03-fx.js:100-102`). */
    data class LevelObject(
        val type: String,
        val beat: Double,
        val id: Double? = null,
        val artId: Double? = null,
        val implemented: Boolean = true,
    )

    /** `{section:[a,b], verdict, reason, suggestedBeat, survived}`. */
    data class DifficultySection(
        val section: List<Double>,
        val verdict: String,
        val reason: String,
        val suggestedBeat: Double?,
        val survived: Double,
    )

    /**
     * `analyzeDifficulty()` (`03-fx.js:99-138`) — детерминированный бот.
     *
     * ЛОВУШКА-1: цикл `for t<10` не использует `t`, поэтому `survived` всегда
     * либо 0, либо 10; ветка `hard` недостижима. Зафиксировано в эталоне.
     * ЛОВУШКА-2: границы секций зависят от `pixelsPerBeat`, а НЕ от BPM;
     * при BPM 200/80 границы остаются [2.56, 5.12], меняется только `speed`.
     * ЛОВУШКА-3: фильтр оставляет только `spike`/`spike_small` с
     * `implemented !== false`; `block` не анализируется вообще.
     */
    fun analyzeDifficulty(
        objects: List<LevelObject>,
        bpm: Double,
        pixelsPerBeat: Double = 200.0,
    ): List<DifficultySection> {
        val objs = objects.filter {
            (it.type == "spike" || it.type == "spike_small") && it.implemented
        }
        @Suppress("UNUSED_VARIABLE")
        val speed = pixelsPerBeat * bpm / 60.0   // пересчёт, не хардкод (03-fx.js:103)
        @Suppress("UNUSED_VARIABLE")
        val step = 512.0                         // ~1 такт (03-fx.js:104)
        val maxBeat = objects.maxOfOrNull { it.beat } ?: 0.0
        val totalBeats = Math.ceil((maxBeat + 8.0) * pixelsPerBeat / step).toInt()
        val sections = ArrayList<DifficultySection>()
        for (s in 0 until totalBeats) {
            val beatA = s * step / pixelsPerBeat
            val beatB = (s + 1) * step / pixelsPerBeat
            val here = objs.filter { it.beat >= beatA && it.beat < beatB }
            if (here.isEmpty()) continue
            var survived = 0.0
            repeat(10) {
                var alive = true
                for (i in here.indices) {
                    val o = here[i]
                    val next = here.getOrNull(i + 1)
                    val spaced = next == null || (next.beat - o.beat >= 0.5)
                    if (!spaced && o.type != "block") { alive = false; break }
                }
                if (alive) survived += 1.0
            }
            var verdict = "ok"
            var reason = ""
            var suggested: Double? = null
            if (survived == 0.0) {
                verdict = "impossible"
                reason = "шипы без зазора — приземление невозможно"
                suggested = here.firstOrNull()?.beat?.plus(0.5) ?: beatA
            } else if (survived < 4.0) {
                verdict = "hard"
                reason = "плотные шипы: нужен точный тайминг"
                suggested = here.firstOrNull()?.beat?.minus(0.25) ?: beatA
            }
            sections.add(DifficultySection(listOf(beatA, beatB), verdict, reason, suggested, survived))
        }
        return sections
    }

    /** `speed = pixelsPerBeat * bpm / 60` (`03-fx.js:103`) — для сверки с эталоном. */
    fun difficultySpeed(bpm: Double, pixelsPerBeat: Double = 200.0): Double =
        pixelsPerBeat * bpm / 60.0
}
