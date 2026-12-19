// Десктопная сборка — не для игроков, а для проверки: тот же KubikGame и тот же
// рендерер запускаются на компьютере, кадр сохраняется в PNG, счётчик draw calls
// печатается в консоль. Так рендер можно проверить глазами, не имея телефона.
plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.12.1")
    implementation("com.badlogicgames.gdx:gdx-platform:1.12.1:natives-desktop")
    implementation("com.badlogicgames.gdx:gdx-freetype-platform:1.12.1:natives-desktop")
}

// Модели 3D-героев лежат в одном месте (assets-src) и попадают и в десктопную
// сборку, и в APK: две копии одного файла неизбежно разъезжаются.
sourceSets {
    main {
        resources.srcDir("../assets-src")
        // .glb — исходники для запекания, в сборке нужны только .kmesh
        resources.exclude("**/*.glb")
    }
}

application {
    mainClass.set("com.arsi.kubik.DesktopLauncherKt")
}

// Второй исполняемый класс — стенд нагрузки:
//   ./gradlew :desktop:bench -Dkubik.instances=4000
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Прогон рендерера на заданном числе блоков (стенд нагрузки)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.arsi.kubik.DesktopBenchKt")
    systemProperties(System.getProperties().filterKeys { it.toString().startsWith("kubik.") }
        .mapKeys { it.key.toString() })
}

// Скриншот и число кадров передаются системными свойствами:
//   ./gradlew :desktop:run -Dkubik.shot=/tmp/frame.png -Dkubik.frame=90
tasks.named<JavaExec>("run") {
    standardInput = System.`in`
    jvmArgs("-XstartOnFirstThread").takeIf { System.getProperty("os.name").lowercase().contains("mac") }
        ?.let { jvmArgs(it) }
}
