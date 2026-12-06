package com.example.myapplication.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One contiguous run of text inside a DOM text node of the reader document.
 * [path] is the child-index path from `document.body` (for example `"0/3/2"`),
 * which is stable for the bundled offline articles MedOS renders.
 */
data class ReaderHighlightSegment(
    val path: String,
    val start: Int,
    val length: Int,
)

/**
 * A user-created highlight in a local reader document with an optional note.
 * Highlights are local to this device and never enter the synced study-highlight
 * protocol.
 */
data class ReaderHighlight(
    val id: String,
    val text: String,
    val note: String = "",
    val segments: List<ReaderHighlightSegment> = emptyList(),
    val createdAt: Long = 0L,
    /** For PDF readers: 0-based page index, or -1 when unknown. */
    val page: Int = -1,
) {
    val hasNote: Boolean get() = note.isNotBlank()
}

fun ReaderHighlight.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("text", text)
    put("note", note)
    put("createdAt", createdAt)
    put("page", page)
    put(
        "segments",
        JSONArray().apply {
            segments.forEach { segment ->
                put(
                    JSONObject().apply {
                        put("path", segment.path)
                        put("start", segment.start)
                        put("length", segment.length)
                    },
                )
            }
        },
    )
}

fun readerHighlightFromJson(json: JSONObject): ReaderHighlight? {
    val id = json.optString("id").trim()
    if (id.isEmpty()) return null
    val segmentsJson = json.optJSONArray("segments") ?: JSONArray()
    val segments = buildList {
        for (index in 0 until segmentsJson.length()) {
            val segment = segmentsJson.optJSONObject(index) ?: continue
            val path = segment.optString("path").trim()
            val length = segment.optInt("length", 0)
            if (path.isEmpty() || length <= 0) continue
            add(
                ReaderHighlightSegment(
                    path = path,
                    start = segment.optInt("start", -1),
                    length = length,
                ),
            )
        }
    }
    return ReaderHighlight(
        id = id,
        text = json.optString("text"),
        note = json.optString("note"),
        segments = segments,
        createdAt = json.optLong("createdAt", 0L),
        page = json.optInt("page", -1),
    )
}

/** Serializes highlights for the reader WebView's `__medosApplyHighlights` bridge. */
fun encodeReaderHighlights(highlights: List<ReaderHighlight>): String =
    JSONArray().apply { highlights.forEach { put(it.toJson()) } }.toString()

fun decodeReaderHighlights(raw: String?): List<ReaderHighlight> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let(::readerHighlightFromJson)?.let(::add)
            }
        }
    }.getOrDefault(emptyList())
}
