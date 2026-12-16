package com.arsi.kubik

import android.os.Bundle
import com.badlogic.gdx.backends.android.AndroidApplication
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration

class AndroidLauncher : AndroidApplication() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = AndroidApplicationConfiguration().apply {
            // БЕЗ этого инстансинг не запустится: glVertexAttribDivisor и VAO живут
            // только в GLES 3.0. По умолчанию libGDX создаёт контекст GLES 2.0,
            // и рендер упал бы на разборе шейдера #version 300 es.
            useGL30 = true
            useImmersiveMode = true
            useAccelerometer = false
            useCompass = false
            useGyroscope = false
        }
        initialize(KubikGame(), config)
    }
}
