package com.arsi.kubik

import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.level.normalizeObject
import com.arsi.kubik.physics.Collision
import com.arsi.kubik.physics.Contact
import com.arsi.kubik.physics.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Столкновения по правилам ОРИГИНАЛА (checkCollisions из 06-physics.js).
 *
 * Тесты фиксируют именно те свойства, которые легко «улучшить» и тем самым сломать порт:
 * полный хитбокс без отступов, смерть от блока при входе сбоку, посадка только сверху,
 * качание спайк-цепочки, круглая коллизия пилы.
 */
class CollisionTest {

    private val unit = 44.0
    private val ppb = 200.0

    private fun obj(type: String, beat: Double, extra: RawObject.() -> RawObject = { this }): WorldObject =
        normalizeObject(extra(RawObject(type = type, beat = beat)), unit, ppb, worldHeight = 1000.0, uid = 1)

    private fun player(x: Double = 0.0, y: Double = 0.0, vy: Double = 0.0) =
        PlayerState(x = x, y = y, vy = vy, h = unit, grounded = true)

    private fun check(p: PlayerState, o: WorldObject, prevY: Double = p.y, beat: Double = 0.0) =
        Collision.check(p, listOf(o), prevY, dt = 1.0 / 60.0, beat = beat)

    // ---------- шипы ----------

    @Test
    fun `шип вплотную уже убивает — хитбокс без отступа`() {
        val spike = obj("spike", beat = 0.0)           // x = 0, w = 44
        // игрок ровно за шипом: левый край на 44 → правый край игрока (88) > 44? нет пересечения
        assertTrue(check(player(x = 44.0), spike) is Contact.None, "за шипом — не смерть")
        // сдвиг на 1 px внутрь → пересечение есть
        assertTrue(check(player(x = 43.0), spike) is Contact.Death, "заход на 1 px — смерть")
    }

    @Test
    fun `шип над головой не убивает`() {
        val spike = obj("spike", beat = 0.0) { copy(y = 200.0) }
        assertTrue(check(player(x = 0.0, y = 0.0), spike) is Contact.None)
    }

    @Test
    fun `хитбокс качающегося шипа не качается пока шип не качается`() {
        // Отклонение от оригинала сознательное. В оригинале спайк-цепочка качается,
        // и коллизия следует за картинкой. У нас картинка статична, поэтому качание
        // хитбокса означало бы смерть от пустого места. Пока анимации нет — нет и сдвига.
        val chain = obj("spike_chain", beat = 0.0) { copy(swingAmp = 24.0, swingSpeed = 2.0) }
        for (beat in listOf(0.0, 0.125, 0.375, 0.75)) {
            assertEquals(chain.x, Collision.swingX(chain, beat), 1e-9,
                "хитбокс обязан совпадать с нарисованным положением при beat=$beat")
        }
    }

    // ---------- блоки и платформы ----------

    @Test
    fun `на блок можно встать сверху`() {
        val block = obj("block", beat = 0.0)            // x 0..44, y 0..44, верх 44
        val p = player(x = 0.0, y = 40.0, vy = -300.0)   // уже немного внутри верхней грани
        val c = check(p, block, prevY = 60.0)
        assertTrue(c is Contact.Landed, "падение сверху — посадка, а не смерть")
        assertEquals(44.0, (c as Contact.Landed).top, 1e-9)
    }

    @Test
    fun `вход в блок сбоку убивает`() {
        val block = obj("block", beat = 0.0)
        // игрок на той же высоте, что и блок, летит вперёд горизонтально
        val p = player(x = 0.0, y = 0.0, vy = 0.0)
        val c = check(p, block, prevY = 0.0)
        assertTrue(c is Contact.Death, "блок сбоку — смерть, как в оригинале")
        assertEquals("block", (c as Contact.Death).reason)
    }

    @Test
    fun `платформа oneway пропускает сквозь себя`() {
        val plat = obj("platform_oneway", beat = 0.0) { copy(y = 300.0) }
        val p = player(x = 0.0, y = 300.0, vy = 200.0)   // летит вверх сквозь неё
        assertTrue(check(p, plat, prevY = 290.0) is Contact.None, "односторонняя платформа не убивает")
    }

    @Test
    fun `обычная платформа убивает при входе снизу`() {
        val plat = obj("platform", beat = 0.0) { copy(y = 300.0) }
        val p = player(x = 0.0, y = 300.0, vy = 200.0)
        assertTrue(check(p, plat, prevY = 290.0) is Contact.Death)
    }

    // ---------- потолок и пол ----------

    @Test
    fun `об потолок можно упереться`() {
        val ceil = obj("ceiling", beat = 0.0) { copy(height = 1.0) }   // y = 1000-44 = 956
        val p = player(x = 0.0, y = 930.0, vy = 400.0)
        val c = check(p, ceil, prevY = 940.0)
        assertTrue(c is Contact.CeilingBlock, "удар головой — остановка, не смерть")
        assertEquals(956.0 - unit, (c as Contact.CeilingBlock).newY, 1e-9)
    }

    @Test
    fun `пол держит при падении`() {
        val floor = obj("floor", beat = 0.0) { copy(height = 1.0) }    // y 0..44, верх 44
        val p = player(x = 0.0, y = 40.0, vy = -200.0)
        val c = check(p, floor, prevY = 60.0)
        assertTrue(c is Contact.Landed)
        assertEquals(44.0, (c as Contact.Landed).top, 1e-9)
    }

    // ---------- круговые ----------

    @Test
    fun `пила ловит по расстоянию до центра с добавкой половины игрока`() {
        // ВАЖНО: в оригинале к радиусу пилы прибавляется min(pw, ph) / 2, то есть полразмера
        // игрока. Поэтому круг «шире» клетки, и угол клетки НЕ спасает — это поведение
        // оригинала, а не ошибка порта. Тест фиксирует именно его.
        val saw = obj("saw", beat = 0.0)      // r = 44 → w = h = 88, центр (44, 44)
        assertEquals(88.0, saw.w, 1e-9)

        // игрок далеко в стороне — не задевает
        assertTrue(check(player(x = 200.0, y = 0.0), saw) is Contact.None)

        // игрок в углу своей клетки, но в пределах r + половина игрока — задевает
        assertTrue(check(player(x = 60.0, y = 60.0), saw) is Contact.Death)

        // радиус масштабируется: r = 2 даёт вчетверо большую клетку
        val big = obj("saw", beat = 0.0) { copy(r = 2.0) }
        assertEquals(176.0, big.w, 1e-9)
        assertEquals(88.0, big.radius!!, 1e-9)
    }

    @Test
    fun `пила в упор убивает`() {
        val saw = obj("saw", beat = 0.0)
        val p = player(x = 20.0, y = 20.0)
        assertTrue(check(p, saw) is Contact.Death)
    }

    // ---------- что не участвует ----------

    @Test
    fun `монета не убивает и собирается`() {
        val coin = obj("coin", beat = 0.0) { copy(y = 10.0, artId = 3) }
        val p = player(x = 0.0, y = 10.0)
        assertTrue(check(p, coin) is Contact.None, "монета не препятствие")
        val got = Collision.pickups(p, listOf(coin), emptySet())
        assertEquals(1, got.size)
        // повторно не собирается
        assertTrue(Collision.pickups(p, listOf(coin), setOf(coin.uid)).isEmpty())
    }

    @Test
    fun `портал и орб не мешают движению`() {
        val portal = obj("portal", beat = 0.0) { copy(mode = "ship") }
        val orb = obj("orb", beat = 0.0) { copy(y = 100.0) }
        assertTrue(check(player(), portal) is Contact.None)
        assertTrue(check(player(y = 100.0), orb) is Contact.None)
    }

    @Test
    fun `объект уровня который игра не обрабатывает — не мешает`() {
        val unknown = obj("mystery", beat = 0.0)
        assertTrue(check(player(), unknown) is Contact.None, "implemented = false пропускается")
    }

    @Test
    fun `снятый враг больше не задевает`() {
        val enemy = obj("enemy", beat = 0.0) { copy(y = 0.0, height = 1.0) }
        val p = player(x = 0.0, y = 0.0, vy = 100.0)
        assertTrue(check(p, enemy) is Contact.Death, "пока враг жив — убивает")
        assertTrue(Collision.check(p, listOf(enemy), 0.0, 1.0 / 60.0, ignored = setOf(enemy.uid)) is Contact.None,
            "снятый враг не участвует в столкновениях")
    }

    @Test
    fun `враг сбивается прыжком сверху`() {
        val enemy = obj("enemy", beat = 0.0) { copy(y = 0.0, height = 1.0) }
        // правило оригинала: падение (vy < 0) и верх игрока ниже середины врага
        val stomp = player(x = 0.0, y = -35.0, vy = -300.0)   // верх = 9 < 22
        assertTrue(check(stomp, enemy, prevY = 10.0) is Contact.Stomp, "прыжок на врага сверху его снимает")
        // тот же контакт, но игрок ниже середины врага и летит вверх — смерть
        val up = player(x = 0.0, y = 0.0, vy = 100.0)
        assertTrue(check(up, enemy, prevY = 0.0) is Contact.Death)
    }

    // ---------- порядок и данные ----------

    @Test
    fun `порядок обхода решает при двух объектах сразу`() {
        val a = obj("spike", beat = 0.0).copy(uid = 1)
        val b = obj("block", beat = 0.0).copy(uid = 2)
        val p = player(x = 0.0, y = 0.0)
        val c = Collision.check(p, listOf(a, b), 0.0, 1.0 / 60.0)
        assertTrue(c is Contact.Death)
        assertEquals("spike", (c as Contact.Death).reason, "первый по uid решает судьбу кадра")
    }

    @Test
    fun `смертельные типы перечислены явно`() {
        val deadly = listOf("spike", "spike_small", "spike_chain", "saw", "gear", "chain_saw",
            "chain_block", "arrow_block", "spike_carpet", "enemy")
        for (t in deadly) assertTrue(KubikGame.isDeadlyType(t), "$t должен считаться смертельным")
        for (t in listOf("coin", "relic", "orb", "pad", "portal", "deco_block", "trigger")) {
            assertTrue(!KubikGame.isDeadlyType(t), "$t не смертельный")
        }
    }

    // ---------- склоны ----------

    @Test
    fun `склон подставляет опору и гасит падение`() {
        // Склон вверх: x = 0, ширина 44, основание y = 0, высота 44 → от 0 до 44.
        val slope = obj("slope", beat = 0.0) { copy(dir = "up") }
        // середина склона: t = 0.5 → поверхность на высоте h/2 = 22
        val p = player(x = 22.0, y = 20.0, vy = -600.0)
        val supported = Collision.slopeSupport(p, listOf(slope), dt = 1.0 / 60.0)
        assertEquals(22.0, supported.y, 1e-9)
        assertEquals(0.0, supported.vy, 1e-9, "падение гасится, а не продолжается")
        assertTrue(supported.grounded)
    }

    @Test
    fun `без склона игрок не меняется`() {
        val spike = obj("spike", beat = 0.0)
        val p = player(x = 0.0, y = 20.0, vy = -600.0)
        assertEquals(p, Collision.slopeSupport(p, listOf(spike), 1.0 / 60.0))
    }

    @Test
    fun `быстрый полёт не проскакивает склон насквозь`() {
        // sweep: за кадр игрок перелетает поверхность склона сверху вниз
        val slope = obj("slope", beat = 0.0) { copy(dir = "down") }
        // t = 0.5, dir = down → поверхность на (1-t)*h = 22; за кадр игрок пролетает её целиком
        val p = player(x = 22.0, y = -10.0, vy = -3000.0)
        val supported = Collision.slopeSupport(p, listOf(slope), dt = 1.0 / 60.0)
        assertEquals(22.0, supported.y, 1e-9, "игрок поймал поверхность, а не провалился")
        assertTrue(supported.grounded)
    }

    @Test
    fun `сортировка по uid кэшируется и не меняет порядок обхода`() {
        // находка ревизии №14: раньше world сортировался заново каждый кадр
        val a = obj("spike", beat = 0.0).copy(uid = 5)
        val b = obj("spike", beat = 0.0).copy(uid = 1)
        val world = listOf(a, b)                       // обратный порядок uid
        val p = player(x = 1000.0, y = 0.0)            // никого не задеваем
        repeat(3) { assertTrue(Collision.check(p, world, 0.0, 1.0 / 60.0) is Contact.None) }
        // после первого вызова исходный список не меняется — сортировка идёт в копию
        assertEquals(5L, world[0].uid)
        assertEquals(1L, world[1].uid)
    }
}
