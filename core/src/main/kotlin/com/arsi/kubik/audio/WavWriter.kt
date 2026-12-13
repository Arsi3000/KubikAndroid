package com.arsi.kubik.audio

/**
 * Упаковка посчитанного PCM в WAV (16-бит, моно, 44100 Гц).
 *
 * Зачем WAV: libGDX умеет играть `Sound` только из файла или потока, а не из массива.
 * Синтез у нас оффлайновый и детерминированный, поэтому проще один раз собрать байты
 * и отдать их движку, чем поднимать потоковый синтезатор.
 *
 * Файл крошечный: `jump` — 6615 сэмплов × 2 байта ≈ 13 КБ.
 */
object WavWriter {

    /** Заголовок канонического RIFF/WAVE с PCM: 44 байта. */
    fun header(sampleCount: Int, sampleRate: Int = SfxSynth.SAMPLE_RATE): ByteArray {
        val dataBytes = sampleCount * 2
        val out = ByteArray(44)
        var p = 0
        fun ascii(s: String) { for (c in s) out[p++] = c.code.toByte() }
        fun le32(v: Int) {
            out[p++] = (v and 0xFF).toByte()
            out[p++] = ((v ushr 8) and 0xFF).toByte()
            out[p++] = ((v ushr 16) and 0xFF).toByte()
            out[p++] = ((v ushr 24) and 0xFF).toByte()
        }
        fun le16(v: Int) {
            out[p++] = (v and 0xFF).toByte()
            out[p++] = ((v ushr 8) and 0xFF).toByte()
        }
        ascii("RIFF"); le32(36 + dataBytes); ascii("WAVE")
        ascii("fmt "); le32(16); le16(1); le16(1)   // PCM, моно
        le32(sampleRate); le32(sampleRate * 2); le16(2); le16(16)
        ascii("data"); le32(dataBytes)
        return out
    }

    /**
     * Сэмпл в 16-бит. Значения за пределами [-1; 1] обрезаются: сумма голосов
     * в теории может выйти за единицу, а переполнение short превратилось бы
     * в треск наоборот.
     */
    fun toPcm16(value: Double): Int {
        val v = value.coerceIn(-1.0, 1.0)
        return Math.round(v * 32767.0).toInt()
    }

    /** Полный WAV-файл эффекта. */
    fun wav(type: String, arg: Int = 0): ByteArray = wavFrom(SfxSynth.render(type, arg))

    /** Полный WAV-файл из готового PCM: годится и для эффектов, и для музыкального лупа. */
    fun wavFrom(pcm: DoubleArray, sampleRate: Int = SfxSynth.SAMPLE_RATE): ByteArray {
        val head = header(pcm.size, sampleRate)
        val out = ByteArray(head.size + pcm.size * 2)
        head.copyInto(out)
        var p = head.size
        for (v in pcm) {
            val s = toPcm16(v)
            out[p++] = (s and 0xFF).toByte()
            out[p++] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }
}
