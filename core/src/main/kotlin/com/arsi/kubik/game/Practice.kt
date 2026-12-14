package com.arsi.kubik.game

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.ChipCoyote
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Практика и чекпоинты — порт G1 из `03-fx.js:759-821`, `03-fx.js:985-1041`,
 * `06-physics.js:519-591` и `06-physics.js:743-757`.
 *
 * Чистая логика: только `Double` (в JS все числа double), без DOM, звука,
 * AudioContext и системного времени. Всё, что в оригинале бралось из
 * `music.ctx.currentTime`, приходит явным параметром `now`.
 *
 * ## Ловушки, которые нельзя «улучшить»
 *
 * 1. **Явные чекпоинты глушат авто.** Ветка `if (!fromData.length)` (`03-fx.js:767`):
 *    если из данных уровня после фильтра остался хотя бы один чекпоинт, авто-чекпоинты
 *    и дополнительные чекпоинты после порталов НЕ ставятся вовсе.
 * 2. **Граница — `floor(levelLength / pixelsPerBeat)`** (`03-fx.js:765`), а длина
 *    уровня = `lastX + 400px` (`03-fx.js:753`), где `lastX` — максимум `o.x + o.w`
 *    по ВСЕМ объектам, включая декоративные орбы (`03-fx.js:751`).
 * 3. **Портал даёт чекпоинт на `ceil(beat) + 1`** (`03-fx.js:773`), а не на самый бит;
 *    портал без `mode` и без `speed` игнорируется (`03-fx.js:771`). Но
 *    `normalizeObject` подставляет `mode = 'cube'` для портала без `mode`
 *    (`03-fx.js:597`), поэтому нормализованный «голый» портал всё равно даёт
 *    чекпоинт. В эталоне 25 сценариев такого нет — это отдельный прогон.
 * 4. **Индекс — последний чекпоинт `<= beat + 1e-6`**, цикл `break` на первом
 *    большем (`03-fx.js:796-802`). Допуск означает попадание «ровно на бит» и
 *    близкие значения (сценарий A03: 8.0000005 → индекс 0).
 * 5. **Снимок — ровно `{mode, gravityDir}`** (`03-fx.js:792-794`). Ни vy, ни
 *    таймеры, ни баффы в снимок не входят. Без снимка и `fromBeat > 0` режим
 *    берётся из `modeAtBeat`, гравитация — `1` (`03-fx.js:992`).
 * 6. **Баффы НЕ сбрасываются при респавне с чекпоинта** (`03-fx.js:1002-1003`):
 *    `newBuffs()` вызывается только при полном новом забеге (`fromBeat == 0`
 *    И `snapshot == null`). Смерти в практике идут в `deathsInPractice`, а не
 *    в `attempts` (`06-physics.js:570-574`); звёзды считаются только по
 *    `attempts` (`02-dom-state.js:423`).
 */
object Practice {

    /** `CHECKPOINT_EVERY` из `03-fx.js:302`. */
    const val CHECKPOINT_EVERY: Double = 8.0

    /** Допуск «ровно на бит» из `03-fx.js:797`, `checkpointIndexAtBeat`. */
    const val BEAT_EPS: Double = 1e-6

    /** `+400px` в конце `buildLevel` (`03-fx.js:753`). */
    const val LEVEL_TAIL_PX: Double = 400.0

    /** 2 секунды неуязвимости с чекпоинта (`03-fx.js:997`). */
    const val CHECKPOINT_INVULN: Double = 2.0

    /** отложенный респавн `now + 0.6` (`06-physics.js:564`). */
    const val RESPAWN_DELAY: Double = 0.6

    /**
     * Снимок режима на момент чекпоинта (`03-fx.js:792-794`).
     * В оригинале это nullable `respawnSnapshot`; здесь `null` вместо `undefined`.
     */
    data class ModeSnapshot(
        val mode: String,
        val gravityDir: Double,
    )

    /**
     * Всё состояние практики. В JS это globals `checkpoints`, `reachedCheckpoint`,
     * `respawnBeat`, `respawnSnapshot`, `respawnAt`, `deathsInPractice`, `practiceMode`.
     */
    data class State(
        /** Отсортированный массив битов, `checkpoints` (`03-fx.js:777`). */
        val checkpoints: List<Double> = emptyList(),
        /** Индекс последнего достигнутого чекпоинта, `-1` — ни одного. */
        val reachedCheckpoint: Int = -1,
        /** Бит, с которого рестартуем в практике. */
        val respawnBeat: Double = 0.0,
        /** `{mode, gravityDir}` на момент сохранения чекпоинта. */
        val respawnSnapshot: ModeSnapshot? = null,
        /** Время AudioContext для отложенного респавна, `0` = нет. */
        val respawnAt: Double = 0.0,
        /** Счётчик смертей в практике — НЕ влияет на звёзды. */
        val deathsInPractice: Int = 0,
        /** `practiceMode` (`03-fx.js:304`). */
        val practiceMode: Boolean = false,
    )

    /** Результат расстановки чекпоинтов (`03-fx.js:759-782`). */
    data class BuildResult(
        val state: State,
        /** Итог `buildCheckpoints()` — удобно для теста и UI. */
        val checkpoints: List<Double> = state.checkpoints,
    )

    /** Что получить после `processRespawn()` (`06-physics.js:583-591`). */
    data class Respawn(
        val fromBeat: Double,
        val snapshot: ModeSnapshot?,
    )

    /**
     * Длина уровня из `buildLevel` (`03-fx.js:740-753`): `lastX + 400px`.
     *
     * `lastX = max(o.x + o.w)` по всем объектам ПОЛНОГО уровня, включая
     * сгенерированные декоративные орбы (`03-fx.js:752-753`). Ширина берётся
     * готовой из `WorldObject` — именно так, как она лежит в `level` в момент
     * вызова `buildCheckpoints`. Нормализованный портал имеет `w=44`, орб —
     * `w=26.4` (`03-fx.js:597`, `03-fx.js:749`).
     */
    fun levelLength(objects: List<WorldObject>): Double {
        var lastX = 0.0
        for (o in objects) lastX = maxOf(lastX, o.x + o.w)
        return lastX + LEVEL_TAIL_PX
    }

    /**
     * `maxBeat` из `buildLevel` (`03-fx.js:745`):
     * `floor(max(o.beat) + 8)` по нормализованным объектам уровня, либо `96`,
     * если объектов нет. Именно этот горизонт задаёт границу чекпоинтов.
     */
    fun maxBeatOf(objects: List<WorldObject>): Double =
        floor(if (objects.isEmpty()) 96.0 else objects.maxOf { it.beat } + 8.0)

    /**
     * Декоративные орбы из `buildLevel` (`03-fx.js:746-751`). Каждый нечётный
     * бит от 1 до `maxBeat`, плюс половинный бит для `b % 4 == 0`. Орбы важны
     * для `lastX`: они чаще всего задают правую границу уровня.
     */
    fun buildDeco(
        objects: List<WorldObject>,
        pixelsPerBeat: Double = PhysicsConfig.PIXELS_PER_BEAT,
        orbUnit: Double = 26.4,
    ): List<WorldObject> {
        val maxBeat = maxBeatOf(objects)
        val deco = ArrayList<WorldObject>()
        var b = 1.0
        while (b < maxBeat) {
            deco.add(decoOrb(b, pixelsPerBeat, orbUnit))
            if ((b.toLong() % 4L) == 0L) deco.add(decoOrb(b + 0.5, pixelsPerBeat, orbUnit))
            b += 2.0
        }
        return deco
    }

    private fun decoOrb(beat: Double, pixelsPerBeat: Double, w: Double): WorldObject = WorldObject(
        uid = 0L,
        type = "orb",
        beat = beat,
        x = beat * pixelsPerBeat,
        y = 0.0,
        w = w,
        h = 0.0,
        implemented = true,
    )

    /**
     * Полный уровень, который видит `buildCheckpoints`: исходные объекты +
     * сгенерированные орбы (`03-fx.js:740-756`). Порталы ищутся по этому
     * списку — подменять его нельзя.
     */
    fun buildLevel(
        objects: List<WorldObject>,
        pixelsPerBeat: Double = PhysicsConfig.PIXELS_PER_BEAT,
    ): List<WorldObject> = objects + buildDeco(objects, pixelsPerBeat)

    /**
     * `buildCheckpoints()` (`03-fx.js:759-782`), дословно.
     *
     * @param explicitCheckpoints `currentLevelData.checkpoints`; нечисловые
     *   значения отбрасываются здесь же, как `Number.isFinite(n) && n > 0`
     * @param level ПОЛНЫЙ нормализованный уровень (результат `buildLevel`),
     *   нужен для порталов в авто-режиме и для границы `lastBeat`
     */
    fun buildCheckpoints(
        explicitCheckpoints: List<Double>?,
        level: List<WorldObject>,
        pixelsPerBeat: Double = PhysicsConfig.PIXELS_PER_BEAT,
        previous: State = State(),
    ): BuildResult {
        // `map(Number).filter(n => Number.isFinite(n) && n > 0)` (03-fx.js:762-764)
        val fromData = explicitCheckpoints?.filter { it.isFinite() && it > 0.0 } ?: emptyList()
        val lastBeat = floor(levelLength(level) / pixelsPerBeat)
        val beats = ArrayList<Double>()

        if (fromData.isNotEmpty()) {
            beats.addAll(fromData)
        } else {
            // Авто-чекпоинты каждые 8 битов, начиная с 8, строго < lastBeat
            // (03-fx.js:768). b — Double, как в JS.
            var b = CHECKPOINT_EVERY
            while (b < lastBeat) {
                beats.add(b)
                b += CHECKPOINT_EVERY
            }
            // 1 бит после смены режима/скорости (03-fx.js:769-775).
            // Guard именно на одновременно отсутствующие mode и speed.
            for (o in level) {
                if (o.type != "portal") continue
                val mode = o.mode as? String
                val speed = o.speed
                if (mode == null && speed == null) continue
                val cb = ceil(o.beat) + 1.0
                if (cb > 0.0 && cb < lastBeat) beats.add(cb)
            }
        }

        // Set → фильтр 0 < b < lastBeat → сортировка (03-fx.js:777)
        val clean = beats.toSortedSet().filter { it > 0.0 && it < lastBeat }
        // Сброс состояния при пересборке (03-fx.js:778-782)
        val next = previous.copy(
            checkpoints = clean,
            reachedCheckpoint = -1,
            respawnBeat = 0.0,
            respawnSnapshot = null,
        )
        return BuildResult(next, clean)
    }

    /**
     * `checkpointIndexAtBeat(beat)` (`03-fx.js:796-802`): индекс ПОСЛЕДНЕГО
     * чекпоинта с `checkpoints[i] <= beat + 1e-6`, иначе `-1`.
     * Цикл прерывается на первом же большем значении — сортировка обязательна.
     */
    fun indexAtBeat(checkpoints: List<Double>, beat: Double): Int {
        var idx = -1
        for (i in checkpoints.indices) {
            if (checkpoints[i] <= beat + BEAT_EPS) idx = i else break
        }
        return idx
    }

    /** `snapshotMode()` (`03-fx.js:792-794`) — ровно два поля, без vy и баффов. */
    fun snapshotMode(player: PlayerState): ModeSnapshot =
        ModeSnapshot(mode = player.mode.name.lowercase(), gravityDir = player.gravityDir)

    /**
     * `modeAtBeat()` (`03-fx.js:815-821`): последний портал с `mode` на бите
     * `<= beat + 1e-6`. По умолчанию `cube`. Неизвестное имя режима отбрасывается,
     * чтобы не сломать `PlayerMode` — в эталоне таких порталов нет.
     */
    fun modeAtBeat(beat: Double, objects: List<WorldObject>): PlayerMode {
        var mode = PlayerMode.CUBE
        for (o in objects) {
            if (o.type != "portal") continue
            if (o.beat > beat + BEAT_EPS) continue
            val name = o.mode as? String ?: continue
            val parsed = modeOf(name) ?: continue
            mode = parsed
        }
        return mode
    }

    /** Парсер имён режимов, один и тот же для снимка и для `modeAtBeat`. */
    private fun modeOf(name: String): PlayerMode? = when (name) {
        "cube" -> PlayerMode.CUBE
        "ship" -> PlayerMode.SHIP
        "ball" -> PlayerMode.BALL
        "ufo" -> PlayerMode.UFO
        "robot" -> PlayerMode.ROBOT
        "spider" -> PlayerMode.SPIDER
        "wave" -> PlayerMode.WAVE
        "swing" -> PlayerMode.SWING
        else -> null
    }

    /**
     * `speedAtBeat()` (`03-fx.js:804-813`): последний speed-портал с
     * `beat <= beat + 1e-6`; по таблице `SPEED_STEPS`; по умолчанию `mul = 1`.
     */
    fun speedAtBeat(beat: Double, objects: List<WorldObject>): Double {
        var mul = 1.0
        for (o in objects) {
            if (o.type != "portal") continue
            val name = o.speed as? String ?: continue
            if (o.beat > beat + BEAT_EPS) continue
            val step = when (name) {
                "slow" -> 0.807
                "normal" -> 1.000
                "fast" -> 1.243
                "veryfast" -> 1.502
                "extreme" -> 1.849
                else -> null
            }
            if (step != null) mul = step
        }
        return mul
    }

    /**
     * Результат `resetPlayer(fromBeat, snapshot)` (`03-fx.js:985-1041`) в части,
     * которую можно выразить чистой логикой. DOM, камера, звук, трейлы и частицы
     * остаются вызывающему; `PlayerState` не расширяется новыми полями.
     */
    data class PlayerAfter(
        val player: PlayerState,
        val buffs: ChipCoyote.Buffs,
        val alive: Boolean,
        /** `invulnUntil` — отдельным полем, т.к. его нет в `PlayerState`. */
        val invulnUntil: Double,
        /** Обновлённое состояние практики (индекс/бит/снимок). */
        val state: State,
    )

    /**
     * Порт `resetPlayer(fromBeat, snapshot)` (`03-fx.js:985-1041`).
     *
     * @param fromBeat бит рестарта; `0` = новый забег
     * @param snapshot снимок чекпоинта; `null` → режим из `modeAtBeat`, гравитация `1`
     * @param objects уровень — нужен только для fallback-режима
     * @param now `music.ctx.currentTime`; в эталоне это `input.beat`
     * @param buffs текущий инвентарь: сохраняется при респавне, сбрасывается
     *   только при полном новом забеге
     * @param practiceMode включена ли практика — влияет на восстановление индекса
     */
    fun resetPlayer(
        fromBeat: Double,
        snapshot: ModeSnapshot?,
        objects: List<WorldObject>,
        now: Double,
        buffs: ChipCoyote.Buffs = ChipCoyote.Buffs(),
        practiceMode: Boolean = false,
        pixelsPerBeat: Double = PhysicsConfig.PIXELS_PER_BEAT,
        state: State = State(),
    ): PlayerAfter {
        // `(fromBeat || 0) * pixelsPerBeat` (03-fx.js:990)
        val x = (if (fromBeat == 0.0) 0.0 else fromBeat) * pixelsPerBeat
        // `snapshot || (fromBeat > 0 ? {mode: modeAtBeat(fromBeat), gravityDir: 1} : null)`
        // (03-fx.js:992). Переданный снимок приоритетнее уровня.
        val snap = snapshot ?: if (fromBeat > 0.0) {
            ModeSnapshot(modeAtBeat(fromBeat, objects).name.lowercase(), 1.0)
        } else null
        val mode = if (snap != null) modeOf(snap.mode) ?: PlayerMode.CUBE else PlayerMode.CUBE
        val gravity = snap?.gravityDir ?: 1.0

        // 2 с неуязвимости только с чекпоинта (03-fx.js:996-999).
        // В эталоне AudioContext всегда есть, поэтому `now + 2`.
        val invulnUntil = if (fromBeat > 0.0) now + CHECKPOINT_INVULN else 0.0

        // `if (!fromBeat && !snapshot) player.activeBuffs = newBuffs()` (03-fx.js:1002-1003)
        val nextBuffs = if (fromBeat == 0.0 && snapshot == null) ChipCoyote.Buffs() else buffs

        // `grounded = mode !== ship && ...` (03-fx.js:1006)
        val grounded = mode !in setOf(
            PlayerMode.SHIP, PlayerMode.UFO, PlayerMode.WAVE,
            PlayerMode.SWING, PlayerMode.ROBOT,
        )

        val p = PlayerState(
            x = x,
            y = 0.0,
            vy = 0.0,
            mode = mode,
            gravityDir = gravity,
            gravityTarget = gravity,
            grounded = grounded,
        )

        // Восстановление индекса в практике (03-fx.js:1037-1041).
        // `respawnSnapshot = snapshotMode()` берётся ПОСЛЕ сброса игрока,
        // то есть сохраняется новый режим, а не переданный снимок.
        val nextState = if (practiceMode && fromBeat > 0.0) {
            val idx = indexAtBeat(state.checkpoints, fromBeat)
            state.copy(
                reachedCheckpoint = idx,
                respawnBeat = if (idx >= 0) state.checkpoints[idx] else 0.0,
                respawnSnapshot = snapshotMode(p),
            )
        } else state

        return PlayerAfter(p, nextBuffs, true, invulnUntil, nextState)
    }

    /**
     * Пересечение чекпоинтов за кадр в практике (`06-physics.js:743-757`).
     * Берётся ПОСЛЕДНИЙ пройденный за кадр индекс, начиная с
     * `reachedCheckpoint + 1` — уже пройденные чекпоинты не пересчитываются.
     */
    fun crossCheckpoints(state: State, beatNow: Double): State {
        if (!state.practiceMode || state.checkpoints.isEmpty()) return state
        var crossed = -1
        for (i in state.reachedCheckpoint + 1 until state.checkpoints.size) {
            if (state.checkpoints[i] <= beatNow + BEAT_EPS) crossed = i else break
        }
        if (crossed < 0) return state
        return state.copy(
            reachedCheckpoint = crossed,
            respawnBeat = state.checkpoints[crossed],
            respawnSnapshot = state.respawnSnapshot, // снимок снимает вызывающий
        )
    }

    /**
     * `processRespawn()` (`06-physics.js:583-591`): в практике рестарт с
     * `respawnBeat` и снимком, в обычном режиме — всегда с бита 0 без снимка.
     */
    fun respawnFrom(state: State): Respawn = if (state.practiceMode) {
        Respawn(state.respawnBeat, state.respawnSnapshot)
    } else {
        Respawn(0.0, null)
    }

    /** UI-счётчик практики (`03-fx.js:784-790`), без DOM. */
    fun checkpointLabel(state: State): String = when {
        !state.practiceMode -> "—"
        state.checkpoints.isEmpty() -> "0"
        else -> "${max(0, state.reachedCheckpoint + 1)}/${state.checkpoints.size}"
    }

    /** Звёзды на финише (`02-dom-state.js:423`): практика на них не влияет. */
    fun stars(attempts: Int): Int = max(1, 5 - max(0, attempts - 1))
}
