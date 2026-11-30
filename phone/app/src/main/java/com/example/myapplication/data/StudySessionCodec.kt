package com.example.myapplication.data

import org.json.JSONArray
import org.json.JSONObject

/** Additional phone state coexists with the desktop's index-aligned session payload. */
object StudySessionCodec {
    /** Repair the old phone wire shape without rewriting history or replacing rich desktop fields. */
    fun forDesktopExport(record: JSONObject): JSONObject? {
        val state = decode(record) ?: return null
        val defaults = encode(state)
        fun fillMissing(target: JSONObject, fallback: JSONObject): JSONObject {
            fallback.keys().forEach { key -> if (!target.has(key) || target.isNull(key)) target.put(key, fallback.get(key)) }
            return target
        }
        val result = fillMissing(JSONObject(record.toString()), defaults)
        result.put("filters", fillMissing(result.optJSONObject("filters") ?: JSONObject(), defaults.getJSONObject("filters")))
        listOf("answers", "revealed", "marked").forEach { key ->
            if (result.optJSONObject(key) == null) result.put(key, defaults.getJSONObject(key))
        }
        val questions = result.getJSONArray("questions")
        for (index in 0 until questions.length()) {
            val question = fillMissing(questions.getJSONObject(index), defaults.getJSONArray("questions").getJSONObject(index))
            listOf("choices", "media", "tags").forEach { key -> if (question.optJSONArray(key) == null) question.put(key, JSONArray()) }
            if (question.getJSONArray("choices").length() > 0 && question.optString("stem").isNotBlank()) question.remove("_unloaded")
        }
        return result
    }

    fun encode(state: StudySession): JSONObject {
        val questions = JSONArray()
        val answers = JSONObject()
        val meta = JSONObject()
        val drafts = JSONObject()
        val revealed = JSONObject()
        val marked = JSONObject()
        state.questionIds.forEachIndexed { index, id ->
            questions.put(JSONObject().put("id", id).put("correct", (state.answers[index]?.correctIndex ?: -1) + 1)
                .put("_unloaded", true).put("title", "").put("stem", "").put("choices", JSONArray())
                .put("explanation", "").put("subject_id", 0).put("system_id", 0)
                .put("subject", "").put("system", "").put("system_group", "").put("system_detail", "")
                .put("tags", JSONArray()).put("media", JSONArray()))
            if (state.revealFeedback(index)) revealed.put(index.toString(), true)
            if (id in state.markedIds) marked.put(index.toString(), true)
        }
        state.answers.forEach { (index, answer) ->
            answers.put(index.toString(), answer.choiceIndex)
            meta.put(index.toString(), JSONObject().put("qid", state.questionIds[index])
                .put("choiceIndex", answer.choiceIndex).put("correctIndex", answer.correctIndex)
                .put("answeredAt", answer.answeredAt))
        }
        state.drafts.forEach { (index, choice) -> drafts.put(index.toString(), choice) }
        val nowMs = java.lang.System.currentTimeMillis()
        val remainingSec = (state.remainingMs(nowMs) + 999L) / 1000L
        val filter = state.filters
        val filters = JSONObject().put("subject", filter.subject).put("systemGroup", filter.systemGroup)
            .put("system", filter.system).put("query", filter.query).put("tag", filter.tag).put("sort", filter.sort)
            .put("subjects", JSONArray(filter.subjectIds.toList())).put("systems", JSONArray(filter.systemIds.toList()))
            .put("subjectNames", JSONArray(filter.subjectNames)).put("systemNames", JSONArray(filter.systemNames))
            .put("pool", filter.pool).put("imagesOnly", filter.imagesOnly)
        return JSONObject().put("id", state.id).put("db", SyncManager.desktopBankKey(state.bank))
            .put("mode", if (state.isTimed) "exam" else "tutor").put("origin", "phone")
            .put("usageVersion", 2).put("createdAt", state.createdAt).put("updatedAt", state.updatedAt)
            .put("completedAt", state.completedAt).put("questions", questions).put("answers", answers)
            .put("answerMeta", meta).put("currentIndex", state.currentIndex).put("draftAnswers", drafts)
            .put("current", state.currentIndex).put("filters", filters).put("revealed", revealed).put("marked", marked)
            .put("trackedPrep", true).put("phoneStateUpdatedAt", state.updatedAt)
            .put("durationMs", state.durationMs).put("elapsedMs", state.elapsedMs)
            .put("runningSinceMs", state.runningSinceMs).put("markedQuestionIds", JSONArray(state.markedIds.toList()))
            .also { json -> if (state.isTimed) {
                json.put("examTotalSec", state.durationMs / 1000L).put("timeRemainingSec", remainingSec)
                    .put("examTimeRemainingSec", remainingSec).put("timerSavedAt", java.time.Instant.ofEpochMilli(nowMs).toString())
                    .put("examPaused", !state.isCompleted && state.runningSinceMs == 0L).put("examLocked", false)
            } }
    }

    fun decode(json: JSONObject): StudySession? {
        val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
        val bank = phoneStudyBankKey(json.optString("db").ifBlank { "step2" })
        val questionArray = json.optJSONArray("questions") ?: return null
        if (questionArray.length() == 0) return null
        val ids = (0 until questionArray.length()).map { index ->
            questionArray.optJSONObject(index)?.optInt("id", -1)?.takeIf { it > 0 } ?: return null
        }
        val updated = json.optString("updatedAt").ifBlank { json.optString("createdAt") }
        val phoneSnapshot = json.has("currentIndex") && (!json.has("phoneStateUpdatedAt") || json.optString("phoneStateUpdatedAt") == updated)
        val answers = mutableMapOf<Int, StudyAnswer>()
        val rawAnswers = json.optJSONObject("answers") ?: JSONObject()
        val meta = json.optJSONObject("answerMeta") ?: JSONObject()
        rawAnswers.keys().forEach { key ->
            val index = key.toIntOrNull()
            val choice = rawAnswers.optInt(key, -1)
            if (index != null && index in ids.indices && choice >= 0) {
                val answerMeta = meta.optJSONObject(key)
                // A mismatched qid is a corrupt record, never apply it to another question.
                if (answerMeta == null || answerMeta.optInt("qid", ids[index]) == ids[index]) {
                    answers[index] = StudyAnswer(choice,
                        answerMeta?.optInt("correctIndex", -1)?.takeIf { it >= 0 }
                            ?: ((questionArray.optJSONObject(index)?.optInt("correct", 0) ?: 0) - 1),
                        answerMeta?.optString("answeredAt").orEmpty().ifBlank { updated })
                }
            }
        }
        val drafts = mutableMapOf<Int, Int>()
        val rawDrafts = json.optJSONObject("draftAnswers") ?: JSONObject()
        rawDrafts.keys().forEach { key ->
            val index = key.toIntOrNull()
            val choice = rawDrafts.optInt(key, -1)
            if (index != null && index in ids.indices && choice >= 0 && (phoneSnapshot || index !in answers)) drafts[index] = choice
        }
        val marked = json.optJSONArray("markedQuestionIds") ?: JSONArray()
        val mode = json.optString("mode").ifBlank { "tutor" }
        val timed = mode == "exam" || mode == "timed"
        val finished = json.optString("completedAt").takeUnless { it == "null" }.orEmpty()
        val durationMs = if (phoneSnapshot) json.optLong("durationMs", if (timed) ids.size * 90_000L else 0L)
            else if (timed) json.optLong("examTotalSec", ids.size * 90L) * 1000L else 0L
        val remainingMs = json.optLong("timeRemainingSec", json.optLong("examTimeRemainingSec", durationMs / 1000L)) * 1000L
        val runningSince = if (phoneSnapshot) json.optLong("runningSinceMs", 0L) else if (timed && finished.isBlank() && !json.optBoolean("examPaused", false) && (json.has("timeRemainingSec") || json.has("examTimeRemainingSec"))) {
            runCatching { java.time.Instant.parse(json.optString("timerSavedAt").ifBlank { updated }).toEpochMilli() }.getOrDefault(0L)
        } else 0L
        val remoteMarked = json.optJSONObject("marked") ?: JSONObject()
        val markedIds = if (phoneSnapshot || !json.has("marked")) (0 until marked.length()).map { marked.optInt(it, -1) }.filter { it > 0 }.toSet()
            else ids.indices.filter { remoteMarked.optBoolean(it.toString(), false) }.map { ids[it] }.toSet()
        val filters = json.optJSONObject("filters") ?: JSONObject()
        fun strings(key: String): List<String> = filters.optJSONArray(key)?.let { array -> (0 until array.length()).map { array.optString(it) } }.orEmpty()
        fun ints(key: String): Set<Int> = filters.optJSONArray(key)?.let { array -> (0 until array.length()).map { array.optInt(it) }.toSet() }.orEmpty()
        return StudySession(id, bank, mode, ids, json.optString("createdAt"), updated,
            completedAt = finished,
            currentIndex = json.optInt(if (phoneSnapshot) "currentIndex" else "current", ids.indices.firstOrNull { it !in answers } ?: 0).coerceIn(ids.indices),
            answers = answers, drafts = drafts,
            durationMs = durationMs.coerceAtLeast(0L),
            elapsedMs = (if (phoneSnapshot) json.optLong("elapsedMs", 0L) else durationMs - remainingMs).coerceAtLeast(0L),
            runningSinceMs = runningSince.coerceAtLeast(0L),
            markedIds = markedIds,
            filters = StudyFilters(filters.optString("subject"), filters.optString("systemGroup"), filters.optString("system"),
                filters.optString("query"), filters.optString("tag"), filters.optString("sort", "random"),
                ints("subjects"), ints("systems"), strings("subjectNames"), strings("systemNames"),
                filters.optString("pool", "all"), filters.optBoolean("imagesOnly", false)))
    }
}
