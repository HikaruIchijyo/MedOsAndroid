package com.example.myapplication.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Prevents a newly-created code from replacing a different unfinished code. */
object AclsActiveSessionGuard {
    fun canSave(existing: CodeSession?, candidate: CodeSession): Boolean =
        existing == null || existing.endedAt != null ||
            (existing.id == candidate.id && existing.algoId == candidate.algoId)
}

/**
 * Local persistence for the ACLS code engine (phone port of the desktop's
 * useCodeSession localStorage keys). Same shape philosophy as SessionStore:
 * one JSON blob in SharedPreferences.
 *
 * - Active session: crash/reload recovery — wall timestamps provide recovery
 *   context while transcript and command ordering stay monotonic-clock based.
 * - History: the last MAX_HISTORY completed codes, newest first.
 */
object AclsStore {
    private const val PREFS = "medos_acls_prefs"
    private const val KEY_ACTIVE = "acls_active_v1"
    private const val KEY_HISTORY = "acls_history_v1"
    private const val MAX_HISTORY = 20

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /* ── (de)serialization ──────────────────────────────────────────── */

    internal fun patientModeFromStored(mode: String?, algoId: String): PatientMode = when {
        mode.equals("pediatric", ignoreCase = true) -> PatientMode.PEDIATRIC
        mode == null && algoId == "pediatric-cardiac-arrest" -> PatientMode.PEDIATRIC
        else -> PatientMode.ADULT
    }

    internal fun rescuerContextFromStored(value: String?): AclsRescuerContext? = when (value) {
        "one_rescuer" -> AclsRescuerContext.ONE_RESCUER
        "two_rescuers" -> AclsRescuerContext.TWO_RESCUERS
        else -> null
    }

    internal fun clinicalEventDataToStored(data: ClinicalEventData): Map<String, Any> = buildMap {
        data.amount?.let { put("amount", it) }
        data.unit?.let { put("unit", it) }
        data.route?.let { put("route", it) }
        data.concentration?.let { put("concentration", it) }
        data.energyJ?.let { put("energyJ", it) }
        data.energyJPerKg?.let { put("energyJPerKg", it) }
        if (data.overrideAcknowledged) put("overrideAcknowledged", true)
    }

    internal fun clinicalEventDataFromStored(values: Map<String, Any?>?): ClinicalEventData? {
        if (values == null) return null
        fun finiteNumber(key: String): Double? = (values[key] as? Number)?.toDouble()?.takeIf { it.isFinite() }
        fun nonBlankString(key: String): String? = (values[key] as? String)?.ifBlank { null }
        return ClinicalEventData(
            amount = finiteNumber("amount"),
            unit = nonBlankString("unit"),
            route = nonBlankString("route"),
            concentration = nonBlankString("concentration"),
            energyJ = finiteNumber("energyJ"),
            energyJPerKg = finiteNumber("energyJPerKg"),
            overrideAcknowledged = values["overrideAcknowledged"] as? Boolean ?: false,
        ).takeIf {
            it.amount != null || it.unit != null || it.route != null || it.concentration != null ||
                it.energyJ != null || it.energyJPerKg != null || it.overrideAcknowledged
        }
    }

    /** Parses persisted CPR timestamps without JSONObject's missing-value-to-zero coercion. */
    private fun timestampMsFromStored(value: Any?, allowZero: Boolean): Long? = when (value) {
        is Long -> value.takeIf { if (allowZero) it >= 0L else it > 0L }
        is Int -> value.toLong().takeIf { if (allowZero) it >= 0L else it > 0L }
        is Number -> value.toDouble().takeIf {
            it.isFinite() && it <= Long.MAX_VALUE.toDouble() && it % 1.0 == 0.0 &&
                if (allowZero) it >= 0.0 else it >= 1.0
        }?.toLong()
        is String -> value.toLongOrNull()?.takeIf { if (allowZero) it >= 0L else it > 0L }
        else -> null
    }

    internal fun cprStartedAtFromStored(value: Any?): Long? = timestampMsFromStored(value, allowZero = false)

    internal fun cprElapsedMsFromStored(value: Any?): Long? = timestampMsFromStored(value, allowZero = true)

    private fun clinicalDataToJson(data: ClinicalEventData): JSONObject = JSONObject().apply {
        clinicalEventDataToStored(data).forEach { (key, value) -> put(key, value) }
    }

    private fun clinicalDataFromJson(json: JSONObject?): ClinicalEventData? {
        if (json == null) return null
        val fields = listOf("amount", "unit", "route", "concentration", "energyJ", "energyJPerKg", "overrideAcknowledged")
            .filter(json::has)
            .associateWith { key -> json.opt(key) }
        return clinicalEventDataFromStored(fields)
    }

    private fun eventToJson(e: CodeEvent): JSONObject = JSONObject().apply {
        put("id", e.id); put("t", e.t); put("at", e.at)
        put("elapsedMs", e.elapsedMs)
        put("type", e.type.jsonKey); put("label", e.label)
        e.detail?.let { put("detail", it) }
        e.n?.let { put("n", it) }
        e.clinicalData?.let { put("clinicalData", clinicalDataToJson(it)) }
    }

    private fun eventFromJson(o: JSONObject, startedElapsedMs: Long?): CodeEvent = CodeEvent(
        id = o.optString("id"),
        t = o.optLong("t"),
        at = o.optLong("at"),
        type = EventType.fromJsonKey(o.optString("type")),
        label = o.optString("label"),
        detail = o.optString("detail").ifBlank { null },
        n = if (o.has("n")) o.optInt("n") else null,
        clinicalData = clinicalDataFromJson(o.optJSONObject("clinicalData")),
        elapsedMs = cprElapsedMsFromStored(if (o.has("elapsedMs")) o.opt("elapsedMs") else null)
            ?: ((startedElapsedMs ?: 0L) + o.optLong("t")).coerceAtLeast(0L),
    )

    private fun sessionToJson(s: CodeSession): JSONObject = JSONObject().apply {
        put("id", s.id); put("algoId", s.algoId); put("startedAt", s.startedAt)
        s.startedElapsedMs?.let { put("startedElapsedMs", it) }
        s.elapsedClockVersion?.let { put("elapsedClockVersion", it) }
        s.clockVersion?.let { put("clockVersion", it) }
        s.clockOffsetMs?.let { put("clockOffsetMs", it) }
        put("mode", s.mode.name.lowercase())
        s.endedAt?.let { put("endedAt", it) }
        s.outcome?.let { put("outcome", it.name.lowercase()) }
        put("events", JSONArray().apply { s.events.forEach { put(eventToJson(it)) } })
        put("counters", JSONObject().apply { s.counters.forEach { (k, v) -> put(k.jsonKey, v) } })
        s.cprStartedAt?.let { put("cprStartedAt", it) }
        s.cprStartedElapsedMs?.let { put("cprStartedElapsedMs", it) }
        s.lastEpiAt?.let { put("lastEpiAt", it) }
        put("currentNodeId", s.currentNodeId)
        put("path", JSONArray().apply { s.path.forEach { put(it) } })
        put("soundOn", s.soundOn); put("voiceOn", s.voiceOn); put("metronomeOn", s.metronomeOn)
        put("narrateOn", s.narrateOn)
        put("compressionsPerMin", s.compressionsPerMin)
        put("flashMetronomeOn", s.flashMetronomeOn)
        put("defibAvailable", s.defibAvailable)
        put("epiReminderOn", s.epiReminderOn)
        put("voiceLogOn", s.voiceLogOn)
        s.weightKg?.let { put("weightKg", it) }
        s.rescuerContext?.let { put("rescuerContext", it.name.lowercase()) }
        put("notes", s.notes)
        put("causes", JSONObject().apply { s.causes.forEach { (k, v) -> put(k, v) } })
    }

    private fun sessionFromJson(o: JSONObject): CodeSession? {
        val id = o.optString("id").ifBlank { return null }
        val startedElapsedMs = cprElapsedMsFromStored(if (o.has("startedElapsedMs")) o.opt("startedElapsedMs") else null)
        val eventsArr = o.optJSONArray("events") ?: JSONArray()
        val events = (0 until eventsArr.length()).mapNotNull { eventsArr.optJSONObject(it)?.let { eventFromJson(it, startedElapsedMs) } }
        val countersObj = o.optJSONObject("counters") ?: JSONObject()
        val counters = countersObj.keys().asSequence()
            .mapNotNull { k -> CounterKey.fromJsonKey(k)?.let { it to countersObj.optInt(k) } }
            .toMap()
        val pathArr = o.optJSONArray("path") ?: JSONArray()
        val path = (0 until pathArr.length()).map { pathArr.optString(it) }
        val causesObj = o.optJSONObject("causes") ?: JSONObject()
        val causes = causesObj.keys().asSequence().associateWith { causesObj.optBoolean(it) }
        return CodeSession(
            id = id,
            algoId = o.optString("algoId"),
            startedAt = o.optLong("startedAt"),
            startedElapsedMs = startedElapsedMs,
            elapsedClockVersion = if (o.has("elapsedClockVersion")) o.optInt("elapsedClockVersion") else null,
            clockVersion = if (o.has("clockVersion")) o.optInt("clockVersion") else null,
            clockOffsetMs = cprElapsedMsFromStored(if (o.has("clockOffsetMs")) o.opt("clockOffsetMs") else null),
            mode = patientModeFromStored(o.optString("mode").takeIf { o.has("mode") }, o.optString("algoId")),
            endedAt = if (o.has("endedAt")) o.optLong("endedAt") else null,
            outcome = when (o.optString("outcome")) { "rosc" -> Outcome.ROSC; "ended" -> Outcome.ENDED; else -> null },
            events = events,
            counters = counters,
            cprStartedAt = cprStartedAtFromStored(if (o.has("cprStartedAt")) o.opt("cprStartedAt") else null),
            cprStartedElapsedMs = cprElapsedMsFromStored(if (o.has("cprStartedElapsedMs")) o.opt("cprStartedElapsedMs") else null),
            lastEpiAt = if (o.has("lastEpiAt")) o.optLong("lastEpiAt") else null,
            currentNodeId = o.optString("currentNodeId"),
            path = path,
            soundOn = o.optBoolean("soundOn", true),
            voiceOn = o.optBoolean("voiceOn", true),
            metronomeOn = o.optBoolean("metronomeOn", false),
            narrateOn = o.optBoolean("narrateOn", true),
            compressionsPerMin = o.optInt("compressionsPerMin", 100),
            flashMetronomeOn = o.optBoolean("flashMetronomeOn", false),
            defibAvailable = o.optBoolean("defibAvailable", true),
            epiReminderOn = o.optBoolean("epiReminderOn", true),
            voiceLogOn = o.optBoolean("voiceLogOn", false),
            weightKg = if (o.has("weightKg")) o.optDouble("weightKg") else null,
            rescuerContext = rescuerContextFromStored(o.optString("rescuerContext").takeIf { o.has("rescuerContext") }),
            notes = o.optString("notes"),
            causes = causes,
        )
    }

    /* ── Active session (crash recovery) ────────────────────────────── */

    @Synchronized
    fun saveActive(context: Context, session: CodeSession): Boolean {
        val preferences = prefs(context)
        val existing = preferences.getString(KEY_ACTIVE, null)?.let { raw ->
            try { sessionFromJson(JSONObject(raw)) } catch (_: Exception) { null }
        }
        if (!AclsActiveSessionGuard.canSave(existing, session)) return false
        preferences.edit().putString(KEY_ACTIVE, sessionToJson(session).toString()).apply()
        return true
    }

    fun clearActive(context: Context) {
        prefs(context).edit().remove(KEY_ACTIVE).apply()
    }

    /** Returns the unfinished active session regardless of which algorithm owns it. */
    fun loadAnyActive(context: Context): CodeSession? {
        val raw = prefs(context).getString(KEY_ACTIVE, null) ?: return null
        val s = try { sessionFromJson(JSONObject(raw)) } catch (_: Exception) { null } ?: return null
        if (s.endedAt != null) return null
        return rebaseActiveSession(
            s,
            currentElapsedMs = android.os.SystemClock.elapsedRealtime(),
            currentWallMs = java.lang.System.currentTimeMillis(),
        )
    }

    /** Returns the saved active session only if it matches [algoId] and is unfinished. */
    fun loadActive(context: Context, algoId: String): CodeSession? =
        loadAnyActive(context)?.takeIf { it.algoId == algoId }

    /** Restore the raw-to-logical clock mapping without changing transcript-relative times. */
    @Suppress("UNUSED_PARAMETER")
    internal fun rebaseActiveSession(session: CodeSession, currentElapsedMs: Long, currentWallMs: Long): CodeSession {
        if (currentElapsedMs < 0L) return session
        val legacy = session.startedElapsedMs == null ||
            session.elapsedClockVersion != ACLS_ELAPSED_CLOCK_VERSION ||
            session.clockVersion != AclsEngine.CLOCK_VERSION || session.clockOffsetMs == null
        if (legacy) {
            val priorBuildAbsoluteMarkers = session.elapsedClockVersion == null && session.startedElapsedMs != null
            val storedOrigin = session.startedElapsedMs
            fun relativeMarker(marker: Long, fallback: Long): Long = if (priorBuildAbsoluteMarkers) {
                (marker - storedOrigin!!).coerceAtLeast(0L)
            } else {
                fallback.coerceAtLeast(0L)
            }
            val relativeEvents = session.events.map { event ->
                event.copy(elapsedMs = relativeMarker(event.elapsedMs, event.t))
            }
            val hasActiveCpr = session.cprStartedAt != null || session.cprStartedElapsedMs != null
            val activeCprT = if (hasActiveCpr) {
                session.cprStartedElapsedMs?.let { marker ->
                    relativeMarker(marker, marker)
                } ?: relativeEvents.lastOrNull { it.type == EventType.CPR_START }?.t
            } else null
            val durationMs = buildList {
                addAll(session.events.map { it.t.coerceAtLeast(0L) })
                addAll(relativeEvents.map { it.elapsedMs })
                activeCprT?.let(::add)
            }.maxOrNull() ?: 0L
            val origin = (currentElapsedMs - durationMs).coerceAtLeast(0L)
            val logicalNow = origin + durationMs
            return session.copy(
                startedElapsedMs = origin,
                elapsedClockVersion = ACLS_ELAPSED_CLOCK_VERSION,
                clockVersion = AclsEngine.CLOCK_VERSION,
                clockOffsetMs = logicalNow - currentElapsedMs,
                events = relativeEvents.map { event ->
                    event.copy(elapsedMs = origin + event.elapsedMs)
                },
                cprStartedElapsedMs = activeCprT?.let { origin + it },
            )
        }

        val storedOrigin = session.startedElapsedMs
        val latestStoredElapsedMs = buildList {
            add(storedOrigin)
            addAll(session.events.map { it.elapsedMs })
            session.cprStartedElapsedMs?.let(::add)
        }.maxOrNull() ?: storedOrigin
        val candidateLogicalNow = AclsEngine.logicalNow(session, currentElapsedMs)
        if (latestStoredElapsedMs <= candidateLogicalNow) return session
        return session.copy(clockOffsetMs = latestStoredElapsedMs - currentElapsedMs)
    }

    fun hasActive(context: Context, algoId: String): Boolean = loadActive(context, algoId) != null

    /* ── History ─────────────────────────────────────────────────────── */

    fun pushHistory(context: Context, session: CodeSession) {
        val list = loadHistory(context).toMutableList()
        list.add(0, session)
        val trimmed = list.take(MAX_HISTORY)
        val arr = JSONArray().apply { trimmed.forEach { put(sessionToJson(it)) } }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun loadHistory(context: Context): List<CodeSession> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::sessionFromJson) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
