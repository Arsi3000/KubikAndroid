package com.arsi.kubik.physics

/**
 * Физика игрока — порт 1:1 из JS-версии Kubil (src/06-physics/06-physics.js).
 *
 * Правила порта:
 *  - числа — Double (в JS все числа double, иначе эталон не сойдётся);
 *  - порядок операций сохранён дословно, включая скобки;
 *  - никакого DOM, звука, времени системы — только вход и выход состояния.
 *
 * Прыжок НЕ входит в step(): как и в оригинале, импульс выдаёт action()
 * (аналог onAction из 05-input.js), а step() только интегрирует.
 */

/** Константы, которые в JS жили в CONFIG (src/02-dom-state/02-dom-state.js). */
object PhysicsConfig {
    const val BPM: Double = 128.0
    const val PIXELS_PER_BEAT: Double = 200.0
    const val GRAVITY: Double = 2400.0
    const val JUMP_IMPULSE: Double = 780.0
    const val GROUND_HEIGHT: Double = 100.0
    const val PLAYER_SIZE: Double = 44.0
    const val ROBOT_HOLD_TIME: Double = 0.22
    const val ROBOT_HOLD_BONUS: Double = 420.0
    const val SPEED: Double = PIXELS_PER_BEAT * BPM / 60.0      // 426.666…
    const val SHIP_THRUST_UP: Double = 2600.0
    const val SHIP_THRUST_DOWN: Double = 1800.0
    const val SHIP_MAX_V: Double = 650.0
    const val BALL_IMPULSE: Double = 400.0
    const val UFO_IMPULSE: Double = 620.0
    const val ROBOT_JUMP: Double = 700.0
    const val BASE_BPM: Double = 128.0
}

/**
 * Темп-зависимые константы (в JS — глобальный TEMPO + applyTempo).
 * k = bpm / BASE_BPM; jumpImpulse ∝ k, gravity ∝ k² — траектория в битах
 * и высота в блоках не меняются при смене BPM уровня.
 */
data class Tempo(
    val bpm: Double = PhysicsConfig.BPM,
    val k: Double = 1.0,
    val jumpImpulse: Double = PhysicsConfig.JUMP_IMPULSE,
    val gravity: Double = PhysicsConfig.GRAVITY,
    val ballImpulse: Double = PhysicsConfig.BALL_IMPULSE,
    val ufoImpulse: Double = PhysicsConfig.UFO_IMPULSE,
    val robotJump: Double = PhysicsConfig.ROBOT_JUMP,
    val shipThrustUp: Double = PhysicsConfig.SHIP_THRUST_UP,
    val shipThrustDown: Double = PhysicsConfig.SHIP_THRUST_DOWN,
    val shipMaxV: Double = PhysicsConfig.SHIP_MAX_V,
) {
    companion object {
        /** Аналог applyTempo(bpm) из 02-dom-state.js. */
        fun forBpm(bpmInput: Double): Tempo {
            val v = bpmInput.coerceIn(60.0, 300.0)
            val k = v / PhysicsConfig.BASE_BPM
            return Tempo(
                bpm = v,
                k = k,
                jumpImpulse = PhysicsConfig.JUMP_IMPULSE * k,
                gravity = PhysicsConfig.GRAVITY * k * k,
                ballImpulse = PhysicsConfig.BALL_IMPULSE * k,
                ufoImpulse = PhysicsConfig.UFO_IMPULSE * k,
                robotJump = PhysicsConfig.ROBOT_JUMP * k,
                shipThrustUp = PhysicsConfig.SHIP_THRUST_UP * k * k,
                shipThrustDown = PhysicsConfig.SHIP_THRUST_DOWN * k,
                shipMaxV = PhysicsConfig.SHIP_MAX_V * k,
            )
        }
    }
}

enum class PlayerMode { CUBE, SHIP, BALL, UFO, ROBOT, SPIDER, WAVE, SWING }

/**
 * Состояние игрока. Поля названы как в JS: y — высота над землёй, vy > 0 = вверх.
 */
data class PlayerState(
    var x: Double = 0.0,
    var y: Double = 0.0,
    var vy: Double = 0.0,
    var grounded: Boolean = true,
    var mode: PlayerMode = PlayerMode.CUBE,
    /**
     * Направление гравитации. **Double, а не Int** — как в JS: гравитационная зона
     * переводит его плавно (`dir += dt/0.2*2`), и целым оно бывает только на концах
     * перехода. В первой версии порта здесь стоял Int, и плавный переход был невозможен.
     */
    var gravityDir: Double = 1.0,
    var gravityTarget: Double = 1.0,
    var speedMul: Double = 1.0,
    var mini: Boolean = false,
    var h: Double = PhysicsConfig.PLAYER_SIZE,
    var beat: Double = 0.0,
    var rotation: Double = 0.0,
    var holdStart: Double = 0.0,
    var holdElapsed: Double = 0.0,
    var waveElapsed: Double = 0.0,
    var slowActive: Boolean = false,
    var holding: Boolean = false,
    var comboJumps: Int = 0,
    var spiderLock: Double = 0.0,
    /**
     * Режим «двойника» из портала `mode: 'dual'` (06-physics.js:614-616).
     *
     * ВАЖНО: в оригинале это **только визуальный флаг**. Второго игрока нет — вторая
     * иконка рисуется зеркально по Y (`dualY = ceiling - y - h`, 07-render.js:1386-1402),
     * и ни одна функция физики к `dual` не обращается. Сбрасывается только полным
     * рестартом (`resetPlayer`, 03-fx.js:1011), не респавном с чекпоинта.
     */
    var dual: Boolean = false,
)

object PhysicsCore {

    /**
     * Один шаг интегрирования. Порт physicsStep() из 06-physics.js.
     *
     * @param ceiling высота потолка в px (в JS — getCeilingHeight()).
     */
    fun step(
        state: PlayerState,
        hold: Boolean,
        dt: Double,
        ceiling: Double,
        tempo: Tempo = Tempo(),
    ): PlayerState {
        val s = state.copy()
        val slowMul = if (s.slowActive) 0.4 else 1.0

        when (s.mode) {
            PlayerMode.CUBE, PlayerMode.BALL, PlayerMode.UFO, PlayerMode.ROBOT, PlayerMode.SPIDER -> {
                if (s.mode == PlayerMode.ROBOT && !s.grounded && s.holdStart != 0.0 && s.vy > 0) {
                    val hh = maxOf(0.0, minOf(1.0, s.holdElapsed / PhysicsConfig.ROBOT_HOLD_TIME))
                    s.vy += PhysicsConfig.ROBOT_HOLD_BONUS * hh * dt / PhysicsConfig.ROBOT_HOLD_TIME
                    s.holdElapsed += dt
                }
                s.vy -= tempo.gravity * s.gravityDir * slowMul * dt
                s.y += s.vy * dt
                if (s.y <= 0) {
                    s.y = 0.0
                    if (s.vy < 0) s.vy = 0.0
                    s.grounded = true
                    s.holdStart = 0.0
                    s.holdElapsed = 0.0
                } else {
                    s.grounded = false
                }
                if (s.y + s.h >= ceiling) {
                    s.y = ceiling - s.h
                    if (s.vy > 0) s.vy = 0.0
                }
                when (s.mode) {
                    PlayerMode.BALL ->
                        s.rotation += 12.0 * dt * (if (s.gravityDir > 0) 1 else -1)
                    PlayerMode.SPIDER ->
                        s.rotation += 8.0 * dt * (if (s.gravityDir > 0) 1 else -1)
                    PlayerMode.UFO ->
                        s.rotation = maxOf(-0.4, minOf(0.4, s.vy / 1200.0))
                    else -> Unit
                }
            }

            PlayerMode.SHIP -> {
                s.vy += (if (hold) tempo.shipThrustUp else -tempo.shipThrustDown) * dt
                s.vy = maxOf(-tempo.shipMaxV, minOf(tempo.shipMaxV, s.vy))
                s.y += s.vy * dt
                if (s.y <= 0) { s.y = 0.0; if (s.vy < 0) s.vy = 0.0 }
                if (s.y + s.h >= ceiling) { s.y = ceiling - s.h; if (s.vy > 0) s.vy = 0.0 }
                s.grounded = s.y <= 0.5
                s.rotation = -maxOf(-1.0, minOf(1.0, s.vy / tempo.shipMaxV)) * 0.5
            }

            PlayerMode.WAVE -> {
                val dir = if (hold) 1 else -1
                val slope = if (s.mini) 2 else 1
                s.vy = dir * slope * PhysicsConfig.SPEED * s.gravityDir
                s.y += s.vy * dt
                if (s.y <= 0) { s.y = 0.0; s.vy = 0.0 }
                if (s.y + s.h >= ceiling) { s.y = ceiling - s.h; s.vy = 0.0 }
            }

            PlayerMode.SWING -> {
                val targetRot = if (hold) -0.6 else 0.6
                s.rotation += (targetRot - s.rotation) * minOf(1.0, dt * 8.0)
                s.vy = kotlin.math.sin(s.rotation) * PhysicsConfig.SPEED * 0.9
                s.y += s.vy * dt
                if (s.y <= 0) { s.y = 0.0; s.vy = 0.0 }
                if (s.y + s.h >= ceiling) { s.y = ceiling - s.h; s.vy = 0.0 }
            }
        }

        // X-прогресс по игровому времени — детерминированно, без +=
        if (s.beat != 0.0 || true) {
            s.beat += dt * PhysicsConfig.BPM / 60.0 * s.speedMul
            s.x = s.beat * PhysicsConfig.PIXELS_PER_BEAT
        }

        return s
    }

    /**
     * Импульсы по нажатию/отпусканию. Порт физической части onAction() из 05-input.js
     * (без звука, частиц и DOM).
     *
     * @param time игровое время в секундах (в JS — music.ctx.currentTime).
     */
    fun action(
        state: PlayerState,
        press: Boolean,
        time: Double,
        ceiling: Double,
        tempo: Tempo = Tempo(),
    ): PlayerState {
        val s = state.copy()
        when (s.mode) {
            PlayerMode.CUBE -> {
                s.holding = press
                if (!press) s.comboJumps = 0
                if (press && s.grounded) {
                    s.vy = tempo.jumpImpulse
                    s.comboJumps = 1
                    s.grounded = false
                    s.rotation += Math.PI / 2
                }
            }
            PlayerMode.SHIP -> s.holding = press

            PlayerMode.BALL -> {
                if (press) {
                    s.gravityTarget = -s.gravityTarget
                    s.gravityDir = s.gravityTarget
                    s.vy = -s.gravityDir * tempo.ballImpulse
                }
            }

            PlayerMode.UFO -> {
                if (press) {
                    s.vy = tempo.ufoImpulse * s.gravityDir
                    s.grounded = false
                }
            }

            PlayerMode.ROBOT -> {
                if (press && s.grounded) {
                    s.holdStart = time
                    s.holdElapsed = 0.0
                    s.vy = tempo.robotJump * s.gravityDir
                    s.grounded = false
                    s.rotation = 0.0
                }
            }

            PlayerMode.SPIDER -> {
                val locked = time - s.spiderLock < 0.05 && s.spiderLock != 0.0
                if (press && !locked) {
                    s.gravityTarget = -s.gravityTarget
                    s.gravityDir = s.gravityTarget
                    if (s.y <= ceiling / 2.0) { s.y = ceiling - s.h; s.vy = 0.0 }
                    else { s.y = 0.0; s.vy = 0.0 }
                    s.spiderLock = time
                }
            }

            PlayerMode.WAVE, PlayerMode.SWING -> s.holding = press
        }
        return s
    }
}
