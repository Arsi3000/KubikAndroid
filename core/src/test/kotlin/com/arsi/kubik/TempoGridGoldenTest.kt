package com.arsi.kubik

import com.arsi.kubik.audio.TempoGrid
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * ЗОЛОТОЙ ТЕСТ БИТ-СЕТКИ ПО BPM.
 *
 * Эталон снят прогоном настоящего `01-music.js` через node:vm:
 *  - `bpm-reference.json`   — дробь бита, шаг восьмой, частота нот (блоки beats8);
 *  - `music-tempos-reference.json` — блок `tempos` из `music-reference.json`:
 *    длина лупа в секундах и число сэмплов для всех пяти BPM.
 *
 * Важно: в эталоне `beatTimeSec`, `eighthSec` и `loop.seconds` округлены до
 * шести знаков, а сэмплы посчитаны из НЕокруглённой формулы. Поэтому дробные
 * поля сравниваются с допуском 1e-6, а сэмплы — как точное целое.
 */
class TempoGridGoldenTest {

    private val tolerance = 1e-6

    private fun loadObject(name: String): JsonObject {
        val s = javaClass.getResourceAsStream("/$name") ?: fail("нет эталона $name в test/resources")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun assertClose(actual: Double, expected: Double, what: String, bpm: Int) {
        assertTrue(
            abs(actual - expected) <= tolerance,
            "$what при $bpm BPM: получилось $actual, эталон $expected (допуск $tolerance)",
        )
    }

    @Test
    fun `сетка всех пяти BPM совпадает с эталоном музыки`() {
        val reference = loadObject("music-tempos-reference.json")
        val tempos = reference.getAsJsonArray("tempos")
        assertEquals(5, tempos.size(), "в эталоне должно быть ровно пять BPM")

        val seen = mutableSetOf<Int>()
        for (el in tempos) {
            val t = el.asJsonObject
            val bpm = t.get("bpm").asInt
            val tempo = t.getAsJsonObject("tempo")
            val loop = t.getAsJsonObject("loop")
            seen.add(bpm)

            val grid = TempoGrid.grid(bpm.toDouble())

            // 60 / BPM и 30 / BPM — из model эталона (01-music.js:10,103,247,418)
            assertClose(grid.beatSec, tempo.get("beatTimeSec").asDouble, "beatSec", bpm)
            assertClose(grid.eighthSec, tempo.get("eighthSec").asDouble, "eighthSec", bpm)
            assertClose(grid.eighthSec, tempo.get("eighthFloat").asDouble, "eighthFloat", bpm)

            // луп = 224 восьмых, секунды и сэмплы — из блока loop эталона
            assertEquals(224, loop.get("eighths").asInt, "число восьмых в лупе не меняется")
            assertEquals(224, TempoGrid.LOOP_EIGHTHS)
            assertClose(grid.loopSeconds, loop.get("seconds").asDouble, "loopSeconds", bpm)
            assertEquals(
                loop.get("samples44100").asLong,
                grid.loopSamples,
                "число сэмплов при $bpm BPM",
            )
            // остальные поля эталона — производные от 224, тоже обязаны сойтись
            assertEquals(loop.get("beats").asInt, 224 / 2)
            assertEquals(loop.get("barsOfFourBeats").asInt, 224 / 8)
            assertEquals(loop.get("eighthsUntilRepeat").asInt, 224)
        }

        assertEquals(setOf(128, 112, 104, 144, 124), seen, "набор BPM эталона")
    }

    @Test
    fun `шаг восьмой из bpm-reference совпадает с сеткой`() {
        // Второй эталон снят отдельным прогоном: beats8 дают sinceStartSec каждой восьмой.
        val cases = loadObject("bpm-reference.json").getAsJsonArray("scenarios")
        var checked = 0
        for (el in cases) {
            val c = el.asJsonObject
            if (c.get("group").asString != "beats8") continue
            val bpm = c.get("bpm").asInt
            val expectedStep = c.getAsJsonObject("data").get("eighthStepSec").asDouble
            assertClose(TempoGrid.eighthSec(bpm.toDouble()), expectedStep, "eighthStepSec", bpm)
            checked++
        }
        assertTrue(checked >= 5, "ожидали пять сценариев beats8, нашли $checked")
    }

    @Test
    fun `период лупа кратен всем внутренним циклам`() {
        // 16 (ударные и бас), 32 (сдвиг бара) и 7 (модуль гаммы лида)
        assertEquals(0, TempoGrid.LOOP_EIGHTHS % 16)
        assertEquals(0, TempoGrid.LOOP_EIGHTHS % 32)
        assertEquals(0, (TempoGrid.LOOP_EIGHTHS / 32) % 7)
    }

    @Test
    fun `некорректный BPM приводится к базовому 128`() {
        assertEquals(128.0, TempoGrid.sanitize(0.0))
        assertEquals(128.0, TempoGrid.sanitize(Double.NaN))
        assertEquals(60.0, TempoGrid.sanitize(30.0))
        assertEquals(300.0, TempoGrid.sanitize(500.0))
    }
}
