package com.arsi.kubik.game

import com.arsi.kubik.physics.ChipCoyote

/**
 * Полоса баффов: какие карточки показывать и когда подсвечивать.
 *
 * Порт `RELICS` и `updateBuffBar()` из `02-dom-state.js:214-292`. Логика вынесена
 * из отрисовки, чтобы её можно было проверить без экрана: порядок карточек,
 * скрытие пустых и время вспышки — это правила, а не картинка.
 *
 * Три правила, каждое из кода:
 * 1. **Порядок карточек фиксирован** порядком `RELICS` (chip, key, core, cell, sign, clover),
 *    а не порядком подбора. Иначе при подборе ядра и потом чипа карточки прыгали бы местами.
 * 2. **Пустые не показываются** (`if (!n) continue`).
 * 3. **Вспышка — только от траты, не от подбора.** В оригинале `buffFlashUntil[k]`
 *    ставится в `useBuff` (`:268`), а `updateBuffBar()` после подбора (`06-physics:460`)
 *    её не ставит. Поэтому потраченный заряд мигает — это и есть сигнал «сработало».
 */
object BuffBar {

    /** Сколько длится вспышка: `buffFlashUntil[k] = currentTime + 0.35`. */
    const val FLASH_SECONDS: Double = 0.35

    /**
     * Описание реликвии — дословно из `RELICS`.
     *
     * `symbol` — глиф для карточки. SVG-иконок у нас нет, поэтому роль иконки
     * играет символ, а роль узнаваемости — цвет. Все глифы проверены на наличие
     * в DejaVuSans (иначе на экране были бы квадраты).
     */
    data class Relic(
        val key: String,
        val name: String,
        val symbol: String,
        /** Цвет в формате 0xRRGGBB — как `color` в оригинале. */
        val color: Int,
    )

    val RELICS: List<Relic> = listOf(
        Relic("chip", "ЧИП", "◆", 0x22d3ee),
        Relic("key", "КЛЮЧ", "✜", 0xa78bfa),
        Relic("core", "ЯДРО", "✦", 0xf472b6),
        Relic("cell", "ЯЧЕЙКА", "⚡", 0x4ade80),
        Relic("sign", "СИГНАТУРА", "⚑", 0xfbbf24),
        Relic("clover", "КЛЕВЕР", "✱", 0x34d399),
    )

    /** Карточка на экране. */
    data class Card(
        val key: String,
        val name: String,
        val symbol: String,
        val color: Int,
        val count: Int,
        val flash: Boolean,
    )

    /** Заряд по имени баффа (0, если такого нет). */
    fun count(buffs: ChipCoyote.Buffs, key: String): Int = when (key) {
        "chip" -> buffs.chip
        "key" -> buffs.key
        "core" -> buffs.core
        "cell" -> buffs.cell
        "sign" -> buffs.sign
        "clover" -> buffs.clover
        else -> 0.0
    }.toInt().coerceAtLeast(0)

    /**
     * Карточки для отрисовки в порядке `RELICS`, только непустые.
     *
     * @param flashes время окончания вспышки по ключу (ставится при трате)
     * @param now текущее игровое время
     */
    fun cards(
        buffs: ChipCoyote.Buffs,
        flashes: Map<String, Double> = emptyMap(),
        now: Double = 0.0,
    ): List<Card> = RELICS.mapNotNull { r ->
        val n = count(buffs, r.key)
        if (n <= 0) return@mapNotNull null
        Card(
            key = r.key,
            name = r.name,
            symbol = r.symbol,
            color = r.color,
            count = n,
            flash = (flashes[r.key] ?: 0.0) > now,
        )
    }

    /** Отметить трату заряда: вспышка на [FLASH_SECONDS] вперёд. */
    fun onSpent(flashes: MutableMap<String, Double>, key: String, now: Double) {
        flashes[key] = now + FLASH_SECONDS
    }
}
