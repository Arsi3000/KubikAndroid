package com.arsi.kubik

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.utils.ScreenUtils
import com.arsi.kubik.level.LevelData
import com.arsi.kubik.level.LevelObject
import com.arsi.kubik.level.RawObject
import com.arsi.kubik.level.WorldObject
import com.arsi.kubik.level.generateLevelData
import com.arsi.kubik.level.normalizeObject
import com.arsi.kubik.physics.Collision
import com.arsi.kubik.physics.Contact
import com.arsi.kubik.audio.MusicPlayer
import com.arsi.kubik.audio.SfxPlayer
import com.arsi.kubik.ui.Fonts
import com.arsi.kubik.game.GameState
import com.arsi.kubik.physics.PadsRings
import com.arsi.kubik.physics.PhysicsConfig
import com.arsi.kubik.physics.PhysicsCore
import com.arsi.kubik.physics.PlayerMode
import com.arsi.kubik.physics.PlayerState
import com.arsi.kubik.render.Brick
import com.arsi.kubik.render.Camera25D
import com.arsi.kubik.render.DemoScene
import com.arsi.kubik.render.InstanceBuffer
import com.arsi.kubik.render.InstancedBrickRenderer
import com.arsi.kubik.render.LevelScene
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
    private val instances = InstanceBuffer(MAX_INSTANCES)
    private val camera = Camera25D()

    private lateinit var level: LevelData
    private lateinit var world: List<WorldObject>
    /** Объекты уровня в исходном состоянии — восстанавливаются на респавне */
    private lateinit var initialWorld: List<WorldObject>

    private var staticCount = 0
    private var staticBricks: List<Brick> = emptyList()

    private var player = PlayerState(mode = PlayerMode.CUBE)
    private var holding = false
    /**
     * Очередь нажатий/отпусканий. Опрос `isTouched` раз в кадр терял быстрый тап:
     * нажал и отпустил между двумя render() — прыжка не было вовсе.
     * События приходят из InputAdapter и разбираются по одному в stepGame().
     */
    private val pressEvents = ArrayDeque<Boolean>()
    private var gameTime = 0.0

    private var deaths = 0
    private var coins = 0
    private val collected = HashSet<Long>()
    /** Снятые объекты (враг под прыжком) — их больше не проверяем */
    private val removed = HashSet<Long>()
    /** Множитель скорости от dash-пада (в оригинале это speedState.mul) */
    private var speedMul = 1.0
    private var bestX = 0.0
    private var passed = false

    /** `finishPending`: игрок уже за финишной чертой, но добегает FINISH_RUNOUT. */
    private var finishPending = false

    private var frames = 0
    private var fpsTimer = 0f
    private var fps = 0

    /** Признак: GL-контекст мог умереть, объекты надо пересоздать */
    private var needGlReinit = false

    override fun create() {
        batch = SpriteBatch()
        font = Fonts.load(20)
        font.color = Color(0.72f, 0.78f, 0.86f, 1f)

        renderer = InstancedBrickRenderer(MAX_INSTANCES)
        renderer.init()

        sfx = SfxPlayer()

        // Музыка — процедурный луп из MusicSynth: первый синтез идёт здесь, один раз.
        // Бит геймплея намеренно НЕ берётся из музыки: в порте он считается от dt и
        // детерминирован (см. PhysicsCore.update), иначе тесты и реплеи разъехались бы.
        music = MusicPlayer()
        music.volume = 0.5f
        music.start()

        // Уровень загружен — по правилам оригинала ждём нажатия «Начать» (attempts = 1).
        state.loadLevel()

        // Для съёмки экранов без пальца: -Dkubik.phase=pause|finish|dead ставит
        // нужное состояние сразу. На игру не влияет, если свойство не задано.
        when (System.getProperty("kubik.phase")) {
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

        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                pressEvents.addLast(true); return true
            }
            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                pressEvents.addLast(false); return true
            }
            override fun keyDown(keycode: Int): Boolean {
                if (keycode == Input.Keys.SPACE || keycode == Input.Keys.UP ||
                    keycode == Input.Keys.W || keycode == Input.Keys.DPAD_UP
                ) { pressEvents.addLast(true); return true }
                return false
            }
            override fun keyUp(keycode: Int): Boolean {
                if (keycode == Input.Keys.SPACE || keycode == Input.Keys.UP ||
                    keycode == Input.Keys.W || keycode == Input.Keys.DPAD_UP
                ) { pressEvents.addLast(false); return true }
                return false
            }
        }

        level = generateLevelData(levelSeed, beats = levelBeats)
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

        buildStaticScene()
        respawn()

        Gdx.gl.glClearColor(0.05f, 0.06f, 0.09f, 1f)
        Gdx.app.log(
            "Kubik",
            "уровень seed=$levelSeed: объектов ${world.size}, блоков ${staticCount}, " +
                "смертельных ${world.count { isDeadlyType(it.type) }}, монет ${world.count { it.type == "coin" }}"
        )
    }

    /** Объект генератора → входная структура геометрии. */
    private fun toRaw(o: LevelObject) = RawObject(
        type = o.type,
        beat = o.beat,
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
        staticBricks = buildList {
            addAll(DemoScene.background(trackEnd.toDouble()))
            addAll(DemoScene.groundMass(trackEnd.toDouble() + 600.0))
            addAll(LevelScene.floorBricks(-800f, trackEnd + 400f, UNIT))
            addAll(LevelScene.bricks(world))
        }
        instances.clear()
        val added = instances.addAll(staticBricks)
        staticCount = instances.count
        if (added != staticBricks.size) {
            // уровень не влез: лучше знать об этом в логе, чем увидеть пропавшие блоки
            Gdx.app.error("Kubik", "уровень не влез в буфер: ${staticBricks.size} блоков, добавлено $added из $MAX_INSTANCES")
        }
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
            music.seekTo(state.startBeat, PhysicsConfig.BPM)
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

        val dt = Gdx.graphics.deltaTime.toDouble().coerceAtMost(1.0 / 30.0)
        stateClock += dt

        // респавн по расписанию: 0,6 с после смерти игрок не бежит
        if (state.phase == GameState.Phase.DEAD && state.processRespawn(stateClock)) {
            respawn()
        }
        // физика шагает только в игре: в паузе и на финише мир стоит
        if (state.isRunning) stepGame(dt)

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()

        // Экранная координата = (мир - камера) + размер/2. Чтобы игрок стоял на 30% ширины
        // слева, камера должна быть НЕ левее игрока, а правее: cam = x + w/2 - 0.3w.
        camera.x = (player.x + w * 0.20).toFloat()
        // земля стоит на 34% высоты; подъём игрока подтягивает камеру вверх,
        // иначе высокий прыжок уезжает за верхний край экрана
        camera.y = (h * 0.34f + player.y * 0.75).toFloat()

        // игрок обязан попасть в кадр даже на переполненном уровне
        staticCount = instances.putEssential(
            DemoScene.player(player.x.toFloat(), player.y.toFloat()),
            staticCount,
        )

        renderer.draw(instances, camera, w, h, staticCount)

        frames++
        fpsTimer += Gdx.graphics.deltaTime
        if (fpsTimer >= 1f) {
            fps = frames
            frames = 0
            fpsTimer = 0f
        }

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
                    "staticCount=$staticCount count=${instances.count} " +
                    "хвост=[${instances.data[(instances.count - 1) * 10]}, ${instances.data[(instances.count - 1) * 10 + 1]}, " +
                    "w=${instances.data[(instances.count - 1) * 10 + 3]}, r=${instances.data[(instances.count - 1) * 10 + 6]}]"
            )
            Gdx.app.exit()
        }
    }

    /** Игровой шаг: тач → импульс → физика → столкновения → сбор. */
    private fun stepGame(dt: Double) {
        gameTime += dt

        // Автопрыжок для съёмки кадров без пальца
        if (autoJump && (Gdx.graphics.frameId / 18) % 2 == 0L) pressEvents.addLast(!holding)

        // Разбираем ВСЕ нажатия, накопившиеся с прошлого кадра: пара down+up,
        // пришедшая между кадрами, должна дать прыжок, а не пропасть.
        while (pressEvents.isNotEmpty()) {
            val press = pressEvents.removeFirst()
            if (!state.isRunning) {
                // вне забега нажатие — это кнопка интерфейса, а не прыжок:
                // меню → начать, пауза → продолжить, финиш → заново
                if (press) onUiPress()
                continue
            }
            player = PhysicsCore.action(player, press = press, time = gameTime, ceiling = CEILING)
            if (press) sfx.play("jump")
            holding = press
        }

        player = PhysicsCore.step(player, hold = holding, dt = dt, ceiling = CEILING)

        // Склон под игроком — как в оригинале: сразу после шага физики, до столкновений
        player = Collision.slopeSupport(player, world, dt)

        // В оригинале prevBottom = py - vy*dt считается уже ПОСЛЕ шага, по новым py и vy.
        // Считать «до шага» почти то же самое, но на больших скоростях даёт другой результат.
        val prevY = player.y - player.vy * dt

        when (val c = Collision.check(player, world, prevY, dt, beat = player.beat, ignored = removed)) {
            is Contact.Death -> {
                deaths++
                sfx.play("death")
                // попытка тратится здесь же: в оригинале это делает die() в 06-physics
                state.die(stateClock)
                respawn()
                return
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

        for (p in Collision.pickups(player, world, collected, removed)) {
            collected += p.uid
            coins++
            sfx.play("coin")
        }

        if (player.x > bestX) bestX = player.x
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
        }
    }

    private fun respawn() {
        player = PlayerState(mode = PlayerMode.CUBE)
        gameTime = 0.0
        holding = false
        pressEvents.clear()
        // Музыка начинается заново: в оригинале `die()` делает `music.stop()`,
        // а `startRun(0)` переустанавливает `currentEighth` из бита. Оставить трек
        // играть непрерывно значило бы начать забег с середины лупа — не та музыка.
        if (::music.isInitialized) music.restart()
        // Всё, что относится к забегу, а не к уровню. Без этого после смерти
        // монета не появлялась снова, сбитый враг оставался снятым,
        // а «LEVEL PASSED» висел на экране до перезапуска приложения.
        collected.clear()
        removed.clear()
        coins = 0
        bestX = 0.0
        passed = false
        finishPending = false
        speedMul = 1.0
        // Пэды и кольца живут в world: после забега их _used и кулдауны должны
        // вернуться к исходным, иначе следующий забег легче предыдущего.
        world = initialWorld
    }

    /** Нажатие вне забега: кнопки меню, паузы и финиша — тап и пробел равнозначны. */
    private fun onUiPress() {
        when (state.phase) {
            GameState.Phase.MENU -> state.start(stateClock)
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

    private fun drawHud(w: Float, h: Float) {
        val calls = renderer.drawCalls + 1   // +1: SpriteBatch с текстом
        batch.begin()
        font.draw(batch, "fps $fps | draws $calls | inst ${renderer.lastInstanceCount}", 20f, h - 20f)
        font.draw(batch, "x ${player.x.toInt()} | y ${player.y.toInt()} | vy ${player.vy.toInt()}", 20f, h - 44f)
        font.draw(batch, "seed $levelSeed | deaths $deaths | coins $coins | best ${bestX.toInt()}", 20f, h - 68f)
        font.draw(batch, "попытки ${state.attempts} | состояние ${state.phase}", 20f, h - 92f)
        if (!renderer.isReady) {
            font.draw(batch, "RENDER FAILED: ${renderer.initError}", 20f, h - 116f)
        }
        // Экраны интерфейса. Пока это текст поверх кадра: вёрстка в стиле
        // оригинала будет отдельным этапом, важно, что ПОТОК управления верный.
        when (state.phase) {
            GameState.Phase.MENU -> {
                font.draw(batch, "KUBIK", 20f, h * 0.62f)
                font.draw(batch, "нажмите, чтобы начать", 20f, h * 0.62f - 34f)
            }
            GameState.Phase.PAUSED -> {
                font.draw(batch, "ПАУЗА", 20f, h * 0.62f)
                font.draw(batch, "нажмите, чтобы продолжить", 20f, h * 0.62f - 34f)
            }
            GameState.Phase.DEAD -> {
                font.draw(batch, "ещё попытка...", 20f, h * 0.62f)
            }
            GameState.Phase.FINISH -> {
                font.draw(batch, "УРОВЕНЬ ПРОЙДЕН", 20f, h * 0.62f)
                font.draw(batch, "${state.starsText()}   попыток: ${state.attempts}", 20f, h * 0.62f - 34f)
                font.draw(batch, "нажмите, чтобы пройти заново", 20f, h * 0.62f - 68f)
            }
            GameState.Phase.PLAYING -> Unit
        }
        batch.end()
    }

    override fun dispose() {
        music.dispose()
        sfx.dispose()
        renderer.dispose()
        batch.dispose()
        font.dispose()
    }

    companion object {
        const val MAX_INSTANCES = 6000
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
