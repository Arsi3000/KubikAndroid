package com.arsi.kubik.level

/**
 * Четыре уровня игры — порт `GD_LEVELS` и `levelProfile()` из `12-levels.js:9-62`.
 *
 * В оригинале уровень 0 — ручная карта (`LEVEL_DATA`), уровни 1-3 собираются генератором
 * с разными профилями сложности. В порте ручной карты нет вовсе: все четыре строятся
 * генератором, но с сидами и длиной оригинала. Это осознанное отличие, и оно записано
 * в граблях: содержание уровня 0 у нас не совпадает с веб-версией, совпадают только
 * метаданные (имя, сложность, длина).
 *
 * ## Чего здесь нет и почему
 *
 * **BPM у всех уровней 128.** В оригинале 112 / 104 / 144 / 124, и под каждый BPM
 * свой mp3. У нас музыка синтезируется кодом (`MusicSynth`) с жёстко зашитыми 128 BPM
 * и лупом 224 восьмых (52,5 с). Поставить уровню 144 BPM и оставить трек на 128 —
 * значит сбить синхронизацию удара и бита, то есть сломать то, ради чего музыка писалась.
 * Поэтому темп один, а сложность задаётся длиной, сидом и плотностью. Разные BPM —
 * отдельная задача: параметризовать синтез (период лупа зависит от BPM) и проверить
 * эталоном, что удар по-прежнему совпадает с битом.
 */
data class LevelMeta(
    val id: String,
    val name: String,
    val subtitle: String,
    val diff: String,
    /** Индекс локации — по нему берётся палитра. */
    val loc: Int,
    val bpm: Int,
    /** Сколько бит в уровне (`beats` из `levelProfile`). */
    val beats: Int,
    /** Сид генератора (`seed` из `levelProfile`). */
    val seed: Long,
    /** Плотность расстановки: 1.0 — как в базовом генераторе, выше — теснее. */
    val density: Double = 1.0,
) {
    /** Сколько секунд идёт уровень при своём BPM. */
    val seconds: Double get() = beats * 60.0 / bpm
}

object LevelSet {

    /**
     * Порядок и метаданные — дословно из `GD_LEVELS` (`12-levels.js:9-14`),
     * длина и сид — из `levelProfile` (`12-levels.js:59-62`).
     */
    val LEVELS: List<LevelMeta> = listOf(
        LevelMeta("dust", "ПУСТЫНЯ", "разминка", "Легко", loc = 0, bpm = 112, beats = 150, seed = 1301, density = 1.00),
        LevelMeta("pochinki", "ЛЕС", "плотнее", "Средне", loc = 1, bpm = 104, beats = 178, seed = 2207, density = 1.15),
        LevelMeta("military", "ЗАВОД", "жёстко", "Сложно", loc = 2, bpm = 144, beats = 175, seed = 3313, density = 1.30),
        LevelMeta("school", "ШКОЛА", "финал", "Босс", loc = 3, bpm = 124, beats = 185, seed = 4429, density = 1.45),
    )

    fun byId(id: String): LevelMeta? = LEVELS.firstOrNull { it.id == id }

    fun indexOf(id: String): Int = LEVELS.indexOfFirst { it.id == id }

    fun hasNext(index: Int): Boolean = index + 1 < LEVELS.size

    /** Данные уровня для загрузчика: генератор + палитра своей локации. */
    fun generate(index: Int): LevelData {
        val meta = LEVELS.getOrElse(index) { LEVELS[0] }
        // Объекты — порт настоящего генератора оригинала (OriginalGen), а не демо-генератор.
        val palette = generateLevelData(meta.seed, beats = meta.beats).locations
        return LevelData(
            bpm = meta.bpm,
            locations = listOf(palette[meta.loc.coerceIn(0, palette.size - 1)]),
            objects = OriginalGen.objects(LevelSet.LEVELS.indexOf(meta)),
        )
    }
}
