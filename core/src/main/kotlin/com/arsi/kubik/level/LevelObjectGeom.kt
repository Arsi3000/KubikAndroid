package com.arsi.kubik.level

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Вход normalizeObject — «сырой» объект уровня из JS.
 * Все поля, кроме type и beat, nullable: в JS они могут быть undefined.
 * [v] имеет приоритет над [y] (блоки снизу против старых пиксельных координат).
 */
data class RawObject(
    val type: String,
    val beat: Double,
    val v: Double? = null,
    val y: Double? = null,
    val height: Double? = null,
    val r: Double? = null,
    val color: String? = null,
    val mode: String? = null,
    val speed: Double? = null,
    val dir: Any? = null,
    val letter: String? = null,
    val id: Any? = null,
    val artId: Any? = null,
    val toId: Double? = null,
    val fromBeat: Double? = null,
    val toBeat: Double? = null,
    val w: Double? = null,
    val h: Double? = null,
    val rotSpeed: Double? = null,
    val action: String? = null,
    val target: Any? = null,
    val value: Any? = null,
    val dx: Double? = null,
    val dy: Double? = null,
    val flip: Boolean? = null,
    // COMMON-TAIL / остальные редакторские атрибуты (03-fx:727-737)
    val z: Double? = null,
    val groupId: Double? = null,
    val layer: Double? = null,
    val rotation: Double? = null,
    val hitPadX: Double? = null,
    // Редкие поля веток switch
    val ease: Double? = null,
    val yTop: Double? = null,
    val yBottom: Double? = null,
    val opacity: Double? = null,
    val swingAmp: Double? = null,
    val swingSpeed: Double? = null,
    val hp: Double? = null,
    val bars: Double? = null,
    val kind: String? = null,
)

/**
 * Результат normalizeObject. Поля в точности соответствуют ключам эталонного
 * JSON (50 ключей, см. geometry-reference.json); uid намеренно исключён —
 * это счётчик вызовов, в эталоне вместо него хранится порядковый номер.
 */
data class WorldObject(
    val uid: Long,
    val type: String,
    val beat: Double,
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val implemented: Boolean,
    val flip: Boolean? = null,
    val radius: Double? = null,
    val rotSpeed: Double? = null,
    val rot: Double? = null,
    val fromBeat: Double? = null,
    val toBeat: Double? = null,
    val rows: Double? = null,
    val oneway: Boolean? = null,
    val id: Any? = null,
    val toId: Double? = null,
    val _cooldownUntil: Double? = null,
    val letter: String? = null,
    val mode: String? = null,
    val speed: Any? = null,
    val dir: Any? = null,
    val color: String? = null,
    val _used: Boolean? = null,
    val deco: Boolean? = null,
    val solid: Boolean? = null,
    val deadly: Boolean? = null,
    val artId: Any? = null,
    val action: String? = null,
    val target: Any? = null,
    val value: Any? = null,
    val dx: Double? = null,
    val dy: Double? = null,
    val _fired: Boolean? = null,
    val ease: Double? = null,
    val yTop: Double? = null,
    val yBottom: Double? = null,
    val kind: String? = null,
    val opacity: Double? = null,
    val swingAmp: Double? = null,
    val swingSpeed: Double? = null,
    val hp: Double? = null,
    val alive: Boolean? = null,
    val bars: Double? = null,
    val z: Double? = null,
    val groupId: Double? = null,
    val layer: Double? = null,
    val rotation: Double? = null,
    val _minX: Double = 0.0,
    val _maxX: Double = 0.0,
) {
    /** UID не участвует в золотом тесте — он зависит от порядка вызовов. */
    fun withoutUid(): Map<String, Any?> = linkedMapOf(
        "type" to type, "beat" to beat, "x" to x, "y" to y, "w" to w, "h" to h,
        "implemented" to implemented, "flip" to flip, "radius" to radius,
        "rotSpeed" to rotSpeed, "rot" to rot, "fromBeat" to fromBeat,
        "toBeat" to toBeat, "rows" to rows, "oneway" to oneway, "id" to id,
        "toId" to toId, "_cooldownUntil" to _cooldownUntil, "letter" to letter,
        "mode" to mode, "speed" to speed, "dir" to dir, "color" to color,
        "_used" to _used, "deco" to deco, "solid" to solid, "deadly" to deadly,
        "artId" to artId, "action" to action, "target" to target, "value" to value,
        "dx" to dx, "dy" to dy, "_fired" to _fired, "ease" to ease,
        "yTop" to yTop, "yBottom" to yBottom, "kind" to kind, "opacity" to opacity,
        "swingAmp" to swingAmp, "swingSpeed" to swingSpeed, "hp" to hp,
        "alive" to alive, "bars" to bars, "z" to z, "groupId" to groupId,
        "layer" to layer, "rotation" to rotation, "_minX" to _minX, "_maxX" to _maxX,
    )
}

/** BLOCK_LETTERS из 02-dom-state.js:222 — в оригинале их ПЯТЬ, не шесть. */
private val BLOCK_LETTERS = mapOf("D" to 1.0, "J" to 2.0, "S" to 3.0, "H" to 4.0, "F" to 5.0)

/** JS Number(x) || fallback: false/0/"" -> fallback. */
private fun jsNumber(x: Any?): Double? = when (x) {
    null -> null
    is Number -> x.toDouble()
    is Boolean -> if (x) 1.0 else 0.0
    is String -> x.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() }
    else -> null
}
private fun numOr(x: Any?, fallback: Double): Double = jsNumber(x)?.takeIf { it != 0.0 } ?: fallback
private fun numOrZero(x: Any?): Double = jsNumber(x) ?: 0.0
private fun jsTruthy(x: Any?): Boolean = when (x) {
    null -> false
    is Boolean -> x
    is Number -> x.toDouble() != 0.0 && !x.toDouble().isNaN()
    is String -> x.isNotEmpty()
    else -> true
}
/** JS Math.round: дробная часть .5 округляется к +бесконечности. */
private fun jsRound(x: Double): Double = floor(x + 0.5)

/**
 * Дословный порт normalizeObject из 03-fx/03-fx.js:545-739.
 * Порядок операций сохранён, включая переопределение id в common tail (line 733).
 *
 * @param unit CONFIG.blockUnit (44)
 * @param pixelsPerBeat CONFIG.pixelsPerBeat (200)
 * @param worldHeight worldPx() = worldBlocksHigh * blockUnit (616)
 * @param viewportHeight window.innerHeight — нужен только для yBottom по умолчанию у gravity
 * @param groundHeight CONFIG.groundHeight (100)
 * @param uid счётчик uid, инкрементируется на каждом вызове (1-based, как ++uidCounter)
 */
fun normalizeObject(
    raw: RawObject,
    unit: Double = 44.0,
    pixelsPerBeat: Double = 200.0,
    worldHeight: Double,
    viewportHeight: Double = 900.0,
    groundHeight: Double = 100.0,
    uid: Long = 1L,
): WorldObject {
    // v (блоки снизу) имеет приоритет над y (строки 548-550).
    val yPx = if (raw.v != null) jsNumber(raw.v)!! * unit else numOrZero(raw.y)

    // Defaults from lines 551; M mutable because every branch overwrites fields.
    var type = raw.type
    var beat = raw.beat
    var x = raw.beat * pixelsPerBeat
    var y = yPx
    var w = unit
    var h = unit
    var implemented = true
    var flip: Boolean? = null
    var radius: Double? = null
    var rotSpeed: Double? = null
    var rot: Double? = null
    var fromBeat: Double? = null
    var toBeat: Double? = null
    var rows: Double? = null
    var oneway: Boolean? = null
    var id: Any? = null
    var toId: Double? = null
    var cooldownUntil: Double? = null
    var letter: String? = null
    var mode: String? = null
    var speed: Any? = null
    var dir: Any? = null
    var color: String? = null
    var used: Boolean? = null
    var deco: Boolean? = null
    var solid: Boolean? = null
    var deadly: Boolean? = null
    var artId: Any? = null
    var action: String? = null
    var target: Any? = null
    var value: Any? = null
    var dx: Double? = null
    var dy: Double? = null
    var fired: Boolean? = null
    var ease: Double? = null
    var yTop: Double? = null
    var yBottom: Double? = null
    var kind: String? = null
    var opacity: Double? = null
    var swingAmp: Double? = null
    var swingSpeed: Double? = null
    var hp: Double? = null
    var alive: Boolean? = null
    var bars: Double? = null
    var z: Double? = null
    var groupId: Double? = null
    var layer: Double? = null
    var rotation: Double? = null

    when (raw.type) {
        // line 553
        "spike", "spike_chain" -> flip = raw.flip == true
        // lines 554-558
        "saw" -> {
            val r = numOr(raw.r, 1.0)
            radius = unit * r
            w = unit * 2 * r
            h = w
            rotSpeed = numOr(raw.rotSpeed, 2.0)
            rot = 0.0
        }
        // lines 562-576
        "floor", "ceiling" -> {
            implemented = true
            val fb = numOrZero(raw.fromBeat ?: raw.beat)
            val tb = numOrZero(raw.toBeat ?: (fb + 1))
            beat = fb
            fromBeat = fb
            toBeat = max(tb, fb + 0.25)
            x = fb * pixelsPerBeat
            w = (toBeat!! - fb) * pixelsPerBeat
            rows = max(1.0, numOr(raw.height, 1.0))
            h = unit * rows!!
            y = if (raw.type == "floor") 0.0 else worldHeight - h
        }
        // lines 578-583
        "platform", "platform_half", "platform_oneway" -> {
            implemented = true
            w = unit * numOr(raw.w, if (raw.type == "platform_half") 0.5 else 1.0)
            h = unit * if (raw.type == "platform_oneway") 0.25 else 0.5
            oneway = raw.type == "platform_oneway"
        }
        // lines 585-591
        "ring" -> {
            radius = unit * 0.9
            w = unit * 1.8
            h = unit * 1.8
            id = numOr(raw.id, 0.0)
            toId = numOr(raw.toId, 0.0)
            cooldownUntil = 0.0
        }
        // lines 593-596
        "block" -> {
            h = unit * (jsNumber(raw.height)?.takeIf { jsTruthy(raw.height) } ?: 1.0)
            if (jsTruthy(raw.letter)) {
                letter = raw.letter
                h = unit * (BLOCK_LETTERS[raw.letter]?.takeIf { it != 0.0 } ?: 1.0)
            }
        }
        // line 597
        "portal" -> {
            mode = raw.mode?.takeIf { jsTruthy(it) } ?: "cube"
            speed = raw.speed?.takeIf { jsTruthy(it) } // JS `|| null`
            h = unit * 3
        }
        // lines 598-603
        "slope" -> {
            implemented = true
            dir = if (raw.dir == "down") "down" else "up"
            h = unit * (jsNumber(raw.height)?.takeIf { jsTruthy(raw.height) } ?: 1.0)
            w = unit
        }
        // lines 604-608
        "spike_small" -> {
            implemented = true
            w = unit * 0.5
            h = unit * 0.5
        }
        // line 609
        "orb" -> {
            color = raw.color?.takeIf { jsTruthy(it) } ?: "yellow"
            w = unit * 0.6
            h = w
        }
        // lines 610-616
        "pad" -> {
            implemented = true
            color = raw.color?.takeIf { jsTruthy(it) } ?: "yellow"
            w = unit
            h = unit * 0.2
            used = false
        }
        // lines 617-623
        "deco_block" -> {
            implemented = true
            deco = true
            solid = false
            deadly = false
            w = unit * (jsNumber(raw.w)?.takeIf { jsTruthy(raw.w) } ?: 1.0)
            h = unit * (jsNumber(raw.h)?.takeIf { jsTruthy(raw.h) } ?: 1.0)
        }
        // lines 624-627
        "coin" -> {
            id = if (raw.id == null) 1 else raw.id
            artId = if (raw.artId == null) 1 else raw.artId
            w = unit * 0.6
            h = w
        }
        // line 629
        "relic" -> {
            id = raw.id // undefined остаётся null
            w = unit * 0.6
            h = w
        }
        // lines 630-639
        "trigger" -> {
            implemented = false
            action = raw.action?.takeIf { jsTruthy(it) } ?: "toggle"
            target = raw.target ?: 0 // JS `!= null` — 0 сохраняется
            value = raw.value
            dx = numOrZero(raw.dx)
            dy = numOrZero(raw.dy)
            w = unit * 0.4
            h = w
            fired = false
        }
        // lines 640-649
        "gravity" -> {
            toBeat = numOr(raw.toBeat, beat + 4)
            dir = if (raw.dir == -1 || raw.dir == -1.0) -1 else 1
            ease = max(0.05, numOr(raw.ease, 0.2))
            x = raw.beat * pixelsPerBeat
            w = (toBeat!! - raw.beat) * pixelsPerBeat
            yTop = numOrZero(raw.yTop)
            yBottom = numOr(raw.yBottom, viewportHeight - groundHeight)
            h = yBottom!! - yTop!!
        }
        // lines 651-654
        "secret" -> {
            implemented = true
            w = unit * 0.8
            h = w
        }
        // lines 655-660
        "blindZone" -> {
            implemented = false
            toBeat = numOr(raw.toBeat, raw.beat + 8)
            opacity = min(1.0, max(0.0, numOr(raw.opacity, 0.85)))
            w = (toBeat!! - raw.beat) * pixelsPerBeat
        }
        // lines 663-668
        "gear" -> {
            radius = unit * numOr(raw.r, 2.0)
            w = radius!! * 2
            h = w
            rotSpeed = numOr(raw.rotSpeed, 1.4)
            rot = 0.0
        }
        // lines 670-676
        "chain_saw" -> {
            radius = unit * numOr(raw.r, 0.9)
            w = radius!! * 2
            h = w
            swingAmp = numOr(raw.swingAmp, 40.0)
            swingSpeed = numOr(raw.swingSpeed, 2.0)
            rot = 0.0
        }
        // lines 678-683
        "chain_block" -> {
            w = unit * numOr(raw.w, 1.0)
            h = unit * numOr(raw.h, 1.0)
            swingAmp = numOr(raw.swingAmp, 40.0)
            swingSpeed = numOr(raw.swingSpeed, 2.0)
        }
        // lines 685-689
        "enemy" -> {
            w = unit * 0.9
            h = unit * 1.3
            hp = max(1.0, numOr(raw.hp, 1.0))
            alive = true
        }
        // lines 691-699
        "spike_carpet" -> {
            implemented = true
            val fb = numOrZero(raw.fromBeat ?: raw.beat)
            val tb = numOrZero(raw.toBeat ?: (fb + 2))
            beat = fb
            fromBeat = fb
            toBeat = max(tb, fb + 0.5)
            x = fb * pixelsPerBeat
            w = (toBeat!! - fb) * pixelsPerBeat
            h = unit * 0.5
        }
        // lines 701-705
        "arrow_block" -> {
            implemented = true
            w = unit
            h = unit
            dir = when (raw.dir) {
                "down", "left", "right" -> raw.dir
                else -> "up"
            }
        }
        // lines 707-712
        "prefab_stairs", "prefab_terrace", "prefab_well" -> {
            implemented = false
            w = unit * 5
            h = unit * 8
        }
        // lines 714-718
        "boss" -> {
            implemented = false
            bars = max(1.0, numOr(raw.bars, 8.0))
            hp = max(1.0, numOr(raw.hp, 12.0))
            w = numOr(raw.bars, 8.0) * pixelsPerBeat // JS: (o.bars || 8) * ppb
            h = unit * 4
        }
        // lines 720-724
        "weather" -> {
            implemented = false
            kind = raw.kind?.takeIf { jsTruthy(it) } ?: "rain"
            w = unit * 2
            h = unit * 4
        }
        // line 725
        else -> implemented = false
    }

    // COMMON TAIL (lines 727-733)
    if (raw.z != null && jsNumber(raw.z)?.let { !it.isNaN() && !it.isInfinite() } == true) z = raw.z
    if (raw.groupId != null) groupId = numOrZero(raw.groupId)
    if (raw.layer != null) {
        layer = numOrZero(raw.layer)
        z = layer
    }
    if (raw.rotation != null && jsNumber(raw.rotation)?.let { !it.isNaN() && !it.isInfinite() } == true) rotation = raw.rotation
    if (jsTruthy(raw.color) && raw.type != "orb") color = raw.color
    // JS: `if (raw.id !== undefined) o.id = raw.id` — null ТОЖЕ перезаписывает id.
    // RawObject.id nullable не различает null/undefined, поэтому и тот и другой
    // пишут null; для всех наших входов это совпадает с эталоном.
    if (raw.id != null) id = raw.id

    // Spatial index (lines 736-737). JS reads o.hitPadX (the RESULT), which
    // normalizeObject never assigns — so the pad is ALWAYS 4, even when the
    // raw input carries hitPadX. Don't "fix" this: the golden test relies on it.
    val pad = 4.0
    val minX = x - pad
    val maxX = x + w + pad

    return WorldObject(
        uid = uid, type = type, beat = beat, x = x, y = y, w = w, h = h,
        implemented = implemented, flip = flip, radius = radius, rotSpeed = rotSpeed,
        rot = rot, fromBeat = fromBeat, toBeat = toBeat, rows = rows, oneway = oneway,
        id = id, toId = toId, _cooldownUntil = cooldownUntil, letter = letter,
        mode = mode, speed = speed, dir = dir, color = color, _used = used,
        deco = deco, solid = solid, deadly = deadly, artId = artId, action = action,
        target = target, value = value, dx = dx, dy = dy, _fired = fired,
        ease = ease, yTop = yTop, yBottom = yBottom, kind = kind, opacity = opacity,
        swingAmp = swingAmp, swingSpeed = swingSpeed, hp = hp, alive = alive,
        bars = bars, z = z, groupId = groupId, layer = layer, rotation = rotation,
        _minX = minX, _maxX = maxX,
    )
}
