package com.medos.mobile.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.medos.mobile.data.AppData
import com.medos.mobile.data.SavedHighlight
import kotlinx.datetime.Clock
import kotlin.random.Random

/** A fresh id for a highlight; time plus randomness so two quick long-presses never collide. */
fun newHighlightId(): String =
    "${Clock.System.now().toEpochMilliseconds()}-${Random.nextInt(0, Int.MAX_VALUE).toString(36)}"

/** Human timestamp for a saved highlight. */
fun highlightStamp(): String {
    val t = Clock.System.now()
    return t.toString().substringBefore('.').replace('T', ' ')
}

/**
 * Fallback mapping from the current route to a highlight's kind and reopen route. Screens that
 * know a more precise place pass an explicit [locator] to [saveTextHighlight] instead.
 */
fun highlightContext(route: String, textSource: String): Pair<String, String> {
    val kind = when {
        route == "reader" || route.startsWith("reader:") -> "Reader"
        route == "question" || route.startsWith("question:") -> "QBank"
        route.startsWith("glossary") -> "Glossary"
        route == "book" || route == "pdf" -> "Library"
        route.startsWith("data:") || route.startsWith("table:") || route.startsWith("file:") -> "Data"
        route == "anatomy" -> "Anatomy"
        else -> "Text"
    }
    return kind to route
}

/** Build and persist a saved highlight from a long-press, remembering its exact locator. */
fun saveTextHighlight(
    data: AppData,
    route: String,
    text: String,
    source: String,
    locator: String? = null,
): SavedHighlight {
    val anchor = text.trim()
    val fallback = highlightContext(route, source)
    val h = SavedHighlight(
        id = newHighlightId(),
        kind = fallback.first,
        source = source.ifBlank { fallback.first },
        anchor = anchor,
        locator = locator?.takeIf { it.isNotBlank() } ?: fallback.second,
        createdAt = highlightStamp(),
    )
    // Mark the passage in place too, not just in the Highlights list.
    data.reader.highlightTerm = anchor
    data.reader.highlighting = true
    data.addHighlight(h)
    return h
}

/** All saved anchors for one exact locator, so a reopened screen can re-mark them in place. */
fun anchorsFor(data: AppData, locator: String): List<String> =
    data.highlights.filter { it.locator == locator && it.anchor.length >= 2 }.map { it.anchor }

/**
 * Mark every saved anchor that occurs in [text] with a translucent background. Used by Q-Bank,
 * glossary, reader and data screens so a highlight shows exactly where it was saved on return.
 */
fun highlightAnchors(text: String, anchors: Collection<String>, color: Color): AnnotatedString {
    if (anchors.isEmpty()) return AnnotatedString(text)
    val ranges = mutableListOf<Pair<Int, Int>>()
    anchors.filter { it.length >= 2 }.forEach { a ->
        var from = 0
        while (true) {
            val at = text.indexOf(a, from, ignoreCase = true)
            if (at < 0) break
            ranges += at to (at + a.length)
            from = at + a.length
        }
    }
    if (ranges.isEmpty()) return AnnotatedString(text)
    // Merge overlapping ranges so nested highlights don't produce invalid stacked spans.
    val merged = mutableListOf<Pair<Int, Int>>()
    ranges.sortedBy { it.first }.forEach { (s, e) ->
        val last = merged.lastOrNull()
        if (last != null && s <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, e)
        else merged += s to e
    }
    val bg = color.copy(alpha = 0.35f)
    return buildAnnotatedString {
        var from = 0
        merged.forEach { (s, e) ->
            if (s > from) append(text, from, s)
            withStyle(SpanStyle(background = bg)) { append(text, s, e) }
            from = e
        }
        if (from < text.length) append(text, from, text.length)
    }
}
