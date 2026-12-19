package com.arsi.kubik.render

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Геометрия отрисовки героя по процедурным скинам: какие примитивы и в каком
 * порядке рисуются для cube/ship/ball/mini.
 *
 * Это слой данных для рендера. Здесь нет вызовов canvas/libGDX, градиентов,
 * glow и shadowBlur: всё это остаётся на стороне рендера. Источник —
 * 07-render/07-render.js:1097-1183 (drawCube и drawShip), 1179-1183 (SKIN_DRAW),
 * 1184-1400 (drawPlayer), 1437+ (drawShipPath) и ветка ball внутри drawPlayer.
 *
 * Цвет — Int вида 0xRRGGBB, как в [Skins], а не float-каналы [Scene.Brick].
 * Рендер сам разбирает цвет на компоненты, если ему нужны float-ы.
 *
 * Странности оригинала, которые намеренно сохранены:
 *  1. Порядок деталей повторяет порядок операций в JS. В dragon узоры идут после
 *     фона, блик после узоров; в racer обводка идёт последней и перекрывает
 *     жёлтый знак. [Part.layer] — этот порядок, список уже отсортирован.
 *  2. Вращение в JS применяется один раз ко всему игроку до вызова
 *     skin.cube/skin.ship. Параметр rotation здесь не поворачивает все детали,
 *     а только уточняет описанный прямоугольник ромба у cyber-куба.
 *  3. hero-скин в drawPlayer подменяет процедурный целиком (heroDrawn → пропуск
 *     SKIN_DRAW), а не накладывается на него. Поэтому палитра локации не красит
 *     эти детали; она оставлена в сигнатуре как точка вставки hero-рендера.
 *  4. У корабля dragon крылья уходят за левый край хитбокса (-s*0.6), у racer
 *     нос уходит за правый (+s*0.6). Это не ошибка порта.
 *  5. mini в JS не имеет отдельного тела: applyPlayerSize лишь ставит w/h = s*0.6,
 *     а drawPlayer рисует тот же cube с уменьшенным size. Поэтому mini — это
 *     cube с масштабом 0.6.
 *  6. Заполненные фигуры (треугольники, круги, ромбы) описаны их описанными
 *     прямоугольниками. Рендер, которому нужен точный силуэт, должен взять
 *     точки из исходника; цвет и слой уже верны.
 */
object SkinDraw {

    /** Деталь героя в локальных координатах относительно центра. */
    data class Part(
        val dx: Float,
        val dy: Float,
        val w: Float,
        val h: Float,
        val color: Int,
        val layer: Int,
        /**
         * Деталь — обводка, а не заливка: в JS это `strokeRect`/`stroke`, а не `fillRect`.
         * Рендер обязан нарисовать рамку по прямоугольнику, иначе обводка закрасит
         * весь куб цветом контура (проверено снимком: герой стал сплошным голубым).
         */
        val stroke: Boolean = false,
    )

    /** Толщина обводки по умолчанию: `ctx.lineWidth = 2` в drawPlayer. */
    const val STROKE_WIDTH: Float = 2f

    /** CONFIG.playerSize = 44; совпадает с DemoScene.BRICK. */
    private const val BASE = 44f

    /** CONFIG.miniScale из 02-dom-state.js:155. */
    private const val MINI_SCALE = 0.6f

    /**
     * Набор деталей для скина и режима.
     *
     * @param skin cyber/dragon/racer; битый ключ падает на cyber, как
     *             SKIN_DRAW[playerSkin] || SKIN_DRAW.cyber в drawPlayer.
     * @param mode cube, ship, ball или mini; регистр не важен. Остальные режимы
     *             рисуются другими ветками drawPlayer и тела скина не имеют.
     * @param rotation угол героя в радианах; используется для описанного
     *             прямоугольника ромба у cyber-куба.
     * @param palette палитра локации; пока не окрашивает детали (см. п. 3 выше).
     */
    fun parts(skin: String, mode: String, rotation: Float, palette: IntArray): List<Part> {
        val s = Skins.drawSkin(skin)
        val raw = when (mode.lowercase()) {
            "cube" -> cube(s, rotation, 1f)
            "mini" -> cube(s, rotation, MINI_SCALE)
            "ship" -> ship(s)
            "ball" -> ball()
            else -> emptyList()
        }
        // Ось Y у canvas и в мире порта смотрят в разные стороны: в JS `y`
        // отсчитывается вниз от центра, здесь — вверх. Поэтому каждую деталь
        // отражаем по вертикали: `dy' = -(dy + h)`. Без этого «оранжевая полоса
        // сверху» у racer оказывалась снизу, а глаза cyber — под ромбом.
        return raw.map { it.copy(dy = -(it.dy + it.h)) }
    }

    /**
     * Обводка тела, если она есть в оригинале.
     *
     * В JS это не отдельная деталь, а strokeRect/stroke внутри drawCube и drawShip.
     * Здесь — описанный прямоугольник хитбокса; толщину линию рендер берёт из
     * Skins.strokeWidth (у dragon-куба в JS константа 1, у остальных 2).
     * Возвращает null только для неизвестного скина, которого после drawSkin
     * быть не может — метод оставлен nullable по контракту задачи.
     */
    fun outline(skin: String): Part? {
        val color = when (Skins.drawSkin(skin).key) {
            "cyber", "dragon" -> 0x00FFFF
            "racer" -> 0xFF6600
            else -> return null
        }
        return Part(
            dx = -BASE / 2f, dy = -BASE / 2f, w = BASE, h = BASE,
            color = color, layer = Int.MAX_VALUE, stroke = true,
        )
    }

    // ------------------------------------------------------------------
    // cube: drawCubeCyber 1097, drawCubeDragon 1125, drawCubeRacer 1155
    // ------------------------------------------------------------------

    private fun cube(s: Skins.Skin, rotation: Float, scale: Float): List<Part> {
        val a = BASE * scale
        val half = a / 2f
        val out = ArrayList<Part>(12)
        var layer = 0

        when (s.key) {
            "cyber" -> {
                // Две половины: fillRect(-s/2,-s/2,s/2,s) и fillRect(0,-s/2,s/2,s).
                out += Part(-half, -half, half, a, s.cubeColors[0], layer++)      // #111
                out += Part(0f, -half, half, a, s.cubeColors[1], layer++)         // #f0f0f0
                // strokeRect идёт ДО магента-углов и глаз — сохраняем порядок.
                out += Part(-half, -half, a, a, s.cubeColors[2], layer++, stroke = true) // strokeRect #00ffff
                // Два треугольника в противоположных углах, t = s*0.25.
                // Их цвет #ff00ff:-зашит в JS и живёт в shipColors, не в cubeColors.
                val t = a * 0.25f
                val magenta = s.shipColors[0]
                out += Part(-half + t / 2f, -half + t / 2f, t, t, magenta, layer++)
                out += Part(half - t / 2f, half - t / 2f, t, t, magenta, layer++)
                // Ромб: (0,-r),(r,0),(0,r),(-r,0), r = s*0.18, цвет #00ff88.
                // Описанный прямоугольник повёрнутого ромба остаётся квадратом
                // со стороной 2*r*max(|cos|,|sin|) — поэтому rotation использован.
                val r = a * 0.18f
                val m = maxOf(abs(cos(rotation)), abs(sin(rotation))).toFloat()
                out += Part(-r * m, -r * m, 2f * r * m, 2f * r * m, s.cubeColors[3], layer++)
                // Два белых глаза со смещениями -s*0.18 и +s*0.08: НЕ симметричны.
                out += Part(-a * 0.18f, -a * 0.08f, a * 0.1f, a * 0.1f, s.cubeColors[4], layer++)
                out += Part(a * 0.08f, -a * 0.08f, a * 0.1f, a * 0.1f, s.cubeColors[4], layer++)
            }
            "dragon" -> {
                // Фон — градиент #2a0a4a → #0a2a4a; второй цвет рендер считает сам.
                out += Part(-half, -half, a, a, s.cubeColors[0], layer++)
                // Сетка 3x3 треугольных узоров, lineWidth = 1 константа в JS
                // (не s*0.0227, который попал в Skins.cubeStrokeWidth).
                val tri = a / 8f
                for (row in 0 until 3) {
                    for (col in 0 until 3) {
                        val x = -half + (col + 0.5f) * a / 3f
                        val y = -half + (row + 0.5f) * a / 3f
                        out += Part(x, y - tri / 2f, tri, tri, s.cubeColors[2], layer++)
                    }
                }
                // Магента-круг arc(s*0.2,-s*0.2,s*0.1) и белый блик arc(s*0.22,-s*0.22,s*0.04).
                // В JS это arc(центр, радиус): переводим в описанный прямоугольник.
                out += Part(a * 0.1f, -a * 0.3f, a * 0.2f, a * 0.2f, s.cubeColors[3], layer++)
                out += Part(a * 0.18f, -a * 0.26f, a * 0.08f, a * 0.08f, s.cubeColors[4], layer++)
            }
            "racer" -> {
                // Белый фон и оранжевая полоса сверху высотой s*0.35.
                out += Part(-half, -half, a, a, s.cubeColors[0], layer++)
                out += Part(-half, -half + a * 0.35f / 2f, a, a * 0.35f, s.cubeColors[2], layer++)
                // Две чёрные полосы: левая на -s*0.3, правая на +s*0.2 — не зеркало.
                // Полосы идут от -s*0.15 вверх на s*0.65 — до самого верха куба.
                // Серединное смещение здесь было ошибкой порта: полосы торчали над кубом.
                out += Part(-a * 0.3f, -a * 0.15f, a * 0.1f, a * 0.65f, s.cubeColors[1], layer++)
                out += Part(a * 0.2f, -a * 0.15f, a * 0.1f, a * 0.65f, s.cubeColors[1], layer++)
                // Жёлтая «молния» из шести точек; тут её описанный прямоугольник.
                out += Part(-a * 0.125f, a * 0.1f, a * 0.25f, a * 0.4f, s.cubeColors[3], layer++)
                // Странность: strokeRect вызывается ПОСЛЕДНИМ и перекрывает молнию.
                out += Part(-half, -half, a, a, s.cubeColors[2], layer++, stroke = true)
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // ship: drawShipCyber 1114, drawShipDragon 1141, drawShipRacer 1169
    // ------------------------------------------------------------------

    private fun ship(s: Skins.Skin): List<Part> {
        val a = BASE
        val half = a / 2f
        val out = ArrayList<Part>(8)
        var layer = 0

        when (s.key) {
            "cyber" -> {
                // Корпус залит #111 (cubeColors[0]), обведён #00ffff (cubeColors[2]).
                // Хвост #ff00ff и кокпит #00ff88 — уже из shipColors.
                out += Part(-half, -half, a, a, s.cubeColors[0], layer++)
                out += Part(-half, -half, a, a, s.cubeColors[2], layer++, stroke = true)
                out += Part(-a * 0.35f, 0f, a * 0.3f, a * 0.4f, s.shipColors[0], layer++)
                out += Part(a * 0.1f, 0f, a * 0.24f, a * 0.24f, s.shipColors[3], layer++)
            }
            "dragon" -> {
                // Нос move(s*0.6,0) выходит за хитбокс: описание шире s.
                // Нос сдвинут вперёд, корпус по центру: левый-низ = -half.
                out += Part(-half + a * 0.05f, -half, a * 1.1f, a, s.shipColors[0], layer++)
                out += Part(-half + a * 0.05f, -half, a * 1.1f, a, s.shipColors[1], layer++)
                // Два крыла уходят влево до -s*0.6 — за границу куба.
                out += Part(-a * 0.35f, -a * 0.35f, a * 0.5f, a * 0.5f, s.shipColors[2], layer++)
                out += Part(-a * 0.35f, a * 0.35f, a * 0.5f, a * 0.5f, s.shipColors[2], layer++)
                // Белый круг и магента-точка поверх него, смещённая на s*0.02.
                out += Part(a * 0.2f, 0f, a * 0.16f, a * 0.16f, s.shipColors[3], layer++)
                out += Part(a * 0.22f, 0f, a * 0.08f, a * 0.08f, s.shipColors[2], layer++)
            }
            "racer" -> {
                // Корпус #fff с обводкой #ff6600; нос снова за хитбоксом, на +s*0.6.
                out += Part(-half + a * 0.1f, -a * 0.4f, a, a * 0.8f, s.shipColors[4], layer++)
                out += Part(-half + a * 0.1f, -a * 0.4f, a, a * 0.8f, s.shipColors[1], layer++)
                // Оранжевая полоса по верхней половине корпуса.
                out += Part(-half + a * 0.1f, -a * 0.05f, a, a * 0.1f, s.shipColors[1], layer++)
                // Жёлтый нос: вершина на -s*0.65 — самый далёкий выход за хитбокс.
                out += Part(-a * 0.525f, 0f, a * 0.25f, a * 0.3f, s.shipColors[2], layer++)
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // ball: ветка player.mode === 'ball' в drawPlayer, строки 1342-1351
    // ------------------------------------------------------------------

    private fun ball(): List<Part> {
        // Странность: скин и palette на шар не влияют, цвет жёстко #ff0.
        // Обводка #000 lineWidth 2 и линия-экватор rgba(0,0,0,.4) lineWidth 1
        // от -s*0.3 до +s*0.3. Рендер должен обвести второй Part, а не залить.
        return listOf(
            Part(-BASE / 2f, -BASE / 2f, BASE, BASE, 0xFFFF00, 0),
            Part(-BASE / 2f, -BASE / 2f, BASE, BASE, 0x000000, 1, stroke = true),
            Part(-BASE * 0.3f, -0.5f, BASE * 0.6f, 1f, 0x666666, 2),
        )
    }
}
