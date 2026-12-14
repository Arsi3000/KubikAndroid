package com.arsi.kubik.level

data class LevelObject(
    val type: String, val beat: Double,
    val height: Int? = null, val y: Int? = null, val color: String? = null,
    val mode: String? = null, val flip: Boolean? = null,
    val artId: Int? = null, val id: Int? = null,
    /** `v` из оригинала: ярус/высота объекта (у platform — высота полки). */
    val v: Double? = null,
    /** `w` из оригинала: ширина в блоках (platform, arrow_block, chain_block). */
    val w: Double? = null,
    /** Ковёр шипов: от какого бита (`spike_carpet`). */
    val fromBeat: Double? = null,
    /** Ковёр шипов: до какого бита. */
    val toBeat: Double? = null,
    /** Радиус вращения (`gear`, `saw`). */
    val r: Double? = null,
)

data class Location(val name: String, val skyTop: String, val skyBottom: String,
                    val groundColor: String, val accent: String)
data class LevelData(val bpm: Int, val locations: List<Location>, val objects: List<LevelObject>)

/** JS mulberry32: Int arithmetic wraps, ushr matches >>>. */
class Mulberry32(seed: Long) {
    private var state = seed.toInt()
    private fun imul(a: Int, b: Int): Int = ((a.toLong() * b.toLong()) and 0xFFFFFFFFL).toInt()
    fun nextDouble(): Double {
        state += 0x6D2B79F5
        var t = imul(state xor (state ushr 15), 1 or state)
        t = (t + imul(t xor (t ushr 7), 61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
    }
}

private val presets = listOf(
    Location("ПУСТЫНЯ", "#3a2a1a", "#6b4f2a", "#8a6a3a", "#e8c9a0"),
    Location("ЛЕС", "#0f1a12", "#1e3320", "#2d4024", "#7fa650"),
    Location("ЗАВОД", "#0d1b2a", "#16304a", "#263d33", "#5fa8d3"),
    Location("ШКОЛА", "#1a1526", "#2c2340", "#3a3046", "#b58cff"),
)

/**
 * @param density плотность расстановки: 1.0 — базовая, больше — шаг между группами короче
 *   (уровни сложнее). Умолчание 1.0 оставляет золотые эталоны генератора нетронутыми.
 */
fun generateLevelData(seed: Long, beats: Int = 64, density: Double = 1.0): LevelData {
    require(density > 0.0) { "плотность должна быть положительной: $density" }
    val random = Mulberry32(seed)
    fun rnd(a: Double, b: Double) = a + random.nextDouble() * (b - a)
    val objects = mutableListOf<LevelObject>()
    fun push(type: String, beat: Double, height: Int? = null, y: Int? = null,
             color: String? = null, mode: String? = null, flip: Boolean? = null,
             artId: Int? = null, id: Int? = null) {
        // JS Math.round for positive and negative finite values (ties toward +infinity).
        val rounded = kotlin.math.floor(beat * 4 + 0.5) / 4
        objects += LevelObject(type, rounded, height, y, color, mode, flip, artId, id)
    }
    var beat = 3.0
    var phase = "cube"
    while (beat < beats - 2) {
        val seg = rnd(4.0, 7.0) / density
        if (phase == "cube") {
            val n = 1 + kotlin.math.floor(rnd(0.0, 2.0)).toInt()
            for (i in 0 until n) push("spike", beat + i * 1.5)
            if (random.nextDouble() < 0.25) push("block", beat + n * 1.5 + 0.5, height = 1 + kotlin.math.floor(rnd(1.0, 4.0)).toInt())
            if (random.nextDouble() < 0.35) push("orb", beat + seg * 0.5, color = listOf("yellow", "blue", "red")[kotlin.math.floor(rnd(0.0, 3.0)).toInt()], y = 160)
            if (beat > 8 && random.nextDouble() < 0.3) { push("portal", beat + seg, mode = "ship"); phase = "ship" }
        } else if (phase == "ship") {
            for (i in 0 until 2) push("spike", beat + i * 2, y = if (random.nextDouble() < 0.5) 0 else 300, flip = random.nextDouble() < 0.5)
            if (random.nextDouble() < 0.35) push("coin", beat + seg * 0.5, artId = 1 + kotlin.math.floor(rnd(0.0, 8.0)).toInt())
            if (beat > 14 && random.nextDouble() < 0.35) { push("portal", beat + seg, mode = "ball"); phase = "ball" }
            else if (random.nextDouble() < 0.3) { push("portal", beat + seg, mode = "cube"); phase = "cube" }
        } else {
            for (i in 0 until 2) push("spike", beat + i * 1.5, y = if (i % 2 == 0) 0 else 300, flip = i % 2 == 0)
            if (random.nextDouble() < 0.4) { push("portal", beat + seg, mode = "cube"); phase = "cube" }
        }
        if (random.nextDouble() < 0.2) push("coin", beat + rnd(0.0, seg), artId = 1 + kotlin.math.floor(rnd(0.0, 8.0)).toInt())
        beat += seg
    }
    push("relic", beats - 1.5, id = 1 + kotlin.math.floor(rnd(0.0, 6.0)).toInt())
    return LevelData(128, presets.toList(), objects)
}
