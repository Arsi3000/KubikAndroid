package com.arsi.kubik.game

import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PhysicsCore
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.physics.Tempo
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Глаза и решения автобота — чистый порт «одного шага» логики из
 * GD/gd-core/src/13-trainer/13-trainer.js (оригинальный RouteBot).
 *
 * Что здесь ЕСТЬ:
 *  - поиск ближайшего препятствия впереди в пределах горизонта (13-trainer.js:474);
 *  - оценка «успею ли перепрыгнуть» прогоном физики (13-trainer.js:335-457,
 *    PhysicsCore.step/action);
 *  - выбор JUMP / НЕ прыгать / орб (13-trainer.js:170-173, 187-191);
 *  - удержание для continuous-режимов ship/wave/swing (13-trainer.js:164-168, 280-294);
 *  - перевёрнутая гравитация (13-trainer.js:377-388, 358-367).
 *
 * Что здесь НЕТ (см. отчёт): исполнение тапа, камера/отрисовка, планировщик
 * по кадрам, beam-search на 4 бита вперёд, запись маршрута. Класс решает
 * «что сделать в этом кадре», а не ведёт игрока за руку по всему уровню.
 *
 * Никакого Gdx, DOM, случайности и системного времени: при одинаковых
 * входных данных результат детерминирован.
 */
class AutoBot(
    /** Объекты уровня (уже нормализованные через normalizeObject). */
    private val world: List<WorldObject>,
    /** Параметры, которые в оригинале лежали в CONFIG. */
    private val speed: Double = PhysicsConfig.SPEED,
    private val bpm: Double = PhysicsConfig.BPM,
    private val playerSize: Double = PhysicsConfig.PLAYER_SIZE,
    /** Высота мира в пикселях; в оригинале getCeilingHeight(). */
    private val ceiling: Double = 616.0,
) {
    /** Действие бота. Порт входов GD.jump()/GD.release() (13-trainer.js:1-22). */
    enum class Action { NONE, JUMP, HOLD_START, HOLD_END }

    init {
        require(speed > 0.0) { "speed must be positive" }
        require(bpm > 0.0) { "bpm must be positive" }
        require(playerSize > 0.0) { "playerSize must be positive" }
        require(ceiling > playerSize) { "ceiling must exceed playerSize" }
    }

    /** Темп-зависимые импульсы (аналог TEMPO / applyTempo в 13-trainer.js:358-388). */
    private val tempo: Tempo = Tempo.forBpm(bpm)

    /**
     * Решение на текущий кадр.
     *
     * @param player состояние игрока (имена полей сверены с PhysicsCore.kt:78-111)
     * @param beat  бит планирования. В оригинале это xBeat = x/pixelsPerBeat
     *              (13-trainer.js:91), а не музыкальный бит.
     */
    fun decide(player: PlayerState, beat: Double): Action {
        // Continuous-режимы: решение — удержание, а не одиночный тап.
        // 13-trainer.js:280-282: hold для ship/wave/swing, фронт нажатия иначе.
        if (player.mode in CONTINUOUS) return decideContinuous(player)

        // Орб съедает тап (13-trainer.js:187-191, 170): если в зоне поражения
        // есть неиспользованный орб, жмём — сработает он, а не прыжок.
        if (orbInReach(player, beat)) return Action.JUMP

        val danger = nearestHazard(player, beat) ?: return Action.NONE

        // Оценка «успею ли перепрыгнуть»: сначала пробуем ничего не делать.
        // Если и так переживём опасность — тап не нужен (13-trainer.js:511-523
        // штрафует каждый лишний тап весом taps = -0.05).
        if (survivesTo(player, beat, danger.beat, jump = false)) return Action.NONE

        // Прыжок в текущем кадре должен привести к безопасному прохождению.
        return if (willClear(player, beat, jump = true)) Action.JUMP else Action.NONE
    }

    /**
     * Самопроверка для отчёта и тестов: перепрыгнём ли ближайшее препятствие,
     * еслижать сейчас. Замысел тот же, что проверка ветки в _beam
     * (13-trainer.js:283-284: отсечение по _collides).
     */
    fun willClear(player: PlayerState, beat: Double): Boolean =
        willClear(player, beat, jump = true)

    /** Перегрузка с явным входом — удобна для тестов «без прыжка тоже пройдём». */
    fun willClear(player: PlayerState, beat: Double, jump: Boolean): Boolean {
        val danger = nearestHazard(player, beat) ?: return true
        return survivesTo(player, beat, danger.beat, jump)
    }

    /** Ближайшая смертельная опасность впереди в пределах горизонта. */
    private data class Hazard(val beat: Double, val obj: WorldObject)

    /**
     * Поиск опасности вперёд по трассе.
     *
     * Горизонт: смотрим на [LOOKAHEAD_BEATS] бита вперёд (13-trainer.js:474 —
     * быстрый фильтр `Math.abs(s.beat - ob) > 2` в _collides) и дополнительно
     * на [LOOKAHEAD_PX] пикселей вперёд по X (13-trainer.js:473 —
     * `queryObjects(px + ps/2, 400 + ps)`). Фильтр X — только для spatial index,
     * в этой чистой версии используется как предел дальности.
     *
     * Опасности — всё, что смертельно в _collides (13-trainer.js:485-507):
     * spike / spike_small / spike_chain / spike_carpet / saw / gear /
     * chain_saw / enemy / arrow_block / chain_block. Платформы, блоки, пол и
     * потолок считаются опасностью только если игрок научён в них снизу/сбоку
     * (стояние сверху безопасно, 13-trainer.js:489-493) — их мы не включаем:
     * они aren't a reason to jump, а опора.
     */
    private fun nearestHazard(player: PlayerState, beat: Double): Hazard? {
        val px = player.x
        val xLimit = px + LOOKAHEAD_PX + player.h
        val beatLimit = beat + LOOKAHEAD_BEATS

        var best: Hazard? = null
        for (o in world) {
            if (!o.implemented || o.deco == true) continue
            if (o.type !in DEADLY_TYPES) continue
            // Объект позади или за пределами обоих горизонтов — не consideration.
            if (o.x + o.w <= px) continue
            if (o.x > xLimit) continue
            if (o.beat > beatLimit) continue
            // Врага, уже убитого отскоком сверху, не считаем (13-trainer.js:485).
            if (o.type == "enemy" && o.alive == false) continue
            if (best == null || o.beat < best.beat) best = Hazard(o.beat, o)
        }
        return best
    }

    /**
     * Симуляция до бита опасности: доживём ли.
     *
     * Прогон идёт теми же PhysicsCore.step/action, что и игра
     * (13-trainer.js:408-423 вызывает core.physicsStep). Шаг — 1/240 с
     * (13-trainer.js:38). Прыжок выдаётся ДО интеграции (13-trainer.js:370-372):
     * сначала action(), потом step() — иначе дрейф тайминга.
     */
    private fun survivesTo(
        player: PlayerState,
        beat: Double,
        targetBeat: Double,
        jump: Boolean,
    ): Boolean {
        val dt = SIM_STEP
        var s = player.copy()
        if (jump) s = applyImpulse(s)

        // Запас по времени: страховка от того, что опасность окажется
        // вплотную и симуляция не сделает ни одного шага (13-trainer.js:272
        // steps = ceil(...), минимум один шаг).
        val steps = max(1, ceil(max(0.0, targetBeat - beat) / beatPerStep()).toInt())
        for (i in 0 until steps) {
            val hold = player.mode in CONTINUOUS && jump
            s = PhysicsCore.step(s, hold, dt, ceiling, tempo)
            if (collides(s)) return false
        }
        return true
    }

    /** Импульс по нажатию. Порт ветвей прыжка из _step (13-trainer.js:374-388). */
    private fun applyImpulse(p: PlayerState): PlayerState {
        // Перевёрнутая гравитация: impulse умножается на gravityDir
        // (13-trainer.js:388: vy = impulse * gravityDir). В PhysicsCore.action
        // куб бьёт столько вверх, поэтому знак добавляем здесь явно.
        return when (p.mode) {
            PlayerMode.CUBE -> if (p.grounded)
                p.copy(vy = tempo.jumpImpulse * signDir(p.gravityDir), grounded = false) else p
            PlayerMode.ROBOT -> if (p.grounded)
                p.copy(vy = tempo.robotJump * signDir(p.gravityDir), grounded = false) else p
            PlayerMode.UFO -> p.copy(vy = tempo.ufoImpulse * signDir(p.gravityDir), grounded = false)
            PlayerMode.BALL -> {
                // Шар переворачивает гравитацию и бьёт против неё
                // (13-trainer.js:380-381: gravityDir = -gravityDir; vy = -gravityDir * ballImpulse).
                val nd = -signDir(p.gravityDir)
                p.copy(gravityDir = nd, gravityTarget = nd, vy = -nd * tempo.ballImpulse)
            }
            else -> p
        }
    }

    /** gravityDir в оригинале — Double и может быть дробным во время перехода;
     *  знак берём как в JS: -1 / +1, 0 трактуем как +1. */
    private fun signDir(d: Double): Double = if (d < 0.0) -1.0 else 1.0

    /**
     * Столкновение с опасностью в текущей точке — упрощённый _collides
     * (13-trainer.js:459-509). AABB с полным перекрытием для шипов,
     * круг для пил/шестерён (13-trainer.js:494-500).
     */
    private fun collides(s: PlayerState): Boolean {
        val ps = s.h
        for (o in world) {
            if (!o.implemented || o.deco == true || o.type !in DEADLY_TYPES) continue
            val overlapX = s.x + ps > o.x && s.x < o.x + o.w
            val overlapY = s.y + ps > o.y && s.y < o.y + o.h
            if (!overlapX || !overlapY) continue

            if (o.type == "saw" || o.type == "gear" || o.type == "chain_saw") {
                val scx = o.x + o.w / 2.0
                val scy = o.y + o.h / 2.0
                val ppx = s.x + ps / 2.0
                val ppy = s.y + ps / 2.0
                val rr = (o.radius ?: (o.w / 2.0)) + ps / 2.0
                if ((ppx - scx) * (ppx - scx) + (ppy - scy) * (ppy - scy) < rr * rr) return true
            } else {
                // шипы, ковры, стрелочные/цепочечные блоки, враги — полный AABB
                return true
            }
        }
        return false
    }

    /** Орб в зоне поражения: жмём, он съедает тап (13-trainer.js:187-191). */
    private fun orbInReach(player: PlayerState, beat: Double): Boolean {
        val px = player.x
        val py = player.y
        val ps = player.h
        for (o in world) {
            if (o.type != "orb" || !o.implemented) continue
            if (o.beat < beat - ORB_BEHIND_BEATS || o.beat > beat + ORB_AHEAD_BEATS) continue
            if ((px + ps) > o.x && px < (o.x + o.w) && py < (o.y + o.h) && (py + ps) > o.y) return true
        }
        return false
    }

    /** Решение для ship/wave/swing: держать или отпустить. */
    private fun decideContinuous(player: PlayerState): Action {
        if (player.mode == PlayerMode.SHIP) {
            //Щупаем вперёд: если без тяги падаем на опасность — держим.
            val ahead = simulateContinuous(player, hold = false)
            return if (ahead) Action.NONE else Action.HOLD_START
        }
        // wave/swing: чередование держания — наша оценка удерживает высоту.
        val drop = simulateContinuous(player, hold = false)
        return if (drop) Action.HOLD_START else Action.HOLD_END
    }

    /** Прогноз continuous-режима на коротком горизонте. */
    private fun simulateContinuous(player: PlayerState, hold: Boolean): Boolean {
        var s = player.copy()
        val steps = max(1, ceil(CONTINUOUS_PROBE_BEATS / beatPerStep()).toInt())
        for (i in 0 until steps) {
            s = PhysicsCore.step(s, hold, SIM_STEP, ceiling, tempo)
            if (collides(s)) return true
        }
        return false
    }

    // ---------- Константы. Все числа — из оригинала, ссылки file:line. ----------

    /** Шаг симуляции 1/240 с (13-trainer.js:38). */
    private val SIM_STEP: Double = 1.0 / 240.0

    /** Сколько битов в одном шаге симуляции: stepDt * BPM / 60 (13-trainer.js:271). */
    private fun beatPerStep(): Double = SIM_STEP * bpm / 60.0

    /**
     * Горизонт поиска по битам: быстрый фильтр _collides
     * `Math.abs(s.beat - ob) > 2` (13-trainer.js:474).
     */
    private val LOOKAHEAD_BEATS: Double = 2.0

    /**
     * Горизонт поиска по пикселям: spatial index `queryObjects(px+ps/2, 400+ps)`
     * (13-trainer.js:473). 400 px = 2 бита при pixelsPerBeat=200.
     */
    private val LOOKAHEAD_PX: Double = 400.0

    /** Окно орба: орб считается доступным в ~[beat-0.1, beat+0.25]. Додумано — см. отчёт. */
    private val ORB_BEHIND_BEATS: Double = 0.1
    private val ORB_AHEAD_BEATS: Double = 0.25

    /** Короткий прогноз для continuous-режимов. Додумано — см. отчёт. */
    private val CONTINUOUS_PROBE_BEATS: Double = 0.25

    /** Режимы, где ввод — удержание (13-trainer.js:280). */
    private val CONTINUOUS = setOf(PlayerMode.SHIP, PlayerMode.WAVE, PlayerMode.SWING)

    /**
     * Типы, которые _collides считает смертельными (13-trainer.js:485-507):
     * шипы (482, 484, 505), пилы/шестерни (494-500), прочие (506).
     */
    private val DEADLY_TYPES = setOf(
        "spike", "spike_small", "spike_chain", "spike_carpet",
        "saw", "gear", "chain_saw", "enemy", "arrow_block", "chain_block",
    )
}
