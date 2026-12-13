package com.arsi.kubik.game

import com.arsi.kubik.physics.ChipCoyote

/**
 * Что происходит с игроком, когда его настигла смерть, — с учётом баффов.
 *
 * Порт ветки `die()` из `06-physics.js:522-571`. Порядок проверок — часть правил:
 *
 * 1. **Неуязвимость** (`now < invulnUntil`): удар вообще не считается. Сравнение
 *    строгое — ровно в момент `invulnUntil` смерть уже проходит. Это проверено
 *    сценарием `buffs/core-invuln-strict-boundary`.
 * 2. **Ядро (`core`)** поглощает смерть: тратится 1 заряд, даёт 0,8 с неуязвимости
 *    и подбрасывает вверх. Забег НЕ останавливается, попытка не тратится.
 *    Ядро проверяется РАНЬШЕ ячейки, поэтому при обоих баффах тратится ядро,
 *    а ячейка остаётся — эталон: `buffs/core-does-not-spend-cell`.
 * 3. **Ячейка (`cell`)** смерть не отменяет — она сохраняет ПОПЫТКУ:
 *    смерть есть, респавн обычный, но счётчик `attempts` не растёт.
 *
 * Класс чистый: ни GL, ни звука, ни таймеров — только правила.
 */
object BuffRules {

    /** Сколько секунд неуязвимости даёт ядро (`06-physics.js:538`). */
    const val CORE_INVULN: Double = 0.8

    /** Множитель импульса при поглощении ядра: `jumpImpulse * 0.8` (`:539`). */
    const val CORE_JUMP_MUL: Double = 0.8

    /** Что произошло. */
    enum class Hit {
        /** Удар проигнорирован: игрок ещё неуязвим. */
        IGNORED,
        /** Смерть поглощена ядром — игрок жив, летит вверх. */
        ABSORBED,
        /** Игрок умирает. Причина `savedByCell` влияет только на счётчик попыток. */
        DIED,
    }

    data class Outcome(
        val hit: Hit,
        /** Инвентарь после траты заряда. */
        val buffs: ChipCoyote.Buffs,
        /** Новое значение `invulnUntil`. */
        val invulnUntil: Double,
        /** Скорость по Y, которую надо выставить игроку (null — не менять). */
        val jumpVy: Double? = null,
        /** Звук, который надо проиграть (null — никакого). */
        val sound: String? = null,
        /** Ячейка сохранила попытку (`savedByCell`). */
        val savedByCell: Boolean = false,
    ) {
        val dead: Boolean get() = hit == Hit.DIED
        val alive: Boolean get() = !dead
    }

    /**
     * Обработать смертельный удар.
     *
     * @param now игровое время в секундах
     * @param invulnUntil до какого времени игрок неуязвим (0 — не был)
     * @param buffs текущий инвентарь
     * @param gravityDir направление гравитации (1 или -1)
     * @param jumpImpulse базовый импульс прыжка (`TEMPO.jumpImpulse`)
     */
    fun onDeadlyHit(
        now: Double,
        invulnUntil: Double,
        buffs: ChipCoyote.Buffs,
        gravityDir: Int = 1,
        jumpImpulse: Double = 780.0,
    ): Outcome {
        // строгое сравнение: в точке ровно +0.8 смерть уже проходит
        if (now < invulnUntil) {
            return Outcome(Hit.IGNORED, buffs, invulnUntil)
        }
        if (buffs.has("core")) {
            val (used, after) = buffs.use("core")
            if (used) {
                return Outcome(
                    hit = Hit.ABSORBED,
                    buffs = after,          // ячейку НЕ трогаем: ветка вернулась раньше
                    invulnUntil = now + CORE_INVULN,
                    jumpVy = -gravityDir * jumpImpulse * CORE_JUMP_MUL,
                    sound = "mode",
                )
            }
        }
        var savedByCell = false
        var inventory = buffs
        if (buffs.has("cell")) {
            val (used, after) = buffs.use("cell")
            savedByCell = used
            if (used) inventory = after
        }
        return Outcome(Hit.DIED, inventory, invulnUntil, savedByCell = savedByCell)
    }
}
