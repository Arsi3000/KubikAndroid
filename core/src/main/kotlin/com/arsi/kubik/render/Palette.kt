package com.arsi.kubik.render

import com.arsi.kubik.level.Location

/**
 * Палитра локации — то, чем один уровень отличается от другого по цвету.
 *
 * В оригинале у каждой локации свой пресет (`LOCATION_PRESETS` в `02-dom-state.js`):
 * два цвета неба, цвет земли, акцент. Пока их не было, все четыре уровня выглядели
 * одинаково синими, хотя назывались ПУСТЫНЯ, ЛЕС, ЗАВОД и ШКОЛА.
 *
 * Цвета приходят строками `#rrggbb` из данных уровня — здесь они один раз
 * разбираются в компоненты 0..1, потому что в шейдер идут float.
 */
data class Palette(
    val skyTop: FloatArray,
    val skyBottom: FloatArray,
    val ground: FloatArray,
    val accent: FloatArray,
) {
    /** Небо в точке 0..1 по высоте: 0 — у земли, 1 — верх экрана. */
    fun sky(t: Float): FloatArray {
        val k = t.coerceIn(0f, 1f)
        return floatArrayOf(
            skyBottom[0] + (skyTop[0] - skyBottom[0]) * k,
            skyBottom[1] + (skyTop[1] - skyBottom[1]) * k,
            skyBottom[2] + (skyTop[2] - skyBottom[2]) * k,
        )
    }

    /** Осветлить/затемнить цвет — для плит пола и фона. */
    fun shade(c: FloatArray, k: Float): FloatArray =
        floatArrayOf(c[0] * k, c[1] * k, c[2] * k)

    companion object {
        /** Разбор `#rrggbb`. Непонятную строку не глотаем молча — берём серый. */
        fun rgb(hex: String): FloatArray {
            val s = hex.trim().removePrefix("#")
            if (s.length != 6) return floatArrayOf(0.5f, 0.5f, 0.55f)
            val v = s.toLongOrNull(16) ?: return floatArrayOf(0.5f, 0.5f, 0.55f)
            return floatArrayOf(
                ((v shr 16) and 0xFF) / 255f,
                ((v shr 8) and 0xFF) / 255f,
                (v and 0xFF) / 255f,
            )
        }

        /** Палитра по [Location] из данных уровня. */
        fun of(loc: Location): Palette = Palette(
            skyTop = rgb(loc.skyTop),
            skyBottom = rgb(loc.skyBottom),
            ground = rgb(loc.groundColor),
            accent = rgb(loc.accent),
        )

        /** Палитра по умолчанию: если локации почему-то нет. */
        val DEFAULT: Palette = Palette(
            skyTop = floatArrayOf(0.10f, 0.13f, 0.22f),
            skyBottom = floatArrayOf(0.16f, 0.22f, 0.34f),
            ground = floatArrayOf(0.16f, 0.32f, 0.34f),
            accent = floatArrayOf(0.20f, 0.78f, 0.66f),
        )
    }
}
