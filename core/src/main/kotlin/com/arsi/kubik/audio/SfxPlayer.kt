package com.arsi.kubik.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.files.FileHandle

/**
 * Проигрывание эффектов: один раз синтезируем WAV, дальше libGDX играет его как обычный `Sound`.
 *
 * Почему не поток: эффекты короткие (0,15–0,6 с) и неизменные, поэтому дешевле
 * держать готовые `Sound` в памяти, чем считать синусы в игровом кадре.
 *
 * Громкость — отдельно от PCM: эталон снимался без `master.gain`, коэффициент
 * применяется здесь. Значения совпадают с оригиналом: `userVolume = 0.7`.
 */
class SfxPlayer {

    private val sounds = HashMap<String, Sound>()
    private val failed = HashSet<String>()

    /** Громкость эффектов. Ноль — выключено (mute). */
    var volume: Float = 0.7f

    private fun key(type: String, arg: Int): String =
        if (type == "relic") "relic$arg" else type

    /** Типы, которые вообще есть в оригинале (`sfx()` знает ровно эти шесть). */
    private val known = setOf("jump", "death", "mode", "coin", "relic", "artifact")

    fun play(type: String, arg: Int = 0) {
        if (volume <= 0f) return
        if (type !in known) return
        val k = key(type, arg)
        val sound = sounds[k] ?: load(k, type, arg) ?: return
        runCatching { sound.play(volume) }
    }

    private fun load(k: String, type: String, arg: Int): Sound? {
        if (k in failed) return null
        return try {
            // local — папка приложения: писать можно без разрешений на Android
            val dir: FileHandle = Gdx.files.local("sfx")
            dir.mkdirs()
            val file = dir.child("$k.wav")
            if (!file.exists()) file.writeBytes(WavWriter.wav(type, arg), false)
            val s = Gdx.audio.newSound(file)
            sounds[k] = s
            s
        } catch (e: Throwable) {
            // звук — не повод ронять игру: без него геймплей работает
            Gdx.app.error("Kubik", "звук $k не поднялся: ${e.message}")
            failed += k
            null
        }
    }

    fun dispose() {
        sounds.values.forEach { runCatching { it.dispose() } }
        sounds.clear()
    }
}
