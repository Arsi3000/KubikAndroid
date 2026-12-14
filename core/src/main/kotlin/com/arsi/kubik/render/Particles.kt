package com.arsi.kubik.render

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Частицы — порт `explode()` и пула частиц из `03-fx.js` оригинала.
 *
 * Параметры не выдуманы, а сняты с оригинала агентом (эталон `tools/fx/fx-reference.json`,
 * разбор — `tools/fx/ПРАВИЛА-эффекты.md`):
 *
 * ```
 * угол      = rnd()*2π                      (полный круг)
 * скорость  = 150 + rnd()*300               px/с   (rand(150,450))
 * vx        = cos(a)*s
 * vy        = sin(a)*s + 100                (в оригинале -100: там y растёт вниз)
 * время     = 0.5 + rnd()*0.7               с      (rand(0.5,1.2))
 * размер    = 3 + rnd()*5                   px     (rand(3,8))
 * гравитация: vy -= 400*dt                  (в оригинале +400 к vy при y вниз)
 * сопротивление: vx *= 0.98 за кадр
 * альфа     = life / maxLife
 * ```
 *
 * ## Два отличия от оригинала и почему
 *
 * 1. **Свой генератор, а не `Math.random`.** Порт обязан быть воспроизводимым:
 *    на съёмке кадра частицы должны ложиться одинаково, иначе сравнивать снимки
 *    «до и после» нельзя.
 * 2. **Сопротивление по времени, а не по кадру.** В оригинале `vx *= 0.98` за КАДР —
 *    при 60 fps это 0,30 в секунду, при 30 fps 0,55. Одна и та же смерть выглядела бы
 *    по-разному на разных телефонах. Здесь `0.98^(60*dt)`: при 60 fps совпадает
 *    с оригиналом точно, при другой частоте сохраняет ту же скорость затухания.
 *
 * Пул фиксированного размера: мёртвая частица переиспользуется, аллокаций в кадре нет.
 * На телефоне сто новых объектов за кадр дают заметные подвисания от сборщика мусора.
 */
class Particles(private val capacity: Int = 550) {

    private val x = FloatArray(capacity)
    private val y = FloatArray(capacity)
    private val vx = FloatArray(capacity)
    private val vy = FloatArray(capacity)
    private val life = FloatArray(capacity)
    private val maxLife = FloatArray(capacity)
    private val size = FloatArray(capacity)
    private val cr = FloatArray(capacity)
    private val cg = FloatArray(capacity)
    private val cb = FloatArray(capacity)
    private var rndState: Int = 0x9E3779B9.toInt()

    /** Сколько частиц сейчас живо. */
    var alive: Int = 0
        private set

    /** Свой xorshift: воспроизводимость важнее «настоящей» случайности. */
    private fun rnd(): Float {
        rndState = rndState xor (rndState shl 13)
        rndState = rndState xor (rndState shr 17)
        rndState = rndState xor (rndState shl 5)
        return ((rndState.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f)
    }

    fun clear() {
        alive = 0
    }

    /**
     * Взрыв частиц — `explode(x, y, color, n)` оригинала.
     *
     * @param count число частиц; в оригинале 35 по умолчанию, по событиям 4…35
     * @param color цвет 0xRRGGBB уже разобранный в компоненты
     * @param upBias дополнительный подброс вверх, px/с (в оригинале 100)
     */
    fun burst(
        px: Float, py: Float,
        count: Int,
        color: FloatArray,
        upBias: Float = 100f,
    ) {
        for (i in 0 until count) {
            if (alive >= capacity) return
            val idx = alive++
            val a = rnd() * 6.2831855f
            val s = 150f + rnd() * 300f
            x[idx] = px
            y[idx] = py
            vx[idx] = cos(a) * s
            vy[idx] = sin(a) * s + upBias
            val t = 0.5f + rnd() * 0.7f
            life[idx] = t
            maxLife[idx] = t
            size[idx] = 3f + rnd() * 5f
            cr[idx] = color[0]
            cg[idx] = color[1]
            cb[idx] = color[2]
        }
    }

    /**
     * Шаг физики частиц. Вызывается только из игрового шага: на паузе частицы стоят.
     */
    fun update(dt: Float) {
        // 0.98 за кадр при 60 fps — та же скорость затухания на любой частоте кадров
        val drag = 0.98f.pow(60f * dt)
        var i = 0
        while (i < alive) {
            life[i] -= dt
            if (life[i] <= 0f) {
                // на место мёртвой переносим последнюю живую — массив не «худеет» дырами
                alive--
                if (i != alive) copy(alive, i)
                continue
            }
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            vy[i] -= 400f * dt
            vx[i] *= drag
            i++
        }
    }

    private fun copy(from: Int, to: Int) {
        x[to] = x[from]; y[to] = y[from]; vx[to] = vx[from]; vy[to] = vy[from]
        life[to] = life[from]; maxLife[to] = maxLife[from]; size[to] = size[from]
        cr[to] = cr[from]; cg[to] = cg[from]; cb[to] = cb[from]
    }

    /** Средняя вертикальная скорость живых частиц — для тестов: гравитация её уменьшает. */
    fun averageVy(): Float {
        if (alive == 0) return 0f
        var sum = 0f
        for (i in 0 until alive) sum += vy[i]
        return sum / alive
    }

    /** Текущие координаты живых частиц плоским списком — для тестов и отладки. */
    fun positions(): List<Float> {
        val out = ArrayList<Float>(alive * 2)
        for (i in 0 until alive) { out += x[i]; out += y[i] }
        return out
    }

    /** Дописать живые частицы в буфер инстансов. @return сколько добавлено */
    fun emitTo(buffer: InstanceBuffer): Int {
        var added = 0
        for (i in 0 until alive) {
            val k = (life[i] / maxLife[i]).coerceIn(0f, 1f)
            // сторона квадрата = size * alpha, как в оригинале (`03-fx.js:29`)
            val s = size[i] * k
            if (s < 0.5f) continue
            val ok = buffer.add(
                Brick(
                    x = x[i] - s / 2f, y = y[i] - s / 2f, w = s, h = s, z = -30f, depthZ = 0f,
                    r = cr[i], g = cg[i], b = cb[i], a = k,
                )
            )
            if (!ok) break
            added++
        }
        return added
    }
}
