package com.arsi.kubik

import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PhysicsCore
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ ФИЗИКИ.
 *
 * reference.json снят с оригинальной JS-версии (src/06-physics/06-physics.js)
 * скриптом ref/harness.js: 8 режимов × 6 сценариев ввода × 300 кадров.
 *
 * Смысл: доказать, что Kotlin-порт считает ТУ ЖЕ траекторию, что и браузер.
 * Любое расхождение — это изменение геймплея, и оно не должно проходить молча.
 *
 * Допуск: 0.01 px по условию задачи, фактически проверяем 1e-4 — на порядок строже,
 * потому что double в JS и Kotlin должны совпадать бит в бит.
 */
class PhysicsGoldenTest {

    private val tolerance = 1e-4

    @Test
    fun `траектории совпадают с оригинальной JS-физикой`() {
        val stream = javaClass.getResourceAsStream("/reference.json")
            ?: fail("не найден reference.json в test/resources")
        val root = stream.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }

        val meta = root.getAsJsonObject("meta")
        val dt = meta.get("dt").asDouble
        val steps = meta.get("steps").asInt
        val ceiling = meta.get("ceiling").asDouble

        val cases = root.getAsJsonArray("cases")
        assertTrue(cases.size() > 0, "в эталоне нет кейсов")

        var checkedFrames = 0
        val failures = mutableListOf<String>()

        for (caseEl in cases) {
            val caseObj = caseEl.asJsonObject
            val modeName = caseObj.get("mode").asString
            val pattern = caseObj.get("pattern").asString
            val frames = caseObj.getAsJsonArray("frames")

            var s = initialState(modeName)
            var prevHold = false

            for (i in 0 until steps) {
                val frame = frames[i].asJsonObject
                // ввод повторяем ровно так же, как в harness.js
                val hold = holdFor(pattern, i)
                val time = i * dt

                if (hold && !prevHold) s = PhysicsCore.action(s, true, time, ceiling)
                if (!hold && prevHold) s = PhysicsCore.action(s, false, time, ceiling)
                prevHold = hold

                s = PhysicsCore.step(s, hold, dt, ceiling)
                checkedFrames++

                val expX = frame.get("x").asDouble
                val expY = frame.get("y").asDouble
                val expVy = frame.get("vy").asDouble
                val expG = frame.get("g").asInt
                val expGd = frame.get("gd").asInt

                val dX = kotlin.math.abs(s.x - expX)
                val dY = kotlin.math.abs(s.y - expY)
                val dVy = kotlin.math.abs(s.vy - expVy)

                if (dX > tolerance || dY > tolerance || dVy > 1e-4) {
                    if (failures.size < 12) {
                        failures += buildString {
                            append("$modeName/$pattern кадр $i: ")
                            if (dX > tolerance) append("x=${s.x} vs $expX; ")
                            if (dY > tolerance) append("y=${s.y} vs $expY; ")
                            if (dVy > 1e-4) append("vy=${s.vy} vs $expVy; ")
                        }
                    }
                }
                if ((if (s.grounded) 1 else 0) != expG) {
                    if (failures.size < 12) failures += "$modeName/$pattern кадр $i: grounded=${s.grounded} vs ${expG == 1}"
                }
                if (s.gravityDir != expGd.toDouble()) {
                    if (failures.size < 12) failures += "$modeName/$pattern кадр $i: gravityDir=${s.gravityDir} vs $expGd"
                }
            }
        }

        if (failures.isNotEmpty()) {
            fail("Физика разошлась с эталоном (${failures.size}+ расхождений, проверено $checkedFrames кадров):\n" +
                failures.joinToString("\n"))
        }

        println("Физика совпала с эталоном: $checkedFrames кадров, допуск $tolerance px")
    }

    @Test
    fun `темп масштабирует импульс и гравитацию согласованно`() {
        // k = bpm/128; jumpImpulse ∝ k, gravity ∝ k² — высота прыжка в блоках не меняется
        val t = com.arsi.kubik.physics.Tempo.forBpm(192.0)  // k = 1.5
        assertTrue(kotlin.math.abs(t.k - 1.5) < 1e-12)
        assertTrue(kotlin.math.abs(t.jumpImpulse - PhysicsConfig.JUMP_IMPULSE * 1.5) < 1e-9)
        assertTrue(kotlin.math.abs(t.gravity - PhysicsConfig.GRAVITY * 1.5 * 1.5) < 1e-9)

        // BPM вне диапазона зажимается, как в applyTempo
        assertTrue(com.arsi.kubik.physics.Tempo.forBpm(10.0).bpm == 60.0)
        assertTrue(com.arsi.kubik.physics.Tempo.forBpm(999.0).bpm == 300.0)
    }

    private fun initialState(mode: String): PlayerState = PlayerState(
        mode = when (mode) {
            "cube" -> PlayerMode.CUBE
            "ship" -> PlayerMode.SHIP
            "ball" -> PlayerMode.BALL
            "ufo" -> PlayerMode.UFO
            "robot" -> PlayerMode.ROBOT
            "spider" -> PlayerMode.SPIDER
            "wave" -> PlayerMode.WAVE
            "swing" -> PlayerMode.SWING
            else -> error("неизвестный режим: $mode")
        }
    )

    /** Те же паттерны, что в ref/harness.js — иначе сравниваем разные сценарии. */
    private fun holdFor(pattern: String, i: Int): Boolean = when (pattern) {
        "pulse8" -> (i % 16) < 8
        "pulse20" -> (i % 40) < 20
        "tap3" -> (i % 24) < 3
        "hold" -> true
        "idle" -> false
        "jitter" -> ((i * 7) % 13) < 6
        else -> error("неизвестный паттерн: $pattern")
    }
}
