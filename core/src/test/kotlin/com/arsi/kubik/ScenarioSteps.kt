package com.arsi.kubik

import com.google.gson.JsonObject

/**
 * Точные шаги 40 сценариев из `tools/score/gen-score-reference.js`.
 * Эталон хранит только траекторию, поэтому шаги дублируются здесь дословно,
 * чтобы тест проигрывал те же события и сравнивал ВСЕ поля.
 */
object ScenarioSteps {

    private fun step(kind: String, vararg kv: Pair<String, Any>): JsonObject = JsonObject().apply {
        addProperty("kind", kind)
        kv.forEach { (k, v) ->
            when (v) {
                is Double -> addProperty(k, v)
                is Long -> addProperty(k, v)
                is Int -> addProperty(k, v)
                is Boolean -> addProperty(k, v)
                // БЕЗ этой ветки цель-объект превращалась в строку: `target` был
                // строкой, объект уровня не находился, взрыв получал x = obj.w/2
                // при objX = 0 (S01: 13.2 вместо 413.2). Живой баг теста, найден 18.12.
                is JsonObject -> add(k, v)
                else -> addProperty(k, v.toString())
            }
        }
    }

    private fun obj(vararg kv: Pair<String, Any>): JsonObject = JsonObject().apply {
        kv.forEach { (k, v) ->
            when (v) {
                is Double -> addProperty(k, v)
                is Long -> addProperty(k, v)
                is Int -> addProperty(k, v)
                is Boolean -> addProperty(k, v)
                is JsonObject -> add(k, v)
                else -> addProperty(k, v.toString())
            }
        }
    }

    fun of(id: String): List<JsonObject> = when (id) {
        "S01" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)))
        "S02" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("coin", "target" to obj("type" to "coin", "beat" to 4.0, "id" to 2.0, "artId" to 2.0)))
        "S03" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("coin", "target" to obj("type" to "coin", "beat" to 4.0, "id" to 2.0, "artId" to 2.0)), step("coin", "target" to obj("type" to "coin", "beat" to 6.0, "id" to 3.0, "artId" to 3.0)))
        "S04" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)))
        "S05" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("relic", "target" to obj("type" to "relic", "beat" to 8.0, "id" to 1.0)))
        "S06" -> listOf(step("relic", "target" to obj("type" to "relic", "beat" to 8.0, "id" to 1.0)), step("relic", "target" to obj("type" to "relic", "beat" to 10.0, "id" to 2.0)))
        "S07" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("relic", "target" to 1.0))
        "S08" -> listOf(step("secret", "target" to obj("type" to "secret", "beat" to 12.0)))
        "S09" -> listOf(step("secret", "target" to obj("type" to "secret", "beat" to 12.0)), step("secret", "target" to obj("type" to "secret", "beat" to 12.0)))
        "S10" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("rhythm", "beat" to 4.0), step("death", "reason" to "spike", "at" to 1.0))
        "S11" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("relic", "target" to obj("type" to "relic", "beat" to 8.0, "id" to 1.0)), step("secret", "target" to obj("type" to "secret", "beat" to 12.0)), step("reset"))
        "S12" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("death", "reason" to "spike", "at" to 1.0))
        "S13" -> listOf(step("rhythm", "beat" to 4.0))
        "S14" -> listOf(step("rhythm", "beat" to 5.1))
        "S15" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.3))
        "S16" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 4.05))
        "S17" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0))
        "S18" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.1), step("rhythm", "beat" to 6.3), step("rhythm", "beat" to 7.0))
        "S19" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("rhythm", "beat" to 6.0), step("rhythm", "beat" to 7.0))
        "S20" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("rhythm", "beat" to 6.0), step("rhythm", "beat" to 7.0), step("rhythm", "beat" to 8.0), step("rhythm", "beat" to 9.0), step("rhythm", "beat" to 10.0), step("rhythm", "beat" to 11.0))
        "S21" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("rhythm", "beat" to 6.0), step("rhythm", "beat" to 7.0), step("rhythm", "beat" to 8.0), step("rhythm", "beat" to 9.0), step("rhythm", "beat" to 10.0), step("rhythm", "beat" to 11.0), step("rhythm", "beat" to 12.0), step("rhythm", "beat" to 13.0), step("rhythm", "beat" to 14.0), step("rhythm", "beat" to 15.0))
        "S22" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("resetApi"))
        "S23" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("rhythm", "beat" to 6.0), step("rhythm", "beat" to 7.0), step("rhythm", "beat" to 8.0), step("rhythm", "beat" to 9.0), step("rhythm", "beat" to 10.0), step("rhythm", "beat" to 11.0), step("death", "reason" to "spike", "at" to 1.0))
        "S24" -> listOf(step("rhythm", "beat" to 4.0), step("death", "reason" to "spike", "at" to 1.0), step("rhythm", "beat" to 6.0))
        "S25" -> listOf(step("rhythm", "beat" to 4.0), step("deathInactive"))
        "S26" -> listOf(step("artifact", "obj" to obj("type" to "coin", "artId" to 3.0)))
        "S27" -> listOf(step("artifact", "obj" to obj("type" to "coin", "id" to 5.0)))
        "S28" -> listOf(step("artifact", "obj" to obj("type" to "coin", "artId" to 11.0)))
        "S29" -> listOf(step("difficulty", "key" to "insane"), step("difficulty", "key" to "bogus"))
        "S30" -> listOf(step("finish", "attempts" to 1.0))
        "S31" -> listOf(step("finish", "attempts" to 2.0))
        "S32" -> listOf(step("finish", "attempts" to 6.0))
        "S33" -> listOf(step("record", "id" to "dust", "done" to true, "progress" to 100.0, "attempts" to 3.0), step("record", "id" to "dust", "done" to false, "progress" to 40.0, "attempts" to 1.0))
        "S34" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("rhythm", "beat" to 4.0), step("coin", "target" to obj("type" to "coin", "beat" to 4.0, "id" to 2.0, "artId" to 2.0)), step("rhythm", "beat" to 5.0), step("relic", "target" to obj("type" to "relic", "beat" to 8.0, "id" to 1.0)), step("secret", "target" to obj("type" to "secret", "beat" to 12.0)), step("rhythm", "beat" to 6.0), step("death", "reason" to "spike", "at" to 1.0), step("reset"))
        "S35" -> listOf(step("rhythm", "beat" to 4.0), step("rhythm", "beat" to 5.0), step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("coin", "target" to obj("type" to "coin", "beat" to 4.0, "id" to 2.0, "artId" to 2.0)), step("secret", "target" to obj("type" to "secret", "beat" to 12.0)))
        "S36" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("coin", "target" to obj("type" to "coin", "beat" to 4.0, "id" to 2.0, "artId" to 2.0)), step("death", "reason" to "spike", "at" to 1.0))
        "S37" -> listOf(step("cellDeath", "at" to 1.0))
        "S38" -> listOf(step("coreDeath", "at" to 1.0))
        "S39" -> listOf(step("analyzeReal"))
        "S40" -> listOf(step("coin", "target" to obj("type" to "coin", "beat" to 2.0, "id" to 1.0, "artId" to 1.0)), step("relic", "target" to obj("type" to "relic", "beat" to 8.0, "id" to 1.0)), step("secret", "target" to obj("type" to "secret", "beat" to 12.0)))
        else -> emptyList()
    }
}
