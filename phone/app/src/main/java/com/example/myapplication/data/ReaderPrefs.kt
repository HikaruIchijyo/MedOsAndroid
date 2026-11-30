package com.example.myapplication.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

data class ReaderPositionKey(
    val source: ReaderSource,
    val documentId: String,
) {
    val preferenceKey: String =
        "reader_scroll_v1:${source.name}:${documentId.length}:$documentId"
}

fun clampReaderPosition(savedPosition: Int, maxScrollY: Int): Int =
    savedPosition.coerceIn(0, maxScrollY.coerceAtLeast(0))

/** Applies Android's accessibility font scale on top of the in-reader preference. */
fun effectiveReaderTextZoom(userZoomPercent: Int, systemFontScale: Float): Int {
    val safeSystemScale = systemFontScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    return (userZoomPercent.coerceIn(ReaderPrefs.MIN_ZOOM, ReaderPrefs.MAX_ZOOM) * safeSystemScale)
        .roundToInt()
        .coerceIn(50, 300)
}

/**
 * Global reader preferences observed by every MedOSWebView. Backed by SharedPreferences
 * and exposed as Compose state so a change (e.g. from the More sheet) re-styles all
 * open article readers immediately.
 */
object ReaderPrefs {
    private const val PREFS = "medos_prefs"
    private const val KEY_TEXT_ZOOM = "reader_text_zoom"

    const val MIN_ZOOM = 80
    const val MAX_ZOOM = 150
    const val STEP = 10

    var textZoom by mutableIntStateOf(100)
        private set

    fun init(context: Context) {
        textZoom = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_TEXT_ZOOM, 100).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun setTextZoom(context: Context, value: Int) {
        val v = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        textZoom = v
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_TEXT_ZOOM, v).apply()
    }

    fun readPosition(context: Context, key: ReaderPositionKey): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(key.preferenceKey, 0)
            .coerceAtLeast(0)

    fun savePosition(context: Context, key: ReaderPositionKey, scrollY: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(key.preferenceKey, scrollY.coerceAtLeast(0))
            .apply()
    }

    fun isBookmarked(context: Context, documentKey: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("reader_bookmark_v1:$documentKey", false)

    fun readDocumentPosition(context: Context, documentKey: String): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("reader_document_scroll_v1:$documentKey", 0).coerceAtLeast(0)

    fun saveDocumentPosition(context: Context, documentKey: String, scrollY: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("reader_document_scroll_v1:$documentKey", scrollY.coerceAtLeast(0)).apply()
    }

    fun setBookmarked(context: Context, documentKey: String, bookmarked: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("reader_bookmark_v1:$documentKey", bookmarked).apply()
    }
}
