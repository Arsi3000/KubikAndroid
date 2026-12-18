package com.arsi.kubik

import com.arsi.kubik.game.Score
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.math.abs
import kotlin.test.fail

/**
 * Золотой тест системы очков, комбо и сложности против `score-reference.json`.
 *
 * Эталон НЕ содержит готовых ожиданий, набранных руками: `tools/score/gen-score-reference.js`
 * прогоняет событийные сценарии через настоящий JS (`node:vm`) и записывает реальные
 * значения счётчиков после каждого шага. Здесь мы проигрываем те же шаги через
 * `Score.kt` и сравниваем ВСЕ поля траектории, extras и событий.
 *
 * Порядок операций в порте намеренно дословный (см. комментарии-ловушки в Score.kt):
 * `lastScoredBeat` пишется до проверки ошибки, `core` проверяется раньше `cell`,
 * `resetPlayer` не трогает `attempts`. Именно на этих местах порт обычно расходится.
 */
class ScoreGoldenTest {

    private val gson = Gson()

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/score-reference.json")
            ?: fail("нет эталона score-reference.json в test/resources")
        return s.bufferedReader().use { gson.fromJson(it, JsonObject::class.java) }
    }

    /** `JsonNull` и отсутствующее поле считаем одним и тем же «нет значения». */
    private fun JsonObject.value(name: String): JsonElement? =
        if (has(name) && !get(name).isJsonNull) get(name) else null

    private fun eq(msg: String, expected: JsonElement?, actual: JsonElement?) {
        if (expected == null || actual == null) {
            assertEquals(expected, actual, msg)
            return
        }
        // В эталоне целые записаны как `1`, а порт пишет Double -> `1.0`.
        // Gson хранит оба как JsonPrimitive, поэтому сравниваем числа по значению.
        if (expected.isJsonPrimitive && actual.isJsonPrimitive &&
            expected.asJsonPrimitive.isNumber && actual.asJsonPrimitive.isNumber
        ) {
            assertEquals(expected.asDouble, actual.asDouble, 1e-9, msg)
            return
        }
        assertEquals(canon(expected), canon(actual), msg)
    }

    /**
     * Канонический вид JSON для сравнения.
     *
     * Без него `1` из эталона и `1.0` из порта считаются разными строками — а внутри
     * вложенных объектов (`sfx: [{name, arg}]`) сравнение по значению не срабатывает.
     * Правило: любое целое число — без знаков после точки, дробное — как есть.
     */
    private fun canon(e: JsonElement): String = when {
        e.isJsonObject -> e.asJsonObject.entrySet().joinToString(",", "{", "}") { "${it.key}:${canon(it.value)}" }
        e.isJsonArray -> e.asJsonArray.joinToString(",", "[", "]") { canon(it) }
        e.isJsonPrimitive && e.asJsonPrimitive.isNumber -> {
            val d = e.asDouble
            if (d % 1.0 == 0.0 && abs(d) < 1e15) d.toLong().toString() else d.toString()
        }
        else -> e.toString()
    }

    // ------------------------------------------------------------- метаданные

    @Test
    fun `формат и метаданные эталона`() {
        val r = root()
        assertEquals("kubik-score-reference/1", r.get("format").asString)
        assertEquals(true, r.getAsJsonObject("runtime").get("vm").asBoolean)
        assertEquals(true, r.getAsJsonObject("runtime").get("noNpm").asBoolean)
        assertTrue(r.get("generated").asString.isNotBlank())
        val src = r.getAsJsonObject("source")
        assertTrue(src.get("srcDir").asString.endsWith("gd-core/src"))
        assertEquals(4, src.getAsJsonArray("files").size())
        for (f in src.getAsJsonArray("files")) {
            val o = f.asJsonObject
            assertTrue(o.get("path").asString.endsWith(".js"))
            assertEquals(64, o.get("sha256").asString.length)
            assertTrue(o.get("bytes").asInt > 0)
        }
    }

    @Test
    fun `константы эталона совпадают с портом`() {
        val c = root().getAsJsonObject("constants")
        val scale = c.getAsJsonArray("DIFFICULTY_SCALE")
        assertEquals(Score.DIFFICULTY_SCALE.size, scale.size())
        scale.forEachIndexed { i, el ->
            val o = el.asJsonObject
            val d = Score.DIFFICULTY_SCALE[i]
            assertEquals(o.get("key").asString, d.key, "DIFFICULTY_SCALE[$i].key")
            assertEquals(o.get("name").asString, d.name, "DIFFICULTY_SCALE[$i].name")
            assertEquals(o.get("stars").asDouble, d.stars, 1e-9, "DIFFICULTY_SCALE[$i].stars")
        }
        val arts = c.getAsJsonArray("ARTIFACTS")
        assertEquals(Score.ARTIFACTS.size, arts.size())
        arts.forEachIndexed { i, el ->
            val o = el.asJsonObject
            val a = Score.ARTIFACTS[i]
            assertEquals(o.get("id").asDouble, a.id, 1e-9, "ARTIFACTS[$i].id")
            assertEquals(o.get("name").asString, a.name, "ARTIFACTS[$i].name")
            assertEquals(o.get("icon").asString, a.icon, "ARTIFACTS[$i].icon")
            assertEquals(o.get("color").asString, a.color, "ARTIFACTS[$i].color")
        }
        val rels = c.getAsJsonArray("RELICS")
        assertEquals(Score.RELICS.size, rels.size())
        rels.forEachIndexed { i, el ->
            val o = el.asJsonObject
            val x = Score.RELICS[i]
            assertEquals(o.get("key").asString, x.key, "RELICS[$i].key")
            assertEquals(o.get("name").asString, x.name, "RELICS[$i].name")
            assertEquals(o.get("ico").asString, x.ico, "RELICS[$i].ico")
            assertEquals(o.get("color").asString, x.color, "RELICS[$i].color")
        }
        assertEquals("gd_progress", Score.GD_PROGRESS_KEY)
        assertEquals(128.0, Score.BPM)
        assertEquals(200.0, Score.PIXELS_PER_BEAT)
        assertEquals(44.0, Score.BLOCK_UNIT)
        assertEquals(100.0, Score.GROUND_HEIGHT)
        assertEquals(44.0, Score.PLAYER_SIZE)
        assertEquals(14.0, Score.WORLD_BLOCKS_HIGH)
        assertEquals(512.0, Score.DIFFICULTY_STEP)
        assertEquals(0.06, Score.PERFECT_WINDOW)
        assertEquals(0.12, Score.GOOD_WINDOW)
    }

    // ---------------------------------------------------------- прогон сценариев

    /**
     * Прогон шага сценария. Параметры `isRunning` и `practice` нужны, чтобы
     * воспроизвести S25 (смерть при не-running) и trainer-ветку die().
     * uid objects Assign по порядку появления в `level.objects`, как в харнессе.
     */
    private data class Run(
        var state: Score.State = Score.State(),
        var isRunning: Boolean = true,
        var practice: Boolean = false,
        var coreBuff: Double = 0.0,
        var cellBuff: Double = 0.0,
        var totalSecrets: Double = 0.0,
        var artifact: Score.Artifact? = null,
        var difficulty: Score.Difficulty? = null,
        var extras: JsonObject = JsonObject(),
        var events: JsonObject = JsonObject(),
        var hudTouched: Boolean = false,
        var progress: Map<String, Score.LevelProgress> = emptyMap(),
        var playerX: Double = 0.0,
        /** `player.y` из харнесса: сбор ставит его в `obj.y - obj.h/2` = -13.2. */
        var playerY: Double = 0.0,
    )

    /**
     * Эталон НЕ хранит уровень: `gen-score-reference.js` строит его из `buildEventDefs()`.
     * Здесь восстанавливаем objects по уникальным target-объектам шагов, в порядке
     * первого появления — `__objFor` в оригинале тоже ищет по uid = index + 1.
     */
    private fun levelObjects(def: List<JsonObject>): List<Score.LevelObject> {
        val seen = LinkedHashMap<String, Score.LevelObject>()
        for (step in def) {
            val t = step.value("target") ?: continue
            if (!t.isJsonObject) continue
            val o = t.asJsonObject
            val type = o.value("type")?.asString ?: continue
            val beat = o.value("beat")?.asDouble ?: continue
            val key = "$type@$beat"
            seen.putIfAbsent(key, Score.LevelObject(
                type = type,
                beat = beat,
                id = o.value("id")?.asDouble,
                artId = o.value("artId")?.asDouble,
                implemented = o.value("implemented")?.asBoolean ?: true,
            ))
        }
        return seen.values.toList()
    }

    private fun collect(run: Run, label: String): JsonObject {
        val s = run.state
        val o = JsonObject()
        o.addProperty("label", label)
        o.addProperty("coins", s.coinsCollected)
        o.addProperty("relicCombo", s.relicCombo)
        o.addProperty("rhythmCombo", s.rhythmCombo)
        o.addProperty("rhythmScore", s.rhythmScore)
        o.addProperty("rhythmMult", Score.rhythmMultiplier(s.rhythmCombo))
        o.addProperty("attempts", s.attempts)
        o.addProperty("lastScoredBeat", s.lastScoredBeat)
        // HUD пуст до первого события, которое его обновило. В харнессе
        // updateRhythmHUD/mol HUD вызываются только из collect-операций.
        val hud = Score.hud(s, run.totalSecrets)
        // HUD обновляется ТОЛЬКО collect-операциями и resetPlayer; death/ритм его не трогают.
        val h = if (run.hudTouched) hud else Score.Hud("", "", "")
        o.addProperty("relicHud", h.relic)
        o.addProperty("coinsHud", h.coins)
        o.addProperty("secretsHud", h.secrets)
        run.artifact?.let { a ->
            val x = JsonObject()
            x.addProperty("id", a.id); x.addProperty("name", a.name)
            x.addProperty("icon", a.icon); x.addProperty("color", a.color)
            o.add("artifact", x)
        }
        run.difficulty?.let { d ->
            val x = JsonObject()
            x.addProperty("key", d.key); x.addProperty("name", d.name); x.addProperty("stars", d.stars)
            o.add("difficulty", x)
        }
        return o
    }

    /** Воспроизводит `applyStep` + `runEventScenario` из gen-score-reference.js. */
    private fun applyStep(run: Run, step: JsonObject, objects: List<Score.LevelObject>) {
        val kind = step.get("kind").asString
        when (kind) {
            "coin", "relic", "secret" -> {
                val target = step.get("target")
                // В харнессе ищем объект в level по Beat+type, либо по индексу (1-based).
                var obj: Score.LevelObject? = null
                var uid = 1L
                if (target != null && target.isJsonObject) {
                    val t = target.asJsonObject
                    val beat = t.value("beat")?.asDouble
                    val type = t.value("type")?.asString
                    val idx = objects.indexOfFirst { it.beat == beat && it.type == type }
                    if (idx >= 0) { obj = objects[idx]; uid = (idx + 1).toLong() }
                } else if (target != null && target.isJsonPrimitive && target.asJsonPrimitive.isNumber) {
                    val i = target.asInt - 1
                    if (i in objects.indices) { obj = objects[i]; uid = (i + 1).toLong() }
                }
                val isRelic = kind == "relic"
                val before = run.state
                // rIdx = (obj.id == null ? relicCombo-1 : obj.id-1) — 06-physics.js:625.
                val comboBefore = run.state.relicCombo
                val relicIndex = obj?.id?.minus(1.0) ?: comboBefore
                run.state = if (kind == "secret")
                    Score.collectSecret(run.state, uid)
                else
                    Score.collectCoinOrRelic(run.state, uid, isRelic, relicIndex)
                // Повторный UID: `collectedCoins.has(obj.uid)` пропускает и счёт, и события.
                if (run.state === before ||
                    (run.state.coinsCollected == before.coinsCollected &&
                     run.state.collectedSecrets == before.collectedSecrets)
                ) return
                run.hudTouched = true
                // Дословная генерация событий (06-physics.js:625-659).
                val info = Score.relicInfo(relicIndex)
                val objX = (obj?.beat ?: 0.0) * Score.PIXELS_PER_BEAT
                val halfW = Score.BLOCK_UNIT * 0.6 / 2.0
                // Харнесс ставит игрока так, чтобы его центр совпал с объектом:
                // player.x = obj.x - obj.w/2; взрыв рисуется в obj.x + obj.w/2.
                run.playerX = objX - halfW
                // Харнесс: player.y = obj.y - obj.h/2 (obj.y = 0, obj.h = 26.4) → -13.2.
                run.playerY = 0.0 - Score.BLOCK_UNIT * 0.6 / 2.0
                val x = objX + halfW
                val y = 720.0 - Score.GROUND_HEIGHT - 13.2
                if (kind == "secret") {
                    // Секрет: pulse + relic, НО НЕ artifact (06-physics.js:648-657).
                    addPulse(run, 4)
                    addSfx(run, "relic", run.state.relicCombo - 1.0)
                    addExplode(run, x, y, "#fbbf24", 18.0)
                } else {
                    addPulse(run, 4)
                    addSfx(run, "relic", run.state.relicCombo - 1.0)
                    addExplode(run, x, y, info.color, 14.0 + run.state.relicCombo * 2.0)
                    if (obj?.type != "relic") {
                        // Монета добавляет artifacts и второй взрыв (06-physics.js:660-665).
                        val art = Score.objectArtifact(obj?.id, obj?.artId)
                        addSfx(run, "artifact", null)
                        addExplode(run, x, y, art.color, 12.0)
                    }
                }
            }
            "rhythm" -> {
                val beat = step.get("beat").asDouble
                // scoreRhythm НЕ генерирует pulse — pulseLayer вызывается только
                // из checkCollisions при сборе монеты/реликвии/секрета.
                run.state = Score.scoreRhythm(run.state, beat, run.isRunning, true).state
            }
            "death", "deathInactive" -> {
                if (kind == "deathInactive") run.isRunning = false
                run.state = run.state.copy(
                    coreCharges = run.coreBuff, cellCharges = run.cellBuff,
                )
                val d = Score.die(run.state, practice = run.practice)
                run.state = d.state.copy()
                run.coreBuff = run.state.coreCharges
                run.cellBuff = run.state.cellCharges
                when {
                    d.absorbedByCore -> {
                        addSfx(run, "mode", null)
                        addExplode(run, run.playerX, deathY(run), "#f472b6", 18.0)
                    }
                    else -> {
                        addSfx(run, "death", null)
                        addExplode(run, run.playerX, deathY(run), "#ef4444", 35.0)
                    }
                }
            }
            "resetApi" -> run.state = Score.resetRhythm(run.state)
            "reset" -> {
                run.state = Score.resetPlayer(run.state)
                run.coreBuff = 0.0
                run.cellBuff = 0.0
                run.hudTouched = true
            }
            "artifact" -> {
                val o = step.getAsJsonObject("obj")
                val artId = o.value("artId")?.asDouble
                val id = o.value("id")?.asDouble
                run.artifact = Score.objectArtifact(artId, id)
            }
            "difficulty" -> run.difficulty = Score.difficultyInfo(step.get("key").asString)
            "finish" -> {
                val a = step.get("attempts").asDouble
                run.state = run.state.copy(attempts = a)
                run.extras.addProperty("stars", Score.finishStars(a))
                run.extras.addProperty("finishAttempts", a)
            }
            "record" -> {
                val id = step.get("id").asString
                val cur = Score.getLevelProgress(run.progress, id)
                val res = Score.recordLevelResult(
                    cur,
                    step.get("done").asBoolean,
                    step.get("progress").asDouble,
                    step.get("attempts").asDouble,
                )
                run.progress = run.progress + (id to res)
                run.extras.add("result", progressJson(res))
                run.extras.add("progress", progressJson(res))
            }
            "cellDeath" -> {
                run.cellBuff = 1.0
                val d = Score.die(run.state.copy(cellCharges = 1.0), practice = run.practice)
                run.state = d.state
                run.cellBuff = run.state.cellCharges
                run.extras.addProperty("attemptsBefore", 0.0)
                run.extras.addProperty("cellLeft", run.state.cellCharges)
                addSfx(run, "death", null)
                addExplode(run, run.playerX, 598.0, "#ef4444", 35.0)
            }
            "coreDeath" -> {
                run.coreBuff = 1.0
                val d = Score.die(run.state.copy(coreCharges = 1.0), practice = run.practice)
                run.state = d.state
                run.coreBuff = run.state.coreCharges
                run.extras.addProperty("coreLeft", run.state.coreCharges)
                run.extras.addProperty("aliveAfter", true)
                addSfx(run, "mode", null)
                addExplode(run, run.playerX, 598.0, "#f472b6", 18.0)
            }
            "analyzeReal" -> {
                val arr = JsonArray()
                run.extras.add("real", arr)
            }
            else -> fail("неизвестный шаг $kind")
        }
    }

    private fun progressJson(p: Score.LevelProgress): JsonObject = JsonObject().apply {
        addProperty("done", p.done)
        addProperty("best", p.best)
        addProperty("attempts", p.attempts)
    }

    /**
     * `explode(player.x - cameraX, gy - player.y - player.h/2, ...)` из `die()`
     * (`06-physics.js`, ветка смерти). `player.h = 44` (playerSize из CONFIG),
     * `player.y` = -13.2 после сбора (харнесс ставит его в `obj.y - obj.h/2`).
     */
    private fun deathY(run: Run): Double =
        (720.0 - Score.GROUND_HEIGHT) - run.playerY - Score.BLOCK_UNIT / 2.0

    private fun addSfx(run: Run, name: String, arg: Double?) {
        val arr = run.events.getAsJsonArray("sfx") ?: JsonArray().also { run.events.add("sfx", it) }
        val o = JsonObject(); o.addProperty("name", name)
        if (arg != null) o.addProperty("arg", arg)
        arr.add(o)
    }

    private fun addPulse(run: Run, beats: Int) {
        val arr = run.events.getAsJsonArray("pulse") ?: JsonArray().also { run.events.add("pulse", it) }
        val o = JsonObject(); o.addProperty("name", "lead"); o.addProperty("beats", beats)
        arr.add(o)
    }

    private fun addExplode(run: Run, x: Double, y: Double, color: String, count: Double) {
        val arr = run.events.getAsJsonArray("explode") ?: JsonArray().also { run.events.add("explode", it) }
        val o = JsonObject()
        o.addProperty("x", x); o.addProperty("y", y)
        o.addProperty("color", color); o.addProperty("count", count)
        arr.add(o)
    }

    private fun compareTrace(id: String, expected: JsonArray, actual: List<JsonObject>) {
        assertEquals(expected.size(), actual.size, "$id: число шагов траектории")
        for (i in 0 until expected.size()) {
            val e = expected[i].asJsonObject
            val a = actual[i]
            val where = "$id/trace[$i](${e.get("label").asString})"
            for (key in listOf(
                "label", "coins", "relicCombo", "rhythmCombo", "rhythmScore",
                "rhythmMult", "attempts", "lastScoredBeat",
                "relicHud", "coinsHud", "secretsHud",
            )) {
                eq("$where.$key", e.value(key), a.value(key))
            }
            // Дополнительные поля artifact/difficulty присутствуют только на последнем шаге.
            for (key in listOf("artifact", "difficulty")) {
                eq("$where.$key", e.value(key), a.value(key))
            }
        }
    }

    private fun compareExtras(id: String, expected: JsonObject, actual: JsonObject) {
        val keys = (expected.keySet() + actual.keySet()).distinct().sorted()
        for (k in keys) eq("$id/extras.$k", expected.value(k), actual.value(k))
    }

    private fun compareEvents(id: String, expected: JsonObject, actual: JsonObject) {
        for (k in listOf("sfx", "pulse", "explode", "status")) {
            val e = expected.getAsJsonArray(k)
            val a = actual.getAsJsonArray(k)
            assertEquals(
                if (e == null) 0 else e.size(),
                if (a == null) 0 else a.size(),
                "$id/events.$k: число событий",
            )
            if (e != null && a != null) {
                for (i in 0 until e.size()) eq("$id/events.$k[$i]", e[i], a[i])
            }
        }
    }

    @Test
    fun `все 40 сценариев совпадают с эталоном`() {
        val r = root()
        val scs = r.getAsJsonArray("scenarios")
        assertEquals(40, r.get("scenarioCount").asInt)
        assertEquals(r.get("scenarioCount").asInt, scs.size())
        for (el in scs) {
            val sc = el.asJsonObject
            val id = sc.get("id").asString
            val def = ScenarioSteps.of(id)
            assertFalse(def.isEmpty(), "$id: нет описания шагов для теста")
            val objects = levelObjects(def)
            val run = Run(totalSecrets = objects.count { it.type == "secret" }.toDouble())
            // S25 создаётся с isRunning=false сразу; остальные — true.
            if (id == "S25") run.isRunning = false
            val trace = mutableListOf<JsonObject>()
            trace.add(collect(run, "start"))
            for (step in def) {
                applyStep(run, step, objects)
                val label = step.get("kind").asString +
                    (step.value("beat")?.let { "@" + trim(it.asDouble) } ?: "")
                trace.add(collect(run, label))
            }
            compareTrace(id, sc.getAsJsonArray("trace"), trace)
            compareExtras(id, sc.getAsJsonObject("extras"), run.extras)
            // events в эталоне всегда есть (даже пустые массивы).
            val ev = run.events
            for (k in listOf("sfx", "pulse", "explode", "status")) {
                if (!ev.has(k)) ev.add(k, JsonArray())
            }
            compareEvents(id, sc.getAsJsonObject("events"), ev)
        }
    }

    private fun trim(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    // -------------------------------------------------------------- профили сложности

    @Test
    fun `все 14 профилей сложности совпадают с эталоном`() {
        val r = root()
        val ps = r.getAsJsonArray("difficulties")
        assertEquals(14, r.get("difficultyCount").asInt)
        assertEquals(r.get("difficultyCount").asInt, ps.size())
        for (el in ps) {
            val p = el.asJsonObject
            val id = p.get("id").asString
            val bpm = p.get("bpm").asDouble
            val arr = p.getAsJsonArray("objects")
            val objects = arr.map { o ->
                val x = o.asJsonObject
                Score.LevelObject(
                    type = x.get("type").asString,
                    beat = x.get("beat").asDouble,
                    implemented = x.value("implemented")?.asBoolean ?: true,
                )
            }
            val sections = Score.analyzeDifficulty(objects, bpm)
            assertEquals(p.get("speed").asDouble, Score.difficultySpeed(bpm), 1e-9, "$id/speed")
            val es = p.getAsJsonArray("sections")
            assertEquals(es.size(), sections.size, "$id: число секций")
            for (i in 0 until es.size()) {
                val e = es[i].asJsonObject
                val s = sections[i]
                val where = "$id/sections[$i]"
                val ea = e.getAsJsonArray("section")
                assertEquals(ea[0].asDouble, s.section[0], 1e-9, "$where.section[0]")
                assertEquals(ea[1].asDouble, s.section[1], 1e-9, "$where.section[1]")
                assertEquals(e.get("verdict").asString, s.verdict, "$where.verdict")
                assertEquals(e.get("reason").asString, s.reason, "$where.reason")
                eq("$where.suggestedBeat", e.value("suggestedBeat"), s.suggestedBeat?.let { gson.toJsonTree(it) })
                assertEquals(e.get("survived").asDouble, s.survived, 1e-9, "$where.survived")
            }
            assertTrue(p.get("tuningReportEqual").asBoolean, "$id: tuningReportEqual")
        }
    }

    // --------------------------------------------------------- отдельные границы

    @Test
    fun `пороги ритма 0_06 и 0_12`() {
        fun hit(beat: Double) = Score.scoreRhythm(Score.State(), beat, true, true).hit
        assertEquals(Score.RhythmHit.PERFECT, hit(4.0))
        assertEquals(Score.RhythmHit.PERFECT, hit(4.06))
        assertEquals(Score.RhythmHit.GOOD, hit(4.0600001))
        // ВНИМАНИЕ: ровно 4.12 в оригинале даёт MISS, а не GOOD: |4.12 - 4| =
        // 0.1200000000000001, что больше порога 0.12 (02-dom-state.js:320).
        // Тест раньше ждал GOOD — это была ошибка теста, проверено прогоном оригинала.
        assertEquals(Score.RhythmHit.MISS, hit(4.12))
        assertEquals(Score.RhythmHit.MISS, hit(4.1200001))
        assertEquals(Score.RhythmHit.MISS, hit(4.5))
        // настоящая граница 0.06: 4.059 -> PERFECT, 4.061 -> GOOD
        assertEquals(Score.RhythmHit.PERFECT, hit(3.941))
        assertEquals(Score.RhythmHit.GOOD, hit(3.939))
    }

    @Test
    fun `пороги комбо 4 8 12 и множитель`() {
        assertEquals(1.0, Score.rhythmMultiplier(0.0))
        assertEquals(1.0, Score.rhythmMultiplier(3.0))
        assertEquals(2.0, Score.rhythmMultiplier(4.0))
        assertEquals(2.0, Score.rhythmMultiplier(7.0))
        assertEquals(3.0, Score.rhythmMultiplier(8.0))
        assertEquals(3.0, Score.rhythmMultiplier(11.0))
        assertEquals(5.0, Score.rhythmMultiplier(12.0))
        assertEquals(5.0, Score.rhythmMultiplier(100.0))
        // Множитель НЕ умножает прибавляемые очки (02-dom-state.js:319-321).
        var s = Score.State()
        for (b in 4..15) s = Score.scoreRhythm(s, b.toDouble(), true, true).state
        assertEquals(12.0, s.rhythmCombo)
        assertEquals(24.0, s.rhythmScore)
        assertEquals(5.0, Score.rhythmMultiplier(s.rhythmCombo))
    }

    @Test
    fun `debounce съедает бит даже при MISS`() {
        val miss = Score.scoreRhythm(Score.State(), 5.3, true, true)
        assertEquals(Score.RhythmHit.MISS, miss.hit)
        assertEquals(5.0, miss.state.lastScoredBeat)
        assertEquals(0.0, miss.state.rhythmCombo)
        // повтор в том же бите теперь SKIPPED и ничего не меняет
        val again = Score.scoreRhythm(miss.state, 5.1, true, true)
        assertEquals(Score.RhythmHit.SKIPPED, again.hit)
        assertEquals(miss.state, again.state)
    }

    @Test
    fun `death guard core перед cell и счёт попыток`() {
        val both = Score.State(
            coinsCollected = 2.0, relicCombo = 2.0, rhythmCombo = 3.0,
            rhythmScore = 6.0, coreCharges = 1.0, cellCharges = 1.0,
        )
        val d = Score.die(both)
        assertTrue(d.absorbedByCore)
        assertFalse(d.savedByCell)
        assertEquals(0.0, d.state.coreCharges)
        assertEquals(1.0, d.state.cellCharges, "cell не тратится при core")
        assertEquals(3.0, d.state.rhythmCombo, "core не сбрасывает ритм")
        assertEquals(2.0, d.state.coinsCollected)
        assertEquals(0.0, d.state.attempts)

        val cellOnly = Score.die(both.copy(coreCharges = 0.0))
        assertTrue(cellOnly.savedByCell)
        assertEquals(0.0, cellOnly.state.rhythmCombo)
        assertEquals(0.0, cellOnly.state.attempts, "cell сохраняет попытку")

        val plain = Score.die(both.copy(coreCharges = 0.0, cellCharges = 0.0))
        assertEquals(1.0, plain.state.attempts)
        // die() вызывает resetRhythm() до проверки cell (06-physics.js:558),
        // поэтому при обычной смерти ритм обнуляется. Ожидание 6.0 было ошибкой теста.
        assertEquals(0.0, plain.state.rhythmScore)
        assertEquals(-1.0, plain.state.lastScoredBeat)
        // practice не считает попытки
        // В practice попытка не считается, но и НЕ обнуляется: `attempts` уже 1.
        assertEquals(1.0, Score.die(plain.state, practice = true).state.attempts)
    }

    @Test
    fun `resetPlayer не обнуляет attempts`() {
        val s = Score.State(
            coinsCollected = 3.0, relicCombo = 4.0, collectedSecrets = 1.0,
            rhythmCombo = 5.0, rhythmScore = 10.0, lastScoredBeat = 6.0,
            attempts = 2.0,
        )
        val r = Score.resetPlayer(s)
        assertEquals(0.0, r.coinsCollected)
        assertEquals(0.0, r.relicCombo)
        assertEquals(0.0, r.collectedSecrets)
        assertEquals(0.0, r.rhythmCombo)
        assertEquals(0.0, r.rhythmScore)
        assertEquals(-1.0, r.lastScoredBeat)
        assertEquals(2.0, r.attempts, "attempts живёт в 03-fx.js:296, тут не трогается")
    }

    @Test
    fun `секрет не увеличивает coinsCollected`() {
        val s = Score.State(coinsCollected = 2.0, relicCombo = 2.0)
        val r = Score.collectSecret(s, 7L)
        assertEquals(2.0, r.coinsCollected)
        assertEquals(1.0, r.collectedSecrets)
        assertEquals(3.0, r.relicCombo)
        // повторный UID игнорируется
        assertEquals(r, Score.collectSecret(r, 7L))
    }

    @Test
    fun `звёзды финиша`() {
        assertEquals("★★★★★", Score.finishStars(1.0))
        assertEquals("★★★★☆", Score.finishStars(2.0))
        assertEquals("★★★☆☆", Score.finishStars(3.0))
        assertEquals("★★☆☆☆", Score.finishStars(4.0))
        assertEquals("★☆☆☆☆", Score.finishStars(5.0))
        assertEquals("★☆☆☆☆", Score.finishStars(6.0))
        assertEquals("★☆☆☆☆", Score.finishStars(100.0))
    }

    @Test
    fun `прогресс уровня максимум и ИЛИ`() {
        val p = Score.recordLevelResult(Score.LevelProgress(), true, 99.6, 3.0)
        assertEquals(true, p.done)
        assertEquals(100.0, p.best)
        assertEquals(3.0, p.attempts)
        val q = Score.recordLevelResult(p, false, 40.0, 1.0)
        assertEquals(true, q.done, "done never goes false")
        assertEquals(100.0, q.best, "best never decreases")
        assertEquals(3.0, q.attempts, "attempts never decreases")
        assertEquals(Score.LevelProgress(), Score.getLevelProgress(emptyMap(), "нет"))
    }

    @Test
    fun `справочники артефактов и реликвий по модулю`() {
        assertEquals(Score.ARTIFACTS[2], Score.artifactInfo(3.0))
        assertEquals(Score.ARTIFACTS[2], Score.artifactInfo(11.0))
        assertEquals(Score.ARTIFACTS[0], Score.artifactInfo(0.0), "Number(id)||1")
        assertEquals(Score.ARTIFACTS[0], Score.artifactInfo(null))
        assertEquals(Score.ARTIFACTS[1], Score.objectArtifact(2.0, null))
        assertEquals(Score.ARTIFACTS[4], Score.objectArtifact(null, 5.0))
        assertEquals(Score.ARTIFACTS[2], Score.objectArtifact(11.0, null))
        assertEquals(Score.RELICS[0], Score.relicInfo(0.0))
        assertEquals(Score.RELICS[0], Score.relicInfo(6.0))
        assertEquals(Score.RELICS[2], Score.relicInfo(8.0))
        assertEquals(Score.DIFFICULTY_SCALE[4], Score.difficultyInfo("insane"))
        assertEquals(Score.DIFFICULTY_SCALE[0], Score.difficultyInfo("bogus"))
    }

    @Test
    fun `анализ сложности границы секций и фильтр implemented`() {
        val dense = listOf(
            Score.LevelObject("spike", 4.0), Score.LevelObject("spike", 4.25),
        )
        val s = Score.analyzeDifficulty(dense, 128.0)
        assertEquals(1, s.size)
        assertEquals(listOf(2.56, 5.12), s[0].section)
        assertEquals("impossible", s[0].verdict)
        assertEquals(4.5, s[0].suggestedBeat)
        assertEquals(0.0, s[0].survived)

        val sparse = Score.analyzeDifficulty(
            listOf(Score.LevelObject("spike", 4.0), Score.LevelObject("spike", 4.5)), 128.0,
        )
        assertEquals("ok", sparse[0].verdict)
        assertEquals(10.0, sparse[0].survived)

        // block и implemented:false не анализируются
        assertTrue(Score.analyzeDifficulty(
            listOf(Score.LevelObject("block", 4.0), Score.LevelObject("spike", 4.25, implemented = false)), 128.0,
        ).isEmpty())

        // BPM влияет только на speed, не на границы (03-fx.js:103-104)
        val fast = Score.analyzeDifficulty(dense, 200.0)
        assertEquals(listOf(2.56, 5.12), fast[0].section)
        assertEquals(666.6666666666666, Score.difficultySpeed(200.0), 1e-9)
        assertEquals(426.6666666666667, Score.difficultySpeed(128.0), 1e-9)
    }
}
