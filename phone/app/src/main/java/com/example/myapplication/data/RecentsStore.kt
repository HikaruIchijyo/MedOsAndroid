package com.example.myapplication.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persisted "resume where you left off" list for the Home dashboard — mirrors the
 * desktop's recent-activity rail. Screens call [record] when an article/book/drug
 * actually opens, so entries carry a real title (search ids alone don't).
 */
object RecentsStore {
    private const val PREFS = "medos_recents"
    private const val KEY = "items"
    private const val MAX = 12

    data class Recent(
        val source: SearchSource,
        val id: String,
        val title: String,
        val subtitle: String,
        val at: Long
    )

    fun record(context: Context, source: SearchSource, id: String, title: String, subtitle: String = "") {
        if (id.isBlank() || title.isBlank()) return
        val items = load(context).filterNot { it.source == source && it.id == id }
        // java.lang.System spelled out — `System` alone resolves to the qbank System model here.
        val next = listOf(Recent(source, id, title.trim(), subtitle, java.lang.System.currentTimeMillis())) + items
        val arr = JSONArray()
        next.take(MAX).forEach { r ->
            arr.put(
                JSONObject()
                    .put("source", r.source.name)
                    .put("id", r.id)
                    .put("title", r.title)
                    .put("subtitle", r.subtitle)
                    .put("at", r.at)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun load(context: Context): List<Recent> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val src = runCatching { SearchSource.valueOf(o.optString("source")) }.getOrNull() ?: continue
                    val id = o.optString("id")
                    val title = o.optString("title")
                    if (id.isNotBlank() && title.isNotBlank()) {
                        add(Recent(src, id, title, o.optString("subtitle"), o.optLong("at")))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
