package com.arsi.kubik

import com.arsi.kubik.audio.MusicSynth
import com.arsi.kubik.audio.SfxSynth
import com.arsi.kubik.audio.WavWriter
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Музыкальный луп: рисунок, длина и повторяемость.
 *
 * Сверить луп с браузером по сэмплам нельзя — там шум из `Math.random`, а фильтры
 * реализованы по-своему. Зато можно проверить то, что реально ломается: цикл ровно
 * 32 восьмых, рисунок бара тот же, что в `playEighth`, синтез детерминирован.
 */
class MusicSynthTest {

    @Test
    fun `луп ровно 64 восьмых и 15 секунд при 128 BPM`() {
        val pcm = MusicSynth.renderLoop()
        // 64 восьмых × (60/128/2) с × 44100 = 661 500 сэмплов.
        // Именно 64, а не 32: нота лида зависит от номера восьмой (floor(eighth/32)),
        // поэтому период замыкается только на двух проходах по 32.
        assertEquals(661500, pcm.size)
        assertTrue(abs(MusicSynth.loopSeconds() - 15.0) < 1e-9, "128 BPM, 8 баров = 15 с")
    }

    @Test
    fun `синтез детерминирован — сид шума фиксирован`() {
        // Math.random в браузере неповторим, поэтому шум у нас на mulberry32.
        // Если это сломать, луп начнёт звучать по-разному при каждом запуске.
        val a = MusicSynth.renderLoop()
        val b = MusicSynth.renderLoop()
        assertTrue(a.contentEquals(b), "два прогона обязаны совпасть сэмпл в сэмпл")
        val c = MusicSynth.renderLoop(seed = 12345)
        assertTrue(!a.contentEquals(c), "другой сид должен давать другой шум")
    }

    @Test
    fun `рисунок бара совпадает с playEighth`() {
        val pcm = MusicSynth.renderLoop()
        val eighth = (MusicSynth.loopSeconds() / MusicSynth.LOOP_EIGHTHS * SfxSynth.SAMPLE_RATE).toInt()
        // рисунок бара повторяется каждые 16 восьмых — проверяем по всему лупу

        fun energyAt(i: Int, len: Int = 441): Double {
            var s = 0.0
            for (k in 0 until len) s += abs(pcm[(i + k) % pcm.size])
            return s / len
        }

        // Чётные восьмые: kick + hihat 0.22 + lead. Нечётные: только hihat 0.1.
        // Значит на чётных энергия заведомо выше — это и есть проверка рисунка.
        val even = (0 until MusicSynth.LOOP_EIGHTHS step 2).map { energyAt(it * eighth) }
        val odd = (1 until MusicSynth.LOOP_EIGHTHS step 2).map { energyAt(it * eighth) }
        val avgEven = even.average()
        val avgOdd = odd.average()
        assertTrue(avgEven > avgOdd * 2.0,
            "чётные восьмые должны быть заметно громче: kick+lead против одного хэта (было $avgEven против $avgOdd)")
    }

    @Test
    fun `в лупе нет тишины и нет перегруза`() {
        val pcm = MusicSynth.renderLoop()
        val peak = pcm.maxOf { abs(it) }
        assertTrue(peak > 0.1, "музыка не должна быть тишиной, пик $peak")
        assertTrue(peak < 3.0, "сумма голосов не должна разлетаться, пик $peak")
        // тишина целиком — признак того, что инструменты не сработали.
        // Считаем в одном проходе: windowed() на 330k сэмплов съедал всю память теста.
        var run = 0
        var longestSilence = 0
        for (v in pcm) {
            if (abs(v) < 1e-6) { run++; if (run > longestSilence) longestSilence = run } else run = 0
        }
        // Пауза ~0,18 с перед сильной долей — это ЧАСТЬ рисунка: последняя восьмая бара
        // (pos = 15) нечётная, на ней только хэт 0,1, а следующий удар приходит в 7,5 с.
        // Поэтому допускаем до 0,25 с; всё, что больше, — уже сломанный луп.
        assertTrue(longestSilence < 11025,
            "тишина не должна превышать четверть секунды (было $longestSilence сэмплов)")
    }

    @Test
    fun `музыкальный WAV собирается`() {
        val wav = WavWriter.wavFrom(MusicSynth.renderLoop())
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(44 + 661500 * 2, wav.size)
    }

    @Test
    fun `второй проход по 32 восьмых звучит иначе — период лупа именно 64`() {
        // Именно этот тест поймал бы луп из 32 восьмых: в нём лид играл бы
        // один и тот же ряд нот бесконечно, а в оригинале на восьмой 32
        // к номеру бара прибавляется единица и нота меняется.
        val pcm = MusicSynth.renderLoop()
        val half = pcm.size / 2
        var diff = 0.0
        for (i in 0 until half) diff += abs(pcm[i] - pcm[half + i])
        assertTrue(diff / half > 1e-4, "половины лупа не должны совпадать (лид меняет ряд нот)")
    }
}
