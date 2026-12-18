package com.arsi.kubik

import com.arsi.kubik.audio.MusicLayers
import com.arsi.kubik.audio.MusicLayers.LayerState
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Слои музыки и интенсивность против эталона, снятого с настоящего 01-music.js.
 *
 * Эталон `layers-reference.json` (36 сценариев, шаг 50 мс) получен прогоном
 * оригинального кода через node:vm с WebAudio-заглушкой, считающей огибающие.
 * Тест повторяет тот же порядок, что и `tools/layers/scenario-runner.js`:
 *  1. на каждом шаге t = 50, 100, ... мс сначала применяются события с at <= t;
 *  2. затем вызывается updateLayers (если был init);
 *  3. затем сэмплируются огибающие и master;
 *  4. в snapshot безусловно вызывается getIntensity.
 *
 * Звук не слушаем — сверяем только числа.
 */
class MusicLayersGoldenTest {

    private val tolerance = 1e-5

    private fun root(name: String): JsonObject {
        val s = MusicLayersGoldenTest::class.java.getResourceAsStream("/$name") ?: fail("нет эталона $name")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun json(v: Number): Double = v.toDouble()

    /** Один шаг прогона: все слои, master и intensity в момент t. */
    private data class Snapshot(
        val beat: Double,
        val layers: Map<String, LayerSnap>,
        val masterGain: Double?,
        val userVolume: Double,
        val muted: Boolean,
        val intensity: MusicLayers.Intensity,
        val timers: List<String>,
    )

    private data class LayerSnap(
        val enabled: Boolean,
        val base: Double,
        val target: Double,
        val envelope: Double,
        val tau: Double?,
        val timerUntilBeat: Int?,
        val timerBase: Double?,
    )

    private fun layerSnap(s: LayerState, envelope: Double): LayerSnap {
        val seg = s.tau
        return LayerSnap(
            enabled = envelope > 0.001,
            base = round6(s.base),
            target = round6(s.currentTarget),
            envelope = round6(maxOf(0.0, minOf(1.0, envelope))),
            tau = if (seg == null) null else round6(seg),
            timerUntilBeat = s.untilBeat,
            timerBase = s.timerBase?.let { round6(it) },
        )
    }

    private fun round6(v: Double): Double = Math.round(v * 1e6) / 1e6

    private fun args(json: JsonArray): List<Any?> = json.map { el ->
        when {
            el.isJsonNull -> null
            el.isJsonPrimitive && el.asJsonPrimitive.isString -> el.asString
            el.isJsonPrimitive && el.asJsonPrimitive.isBoolean -> el.asBoolean
            el.isJsonPrimitive && el.asJsonPrimitive.isNumber -> el.asDouble
            el.isJsonArray -> args(el.asJsonArray)
            else -> el.asString
        }
    }

    private fun num(v: Any?): Double = (v as? Number)?.toDouble() ?: fail("expected number, got $v")

    /**
     * Прогон одного сценария: реконструируем вход для MessageLayers.State
     * так же, как scenario-runner.js реконструирует его для MusicEngine.
     */
    private fun runScenario(sc: JsonObject): List<Snapshot> {
        val setup = sc.getAsJsonObject("setup")
        val init = setup.get("init")?.asBoolean ?: true
        val bpm = setup.get("bpm").asDouble

        val state = MusicLayers.State(bpm = bpm, initialized = init)
        if (init) {
            state.startTime = 0.0   // e.start(0, 0) в раннере
        }

        val events = sc.getAsJsonArray("script").mapIndexed { i, el ->
            val e = el.asJsonObject
            Triple(e.get("atSec").asDouble, i, e)
        }.sortedWith(compareBy({ it.first }, { it.second }))

        fun apply(ev: JsonObject) {
            val action = ev.get("action").asString
            val a = args(ev.getAsJsonArray("args"))
            val at = ev.get("atSec").asDouble
            when (action) {
                "setLayer" -> state.setLayer(
                    name = a[0] as String,
                    target = num(a[1]),
                    nowSec = at,
                    atBeat = a.getOrNull(2) as? Double,
                    fadeBeats = a.getOrNull(3)?.let { num(it) } ?: 0.25,
                )
                "pulseLayer" -> state.pulseLayer(
                    name = a[0] as String,
                    beats = a.getOrNull(1)?.let { num(it) } ?: 2.0,
                    target = a.getOrNull(2)?.let { num(it) } ?: 1.0,
                    nowSec = at,
                )
                "resetLayers" -> state.resetLayers(at)
                "updateLayers" -> state.updateLayers(at)
                "setLayerGain" -> state.setLayerGain(a[0] as String, num(a[1]), at)
                "setVolume" -> state.setVolume(num(a[0]))
                "setMuted" -> state.setMuted(a[0] as Boolean)
                "setBPM" -> state.bpm = num(a[0])
                "setPlaying" -> state.isPlaying = a[0] as Boolean
                "setBands" -> {
                    val b = a[0] as List<*>
                    state.setBands((b[0] as Number).toInt(), (b[1] as Number).toInt(), (b[2] as Number).toInt())
                }
                "stingerDeath", "getIntensity" -> Unit  // стэнгер в master, на слои не влияет
                else -> fail("неизвестное действие $action")
            }
        }

        val steps = sc.getAsJsonArray("steps")
        val out = mutableListOf<Snapshot>()

        // Раннер сначала делает snapshot(0) ДО всех событий (t=0, beat=0).
        fun take(t: Double): Snapshot {
            val volumes = state.sampleLayers(t)
            val master = if (init) round6(state.masterGain()) else null
            val intensity = state.getIntensity(t)
            return Snapshot(
                beat = round6(state.beatFloat(t)),
                layers = if (init) MusicLayers.LAYERS.associateWith { name ->
                    layerSnap(state.layers.getValue(name), volumes[name])
                } else emptyMap(),
                masterGain = master,
                userVolume = round6(state.userVolume),
                muted = state.muted,
                intensity = intensity,
                timers = MusicLayers.LAYERS.filter { state.timers.containsKey(it) },
            )
        }

        out += take(0.0)

        var evIdx = 0
        var prevT = 0.0
        for (el in steps) {
            val step = el.asJsonObject
            val t = step.get("tSec").asDouble
            if (t == 0.0) continue // уже сняли до событий
            var lastEventAt = prevT
            while (evIdx < events.size && events[evIdx].first <= t + 1e-9) {
                val ev = events[evIdx++]
                lastEventAt = ev.first
                apply(ev.third)
            }
            // В раннере updateLayers() зовётся при prevT/ev.at, ДО rec.clock.time = t.
            if (init) state.updateLayers(lastEventAt)
            out += take(t)
            prevT = t
        }
        return out
    }

    private fun checkIntensity(label: String, want: JsonObject, got: MusicLayers.Intensity) {
        assertEquals(json(want.get("bass").asNumber), round6(got.bass), tolerance, "$label · bass")
        assertEquals(json(want.get("mid").asNumber), round6(got.mid), tolerance, "$label · mid")
        assertEquals(json(want.get("high").asNumber), round6(got.high), tolerance, "$label · high")
        assertEquals(json(want.get("beatPulse").asNumber), round6(got.beatPulse), tolerance, "$label · beatPulse")
    }

    @Test
    fun `слои музыки и интенсивность совпадают с оригиналом по шагам`() {
        val ref = root("layers-reference.json")
        assertEquals("kubik-layers-reference/1", ref.get("format").asString)
        val scenarios = ref.getAsJsonArray("scenarios")
        assertEquals(ref.get("scenarioCount").asInt, scenarios.size())

        var stepsChecked = 0
        for (el in scenarios) {
            val sc = el.asJsonObject
            val id = sc.get("id").asString
            val expectedSteps = sc.getAsJsonArray("steps")
            val gotSteps = runScenario(sc)
            assertEquals(expectedSteps.size(), gotSteps.size, "$id · число шагов")

            for (i in 0 until expectedSteps.size()) {
                val want = expectedSteps[i].asJsonObject
                val got = gotSteps[i]
                val tag = "$id · шаг $i (t=${want.get("tSec")})"

                assertEquals(json(want.get("beat").asNumber), got.beat, tolerance, "$tag · beat")

                val wantLayers = want.getAsJsonObject("layers")
                if (wantLayers == null || wantLayers.isJsonNull) {
                    assertTrue(got.layers.isEmpty() || got.masterGain == null, "$tag · до init слоёв нет")
                } else {
                    for (name in MusicLayers.LAYERS) {
                        val wl = wantLayers.getAsJsonObject(name) ?: continue
                        val gl = got.layers.getValue(name)
                        assertEquals(wl.get("enabled").asBoolean, gl.enabled, "$tag · $name enabled")
                        assertEquals(json(wl.get("base").asNumber), gl.base, tolerance, "$tag · $name base")
                        assertEquals(json(wl.get("target").asNumber), gl.target, tolerance, "$tag · $name target")
                        assertEquals(json(wl.get("envelope").asNumber), gl.envelope, tolerance, "$tag · $name envelope")
                        val wt = wl.get("tau")
                        if (wt == null || wt.isJsonNull) {
                            assertEquals(null, gl.tau, "$tag · $name tau")
                        } else {
                            assertTrue(gl.tau != null, "$tag · $name tau должен быть")
                            assertEquals(json(wt.asNumber), gl.tau, tolerance, "$tag · $name tau")
                        }
                        val wu = wl.get("timerUntilBeat")
                        if (wu == null || wu.isJsonNull) {
                            assertEquals(null, gl.timerUntilBeat, "$tag · $name timerUntilBeat")
                        } else {
                            assertEquals(wu.asInt, gl.timerUntilBeat, "$tag · $name timerUntilBeat")
                        }
                        val wb = wl.get("timerBase")
                        if (wb == null || wb.isJsonNull) {
                            assertEquals(null, gl.timerBase, "$tag · $name timerBase")
                        } else {
                            assertEquals(json(wb.asNumber), gl.timerBase!!, tolerance, "$tag · $name timerBase")
                        }
                    }
                }

                val wm = want.getAsJsonObject("master")
                assertEquals(json(wm.get("userVolume").asNumber), got.userVolume, tolerance, "$tag · userVolume")
                assertEquals(wm.get("muted").asBoolean, got.muted, "$tag · muted")
                val wg = wm.get("gain")
                if (wg == null || wg.isJsonNull) {
                    assertEquals(null, got.masterGain, "$tag · master до init")
                } else {
                    assertEquals(json(wg.asNumber), got.masterGain!!, tolerance, "$tag · master gain")
                }

                checkIntensity(tag, want.getAsJsonObject("intensity"), got.intensity)

                val wantTimers = want.getAsJsonArray("timers").map { it.asString }
                assertEquals(wantTimers, got.timers, "$tag · timers")
                stepsChecked++
            }
        }
        assertTrue(stepsChecked >= 700, "слишком мало проверенных шагов: $stepsChecked")
        println("MusicLayersGoldenTest: сценариев ${scenarios.size()}, шагов $stepsChecked")
    }

    @Test
    fun `тау для импульса ровно 0_0390625 а для сброса 0_02`() {
        val st = MusicLayers.State()
        st.setLayer("kick", 0.0, nowSec = 0.0)
        assertEquals(0.0390625, st.layers.getValue("kick").tau!!, tolerance)
        st.resetLayers(0.0)
        assertEquals(0.02, st.layers.getValue("kick").tau!!, tolerance)
    }

    @Test
    fun `мастер хранит громкость при mute и клампит вход`() {
        val st = MusicLayers.State()
        st.setVolume(2.0)
        assertEquals(1.0, st.userVolume, tolerance)
        st.setVolume(-1.0)
        assertEquals(0.0, st.userVolume, tolerance)
        st.setVolume(0.6)
        st.setMuted(true)
        assertEquals(0.0, st.masterGain(), tolerance)
        st.setMuted(false)
        assertEquals(0.6, st.masterGain(), tolerance)
    }
}
