# KubikAndroid

Нативная Android-версия игры Kubik в 3D (2.5D): **Kotlin + libGDX + OpenGL ES**.
Без HTML и WebView — обычный APK.

## Что уже есть (этап 0)

- Каркас проекта: два модуля — `core` (логика, тестируется на JVM) и `android` (приложение).
- Работающий экран: объёмный блок и счётчик кадров. Проверка, что движок, GLES и сборка живы.
- Сборка APK в GitHub Actions, APK прикрепляется к артефактам.
- Выпуск по тегу `v*` — APK попадает в Releases, оттуда его берёт веб-эмулятор.

## Требования

- JDK 17, Android SDK (platform 34, build-tools 34.0.0).
- Gradle не нужен — есть wrapper.

## Сборка

```bash
./gradlew :core:test          # тесты логики, без телефона
./gradlew :android:assembleDebug
# APK: android/build/outputs/apk/debug/android-debug.apk
```

Переменные окружения:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
```

## Почему нативные библиотеки подключаются отдельной задачей

В libGDX 1.12.1 `libgdx.so` лежит не в AAR бэкенда, а в отдельных артефактах
`gdx-platform:…:natives-<abi>`, причём в корне jar-а. Android Gradle Plugin такие
jar-ы сам не распаковывает: `mergeDebugNativeLibs` показывает `NO-SOURCE`, APK
собирается без `lib/*.so` и падает на старте. Поэтому в `android/build.gradle.kts`
есть конфигурации `nativesArm64` / `nativesArm32` и задача `syncNatives`,
которая раскладывает `.so` по ABI в `build/generated/jniLibs`.

Проверка в CI: сборка падает, если в APK нет `lib/arm64-v8a/libgdx.so`.

## Подпись

Сейчас и debug, и release подписаны отладочным ключом — этого достаточно, чтобы
поставить APK на телефон и в эмулятор. Настоящий keystore появится на этапе 5,
**до** первой раздачи игрокам: если его потерять, обновить приложение будет нельзя.

## Минимальные требования

- Android 8.0 (API 26) и выше
- ABI: `arm64-v8a`, `armeabi-v7a`

## Ветки

- `main` — рабочая. Прямые коммиты разрешены (агент публикует через API),
  удаление ветки и force-push запрещены правилом `main-protection`.

## Лицензии

Код — MIT (см. `LICENSE`). Сторонние движки и ассеты — см. `NOTICE.md`.
