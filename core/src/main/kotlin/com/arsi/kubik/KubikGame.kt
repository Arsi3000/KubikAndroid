package com.arsi.kubik

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.utils.ScreenUtils
import com.arsi.kubik.game.LevelProgress
import com.arsi.kubik.game.PrefsProgressStore
import com.arsi.kubik.game.Progress
import com.arsi.kubik.level.LevelData
import com.arsi.kubik.level.LevelMeta
import com.arsi.kubik.level.LevelObject
import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.level.LevelSet
import com.arsi.kubik.level.generateLevelData
import com.arsi.kubik.level.normalizeObject
import com.arsi.kubik.physics.Collision
import com.arsi.kubik.physics.Contact
import com.arsi.kubik.audio.MusicPlayer
import com.arsi.kubik.audio.PlayClock
import com.arsi.kubik.audio.SfxPlayer
import com.arsi.kubik.ui.Fonts
import com.arsi.kubik.game.BuffBar
import com.arsi.kubik.game.BuffRules
import com.arsi.kubik.game.GameState
import com.arsi.kubik.game.Tutorial
import com.arsi.kubik.physics.ChipCoyote
import com.arsi.kubik.physics.PadsRings
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PhysicsCore
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.physics.GravityZones
import com.arsi.kubik.physics.Triggers
import com.arsi.kubik.game.Score
import com.arsi.kubik.game.Secrets
import com.arsi.kubik.ui.Hud
import com.arsi.kubik.physics.Orbs
import com.arsi.kubik.physics.Portals
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.Camera25D
import com.arsi.kubik.render.DemoScene
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.InstancedBrickRenderer
import com.arsi.kubik.render.LevelScene
import com.arsi.kubik.render.Palette
import com.arsi.kubik.render.Particles
import com.arsi.kubik.render.GhostDraw
import com.arsi.kubik.render.Hero3D
import com.arsi.kubik.render.Hero3DModels
import com.arsi.kubik.render.HeroModel
import com.arsi.kubik.ui.Align
import com.arsi.kubik.ui.CreditsScreen
import com.arsi.kubik.ui.GalleryScreen
import com.arsi.kubik.ui.ModelShowcase
import com.arsi.kubik.ui.SkinSelect
import com.arsi.kubik.render.SkinDraw
import com.arsi.kubik.render.Skins
import com.arsi.kubik.game.Ghost
import com.arsi.kubik.game.GhostStore
import java.util.zip.Deflater

/**
 * Этап 3: играбельный уровень.
 *
 * Цепочка целиком:
 *   generateLevelData(seed) → объекты уровня (тип + бит)
 *   normalizeObject(...)    → мировые прямоугольники (порт из оригинала)
 *   Collision.check(...)    → смерть / посадка / потолок / враг
 *   LevelScene.bricks(...)  → блоки для рендера
 *   InstancedBrickRenderer  → вся сцена одним вызовом
 *   PhysicsCore             → движение игрока (та же физика, что в золотом тесте)
 *
 * Тач: касание = нажатие. Смерть: начинаем уровень заново, счётчик смертей растёт.
 */
class KubikGame(
    /** Если задано — после N кадров сохранит PNG и выйдет (проверка рендера без телефона). */
    private val capturePath: String? = null,
    private val captureFrame: Int = 0,
    /** Сид уровня: один и тот же сид = один и тот же уровень. */
    private val levelSeed: Long = 7L,
    /** Автоматические прыжки — нужны только для проверки рендера без пальца. */
    private val autoJump: Boolean = false,
) : ApplicationAdapter() {

    /** Сколько бит в уровне. Вынесено в настройку, чтобы проверять переполнение буфера. */
    private val levelBeats: Int = System.getProperty("kubik.beats")?.toIntOrNull() ?: 64

    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont
    private lateinit var bigFont: BitmapFont
    private lateinit var midFont: BitmapFont
    private lateinit var white: Texture

    private lateinit var renderer: InstancedBrickRenderer
    /** Звук: эффекты синтезируются один раз и играются как обычные Sound */
    private lateinit var sfx: SfxPlayer
    private lateinit var music: MusicPlayer

    /**
     * Машина состояний меню/паузы/смерти/финиша.
     *
     * Игровое время у неё своё (`stateClock`), а не `gameTime`: `gameTime` обнуляется
     * при респавне (он же «время забега» для физики), а состояние живёт непрерывно —
     * иначе отложенный респавн на 0,6 с не дождался бы своего момента.
     */
    private val state = GameState(bpm = PhysicsConfig.BPM, pixelsPerBeat = PIXELS_PER_BEAT.toDouble())
    private var stateClock = 0.0

    /**
     * Часы забега: игровое время берётся из позиции музыки.
     *
     * В оригинале вся физика идёт от `music.ctx.currentTime - startTime`, то есть от
     * звуковых часов. Если считать время суммой кадров, экран незаметно уезжает от
     * звука: за минуту игры набегают десятые доли секунды, и удар блока перестаёт
     * совпадать с ударом барабана. Подробности — в [PlayClock].
     */
    private val clock = PlayClock(loopSeconds = MusicPlayer.MUSIC_LOOP_SECONDS, maxStep = 1.0 / 30.0)
    private val instances = InstanceBuffer(MAX_INSTANCES)
    private val camera = Camera25D()

    private lateinit var level: LevelData
    private lateinit var world: List<WorldObject>
    /** Объекты уровня в исходном состоянии — восстанавливаются на респавне */
    private lateinit var initialWorld: List<WorldObject>

    /** Палитра текущего уровня: небо, земля, акцент. */
    private var palette: Palette = Palette.DEFAULT

    /** Частицы: смерть, монеты, реликвия. Живут в мире, шагают только в игре. */
    private val particles = Particles(550)   // как в 03-fx.js:34 — пул на 550

    /** Тряска камеры: текущая амплитуда в пикселях, гаснет `*0.9` за кадр. */
    private var shakeAmp = 0f

    private var staticCount = 0

    /** Карта видимости, с которой собрана статика уровня: нужна, чтобы заметить toggle. */
    private var builtWithVisible: Map<Long, Boolean> = emptyMap()
    private var staticBricks: List<Brick> = emptyList()

    private var player = PlayerState(mode = PlayerMode.CUBE)
    private var holding = false
    /**
     * Очередь нажатий/отпусканий. Опрос `isTouched` раз в кадр терял быстрый тап:
     * нажал и отпустил между двумя render() — прыжка не было вовсе.
     * События приходят из InputAdapter и разбираются по одному в stepGame().
     */
    private val pressEvents = ArrayDeque<PressEvent>()

    /**
     * Нажатие/отпускание с координатами экрана в системе libGDX (y от НИЗА).
     * Координаты нужны экрану выбора уровня: без них карточку не выбрать.
     */
    private data class PressEvent(val down: Boolean, val x: Int, val y: Int)
    private var gameTime = 0.0

    /**
     * Инвентарь реликвий. В игре пока не показывается в HUD — баффы работают,
     * но их не видно; полоса баффов будет отдельным шагом.
     */
    private var buffs = ChipCoyote.Buffs()

    /** До какого игрового времени игрок неуязвим (ядро даёт 0,8 с). */
    private var invulnUntil = 0.0

    /**
     * Последнее касание, как его увидела игра: «касание x=640 y=519 экран 2560x1600».
     * Показывается внизу экрана выбора. Нужно ровно для одного: когда у человека
     * «не нажимается», по фотографии экрана видно, дошло ли касание и с какими
     * координатами — без adb и logcat.
     */
    private var lastTapInfo: String = "касаний ещё не было"

    /** Цвета частиц события: те же, что у игрока и предметов в рендере. */
    /** `#ef4444` — цвет взрыва смерти в оригинале (`06-physics.js:562`). */
    private val DEATH_COLOR = floatArrayOf(0xef / 255f, 0x44 / 255f, 0x44 / 255f)

    /** `#facc15` — цвет монеты и батута (палитра `pc`, `06-physics.js:122`). */
    private val COIN_COLOR = floatArrayOf(0xfa / 255f, 0xcc / 255f, 0x15 / 255f)

    /**
     * `relicCombo` из `02-dom-state.js:153` — счётчик собранного подряд.
     *
     * Счётчик растёт и от монет, и от реликвий (и от секретов) — это странность
     * оригинала, но именно от него зависит и номер реликвии, и размер взрыва.
     * Сбрасывается только полным рестартом (`resetPlayer`), не респавном.
     */
    private var relicCombo: Int = 0

    /** `player.slowUntil` / `player.slowCharged` из оригинала: `sign` замедляет на 2 с. */
    private var slowUntil: Double = 0.0
    private var slowCharged: Boolean = false

    /** `ARTIFACTS` из `02-dom-state.js:240-249`: цвета артефактов для монет. */
    private val ARTIFACT_COLORS: List<FloatArray> = listOf(
        floatArrayOf(0.0f, 1.0f, 0.0f),      // 1 AWP        #00ff00
        floatArrayOf(1.0f, 0.4f, 0.0f),      // 2 AK-47      #ff6600
        floatArrayOf(0.0f, 1.0f, 1.0f),      // 3 Шлем       #00ffff
        floatArrayOf(1.0f, 0.0f, 0.0f),      // 4 Аптечка    #ff0000
        floatArrayOf(0.0f, 0.4f, 1.0f),      // 5 Бронежилет #0066ff
        floatArrayOf(0.667f, 0.667f, 0.667f),// 6 Дымовая    #aaaaaa
        floatArrayOf(1.0f, 0.8f, 0.0f),      // 7 Сковорода  #ffcc00
        floatArrayOf(1.0f, 0.0f, 1.0f),      // 8 Парашют    #ff00ff
    )

    /** `#cbd5e1` — пыль при посадке (`06-physics.js:516`). */
    private val DUST_COLOR = floatArrayOf(0xcb / 255f, 0xd5 / 255f, 0xe1 / 255f)

    /** Затухание тряски за кадр — `shake *= 0.9` из оригинала. */
    private val SHAKE_DECAY = 0.9f

    /** Свой ГПСЧ для тряски: снимок должен быть воспроизводимым. */
    private var shakeRnd: Int = 0x2545F491

    private fun fxRnd(): Float {
        shakeRnd = shakeRnd xor (shakeRnd shl 13)
        shakeRnd = shakeRnd xor (shakeRnd shr 17)
        shakeRnd = shakeRnd xor (shakeRnd shl 5)
        return ((shakeRnd.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f)
    }

    /** Кадр, на котором стенд сам «нажимает» экран (`-Dkubik.tap`), -1 — не нажимать. */
    private var tapFrame = -1

    /** Координаты стендового тапа (`-Dkubik.tapx`/`tapy`), -1 — центр экрана. */
    private var tapX = -1

    /** Показать частицы на съёмке (`-Dkubik.fx=1`). */
    private var fxDebug = false
    private var tapY = -1

    /** Когда гаснет вспышка каждой карточки баффа (ставится при трате заряда). */
    private val buffFlashes = HashMap<String, Double>()

    /** Обучение новичка: подсказка «Тап / Space — прыжок» после двух ранних смертей. */
    private val tutorial = Tutorial(pixelsPerBeat = PIXELS_PER_BEAT.toDouble())

    private var deaths = 0
    private var coins = 0
    private val collected = HashSet<Long>()

    /**
     * Секреты уровня. Счётчик нужен и для HUD («Секреты 1/3»), и для прогресса.
     * Создаётся заново на каждом забеге — как `collectedSecrets` в оригинале.
     */
    private var secrets = Secrets(totalSecrets = 0)
    /** Снятые объекты (враг под прыжком) — их больше не проверяем */
    private val removed = HashSet<Long>()
    /** Множитель скорости от dash-пада (в оригинале это speedState.mul) */
    private var speedMul = 1.0

    /**
     * Состояние `visible` объектов, которое в оригинале лежит прямо в объекте
     * уровня (`t.visible`). В `WorldObject` такого поля нет, поэтому держим
     * карту uid → видимость; переживает кадры и сбрасывается на новом забеге.
     */
    private var visibleState: Map<Long, Boolean> = emptyMap()

    /** Объекты, скрытые триггером (`visible === false`), не участвуют в столкновениях. */
    private fun collidingWorld(): List<WorldObject> =
        if (visibleState.isEmpty()) world
        else world.filter { visibleState[it.uid] != false }
    private var bestX = 0.0
    private var passed = false

    /** `finishPending`: игрок уже за финишной чертой, но добегает FINISH_RUNOUT. */
    private var finishPending = false

    /** Какой из четырёх уровней играем (индекс в [LevelSet.LEVELS]). */
    private var levelIndex: Int = 0

    /**
     * Рисовать героя настоящей 3D-моделью вместо плоского скина.
     *
     * `-Dkubik.hero3d=0` возвращает плоскую отрисовку: нужно, чтобы сравнивать
     * два варианта на одном и том же кадре и чтобы был путь отката.
     */
    private var hero3dEnabled = true

    /** Загруженные 3D-модели по ключу: каждая поднимается в видеопамять один раз. */
    private val heroMeshes = HashMap<String, Hero3D>()

    /** Ключи, которые уже пытались загрузить: битый файл не должен читаться каждый кадр. */
    private val heroFilesTried = HashSet<String>()

    /** Открыт экран «Авторы» (лицензии). Перекрывает меню, но не забег. */
    private var creditsOpen = false

    /** Открыта галерея 3D-моделей. */
    private var galleryOpen = false

    /** Кнопки меню снизу слева: «АВТОРЫ» и «ГАЛЕРЕЯ» (x, y, w, h). */
    private var menuCreditsRect = FloatArray(4)
    private var menuGalleryRect = FloatArray(4)

    /** Время с открытия меню — по нему крутится витрина и меняются модели. */
    private var showcaseTime = 0.0

    /** Цвет призрака: `#a78bfa` из эталона (`07-render.js:902`). */
    private val GHOST_COLOR: Int = GhostDraw.DEFAULT_COLOR

    /** Скин героя: ключ из [Skins.AVAILABLE] («cyber»/«dragon»/«racer»). */
    private var skinKey: String = Skins.DEFAULT_SKIN

    /**
     * Призрак лучшего забега текущего уровня (`gd_ghost_<base36>`).
     *
     * Пусто — запись не читалась (уровень ещё не загружен или её нет).
     */
    private var ghostData: Ghost.Data? = null

    /** Накопитель текущего забега: [Ghost.record] пишет в него кадры каждые 0,25 бита. */
    private val ghostRun = Ghost.State()

    /** Хвост ключа призрака: `levelHash()` в base36, как в оригинале (без префикса). */
    private var ghostHash: String = ""

    /** Прогресс по уровням. Читается и пишется через Preferences — переживает перезапуск. */
    private lateinit var progress: Progress

    /** Открыт экран выбора уровня. С него начинается игра, как в оригинале. */
    private var selectOpen = true

    /**
     * Геометрия карточек экрана выбора — ОДНА функция на отрисовку и на тап.
     *
     * Раньше прямоугольники заполнялись в момент рисования (`cardRects`), а тап читал
     * этот список. Значит на устройстве, где первый кадр мог не совпасть с моментом
     * касания, список был пуст и тап уходил в никуда — «нажать не могу».
     * Теперь координаты считаются из размера экрана по требованию: рассинхрона нет
     * по построению.
     */
    private fun cardRect(i: Int, w: Float, h: Float): FloatArray {
        val n = LevelSet.LEVELS.size
        val cw = minOf(w * 0.86f, 760f)
        val ch = minOf(h * 0.115f, 104f)
        val gap = 14f
        val total = n * ch + (n - 1) * gap
        val x = (w - cw) / 2f
        val top = h * 0.52f + total / 2f
        val y = top - (i + 1) * ch - i * gap
        return floatArrayOf(x, y, cw, ch)
    }

    /** Прямоугольники кнопок экрана финиша: «Заново» и «Дальше» (если есть следующий). */
    private var finishRestartRect = FloatArray(4)
    private var finishNextRect = FloatArray(4)

    /** Кнопка «УРОВНИ» в меню уровня — возврат на экран выбора. */
    private var menuLevelsRect = FloatArray(4)

    private var frames = 0
    private var fpsTimer = 0f
    private var fps = 0

    /** Отладочные цифры поверх игры: включаются свойством `-Dkubik.debug=1`. */
    private val showDebug: Boolean = System.getProperty("kubik.debug") == "1"

    /** Признак: GL-контекст мог умереть, объекты надо пересоздать */
    private var needGlReinit = false

    override fun create() {
        batch = SpriteBatch()
        font = Fonts.load(20)
        font.color = Color(0.72f, 0.78f, 0.86f, 1f)

        // Крупный шрифт для заголовков экранов: одним размером на всё нельзя —
        // заголовок в 20 px на телефоне читается как подпись к картинке.
        bigFont = Fonts.load(52)
        bigFont.color = Color(1f, 0.86f, 0.55f, 1f)
        midFont = Fonts.load(26)
        midFont.color = Color(0.86f, 0.90f, 0.96f, 1f)

        // Однотонная текстура 1×1 для затемнения и кнопки: без неё экраны меню
        // висят прямо на уровне, и текст сливается с блоками.
        val pix = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pix.setColor(1f, 1f, 1f, 1f)
        pix.fill()
        white = Texture(pix)
        pix.dispose()

        renderer = InstancedBrickRenderer(MAX_INSTANCES)
        renderer.init()

        sfx = SfxPlayer()

        // Музыка — процедурный луп из MusicSynth: первый синтез идёт здесь, один раз.
        // Игровое время забега берётся из её позиции (см. PlayClock): так в оригинале,
        // где вся физика идёт от music.ctx.currentTime.
        music = MusicPlayer()
        music.volume = 0.7f
        music.start()

        // Уровень загружен — по правилам оригинала ждём нажатия «Начать» (attempts = 1).
        state.loadLevel()

        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                // Сначала кнопка паузы: у неё своя зона в правом верхнем углу.
                // Иначе тап по ней был бы прыжком — и игрок не смог бы поставить паузу.
                // Диагностика нажатий: если на телефоне «не нажимается», в logcat сразу
                // видно, дошло ли касание до игры и с какими координатами.
                lastTapInfo = "касание x=$screenX y=${Gdx.graphics.height - screenY} " +
                    "экран ${Gdx.graphics.width}x${Gdx.graphics.height}"
                Gdx.app.log("Kubik", "$lastTapInfo фаза ${state.phase} выбор=$selectOpen")
                if (state.isRunning && inPauseZone(screenX, screenY)) {
                    state.togglePause(stateClock)
                    holding = false
                    pressEvents.clear()
                    return true
                }
                pressEvents.addLast(PressEvent(true, screenX, Gdx.graphics.height - screenY)); return true
            }
            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                pressEvents.addLast(PressEvent(false, screenX, Gdx.graphics.height - screenY)); return true
            }
            override fun keyDown(keycode: Int): Boolean {
                if (keycode == Input.Keys.SPACE || keycode == Input.Keys.UP ||
                    keycode == Input.Keys.W || keycode == Input.Keys.DPAD_UP
                ) { pressEvents.addLast(PressEvent(true, -1, -1)); return true }
                return false
            }
            override fun keyUp(keycode: Int): Boolean {
                if (keycode == Input.Keys.SPACE || keycode == Input.Keys.UP ||
                    keycode == Input.Keys.W || keycode == Input.Keys.DPAD_UP
                ) { pressEvents.addLast(PressEvent(false, -1, -1)); return true }
                return false
            }
        }

        // Прогресс: Preferences на Android — SharedPreferences, на десктопе — файл.
        progress = Progress(LevelSet.LEVELS, PrefsProgressStore(Gdx.app.getPreferences("kubik-progress")))
        // Скин героя: тот, что человек выбрал в прошлый раз (по умолчанию cyber).
        skinKey = Skins.load(skinStore())

        // Экран выбора уровня. -Dkubik.level=N или -Dkubik.select=0 пропускает выбор —
        // нужно стенду: кадр снимается без пальца, а нажимать карточку некому.
        levelIndex = System.getProperty("kubik.level")?.toIntOrNull()
            ?: System.getProperty("kubik.select")?.let { 0 } ?: 0
        selectOpen = System.getProperty("kubik.select") != "0"

        loadLevel(levelIndex)

        // Принудительная фаза для съёмки ставится ПОСЛЕ загрузки уровня:
        // loadLevel() по правилам оригинала сбрасывает состояние в MENU,
        // и раньше снимок «finish» показывал меню вместо экрана финиша.
        when (System.getProperty("kubik.phase")) {
            "play" -> state.start(0.0)
            "pause" -> { state.start(0.0); state.pause(0.0) }
            "dead" -> { state.start(0.0); state.die(0.0, respawnDelay = 999.0) }
            "finish" -> {
                state.start(0.0)
                state.die(0.0); state.processRespawn(1.0)   // вторая попытка, 3 смерти → 4 звезды
                state.die(1.0); state.processRespawn(2.0)
                state.die(2.0); state.processRespawn(3.0)
                state.finish()
            }
        }

        // Цвет очистки — низ неба локации: за краем трассы не должно быть чёрной полосы
        val sky = palette.sky(0f)
        Gdx.gl.glClearColor(sky[0], sky[1], sky[2], 1f)

        // Отладочные свойства — В САМОМ КОНЦЕ create(), после respawn().
        // respawn() по правилам оригинала создаёт новый инвентарь, поэтому выданные
        // раньше заряды он стирал — полоса баффов на съёмке не появлялась.
        applyDebugProps()
    }

    /**
     * Загрузить уровень по индексу: генерация, кирпичи, респавн.
     *
     * В оригинале истинный `loadLevelById()` (`12-levels.js:209-236`) сначала проверяет
     * разблокировку и только потом строит карту, сбрасывая попытки в 1 и ожидая «Начать».
     * Здесь так же: закрытый уровень не загрузится, экран выбора просто не пустит.
     */
    private fun loadLevel(index: Int) {
        levelIndex = index.coerceIn(0, LevelSet.LEVELS.size - 1)
        val meta = LevelSet.LEVELS[levelIndex]
        level = LevelSet.generate(levelIndex)
        world = level.objects.mapIndexed { i, o ->
            normalizeObject(
                raw = toRaw(o),
                unit = UNIT.toDouble(),
                pixelsPerBeat = PIXELS_PER_BEAT.toDouble(),
                worldHeight = CEILING,
                uid = (i + 1).toLong(),
            )
        }

        // исходный список объектов: world после пэдов/колец — копия,
        // поэтому эта ссылка остаётся нетронутой и годится для респавна
        initialWorld = world

        // Палитра локации: каждый уровень получает своё небо и землю — пустыня тёплая,
        // лес зелёный, завод синий, школа фиолетовая. До этого все четыре были синие.
        palette = level.locations.firstOrNull()?.let { Palette.of(it) } ?: Palette.DEFAULT

        // Темп уровня. В оригинале у каждого свои BPM (112/104/144/124), и от него
        // зависят сразу трое: часы забега (длина лупа), музыка (синтез и `seekTo`)
        // и сам GameState (`fromBeat = pausedElapsed * bpm / 60`).
        val levelBpm = meta.bpm.toDouble()
        state.bpm = levelBpm
        clock.loopSeconds = MusicPlayer.loopSeconds(levelBpm)
        music.prepare(levelBpm)

        // Призрак: ключ считается по типам и битам объектов — дословно `levelHash()`
        // из `02-dom-state.js:387-395`. От сида он НЕ зависит, поэтому правка уровня
        // автоматически отменяет старую запись: чужие кадры не наложатся на новую карту.
        ghostHash = Ghost.levelHash(level.objects.map { it.type }, level.objects.map { it.beat })
        ghostData = GhostStore.load(ghostStorage(), meta.id, ghostHash)
        Ghost.reset(ghostRun)

        buildStaticScene()
        respawn()
        state.loadLevel()

        Gdx.app.log(
            "Kubik",
            "уровень ${meta.id} (${meta.name}), seed=${meta.seed}, ${meta.beats} бит, " +
                "${meta.bpm} BPM (луп ${"%.1f".format(clock.loopSeconds)} с): " +
                "объектов ${world.size}, блоков ${staticCount}, " +
                "смертельных ${world.count { isDeadlyType(it.type) }}, монет ${world.count { it.type == "coin" }}, " +
                "призрак ${ghostData?.frames?.size ?: 0} кадров (${GhostStore.KEY_PREFIX}$ghostHash)"
        )
    }

    /** Сколько бит в текущем уровне — для процента прохождения. */
    private fun currentBeats(): Double = LevelSet.LEVELS[levelIndex].beats.toDouble()

    /** Записать итог забега в прогресс. Вызывается на смерти и на финише. */
    /**
     * Preferences-адаптер под [Skins.Store].
     *
     * Создаётся по требованию, а не полем: `Gdx.app` существует только после
     * `create()`, а поле инициализируется раньше.
     */
    /**
     * 3D-модель героя для текущего режима.
     *
     * Модель поднимается при первом появлении режима и живёт до выхода: качать
     * 100 КБ с диска на каждом респавне незачем. Если файла нет или он битый —
     * возвращается null, и герой рисуется плоским скином: лучше плоский герой,
     * чем чёрный экран.
     */
    private fun ensureHero3D(): Hero3D? {
        if (!hero3dEnabled) return null
        val meta = Hero3DModels.forMode(player.mode) ?: return null
        return meshFor(meta)
    }

    /**
     * Поднять модель по её описанию — одна и та же для героя, витрины и галереи.
     *
     * Кэш по ключу: в галерее четыре модели рисуются одним кадром, читать
     * по 200 КБ с диска на каждый кадр нельзя.
     */
    private fun meshFor(meta: HeroModel): Hero3D? {
        if (!hero3dEnabled) return null
        heroMeshes[meta.key]?.let { return if (it.isReady) it else null }
        if (!heroFilesTried.add(meta.key)) return null
        val mesh = Hero3D()
        mesh.load(Gdx.files.internal(meta.file).readBytes())
        if (!mesh.isReady) {
            Gdx.app.log("Kubik", "3D-герой ${meta.key} не поднялся: ${mesh.error}")
            return null
        }
        Gdx.app.log(
            "Kubik",
            "3D-герой ${meta.key}: ${mesh.triangles} тр., ${meta.file}, ${meta.size.toInt()} px, ${meta.credit}",
        )
        heroMeshes[meta.key] = mesh
        return mesh
    }

    private fun skinStore(): Skins.Store = object : Skins.Store {
        private val prefs get() = Gdx.app.getPreferences("kubik-skins")
        override fun get(k: String): String? = prefs.getString(k, null)
        override fun put(k: String, v: String) {
            val p = prefs
            p.putString(k, v)
            p.flush()
        }
    }

    /** Preferences-адаптер под [GhostStore.Storage] — запись призрака на диск. */
    private fun ghostStorage(): GhostStore.Storage = object : GhostStore.Storage {
        private val prefs get() = Gdx.app.getPreferences("kubik-ghost")
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(key: String, value: String) {
            val p = prefs
            p.putString(key, value)
            p.flush()
        }
        override fun remove(key: String) {
            val p = prefs
            p.remove(key)
            p.flush()
        }
    }

    /**
     * Записать призрак текущего забега в хранилище.
     *
     * В оригинале `saveGhost()` вызывается в `finishRun()` — то есть только когда
     * уровень пройден, и пишется всегда, без сравнения с прошлым забегом
     * (`02-dom-state.js:349-366`). Так же и здесь: сохраняем по факту финиша.
     */
    private fun saveGhost() {
        val data = Ghost.save(ghostRun) ?: return
        val ok = GhostStore.save(ghostStorage(), LevelSet.LEVELS[levelIndex].id, ghostHash, data)
        Gdx.app.log("Kubik", "призрак забега: кадров ${data.frames.size}, записан=$ok")
    }

    private fun saveProgress(done: Boolean) {
        if (!::progress.isInitialized) return
        val percent = state.progressPercent(player.beat, currentBeats())
        progress.record(levelIndex, done = done, progress = percent, attempts = state.attempts)
    }

    /** Объект генератора → входная структура геометрии. */
    private fun toRaw(o: LevelObject) = RawObject(
        type = o.type,
        beat = o.beat,
        // v/w/fromBeat/toBeat/r приходят от генератора оригинала: без них полки теряют
        // высоту и ширину, а ковры шипов — длину, и уровень рассыпается в плоские блоки
        v = o.v,
        w = o.w,
        fromBeat = o.fromBeat,
        toBeat = o.toBeat,
        r = o.r,
        y = o.y?.toDouble(),
        height = o.height?.toDouble(),
        color = o.color,
        mode = o.mode,
        flip = o.flip ?: false,
        artId = o.artId,
        id = o.id,
    )

    private fun buildStaticScene() {
        val trackEnd = LevelScene.trackEnd(world, fallback = 12800f)
        // Скрытые триггером объекты не рисуются: в оригинале отрисовка пропускает
        // `obj.visible === false`. Раньше статика собиралась один раз и toggle
        // не был виден на экране — блок переставал сталкиваться, но оставался.
        val shown = collidingWorld()
        staticBricks = buildList {
            addAll(DemoScene.background(trackEnd.toDouble(), palette))
            addAll(DemoScene.groundMass(trackEnd.toDouble() + 600.0, palette))
            addAll(LevelScene.floorBricks(-800f, trackEnd + 400f, UNIT, palette = palette))
            addAll(LevelScene.bricks(shown))
        }
        builtWithVisible = visibleState
        instances.clear()
        val added = instances.addAll(staticBricks)
        // staticCount остаётся ГРАНИЦЕЙ статики (сцена), а не числом всех инстансов:
        // рендер перезаливает в VBO только хвост после неё (`InstancedBrickRenderer.draw`).
        // Если положить сюда instances.count, хвост перестанет обновляться и на экране
        // останется шлейф из копий героя с прошлых кадров — проверено снимком.
        if (added != staticBricks.size) {
            // уровень не влез: лучше знать об этом в логе, чем увидеть пропавшие блоки
            Gdx.app.error("Kubik", "уровень не влез в буфер: ${staticBricks.size} блоков, добавлено $added из $MAX_INSTANCES")
        }
        // Границу статики обязана обновлять СБОРКА сцены. В v0.9.11 присваивание
        // потерялось, staticCount остался нулём, `instances.truncate(staticCount)`
        // в render() стирал весь буфер — и на экране не было ни уровня, ни героя:
        // только HUD. Теперь граница равна тому, сколько блоков реально легло.
        staticCount = added
    }

    /**
     * Свойства командной строки — только для съёмки кадров без пальца.
     * На игру не влияют, если свойства не заданы.
     */
    private fun applyDebugProps() {
        // -Dkubik.buffs=core:2,cell:1 — выдать заряды для проверки полосы баффов
        System.getProperty("kubik.buffs")?.split(',')?.forEach { pair ->
            val name = pair.substringBefore(':').trim()
            val n = pair.substringAfter(':', "1").trim().toIntOrNull() ?: 1
            repeat(n) { buffs = buffs.grant(name) }
        }
        // -Dkubik.uinone=1 — скрыть экран выбора уровней: нужно, чтобы увидеть
        // HUD в забеге на съёмке кадра (на телефоне экран закрывается тапом).
        if (System.getProperty("kubik.uinone") == "1") selectOpen = false
        // -Dkubik.tutorial=1 — показать подсказку новичка
        if (System.getProperty("kubik.tutorial") == "1") {
            repeat(2) { tutorial.onDeath(0.0) }
        }
        // -Dkubik.tap=5 — на кадре 5 сделать тап (down+up), как палец по экрану.
        // Нужен, чтобы проверять кнопки без телефона: на стенде нажимать нечем.
        tapFrame = System.getProperty("kubik.tap")?.toIntOrNull() ?: -1
        tapX = System.getProperty("kubik.tapx")?.toIntOrNull() ?: -1
        // -Dkubik.hero3d=0 — плоский герой вместо 3D (откат и сравнение кадров).
        hero3dEnabled = System.getProperty("kubik.hero3d") != "0"
        // -Dkubik.credits=1 и -Dkubik.gallery=1 открывают экраны сразу: на съёмке
        // нажимать кнопки некому.
        creditsOpen = System.getProperty("kubik.credits") == "1"
        galleryOpen = System.getProperty("kubik.gallery") == "1"
        // -Dkubik.showcase=N ставит витрину на N-й секунде: так на снимок попадает
        // нужная модель, а не та, что успела выпасть по времени.
        System.getProperty("kubik.showcase")?.toDoubleOrNull()?.let { showcaseTime = it }
        // -Dkubik.skin=dragon|racer — надеть скин на стенде: выбор скина без пальца не сделать.
        System.getProperty("kubik.skin")?.let { skinKey = Skins.validate(it) }
        // -Dkubik.ghost=1 — подложить фиктивную запись призрака: так проверяется
        // отрисовка силуэта на снимке, не проходя уровень руками.
        if (System.getProperty("kubik.ghost") == "1") {
            ghostData = Ghost.Data(
                frames = (0..480).map {
                    Ghost.Frame(beat = it * 0.25, y = 0.0, mode = 0, dead = 0)
                }
            )
        }
        // -Dkubik.fx=1 — взорвать частицы на кадре 3: стенд не умеет умирать по заказу,
        // а посмотреть, что частицы вообще рисуются, надо.
        fxDebug = System.getProperty("kubik.fx") == "1"
        tapY = System.getProperty("kubik.tapy")?.toIntOrNull() ?: -1
    }

    override fun pause() {
        // здесь НЕ удаляем GL-объекты: контекст может быть уже мёртв
        needGlReinit = true
        // свернулись с зажатым пальцем — после возврата он уже не нажат,
        // а событие отпускания мы не получим: игра залипла бы в удержании
        holding = false
        pressEvents.clear()
        // свернулись — музыка тоже молчит, иначе играет поверх чужого приложения
        if (::music.isInitialized) music.pause()
        // то же, что `document.addEventListener('visibilitychange', pauseGame)`
        state.pause(stateClock)
    }

    override fun resume() {
        // init() тут нельзя: новый контекст может быть ещё не создан.
        // Пересоздание делаем в первом кадре после возврата.
        needGlReinit = true
        if (::music.isInitialized) {
            music.resume()
            // музыка встаёт ровно на тот бит, с которого продолжается забег:
            // иначе после паузы удары на экране расходятся со звуком
            music.seekTo(state.startBeat, music.bpm())
            // часы продолжаются с того же бита, что и музыка: иначе после паузы
            // они решат, что трек «прыгнул», и уйдут на отсчёт по кадрам
            clock.resync(music.position(), state.pausedElapsed)
        }
        // система вернула приложение — снимаем паузу, но только если она наша же
        if (state.isPaused) state.resume(stateClock)
    }

    override fun render() {
        if (needGlReinit) {
            // Android уничтожает GL-контекст при сворачивании; VAO/VBO/шейдеры,
            // созданные руками, libGDX не восстанавливает — поднимаем сами.
            renderer.reinit()
            needGlReinit = false
            Gdx.app.log("Kubik", "GL пересоздан после возврата: готов=${renderer.isReady}")
        }

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        val rawDt = Gdx.graphics.deltaTime.toDouble().coerceAtMost(1.0 / 30.0)
        stateClock += rawDt

        // Шаг физики — из часов музыки, а не из кадра. В паузе трек стоит,
        // значит позиция не растёт и шаг выходит нулевым: мир замирает сам,
        // без отдельной проверки «а не пауза ли».
        val audioPos = if (music.isPlaying) music.position() else null
        val dt = if (state.isRunning) clock.advance(audioPos, rawDt) else 0.0

        // респавн по расписанию: 0,6 с после смерти игрок не бежит
        if (state.phase == GameState.Phase.DEAD && state.processRespawn(stateClock)) {
            respawn()
        }
        // Нажатия вне забега разбираем ЗДЕСЬ, каждый кадр, а не в stepGame.
        // stepGame ниже вызывается только когда isRunning — то есть в меню его нет
        // вовсе, и кнопка «НАЧАТЬ» не срабатывала: событие ложилось в очередь,
        // а читать её было некому. Это и был «нажимаю — ничего не происходит».
        if (tapFrame >= 0 && Gdx.graphics.frameId == tapFrame.toLong()) {
            // координаты в системе libGDX: y от НИЗА экрана, как в PressEvent
            val tx = if (tapX >= 0) tapX else Gdx.graphics.width / 2
            val ty = if (tapY >= 0) tapY else Gdx.graphics.height / 2
            pressEvents.addLast(PressEvent(true, tx, ty))
            pressEvents.addLast(PressEvent(false, tx, ty))
            Gdx.app.log("Kubik", "стенд: тап на кадре $tapFrame, фаза ${state.phase}")
        }
        if (fxDebug && Gdx.graphics.frameId == 3L) {
            particles.burst(
                player.x.toFloat() + UNIT / 2f, player.y.toFloat() + player.h.toFloat() / 2f,
                count = 35, color = DEATH_COLOR,
            )
            shakeAmp = 20f
            Gdx.app.log("Kubik", "стенд: частицы для съёмки, живых ${particles.alive}")
        }
        pumpUiPresses()

        // физика шагает только в игре: в паузе и на финише мир стоит
        if (state.isRunning && dt > 0.0) stepGame(dt)

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()

        // Экранная координата = (мир - камера) + размер/2. Чтобы игрок стоял на 30% ширины
        // слева, камера должна быть НЕ левее игрока, а правее: cam = x + w/2 - 0.3w.
        // Тряска сдвигает камеру, а не мир: так она не влияет ни на физику, ни на попадание
        // пальцем по кнопке паузы. Затухание линейное — резкое обнуление читается как рывок.
        var shakeX = 0f
        var shakeY = 0f
        if (shakeAmp > 0f) {
            // Оригинал (`06-physics.js:708-709`, `07-render.js:182-184`): затухание
            // `shake *= 0.9` за кадр, обнуление ниже 0,2, смещение `(rand-0.5)*shake`
            // по каждой оси. Это сдвиг рендера, а не камеры в физике.
            shakeAmp *= SHAKE_DECAY
            if (shakeAmp < 0.2f) shakeAmp = 0f
            shakeX = (fxRnd() - 0.5f) * shakeAmp
            shakeY = (fxRnd() - 0.5f) * shakeAmp
        }

        camera.x = (player.x + w * 0.20).toFloat() + shakeX
        // земля стоит на 34% высоты; подъём игрока подтягивает камеру вверх,
        // иначе высокий прыжок уезжает за верхний край экрана
        camera.y = (h * 0.34f + player.y * 0.75).toFloat() + shakeY

        // игрок обязан попасть в кадр даже на переполненном уровне
        // Частицы и игрок дописываются после статичной сцены: статика уходит в видеопамять
        // одним куском и не переливается каждый кадр, а хвост обновляется.
        instances.truncate(staticCount)
        val fxCount = particles.emitTo(instances)
        var tail = staticCount + fxCount

        // Призрак лучшего забега. В оригинале он рисуется ДО героя
        // (`07-render/07-render.js:890-909`), поэтому кладётся первым: иначе
        // полупрозрачный силуэт лёг бы поверх игрока.
        val ghost = GhostDraw.at(ghostData, player.beat, GHOST_COLOR, GhostDraw.DEFAULT_ALPHA)
        if (ghost != null) tail = instances.putEssential(ghostBrick(ghost), tail)

        // Герой. Один квадрат 44×44 (как раньше) заменён деталями скина:
        // у cyber это две половины, глаза, магента-углы и ромб, у dragon — узоры,
        // у racer — жёлтый знак. Порядок деталей задан [SkinDraw], он же — порядок
        // вызовов в drawCube/drawShip оригинала.
        val heroMeta = Hero3DModels.forMode(player.mode)
        val heroMesh = if (heroMeta != null) ensureHero3D() else null
        val use3D = heroMesh != null && heroMeta != null

        val parts = SkinDraw.parts(skinKey, skinModeName(player.mode), 0f, paletteInts())
        if (use3D) {
            // Модель рисуется отдельным проходом ниже, после сцены: у неё свои
            // шейдер и буферы, и в инстансный поток она не помещается.
        } else if (parts.isEmpty()) {
            // Режимы без тела скина (ufo, robot, spider, wave, swing) рисуются
            // прежним квадратом: в оригинале у них свои ветки drawPlayer.
            tail = instances.putEssential(
                DemoScene.player(player.x.toFloat(), player.y.toFloat()),
                tail,
            )
        } else {
            if (Gdx.graphics.frameId == 39L) {
                Gdx.app.log("Kubik", "скин $skinKey/${player.mode}: " + parts.joinToString(" ") {
                    "${it.dx},${it.dy},${it.w}x${it.h}=${Integer.toHexString(it.color)}"
                })
            }
            val cx = player.x.toFloat()
            val cy = player.y.toFloat() + DemoScene.BRICK / 2f
            for (part in parts) {
                val color = rgbF(part.color)
                // Обводка (strokeRect в оригинале) — это рамка, а не заливка:
                // залей её как обычную деталь, и куб станет сплошным цветом контура.
                val rects = if (part.stroke) {
                    val t = SkinDraw.STROKE_WIDTH
                    listOf(
                        floatArrayOf(part.dx, part.dy, part.w, t),
                        floatArrayOf(part.dx, part.dy + part.h - t, part.w, t),
                        floatArrayOf(part.dx, part.dy + t, t, part.h - 2 * t),
                        floatArrayOf(part.dx + part.w - t, part.dy + t, t, part.h - 2 * t),
                    )
                } else {
                    listOf(floatArrayOf(part.dx, part.dy, part.w, part.h))
                }
                var full = false
                for (r in rects) {
                    if (!instances.add(
                            Brick(
                                x = cx + r[0],
                                y = cy + r[1],
                                w = r[2],
                                h = r[3],
                                z = -20f,
                                depthZ = 40f,
                                r = color[0], g = color[1], b = color[2], a = 1f,
                            )
                        )
                    ) {
                        full = true
                        break
                    }
                }
                if (full) break
            }
        }
        // staticCount остаётся ГРАНИЦЕЙ статики (сцена), а не числом всех инстансов:
        // рендер перезаливает в VBO только хвост после неё. Если положить сюда
        // instances.count, хвост перестанет обновляться и на экране останется шлейф
        // из копий героя с прошлых кадров — проверено снимком.
        renderer.draw(instances, camera, w, h, staticCount)

        // 3D-содержимое интерфейса: витрина в меню, карточки галереи. Рисуется
        // здесь же, до HUD, потому что HUD — это SpriteBatch и он должен лечь
        // поверх всего трёхмерного.
        drawDim(w, h)
        drawUi3D(w, h)

        // 3D-герой — поверх сцены, тем же кадром. Камера внутри повторяет
        // «слабую перспективу» сцены, поэтому герой стоит в мире, а не парит.
        if (use3D) {
            val meta = heroMeta!!
            heroMesh!!.draw(
                camX = camera.x,
                camY = camera.y,
                resW = w,
                resH = h,
                worldX = player.x.toFloat(),
                worldY = player.y.toFloat() + meta.liftY,
                size = meta.size,
                rotation = player.rotation.toFloat(),
            )
        }

        // Часы витрины: идут, только пока видно меню, — модель не «телепортируется»
        // в момент открытия, а начинает вращаться с начала.
        if (state.phase == GameState.Phase.MENU && !selectOpen && !creditsOpen && !galleryOpen) {
            showcaseTime += Gdx.graphics.deltaTime.toDouble()
        }

        frames++
        fpsTimer += Gdx.graphics.deltaTime
        if (fpsTimer >= 1f) {
            fps = frames
            frames = 0
            fpsTimer = 0f
        }

        // Слой интерфейса: меню, пауза, HUD, экран финиша. Вызывается ПОСЛЕ
        // отрисовки сцены и ДО снятия кадра — иначе на снимке не было бы надписей.
        drawHud(w, h)

        if (capturePath != null && Gdx.graphics.frameId >= captureFrame) {
            val pm = ScreenUtils.getFrameBufferPixmap(0, 0, Gdx.graphics.width, Gdx.graphics.height)
            try {
                // буфер GL читается снизу вверх, PNG пишется сверху вниз
                PixmapIO.writePNG(Gdx.files.absolute(capturePath), pm, Deflater.DEFAULT_COMPRESSION, true)
            } finally {
                pm.dispose()
            }
            Gdx.app.log(
                "Kubik",
                "кадр сохранён: $capturePath (инстансов ${renderer.lastInstanceCount}, " +
                    "x ${player.x.toInt()}, смертей $deaths, монет $coins) | " +
                    "экран ${Gdx.graphics.width}x${Gdx.graphics.height} " +
                    "буфер ${Gdx.graphics.backBufferWidth}x${Gdx.graphics.backBufferHeight} " +
                    "камера ${camera.x.toInt()},${camera.y.toInt()} " +
                    "игрок на экране ${(player.x - camera.x + w / 2).toInt()},${(player.y - camera.y + h / 2).toInt()} " +
                    "staticCount=$staticCount count=${instances.count} " + tailLog()
            )
            Gdx.app.exit()
        }
    }

    /**
     * Затемнение под экранами интерфейса.
     *
     * Рисуется в render(), ДО трёхмерного прохода: иначе плашка ложится поверх
     * моделей витрины и галереи, и они выглядят выцветшими. Без затемнения
     * заголовок лежит прямо на блоках уровня и читается через силу — у блоков
     * и букв близкая яркость.
     */
    private fun drawDim(w: Float, h: Float) {
        val dim = when {
            creditsOpen || galleryOpen -> 0.90f
            state.phase == GameState.Phase.PLAYING -> 0f
            state.phase == GameState.Phase.DEAD -> 0.45f
            else -> 0.62f
        }
        if (dim <= 0f) return
        batch.begin()
        batch.setColor(0.03f, 0.05f, 0.09f, dim)
        batch.draw(white, 0f, 0f, w, h)
        batch.setColor(Color.WHITE)
        batch.end()
    }

    /**
     * Трёхмерная часть интерфейса: витрина моделей в меню и превью в галерее.
     *
     * Ставим модель по центру нужного прямоугольника. Экранная точка (sx, sy)
     * получается из мировой как `(world - cam) + center`, поэтому камера,
     * при которой модель встанет в центр рамки: `cam = world - (frame - center)`.
     * При world = (0, 0) это просто `-(frame - center)`.
     */
    private fun drawUi3D(w: Float, h: Float) {
        if (creditsOpen) return
        if (galleryOpen) {
            // Сетка карточек: в каждой — своя модель, повёрнутая «в камеру».
            val cards = GalleryScreen.layout(w, h)
            if (cards.isEmpty()) return
            var first = true
            for (card in cards) {
                val meta = Hero3DModels.byKey(card.key) ?: continue
                val mesh = meshFor(meta) ?: continue
                val cx = card.rect.x + card.rect.width / 2f
                val cy = card.rect.y + card.rect.height / 2f
                val sz = card.rect.width * 0.62f
                mesh.draw(
                    camX = -(cx - w / 2f),
                    camY = -(cy - h / 2f),
                    resW = w,
                    resH = h,
                    worldX = 0f,
                    // draw() считает worldY НИЗОМ модели, а нам нужен её центр
                    // в центре карточки: поднимаем на половину высоты вниз.
                    worldY = -sz * mesh.height * 0.5f,
                    size = sz,
                    // Поворот 0: при запекании модели уже развёрнуты «лицом»
                    // к камере (у куба yaw 90°, у кролика и паука 180°).
                    rotation = 0f,
                    // буфер глубины чистим один раз: иначе каждая следующая карточка
                    // стирала бы уже нарисованные
                    clearDepth = first,
                )
                first = false
            }
            return
        }
        if (selectOpen) return
        if (state.phase != GameState.Phase.MENU) return
        if (!ModelShowcase.visible(w)) return
        val slot = ModelShowcase.current(showcaseTime) ?: return
        val meta = Hero3DModels.byKey(slot.key) ?: return
        val mesh = meshFor(meta) ?: return
        val frame = ModelShowcase.frameRect(w, h)
        val cx = frame.x + frame.width / 2f
        val cy = frame.y + frame.height / 2f
        val sz = ModelShowcase.modelSize(w, h)
        mesh.draw(
            camX = -(cx - w / 2f),
            camY = -(cy - h / 2f),
            resW = w,
            resH = h,
            worldX = 0f,
            worldY = -sz * mesh.height * 0.5f,
            size = sz,
            rotation = ModelShowcase.spin(showcaseTime).toFloat(),
        )
    }

    /**
     * Последний инстанс для строки снимка.
     *
     * Пустой буфер — не ошибка, а обычное дело на первых кадрах (статика ещё не
     * загружена, героя нет). Раньше лог лез в `data[-10]` и падал ровно тогда,
     * когда смотреть на него полезнее всего.
     */
    private fun tailLog(): String {
        if (instances.count <= 0) return "хвост=пусто"
        val o = (instances.count - 1) * 10
        return "хвост=[${instances.data[o]}, ${instances.data[o + 1]}, " +
            "w=${instances.data[o + 3]}, r=${instances.data[o + 6]}]"
    }

    /**
     * Разобрать нажатия, пришедшие вне забега, — кнопки меню, паузы и финиша.
     *
     * Раньше это делалось в [stepGame], а он в меню не вызывается: очередь
     * нажатий росла и не читалась, кнопка «НАЧАТЬ» молчала. UI-события не должны
     * жить внутри игрового шага — у них разное условие работы.
     */
    private fun pumpUiPresses() {
        if (state.isRunning) return
        while (pressEvents.isNotEmpty()) {
            val press = pressEvents.removeFirst()
            if (!press.down) continue
            onUiPress(press.x, press.y)
            // Остаток (отпускание пальца) выбрасываем: иначе тап, начавший забег,
            // в том же кадре прилетел бы в физику как прыжок.
            pressEvents.clear()
            return
        }
    }

    /** Игровой шаг: тач → импульс → физика → столкновения → сбор. */
    private fun stepGame(dt: Double) {
        // Время забега = часы музыки. Раньше здесь было `gameTime += dt`, и время
        // копилось по кадрам: к концу минуты оно расходилось со звуком.
        gameTime = clock.elapsed

        // Автопрыжок для съёмки кадров без пальца
        if (autoJump && (Gdx.graphics.frameId / 18) % 2 == 0L) pressEvents.addLast(PressEvent(!holding, -1, -1))

        // Разбираем ВСЕ нажатия, накопившиеся с прошлого кадра: пара down+up,
        // пришедшая между кадрами, должна дать прыжок, а не пропасть.
        while (pressEvents.isNotEmpty()) {
            val ev = pressEvents.removeFirst()
            val press = ev.down
            if (!state.isRunning) {
                // вне забега нажатие — это кнопка интерфейса, а не прыжок
                if (press) onUiPress(ev.x, ev.y)
                continue
            }
            // Орбы: в оригинале `if (type === 'down' && tryActivateOrb()) return;` —
            // сработавший орб СЪЕДАЕТ нажатие, обычного прыжка не будет.
            if (press) {
                val orb = Orbs.tryActivate(player, world, collected, speedMul, ceiling = CEILING)
                if (orb.hit) {
                    // Оригинал: tryActivateOrb вернул true → onAction выходит сразу.
                    // Ни частиц, ни снятия подсказки, ни holding — только звук и поворот
                    // (их делает сама активация).
                    player = orb.player
                    speedMul = orb.speedMul
                    collected += orb.orbUid
                    sfx.play("jump")
                    continue
                }
            }
            player = PhysicsCore.action(player, press = press, time = gameTime, ceiling = CEILING)
            if (press) {
                sfx.play("jump")
                // прыгнул — подсказка больше не нужна (в оригинале `05-input.js:60`)
                tutorial.onJump()
            }
            holding = press
        }

        particles.update(dt.toFloat())

        // Замедление от реликвии `sign` — преамбула `updatePlayerPhysics`
        // (06-physics.js:133-135): пока slowUntil не истёк, гравитация умножается
        // на 0.4, а заряд тратится один раз, с вспышкой в полосе баффов.
        val slowActive = slowUntil != 0.0 && gameTime < slowUntil
        if (slowActive && slowCharged) {
            // `useBuff('sign')` из 02-dom-state.js:265-271: тратим один заряд и мигаем карточкой
            if (buffs.has("sign")) {
                buffs = buffs.copy(sign = buffs.sign - 1)
                BuffBar.onSpent(buffFlashes, "sign", gameTime)
            }
            slowCharged = false
        }
        player = player.copy(slowActive = slowActive)

        player = PhysicsCore.step(player, hold = holding, dt = dt, ceiling = CEILING)

        // Склон под игроком — как в оригинале: сразу после шага физики, до столкновений
        player = Collision.slopeSupport(player, collidingWorld(), dt)

        // В оригинале prevBottom = py - vy*dt считается уже ПОСЛЕ шага, по новым py и vy.
        // Считать «до шага» почти то же самое, но на больших скоростях даёт другой результат.
        val prevY = player.y - player.vy * dt

        when (val c = Collision.check(player, collidingWorld(), prevY, dt, beat = player.beat, ignored = removed)) {
            is Contact.Death -> {
                // Баффы разбирает отдельное правило (BuffRules): ядро поглощает смерть,
                // ячейка сохраняет попытку, неуязвимость вообще отменяет удар.
                val hit = BuffRules.onDeadlyHit(
                    now = gameTime,
                    invulnUntil = invulnUntil,
                    buffs = buffs,
                    gravityDir = player.gravityDir.toInt(),
                    jumpImpulse = PhysicsConfig.JUMP_IMPULSE,
                )
                // какой заряд потратился — тот и мигает: это и есть сигнал «сработало»
                if (hit.buffs.core < buffs.core) BuffBar.onSpent(buffFlashes, "core", gameTime)
                if (hit.buffs.cell < buffs.cell) BuffBar.onSpent(buffFlashes, "cell", gameTime)
                buffs = hit.buffs
                invulnUntil = hit.invulnUntil
                when (hit.hit) {
                    BuffRules.Hit.IGNORED -> return    // удар не считается, живём дальше
                    BuffRules.Hit.ABSORBED -> {
                        // ядро: подброс вверх и короткая неуязвимость, забег продолжается
                        player = player.copy(vy = hit.jumpVy ?: player.vy)
                        sfx.play(hit.sound ?: "mode")
                        return
                    }
                    BuffRules.Hit.DIED -> {
                        deaths++
                        sfx.play("death")
                        // Взрыв на месте смерти: 35 частиц красным — число и цвет из оригинала
                        // (`06-physics.js:562`). Без него смерть читалась только по затемнению.
                        particles.burst(
                            player.x.toFloat() + UNIT / 2f, player.y.toFloat() + player.h.toFloat() / 2f,
                            count = 35, color = DEATH_COLOR,
                        )
                        // Максимум тряски в оригинале ровно 20 (`06-physics.js:563`)
                        shakeAmp = 20f
                        tutorial.onDeath(player.x)
                        // ячейка сохранила попытку — передаём это в счётчик
                        state.die(stateClock, savedByCell = hit.savedByCell)
                        // лучший процент пишем ДО respawn(): после него player.x уже 0
                        saveProgress(done = false)
                        respawn()
                        return
                    }
                }
            }
            is Contact.Landed -> {
                player = player.copy(y = c.top, vy = 0.0, grounded = true)
            }
            is Contact.CeilingBlock -> {
                player = player.copy(y = c.newY, vy = 0.0)
            }
            is Contact.Stomp -> {
                removed += c.obj.uid          // враг снят: больше не мешает и не убивает
                player = player.copy(vy = JUMP_IMPULSE_STOMP)
            }
            Contact.None -> Unit
        }

        // Порталы: в оригинале checkPortals() идёт после шага физики и до столкновений.
        // Позиция «до шага» = текущая минус пройденный путь, как `prevX` в 06-physics:596.
        val prevX = player.x - PhysicsConfig.SPEED * speedMul * dt
        val portalHit = Portals.check(player, prevX, world, speedMul, gameTime)
        if (portalHit.fired.isNotEmpty()) {
            player = portalHit.player
            speedMul = portalHit.speedMul
            if (portalHit.modeChanged) sfx.play("mode")
        }

        // Триггеры: в оригинале `checkTriggers(prevX)` вызывается ИЗ `checkPortals`
        // (06-physics.js:623), то есть между порталами и гравитационными зонами.
        // Порталы и зоны уже отработали сами, поэтому здесь skipPortals/skipGravity:
        // иначе они применились бы дважды за кадр.
        val trgEvents = Triggers.Events()
        val trg = Triggers.check(
            player = player,
            prevX = prevX,
            world = world,
            speedMul = speedMul,
            screenShake = shakeAmp.toDouble(),
            cameraX = camera.x.toDouble(),
            cameraY = camera.y.toDouble(),
            events = trgEvents,
            initialVisible = visibleState,
            dt = dt,
            skipPortals = true,
            skipGravity = true,
        )
        player = trg.player
        world = trg.world
        speedMul = trg.speedMul
        // visible: объект без `visible` toggle делает НЕВИДИМЫМ (undefined → false),
        // поэтому в карту попадает именно значение из Result, а не догадка.
        visibleState = trg.visible
        // Видимость поменялась — пересобрать статику, иначе скрытый блок останется
        // на экране, а показанный не появится. Пересбор дорогой (тысячи инстансов),
        // поэтому только по факту изменения, а не каждый кадр.
        if (visibleState != builtWithVisible) buildStaticScene()

        if (trg.newlyFired.isNotEmpty()) {
            // Статус-строка оригинала (`showStatus`); звуков у триггеров нет,
            // поэтому sfx из событий здесь не проигрываем.
            trgEvents.sfx.forEach { sfx.play(it) }
        }

        // Гравитационные зоны: в оригинале updateGravityZones(dt) идёт сразу после
        // checkPortals и ПЕРЕД физикой (06-physics.js:670-691). Портал в этом кадре
        // отменяет зону целиком — `portalThisFrame` выставляют только порталы.
        val zone = GravityZones.update(
            player = player,
            world = world,
            portalThisFrame = portalHit.fired.isNotEmpty(),
            dt = dt,
            // в оригинале gy = window.innerHeight - groundHeight; в порте пол на y=0,
            // потолок — CEILING, поэтому «высота экрана» = CEILING + GROUND_HEIGHT
            playHeight = CEILING + PhysicsConfig.GROUND_HEIGHT,
        )
        player = zone.player

        // Пэды и кольца: в оригинале checkPads живёт внутри физики, checkRings — после
        // столкновений. Держим тот же порядок, иначе механики срабатывают не в тот кадр.
        val pads = PadsRings.checkPads(player, world, viewportHeight = CEILING, speedMul = speedMul)
        if (pads.changed.isNotEmpty()) sfx.play("jump")   // в оригинале пэд тоже зовёт music.sfx('jump')
        player = pads.player
        world = pads.objects
        speedMul = pads.speedMul

        val rings = PadsRings.checkRings(player, world, now = gameTime)
        if (rings.changed.isNotEmpty()) sfx.play("relic")  // в оригинале телепорт зовёт music.sfx('relic')
        player = rings.player
        world = rings.world

        // Сбор предметов — дословный порт ветки `coin || relic` из `06-physics.js:442-470`.
        //
        // Было раздвоение путей: правила relicCombo/индекса реликвии/sign→slow жили
        // в `ChipCoyote.checkCollisions`, а игра собирала предметы через
        // `Collision.pickups` и теряла их. Тесты были зелёные, механика — нет.
        for (p in Collision.pickups(player, collidingWorld(), collected, removed)) {
            collected += p.uid
            when (p.type) {
                "coin", "relic" -> {
                    coins++
                    // реликвийный счётчик растёт от любой находки, включая монету
                    relicCombo++
                    // `music.pulseLayer('lead', 4)` — слой музыки, пока не подключён
                    val idx = relicIndex(p.id, relicCombo)
                    val info = BuffBar.RELICS[idx]
                    if (p.type == "relic") {
                        buffs = buffs.grant(info.key)
                        // СТРАННОСТЬ ОРИГИНАЛА: `sign` ещё и замедляет игру на 2 с
                        if (info.key == "sign") {
                            slowUntil = gameTime + 2.0
                            slowCharged = true
                        }
                    }
                    val cx = player.x.toFloat() + UNIT / 2f
                    val cy = player.y.toFloat() + player.h.toFloat() / 2f
                    sfx.play("relic")
                    // `explode(..., info.color, 14 + relicCombo * 2)` — размер зависит от комбо
                    particles.burst(cx, cy, count = 14 + relicCombo * 2, color = rgbF(info.color))
                    shakeAmp = maxOf(shakeAmp, (3.0 + minOf(6.0, relicCombo.toDouble())).toFloat())
                    if (p.type == "coin") {
                        // D2: монета красится цветом артефакта и играет своё арпеджио
                        sfx.play("artifact")
                        particles.burst(cx, cy, count = 12, color = artifactColor(p))
                    }
                }
                "secret" -> {
                    // `06-physics.js:474-482`: секрет не даёт монеты, но даёт комбо,
                    // звук реликвии, взрыв и обновление HUD «собрано/всего».
                    val sec = secrets.collect(p.uid, player.beat)
                    if (sec.isNew) {
                        relicCombo = sec.relicCombo
                        sec.sfx?.let { sfx.play(it) }
                        val cx = player.x.toFloat() + UNIT / 2f
                        val cy = player.y.toFloat() + player.h.toFloat() / 2f
                        val col = sec.effectColor?.let { hexF(it) } ?: rgbF(0xfbbf24)
                        particles.burst(cx, cy, count = sec.particleCount, color = col)
                        shakeAmp = maxOf(shakeAmp, sec.shake.toFloat())
                    }
                }
                else -> Unit
            }
        }

        if (player.x > bestX) bestX = player.x

        // Запись призрака: в оригинале `recordGhost(dt)` идёт после физики и пишет
        // кадр не чаще раза в 0,25 бита (`02-dom-state.js:325-333`). Условие `alive`
        // повторяет `!dead` из эталона: мёртвый кадр не сохраняется.
        Ghost.record(
            ghostRun,
            beat = player.beat,
            y = player.y,
            mode = player.mode,
            isRunning = state.isRunning,
            alive = state.phase != GameState.Phase.DEAD,
        )
        // Относительный финиш, как в оригинале: за концом трассы игрок бежит ещё
        // FINISH_RUNOUT = 2 бита (400 px), и только потом появляется экран финиша.
        // Резкий обрыв на последнем блоке выглядел как баг.
        val trackEnd = LevelScene.trackEnd(world, 12800f)
        if (player.x >= trackEnd && !finishPending) {
            finishPending = true
            sfx.play("mode")
        }
        if (finishPending && player.x >= trackEnd + FINISH_RUNOUT) {
            passed = true
            finishPending = false
            state.finish()
            // финиш = запись забега в призрака (оригинал: saveGhost() в finishRun())
            saveGhost()
            // уровень пройден: done=true и 100 % — открывает следующий
            saveProgress(done = true)
        }
    }

    private fun respawn() {
        // Респавн — всегда кубом и на нормальной скорости: портал мог оставить
        // игрока в режиме корабля, и новый забег начинался бы в воздухе.
        player = PlayerState(mode = PlayerMode.CUBE)
        speedMul = 1.0
        gameTime = 0.0
        // часы и трек начинаются заново вместе: в оригинале die() зовёт music.stop(),
        // а startRun(0) переустанавливает currentEighth из бита
        clock.reset()
        holding = false
        pressEvents.clear()
        // Музыка начинается заново: в оригинале `die()` делает `music.stop()`,
        // а `startRun(0)` переустанавливает `currentEighth` из бита. Оставить трек
        // играть непрерывно значило бы начать забег с середины лупа — не та музыка.
        if (::music.isInitialized) music.restart()
        // Всё, что относится к забегу, а не к уровню. Без этого после смерти
        // монета не появлялась снова, сбитый враг оставался снятым,
        // а «LEVEL PASSED» висел на экране до перезапуска приложения.
        // Баффы сгорают при обычном респавне: в оригинале resetPlayer() создаёт
        // новый инвентарь (newBuffs). Обучение НЕ сбрасываем — счётчик смертей живёт
        // до нового забега, иначе подсказка появлялась бы заново после каждой смерти.
        buffs = ChipCoyote.Buffs()
        invulnUntil = 0.0
        collected.clear()
        removed.clear()
        coins = 0
        // relicCombo и замедление от sign — часть забега, а не уровня:
        // в оригинале их обнуляет resetPlayer() при рестарте и respawn.
        relicCombo = 0
        slowUntil = 0.0
        slowCharged = false
        bestX = 0.0
        passed = false
        finishPending = false
        speedMul = 1.0
        // Пэды и кольца живут в world: после забега их _used и кулдауны должны
        // вернуться к исходным, иначе следующий забег легче предыдущего.
        world = initialWorld
    }

    /**
     * Какой бафф даёт реликвия.
     *
     * В оригинале индекс считается от `id` объекта: `rIdx = id - 1`, затем
     * `RELICS[((rIdx % 6) + 6) % 6]`. Модуль нужен и для отрицательных, и для
     * больших номеров — эталон проверяет `id = 9` → core.
     */
    /**
     * `rIdx = (obj.id == null ? relicCombo - 1 : obj.id - 1)`, затем по модулю 6
     * (`06-physics.js:449`, `02-dom-state.js:257`).
     *
     * Ключевое: во всех четырёх уровнях реликвия создаётся БЕЗ `id`, поэтому номер
     * берётся из счётчика находок. Раньше здесь подставлялась единица — и каждая
     * реликвия давала `chip`, а key/core/cell/sign/clover не выпадали никогда.
     */
    private fun relicIndex(id: Any?, combo: Int): Int {
        val n = when (val v = id) {
            null -> combo.toDouble() - 1.0
            is Number -> v.toDouble() - 1.0
            is String -> (v.toDoubleOrNull() ?: 1.0) - 1.0
            else -> combo.toDouble() - 1.0
        }
        val size = BuffBar.RELICS.size
        return ((n.toInt() % size) + size) % size
    }

    /** `objectArtifact(obj)` + `artifactInfo(id)` из `03-fx.js:250-256`. */
    private fun artifactColor(obj: WorldObject): FloatArray {
        val artId = when (val v = obj.artId) {
            is Number -> v.toInt()
            else -> null
        }
        val id = when (val v = obj.id) {
            is Number -> v.toInt()
            else -> 1
        }
        val n = if (artId != null && artId != 0) artId else ((id - 1) % ARTIFACT_COLORS.size) + 1
        val i = (((n - 1) % ARTIFACT_COLORS.size) + ARTIFACT_COLORS.size) % ARTIFACT_COLORS.size
        return ARTIFACT_COLORS[i]
    }

    /** 0xRRGGBB из палитры реликвий в float-массив для частиц. */
    /** `"#rrggbb"` из оригиналов → нормализованный цвет для частиц. */
    private fun hexF(hex: String): FloatArray {
        val v = hex.removePrefix("#").toIntOrNull(16) ?: 0xfbbf24
        return rgbF(v)
    }

    /**
     * Имя режима для [SkinDraw]: там регистр не важен, но набор строгий.
     *
     * В оригинале тело скина рисуют только ветки cube/ship/ball (`drawPlayer`
     * проверяет `player.mode`), остальные режимы рисуются по-своему — им
     * возвращается пустая строка, и герой падает на прежний квадрат.
     */
    private fun skinModeName(mode: PlayerMode): String = when (mode) {
        PlayerMode.CUBE -> "cube"
        PlayerMode.SHIP -> "ship"
        PlayerMode.BALL -> "ball"
        else -> ""
    }

    /** Палитра локации в виде `Int`-цветов. [SkinDraw] её принимает, но пока не красит. */
    private fun paletteInts(): IntArray = IntArray(0)

    /** Один инстанс призрака → кирпич буфера. Цвет из `0xRRGGBB`, альфа — из записи. */
    private fun ghostBrick(g: GhostDraw.GhostInstance): Brick {
        val c = rgbF(g.color)
        return Brick(
            x = g.x, y = g.y, w = g.w, h = g.h,
            z = -30f, depthZ = 40f,
            r = c[0], g = c[1], b = c[2], a = g.alpha,
        )
    }

    private fun rgbF(c: Int): FloatArray = floatArrayOf(
        ((c shr 16) and 0xFF) / 255f,
        ((c shr 8) and 0xFF) / 255f,
        (c and 0xFF) / 255f,
    )

    /**
     * Попало ли нажатие в кнопку паузы. Координаты libGDX: `screenY` считается
     * от ВЕРХНЕГО края, поэтому кнопка в правом верхнем углу — это малые `screenY`.
     */
    private fun inPauseZone(screenX: Int, screenY: Int): Boolean {
        val w = Gdx.graphics.width
        val s = PAUSE_ZONE
        return screenX >= w - s - 16 && screenY <= s + 16
    }

    /**
     * Нажатие вне забега: экран выбора уровня, кнопки меню, паузы и финиша.
     * Тап и пробел равнозначны; у пробела координаты (-1,-1) — он жмёт «главную» кнопку.
     */
    private fun onUiPress(x: Int, y: Int) {
        val wNow = Gdx.graphics.width.toFloat()
        val hNow = Gdx.graphics.height.toFloat()
        if (creditsOpen) {
            // Пробел и тап по кнопке — назад. Тап мимо кнопки экран не закрывает:
            // иначе лицензию, которую читают, закрывает случайное касание.
            if (x < 0 || CreditsScreen.isCloseTap(wNow, hNow, x.toFloat(), y.toFloat())) {
                creditsOpen = false
            }
            return
        }
        if (galleryOpen) {
            if (x < 0 || GalleryScreen.closeRect(wNow, hNow).contains(x.toFloat(), y.toFloat(), 16f)) {
                galleryOpen = false
                return
            }
            val key = GalleryScreen.tap(wNow, hNow, x.toFloat(), y.toFloat())
            if (key != null) {
                GalleryScreen.select(key)
                Gdx.app.log("Kubik", "галерея: выбрана модель $key")
            }
            return
        }
        if (selectOpen) {
            selectTap(x, y)
            return
        }
        if (state.phase == GameState.Phase.FINISH) {
            finishTap(x, y)
            return
        }
        when (state.phase) {
            GameState.Phase.MENU -> {
                // кнопки лицензий и галереи проверяются первыми: они внизу,
                // и промах по ним не должен запускать забег
                if (inside(menuCreditsRect, x, y)) {
                    creditsOpen = true
                    return
                }
                if (inside(menuGalleryRect, x, y)) {
                    galleryOpen = true
                    return
                }
                // кнопка «УРОВНИ» левее и выше кнопки «НАЧАТЬ» — проверяем её первой,
                // иначе тап по ней начинал бы забег
                if (inside(menuLevelsRect, x, y)) {
                    selectOpen = true
                    return
                }
                // забег начинается с начала трека: игровое время и музыка стартуют вместе
                music.restart()
                Gdx.app.log("Kubik", "меню: старт забега (тап/кнопка)")
                clock.reset()
                // новый забег: обучение с нуля, инвентарь пуст, неуязвимости нет
                tutorial.resetOnNewRun()
                buffs = ChipCoyote.Buffs()
                buffFlashes.clear()
                invulnUntil = 0.0
                state.start(stateClock)
            }
            GameState.Phase.PAUSED -> state.togglePause(stateClock)
            GameState.Phase.FINISH -> {
                // тап по финишу = «Заново» (finishRestart), «Дальше» пока нет — уровень один
                state.finishRestart(stateClock)
                respawn()
            }
            // мёртвому тап не помогает: ждём отложенный респавн
            GameState.Phase.DEAD, GameState.Phase.PLAYING -> Unit
        }
    }

    /**
     * Тап по экрану выбора уровня. Карточка — не текст, а прямоугольник:
     * палец на телефоне промахивается мимо строки, если ловить только буквы.
     */
    private fun selectTap(x: Int, y: Int) {
        if (x < 0) {   // пробел: открываем первый доступный уровень
            val idx = LevelSet.LEVELS.indices.firstOrNull { progress.isUnlocked(it) } ?: 0
            openLevel(idx)
            return
        }
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        lastTapInfo = "тап x=$x y=$y при экране ${w.toInt()}x${h.toInt()}"
        for (i in LevelSet.LEVELS.indices) {
            val r = cardRect(i, w, h)
            // поле допуска 8 px по краям: палец бьёт не в пиксель
            if (x >= r[0] - 8 && x <= r[0] + r[2] + 8 && y >= r[1] - 8 && y <= r[1] + r[3] + 8) {
                lastTapInfo += " -> карточка $i"
                Gdx.app.log("Kubik", "$lastTapInfo")
                if (progress.isUnlocked(i)) openLevel(i)
                else Gdx.app.log("Kubik", "уровень ${LevelSet.LEVELS[i].id} закрыт: сначала пройди предыдущий")
                return
            }
        }
        lastTapInfo += " -> мимо, открываю первый"
        Gdx.app.log("Kubik", "$lastTapInfo")
        openLevel(LevelSet.LEVELS.indices.firstOrNull { progress.isUnlocked(it) } ?: 0)
    }

    /** Загрузить уровень с экрана выбора и перейти к меню уровня. */
    private fun openLevel(index: Int) {
        loadLevel(index)
        selectOpen = false
        music.restart()
        clock.reset()
        Gdx.app.log("Kubik", "выбран уровень ${LevelSet.LEVELS[index].id}")
    }

    /**
     * Тап по экрану финиша. В оригинале две кнопки — «Заново» и «Дальше»
     * (`finishRestart` / `finishNextLevel`). Пробел и промах считаются «Заново»:
     * так экран не превращается в ловушку, из которой нет выхода одним касанием.
     */
    private fun finishTap(x: Int, y: Int) {
        val next = LevelSet.hasNext(levelIndex)
        if (next && inside(finishNextRect, x, y)) {
            state.finishNext(stateClock, hasNextLevel = true)
            openLevel(levelIndex + 1)
            return
        }
        if (!inside(finishRestartRect, x, y) && x >= 0 && next) return
        // «Заново»
        state.finishRestart(stateClock)
        respawn()
    }

    private fun inside(r: FloatArray, x: Int, y: Int): Boolean =
        r.size == 4 && x >= r[0] && x <= r[0] + r[2] && y >= r[1] && y <= r[1] + r[3]

    private fun drawHud(w: Float, h: Float) {
        val calls = renderer.drawCalls + 1   // +1: SpriteBatch с текстом
        batch.begin()

        // Затемнение уже нарисовано в render() — ДО трёхмерного прохода.
        // Здесь его рисовать нельзя: полупрозрачная плашка легла бы поверх
        // моделей витрины и галереи, и они выглядели бы выцветшими.

        if (selectOpen) {
            screenSelect(w, h)
            batch.end()
            return
        }
        if (creditsOpen) {
            screenCredits(w, h)
            batch.end()
            return
        }
        if (galleryOpen) {
            screenGallery(w, h)
            batch.end()
            return
        }

        when (state.phase) {
            GameState.Phase.MENU -> screenMenu(w, h)
            GameState.Phase.PAUSED -> screenCenter(w, h, "ПАУЗА", "Тап — продолжить", h * 0.58f, h * 0.46f)
            GameState.Phase.DEAD -> screenCenter(w, h, "", "Ещё попытка…", h * 0.55f, h * 0.55f)
            GameState.Phase.FINISH -> {
                // Каждая строка на своём месте: заголовок, звёзды, счётчик, подсказка.
                // Раньше звёзды и счётчик считались от тех же процентов высоты, что и
                // подсказка, и налезали друг на друга.
                centered(bigFont, "УРОВЕНЬ ПРОЙДЕН", w, h * 0.70f)
                centered(midFont, state.starsText(), w, h * 0.59f)
                centered(font, "попыток: ${state.attempts}", w, h * 0.52f)
                drawFinishButtons(w, h)
            }
            GameState.Phase.PLAYING -> {
                pauseButton(w, h)
                drawGameHud(w, h)
                // Подсказка новичку: внизу, чтобы не мешать смотреть на уровень
                tutorial.hint?.let { centered(midFont, it, w, h * 0.16f) }
                buffBar(w)
                // отладочная строка: на телефоне она не нужна, включается свойством
                if (showDebug) {
                    font.draw(batch, "fps $fps | draws $calls | inst ${renderer.lastInstanceCount}", 20f, h - 20f)
                    font.draw(batch, "x ${player.x.toInt()} | y ${player.y.toInt()} | beat ${player.beat.toInt()}", 20f, h - 44f)
                    font.draw(batch, "попытки ${state.attempts} | монет $coins", 20f, h - 68f)
                }
            }
        }
        if (!renderer.isReady) {
            font.draw(batch, "RENDER FAILED: ${renderer.initError}", 20f, h - 20f)
        }
        batch.end()
    }

    /**
     * Внутриигровой HUD: прогресс, попытки, реликвии, комбо, секреты.
     *
     * До этого в забеге не было видно ни одной цифры — только в отладочной строке
     * и на экране финиша. В оригинале `body.html:62-64` держит их на экране всегда.
     * Раскладку считает `ui/Hud.kt` (там же и тесты), здесь только рисование.
     */
    private fun drawGameHud(w: Float, h: Float) {
        val hud = Score.Hud(
            relic = relicCombo.toString(),
            coins = coins.toString(),
            secrets = secrets.text(),
        )
        val levelLength = currentBeats() * PIXELS_PER_BEAT
        val percent = player.x / levelLength * 100.0
        for (item in Hud.layout(w, h, hud, state.attempts, percent)) {
            // тень на пиксель вниз: цифры читаются и на светлом небе, и на тёмном фоне
            val color = font.color
            font.color = com.badlogic.gdx.graphics.Color(0f, 0f, 0f, 0.55f)
            font.draw(batch, item.text, item.x, item.y - 2f)
            font.color = color
            font.draw(batch, item.text, item.x, item.y)
        }
    }

    /**
     * Полоса баффов — карточки в правом нижнем углу.
     *
     * Правый нижний угол взят сознательно: слева внизу игрок смотрит на уровень
     * (персонаж идёт вправо и впереди него пусто), а большой палец на телефоне
     * держится как раз внизу справа — карточки не перекрываются рукой, только
     * если они выше пальца, поэтому поднимаем их на 120 px от края.
     */
    private fun buffBar(w: Float) {
        val cards = BuffBar.cards(buffs, buffFlashes, gameTime)
        if (cards.isEmpty()) return
        val size = 62f
        val gap = 10f
        var x = w - 16f - size
        val y = 120f
        for (c in cards) {
            val tint = rgb(c.color)
            // Вспышка: карточка светится — обводка шире и ярче. Без неё трата заряда
            // проходила незаметно, а это важный момент (ядро спасло жизнь).
            val border = if (c.flash) 4f else 2f
            val alpha = if (c.flash) 0.95f else 0.55f
            batch.setColor(tint.r, tint.g, tint.b, alpha)
            batch.draw(white, x, y, size, size)
            // тёмная подложка внутри, чтобы символ читался на любом цвете
            batch.setColor(0.05f, 0.07f, 0.10f, 0.88f)
            batch.draw(white, x + border, y + border, size - border * 2, size - border * 2)
            batch.setColor(Color.WHITE)
            // Символ реликвии — крупно, по центру карточки
            centerIn(midFont, c.symbol, x, size, y + size * 0.60f, tint)
            // Количество — в правом нижнем углу карточки
            // Количество — в правом нижнем углу карточки. Отступ 10 px: при 8 цифра
            // липла к рамке и на телефоне читалась как часть обводки.
            val count = "×${c.count}"
            val layout = GlyphLayout(font, count)
            centerIn(font, count, x + size - layout.width - 14f, layout.width + 10f, y + 16f, Color(0.92f, 0.95f, 0.99f, 1f))
            x -= size + gap
        }
    }

    /** Цвет из 0xRRGGBB в Color libGDX. */
    private fun rgb(v: Int): Color = Color(
        ((v shr 16) and 0xFF) / 255f,
        ((v shr 8) and 0xFF) / 255f,
        (v and 0xFF) / 255f,
        1f,
    )

    /**
     * Экран выбора уровня — порт `renderLevelSelect()` (`12-levels.js:258-300`).
     *
     * Четыре карточки в столбик: имя, подзаголовок со сложностью, лучший результат
     * и звёзды прохождения. Заблокированная карточка затемнена и подписана «закрыт»,
     * тап по ней ничего не делает — как в оригинале, где показывается статус
     * «Сначала пройди ЛЕС».
     */
    private fun screenSelect(w: Float, h: Float) {
        centered(bigFont, "УРОВНИ", w, h * 0.91f)
        val done = progress.doneCount()
        centered(font, "пройдено $done из ${LevelSet.LEVELS.size}", w, h * 0.84f)

        for ((i, meta) in LevelSet.LEVELS.withIndex()) {
            val r = cardRect(i, w, h)
            val x = r[0]; val y = r[1]; val cw = r[2]; val ch = r[3]
            val p = progress.of(i)
            val open = progress.isUnlocked(i)
            // фон карточки: открытая — своя, закрытая — тёмная и приглушённая
            if (open) batch.setColor(0.11f, 0.15f, 0.22f, 0.92f)
            else batch.setColor(0.07f, 0.08f, 0.11f, 0.85f)
            batch.draw(white, x, y, cw, ch)
            // полоска слева цветом локации — чтобы карточки различались, а не сливались
            batch.setColor(if (open) Color(1f, 0.69f, 0.18f, 0.95f) else Color(0.30f, 0.34f, 0.42f, 0.8f))
            batch.draw(white, x, y, 6f, ch)
            batch.setColor(Color.WHITE)

            val nameColor = if (open) Color(0.96f, 0.97f, 1f, 1f) else Color(0.45f, 0.48f, 0.55f, 1f)
            midFont.draw(batch, "${i + 1}. ${meta.name}", x + 20f, y + ch - 22f)
            font.draw(batch, avatarLine(meta, p, open), x + 20f, y + 24f)

            // справа: сложность и звёзды, если пройден
            val diff = midFont
            val dl = GlyphLayout(diff, meta.diff)
            diff.draw(batch, dl, x + cw - dl.width - 18f, y + ch - 22f)
            if (p.done) {
                val stars = "★".repeat(maxStars(p.attempts)) + "☆".repeat(5 - maxStars(p.attempts))
                val sl = GlyphLayout(font, stars)
                font.draw(batch, sl, x + cw - sl.width - 18f, y + 24f)
            }

        }
        centered(font, "Тап по карточке — играть", w, h * 0.12f)
        // Диагностика внизу: при жалобе «не нажимается» человек фотографирует экран,
        // и сразу видно, дошло ли касание и куда оно попало.
        font.draw(batch, lastTapInfo, 16f, 26f)
    }

    /**
     * Строка под названием карточки. Сложность здесь НЕ повторяется:
     * она стоит справа, и в первой версии «Легко» печаталось дважды в одной строке.
     */
    private fun avatarLine(meta: LevelMeta, p: LevelProgress, open: Boolean): String = when {
        !open -> "закрыт · сначала пройди предыдущий"
        p.done -> "пройден · лучший ${p.best}% · попыток ${p.attempts}"
        p.best > 0 -> "доходил до ${p.best}% · попыток ${p.attempts}"
        else -> "${meta.beats} бит · ${meta.seconds.toInt()} с"
    }

    /** Звёзды по попыткам — та же формула, что в [GameState.stars]. */
    private fun maxStars(attempts: Int): Int = maxOf(1, 5 - maxOf(0, attempts - 1))

    /** Кнопки экрана финиша: «Заново» и «Дальше» (если следующий уровень есть). */
    private fun drawFinishButtons(w: Float, h: Float) {
        val hasNext = LevelSet.hasNext(levelIndex)
        val bw = minOf(w * 0.36f, 260f)
        val bh = 64f
        val by = h * 0.24f
        val gap = 24f
        if (hasNext) {
            val left = (w - (bw * 2 + gap)) / 2f
            finishRestartRect = floatArrayOf(left, by, bw, bh)
            finishNextRect = floatArrayOf(left + bw + gap, by, bw, bh)
            batch.setColor(0.16f, 0.20f, 0.28f, 0.95f)
            batch.draw(white, finishRestartRect[0], by, bw, bh)
            batch.setColor(1f, 0.69f, 0.18f, 0.95f)
            batch.draw(white, finishNextRect[0], by, bw, bh)
            batch.setColor(Color.WHITE)
            centerIn(midFont, "ЗАНОВО", finishRestartRect[0], bw, by + bh * 0.64f, Color(0.86f, 0.90f, 0.96f, 1f))
            centerIn(midFont, "ДАЛЬШЕ", finishNextRect[0], bw, by + bh * 0.64f, Color(0.09f, 0.07f, 0.04f, 1f))
        } else {
            val left = (w - bw) / 2f
            finishRestartRect = floatArrayOf(left, by, bw, bh)
            finishNextRect = FloatArray(4)
            batch.setColor(1f, 0.69f, 0.18f, 0.95f)
            batch.draw(white, left, by, bw, bh)
            batch.setColor(Color.WHITE)
            centerIn(midFont, "ЗАНОВО", left, bw, by + bh * 0.64f, Color(0.09f, 0.07f, 0.04f, 1f))
        }
        centered(font, "это был последний уровень" .takeIf { !hasNext } ?: "", w, by - 26f)
    }

    /** Экран меню: название, подсказка, кнопка. */
    private fun screenMenu(w: Float, h: Float) {
        val meta = LevelSet.LEVELS[levelIndex]
        centered(bigFont, "KUBIK", w, h * 0.78f)
        centered(midFont, meta.name, w, h * 0.68f)
        // Кнопка возврата на выбор уровня: без неё из меню уровня не выйти,
        // кроме как перезапуском приложения.
        val lw = 150f
        val lh = 44f
        val lx = 16f
        val ly = h - lh - 16f
        menuLevelsRect = floatArrayOf(lx, ly, lw, lh)
        batch.setColor(0.13f, 0.17f, 0.24f, 0.92f)
        batch.draw(white, lx, ly, lw, lh)
        batch.setColor(Color.WHITE)
        centerIn(font, "УРОВНИ", lx, lw, ly + lh * 0.62f, Color(0.86f, 0.90f, 0.96f, 1f))
        // Кнопки «АВТОРЫ» и «ГАЛЕРЕЯ» — внизу слева, подальше от «НАЧАТЬ».
        // Лицензия CC-BY требует, чтобы экран авторов был доступен из игры,
        // а не только в документации.
        val sb = 44f
        menuCreditsRect = floatArrayOf(16f, 16f, 150f, sb)
        menuGalleryRect = floatArrayOf(174f, 16f, 150f, sb)
        for ((rect, label) in listOf(menuCreditsRect to "АВТОРЫ", menuGalleryRect to "ГАЛЕРЕЯ")) {
            batch.setColor(0.13f, 0.17f, 0.24f, 0.92f)
            batch.draw(white, rect[0], rect[1], rect[2], rect[3])
            batch.setColor(Color.WHITE)
            centerIn(font, label, rect[0], rect[2], rect[1] + rect[3] * 0.62f, Color(0.86f, 0.90f, 0.96f, 1f))
        }

        // Витрина: рамка, вращающаяся модель (её рисует drawUi3D) и подпись.
        // На узком экране витрины нет — там меню занимает всё место.
        if (ModelShowcase.visible(w)) {
            val frame = ModelShowcase.frameRect(w, h)
            // Только рамка, без заливки: заливка рисуется в HUD, то есть ПОСЛЕ
            // трёхмерного прохода, и полупрозрачный прямоугольник ложился поверх
            // модели — она выглядела выцветшей (видно на первом снимке).
            batch.setColor(1f, 0.69f, 0.18f, 0.45f)
            val bt = 2f
            batch.draw(white, frame.x, frame.y, frame.width, bt)
            batch.draw(white, frame.x, frame.y + frame.height - bt, frame.width, bt)
            batch.draw(white, frame.x, frame.y, bt, frame.height)
            batch.draw(white, frame.x + frame.width - bt, frame.y, bt, frame.height)
            batch.setColor(Color.WHITE)
            val cap = ModelShowcase.captionRect(w, h)
            val slot = ModelShowcase.current(showcaseTime)
            if (slot != null) {
                // Подпись проявляется вместе с моделью: смена модели не «прыгает».
                val a = ModelShowcase.crossfade(showcaseTime).toFloat()
                font.setColor(0.92f, 0.94f, 0.99f, 0.35f + 0.65f * a)
                val layout = GlyphLayout(font, slot.caption)
                font.draw(batch, slot.caption, cap.x + (cap.width - layout.width) / 2f, cap.y + 20f)
                font.setColor(Color.WHITE)
            }
        }

        centered(midFont, "нажмите, чтобы начать", w, h * 0.52f)
        centered(font, "${meta.diff} · попыток ${state.attempts}", w, h * 0.44f)
        // кнопка: не только текст, у неё есть рамка и заливка, иначе непонятно, куда жать
        val bw = minOf(w * 0.56f, 420f)
        val bh = 74f
        val bx = (w - bw) / 2f
        val by = h * 0.20f
        batch.setColor(1f, 0.69f, 0.18f, 0.95f)
        batch.draw(white, bx, by, bw, bh)
        batch.setColor(Color.WHITE)
        // тёмный текст на оранжевом: светлый на оранжевом не читается
        centerIn(midFont, "НАЧАТЬ", bx, bw, by + bh * 0.64f, Color(0.09f, 0.07f, 0.04f, 1f))
    }

    /** Кнопка паузы в правом верхнем углу — та же зона, что ловит нажатие. */
    private fun pauseButton(w: Float, h: Float) {
        val s = PAUSE_ZONE
        val x = w - s - 16f
        val y = h - s - 16f
        batch.setColor(0.08f, 0.11f, 0.16f, 0.60f)
        batch.draw(white, x, y, s, s)
        batch.setColor(Color.WHITE)
        // Две вертикальные полоски: рисовать иконку нечем, а «||» шрифт знает.
        // Центруем ВНУТРИ кнопки, а не по экрану — иначе полоски улетают в середину.
        centerIn(midFont, "||", x, s, y + s * 0.60f, Color(0.86f, 0.90f, 0.96f, 1f))
    }

    /**
     * Экран «Авторы»: лицензии моделей и движка.
     *
     * Тексты и геометрию считает [CreditsScreen]; здесь только рисование.
     * Размеры шрифтов подобраны под телефон: заголовок крупным, строки — обычным,
     * ссылки (Kind.LINK и Kind.CREDIT с «http») — приглушённо-жёлтым.
     */
    private fun screenCredits(w: Float, h: Float) {
        for (row in CreditsScreen.rows(w, h)) {
            val f = when (row.kind) {
                CreditsScreen.Kind.TITLE -> bigFont
                CreditsScreen.Kind.SECTION -> midFont
                else -> font
            }
            val color = when (row.kind) {
                CreditsScreen.Kind.TITLE -> Color(1f, 0.69f, 0.18f, 1f)
                CreditsScreen.Kind.SECTION -> Color(0.72f, 0.78f, 0.88f, 1f)
                CreditsScreen.Kind.HINT -> Color(0.65f, 0.70f, 0.80f, 0.85f)
                else -> Color(0.88f, 0.91f, 0.96f, 1f)
            }
            // Длинные адреса моделей шире экрана: ссылка на Sketchfab одна занимает
            // почти всю строку и уезжала за правый край. Режем строку по ширине
            // с многоточием — полный адрес всё равно не нажать, а лицензия
            // и автор читаются целиком.
            val room = w - row.x - row.x
            val text = fitText(f, row.text, room)
            val layout = GlyphLayout(f, text)
            val x = when (row.align) {
                Align.LEFT -> row.x
                Align.CENTER -> row.x - layout.width / 2f
                Align.RIGHT -> row.x - layout.width
            }
            f.setColor(color)
            f.draw(batch, text, x, row.y)
            f.setColor(Color.WHITE)
        }
        drawBackButton(CreditsScreen.closeRect(w, h))
    }

    /**
     * Обрезать строку по ширине с многоточием.
     *
     * Перебор с конца: строки короткие (до 100 символов), а шрифт один,
     * поэтому дешевле отрезать и мерить, чем считать по глифам.
     */
    private fun fitText(f: com.badlogic.gdx.graphics.g2d.BitmapFont, text: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return text
        if (GlyphLayout(f, text).width <= maxWidth) return text
        var n = text.length
        while (n > 1) {
            n--
            val cut = text.substring(0, n) + "…"
            if (GlyphLayout(f, cut).width <= maxWidth) return cut
        }
        return "…"
    }

    /** Кнопка «Назад» — одинаковая на экране авторов и в галерее. */
    private fun drawBackButton(rect: SkinSelect.Rect) {
        batch.setColor(0.13f, 0.17f, 0.24f, 0.95f)
        batch.draw(white, rect.x, rect.y, rect.width, rect.height)
        batch.setColor(Color.WHITE)
        centerIn(font, "НАЗАД", rect.x, rect.width, rect.y + rect.height * 0.62f, Color(0.86f, 0.90f, 0.96f, 1f))
    }

    /**
     * Галерея 3D-моделей: карточки с превью (сами модели рисует [drawUi3D])
     * и подпись выбранной. Закрашиваем только фон карточек и рамку выбора —
     * иначе SpriteBatch закроет то, что уже нарисовано трёхмерным проходом.
     */
    private fun screenGallery(w: Float, h: Float) {
        val t = GalleryScreen.title(w, h)
        val layout = GlyphLayout(midFont, t.text)
        midFont.draw(batch, t.text, t.x - layout.width / 2f, t.y)
        for (card in GalleryScreen.layout(w, h)) {
            // Рамка, а не заливка: карточки лежат под трёхмерным проходом, и любая
            // полупрозрачная плашка в HUD закрыла бы модель.
            val sel = card.selected
            batch.setColor(
                if (sel) 1f else 0.45f,
                if (sel) 0.69f else 0.52f,
                if (sel) 0.18f else 0.62f,
                if (sel) 1f else 0.5f,
            )
            val t = if (sel) 4f else 2f
            val r = card.rect
            batch.draw(white, r.x, r.y, r.width, t)
            batch.draw(white, r.x, r.y + r.height - t, r.width, t)
            batch.draw(white, r.x, r.y, t, r.height)
            batch.draw(white, r.x + r.width - t, r.y, t, r.height)
            batch.setColor(Color.WHITE)
            val label = card.title
            val lw = GlyphLayout(font, label)
            font.setColor(0.88f, 0.91f, 0.96f, 1f)
            font.draw(batch, label, card.rect.x + (card.rect.width - lw.width) / 2f, card.rect.y - 10f)
            font.setColor(Color.WHITE)
        }
        val slot = GalleryScreen.selectedSlot()
        if (slot != null) {
            val line = "${slot.title} — ${slot.credit}"
            val lw = GlyphLayout(font, line)
            font.setColor(0.72f, 0.78f, 0.88f, 1f)
            font.draw(batch, line, (w - lw.width) / 2f, 60f)
            font.setColor(Color.WHITE)
        }
        drawBackButton(GalleryScreen.closeRect(w, h))
    }

    /**
     * Экран по центру: заголовок и подсказка, каждому — своя высота.
     * Высоты передаём снаружи: у паузы и смерти разное число строк, и «на глазок»
     * одна общая формула давала наложение.
     */
    private fun screenCenter(w: Float, h: Float, title: String, hint: String, titleY: Float, hintY: Float) {
        if (title.isNotEmpty()) centered(bigFont, title, w, titleY)
        centered(midFont, hint, w, hintY)
    }

    /** Нарисовать текст ровно по центру по горизонтали. */
    private fun centered(f: BitmapFont, text: String, w: Float, y: Float) {
        val layout = GlyphLayout(f, text)
        f.draw(batch, layout, (w - layout.width) / 2f, y)
    }

    /**
     * Текст по центру прямоугольника [x, x + boxWidth] и своим цветом.
     * Нужно для подписей внутри кнопок: `centered` центрует по всему экрану.
     */
    private fun centerIn(f: BitmapFont, text: String, x: Float, boxWidth: Float, y: Float, color: Color) {
        // Порядок важен: GlyphLayout забирает цвет у шрифта В МОМЕНТ создания.
        // Если создать layout раньше, чем поставить цвет, — текст нарисуется
        // прежним цветом, и правка «не сработает» без единой ошибки в логе.
        val old = f.color.cpy()
        f.color = color
        val layout = GlyphLayout(f, text)
        f.color = old
        f.draw(batch, layout, x + (boxWidth - layout.width) / 2f, y)
    }

    override fun dispose() {
        music.dispose()
        sfx.dispose()
        bigFont.dispose()
        midFont.dispose()
        white.dispose()
        renderer.dispose()
        heroMeshes.values.forEach { it.dispose() }
        heroMeshes.clear()
        batch.dispose()
        font.dispose()
    }

    companion object {
        const val MAX_INSTANCES = 6000

        /**
         * Сторона квадратной кнопки паузы в пикселях. 84 — это ~9 мм на экране
         * телефона: меньше уже промазываешь пальцем.
         */
        const val PAUSE_ZONE = 84f

        /** Порядок RELICS из оригинала: chip, key, core, cell, sign, clover. */
        private val RELIC_ORDER = listOf("chip", "key", "core", "cell", "sign", "clover")
        private val RELIC_COUNT = RELIC_ORDER.size
        const val CEILING = 1000.0
        const val UNIT = 44f
        const val PIXELS_PER_BEAT = 200f
        const val JUMP_IMPULSE_STOMP = 468.0   // jumpImpulse * 0.6, как в оригинале

        /** `FINISH_RUNOUT = CONFIG.pixelsPerBeat * 2` — два бита добега после конца трассы. */
        const val FINISH_RUNOUT = PIXELS_PER_BEAT.toDouble() * 2.0

        /** Типы, которые убивают: нужна только для лога и проверок. */
        fun isDeadlyType(type: String): Boolean = type in setOf(
            "spike", "spike_small", "spike_chain", "saw", "gear", "chain_saw",
            "chain_block", "arrow_block", "spike_carpet", "enemy",
        )
    }
}
