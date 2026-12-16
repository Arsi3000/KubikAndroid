package com.arsi.kubik

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration

/**
 * Запуск игры на компьютере — для проверки рендера.
 *
 * Свойства:
 *   -Dkubik.shot=/путь/кадр.png  — сохранить кадр и выйти
 *   -Dkubik.frame=90             — на каком кадре снимать (по умолчанию 60)
 *
 * Это не эмулятор телефона: fps здесь с программным OpenGL ничего не говорит
 * о телефоне. Смотреть надо на картинку, на draw calls и на отсутствие ошибок GL.
 */
fun main() {
    val shot = System.getProperty("kubik.shot")
    val frame = System.getProperty("kubik.frame")?.toIntOrNull() ?: 60

    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Kubik — проверка рендера")
        setWindowedMode(1280, 720)
        useVsync(true)
        setForegroundFPS(60)
        // GL 3.3 core — тот же уровень, что GLES 3.0 на телефоне
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 3)
    }

    Lwjgl3Application(KubikGame(capturePath = shot, captureFrame = frame), config)
}
