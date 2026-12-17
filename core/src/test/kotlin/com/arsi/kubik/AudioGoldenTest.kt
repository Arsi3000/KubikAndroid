package com.arsi.kubik

import com.arsi.kubik.audio.BeatClock
import com.arsi.kubik.audio.SfxSynth
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ ЗВУКА И ЧАСОВ БИТА.
 *
 * Два эталона, оба сняты исполнением НАСТОЯЩЕГО JS через `node:vm`:
 *  - `sfx-reference.json` — PCM эффектов `sfx()` из `01-music/01-music.js`;
 *  - `beat-reference.json` — значения `getLevelBeat` / `getBeatFloat` по кадрам.
 *
 * Смысл тот же, что у теста физики: числа в порте обязаны совпасть с браузером.
 * Для звука это единственный способ проверить синтез, не слушая его.
 */
class AudioGoldenTest {

    private val tolerance = 1e-9

    private fun load(name: String): JsonArray {
        val s = javaClass.getResourceAsStream("/$name") ?: fail("не найден $name в test/resources")
        return s.bufferedReader().use { Gson().fromJson(it, JsonArray::class.java) }
    }

    // ---------------------------------------------------------------- звук

    @Test
    fun `звуковые эффекты совпадают с оригинальным WebAudio по сэмплам`() {
        val cases = load("sfx-reference.json")
        assertTrue(cases.size() >= 10, "эталон подозрительно мал: ${cases.size()}")

        for (el in cases) {
            val c = el.asJsonObject
            val name = c.get("name").asString
            val type = c.get("type").asString
            val arg = c.get("arg").asInt

            val pcm = SfxSynth.render(type, arg)
            val dec = c.getAsJsonObject("decimation")
            val originalLength = dec.get("originalLength").asInt
            val storedLength = dec.get("storedLength").asInt

            assertEquals(originalLength, pcm.size, "$name · длина PCM")
            val reduced = SfxSynth.decimate(pcm, storedLength)
            val expected = c.getAsJsonArray("pcm")
            assertEquals(expected.size(), reduced.size, "$name · длина после прореживания")

            for (i in 0 until expected.size()) {
                val want = expected[i].asDouble
                val got = reduced[i]
                assertTrue(
                    abs(got - want) <= 1e-6,
                    "$name · сэмпл $i: ожидалось $want, получено $got",
                )
            }
        }
    }

    @Test
    fun `длительности эффектов совпадают с эталоном`() {
        for (el in load("sfx-reference.json")) {
            val c = el.asJsonObject
            val dur = c.get("duration").asDouble
            val n = SfxSynth.sampleCount(c.get("type").asString, c.get("arg").asInt)
            assertEquals((dur * SfxSynth.SAMPLE_RATE).toInt(), n, "${c.get("name")} · сэмплов")
        }
    }

    // ---------------------------------------------------------------- часы

    @Test
    fun `часы бита совпадают с оригиналом по кадрам`() {
        val cases = load("beat-reference.json")
        assertTrue(cases.size() >= 20, "эталон подозрительно мал: ${cases.size()}")

        for (el in cases) {
            val c = el.asJsonObject
            val name = c.get("name").asString
            val input = c.getAsJsonObject("input")
            val setup = input.getAsJsonObject("setup")
            val expected = c.getAsJsonObject("expected")

            val musicV2 = expected.get("musicV2")?.asBoolean ?: true
            val audio = setup.get("audio")
            val hasAudio = audio != null && !audio.isJsonNull

            val clock = BeatClock(
                levelBpm = setup.get("bpm").asDouble,
                trackClockEnabled = musicV2,
                musicBpm = setup.get("bpm").asDouble,
            )
            // третья ветка: часы AudioContext (в сценариях она либо есть, либо нет)
            clock.ctxPresent = expected.get("ctxPresent")?.asBoolean ?: false
            clock.isPlaying = clock.ctxPresent
            val noBpm = setup.get("noBpm")?.asBoolean ?: false
            if (hasAudio) {
                clock.startLevel(if (noBpm) null else setup.get("bpm")?.asDouble, hasAudio = true)
            } else {
                clock.stopLevel()
            }

            val beats = expected.getAsJsonArray("beats")
            val commands = input.getAsJsonArray("commands")
            assertEquals(beats.size(), commands.size(), "$name · число кадров")

            var track = if (hasAudio) {
                val a = audio.asJsonObject
                BeatClock.TrackState(
                    readyState = a.get("readyState").asInt,
                    duration = a.get("duration")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0,
                    currentTime = a.get("currentTime").asDouble,
                    paused = a.get("paused")?.asBoolean ?: false,
                )
            } else null

            val initial = track

            for (i in 0 until commands.size()) {
                val cmd = commands[i].asJsonObject
                // команда паузы/резюма трека — как pauseLevelAudio()/resumeLevelAudio()
                when (cmd.get("action")?.takeIf { !it.isJsonNull }?.asString) {
                    "pause" -> track = track?.copy(paused = true)
                    "resume" -> track = track?.copy(paused = false)
                    // перезапуск уровня: как ensureLevelAudio — сброс накопления, новый трек
                    "restart" -> { clock.startLevel(clock.levelBpm, hasAudio = hasAudio); track = initial }
                    "ensure" -> {
                        val lvlBpm = cmd.getAsJsonObject("level")?.get("bpm")?.asDouble ?: clock.levelBpm
                        clock.startLevel(lvlBpm, hasAudio = hasAudio); track = initial
                    }
                    "stop" -> clock.stopLevel()
                }
                // время трека и состояние «на паузе» меняются от кадра к кадру
                cmd.get("currentTime")?.takeIf { !it.isJsonNull }?.let { ct ->
                    track = track?.copy(currentTime = ct.asDouble)
                }
                cmd.get("paused")?.takeIf { !it.isJsonNull }?.let { p ->
                    track = track?.copy(paused = p.asBoolean)
                }
                cmd.get("readyState")?.takeIf { !it.isJsonNull }?.let { r ->
                    track = track?.copy(readyState = r.asInt)
                }
                cmd.get("ctxTime")?.takeIf { !it.isJsonNull }?.let { ct -> clock.ctxTime = ct.asDouble }
                val dt = cmd.get("dt")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                val want = beats[i].takeIf { !it.isJsonNull }?.asDouble
                val got: Double? = when (cmd.get("call")?.asString ?: "getLevelBeat") {
                    "getBeatFloat" -> clock.beatFloat(track)
                    else -> clock.beat(dt, track)
                }
                if (want == null) {
                    // оригинала вернул null (трека нет) — порт обязан вернуть null же
                    assertTrue(got == null, "$name · кадр $i: ожидался null, получено $got")
                } else {
                    assertTrue(got != null, "$name · кадр $i: ожидалось $want, получен null")
                    assertTrue(abs(got - want) <= 1e-9, "$name · кадр $i: ожидалось $want, получено $got")
                }
            }

            expected.get("fallbackBeat")?.takeIf { !it.isJsonNull }?.let { fb ->
                assertTrue(abs(clock.fallbackBeat - fb.asDouble) <= 1e-9,
                    "$name · fallbackBeat: ожидалось ${fb.asDouble}, получено ${clock.fallbackBeat}")
            }
            val expBpm = expected.get("levelBpm")
            if (expBpm == null || expBpm.isJsonNull) {
                assertTrue(clock.levelBpm == null, "$name · levelBpm должен быть null")
            } else {
                assertTrue(abs((clock.levelBpm ?: Double.NaN) - expBpm.asDouble) <= 1e-9, "$name · levelBpm")
            }
        }
    }

    // ---------------------------------------------------------------- WAV

    @Test
    fun `WAV собирается правильно и играется движком`() {
        val wav = com.arsi.kubik.audio.WavWriter.wav("jump")
        // заголовок RIFF/WAVE PCM моно 44100 16 бит
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("fmt ", String(wav, 12, 4))
        assertEquals("data", String(wav, 36, 4))
        val n = com.arsi.kubik.audio.SfxSynth.sampleCount("jump")
        assertEquals(44 + n * 2, wav.size, "размер файла = заголовок + сэмплы")
        // размер данных в заголовке должен совпадать с фактическим
        val dataBytes = (wav[40].toInt() and 0xFF) or ((wav[41].toInt() and 0xFF) shl 8) or
            ((wav[42].toInt() and 0xFF) shl 16) or ((wav[43].toInt() and 0xFF) shl 24)
        assertEquals(n * 2, dataBytes)
        // первый сэмпл jump = 0.12 → 3932 в 16-бит
        val first = (wav[44].toInt() and 0xFF) or ((wav[45].toInt() and 0xFF) shl 8)
        assertEquals(3932, first)
    }

    @Test
    fun `перегруз за границей не превращается в треск`() {
        assertEquals(32767, com.arsi.kubik.audio.WavWriter.toPcm16(2.5))
        assertEquals(-32767, com.arsi.kubik.audio.WavWriter.toPcm16(-2.5))
        assertEquals(0, com.arsi.kubik.audio.WavWriter.toPcm16(0.0))
    }
}
