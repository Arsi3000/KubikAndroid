package com.arsi.kubik.render

import com.arsi.kubik.game.Ghost
import com.arsi.kubik.physics.PhysicsConfig

/**
 * Отрисовка призрака лучшего забега — слой данных для рендера.
 *
 * Это НЕ сам OpenGL-вызов: [GhostInstance] — одна запись инстанса, которую
 * вызывающий кладёт в [InstanceBuffer] тем же путём, что и [DemoScene.player]
 * или [Scene.Brick]. Ни Gdx, ни Android API сюда не входят — модуль чистый.
 *
 * Источник (JS-эталон):
 *  - `07-render/07-render.js:890-909` — F5-призрак: `ghostPoseAt`, `globalAlpha`,
 *    цвет `#a78bfa`, размер `CONFIG.playerSize`, формула координат.
 *  - `02-dom-state.js:368-384` — запись/интерполяция (`Ghost.kt` уже портировал
 *    её дословно, поэтому здесь вызывается [Ghost.poseAt], а не свой поиск).
 *  - `tools/ghost/ПРАВИЛА-призраки.md:110` — зафиксированная формула
 *    `X = b * CONFIG.speed`, `Y = groundY - gp.y - CONFIG.playerSize`.
 *
 * ## Сохранённые странности эталона (не «исправлять»)
 *
 * 1. Интерполяция только по `y`; `mode`/`dead` ступенчато от левого кадра —
 *    это делает [Ghost.poseAt]. Кадр с `dead != 0` не рисуется
 *    (`if (gp && !gp.dead)`), поэтому [at] возвращает `null` на таком кадре.
 * 2. X считается как `beat * CONFIG.speed`, а НЕ как `beat * PIXELS_PER_BEAT`.
 *    При BPM 128 `speed = 200 * 128 / 60 = 426.67` px/с, тогда как настоящий
 *    игрок в порту идёт по `x = beat * PIXELS_PER_BEAT = beat * 200`. В
 *    JS-оригинале призрак поэтому обгоняет игрока в `BPM/60 = 2.13` раза.
 *    Это баг эталона, но он задокументирован и намеренно сохранён.
 * 3. Y в записи — высота низа героя над землёй (`recordGhost` пишет
 *    `player.y`, у порта `vy > 0` = вверх, земля `y = 0`). В порту `[Scene.Brick]`
 *    тоже растёт вверх и низ куба стоит на `player.y`, поэтому инверсии нет:
 *    `y = pose.y`. Формула JS `groundY - gp.y - size` — это экранные координаты
 *    canvas (вниз), а не мир порта.
 * 4. Размер квадрата = `CONFIG.playerSize = 44` = [DemoScene.BRICK]. Форма
 *    (куб / треугольник / круг) в эталоне меняется по `mode`, но инстанс —
 *    всегда описанный прямоугольник 44×44; силуэт остаётся на стороне рендера,
 *    как это сделано в [SkinDraw].
 * 5. Прозрачность и цвет приходят параметрами: в эталоне это `0.35` и
 *    `#a78bfa`. Здесь они НЕ хардкодятся — вызывающий берёт цвет из [Skins]
 *    (Int `0xRRGGBB`) и задаёт свою прозрачность.
 */
object GhostDraw {

    /** Цвет призрака из эталона (`#a78bfa`), если вызывающий не задал свой. */
    const val DEFAULT_COLOR: Int = 0xA78BFA

    /** Прозрачность из эталона (`ctx.globalAlpha = 0.35`). */
    const val DEFAULT_ALPHA: Float = 0.35f

    /**
     * Один инстанс призрака.
     *
     * @param x мировая X-координата (левый край описанного прямоугольника)
     * @param y мировая Y-координата низа героя (вверх, земля = 0)
     * @param w ширина описанного прямоугольника
     * @param h высота описанного прямоугольника
     * @param color цвет `0xRRGGBB`
     * @param alpha прозрачность 0..1 (в эталоне 0.35)
     */
    data class GhostInstance(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val color: Int,
        val alpha: Float,
    )

    /** `CONFIG.speed` эталона: `pixelsPerBeat * BPM / 60` при BPM по умолчанию. */
    private val SPEED: Double = PhysicsConfig.PIXELS_PER_BEAT * Ghost.BPM / 60.0

    /**
     * Кадр призрака на бите [beat] как инстанс рендера.
     *
     * Поза берётся из [Ghost.poseAt] — интерполяция между соседними кадрами
     * уже реализована там и не дублируется. Вне интервала записи, при пустой
     * записи и на кадре `dead != 0` возвращается `null` (рисовать нечего).
     *
     * @param data записанный забег; `null` — призрака нет
     * @param beat дробный бит текущего времени (`music.getBeatFloat()`)
     * @param color цвет `0xRRGGBB` (эталон: [DEFAULT_COLOR])
     * @param alpha прозрачность (эталон: [DEFAULT_ALPHA])
     */
    fun at(
        data: Ghost.Data?,
        beat: Double,
        color: Int = DEFAULT_COLOR,
        alpha: Float = DEFAULT_ALPHA,
    ): GhostInstance? {
        val pose = Ghost.poseAt(data, beat) ?: return null
        if (pose.dead != 0) return null

        val size = PhysicsConfig.PLAYER_SIZE.toFloat()
        // Эталон: gx = beat * CONFIG.speed - cameraX. Камера вычитается в шейдере,
        // поэтому сюда идёт мировая координата без cameraX.
        return GhostInstance(
            x = (beat * SPEED).toFloat(),
            y = pose.y.toFloat(),
            w = size,
            h = size,
            color = color,
            alpha = alpha,
        )
    }

    /**
     * Надо ли рисовать призрака на бите [beat].
     *
     * Условия эталона (`isRunning && ghostData && music.isPlaying` плюс
     * `ghostPoseAt(b) && !ghost.dead`): запись есть, бит внутри интервала
     * первый..последний кадр, кадр не «мёртвый». `isRunning`/`isPlaying` —
     * состояние вызывающего, сюда не входят; функция чистая.
     *
     * @return `true`, если [at] вернёт не-null инстанс
     */
    fun visible(beat: Double, data: Ghost.Data?): Boolean {
        if (beat.isNaN() || beat.isInfinite()) return false
        val frames = data?.frames ?: return false
        if (frames.isEmpty()) return false
        val first = frames.first().beat
        val last = frames.last().beat
        if (first.isNaN() || last.isNaN() || first.isInfinite() || last.isInfinite()) return false
        if (beat < first || beat > last) return false
        return Ghost.poseAt(data, beat)?.dead == 0
    }
}
