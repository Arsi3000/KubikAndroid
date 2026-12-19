package com.arsi.kubik.render

import com.arsi.kubik.physics.PlayerMode

/**
 * Одна 3D-модель героя из набора ассетов.
 *
 * [size] — во сколько пикселей мира вписывать наибольший габарит модели
 * (CONFIG.playerSize / DemoScene.BRICK = 44 px); [liftY] — подъём центра по Y.
 */
data class HeroModel(
    val key: String,
    val file: String,
    val title: String,
    val size: Float,
    val liftY: Float = 0f,
    val credit: String,
    val url: String,
)

/**
 * Каталог настоящих 3D-героев: какой файл какому режиму игрока относится,
 * какого размера он в мире и кого указать в экране «Авторы».
 *
 * Модели, которых в наборе нет (UFO, ROBOT, WAVE, SWING, BALL), остаются
 * на плоской отрисовке — forMode() для них честно возвращает null.
 */
object Hero3DModels {

    private val CUBE = HeroModel(
        key = "cube",
        file = "models/hero_cube.kmesh",
        title = "Куб",
        size = 44f,
        liftY = 0f,
        credit = "Alex gt, CC-BY 4.0, Sketchfab",
        url = "https://sketchfab.com/3d-models/hero-x-hero-fan-made-cube-0c4065b52e19494da25f615bce2c6f95",
    )

    private val BUNNY = HeroModel(
        key = "bunny",
        file = "models/hero_bunny.kmesh",
        title = "Кролик",
        size = 44f,
        liftY = 0f,
        credit = "Quaternius, CC0, quaternius.com",
        url = "https://quaternius.com/packs/platformergame.html",
    )

    private val SPIDER = HeroModel(
        key = "spider",
        file = "models/hero_spider.kmesh",
        title = "Паук",
        size = 44f,
        liftY = 0f,
        credit = "Quaternius, CC0, quaternius.com",
        url = "https://quaternius.com/packs/easyenemies.html",
    )

    private val SHIP = HeroModel(
        key = "ship",
        file = "models/hero_ship.kmesh",
        title = "Корабль",
        size = 52f,
        liftY = 2f,
        credit = "Quaternius, CC0, quaternius.com",
        url = "https://quaternius.com/packs/spaceships.html",
    )

    /** Все загруженные модели в фиксированном порядке. */
    val ALL: List<HeroModel> = listOf(CUBE, BUNNY, SPIDER, SHIP)

    /** Готовые строки для экрана «Авторы» — название, лицензия и ссылка. */
    val CREDITS: List<String> = ALL.map { "${it.title}: ${it.credit} — ${it.url}" }

    private val byKeyMap: Map<String, HeroModel> = ALL.associateBy { it.key }

    private val byModeMap: Map<PlayerMode, HeroModel> = mapOf(
        PlayerMode.CUBE to CUBE,   // куб с глазами, 300 тр, скин cyber; альтернатива — bunny
        PlayerMode.SHIP to SHIP,   // Challenger, 1748 тр
        PlayerMode.SPIDER to SPIDER, // 2712 тр
        // UFO, ROBOT, WAVE, SWING, BALL — 3D-моделей нет, остаётся плоская отрисовка.
        // BALL: сферы в наборе нет — возвращаем null, это честно.
    )

    /** Модель по ключу или null, если такого ключа нет. */
    fun byKey(key: String): HeroModel? = byKeyMap[key]

    /** Модель для режима игрока или null, если в этом режиме идёт плоская отрисовка. */
    fun forMode(mode: PlayerMode): HeroModel? = byModeMap[mode]

    /** Одна строка со всем, что загружено, — для лога. */
    fun describe(): String = ALL.joinToString(prefix = "Hero3DModels[", postfix = "]") {
        "${it.key}=${it.file}(${it.size.toInt()}px, liftY=${it.liftY.toInt()})"
    }
}
