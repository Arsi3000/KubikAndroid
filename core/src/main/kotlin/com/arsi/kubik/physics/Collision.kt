package com.arsi.kubik.physics

import com.arsi.kubik.level.WorldObject
import kotlin.math.min

/**
 * Столкновения игрока с объектами уровня — порт `checkCollisions` из оригинала
 * (src/06-physics/06-physics.js, около строки 358).
 *
 * Главное, что выяснилось при переносе и что легко сделать неправильно:
 *
 *  1. В оригинале НЕТ флагов «смертельный» / «опора». Поля `deadly` и `solid`
 *     выставляются только у декора (чтобы он никогда не убивал). Всё остальное
 *     решает `switch` по типу объекта. Поэтому правила здесь — таблица типов,
 *     а не чтение флагов.
 *  2. Хитбокс берётся ПОЛНЫЙ: `(px+pw) > cx && px < cx+ow` и
 *     `py < oy+oh && py+ph > oy`. Никаких отступов. Если добавить «честный»
 *     отступ, игра станет заметно легче — это уже не порт.
 *  3. Блок убивает, если в него вошли сбоку или снизу: посадка засчитывается
 *     только при падении сверху (`vy < 0` и в прошлом кадре игрок был не ниже верха).
 *  4. `platform_oneway` пропускает сквозь себя — единственное исключение.
 *
 * Порядок важен: оригинал выходит из цикла на первом совпадении, а порядок
 * объектов в уровне — это порядок `uid`. Поэтому обход идёт по возрастанию uid.
 */

/** Прямоугольник в мировых координатах: x — левый край, y — низ. */
data class Aabb(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right: Double get() = x + w
    val top: Double get() = y + h
    val centerX: Double get() = x + w / 2
    val centerY: Double get() = y + h / 2
}

/** Чем закончился контакт. */
sealed class Contact {
    /** Игрок умер: причина — тип объекта, как в оригинале (`die(reason)`). */
    data class Death(val reason: String, val obj: WorldObject) : Contact()

    /** Игрок встал на опору сверху: новая высота и обнуление вертикальной скорости. */
    data class Landed(val top: Double, val obj: WorldObject) : Contact()

    /** Потолок: игрок упёрся, скорость обнуляется. */
    data class CeilingBlock(val newY: Double, val obj: WorldObject) : Contact()

    /** Прыжок на врага сверху: враг снят, игрок подпрыгивает. */
    data class Stomp(val obj: WorldObject) : Contact()

    /** Ничего не произошло. */
    object None : Contact()
}

object Collision {

    /** Хитбокс игрока. В оригинале ширина равна высоте блока игрока. */
    fun playerBox(state: PlayerState): Aabb = Aabb(state.x, state.y, state.h, state.h)

    fun overlaps(a: Aabb, b: Aabb): Boolean =
        a.x < b.right && a.right > b.x && a.y < b.top && a.top > b.y

    /** Пересечение прямоугольника с кругом: используется для пилы, шестерни, цепной пилы. */
    fun overlapsCircle(box: Aabb, cx: Double, cy: Double, r: Double): Boolean {
        val nx = box.centerX.coerceIn(cx - r, cx + r)
        val ny = box.centerY.coerceIn(cy - r, cy + r)
        val dx = box.centerX - nx
        val dy = box.centerY - ny
        return dx * dx + dy * dy < r * r + 1e-9
    }

    /**
     * Склон под игроком (порт `applySlopes`, 06-physics.js:68–86).
     *
     * В оригинале вызывается внутри physicsStep сразу после интегрирования и ДО проверки
     * столкновений. Возвращает состояние, в котором игрок стоит на поверхности склона.
     *
     * Sweep по движению (`prevY = py - vy*dt`) нужен, чтобы быстрый полёт не проскакивал
     * склон насквозь: за один кадр игрок успевает перескочить поверхность целиком.
     *
     * @param beat доля бита — здесь не нужна, оставлена для единообразия с check()
     */
    private var cachedRef: List<WorldObject>? = null
    private var cachedSorted: List<WorldObject> = emptyList()

    /** Сортировка по uid с кэшем на тождество списка: один и тот же world — один результат. */
    private fun sortedCache(world: List<WorldObject>): List<WorldObject> {
        if (cachedRef === world) return cachedSorted
        cachedSorted = world.sortedBy { it.uid }
        cachedRef = world
        return cachedSorted
    }

    fun slopeSupport(state: PlayerState, world: List<WorldObject>, dt: Double): PlayerState {
        var p = state
        val half = p.h                       // хитбокс полный, ширина равна высоте
        for (obj in world) {
            if (obj.type != "slope" || !obj.implemented) continue
            if (p.x + half < obj.x || p.x > obj.x + obj.w) continue
            val t = ((p.x - obj.x) / obj.w).coerceIn(0.0, 1.0)
            val slopeHeight = obj.y + if (obj.dir == "up") t * obj.h else (1 - t) * obj.h
            val prevY = p.y - p.vy * dt
            val crossed = prevY >= slopeHeight && p.y <= slopeHeight
            if (crossed || (p.y < slopeHeight && p.y > slopeHeight - obj.h - 4)) {
                p = p.copy(
                    y = slopeHeight,
                    vy = if (p.vy < 0) 0.0 else p.vy,
                    grounded = true,
                )
                // dustAt(...) — частиц у нас пока нет; когда появятся, звать здесь
            }
        }
        return p
    }

    /**
     * Сдвиг качающегося объекта по X.
     *
     * В оригинале спайк-цепочка качается, и коллизия следует за картинкой. У нас картинка
     * статична (вся сцена — неподвижный буфер), поэтому качание хитбокса давало бы смерть
     * от пустого места. Пока шип не рисуется качающимся, хитбокс тоже не качается:
     * игра должна быть честной, даже если это расходится с оригиналом на ±24 px.
     *
     * Вернуть формулу, когда появится анимация:
     *   obj.x + sin(beat * (obj.swingSpeed ?: 2.0) * 2π) * (obj.swingAmp ?: 24.0)
     */
    fun swingX(obj: WorldObject, beat: Double): Double = obj.x

    /**
     * Один проход по объектам, как в оригинале: первое совпадение решает судьбу кадра.
     *
     * @param prevY высота игрока в прошлом кадре (в оригинале `py - vy*dt`)
     * @param beat доля бита — для качающихся объектов
     */
    fun check(
        state: PlayerState,
        world: List<WorldObject>,
        prevY: Double,
        dt: Double,
        beat: Double = 0.0,
        ignored: Set<Long> = emptySet(),
    ): Contact {
        val px = state.x
        val py = state.y
        val pw = state.h
        val ph = state.h

        // порядок обхода = порядок uid (в оригинале — порядок массива level)
        // uid стабильны в пределах уровня, поэтому сортированный список кэшируем:
        // сортировка 6000 объектов каждый кадр — это лишние 60 аллокаций в секунду.
        val ordered = if (world.size > 1 && world[0].uid > world[world.size - 1].uid) {
            sortedCache(world)
        } else {
            world
        }

        for (obj in ordered) {
            if (!obj.implemented) continue
            if (obj.uid in ignored) continue      // уже снят (например, враг под прыжком)
            if (obj.type == "orb" || obj.type == "pad") continue      // активируются отдельно
            if (obj.type == "coin" || obj.type == "relic" || obj.type == "secret") continue
            if (obj.type == "trigger" || obj.type == "gravity" || obj.type == "portal") continue
            if (obj.type == "ring") continue                           // отдельный обработчик

            val cx = if (obj.type == "spike_chain") swingX(obj, beat) else obj.x
            val overlapX = (px + pw) > cx && px < (cx + obj.w)
            val overlapY = py < (obj.y + obj.h) && (py + ph) > obj.y
            if (!overlapX || !overlapY) continue

            when (obj.type) {
                "spike", "spike_small", "spike_chain" -> return Contact.Death("spike", obj)

                "saw" -> {
                    val r = (obj.radius ?: (obj.w / 2)) + min(pw, ph) / 2
                    if (overlapsCircle(Aabb(px, py, pw, ph), obj.x + obj.w / 2, obj.y + obj.h / 2, r)) {
                        return Contact.Death("saw", obj)
                    }
                }

                "gear", "chain_saw" -> {
                    val r = (obj.radius ?: (obj.w / 2)) + min(pw, ph) / 2
                    if (overlapsCircle(Aabb(px, py, pw, ph), obj.x + obj.w / 2, obj.y + obj.h / 2, r)) {
                        return Contact.Death(obj.type, obj)
                    }
                }

                "chain_block", "arrow_block", "spike_carpet" -> return Contact.Death(obj.type, obj)

                "enemy" -> {
                    // сбивается прыжком сверху
                    return if (state.vy < 0 && (py + ph - obj.y) < obj.h * 0.5) {
                        Contact.Stomp(obj)
                    } else {
                        Contact.Death("enemy", obj)
                    }
                }

                "floor" -> {
                    val top = obj.y + obj.h
                    return if (state.vy < 0 && prevY >= top - 1) Contact.Landed(top, obj)
                    else Contact.Death("floor", obj)
                }

                "ceiling" -> {
                    return if (state.vy > 0 && prevY <= obj.y + 1) Contact.CeilingBlock(obj.y - ph, obj)
                    else Contact.Death("ceiling", obj)
                }

                "platform", "platform_half", "platform_oneway" -> {
                    val top = obj.y + obj.h
                    val land = state.vy < 0 && prevY >= top - 1
                    if (land) return Contact.Landed(top, obj)
                    if (obj.oneway != true) return Contact.Death(obj.type, obj)
                }

                "block" -> {
                    val top = obj.y + obj.h
                    return if (state.vy < 0 && prevY >= top) Contact.Landed(top, obj)
                    else Contact.Death("block", obj)
                }

                "slope" -> Unit   // склон не убивает и не блокирует: он подставляет опору, см. slopeSupport
                else -> Unit
            }
        }
        return Contact.None
    }

    /**
     * Сбор монет и реликвий: в оригинале это отдельная ветка, но геометрия та же —
     * полное пересечение прямоугольников.
     */
    fun pickups(
        state: PlayerState,
        world: List<WorldObject>,
        already: Set<Long>,
        ignored: Set<Long> = emptySet(),
    ): List<WorldObject> {
        val px = state.x
        val py = state.y
        val pw = state.h
        val ph = state.h
        val out = ArrayList<WorldObject>()
        for (obj in world) {
            if (obj.type != "coin" && obj.type != "relic" && obj.type != "secret") continue
            if (already.contains(obj.uid) || obj.uid in ignored) continue
            if ((px + pw) > obj.x && px < obj.x + obj.w && py < obj.y + obj.h && (py + ph) > obj.y) {
                out += obj
            }
        }
        return out
    }
}
