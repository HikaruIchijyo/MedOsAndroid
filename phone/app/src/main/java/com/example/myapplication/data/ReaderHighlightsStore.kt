package com.example.myapplication.data

import android.content.Context

/**
 * Local-only persistence for reader highlights and notes. One JSON array per
 * source-qualified document, stored in its own SharedPreferences file so it can
 * never collide with reader preferences or the synced highlight protocol.
 */
object ReaderHighlightsStore {
    private const val PREFS = "medos_reader_highlights"
    private const val PREFIX = "highlights_v1"

    private fun key(source: ReaderSource, documentId: String): String =
        "$PREFIX:${source.name}:${documentId.length}:$documentId"

    fun read(context: Context, source: ReaderSource, documentId: String): List<ReaderHighlight> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key(source, documentId), null)
        return decodeReaderHighlights(raw)
    }

    fun write(
        context: Context,
        source: ReaderSource,
        documentId: String,
        highlights: List<ReaderHighlight>,
    ) {
        val encoded = encodeReaderHighlights(highlights)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(key(source, documentId), encoded)
            .apply()
    }
}
