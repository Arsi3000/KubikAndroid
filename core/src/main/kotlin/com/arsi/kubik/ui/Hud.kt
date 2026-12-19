package com.arsi.kubik.ui

import com.arsi.kubik.game.Score

/**
 * Раскладка внутриигрового HUD: только строки, координаты и выравнивание.
 *
 * Здесь НЕТ Gdx, OpenGL и Android — вызывающий сам рисует текст по этим данным.
 * Система координат совпадает с libGDX: (0, 0) — левый нижний угол,
 * ось Y направлена вверх, [Item.y] — baseline первой строки.
 * Все отступы и шаг строк кратны 8; при эталонном минимуме 480x320
 * абсолютные координаты тоже кратны 8.
 *
 * Подписи — из оригинала `src/00-shell/body.html:62-64` (Попыток, Прогресс,
 * Реликвии, Комбо, Секреты); в [layout] они идут в заданном порядке:
 * процент, попытки, монеты, комбо, секреты.
 * Значения берутся из готовой модели [Score.Hud] — нового состояния не вводим.
 * Ключи [Item.key] — id тех же span-элементов из body.html, чтобы вызывающий
 * мог сопоставить строку с оригинальным DOM-элементом.
 */
enum class Align { LEFT, CENTER, RIGHT }

/** Одна надпись HUD. [align] задаёт привязку [Item.x] по горизонтали. */
data class Item(
    val key: String,
    val text: String,
    val x: Float,
    val y: Float,
    val align: Align,
)

/**
 * Чистая геометрия и форматирование HUD. Вызов: `Hud.layout(...)`,
 * `Hud.percentText(...)`, `Hud.shortText(...)`.
 */
object Hud {

    /** Отступ от края экрана. */
    const val PAD: Float = 8f

    /** Шаг между строками: 3 * 8, читается на телефоне и не слипается. */
    const val LINE: Float = 24f

    private const val KEY_PERCENT = "progress"
    private const val KEY_ATTEMPTS = "attempts"
    private const val KEY_COINS = "coins"
    private const val KEY_COMBO = "relic-combo"
    private const val KEY_SECRETS = "secrets"

    /**
     * Полный набор надписей в порядке: процент, попытки, монеты, комбо, секреты.
     *
     * Все строки прижаты к левому краю: правый верх занят кнопкой паузы,
     * правый низ — полосой баффов. [Align.CENTER] и [Align.RIGHT] оставлены
     * в перечислении для вызывающего, но в этой раскладке не используются.
     *
     * Пустые поля [Score.Hud] (ещё не обновлялись — см. `Score.hud`) подменяются
     * начальными значениями из body.html: "0" и "0/0", чтобы не было пустых строк.
     * [percent] округляется до целого без ".0", как JS `String(целое)`.
     */
    fun layout(
        width: Float,
        height: Float,
        hud: Score.Hud,
        attempts: Int,
        percent: Double,
    ): List<Item> {
        val keys = listOf(KEY_PERCENT, KEY_ATTEMPTS, KEY_COINS, KEY_COMBO, KEY_SECRETS)
        val texts = listOf(
            "Прогресс: ${percentInt(percent)}%",
            "Попыток: $attempts",
            "Реликвии: ${orZero(hud.coins)}",
            "Комбо: ${orZero(hud.relic)}",
            "Секреты: ${orSecrets(hud.secrets)}",
        )
        return keys.indices.map { i ->
            Item(
                key = keys[i],
                text = texts[i],
                x = PAD,
                y = height - PAD - i * LINE,
                align = Align.LEFT,
            )
        }
    }

    /**
     * Процент по x-позиции игрока, как в оригинале `06-physics.js:794` и
     * `02-dom-state.js:451-458`: `(player.x / levelLength) * 100`, затем
     * `Math.round`, затем знак `%`. Половина округляется вверх, как в JS.
     * Ограничение 0..100 и защита от нулевой длины — чтобы никогда не вывести
     * "-1%" или "187%" при выкате за край трека.
     */
    fun percentText(playerX: Double, levelLength: Double): String {
        if (levelLength <= 0.0 || playerX.isNaN() || levelLength.isNaN()) return "0%"
        val raw = (playerX / levelLength) * 100.0
        return "${Math.round(raw).coerceIn(0L, 100L)}%"
    }

    /**
     * Одна строка для узких экранов, где пятистрочный блок не помещается.
     * Разделитель " · " тот же, что в body.html:64. Процент сюда не входит:
     * он выводится отдельной полосой, сигнатура shortText его не принимает.
     */
    fun shortText(hud: Score.Hud, attempts: Int): String =
        "Попыток $attempts · Реликвии ${orZero(hud.coins)} · " +
            "Комбо ${orZero(hud.relic)} · Секреты ${orSecrets(hud.secrets)}"

    /** Целое без ".0", как `String(целое Double)` в JS; процент всегда 0..100. */
    private fun percentInt(v: Double): String = Math.round(v).coerceIn(0L, 100L).toString()

    private fun orZero(s: String): String = if (s.isEmpty()) "0" else s

    private fun orSecrets(s: String): String = if (s.isEmpty()) "0/0" else s
}
