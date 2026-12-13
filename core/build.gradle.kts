// Ядро игры: физика, уровни, данные. Обычная JVM-библиотека —
// поэтому его можно тестировать на сервере без эмулятора и телефона.
plugins {
    id("java-library")
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // api, а не implementation: gdx-типы видны и в android-модуле
    api("com.badlogicgames.gdx:gdx:1.12.1")
    // FreeType: шрифт из TTF с кириллицей. Стандартный BitmapFont её не знает
    // и рисует русский текст квадратами.
    api("com.badlogicgames.gdx:gdx-freetype:1.12.1")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    // Разбор эталонных траекторий из JSON (сняты с оригинальной JS-физики)
    testImplementation("com.google.code.gson:gson:2.10.1")
}

tasks.test {
    useJUnitPlatform()
}
