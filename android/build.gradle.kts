plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Нативные библиотеки libGDX приходят отдельными jar-ами, где libgdx.so лежит
// в корне архива. AGP такие jar-ы сам не распаковывает (mergeDebugNativeLibs
// видит NO-SOURCE, и APK собирается без lib/*.so → падение на старте).
// Поэтому: отдельные конфигурации + задача, раскладывающая .so по ABI.
val nativesArm64: Configuration by configurations.creating
val nativesArm32: Configuration by configurations.creating

val syncNatives by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/jniLibs")
    outputs.dir(outDir)
    val arm64 = nativesArm64
    val arm32 = nativesArm32
    doLast {
        val root = outDir.get().asFile
        root.deleteRecursively()
        listOf("arm64-v8a" to arm64, "armeabi-v7a" to arm32).forEach { (abi, cfg) ->
            val target = root.resolve(abi).apply { mkdirs() }
            cfg.forEach { jar ->
                copy {
                    from(zipTree(jar))
                    include("*.so")
                    into(target)
                }
            }
        }
    }
}

android {
    namespace = "com.arsi.kubik"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.arsi.kubik"
        minSdk = 26            // Android 8.0
        targetSdk = 34
        versionCode = 23
        versionName = "0.9.13"
        // Только arm: телефоны и arm-эмуляторы. x86 не нужен.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Модели 3D-героев: та же папка, что у десктопной сборки — один источник правды.
    sourceSets["main"].assets.srcDirs("../assets-src")
    // .glb — исходники для запекания, в APK едут только .kmesh
    androidResources { ignoreAssetsPatterns.add("*.glb") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
        getByName("release") {
            isMinifyEnabled = false
            // На этапе 0 релиз подписан debug-ключом: APK ставится и запускается.
            // Настоящий keystore — на этапе 5, до первой раздачи игрокам.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Сжатие ассетов отключаем: gdx читает их из APK напрямую
    androidResources { noCompress += listOf("mp3", "ogg", "wav", "png", "jpg", "webp") }

    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/jniLibs"))

    packaging {
        resources.excludes += setOf("META-INF/robovm/ios/robovm.xml")
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.badlogicgames.gdx:gdx-backend-android:1.12.1")

    nativesArm64("com.badlogicgames.gdx:gdx-platform:1.12.1:natives-arm64-v8a")
    nativesArm32("com.badlogicgames.gdx:gdx-platform:1.12.1:natives-armeabi-v7a")
    // FreeType тоже нативный: без этих .so шрифт из TTF не соберётся на телефоне
    nativesArm64("com.badlogicgames.gdx:gdx-freetype-platform:1.12.1:natives-arm64-v8a")
    nativesArm32("com.badlogicgames.gdx:gdx-freetype-platform:1.12.1:natives-armeabi-v7a")

    testImplementation(kotlin("test"))
}

tasks.named("preBuild") { dependsOn(syncNatives) }
