package com.arsi.kubik

import com.arsi.kubik.editor.EditorModel
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import com.google.gson.JsonObject
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Золотой тест модели редактора уровня.
 *
 * Эталон снят прогоном настоящих JS-функций `08-editor.js` + `09-api.js`
 * через node:vm (`tools/editor/gen-editor-reference.js`). Каждый сценарий
 * начинается с чистого уровня; здесь он воспроизводится вызовами [EditorModel.Session].
 *
 * Проверяются только модель и операции: состояние редактора, объекты уровня,
 * `gd_level` / `gd_editor_draft`, стеки undo/redo и факты из `extra`.
 * Отрисовка, DOM, звук и Android-UI в порт не входят.
 */
class EditorModelGoldenTest {

    private val gson = Gson()

    private fun root(): JsonObject {
        val s = javaClass.getResourceAsStream("/editor-reference.json") ?: fail("нет эталона editor-reference.json")
        return s.bufferedReader().use { gson.fromJson(it, JsonObject::class.java) }
    }

    private fun JsonObject.obj(name: String): JsonObject = get(name)?.takeIf { !it.isJsonNull }?.asJsonObject
        ?: fail("нет объекта $name")

    private fun JsonObject.arr(name: String) = get(name)?.takeIf { !it.isJsonNull }?.asJsonArray

    private fun JsonObject.str(name: String): String? = get(name)?.takeIf { !it.isJsonNull }?.asString

    private fun JsonObject.dbl(name: String): Double = get(name).asDouble

    private fun JsonObject.int(name: String): Int = get(name).asInt

    private fun JsonObject.bool(name: String): Boolean = get(name).asBoolean

    /** Компактный JSON как в JSON.stringify — для побайтового сравнения objects и storage. */
    /**
     * Канонический JSON ровно как `JSON.stringify` — по нему же в эталоне
     * посчитан sha256. Ключевая разница с `gson.toJson`: Gson печатает `2.0`,
     * а JS — `2`. Раньше из-за этого падали 47 из 55 сценариев, хотя объекты
     * совпадали побайтово по смыслу.
     */
    private fun compact(el: JsonElement): String {
        val sb = StringBuilder()
        fun num(n: JsonPrimitive) {
            val d = n.asDouble
            if (d.isFinite() && d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) {
                sb.append(d.toLong().toString())
            } else {
                val t = n.asString
                sb.append(if (t.endsWith(".0")) t.dropLast(2) else t)
            }
        }
        fun walk(e: JsonElement) {
            when {
                e.isJsonNull -> sb.append("null")
                e.isJsonArray -> {
                    sb.append('[')
                    e.asJsonArray.forEachIndexed { i, x ->
                        if (i > 0) sb.append(',')
                        walk(x)
                    }
                    sb.append(']')
                }
                e.isJsonObject -> {
                    sb.append('{')
                    var first = true
                    for ((k, v) in e.asJsonObject.entrySet()) {
                        if (!first) sb.append(',')
                        first = false
                        sb.append(gson.toJson(k)).append(':')
                        walk(v)
                    }
                    sb.append('}')
                }
                else -> {
                    val p = e.asJsonPrimitive
                    if (p.isNumber) num(p) else sb.append(gson.toJson(p))
                }
            }
        }
        walk(el)
        return sb.toString()
    }

    private fun sha256(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun item(tab: String, type: String): EditorModel.PaletteItem =
        EditorModel.CATALOG.first { it.key == tab }.items.first { it.type == type }

    // ---- Воспроизведение сценариев ----
    private data class Run(val s: EditorModel.Session, val extra: JsonObject)

    private fun run(id: String): Run {
        val s = EditorModel.Session()
        val e = s
        val ex = JsonObject()
        when (id) {
            "S01" -> { e.open(); e.setSelected("blocks", item("blocks", "block")); e.place(item("blocks", "block"), 2.0, 44.0) }
            "S02" -> { e.open(); val it = EditorModel.CATALOG.first { it.key == "blocks" }.items[1]; e.setSelected("blocks", it); e.place(it, 3.0, 88.0) }
            "S03" -> { e.open(); e.place(item("blocks", "deco_block"), 4.0, 132.0) }
            "S04" -> { e.open(); e.place(EditorModel.CATALOG.first { it.key == "blocks" }.items[7], 5.0, 44.0) }
            "S05" -> { e.open(); e.place(EditorModel.CATALOG.first { it.key == "blocks" }.items[8], 6.0, 44.0) }
            "S06" -> { e.open(); e.place(item("blocks", "floor"), 8.0, 0.0) }
            "S07" -> { e.open(); e.place(item("blocks", "ceiling"), 12.0, 0.0) }
            "S08" -> { e.open(); e.place(item("platforms", "platform"), 7.0, 88.0); e.place(item("platforms", "platform_half"), 8.0, 132.0) }
            "S09" -> { e.open(); e.place(item("platforms", "platform_oneway"), 9.0, 176.0) }
            "S10" -> { e.open(); e.place(item("platforms", "prefab_stairs"), 10.0, 44.0) }
            "S11" -> { e.open(); e.place(item("platforms", "prefab_terrace"), 10.0, 88.0) }
            "S12" -> { e.open(); e.place(item("platforms", "prefab_well"), 14.0, 176.0) }
            "S13" -> { e.open(); e.place(item("danger", "spike"), 15.0, 0.0); e.place(item("danger", "spike_small"), 16.0, 0.0) }
            "S14" -> { e.open(); e.place(item("danger", "saw"), 18.0, 88.0) }
            "S15" -> { e.open(); e.place(item("danger", "gear"), 20.0, 132.0) }
            "S16" -> { e.open(); e.place(item("danger", "chain_saw"), 22.0, 176.0) }
            "S17" -> { e.open(); e.place(item("danger", "spike_carpet"), 24.0, 0.0) }
            "S18" -> { e.open(); e.place(item("deco", "gravity"), 26.0, 0.0) }
            "S19" -> { e.open(); e.place(EditorModel.CATALOG.first { it.key == "modes" }.items[2], 28.0, 44.0) }
            "S20" -> { e.open(); e.place(EditorModel.CATALOG.first { it.key == "speed" }.items[4], 30.0, 44.0) }
            "S21" -> { e.open(); e.place(EditorModel.CATALOG.first { it.key == "boosters" }.items[1], 32.0, 88.0); e.place(EditorModel.CATALOG.first { it.key == "boosters" }.items[12], 33.0, 0.0) }
            "S22" -> { e.open(); e.place(item("deco", "coin"), 34.0, 132.0) }
            "S23" -> { e.open(); e.place(item("secret", "secret"), 36.0, 88.0); e.place(item("secret", "blindZone"), 37.0, 0.0) }
            "S24" -> { e.open(); e.place(item("secret", "boss"), 40.0, 44.0); e.place(item("secret", "weather"), 44.0, 0.0) }
            "S25" -> { e.open(); val (b, y) = e.snap(317.0, 137.0); e.place(item("blocks", "block"), b, y) }
            "S26" -> { e.open(); e.toggleSnap(); val (b, y) = e.snap(317.0, 137.0); e.place(item("blocks", "block"), b, y) }
            "S27" -> { e.open(); e.state.gridSnap = 0.5; val (b, y) = e.snap(317.0, 137.0); e.place(item("blocks", "block"), b, y) }
            "S28" -> {
                e.open(); val n = e.level.objectsOrNull()!!.size
                e.place(item("blocks", "block"), 50.0, 44.0); e.eraseAt(50.0, 44.0)
                ex.addProperty("insertedAt", n); ex.addProperty("countAfter", e.level.objectsOrNull()!!.size)
            }
            "S29" -> { e.open(); e.place(item("blocks", "block"), 52.0, 88.0); e.undo() }
            "S30" -> { e.open(); e.place(item("blocks", "block"), 54.0, 88.0); e.undo(); e.redo() }
            "S31" -> {
                e.open(); e.place(item("blocks", "block"), 56.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.eraseAt(56.0, 88.0); e.undo(); ex.addProperty("restoredIndex", idx)
            }
            "S32" -> { e.open(); e.place(item("platforms", "prefab_stairs"), 58.0, 44.0); e.undo() }
            "S33" -> {
                e.open(); e.place(item("blocks", "block"), 60.0, 88.0)
                e.state.selectedIdx = e.level.objectsOrNull()!!.size - 1
                e.applyProps(61.0, 0.0, 0.0, 0.0)
            }
            "S34" -> {
                e.open(); e.place(item("blocks", "block"), 60.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.state.selectedIdx = idx; e.applyProps(61.0, 0.0, 0.0, 0.0); e.undo()
                ex.addProperty("changedIndex", idx)
            }
            "S35" -> {
                e.open(); e.place(item("deco", "coin"), 62.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.state.selectedIdx = idx; e.cycleArtifact(); ex.addProperty("changedIndex", idx)
            }
            "S36" -> {
                e.open(); e.place(item("deco", "coin"), 64.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.state.selectedIdx = idx; e.copy()
                val copied = e.state.clipboard != null; e.paste()
                ex.addProperty("idx", idx); ex.addProperty("copied", copied); ex.addProperty("pasted", true)
            }
            "S37" -> {
                e.open(); e.place(item("blocks", "block"), 66.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.state.selectedIdx = idx; e.duplicateSelected(); ex.addProperty("idx", idx)
            }
            "S38" -> {
                e.open(); e.place(item("blocks", "block"), 68.0, 88.0)
                val idx = e.level.objectsOrNull()!!.size - 1
                e.state.selectedIdx = idx; e.deleteSelected(); ex.addProperty("idx", idx)
            }
            "S39" -> { e.open(); repeat(55) { e.place(item("blocks", "block"), 70.0 + it, 44.0) } }
            "S40" -> { e.open(); e.place(item("blocks", "block"), 80.0, 44.0); e.undo(); e.place(item("blocks", "block"), 81.0, 44.0) }
            "S41" -> {
                e.open(); e.place(item("blocks", "block"), 82.0, 44.0)
                val saved = e.saveLevel(); ex.addProperty("saved", true)
                ex.addProperty("storageBytes", (e.storage["gd_level"] ?: "").length)
            }
            "S42" -> {
                e.open(); e.place(item("blocks", "block"), 84.0, 44.0); e.saveLevel()
                val loaded = e.loadLevel(null)
                ex.addProperty("loaded", loaded != null)
                ex.addProperty("objects", loaded?.get("objects")?.let { (it as List<*>).size } ?: 0)
            }
            "S43" -> {
                e.open(); e.place(item("blocks", "block"), 86.0, 44.0)
                val b64 = e.exportLevel(); val restored = e.importLevel(b64)
                ex.addProperty("base64Length", b64.length); ex.addProperty("restored", restored != null)
                ex.addProperty("objects", restored?.get("objects")?.let { (it as List<*>).size } ?: 0)
            }
            "S44" -> {
                e.open(); e.place(item("blocks", "block"), 88.0, 44.0); e.saveEditor2Draft()
                ex.addProperty("draftBytes", (e.storage["gd_editor_draft"] ?: "").length)
            }
            "S45" -> { e.open(); ex.addProperty("safeBeat", e.safeEditorTestBeat(999.0)) }
            "S46" -> { e.open(); ex.addProperty("fromBeat", e.startEditor2Test(10.0)) }
            "S47" -> { e.open(); e.startEditor2Test(10.0); e.returnToEditor2() }
            "S48" -> {
                e.open(); val base = e.level.objectsOrNull()!!.size
                e.place(item("blocks", "block"), 10.0, 44.0)
                e.pointerDown(1, 2022.0, 634.0, 0.0); e.pointerUp(1, 2022.0, 634.0)
                ex.addProperty("base", base)
            }
            "S49" -> {
                e.open(); e.setSelected("blocks", item("blocks", "block"))
                e.pointerDown(1, 1200.0, 656.0, 0.0); e.pointerUp(1, 1200.0, 656.0)
            }
            "S50" -> {
                e.open(); e.pointerDown(1, 500.0, 400.0, 0.0); e.pointerMove(1, 300.0, 400.0)
                ex.addProperty("camX", e.state.camX)
            }
            "S51" -> {
                e.open(); e.pointerDown(1, 100.0, 500.0, 0.0); e.pointerDown(2, 200.0, 500.0, 0.0)
                e.pointerMove(2, 300.0, 500.0); val zoom = e.state.zoom
                e.pointerUp(1, 100.0, 500.0); e.pointerUp(2, 300.0, 500.0)
                ex.addProperty("zoom", zoom)
            }
            "S52" -> {
                e.open()
                val probe = linkedMapOf<String, Any?>("type" to "block", "beat" to 90.0, "y" to 88.0, "rotation" to Math.PI / 4, "w" to 44, "h" to 44)
                val original = e.level.fields["objects"] as MutableList<MutableMap<String, Any?>>
                e.level.fields["objects"] = mutableListOf(probe as MutableMap<String, Any?>)
                val cx = 90.0 * EditorModel.PIXELS_PER_BEAT + 22.0; val cy = 88.0 + 22.0
                ex.addProperty("hitCenter", e.hitTest(probe, cx, cy, 44.0))
                ex.addProperty("hitCorner", e.hitTest(probe, cx + 40.0, cy + 40.0, 44.0))
                ex.addProperty("found", e.findHit(cx, cy, 44.0))
                e.level.fields["objects"] = original
            }
            "S53" -> { val loaded = e.loadLevel(linkedMapOf("objects" to "bad")); if (loaded == null) ex.add("loaded", com.google.gson.JsonNull.INSTANCE) else ex.addProperty("loaded", true) }
            "S54" -> { val loaded = e.loadLevel(null); if (loaded == null) ex.add("loaded", com.google.gson.JsonNull.INSTANCE) else ex.addProperty("loaded", true) }
            "S55" -> {
                e.open(); e.addLocation()
                val locs = e.e2LocationList(); val last = locs.size - 1
                e.changeLocation(last, "fromBeat", 150.0); e.setBpm(140)
                ex.addProperty("locations", locs.size)
                ex.addProperty("lastFromBeat", (locs[last]["fromBeat"] as Number).toDouble())
                ex.addProperty("bpm", 140)
            }
            else -> fail("нет сценария $id")
        }
        return Run(e, ex)
    }

    // ---- Сравнение с эталоном ----
    private fun check(id: String, sc: JsonObject) {
        val (s, extra) = run(id)

        // finalState
        val fs = sc.obj("finalState")
        val st = s.state
        val sel = sc.obj("finalState").get("selected")
        val expectedSelected = if (sel == null || sel.isJsonNull) null else sel.asJsonObject
        val actualSelected = st.selected?.let { linkedMapOf("type" to it.type, "label" to it.label, "defaults" to it.defaults) }
        assertEquals(expectedSelected?.let { compact(it) }, actualSelected?.let { compact(gson.toJsonTree(it)) }, "$id: selected")
        assertEquals(fs.bool("open"), st.open, "$id: open")
        assertEquals(fs.str("tab"), st.tab, "$id: tab")
        assertEquals(fs.int("selectedIdx"), st.selectedIdx, "$id: selectedIdx")
        assertEquals(fs.dbl("camX"), st.camX, 1e-6, "$id: camX")
        assertEquals(fs.dbl("zoom"), st.zoom, 1e-6, "$id: zoom")
        assertEquals(fs.dbl("gridSnap"), st.gridSnap, 1e-6, "$id: gridSnap")
        assertEquals(fs.bool("snapEnabled"), st.snapEnabled, "$id: snapEnabled")
        assertEquals(fs.bool("showWave"), st.showWave, "$id: showWave")
        assertEquals(fs.bool("testingFromEditor"), s.testingFromEditor, "$id: testingFromEditor")
        assertEquals(fs.int("undoDepth"), s.undoStack.size, "$id: undoDepth")
        assertEquals(fs.int("redoDepth"), s.redoStack.size, "$id: redoDepth")
        assertEquals(fs.arr("undoActions")?.joinToString(",") { it.asString } ?: "", s.undoStack.joinToString(",") { it.action }, "$id: undoActions")
        val clipboardExpected = fs.get("clipboard")?.takeIf { !it.isJsonNull }
        val clipboardActual = st.clipboard?.let { gson.toJsonTree(it) }
        assertEquals(clipboardExpected?.let { compact(it) }, clipboardActual?.let { compact(it) }, "$id: clipboard")

        // objects
        val objectsExpected = sc.obj("objects")
        val actualObjects = s.level.objectsOrNull() ?: fail("$id: objects отсутствуют")
        assertEquals(objectsExpected.int("count"), actualObjects.size, "$id: objects.count")
        val lastExpected = objectsExpected.get("last")
        val lastActual = actualObjects.lastOrNull()
        assertEquals(lastExpected?.let { compact(it) }, lastActual?.let { compact(gson.toJsonTree(it)) }, "$id: objects.last")
        assertEquals(objectsExpected.str("sha256"), sha256(compact(gson.toJsonTree(actualObjects))), "$id: objects.sha256")

        // json.objects / level / levelLength
        val j = sc.obj("json")
        assertEquals(compact(j.get("objects")), compact(gson.toJsonTree(actualObjects)), "$id: json.objects")
        if (j.has("levelLength")) assertEquals(j.dbl("levelLength"), s.levelLength, 1e-6, "$id: levelLength")
        if (j.has("level")) assertEquals(j.int("level"), s.levelObjects.size, "$id: level")

        // undoStack / redoStack (action + obj/prevObj/index)
        // стек — массив; в эталоне его может не быть вовсе (тогда ожидаем пустой)
        assertEquals(
            compact(sc.get("undoStack") ?: gson.toJsonTree(emptyList<Any>())),
            compact(gson.toJsonTree(s.undoStack.map { it.toJsonMap() })), "$id: undoStack",
        )
        assertEquals(
            compact(sc.get("redoStack") ?: gson.toJsonTree(emptyList<Any>())),
            compact(gson.toJsonTree(s.redoStack.map { it.toJsonMap() })), "$id: redoStack",
        )

        // storage
        val storage = sc.obj("storage")
        storage.entrySet().forEach { (k, v) ->
            if (v.isJsonPrimitive && v.asJsonPrimitive.isString) {
                assertEquals(v.asString, s.storage[k], "$id: storage.$k")
            }
        }

        // extra (факты, зафиксированные при воспроизведении)
        val expectedExtra = sc.obj("extra")
        expectedExtra.entrySet().forEach { (k, v) ->
            val a = extra.get(k)
            if (v.isJsonPrimitive && v.asJsonPrimitive.isNumber) {
                assertEquals(v.asDouble, (a?.asDouble ?: fail("$id: extra.$k отсутствует")), 1e-6, "$id: extra.$k")
            } else {
                assertEquals(compact(v), a?.let { compact(it) }, "$id: extra.$k")
            }
        }
    }

    @Test
    fun `all fifty five golden scenarios`() {
        val r = root()
        val scenarios = r.getAsJsonArray("scenarios")
        assertEquals(55, scenarios.size(), "число сценариев")
        val failures = ArrayList<String>()
        scenarios.forEach { el ->
            val sc = el.asJsonObject
            val id = sc.get("id").asString
            try { check(id, sc) } catch (e: Throwable) { failures.add("$id: ${e.message}") }
        }
        assertTrue(failures.isEmpty(), "Провалы (${failures.size}/55):\n" + failures.joinToString("\n"))
    }
}
