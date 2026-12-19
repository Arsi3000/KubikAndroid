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

    companion object {
        /**
         * Длительность одного прохода лупа в секундах: 224 восьмых при 128 BPM.
         * Продублировано числом, а не вызовом `MusicSynth.loopSeconds()`, —
         * чтобы модуль не тянул за собой синтез ради одной константы.
         */
        const val MUSIC_LOOP_SECONDS: Double = 52.5

        /** Длительность лупа для любого BPM: `224 × 30 / BPM` (см. `TempoGrid`). */
        fun loopSeconds(bpm: Double): Double =
            MusicSynth.loopSeconds(if (bpm > 0.0) bpm else MusicSynth.DEFAULT_BPM)
    }

    private var music: Music? = null
    private var loaded = false

    /** BPM, под который синтезирован текущий трек. Смена темпа пересобирает файл. */
    private var loadedBpm: Double = MusicSynth.DEFAULT_BPM

    /**
     * Подготовить трек под BPM уровня. Разные темпы — разные файлы:
     * `music/loop-128.wav`, `music/loop-104.wav`. Синтез одного лупа — доли секунды,
     * но повторно его делать незачем: файл ложится на диск и живёт между запусками.
     */
    fun prepare(bpm: Double) {
        val target = if (bpm > 0.0) bpm else MusicSynth.DEFAULT_BPM
        if (loaded && target == loadedBpm) return
        dispose()
        loadedBpm = target
        loaded = true
        music = load(target)
    }

    /** Текущий темп трека — нужен часам бита и `seekTo`. */
    fun bpm(): Double = loadedBpm

    /** Громкость 0..1. Ноль — пауза вместо проигрывания. */
    /**
     * Громкость по умолчанию — 0,7, как `this.userVolume = 0.7` в оригинале.
     * Было 0,5: на слух то же самое, а по факту порт играл на 30 % тише браузера.
     */
    var volume: Float = 0.7f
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
            music = load(loadedBpm)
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

    /**
     * Начать трек заново с нуля.
     *
     * Нужно при респавне: в оригинале `die()` делает `music.stop()`, а `startRun(0)`
     * переустанавливает `currentEighth` из бита — музыка после смерти начинается сначала.
     * Без этого забег после смерти шёл бы под другой участок лупа.
     */
    fun restart() {
        val m = music ?: run { start(); return }
        runCatching {
            m.stop()
            m.isLooping = true
            m.volume = volume
            m.play()
            isPlaying = true
        }
    }

    /**
     * Поставить трек на позицию, соответствующую биту [beat].
     *
     * Зачем: геймплей считает бит сам (детерминированно, от dt), и после паузы
     * или респавна продолжаёт с конкретного бита — музыка обязана звучать оттуда же,
     * иначе удар на экране расходится со звуком. Пересчитываем бит в секунды и
     * заворачиваем в луп (позиция за концом лупа — это его же начало).
     */
    fun seekTo(beat: Double, bpm: Double = 128.0) {
        val m = music ?: return
        if (bpm <= 0.0) return
        val seconds = beat * 60.0 / bpm
        val loop = seconds % loopSeconds(bpm)
        runCatching { m.setPosition(loop.toFloat()) }
            .onFailure { Gdx.app.error("Kubik", "не удалось встать на позицию: ${it.message}") }
    }

    fun dispose() {
        runCatching { music?.dispose() }
        music = null
        loaded = false
        isPlaying = false
    }

    private fun load(bpm: Double): Music? = try {
        val dir: FileHandle = Gdx.files.local("music")
        dir.mkdirs()
        // В имени темпа — округлённое целое: 104.0 и 104 дают один файл.
        val tag = Math.round(if (bpm > 0.0) bpm else MusicSynth.DEFAULT_BPM).toString()
        val file = dir.child("loop-$tag.wav")
        if (!file.exists()) {
            // синтез лупа занимает доли секунды, зато потом играет обычный Music
            file.writeBytes(WavWriter.wavFrom(MusicSynth.renderLoop(bpm = bpm)), false)
        }
        Gdx.audio.newMusic(file)
    } catch (e: Throwable) {
        Gdx.app.error("Kubik", "музыка не собралась: ${e.message}")
        null
    }
}
