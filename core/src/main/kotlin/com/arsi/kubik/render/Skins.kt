package com.arsi.kubik.render

import com.arsi.kubik.physics.PlayerMode

/**
 * Скины игрока — порт «данных и логики» из JS, без единой операции отрисовки.
 *
 * В оригинале выбор скина живёт в `05-input/05-input.js:149-161`, цвет — в
 * `07-render/07-render.js:1091-1095`, локации — в `03-fx/03-fx.js:318-324,885-893`.
 * Всё, что рисуют `drawCube*` и `drawShip*` и `drawHeroSkin`, остаётся на стороне
 * рендера: здесь есть только ключи, палитры как `0xRRGGBB`, ширина обводки
 * и правила выбора.
 *
 * Важно не «улучшить»:
 * 1. Цвет `playerColor()` всегда режимный и **не зависит от скина**.
 * 2. Скин применяется только к `cube` и `ship`; `robot` берёт cube-скин,
 *    `swing` идёт по ship-пути, остальные режимы скин не трогает.
 * 3. Битое/неизвестное значение в хранилище даёт дефолт `cyber`; при старте
 *    записи в хранилище НЕТ. Битое значение в памяти валидации не проходит,
 *    но `draw`-выбор всё равно падает на cyber — это два разных fallback.
 * 4. Hero-палитра привязана к локации, а не к выбору скина; она перекрывает
 *    процедурный цвет, только если hero-скины включены.
 */
object Skins {

    /** Ключ `localStorage 'gd_skin'` из 05-input.js:152. */
    const val STORAGE_KEY: String = "gd_skin"
    const val DEFAULT_SKIN: String = "cyber"

    /** Порядок как в `const SKINS = ['cyber','dragon','racer']`. */
    val AVAILABLE: List<String> = listOf("cyber", "dragon", "racer")

    /** Ключи `SKIN_DRAW` из 07-render.js:1179-1183 — те же три скина. */
    val DRAW_KEYS: List<String> = AVAILABLE.toList()

    /** Простейший контракт хранилища: ни Android, ни libGDX. */
    interface Store {
        fun get(k: String): String?
        fun put(k: String, v: String)
    }

    /**
     * Один процедурный скин. Все цвета — `Int` вида `0xRRGGBB`; в float здесь
     * ничего не переводится, это задача рендера.
     */
    data class Skin(
        val key: String,
        val cubeColors: List<Int>,
        val shipColors: List<Int>,
        /** Обводка куба в px при размере 44 (`lineWidth` из drawCube*). */
        val cubeStrokeWidth: Double,
        /** Обводка корабля — 2 у всех трёх скинов. */
        val shipStrokeWidth: Double = 2.0,
    )

    val CYBER = Skin(
        key = "cyber",
        cubeColors = listOf(0x111111, 0xF0F0F0, 0x00FFFF, 0x00FF88, 0xFFFFFF),
        shipColors = listOf(0xFF00FF, 0x00FFFF, 0xFF8C00, 0x00FF88),
        cubeStrokeWidth = 2.0,
    )
    val DRAGON = Skin(
        key = "dragon",
        cubeColors = listOf(0x2A0A4A, 0x0A2A4A, 0x00FFFF, 0xFF00FF, 0xFFFFFF),
        shipColors = listOf(0x0A2A4A, 0x00FFFF, 0xFF00FF, 0xFFFFFF, 0xFF8C00),
        // В JS: s*0.0227, при s=44 даёт 1. Это НЕ константа 1 для любого размера.
        cubeStrokeWidth = 1.0,
    )
    val RACER = Skin(
        key = "racer",
        cubeColors = listOf(0xFFFFFF, 0x111111, 0xFF6600, 0xFFCC00),
        shipColors = listOf(0xFF00FF, 0xFF6600, 0xFFCC00, 0xFF8C00, 0xFFFFFF),
        cubeStrokeWidth = 2.0,
    )

    /** `SKIN_DRAW` как список — порядок тот же: cyber, dragon, racer. */
    val SKINS: List<Skin> = listOf(CYBER, DRAGON, RACER)

    /**
     * `MODE_COLORS` из 07-render.js:1091-1094. Цвет задан строкой в JS, здесь —
     * `0xRRGGBB`. Неизвестный режим даёт `#0ff`, как `|| '#0ff'` в playerColor().
     */
    val MODE_COLORS: Map<String, Int> = linkedMapOf(
        "cube" to 0x00FFFF,
        "ship" to 0xFF00FF,
        "ball" to 0xFFFF00,
        "ufo" to 0xFF8800,
        "wave" to 0xFFFF00,
        "robot" to 0xFF5555,
        "spider" to 0xFF5555,
        "swing" to 0xFFFF00,
    )

    /** Hero-палитры из `07a-atlas/07a-atlas.js:7-13` (`PAL`). */
    data class HeroPalette(
        val key: String,
        val name: String,
        val a: Int,
        val a2: Int,
        val mat: Int,
        val d: Int,
    )

    val HERO_PALETTES: Map<String, HeroPalette> = linkedMapOf(
        "ПУСТЫНЯ" to HeroPalette("desert", "ПУСТЫНЯ", 0xF59E0B, 0x06B6D4, 0xC98A3C, 0x7C2D12),
        "ЛЕС" to HeroPalette("forest", "ЛЕС", 0x22C55E, 0x84CC16, 0x7A5230, 0x0F2A18),
        "ЗАВОД" to HeroPalette("factory", "ЗАВОД", 0x94A3B8, 0xF97316, 0x8EA2B8, 0x0F172A),
        "ШКОЛА" to HeroPalette("school", "ШКОЛА", 0xF472B6, 0xFBBF24, 0xE8D9B8, 0x3B2A1A),
    )

    /** Пресеты из `03-fx.js:318-322` — у них НЕТ поля fromBeat. */
    val LOCATION_NAMES: List<String> = listOf("ПУСТЫНЯ", "ЛЕС", "ЗАВОД", "ШКОЛА")
    const val PIXELS_PER_BEAT: Double = 200.0

    /** Граница локации из данных уровня (edited), от beats. */
    data class LocationBoundary(val name: String, val fromBeat: Double?)

    /**
     * `SKINS.includes(savedSkin)` — строго, без trim и без приведения регистра.
     * Пустая строка, пробелы, "CYBER", "bogus" → дефолт.
     */
    fun validate(key: String?): String = if (key != null && key in AVAILABLE) key else DEFAULT_SKIN

    /** Прочитать выбор при старте. При отсутствии ключа cyber, записи НЕТ. */
    fun load(store: Store): String = try {
        validate(store.get(STORAGE_KEY))
    } catch (e: Exception) {
        DEFAULT_SKIN
    }

    /**
     * Обработчик `change` селектора. Невалидное значение не меняет скин
     * и не пишет в хранилище — ровно как `if (SKINS.includes(...))`.
     * @return скин после попытки (старый, если значение битое)
     */
    fun select(store: Store, current: String, value: String?): String {
        if (value == null || value !in AVAILABLE) return current
        val v = value
        try { store.put(STORAGE_KEY, v) } catch (e: Exception) { /* хранилище недоступно */ }
        return v
    }

    /** `SKIN_DRAW[playerSkin] || SKIN_DRAW.cyber` — fallback для битых значений в памяти. */
    fun drawSkin(key: String?): Skin = SKINS.firstOrNull { it.key == key } ?: CYBER

    /** `MODE_COLORS[player.mode] || '#0ff'` — цвет НЕ зависит от скина. */
    fun modeColor(mode: PlayerMode): Int =
        MODE_COLORS[mode.name.lowercase()] ?: MODE_COLORS.getValue("cube")

    fun modeColor(mode: String): Int = MODE_COLORS[mode] ?: MODE_COLORS.getValue("cube")

    /** Только cube и ship реально рисуются скином (ключи SKIN_DRAW). */
    fun usesSkin(mode: PlayerMode): Boolean =
        mode == PlayerMode.CUBE || mode == PlayerMode.SHIP || mode == PlayerMode.ROBOT

    /**
     * Толщина обводки тела. `robot` использует cube-скин, `swing` идёт через
     * ship-путь. Остальные режимы здесь не фигурируют — их обводка не скинная.
     */
    fun strokeWidth(skinKey: String?, mode: PlayerMode, playerSize: Double = 44.0): Double? {
        val s = drawSkin(skinKey)
        return when (mode) {
            PlayerMode.CUBE, PlayerMode.ROBOT -> s.cubeStrokeWidth * playerSize / 44.0
            PlayerMode.SHIP, PlayerMode.SWING -> s.shipStrokeWidth
            else -> null
        }
    }

    /**
     * `getLocationForBeat(beat)` из 03-fx.js:885-890. Если в_LEVEL_ локаций нет,
     * берутся presets без `fromBeat` — тогда `beat >= undefined` ложь и всегда
     * ПУСТЫНЯ. Первый элемент — `DEFAULT_LOCATION`.
     */
    fun locationForBeat(beat: Double, boundaries: List<LocationBoundary> = emptyList()): String {
        val locs = if (boundaries.isNotEmpty()) boundaries else
            LOCATION_NAMES.map { LocationBoundary(it, null) }
        var current = locs.first().name
        for (l in locs) {
            val fb = l.fromBeat
            // В JS `beat >= undefined` — ложь, цикл обрывается. presets без fromBeat
            // поэтому всегда дают ПУСТЫНЮ.
            if (fb == null) break
            if (beat >= fb) current = l.name else break
        }
        return current
    }

    fun locationForX(x: Double, boundaries: List<LocationBoundary> = emptyList()): String =
        locationForBeat(x / PIXELS_PER_BEAT, boundaries)

    /**
     * Цвет игрока с учётом скина и локации.
     *
     * Hero-скин перекрывает процедурный, только если он включён (`heroSkinsOn`)
     * и у локации есть палитра. Иначе цвет остаётся режимным — от скина он
     * не зависит ни при каких условиях. `neutral` — палитра `a` локации.
     */
    fun playerColor(
        mode: PlayerMode,
        skinKey: String? = DEFAULT_SKIN,
        locationName: String = LOCATION_NAMES.first(),
        heroSkinsOn: Boolean = false,
        boundaries: List<LocationBoundary> = emptyList(),
        x: Double? = null,
    ): Int {
        val loc = if (x != null) locationForX(x, boundaries) else locationName
        if (heroSkinsOn) {
            HERO_PALETTES[loc]?.let { return it.a }
        }
        return modeColor(mode)
    }
}
