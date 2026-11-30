package com.example.myapplication.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Durable desktop-compatible records. Existing progress is never trimmed. */
object SessionStore {
    private const val PREFS = "medos_qbank_prefs"
    private const val KEY = "qbank_sessions_v1"
    private const val ACTIVE_KEY = "qbank_active_session_v2"
    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun loadAll(context: Context): List<JSONObject> {
        val raw = prefs(context).getString(KEY, "[]")
        if (raw.isNullOrBlank()) return emptyList()
        // Never overwrite malformed storage with a silently empty history.
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }
    private fun timestamp(record: JSONObject): String = record.optString("updatedAt").ifBlank {
        record.optString("completedAt").ifBlank { record.optString("createdAt") }
    }
    private fun epoch(value: String): Long = runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrDefault(0L)
    private fun completed(record: JSONObject): Boolean = record.optString("completedAt").let { it.isNotBlank() && it != "null" }
    private fun serialized(records: List<JSONObject>): String = JSONArray().also { array ->
        records.sortedByDescending { epoch(timestamp(it)) }.forEach { array.put(it) }
    }.toString()

    /** Refuse cross-bank or reordered records: answer positions are part of the desktop contract. */
    internal fun mergeRecord(existing: JSONObject, incoming: JSONObject): JSONObject {
        if (phoneStudyBankKey(existing.optString("db")) != phoneStudyBankKey(incoming.optString("db"))) return existing
        val oldQuestions = existing.optJSONArray("questions") ?: return existing
        val newQuestions = incoming.optJSONArray("questions") ?: return existing
        if (oldQuestions.length() != newQuestions.length()) return existing
        if ((0 until oldQuestions.length()).any { oldQuestions.optJSONObject(it)?.optInt("id") != newQuestions.optJSONObject(it)?.optInt("id") }) return existing
        val newer = epoch(timestamp(incoming)) >= epoch(timestamp(existing))
        val useIncoming = (!completed(existing) && completed(incoming)) || (newer && !(completed(existing) && !completed(incoming)))
        val primary = if (useIncoming) incoming else existing
        val secondary = if (useIncoming) existing else incoming
        val merged = JSONObject(secondary.toString())
        primary.keys().forEach { key -> merged.put(key, primary.get(key)) }
        val answers = JSONObject()
        val meta = JSONObject()
        val answerTimes = mutableMapOf<String, Long>()
        val questions = JSONArray(merged.getJSONArray("questions").toString())
        for (record in listOf(secondary, primary)) {
            val choices = record.optJSONObject("answers") ?: continue
            val details = record.optJSONObject("answerMeta") ?: JSONObject()
            choices.keys().forEach { key ->
                val index = key.toIntOrNull() ?: return@forEach
                if (index !in 0 until questions.length() || choices.optInt(key, -1) < 0) return@forEach
                val candidateMeta = details.optJSONObject(key)
                if (candidateMeta != null && candidateMeta.optInt("qid", questions.getJSONObject(index).optInt("id")) != questions.getJSONObject(index).optInt("id")) return@forEach
                val candidateTime = epoch(candidateMeta?.optString("answeredAt").orEmpty().ifBlank { timestamp(record) })
                val currentTime = answerTimes[key] ?: Long.MIN_VALUE
                if (!answers.has(key) || candidateTime >= currentTime) {
                    answers.put(key, choices.get(key))
                    answerTimes[key] = candidateTime
                    if (candidateMeta != null) meta.put(key, JSONObject(candidateMeta.toString())) else meta.remove(key)
                    val correct = record.optJSONArray("questions")?.optJSONObject(index)?.optInt("correct", 0) ?: 0
                    if (correct > 0) questions.getJSONObject(index).put("correct", correct)
                }
            }
        }
        return merged.put("answers", answers).put("answerMeta", meta).put("questions", questions)
    }

    @Synchronized
    fun upsert(context: Context, session: JSONObject): Boolean {
        val id = session.optString("id")
        if (id.isBlank()) return false
        val records = loadAll(context).toMutableList()
        val index = records.indexOfFirst { it.optString("id") == id }
        if (index < 0) records.add(JSONObject(session.toString()))
        else {
            val merged = mergeRecord(records[index], session)
            if (merged.toString() == records[index].toString()) return false
            records[index] = merged
        }
        check(prefs(context).edit().putString(KEY, serialized(records)).commit()) { "Could not save study progress" }
        return true
    }

    @Synchronized
    fun mergeFrom(context: Context, incoming: JSONArray?): Int {
        if (incoming == null) return 0
        val records = loadAll(context).associateBy { it.optString("id") }.toMutableMap()
        var changed = 0
        for (index in 0 until incoming.length()) {
            val next = incoming.optJSONObject(index) ?: continue
            val id = next.optString("id").takeIf { it.isNotBlank() } ?: continue
            val previous = records[id]
            val merged = if (previous == null) JSONObject(next.toString()) else mergeRecord(previous, next)
            if (previous?.toString() != merged.toString()) { records[id] = merged; changed++ }
        }
        if (changed > 0) check(prefs(context).edit().putString(KEY, serialized(records.values.toList())).commit()) { "Could not merge study progress" }
        return changed
    }

    @Synchronized
    fun asJsonArray(context: Context): JSONArray = JSONArray().also { array ->
        loadAll(context).mapNotNull(StudySessionCodec::forDesktopExport).forEach { array.put(it) }
    }

    /** One atomic commit checkpoints session, active pointer, and genuinely submitted usage. */
    @Synchronized
    fun saveStudy(context: Context, state: StudySession, active: Boolean) {
        require(state.questionIds.isNotEmpty()) { "Cannot save an empty block" }
        val storage = prefs(context)
        val records = loadAll(context).toMutableList()
        val previousActiveId = storage.getString(ACTIVE_KEY, null)
        if (active && previousActiveId != null && previousActiveId != state.id) {
            val previousIndex = records.indexOfFirst { it.optString("id") == previousActiveId }
            if (previousIndex >= 0) StudySessionCodec.decode(records[previousIndex])?.takeUnless { it.isCompleted }?.let { previous ->
                val paused = previous.pause(java.lang.System.currentTimeMillis()).copy(updatedAt = java.time.Instant.now().toString())
                records[previousIndex] = mergeRecord(records[previousIndex], StudySessionCodec.encode(paused))
            }
        }
        val index = records.indexOfFirst { it.optString("id") == state.id }
        val json = StudySessionCodec.encode(state)
        if (index < 0) records.add(json) else {
            val previous = StudySessionCodec.decode(records[index])
            require(previous != null && previous.bank == state.bank && previous.questionIds == state.questionIds) { "The existing block has different question positions" }
            records[index] = mergeRecord(records[index], json)
        }
        val editor = storage.edit().putString(KEY, serialized(records))
        if (active) editor.putString(ACTIVE_KEY, state.id)
        else if (storage.getString(ACTIVE_KEY, null) == state.id) editor.remove(ACTIVE_KEY)
        val usageKey = "used_qids_${state.bank}"
        val used = storage.getStringSet(usageKey, emptySet()).orEmpty().toMutableSet()
        state.answers.keys.mapNotNull { state.questionIds.getOrNull(it) }.forEach { used += it.toString() }
        editor.putStringSet(usageKey, used)
        check(editor.commit()) { "Could not checkpoint this block" }
    }

    @Synchronized
    fun activeStudy(context: Context): StudySession? {
        val id = prefs(context).getString(ACTIVE_KEY, null) ?: return null
        return loadAll(context).firstOrNull { it.optString("id") == id }?.let(StudySessionCodec::decode)?.takeUnless { it.isCompleted }
    }

    @Synchronized
    fun setMarked(context: Context, bank: String, qid: Int, marked: Boolean) {
        val storage = prefs(context)
        val flags = storage.getStringSet("flagged_qids", emptySet()).orEmpty().toMutableSet()
        val key = "$bank:$qid"
        if (marked) flags += key else flags -= key
        check(storage.edit().putStringSet("flagged_qids", flags).commit()) { "Could not save the mark" }
    }

    /** Historic usage is retained separately: only saved answers prove submission. */
    @Synchronized
    fun progress(context: Context, bank: String): StudyProgress {
        val storage = prefs(context)
        val latest = mutableMapOf<Int, StudyAnswer>()
        loadAll(context).mapNotNull(StudySessionCodec::decode).filter { it.bank == bank }
            .forEach { session -> session.answers.forEach { (index, answer) ->
                val qid = session.questionIds[index]
                val previous = latest[qid]
                if (previous == null || epoch(answer.answeredAt) > epoch(previous.answeredAt)) latest[qid] = answer
            } }
        val marked = storage.getStringSet("flagged_qids", emptySet()).orEmpty().mapNotNull {
            if (it.substringBeforeLast(":", "") == bank) it.substringAfterLast(":").toIntOrNull() else null
        }.toSet()
        val used = storage.getStringSet("used_qids_$bank", emptySet()).orEmpty().mapNotNull(String::toIntOrNull).toSet()
        val unqualifiedMarks = storage.getStringSet("flagged_qids", emptySet()).orEmpty().count { it.toIntOrNull() != null }
        return StudyProgress(latest.keys, latest.filterValues { it.correctIndex >= 0 && it.choiceIndex != it.correctIndex }.keys, marked, used - latest.keys, unqualifiedMarks)
    }
}
