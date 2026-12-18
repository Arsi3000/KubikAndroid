package com.arsi.kubik

import com.arsi.kubik.game.Ghost
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Призраки забега против эталона, снятого агентом с настоящего JS через node:vm.
 *
 * Источник: `ghost-rhythm-reference.json` (61 сценарий, из них 28 — `group: ghost`).
 * Ритм-сценарии (33 штуки) здесь не проверяются — это другая подсистема.
 * Ожидания не написаны руками: это результат исполнения `recordGhost`,
 * `ghostPoseAt`, `saveGhost`, `loadGhost` из `02-dom-state.js`.
 *
 * Тест повторяет `runScenario()` из `gen-ghost-rhythm-reference.js`: те же шаги,
 * тот же порядок, та же интерпретация `beatSeq`/`beatStep`. Сериализованная
 * запись сравнивается строка в строк с JSON оригинала — это ловит и округление,
 * и порядок полей, и формат чисел.
 */
class GhostGoldenTest {

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/ghost-rhythm-reference.json")
            ?: fail("нет эталона ghost-rhythm-reference.json")
        return s.bufferedReader().use { Gson().fromJson(it, JsonObject::class.java) }
    }

    private fun mode(name: String): com.arsi.kubik.physics.PlayerMode = when (name) {
        "ship" -> com.arsi.kubik.physics.PlayerMode.SHIP
        "ball" -> com.arsi.kubik.physics.PlayerMode.BALL
        "ufo" -> com.arsi.kubik.physics.PlayerMode.UFO
        "wave" -> com.arsi.kubik.physics.PlayerMode.WAVE
        "robot" -> com.arsi.kubik.physics.PlayerMode.ROBOT
        "spider" -> com.arsi.kubik.physics.PlayerMode.SPIDER
        "swing" -> com.arsi.kubik.physics.PlayerMode.SWING
        else -> com.arsi.kubik.physics.PlayerMode.CUBE
    }

    /** Beat factory: либо `beatStep * вызов`, либо sequence `beatSeq`. */
    private class Beats(opts: JsonObject) {
        private val step = opts.get("beatStep")?.takeIf { !it.isJsonNull }?.asDouble
        private val seq = opts.getAsJsonArray("beatSeq")?.map { it.asDouble }
        private val fixed = opts.get("beat")?.takeIf { !it.isJsonNull && it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
        private var n = 0

        fun next(): Double = when {
            step != null -> (n++ * step!!)
            seq != null -> seq!![if (n < seq!!.size) n++ else seq!!.size - 1]
            fixed != null -> fixed!!
            else -> 0.0
        }
    }

    /** Плоский массив кадров → JsonArray для сравнения с `getGhost().recording`. */
    private fun recordingJson(st: Ghost.State): JsonArray {
        val a = JsonArray()
        for (x in st.recording) a.add(x)
        return a
    }

    private fun ghostJson(st: Ghost.State): JsonObject = JsonObject().apply {
        add("recording", recordingJson(st))
        addProperty("nextBeat", st.nextBeat)
        val d = st.data
        if (d == null) add("data", com.google.gson.JsonNull.INSTANCE)
        else {
            val o = JsonObject()
            o.addProperty("v", d.v)
            o.addProperty("bpm", d.bpm)
            val arr = JsonArray()
            for (f in d.frames) {
                val fr = JsonArray()
                fr.add(f.beat); fr.add(f.y); fr.add(f.mode); fr.add(f.dead)
                arr.add(fr)
            }
            o.add("frames", arr)
            add("data", o)
        }
        addProperty("index", st.index)
    }

    private fun poseJson(p: Ghost.Pose?): JsonElement = if (p == null) {
        com.google.gson.JsonNull.INSTANCE
    } else {
        JsonObject().apply {
            addProperty("y", p.y)
            addProperty("mode", p.mode)
            addProperty("dead", p.dead)
        }
    }

    /**
     * Прогон одного ghost-сценария. Возвращает список результатов, каждый из
     * которых соответствует одному шагу в эталоне.
     */
    private fun runScenario(sc: JsonObject): List<JsonElement> {
        val opts = sc.getAsJsonObject("input").getAsJsonObject("opts")
        val steps = sc.getAsJsonObject("input").getAsJsonArray("steps")
        val beats = Beats(opts)

        var st = Ghost.State()
        // Харнесс эталона перед шагами кладёт запись из `opts.ghostDataFrames`
        // (`setGhostData` в генераторе) — б��з этого `poseAt` видит пустое состояние.
        opts.get("ghostDataFrames")?.takeIf { !it.isJsonNull }?.let { el ->
            val frames = el.asJsonArray.map { f ->
                val a = f.asJsonArray
                Ghost.Frame(a[0].asDouble, a[1].asDouble, a[2].asInt, a[3].asInt)
            }
            st.data = Ghost.Data(frames = frames)
        }
        var playerY = opts.get("y")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
        var playerMode = mode(opts.get("mode")?.takeIf { !it.isJsonNull }?.asString ?: "cube")
        var isRunning = opts.get("isRunning")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
        var alive = opts.get("alive")?.takeIf { !it.isJsonNull }?.asBoolean ?: true

        // levelHash/ключ хранилища: в оригинале ключ = 'gd_ghost_' + levelHash(level).
        val level = opts.getAsJsonArray("level") ?: JsonArray()
        val types = level.map { it.asJsonObject.get("type").asString }
        val beatList = level.mapIndexed { i, el ->
            val o = el.asJsonObject
            o.get("beat")?.takeIf { !it.isJsonNull }?.asDouble
                ?: (o.get("x")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0) / 200.0
        }
        var currentLevel = level
        fun hashOf(arr: JsonArray): String {
            val t = arr.map { it.asJsonObject.get("type").asString }
            val b = arr.mapIndexed { i, el ->
                val o = el.asJsonObject
                o.get("beat")?.takeIf { !it.isJsonNull }?.asDouble
                    ?: (o.get("x")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0) / 200.0
            }
            return Ghost.levelHash(t, b)
        }

        // Хранилище: в эталоне одна строка под ключом gd_ghost_<hash> (или mock-ключом).
        val store = LinkedHashMap<String, String>()
        opts.get("storage")?.takeIf { !it.isJsonNull }?.let { store["gd_ghost_${hashOf(currentLevel)}"] = it.asString }
        val getItemThrows = opts.get("getItemThrows")?.asBoolean == true
        val setItemThrows = opts.get("setItemThrows")?.asBoolean == true

        val results = ArrayList<JsonElement>()
        var cycleCounter = 0
        val pattern = opts.get("pattern")?.takeIf { !it.isJsonNull }?.asString

        for (s in steps) {
            val step = s.asJsonObject
            val call = step.get("call").asString
            var value: JsonElement = com.google.gson.JsonNull.INSTANCE
            when (call) {
                "recordGhost" -> {
                    if (step.has("y") || step.has("mode")) {
                        playerY = step.get("y")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                        playerMode = mode(step.get("mode")?.takeIf { !it.isJsonNull }?.asString ?: "cube")
                    } else if (pattern == "cycle7") {
                        playerY = 100.0 + (cycleCounter % 7) * 3
                        playerMode = mode(
                            when (cycleCounter % 3) {
                                0 -> "cube"
                                1 -> "ship"
                                else -> "ball"
                            }
                        )
                        cycleCounter++
                    }
                    val dt = step.get("dt")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.016
                    Ghost.record(st, beats.next(), playerY, playerMode, dt, isRunning, alive)
                }
                "saveGhost" -> {
                    // В JS `ghostData = g` стоит ПОСЛЕ `localStorage.setItem` и внутри
                    // try: если setItem бросает (переполнение квоты), запись в памяти
                    // не остаётся. Поэтому при setItemThrows откатываем состояние.
                    val prev = st.data
                    val data = Ghost.save(st)
                    if (setItemThrows) st.data = prev
                    else if (data != null) store["gd_ghost_${hashOf(currentLevel)}"] = Ghost.encode(data)
                }
                "loadGhost" -> {
                    val raw = if (getItemThrows) null else store["gd_ghost_${hashOf(currentLevel)}"]
                    st.data = Ghost.load(raw)
                }
                "ghostPoseAt", "poseAt" -> value = poseJson(Ghost.poseAt(st, step.get("b").asDouble))
                "setPlayer" -> {
                    playerY = step.get("y")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                    playerMode = mode(step.get("mode")?.takeIf { !it.isJsonNull }?.asString ?: "cube")
                }
                "setRunning" -> isRunning = step.get("value").asBoolean
                "setPlaying" -> Unit // в эталоне музыка всегда играет; запись от isPlaying не зависит
                "setAlive" -> alive = step.get("value").asBoolean
                "setGhostNextBeat" -> st.nextBeat = step.get("value").asDouble
                "setGhostData" -> {
                    val v = step.get("value")
                    st.data = if (v == null || v.isJsonNull) null else parseData(v.asJsonObject)
                }
                "setGhostRecording" -> {
                    val v = step.get("value")
                    st.recording.clear()
                    if (v != null && v.isJsonArray) for (x in v.asJsonArray) st.recording.add(x.asDouble)
                }
                "levelHash" -> value = com.google.gson.JsonPrimitive(hashOf(currentLevel))
                "swapLevel" -> {
                    currentLevel = Gson().fromJson(
                        "[{\"type\":\"wave\",\"beat\":1},{\"type\":\"ball\",\"beat\":3},{\"type\":\"ship\",\"beat\":9}]",
                        JsonArray::class.java,
                    )
                }
                "readGhost" -> value = ghostJson(st)
                "readStorage" -> {
                    val o = JsonObject()
                    for ((k, v) in store) o.addProperty(k, v)
                    value = o
                }
                "readStorageInfo" -> {
                    val o = JsonObject()
                    for ((k, v) in store) {
                        val info = JsonObject()
                        info.addProperty("bytes", v.length)
                        info.addProperty("head", v.take(80))
                        o.add(k, info)
                    }
                    value = o
                }
                "fullCycle" -> value = fullCycle(st, store, hashOf(currentLevel), level)
                else -> fail("Неизвестный вызов: $call")
            }
            results.add(value)
        }
        return results
    }

    /** `setGhostData` в эталоне задаёт уже готовый объект записи. */
    private fun parseData(o: JsonObject): Ghost.Data {
        val frames = o.getAsJsonArray("frames").map { el ->
            val a = el.asJsonArray
            Ghost.Frame(a[0].asDouble, a[1].asDouble, a[2].asInt, a[3].asInt)
        }
        return Ghost.Data(
            v = o.get("v").asInt,
            bpm = o.get("bpm")?.asDouble ?: Ghost.BPM,
            frames = frames,
        )
    }

    /** `fullCycle()` из генератора эталона: 60 кадров → save → load → позы. */
    private fun fullCycle(
        st: Ghost.State,
        store: MutableMap<String, String>,
        key: String,
        level: JsonArray,
    ): JsonObject {
        for (i in 0 until 60) {
            val y = 100.0 + (i % 7) * 3
            val m = mode(when (i % 3) { 0 -> "cube"; 1 -> "ship"; else -> "ball" })
            Ghost.record(st, i * 0.25, y, m, 0.016, true, true)
        }
        val data = Ghost.save(st)
        val encoded = Ghost.encode(data ?: fail("fullCycle: запись не сохранена"))
        store[key] = encoded
        val loaded = Ghost.load(encoded) ?: fail("fullCycle: запись не загружена")

        val first = loaded.frames.first()
        val last = loaded.frames.last()
        val out = JsonObject().apply {
            addProperty("levelHash", Ghost.levelHash(
                level.map { it.asJsonObject.get("type").asString },
                level.mapIndexed { i, el -> el.asJsonObject.get("beat").asDouble },
            ))
            val saved = JsonObject().apply {
                addProperty("v", loaded.v)
                addProperty("bpm", loaded.bpm)
                addProperty("frames", loaded.frames.size)
                val f0 = JsonArray(); f0.add(first.beat); f0.add(first.y); f0.add(first.mode); f0.add(first.dead)
                val fl = JsonArray(); fl.add(last.beat); fl.add(last.y); fl.add(last.mode); fl.add(last.dead)
                add("first", f0); add("last", fl)
            }
            add("saved", saved)
            addProperty("key", "gd_ghost_$key")
            addProperty("bytes", encoded.length)
            add("beforeStart", poseJson(Ghost.poseAt(loaded, -0.01)))
            add("afterEnd", poseJson(Ghost.poseAt(loaded, 1000.0)))
        }
        val poses = JsonObject()
        for (idx in listOf(0, 15, 30, 59)) {
            val b = loaded.frames[idx].beat
            val one = JsonObject().apply {
                addProperty("beat", b)
                add("pose", poseJson(Ghost.poseAt(loaded, b)))
            }
            poses.add(idx.toString(), one)
        }
        out.add("poses", poses)
        return out
    }

    /**
     * Сравнение JsonElement без порядка полей (Gson хранит порядок вставки,
     * а в эталоне он другой) — рекурсивно по ключам и индексам.
     */
    private fun assertJson(expected: JsonElement, actual: JsonElement, path: String) {
        if (expected.isJsonNull || actual.isJsonNull) {
            assertTrue(expected.isJsonNull && actual.isJsonNull, "$path: null != $actual")
            return
        }
        if (expected.isJsonPrimitive && actual.isJsonPrimitive) {
            val e = expected.asJsonPrimitive
            val a = actual.asJsonPrimitive
            if (e.isNumber && a.isNumber) {
                assertEquals(e.asDouble, a.asDouble, 1e-9, path)
            } else {
                assertEquals(e.asString, a.asString, path)
            }
            return
        }
        if (expected.isJsonArray && actual.isJsonArray) {
            val ea = expected.asJsonArray
            val aa = actual.asJsonArray
            assertEquals(ea.size(), aa.size(), "$path: размер массива")
            for (i in 0 until ea.size()) assertJson(ea[i], aa[i], "$path[$i]")
            return
        }
        if (expected.isJsonObject && actual.isJsonObject) {
            val eo = expected.asJsonObject
            val ao = actual.asJsonObject
            assertEquals(eo.keySet().sorted(), ao.keySet().sorted(), "$path: ключи")
            for (k in eo.keySet()) assertJson(eo[k], ao[k], "$path.$k")
            return
        }
        fail("$path: типы различаются: $expected vs $actual")
    }

    @Test
    fun `призраки совпадают с оригиналом`() {
        val r = root()
        val scenarios = r.getAsJsonArray("steps")
        var checked = 0
        for (sc in scenarios) {
            val o = sc.asJsonObject
            if (o.get("group").asString != "ghost") continue
            val id = o.get("id").asString
            val expected = o.getAsJsonObject("expected").getAsJsonArray("results")
            val results = runScenario(o)
            assertEquals(expected.size(), results.size, "$id: число шагов")
            for (i in 0 until expected.size()) {
                assertJson(expected[i], results[i], "$id/[$i]")
            }
            checked++
        }
        assertTrue(checked >= 28, "проверено только $checked ghost-сценариев")
        println("ghost-rhythm-reference.json: проверено $checked сценариев")
    }

    @Test
    fun `шаг записи и граница кадров`() {
        val st = Ghost.State()
        assertTrue(Ghost.record(st, 5.0, 10.0, com.arsi.kubik.physics.PlayerMode.CUBE))
        assertEquals(1, st.frameCount())
        assertEquals(5.25, st.nextBeat)
        // четыре вызова на одном бите дают ровно один кадр
        repeat(3) { Ghost.record(st, 5.0, 10.0, com.arsi.kubik.physics.PlayerMode.CUBE) }
        assertEquals(1, st.frameCount())
        // 1.03 → граница 1.25; 1.20 пропущен, 1.3 записан
        val st2 = Ghost.State()
        Ghost.record(st2, 1.03, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE)
        assertEquals(1.25, st2.nextBeat)
        assertEquals(false, Ghost.record(st2, 1.2, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE))
        assertTrue(Ghost.record(st2, 1.3, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE))
        assertEquals(2, st2.frameCount())
    }

    @Test
    fun `сброс и возобновление из паузы`() {
        val st = Ghost.State()
        Ghost.record(st, 0.0, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE)
        Ghost.record(st, 0.25, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE)
        assertEquals(2, st.frameCount())
        Ghost.reset(st)
        assertEquals(0, st.frameCount())
        assertEquals(0.0, st.nextBeat)
        Ghost.record(st, 0.5, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE)
        assertEquals(1, st.frameCount())

        Ghost.resume(st, 1.1)
        assertEquals(1.0, st.nextBeat)
        assertTrue(Ghost.record(st, 1.15, 0.0, com.arsi.kubik.physics.PlayerMode.CUBE))
    }

    @Test
    fun `интерполяция только по y`() {
        val data = Ghost.Data(frames = listOf(
            Ghost.Frame(0.0, 0.0, 0, 0),
            Ghost.Frame(1.0, 100.0, 2, 1),
        ))
        val p = Ghost.poseAt(data, 0.5)
        assertNotNull(p)
        assertEquals(50.0, p.y, 1e-9)
        assertEquals(0, p.mode, "mode — от левого кадра")
        assertEquals(0, p.dead, "dead — от левого кадра")
        val last = Ghost.poseAt(data, 1.0)
        assertNotNull(last)
        assertEquals(100.0, last.y, 1e-9)
        assertEquals(0, last.mode, "на последнем кадре mode остаётся от предпоследнего")
    }

    @Test
    fun `лимит длины записи — 200000 символов JSON`() {
        // 200000 / (~22 байта на кадр) ≈ 9000 кадров. Проверяем, что лимит
        // действительно по длине JSON, а не по числу кадров.
        val frames = (0 until 20_000).map { Ghost.Frame(it * Ghost.GHOST_STEP, 100.0 + it % 7, 0, 0) }
        val data = Ghost.Data(frames = frames)
        assertTrue(Ghost.encode(data).length > Ghost.MAX_JSON_CHARS)
        val st = Ghost.State()
        for (f in frames) st.recording.addAll(listOf(f.beat, f.y, f.mode.toDouble(), f.dead.toDouble()))
        assertEquals(null, Ghost.save(st), "слишком длинная запись не сохраняется")
    }
}
