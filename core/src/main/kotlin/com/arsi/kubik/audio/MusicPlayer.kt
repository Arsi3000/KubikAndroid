package com.arsi.kubik.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.files.FileHandle

/**
 * Фоновая музыка: один раз синтезируем полный цикл (32 восьмых), отдаём libGDX `Music`
 * с зацикливанием.
 *
 * Почему так можно: рисунок процедурки строго периодичен по 32 восьмым — единственная
 * зависимость от номера восьмой у `lead` (`currentEighth / 32`) укладывается ровно в этот
 * цикл. Значит луп звучит идентично бесконечной процедурке.
 *
 * Если файл не создался — игра продолжается без музыки: звук не повод ронять геймплей.
 */
class MusicPlayer {

    private var music: Music? = null
    private var loaded = false

    /** Громкость 0..1. Ноль — пауза вместо проигрывания. */
    var volume: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            music?.volume = field
        }

    var isPlaying: Boolean = false
        private set

    /** Позиция трека в секундах — для часов бита (`getLevelBeat`). */
    fun position(): Double =
        music?.takeIf { isPlaying }?.let { runCatching { it.position.toDouble() }.getOrDefault(0.0) } ?: 0.0

    fun start() {
        if (!loaded) {
            loaded = true
            music = load()
        }
        val m = music ?: return
        runCatching {
            m.isLooping = true
            m.volume = volume
            m.play()
            isPlaying = true
        }.onFailure {
            Gdx.app.error("Kubik", "музыка не пошла: ${it.message}")
            isPlaying = false
        }
    }

    fun pause() {
        runCatching { music?.pause() }
        isPlaying = false
    }

    fun resume() {
        if (music == null) { start(); return }
        runCatching {
            music?.play()
            isPlaying = true
        }
    }

    fun dispose() {
        runCatching { music?.dispose() }
        music = null
        loaded = false
        isPlaying = false
    }

    private fun load(): Music? = try {
        val dir: FileHandle = Gdx.files.local("music")
        dir.mkdirs()
        val file = dir.child("loop.wav")
        if (!file.exists()) {
            // синтез лупа занимает доли секунды, зато потом играет обычный Music
            file.writeBytes(WavWriter.wavFrom(MusicSynth.renderLoop()), false)
        }
        Gdx.audio.newMusic(file)
    } catch (e: Throwable) {
        Gdx.app.error("Kubik", "музыка не собралась: ${e.message}")
        null
    }
}
