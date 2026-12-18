package com.arsi.kubik.editor

import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.level.normalizeObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Модель редактора уровня Kubik (этап 7) — порт `08-editor.js` + `09-api.js`.
 *
 * Только модель и операции: никакой отрисовки, DOM, Android-UI, звука и жестов
 *uper. Жесты сведены к чистым функциям над точками (pointerDown/Move/Up),
 * а результат операций — к обновляемым полям состояния и объектам уровня.
 *
 * Всё поведение выверено по эталону `tools/editor/editor-reference.json`
 * (55 сценариев, снятых прогоном настоящих JS-функций через node:vm).
 * Сохраняются даже баг-совместимые детали: `levelLength = 0` до первого rebuild,
 * `id` для `relic` остаётся null, `artId` монеты всегда переприсваивается.
 */
object EditorModel {

    // ---- Константы (08-editor.js:7-9, 02-dom-state.js CONFIG) ----
    const val GRID_SNAP_BEAT: Double = 0.25
    const val E2_UNIT: Double = 44.0
    const val E2_UNDO_LIMIT: Int = 50
    const val Z_DEFAULT: Double = 5.0
    const val PIXELS_PER_BEAT: Double = 200.0
    const val BLOCK_UNIT: Double = 44.0
    const val WORLD_BLOCKS_HIGH: Double = 14.0
    const val GROUND_HEIGHT: Double = 100.0
    const val VIEWPORT_HEIGHT: Double = 800.0 // window.innerHeight в эталоне

    // ---- Элемент палитры ----
    data class PaletteItem(
        val type: String,
        val label: String,
        val icon: String,
        val defaults: Map<String, Any?>,
    )

    data class PaletteTab(
        val key: String,
        val label: String,
        val icon: String,
        val items: List<PaletteItem>,
    )

    /** Каталог из 9 вкладок / 66 пунктов — дословно из OBJECT_CATALOG. */
    val CATALOG: List<PaletteTab> = listOf(
        PaletteTab("blocks", "Блоки", "i-grid", listOf(
            PaletteItem("block", "Блок", "i-grid", mapOf("height" to 1)),
            PaletteItem("block", "D", "t-D", mapOf("letter" to "D")),
            PaletteItem("block", "J", "t-J", mapOf("letter" to "J")),
            PaletteItem("block", "S", "t-S", mapOf("letter" to "S")),
            PaletteItem("block", "H", "t-H", mapOf("letter" to "H")),
            PaletteItem("block", "F", "t-F", mapOf("letter" to "F")),
            PaletteItem("deco_block", "Декор", "i-grid", mapOf("w" to 1, "h" to 1)),
            PaletteItem("slope", "Склон↑", "i-chevron", mapOf("dir" to "up", "height" to 1)),
            PaletteItem("slope", "Склон↓", "i-chevron", mapOf("dir" to "down", "height" to 1)),
            PaletteItem("floor", "Пол", "i-grid", mapOf("fromBeat" to 0, "toBeat" to 4, "height" to 1)),
            PaletteItem("ceiling", "Потолок", "i-grid", mapOf("fromBeat" to 0, "toBeat" to 4, "height" to 1)),
        )),
        PaletteTab("platforms", "Полки", "i-grid", listOf(
            PaletteItem("platform", "Платформа", "i-grid", mapOf("w" to 1)),
            PaletteItem("platform_half", "Ступенька", "i-grid", mapOf("w" to 0.5)),
            PaletteItem("platform_oneway", "Односторон.", "i-grid", mapOf("w" to 1)),
            PaletteItem("prefab_stairs", "Лестница↑", "i-chevron", mapOf()),
            PaletteItem("prefab_terrace", "Терраса", "i-grid", mapOf()),
            PaletteItem("prefab_well", "Колодец", "i-x", mapOf()),
        )),
        PaletteTab("danger", "Опасности", "i-warning", listOf(
            PaletteItem("spike", "Шип", "i-warning", mapOf()),
            PaletteItem("spike_small", "Малый", "i-warning", mapOf()),
            PaletteItem("spike_chain", "На цепи", "i-warning", mapOf()),
            PaletteItem("saw", "Пила", "i-warning", mapOf("r" to 1, "rotSpeed" to 2)),
            PaletteItem("gear", "Шестерня", "i-chip", mapOf("r" to 2, "rotSpeed" to 1.4)),
            PaletteItem("chain_saw", "Пила на цепи", "i-warning", mapOf("r" to 0.9, "swingAmp" to 40, "swingSpeed" to 2)),
            PaletteItem("chain_block", "Блок на цепи", "i-grid", mapOf("swingAmp" to 40, "swingSpeed" to 2)),
            PaletteItem("enemy", "Враг", "i-target", mapOf("hp" to 1)),
            PaletteItem("spike_carpet", "Шип.ковёр", "i-warning", mapOf("toBeat" to 4)),
            PaletteItem("arrow_block", "Остриё", "i-bolt", mapOf("dir" to "up")),
        )),
        PaletteTab("secret", "Секреты", "i-star", listOf(
            PaletteItem("secret", "Секрет", "i-star", mapOf()),
            PaletteItem("blindZone", "Слеп.зона", "i-x", mapOf("toBeat" to 8, "opacity" to 0.85)),
            PaletteItem("trigger", "Триггер", "i-bolt", mapOf("action" to "toggle", "target" to 0)),
            PaletteItem("boss", "Босс", "i-chip", mapOf("bars" to 8, "hp" to 12)),
            PaletteItem("weather", "Погода", "i-wave", mapOf("kind" to "rain")),
        )),
        PaletteTab("modes", "Режимы", "i-bolt", listOf(
            PaletteItem("portal", "Корабль", "i-bolt", mapOf("mode" to "ship")),
            PaletteItem("portal", "Куб", "i-grid", mapOf("mode" to "cube")),
            PaletteItem("portal", "Шар", "i-target", mapOf("mode" to "ball")),
            PaletteItem("portal", "НЛО", "i-sound", mapOf("mode" to "ufo")),
            PaletteItem("portal", "Волна", "i-wave", mapOf("mode" to "wave")),
            PaletteItem("portal", "Робот", "i-chip", mapOf("mode" to "robot")),
            PaletteItem("portal", "Паук", "i-grid", mapOf("mode" to "spider")),
            PaletteItem("portal", "Свинг", "i-pulse", mapOf("mode" to "swing")),
            PaletteItem("portal", "Mini", "i-chip", mapOf("mode" to "mini")),
            PaletteItem("portal", "Full", "i-grid", mapOf("mode" to "full")),
            PaletteItem("portal", "Dual", "i-copy", mapOf("mode" to "dual")),
        )),
        PaletteTab("speed", "Скорость", "i-bolt", listOf(
            PaletteItem("portal", "Медл.", "i-pulse", mapOf("speed" to "slow")),
            PaletteItem("portal", "Норма", "i-target", mapOf("speed" to "normal")),
            PaletteItem("portal", "Быстр.", "i-bolt", mapOf("speed" to "fast")),
            PaletteItem("portal", "Оч.быстр.", "i-bolt", mapOf("speed" to "veryfast")),
            PaletteItem("portal", "Экстрим", "i-bolt", mapOf("speed" to "extreme")),
        )),
        PaletteTab("boosters", "Бустеры", "i-target", listOf(
            PaletteItem("ring", "Телепорт", "i-target", mapOf("toId" to 0)),
            PaletteItem("orb", "Орб ж", "i-coin", mapOf("color" to "yellow")),
            PaletteItem("orb", "Орб с", "i-coin", mapOf("color" to "blue")),
            PaletteItem("orb", "Орб к", "i-coin", mapOf("color" to "red")),
            PaletteItem("orb", "Дэш", "i-star", mapOf("color" to "dash")),
            PaletteItem("orb", "Чёрный", "i-x", mapOf("color" to "black")),
            PaletteItem("orb", "Паук", "i-grid", mapOf("color" to "spider")),
            PaletteItem("orb", "Орб з", "i-star", mapOf("color" to "green")),
            PaletteItem("pad", "Пэд ж", "i-coin", mapOf("color" to "yellow")),
            PaletteItem("pad", "Пэд с", "i-grid", mapOf("color" to "blue")),
            PaletteItem("pad", "Пэд к", "i-star", mapOf("color" to "red")),
            PaletteItem("pad", "Пэд ф", "i-chip", mapOf("color" to "purple")),
            PaletteItem("pad", "Пэд дэш", "i-star", mapOf("color" to "dash")),
            PaletteItem("pad", "Пэд паук", "i-grid", mapOf("color" to "spider")),
        )),
        PaletteTab("deco", "Декор", "i-star", listOf(
            PaletteItem("coin", "Артефакт", "i-target", mapOf("id" to 1)),
            PaletteItem("relic", "Реликвия", "i-star", mapOf("id" to null)),
            PaletteItem("gravity", "Гравитация", "i-x", mapOf("dir" to -1, "toBeat" to 4)),
        )),
        PaletteTab("erase", "Стереть", "i-trash", listOf(
            PaletteItem("erase", "Стереть", "i-trash", mapOf()),
        )),
    )


    /** LOCATION_PRESETS из 03-fx.js:318-323 (4 локации без fromBeat). */
    private val LOCATION_PRESETS: List<Map<String, Any?>> = listOf(
        linkedMapOf("name" to "ПУСТЫНЯ", "skyTop" to "#3a2a1a", "skyBottom" to "#6b4f2a", "groundColor" to "#8a6a3a", "accent" to "#e8c9a0"),
        linkedMapOf("name" to "ЛЕС", "skyTop" to "#0f1a12", "skyBottom" to "#1e3320", "groundColor" to "#2d4024", "accent" to "#7fa650"),
        linkedMapOf("name" to "ЗАВОД", "skyTop" to "#0d1b2a", "skyBottom" to "#16304a", "groundColor" to "#263d33", "accent" to "#5fa8d3"),
        linkedMapOf("name" to "ШКОЛА", "skyTop" to "#1a1526", "skyBottom" to "#2c2340", "groundColor" to "#3a3046", "accent" to "#b58cff"),
    )

    /** LEVEL_DATA.objects из 03-fx.js (154 объекта, STARTER-уровень). */
    private val INITIAL_OBJECTS: List<Map<String, Any?>> = listOf(
        linkedMapOf("type" to "orb", "beat" to 4.2, "color" to "yellow", "y" to 110),
        linkedMapOf("type" to "orb", "beat" to 8.2, "color" to "blue", "y" to 160),
        linkedMapOf("type" to "spike", "beat" to 15),
        linkedMapOf("type" to "spike_small", "beat" to 13.5),
        linkedMapOf("type" to "orb", "beat" to 14.5, "color" to "yellow", "y" to 90),
        linkedMapOf("type" to "coin", "beat" to 18),
        linkedMapOf("type" to "platform", "beat" to 24, "v" to 6, "w" to 3),
        linkedMapOf("type" to "spike", "beat" to 34, "y" to 0),
        linkedMapOf("type" to "orb", "beat" to 31, "color" to "yellow", "y" to 80),
        linkedMapOf("type" to "coin", "beat" to 39),
        linkedMapOf("type" to "orb", "beat" to 40.5, "color" to "blue", "y" to 150),
        linkedMapOf("type" to "portal", "beat" to 47, "mode" to "ship"),
        linkedMapOf("type" to "spike", "beat" to 51, "y" to 120, "flip" to true),
        linkedMapOf("type" to "spike", "beat" to 57, "y" to 180, "flip" to true),
        linkedMapOf("type" to "orb", "beat" to 60.5, "color" to "yellow", "y" to 170),
        linkedMapOf("type" to "portal", "beat" to 62, "mode" to "cube"),
        linkedMapOf("type" to "orb", "beat" to 78, "color" to "red", "y" to 140),
        linkedMapOf("type" to "coin", "beat" to 82),
        linkedMapOf("type" to "platform", "beat" to 85, "v" to 4, "w" to 3),
        linkedMapOf("type" to "coin", "beat" to 86),
        linkedMapOf("type" to "platform", "beat" to 88.5, "v" to 6, "w" to 3),
        linkedMapOf("type" to "coin", "beat" to 89.5),
        linkedMapOf("type" to "platform_oneway", "beat" to 92, "v" to 4, "w" to 3),
        linkedMapOf("type" to "coin", "beat" to 93),
        linkedMapOf("type" to "orb", "beat" to 95, "color" to "yellow", "y" to 160),
        linkedMapOf("type" to "coin", "beat" to 101),
        linkedMapOf("type" to "coin", "beat" to 122),
        linkedMapOf("type" to "platform", "beat" to 103.5, "v" to 4, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 106.5, "v" to 5, "w" to 3),
        linkedMapOf("type" to "orb", "beat" to 105, "color" to "blue", "y" to 200),
        linkedMapOf("type" to "platform", "beat" to 109.5, "v" to 4, "w" to 3),
        linkedMapOf("type" to "coin", "beat" to 118.5),
        linkedMapOf("type" to "coin", "beat" to 121),
        linkedMapOf("type" to "coin", "beat" to 124),
        linkedMapOf("type" to "spike", "beat" to 129.5),
        linkedMapOf("type" to "coin", "beat" to 134.5),
        linkedMapOf("type" to "spike", "beat" to 140),
        linkedMapOf("type" to "orb", "beat" to 144, "color" to "yellow", "y" to 120),
        linkedMapOf("type" to "relic", "beat" to 203, "id" to 1),
        linkedMapOf("type" to "platform", "beat" to 24.8, "v" to 6, "w" to 2),
        linkedMapOf("type" to "platform", "beat" to 49, "v" to 4, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 56, "v" to 5, "w" to 3),
        linkedMapOf("type" to "coin", "beat" to 65.8),
        linkedMapOf("type" to "coin", "beat" to 69.5),
        linkedMapOf("type" to "coin", "beat" to 71.5),
        linkedMapOf("type" to "coin", "beat" to 77.5),
        linkedMapOf("type" to "coin", "beat" to 79.8),
        linkedMapOf("type" to "coin", "beat" to 95.5),
        linkedMapOf("type" to "coin", "beat" to 98.2),
        linkedMapOf("type" to "spike_small", "beat" to 104),
        linkedMapOf("type" to "platform", "beat" to 102.8, "v" to 5, "w" to 2),
        linkedMapOf("type" to "spike", "beat" to 104),
        linkedMapOf("type" to "platform", "beat" to 108.2, "v" to 5, "w" to 2),
        linkedMapOf("type" to "coin", "beat" to 110.5),
        linkedMapOf("type" to "coin", "beat" to 111.8),
        linkedMapOf("type" to "coin", "beat" to 116.5),
        linkedMapOf("type" to "coin", "beat" to 119.5),
        linkedMapOf("type" to "coin", "beat" to 123),
        linkedMapOf("type" to "platform", "beat" to 126.5, "v" to 4, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 131, "v" to 2, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 136, "v" to 4, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 141.5, "v" to 3, "w" to 2),
        linkedMapOf("type" to "platform", "beat" to 145.2, "v" to 2, "w" to 2),
        linkedMapOf("type" to "spike", "beat" to 149),
        linkedMapOf("type" to "platform", "beat" to 54, "v" to 10, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 128, "v" to 8, "w" to 2),
        linkedMapOf("type" to "platform", "beat" to 133.5, "v" to 6, "w" to 3),
        linkedMapOf("type" to "platform", "beat" to 138, "v" to 9, "w" to 2),
        linkedMapOf("type" to "platform", "beat" to 142.5, "v" to 6, "w" to 2),
        linkedMapOf("type" to "platform", "beat" to 146.5, "v" to 7, "w" to 2),
        linkedMapOf("type" to "spike_small", "beat" to 51.5),
        linkedMapOf("type" to "spike", "beat" to 55.5, "y" to 352, "flip" to true),
        linkedMapOf("type" to "spike", "beat" to 60.5),
        linkedMapOf("type" to "coin", "beat" to 68),
        linkedMapOf("type" to "coin", "beat" to 74.5),
        linkedMapOf("type" to "coin", "beat" to 76.5),
        linkedMapOf("type" to "coin", "beat" to 85.5),
        linkedMapOf("type" to "coin", "beat" to 90.5),
        linkedMapOf("type" to "coin", "beat" to 94.5),
        linkedMapOf("type" to "spike_small", "beat" to 104.5),
        linkedMapOf("type" to "coin", "beat" to 110.5),
        linkedMapOf("type" to "coin", "beat" to 114.5),
        linkedMapOf("type" to "coin", "beat" to 122.5),
        linkedMapOf("type" to "spike_small", "beat" to 130.5),
        linkedMapOf("type" to "spike", "beat" to 135.5, "y" to 352, "flip" to true),
        linkedMapOf("type" to "spike_small", "beat" to 143.5),
        linkedMapOf("type" to "spike", "beat" to 148.5),
        linkedMapOf("type" to "coin", "beat" to 5, "artId" to 1),
        linkedMapOf("type" to "coin", "beat" to 12, "artId" to 2),
        linkedMapOf("type" to "coin", "beat" to 20.5, "artId" to 3),
        linkedMapOf("type" to "coin", "beat" to 30, "artId" to 4),
        linkedMapOf("type" to "coin", "beat" to 34, "artId" to 5),
        linkedMapOf("type" to "coin", "beat" to 43, "artId" to 6),
        linkedMapOf("type" to "coin", "beat" to 50, "artId" to 7),
        linkedMapOf("type" to "coin", "beat" to 58, "artId" to 1),
        linkedMapOf("type" to "coin", "beat" to 67, "artId" to 2),
        linkedMapOf("type" to "coin", "beat" to 73, "artId" to 3),
        linkedMapOf("type" to "coin", "beat" to 83, "artId" to 4),
        linkedMapOf("type" to "coin", "beat" to 87, "artId" to 5),
        linkedMapOf("type" to "coin", "beat" to 91, "artId" to 6),
        linkedMapOf("type" to "coin", "beat" to 99, "artId" to 7),
        linkedMapOf("type" to "coin", "beat" to 108, "artId" to 1),
        linkedMapOf("type" to "coin", "beat" to 117, "artId" to 2),
        linkedMapOf("type" to "coin", "beat" to 126, "artId" to 3),
        linkedMapOf("type" to "coin", "beat" to 135, "artId" to 4),
        linkedMapOf("type" to "coin", "beat" to 143, "artId" to 5),
        linkedMapOf("type" to "coin", "beat" to 146, "artId" to 6),
        linkedMapOf("type" to "spike_small", "beat" to 19.5),
        linkedMapOf("type" to "gear", "beat" to 70, "v" to 3, "r" to 2),
        linkedMapOf("type" to "chain_saw", "beat" to 84, "v" to 5, "r" to 0.9),
        linkedMapOf("type" to "spike", "beat" to 112),
        linkedMapOf("type" to "chain_block", "beat" to 120),
        linkedMapOf("type" to "spike_small", "beat" to 139),
        linkedMapOf("type" to "spike_small", "beat" to 83.5),
        linkedMapOf("type" to "spike", "beat" to 84.2),
        linkedMapOf("type" to "spike_carpet", "fromBeat" to 86.4, "toBeat" to 86.9, "beat" to 86.4),
        linkedMapOf("type" to "spike_small", "v" to 1, "beat" to 88.6),
        linkedMapOf("type" to "spike", "v" to 1, "beat" to 93),
        linkedMapOf("type" to "chain_block", "beat" to 95.2),
        linkedMapOf("type" to "platform", "v" to 3, "w" to 1, "beat" to 97.4),
        linkedMapOf("type" to "spike_small", "beat" to 99.6),
        linkedMapOf("type" to "spike", "beat" to 101.8),
        linkedMapOf("type" to "spike_carpet", "fromBeat" to 104, "toBeat" to 104.5, "beat" to 104),
        linkedMapOf("type" to "spike_small", "v" to 1, "beat" to 106.2),
        linkedMapOf("type" to "platform", "v" to 2, "w" to 1.2, "beat" to 108.4),
        linkedMapOf("type" to "spike", "v" to 1, "beat" to 110.6),
        linkedMapOf("type" to "chain_block", "beat" to 112.80000000000001),
        linkedMapOf("type" to "platform", "v" to 3, "w" to 1, "beat" to 115),
        linkedMapOf("type" to "spike_small", "beat" to 117.2),
        linkedMapOf("type" to "spike", "beat" to 119.4),
        linkedMapOf("type" to "spike_carpet", "fromBeat" to 121.6, "toBeat" to 122.1, "beat" to 121.6),
        linkedMapOf("type" to "spike_small", "v" to 1, "beat" to 123.80000000000001),
        linkedMapOf("type" to "platform", "v" to 2, "w" to 1.2, "beat" to 126),
        linkedMapOf("type" to "spike", "v" to 1, "beat" to 128.2),
        linkedMapOf("type" to "chain_block", "beat" to 130.4),
        linkedMapOf("type" to "platform", "v" to 3, "w" to 1, "beat" to 132.6),
        linkedMapOf("type" to "spike_small", "beat" to 134.8),
        linkedMapOf("type" to "spike", "beat" to 137),
        linkedMapOf("type" to "spike_carpet", "fromBeat" to 139.2, "toBeat" to 139.7, "beat" to 139.2),
        linkedMapOf("type" to "spike_small", "v" to 1, "beat" to 141.4),
        linkedMapOf("type" to "platform", "v" to 2, "w" to 1.2, "beat" to 143.60000000000002),
        linkedMapOf("type" to "spike", "v" to 1, "beat" to 145.8),
        linkedMapOf("type" to "spike_small", "beat" to 152),
        linkedMapOf("type" to "spike_carpet", "beat" to 155, "fromBeat" to 155, "toBeat" to 155.75),
        linkedMapOf("type" to "spike", "beat" to 159),
        linkedMapOf("type" to "spike_small", "beat" to 165),
        linkedMapOf("type" to "spike", "beat" to 168.5),
        linkedMapOf("type" to "spike_small", "beat" to 173),
        linkedMapOf("type" to "spike_carpet", "beat" to 177, "fromBeat" to 177, "toBeat" to 177.75),
        linkedMapOf("type" to "spike", "beat" to 182),
        linkedMapOf("type" to "spike_small", "beat" to 186),
        linkedMapOf("type" to "spike_carpet", "beat" to 190, "fromBeat" to 190, "toBeat" to 190.75),
        linkedMapOf("type" to "spike", "beat" to 195),
        linkedMapOf("type" to "spike_small", "beat" to 200),
    )

    // ---- Undo/redo-запись (snapshots {action,obj,prevObj,index}) ----
    data class UndoSnap(
        val action: String,
        val obj: Map<String, Any?>? = null,
        val prevObj: Map<String, Any?>? = null,
        val objs: List<Map<String, Any?>>? = null,
        val generated: Map<String, Any?>? = null,
        val index: Int = -1,
    ) {
        /** Снимок в формате эталона: только те поля, которые реально есть в записи. */
        fun toJsonMap(): Map<String, Any?> = linkedMapOf<String, Any?>("action" to action).apply {
            if (objs != null) put("objs", objs)
            if (obj != null) put("obj", obj)
            if (prevObj != null) put("prevObj", prevObj)
            if (generated != null) put("generated", generated)
            put("index", index)
        }
    }

    /** Пара указателей, id -> (x, y) для pinch. */
    data class Pointer(val x: Double, val y: Double)
    data class Pinch(val d0: Double, val zoom0: Double, val camX0: Double, val cx0: Double)
    data class Down(val x: Double, val y: Double, val id: Int, var moved: Boolean = false)
    data class LongPress(
        val id: Int, val x: Double, val y: Double, val idx: Int,
        val due: Double, var fired: Boolean = false,
    )

    /** Состояние редактора — дословно editor2State (08-editor.js:97-112). */
    data class State(
        var open: Boolean = false,
        var tab: String = "danger",
        var selected: PaletteItem? = null,
        var selectedIdx: Int = -1,
        var camX: Double = 0.0,
        var zoom: Double = 1.0,
        var gridSnap: Double = GRID_SNAP_BEAT,
        var snapEnabled: Boolean = true,
        var clipboard: Map<String, Any?>? = null,
        val pointers: MutableMap<Int, Pointer> = LinkedHashMap(),
        var pinch: Pinch? = null,
        var down: Down? = null,
        var longPress: LongPress? = null,
        var ghost: Pair<Double, Double>? = null,
        var lastAutosave: Double = 0.0,
        var showWave: Boolean = false,
    )

    /** Уровень: cards,locations,objects; остальные поля сохраняются при загрузке. */
    data class LevelData(
        val fields: MutableMap<String, Any?> = linkedMapOf(),
    ) {
        val objects: MutableList<MutableMap<String, Any?>>
            get() {
                val raw = fields["objects"]
                if (raw !is MutableList<*>) {
                    val fresh = mutableListOf<Map<String, Any?>>()
                    fields["objects"] = fresh
                    @Suppress("UNCHECKED_CAST")
                    return fields["objects"] as MutableList<MutableMap<String, Any?>>
                }
                @Suppress("UNCHECKED_CAST")
                return raw as MutableList<MutableMap<String, Any?>>
            }

        fun objectsOrNull(): List<Map<String, Any?>>? =
            fields["objects"] as? List<Map<String, Any?>>
    }

    /** JS Math.round: дробная часть .5 округляется к +бесконечности. */
    private fun jsRound(x: Double): Double = floor(x + 0.5)

    /** Глубокое копирование значений уровня (JSON.parse(JSON.stringify())). */
    @Suppress("UNCHECKED_CAST")
    private fun deepCopy(v: Any?): Any? = when (v) {
        is Map<*, *> -> LinkedHashMap<String, Any?>().apply { v.forEach { (k, value) -> put(k as String, deepCopy(value)) } }
        is List<*> -> v.map { deepCopy(it) }.toMutableList()
        is Set<*> -> v.map { deepCopy(it) }.toMutableList()
        is Array<*> -> v.map { deepCopy(it) }.toMutableList()
        else -> v
    }

    // ---- Минимальный JSON без Gson (main-код не может зависеть от testImplementation) ----
    private fun jsonString(s: String): String {
        val b = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n")
            c == '\r' -> b.append("\\r")
            c == '\t' -> b.append("\\t")
            c == '\b' -> b.append("\\b")
            c == '\u000C' -> b.append("\\f")
            c.code < 0x20 -> b.append(String.format("\\u%04x", c.code))
            else -> b.append(c)
        }
        return b.append('"').toString()
    }

    /** Компактная сериализация, побайтово совпадающая с JSON.stringify (unicode НЕ экранируется). */
    fun json(v: Any?): String = when (v) {
        null -> "null"
        is String -> jsonString(v)
        is Boolean -> if (v) "true" else "false"
        is Char -> jsonString(v.toString())
        is Byte, is Short, is Int, is Long -> v.toString()
        is Float -> {
            val d = v.toDouble()
            if (d.isNaN() || d.isInfinite()) "null" else stripDouble(d)
        }
        is Double -> if (v.isNaN() || v.isInfinite()) "null" else stripDouble(v)
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") {
            jsonString(it.key as? String ?: it.key.toString()) + ":" + json(it.value)
        }
        is Iterable<*> -> v.joinToString(",", "[", "]") { json(it) }
        is Array<*> -> v.joinToString(",", "[", "]") { json(it) }
        else -> jsonString(v.toString())
    }

    private fun stripDouble(d: Double): String {
        if (d == 0.0) return "0"
        if (d == d.toLong().toDouble() && kotlin.math.abs(d) < 1e21) return d.toLong().toString()
        val s = d.toString()
        return if (s.contains('e') || s.contains('E')) s
               else s.trimEnd('0').trimEnd('.').let { if (it.isEmpty() || it == "-") "0" else it }
    }

    /** Минимальный JSON-парсер для загрузки уровня и storage (достаточно для эталона). */
    private class JsonParser(private val s: String) {
        private var i = 0
        fun parse(): Any? { val v = parseValue(); skipWs(); return v }
        private fun skipWs() { while (i < s.length && s[i] <= ' ') i++ }
        private fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> parseNum()
            }
        }
        private fun parseObj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (i < s.length) {
                skipWs(); val k = parseStr(); skipWs()
                if (i < s.length && s[i] == ':') i++
                m[k] = parseValue(); skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == '}') { i++; break }
                break
            }
            return m
        }
        private fun parseArr(): List<Any?> {
            val a = ArrayList<Any?>(); i++
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return a }
            while (i < s.length) {
                a.add(parseValue()); skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == ']') { i++; break }
                break
            }
            return a
        }
        private fun parseStr(): String {
            val b = StringBuilder(); i++
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') break
                if (c == '\\' && i < s.length) {
                    when (val e = s[i++]) {
                        '"', '\\', '/' -> b.append(e)
                        'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                        'b' -> b.append('\b'); 'f' -> b.append('\u000C')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> b.append(e)
                    }
                } else b.append(c)
            }
            return b.toString()
        }
        private fun parseNum(): Any? {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            val t = s.substring(st, i)
            return t.toDoubleOrNull()?.let { d -> if (d == d.toLong().toDouble() && !t.contains('.') && !t.contains('e') && !t.contains('E')) d.toLong() else d }
        }
    }

    fun parseJson(s: String): Any? = JsonParser(s).parse()

    @Suppress("UNCHECKED_CAST")
    private fun asMap(v: Any?): MutableMap<String, Any?>? = v as? MutableMap<String, Any?>
    @Suppress("UNCHECKED_CAST")
    private fun asList(v: Any?): MutableList<Any?>? = v as? MutableList<Any?>

    // ---- UTF-8 <-> Latin1 (JS unescape/encodeURIComponent/btoa) ----
    private fun jsBtoa(str: String): String {
        val bytes = str.toByteArray(Charsets.UTF_8)
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xff
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else 0
            out.append(table[b0 shr 2])
            out.append(table[((b0 and 3) shl 4) or (b1 shr 4)])
            out.append(if (i + 1 < bytes.size) table[((b1 and 15) shl 2) or (b2 shr 6)] else '=')
            out.append(if (i + 2 < bytes.size) table[b2 and 63] else '=')
            i += 3
        }
        return out.toString()
    }

    private fun jsAtob(str: String): ByteArray {
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < str.length) {
            val b0 = table.indexOf(str[i]); val b1 = table.indexOf(str.getOrNull(i + 1) ?: '=')
            if (b0 < 0) { i++; continue }
            out.write((b0 shl 2) or (b1 shr 4))
            val b2 = table.indexOf(str.getOrNull(i + 2) ?: '=')
            if (b2 >= 0) out.write(((b1 and 15) shl 4) or (b2 shr 2))
            val b3 = table.indexOf(str.getOrNull(i + 3) ?: '=')
            if (b3 >= 0) out.write(((b2 and 3) shl 6) or b3)
            i += 4
        }
        return out.toByteArray()
    }

    fun encodeLevel(data: Map<String, Any?>): String = jsBtoa(json(data))

    fun decodeLevel(str: String): Map<String, Any?>? = try {
        asMap(parseJson(String(jsAtob(str), Charsets.UTF_8)))?.let { LinkedHashMap(it) }
    } catch (e: Exception) { null }

    /**
     * Сессия редактора: всё изменяемое состояние в одном экземпляре.
     * Один `EditorModel.Session` на тест/приложение — как `currentLevelData` + `editor2State`
     * в оригинале.
     */
    class Session(initial: Map<String, Any?>? = null) {
        var state: State = State()
        var level: LevelData = LevelData(initial?.let { LinkedHashMap(it) } ?: defaultLevel())
            private set
        var levelObjects: List<WorldObject> = emptyList()
            private set
        var levelLength: Double = 0.0
            private set
        val undoStack: MutableList<UndoSnap> = ArrayList()
        val redoStack: MutableList<UndoSnap> = ArrayList()
        val storage: MutableMap<String, String> = LinkedHashMap()
        var uidCounter: Int = 0
        var testingFromEditor: Boolean = false

        companion object {
            fun defaultLevel(): MutableMap<String, Any?> = linkedMapOf(
                "bpm" to 128,
                "locations" to LOCATION_PRESETS.map { LinkedHashMap(it) }.toMutableList(),
                "objects" to INITIAL_OBJECTS.map { LinkedHashMap(it) }.toMutableList(),
            )
        }

        // ---- Базовые операции над объектами ----
        private fun objects(): MutableList<MutableMap<String, Any?>> = level.objects
        private fun cloneObj(o: Map<String, Any?>): MutableMap<String, Any?> = LinkedHashMap(o)
        private fun cloneObjs(list: List<Map<String, Any?>>): List<MutableMap<String, Any?>> = list.map { LinkedHashMap(it) }

        /** Полная пересборка `level`/`levelLength` через уже портированный `buildLevel`. */
        fun rebuildLevel() {
            val data = level.fields
            val raw = data["objects"] as? List<*> ?: emptyList<Any?>()
            val rawObjects = raw.mapNotNull { o ->
                asMap(o)?.let { m ->
                    fun num(k: String): Double? = when (val v = m[k]) {
                        is Number -> v.toDouble()
                        is Boolean -> if (v) 1.0 else 0.0
                        is String -> v.toDoubleOrNull()
                        else -> null
                    }
                    fun str(k: String): String? = m[k] as? String
                    fun any(k: String): Any? = m[k]
                    RawObject(
                        type = str("type") ?: "unknown",
                        beat = num("beat") ?: 0.0,
                        v = num("v"), y = num("y"), height = num("height"),
                        r = num("r"), color = str("color"), mode = str("mode"),
                        speed = num("speed"), dir = any("dir"), letter = str("letter"),
                        id = any("id"), artId = any("artId"), toId = num("toId"),
                        fromBeat = num("fromBeat"), toBeat = num("toBeat"),
                        w = num("w"), h = num("h"), rotSpeed = num("rotSpeed"),
                        action = str("action"), target = any("target"), value = any("value"),
                        dx = num("dx"), dy = num("dy"),
                        flip = (any("flip") as? Boolean),
                        z = num("z"), groupId = num("groupId"), layer = num("layer"),
                        rotation = num("rotation"), hitPadX = num("hitPadX"),
                        ease = num("ease"), yTop = num("yTop"), yBottom = num("yBottom"),
                        opacity = num("opacity"), swingAmp = num("swingAmp"),
                        swingSpeed = num("swingSpeed"), hp = num("hp"), bars = num("bars"),
                        kind = str("kind"),
                    )
                }
            }
            val built = buildLevelWorld(rawObjects)
            levelObjects = built
            uidCounter += built.size
            val lastX = built.maxOfOrNull { it.x + it.w } ?: 0.0
            levelLength = lastX + 400.0
        }

        /** Порт buildLevel: normalizeObject + декоративные орбы каждые 2 бита. */
        private fun buildLevelWorld(raw: List<RawObject>): List<WorldObject> {
            val objs = raw.mapIndexed { idx, o ->
                normalizeObject(o, unit = BLOCK_UNIT, pixelsPerBeat = PIXELS_PER_BEAT, worldHeight = WORLD_BLOCKS_HIGH * BLOCK_UNIT, viewportHeight = VIEWPORT_HEIGHT, groundHeight = GROUND_HEIGHT, uid = idx.toLong() + 1)
            }.toMutableList()
            val maxBeat = floor(if (objs.isEmpty()) 96.0 else (objs.maxOf { it.beat } + 8.0))
            val colors = listOf("yellow", "blue", "red")
            var b = 1.0
            while (b < maxBeat) {
                val bInt = b.toInt()
                objs.add(normalizeObject(RawObject(type = "orb", beat = b, color = colors[bInt % 3], v = (6 + bInt % 3).toDouble(), y = (100 + (bInt % 4) * 25).toDouble()), unit = BLOCK_UNIT, pixelsPerBeat = PIXELS_PER_BEAT, worldHeight = WORLD_BLOCKS_HIGH * BLOCK_UNIT, viewportHeight = VIEWPORT_HEIGHT, groundHeight = GROUND_HEIGHT, uid = (objs.size + 1).toLong()))
                if (bInt % 4 == 0) {
                    objs.add(normalizeObject(RawObject(type = "orb", beat = b + 0.5, color = "dash", v = (2 + bInt % 3).toDouble(), y = 80.0), unit = BLOCK_UNIT, pixelsPerBeat = PIXELS_PER_BEAT, worldHeight = WORLD_BLOCKS_HIGH * BLOCK_UNIT, viewportHeight = VIEWPORT_HEIGHT, groundHeight = GROUND_HEIGHT, uid = (objs.size + 1).toLong()))
                }
                b += 2.0
            }
            return objs
        }

        // ---- Undo/redo ----
        private fun pushUndo(snap: UndoSnap) {
            undoStack.add(snap)
            if (undoStack.size > E2_UNDO_LIMIT) undoStack.removeAt(0)
            redoStack.clear()
        }

        fun undo() {
            if (undoStack.isEmpty()) return
            val snap = undoStack.removeAt(undoStack.size - 1)
            redoStack.add(snap)
            applySnap(snap, false)
        }

        fun redo() {
            if (redoStack.isEmpty()) return
            val snap = redoStack.removeAt(redoStack.size - 1)
            undoStack.add(snap)
            applySnap(snap, true)
        }

        private fun applySnap(snap: UndoSnap, forward: Boolean) {
            val objs = objects()
            when (snap.action) {
                "place" -> {
                    if (forward) {
                        objs.add(minOf(snap.index, objs.size), snap.obj?.let { cloneObj(it) } ?: LinkedHashMap())
                    } else if (snap.index >= 0 && snap.index < objs.size) {
                        objs.removeAt(snap.index)
                    }
                }
                "place-many" -> {
                    val many = snap.objs ?: emptyList()
                    if (forward) objs.addAll(minOf(snap.index, objs.size), cloneObjs(many))
                    else repeat(minOf(many.size, objs.size - minOf(snap.index, objs.size))) { objs.removeAt(minOf(snap.index, objs.size)) }
                }
                "erase" -> {
                    if (forward) {
                        if (snap.index >= 0 && snap.index < objs.size) objs.removeAt(snap.index)
                    } else objs.add(minOf(snap.index, objs.size), snap.obj?.let { cloneObj(it) } ?: LinkedHashMap())
                }
                "change" -> {
                    if (snap.index >= 0 && snap.index < objs.size) {
                        val src = if (forward) snap.obj else snap.prevObj
                        objs[snap.index] = src?.let { cloneObj(it) } ?: LinkedHashMap()
                    }
                }
                "generate" -> {
                    val src = if (forward) snap.generated else snap.obj
                    if (src != null) level = LevelData(LinkedHashMap(src))
                    rebuildLevel()
                    return
                }
            }
            rebuildLevel()
        }

    // ---- Операции редактора (методы Session) ----

        fun setSelected(tab: String, item: PaletteItem?) {
            state.tab = tab
            state.selected = item
        }

        fun catItem(type: String): PaletteItem? =
            CATALOG.asSequence().flatMap { it.items.asSequence() }.firstOrNull { it.type == type }

        fun switchTab(tab: String) {
            if (CATALOG.any { it.key == tab }) state.tab = tab
        }

        /** e2WorldFromClient (08-editor.js:303-315). */
        fun worldFromClient(clientX: Double, clientY: Double): Pair<Double, Double> {
            val groundY = VIEWPORT_HEIGHT - GROUND_HEIGHT
            val wx = state.camX + clientX / state.zoom
            val wy = (groundY - clientY) / state.zoom
            return wx to wy
        }

        /** e2ScreenFromWorld (08-editor.js:316-318). */
        fun screenFromWorld(wx: Double, wy: Double): Pair<Double, Double> {
            val groundY = VIEWPORT_HEIGHT - GROUND_HEIGHT
            return ((wx - state.camX) * state.zoom) to (groundY - wy * state.zoom)
        }

        /** e2Snap (08-editor.js:318-321). */
        fun snap(wx: Double, wy: Double): Pair<Double, Double> {
            val beat = if (state.snapEnabled) jsRound(wx / PIXELS_PER_BEAT / state.gridSnap) * state.gridSnap
                       else wx / PIXELS_PER_BEAT
            val y = jsRound(wy / E2_UNIT) * E2_UNIT
            return beat to y
        }

        /** e2PlaceAt (08-editor.js:1012-1038). */
        fun place(item: PaletteItem, beat: Double, y: Double) {
            if (item.type.startsWith("prefab_")) {
                val baseV = max(1.0, jsRound(y / E2_UNIT))
                val count = if (item.type == "prefab_well") 4 else 5
                val made = ArrayList<MutableMap<String, Any?>>()
                for (i in 0 until count) {
                    val v = when (item.type) {
                        "prefab_stairs" -> baseV + i * 2.0
                        "prefab_terrace" -> baseV + (i / 2) * 2.0
                        else -> baseV + (count - i) * 2.0
                    }
                    made.add(linkedMapOf(
                        "type" to "platform", "beat" to beat + i, "v" to v,
                        "w" to if (item.type == "prefab_terrace") 2 else 1,
                    ))
                }
                pushUndo(UndoSnap("place-many", objs = cloneObjs(made), index = objects().size))
                objects().addAll(made)
                rebuildLevel()
                return
            }
            val o = linkedMapOf<String, Any?>("type" to item.type, "beat" to beat, "y" to y)
            item.defaults.forEach { (k, v) -> o[k] = deepCopy(v) }
            if (item.type == "gravity" || item.type == "spike_carpet") {
                o["toBeat"] = beat + (item.defaults["toBeat"] as? Number)?.toDouble().let { if (it == null || it == 0.0) 4.0 else it }
            }
            if (item.type == "coin" || item.type == "relic" || item.type == "ring") o["id"] = ++uidCounter
            if (item.type == "coin") o["artId"] = 1
            pushUndo(UndoSnap("place", obj = cloneObj(o), index = objects().size))
            objects().add(o)
            rebuildLevel()
        }

        /** e2EraseAt (08-editor.js:1040-1048). */
        fun eraseAt(beat: Double, y: Double) {
            val idx = findHit(beat * PIXELS_PER_BEAT, y, E2_UNIT)
            if (idx < 0) return
            val removed = objects().removeAt(idx)
            pushUndo(UndoSnap("erase", obj = cloneObj(removed), index = idx))
            rebuildLevel()
        }

        /** e2Copy / e2Paste / e2DuplicateSelected (08-editor.js:656-687). */
        fun copy() {
            if (state.selectedIdx < 0 || state.selectedIdx >= objects().size) return
            state.clipboard = cloneObj(objects()[state.selectedIdx])
        }

        fun paste() {
            val src = state.clipboard ?: return
            val o = cloneObj(src)
            o["id"] = ++uidCounter
            o["beat"] = (o["beat"] as? Number)?.toDouble()?.plus(state.gridSnap) ?: state.gridSnap
            val idx = if (state.selectedIdx < 0) objects().size else minOf(state.selectedIdx + 1, objects().size)
            pushUndo(UndoSnap("place", obj = cloneObj(o), index = idx))
            objects().add(idx, o)
            state.selectedIdx = idx
            rebuildLevel()
        }

        fun duplicateSelected() {
            if (state.selectedIdx < 0 || state.selectedIdx >= objects().size) return
            val o = cloneObj(objects()[state.selectedIdx])
            // `if (o.id) o.id = ++uidCounter;` — id перевыдаётся ТОЛЬКО если он был
            // и был ненулевым. Безусловная перевыдача добавляла `id` блоку (S37).
            val hadId = (o["id"] as? Number)?.toDouble()
            if (hadId != null && hadId != 0.0) o["id"] = ++uidCounter
            o["beat"] = (o["beat"] as? Number)?.toDouble()?.plus(state.gridSnap) ?: state.gridSnap
            val idx = state.selectedIdx + 1
            pushUndo(UndoSnap("place", obj = cloneObj(o), index = idx))
            objects().add(idx, o)
            // e2DuplicateSelected НЕ трогает selectedIdx (08-editor.js:656-666):
            // выделение остаётся на исходном объекте, сдвигает его только e2Paste.
            rebuildLevel()
        }

        /** e2DeleteSelected (08-editor.js:690-697). */
        fun deleteSelected() {
            val idx = state.selectedIdx
            if (idx < 0 || idx >= objects().size) return
            val removed = objects().removeAt(idx)
            pushUndo(UndoSnap("erase", obj = cloneObj(removed), index = idx))
            state.selectedIdx = -1
            rebuildLevel()
        }

        /** e2ApplyProps (08-editor.js:719-735). */
        fun applyProps(beat: Any?, groupId: Double, layer: Double, z: Double) {
            val idx = state.selectedIdx
            if (idx < 0 || idx >= objects().size) return
            val prev = cloneObj(objects()[idx])
            val o = cloneObj(prev)
            val b = when (beat) {
                is Number -> beat.toDouble()
                is String -> beat.toDoubleOrNull() ?: return
                else -> return
            }
            if (b.isNaN() || b.isInfinite()) return
            o["beat"] = max(0.0, if (state.snapEnabled) jsRound(b / state.gridSnap) * state.gridSnap else b)
            o["groupId"] = max(0.0, groupId)
            o["layer"] = layer
            o["z"] = layer
            objects()[idx] = o
            pushUndo(UndoSnap("change", obj = cloneObj(o), prevObj = prev, index = idx))
            rebuildLevel()
        }

        /** e2CycleArtifact (08-editor.js:737-748). */
        fun cycleArtifact() {
            val idx = state.selectedIdx
            if (idx < 0 || idx >= objects().size) return
            if (objects()[idx]["type"] != "coin") return
            val prev = cloneObj(objects()[idx])
            val o = cloneObj(prev)
            val rawId = (o["artId"] as? Number)?.toLong()
                ?: ((((o["id"] as? Number)?.toLong() ?: 1L) - 1L).mod(8L)) + 1L
            o["artId"] = (rawId.mod(8L)) + 1L
            objects()[idx] = o
            pushUndo(UndoSnap("change", obj = cloneObj(o), prevObj = prev, index = idx))
            rebuildLevel()
        }

        // ---- Hit-test (08-editor.js:1195-1230) ----
        fun objZ(o: Map<String, Any?>): Double =
            when (val v = o["z"]) { is Number -> v.toDouble(); else -> Z_DEFAULT }

        fun sortedByZ(arr: List<Map<String, Any?>>): List<Map<String, Any?>> =
            arr.sortedBy { objZ(it) }

        fun hitTest(o: Map<String, Any?>, wx: Double, wy: Double, gridSize: Double): Boolean {
            val beat = (o["beat"] as? Number)?.toDouble() ?: 0.0
            val cy0 = (o["y"] as? Number)?.toDouble() ?: 0.0
            var dx = wx - (beat * PIXELS_PER_BEAT + 22.0)
            var dy = wy - (cy0 + 22.0)
            val rot = (o["rotation"] as? Number)?.toDouble() ?: 0.0
            if (rot != 0.0) {
                val c = cos(-rot); val s = sin(-rot)
                val rx = dx * c - dy * s
                val ry = dx * s + dy * c
                dx = rx; dy = ry
            }
            val hw = ((o["w"] as? Number)?.toDouble() ?: 44.0) / 2.0 + gridSize * 0.35
            val hh = ((o["h"] as? Number)?.toDouble() ?: 44.0) / 2.0 + gridSize * 0.35
            return abs(dx) <= hw && abs(dy) <= hh
        }

        fun findHit(wx: Double, wy: Double, gridSize: Double): Int {
            val arr = sortedByZ(objects())
            for (i in arr.indices.reversed()) {
                if (hitTest(arr[i], wx, wy, gridSize)) {
                    val identity = arr[i]
                    return objects().indexOfFirst { it === identity }
                }
            }
            return -1
        }

        // ---- Жесты (08-editor.js:526-625) ----
        fun pointerDown(id: Int, clientX: Double, clientY: Double, now: Double) {
            val st = state
            st.pointers[id] = Pointer(clientX, clientY)
            if (st.pointers.size == 2) {
                val pts = st.pointers.values.toList()
                val d = hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y)
                val cx = (pts[0].x + pts[1].x) / 2.0
                st.pinch = Pinch(d, st.zoom, st.camX, cx)
                st.down = null
                st.longPress = null
                return
            }
            if (st.pointers.size == 1) {
                st.down = Down(clientX, clientY, id)
                // longPress ставится только когда нет выбранного инструмента и есть объект под пальцем
                if (st.selected == null) {
                    val (wx, wy) = worldFromClient(clientX, clientY)
                    val hit = findHit(wx, wy, E2_UNIT)
                    if (hit >= 0) st.longPress = LongPress(id, clientX, clientY, hit, now + 0.5)
                }
            }
        }

        fun pointerMove(id: Int, clientX: Double, clientY: Double) {
            val st = state
            if (!st.pointers.containsKey(id)) return
            val prev = st.pointers[id]!!
            st.pointers[id] = Pointer(clientX, clientY)
            if (st.pointers.size >= 2 && st.pinch != null) {
                val pts = st.pointers.values.toList()
                val d = hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y)
                val pinch = st.pinch!!
                val z = (pinch.zoom0 * d / pinch.d0).coerceIn(0.5, 3.0)
                st.zoom = z
                val cx = (pts[0].x + pts[1].x) / 2.0
                st.camX = max(0.0, pinch.camX0 - (cx - pinch.cx0) / z)
                return
            }
            val down = st.down ?: return
            if (down.id != id) return
            if (hypot(clientX - down.x, clientY - down.y) > 20.0) down.moved = true
            if (down.moved && st.selected == null) {
                st.camX = max(0.0, st.camX - (clientX - prev.x) / st.zoom)
                st.longPress = null
            }
            val lp = st.longPress
            if (lp != null && lp.id == id && hypot(clientX - lp.x, clientY - lp.y) > 12.0) st.longPress = null
        }

        fun pointerUp(id: Int, clientX: Double, clientY: Double) {
            val st = state
            st.pointers.remove(id)
            if (st.pointers.size < 2) st.pinch = null
            val down = st.down ?: return
            if (down.id != id) return
            st.down = null
            st.longPress = null
            if (hypot(clientX - down.x, clientY - down.y) > 20.0) return
            val (wx, wy) = worldFromClient(clientX, clientY)
            val (beat, y) = snap(wx, wy)
            val item = st.selected
            if (item == null) {
                st.selectedIdx = findHit(wx, wy, E2_UNIT)
            } else if (item.type == "erase") {
                eraseAt(beat, y)
                st.ghost = null
            } else {
                place(item, beat, y)
                st.ghost = null
            }
        }

        fun checkLongPress(now: Double) {
            val lp = state.longPress ?: return
            if (lp.fired || now < lp.due) return
            lp.fired = true
            state.selectedIdx = lp.idx
        }

        // ---- Сохранение / загрузка / черновик (09-api.js) ----
        fun saveLevel(data: Map<String, Any?> = level.fields): Map<String, Any?> {
            val fields = LinkedHashMap(data)
            val locs = fields["locations"]
            if (locs !is MutableList<*> || locs.isEmpty()) {
                fields["locations"] = LOCATION_PRESETS.map { LinkedHashMap(it) }.toMutableList()
            }
            level = LevelData(fields)
            storage["gd_level"] = json(level.fields)
            rebuildLevel()
            return level.fields
        }

        fun loadLevel(data: Map<String, Any?>?): Map<String, Any?>? {
            if (data != null && data["objects"] is List<*>) {
                level = LevelData(LinkedHashMap(data))
                rebuildLevel()
                saveLevel(level.fields)
                return level.fields
            }
            val raw = storage["gd_level"] ?: return null
            val parsed = try { asMap(parseJson(raw)) } catch (e: Exception) { null } ?: return null
            level = LevelData(LinkedHashMap(parsed))
            rebuildLevel()
            return level.fields
        }

        fun exportLevel(): String = encodeLevel(level.fields)

        fun importLevel(str: String): Map<String, Any?>? {
            val data = decodeLevel(str) ?: return null
            level = LevelData(LinkedHashMap(data))
            rebuildLevel()
            return level.fields
        }

        fun saveEditor2Draft() { storage["gd_editor_draft"] = json(level.fields) }

        fun maybeAutosave(now: Double) {
            if (!state.open) return
            if (now - state.lastAutosave >= 5.0) {
                saveEditor2Draft()
                state.lastAutosave = now
            }
        }

        fun open() { state.open = true }
        fun close() { state.open = false; saveEditor2Draft() }

        /** startEditor2Test (08-editor.js:254-263): закрыть редактор, сохранить черновик, пометить тест. */
        fun startEditor2Test(requestedBeat: Double): Double {
            close()
            testingFromEditor = true
            return safeEditorTestBeat(requestedBeat)
        }

        /** returnToEditor2 (08-editor.js:280-301): вернуться из теста в редактор. */
        fun returnToEditor2() {
            testingFromEditor = false
            open()
        }

        /** safeEditorTestBeat (08-editor.js:237-253). */
        fun safeEditorTestBeat(requestedBeat: Double): Double {
            val max = max(1.0, levelLength / PIXELS_PER_BEAT - 3.0)
            var beat = requestedBeat.coerceIn(0.0, max)
            repeat(16) {
                if (!blockedAt(beat)) return round3(beat)
                beat -= 1.0
                if (beat < 0.0) return 0.0
            }
            return round3(beat)
        }

        private fun blockedAt(beat: Double): Boolean {
            val x = beat * PIXELS_PER_BEAT
            val pw = 40.0
            val ph = 40.0
            return levelObjects.any { o ->
                o.implemented && x + pw > o.x && x < o.x + o.w &&
                    0.0 < o.y + o.h && ph > o.y
            }
        }
        private fun round3(x: Double): Double = floor(x * 1000.0 + 0.5) / 1000.0

        fun e2LocationList(): MutableList<MutableMap<String, Any?>> {
            var locs = level.fields["locations"] as? MutableList<MutableMap<String, Any?>>
            if (locs == null || locs.isEmpty()) {
                locs = LOCATION_PRESETS.map { LinkedHashMap(it) }.toMutableList()
                level.fields["locations"] = locs
            }
            return locs
        }

        fun addLocation() {
            val locs = e2LocationList()
            val last = locs.lastOrNull()?.get("fromBeat") as? Number
            locs.add(linkedMapOf(
                "name" to "НОВАЯ",
                "fromBeat" to ((last?.toDouble() ?: 0.0) + 12.0),
                "skyTop" to "#101828", "skyBottom" to "#1e293b",
                "groundColor" to "#334155", "accent" to "#38bdf8",
            ))
            saveLevel(level.fields)
        }

        fun changeLocation(index: Int, key: String, value: Any?) {
            val locs = e2LocationList()
            if (index !in locs.indices) return
            locs[index][key] = if (key == "fromBeat") max(0.0, (value as? Number)?.toDouble() ?: 0.0) else value
            saveLevel(level.fields)
        }

        /**
         * `onE2SoundInput` для `data-bpm` (`08-editor.js:830-833`): значение
         * кладётся в `currentLevelData.musicConfig.bpm` (панель звука создаёт
         * musicConfig при первом обращении), верхнеуровневый `bpm` НЕ меняется;
         * затем `saveLevel(currentLevelData)`.
         */
        fun setBpm(bpm: Number) {
            val cfg = e2MusicConfig()
            val raw = bpm.toDouble()
            val v = max(60.0, min(300.0, if (raw == 0.0) 128.0 else raw))
            cfg["bpm"] = v
            saveLevel(level.fields)
        }

        /**
         * `e2MusicConfig()` (`08-editor.js:803-806`): при отсутствии `musicConfig`
         * создаётся из `music.currentMusicConfig()` — bpm от CONFIG, master 1,
         * слои bass/drums/lead/fx по 1.
         */
        fun e2MusicConfig(): MutableMap<String, Any?> {
            @Suppress("UNCHECKED_CAST")
            val existing = level.fields["musicConfig"] as? MutableMap<String, Any?>
            if (existing != null) return existing
            val fresh = linkedMapOf<String, Any?>(
                "bpm" to ((level.fields["bpm"] as? Number)?.toDouble() ?: 128.0),
                "master" to 1.0,
                "layers" to linkedMapOf<String, Any?>(
                    "bass" to 1.0, "drums" to 1.0, "lead" to 1.0, "fx" to 1.0,
                ),
            )
            level.fields["musicConfig"] = fresh
            return fresh
        }
        fun setCameraX(x: Double) { state.camX = max(0.0, x) }
        fun setZoom(z: Double) { state.zoom = z.coerceIn(0.5, 3.0) }
        fun toggleSnap() { state.snapEnabled = !state.snapEnabled }
        fun cycleGrid() {
            state.gridSnap = when (state.gridSnap) {
                0.25 -> 0.5
                0.5 -> 1.0
                else -> 0.25
            }
        }
    }
}
