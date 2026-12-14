package com.arsi.kubik.render

/**
 * Сцена этапа 2: полоса препятствий, собранная из блоков, плюс дальний декоративный слой.
 *
 * Зачем своя сцена, а не уровень из генератора: рендер надо проверить до того, как
 * появится формат уровня. Сцена детерминирована (никакого random), чтобы кадр
 * сравнения был одинаковым от запуска к запуску.
 */
object DemoScene {

    const val BRICK: Float = 44f          // единица блока игры (CONFIG.blockUnit)
    const val TRACK_LENGTH: Float = 5200f

    /** Земля: сплошная полоса из блоков. Плитка шириной 44 px, как в игре. */
    fun floor(from: Float = -400f, to: Float = TRACK_LENGTH): List<Brick> {
        val out = ArrayList<Brick>(((to - from) / BRICK).toInt() + 2)
        var x = from
        while (x < to) {
            val band = ((x / BRICK).toInt() and 3)
            val shade = 0.10f + band * 0.012f
            out += Brick(
                x = x, y = -BRICK, w = BRICK, h = BRICK, z = 0f, depthZ = 60f,
                r = 0.16f, g = shade + 0.22f, b = 0.34f + band * 0.02f, a = 1f,
            )
            x += BRICK
        }
        return out
    }

    /**
     * Препятствия: чередование высоких блоков и низких «шипов» через равный шаг.
     * Позиции привязаны к сетке блоков — как в настоящем уровне.
     */
    fun obstacles(): List<Brick> {
        val out = ArrayList<Brick>()
        var i = 0
        var x = 700f
        while (x < TRACK_LENGTH - 300f) {
            val kind = i % 3
            when (kind) {
                0 -> { // столб высотой 3 блока
                    for (k in 0 until 3) out += block(x, k * BRICK, BRICK, BRICK, PALETTE_BLOCK)
                }
                1 -> { // два блока уступом
                    out += block(x, 0f, BRICK * 2f, BRICK, PALETTE_BLOCK)
                    out += block(x + BRICK, BRICK, BRICK, BRICK, PALETTE_BLOCK)
                }
                else -> { // «шип» — узкий и высокий
                    out += block(x + BRICK / 4f, 0f, BRICK / 2f, BRICK * 1.5f, PALETTE_SPIKE)
                }
            }
            x += BRICK * 6
            i++
        }
        return out
    }

    /**
     * Дальний план: сплошная стена плит на глубине. В физике не участвует — даёт
     * ощущение объёма и параллакс при движении камеры.
     *
     * Плиты стыкуются без щелей: разрозненные коробки в пустоте читались как мусор,
     * а не как «где-то далеко». Высота гуляет по сетке — получается силуэт застройки.
     */
    fun background(toX: Double = TRACK_LENGTH.toDouble(), palette: Palette = Palette.DEFAULT): List<Brick> {
        val out = ArrayList<Brick>()
        val z = 1100f
        var x = -800f
        var i = 0
        while (x < toX) {
            val h = BRICK * (5 + (i % 4) * 2)      // 220..396 px, от пола вверх
            // Дальний план — небо локации, притемнённое: он должен читаться как «далеко»,
            // а не спорить яркостью с трассой.
            val far = palette.shade(palette.sky(0.75f), 0.62f + (i % 3) * 0.04f)
            out += Brick(
                x = x, y = -BRICK, w = BRICK * 4f, h = h, z = z, depthZ = 120f,
                r = far[0], g = far[1], b = far[2], a = 1f,
            )
            x += BRICK * 4f
            i++
        }
        return out
    }

    private fun block(x: Float, y: Float, w: Float, h: Float, c: FloatArray) = Brick(
        x = x, y = y, w = w, h = h, z = 0f, depthZ = 36f,
        r = c[0], g = c[1], b = c[2], a = 1f,
    )

    private val PALETTE_BLOCK = floatArrayOf(0.22f, 0.62f, 0.95f)
    private val PALETTE_SPIKE = floatArrayOf(0.95f, 0.35f, 0.30f)

    /**
     * Масса под полом. Без неё трасса выглядит как доска, висящая в пустоте:
     * под плитами пола сразу чёрный фон. Здесь — тёмная толща вниз на 600 px,
     * крупными блоками, чтобы не тратить инстансы впустую.
     */
    fun groundMass(
        toX: Double = (TRACK_LENGTH + 200f).toDouble(),
        palette: Palette = Palette.DEFAULT,
    ): List<Brick> {
        val out = ArrayList<Brick>()
        val blockW = BRICK * 10f      // 440 px
        val mass = palette.shade(palette.ground, 0.42f)
        var x = -800f
        while (x < toX) {
            out += Brick(
                x = x, y = -BRICK - 600f, w = blockW, h = 600f, z = 0f, depthZ = 0f,
                r = mass[0], g = mass[1], b = mass[2], a = 1f,
            )
            x += blockW
        }
        return out
    }

    /**
     * Блок игрока. Рисуется тем же вызовом, что и уровень — это и даёт один draw call.
     * z отрицательный: игрок ближе плоскости трассы и перекрывает её собой.
     */
    fun player(px: Float, py: Float) = Brick(
        x = px - BRICK / 2f, y = py, w = BRICK, h = BRICK, z = -20f, depthZ = 40f,
        r = 1f, g = 0.78f, b = 0.16f, a = 1f,
    )
}
