package com.medos.mobile.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.medos.mobile.data.AppData
import com.medos.mobile.data.EpubTextChunk
import com.medos.mobile.data.SavedHighlight
import kotlinx.datetime.Clock
import kotlin.random.Random

/**
 * True when the character range [start, end) overlaps a saved highlight. Highlights are the only
 * background spans we put into readable text ([highlightSaved] / [highlightAnchors]), so the menu
 * can offer "Remove highlight" only for text that actually has one — not for every selection.
 */
fun AnnotatedString.hasHighlightIn(start: Int, end: Int): Boolean =
    start < end && spanStyles.any { span ->
        span.item.background != Color.Unspecified && span.start < end && span.end > start
    }

/**
 * Desktop's selection toolbar cannot report offsets, only the selected words. Treat a selection as
 * highlighted when those words fall inside a highlighted span. Used solely to gate the menu item.
 */
fun AnnotatedString.hasHighlightedWords(selected: String): Boolean {
    if (selected.isBlank()) return false
    var from = 0
    while (true) {
        val at = text.indexOf(selected, from, ignoreCase = true)
        if (at < 0) return false
        if (hasHighlightIn(at, at + selected.length)) return true
        from = at + 1
    }
}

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
    start: Int = -1,
    end: Int = -1,
): SavedHighlight {
    val anchor = text.trim()
    val fallback = highlightContext(route, source)
    val h = SavedHighlight(
        id = newHighlightId(),
        kind = fallback.first,
        source = source.ifBlank { fallback.first },
        anchor = anchor,
        locator = locator?.takeIf { it.isNotBlank() } ?: fallback.second,
        startOffset = start.coerceAtLeast(-1),
        endOffset = end.coerceAtLeast(-1),
        createdAt = highlightStamp(),
    )
    // Do NOT set the global live term here: that would mark every occurrence of the words in the
    // document. The saved range is rendered by [highlightSaved] on the screen it came from.
    data.addHighlight(h)
    return h
}

/** Remove the saved highlight(s) matching one selected passage, so a highlight can be undone. */
fun removeTextHighlight(data: AppData, text: String, source: String, locator: String? = null) {
    val anchor = text.trim()
    if (anchor.isBlank()) return
    val targets = data.highlights.filter { h ->
        h.anchor.equals(anchor, true) && h.source == source && (locator == null || h.locator == locator)
    }
    targets.forEach { data.removeHighlight(it) }
    if (data.reader.highlightTerm.equals(anchor, true)) data.reader.highlightTerm = ""
}

/** Saved highlights belonging to one exact locator, so a reopened screen can re-mark them in place. */
fun savedHighlights(data: AppData, locator: String, source: String? = null): List<SavedHighlight> =
    data.highlights.filter { h ->
        (h.locator == locator || (source != null && h.source == source)) && h.anchor.length >= 2
    }

/** All saved anchors for one exact locator (legacy callers that only need the words). */
fun anchorsFor(data: AppData, locator: String): List<String> =
    savedHighlights(data, locator).map { it.anchor }

/**
 * Adapt chapter-level saved highlights to one reader chunk. Exact ranges are clipped to the slice
 * and shifted into chunk coordinates; a highlight that spans two slices paints its part in each.
 * Legacy highlights without a range keep the old "first matching words only" rule: they are painted
 * only in the slice holding the first occurrence in the whole chapter, never repeated later.
 */
fun highlightsForChunk(
    highlights: Collection<SavedHighlight>,
    chapterText: String,
    chunk: EpubTextChunk,
): List<SavedHighlight> {
    if (highlights.isEmpty() || chunk.start >= chunk.end) return emptyList()
    return highlights.filter { it.anchor.length >= 2 }.mapNotNull { h ->
        val from = h.startOffset
        val to = h.endOffset
        if (from in chapterText.indices && to > from && to <= chapterText.length) {
            val start = maxOf(from, chunk.start)
            val end = minOf(to, chunk.end)
            if (start < end) {
                h.copy(startOffset = start - chunk.start, endOffset = end - chunk.start)
            } else null
        } else {
            val at = chapterText.indexOf(h.anchor, ignoreCase = true)
            if (at >= chunk.start && at + h.anchor.length <= chunk.end) {
                h.copy(
                    startOffset = at - chunk.start,
                    endOffset = at + h.anchor.length - chunk.start,
                )
            } else null
        }
    }
}

/**
 * Mark saved highlights on one screen. When a highlight remembers its exact character range only
 * that range is painted; older highlights without a range fall back to the first matching words.
 * A short word such as "it" is therefore never painted everywhere in the document.
 *
 * [extraAnchors] is only for the reader's explicit "find in this document" box, where painting
 * every occurrence is the intended behaviour. Saved highlights never use it.
 */
fun highlightSaved(
    text: String,
    highlights: Collection<SavedHighlight>,
    color: Color,
    extraAnchors: Collection<String> = emptyList(),
): AnnotatedString {
    val ranges = mutableListOf<Pair<Int, Int>>()
    highlights.filter { it.anchor.length >= 2 }.forEach { h ->
        val from = h.startOffset
        val to = h.endOffset
        if (from in text.indices && to > from && to <= text.length) {
            ranges += from to to
        } else {
            val at = text.indexOf(h.anchor, ignoreCase = true)
            if (at >= 0) ranges += at to (at + h.anchor.length)
        }
    }
    extraAnchors.filter { it.length >= 2 }.forEach { a ->
        var from = 0
        while (true) {
            val at = text.indexOf(a, from, ignoreCase = true)
            if (at < 0) break
            ranges += at to (at + a.length)
            from = at + a.length
        }
    }
    if (ranges.isEmpty()) return AnnotatedString(text)
    val merged = mutableListOf<Pair<Int, Int>>()
    ranges.sortedBy { it.first }.forEach { (a, b) ->
        val last = merged.lastOrNull()
        if (last != null && a <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, b)
        else merged += a to b
    }
    val bg = color.copy(alpha = 0.35f)
    return buildAnnotatedString {
        var from = 0
        merged.forEach { (a, b) ->
            val s = a.coerceIn(0, text.length)
            val e = b.coerceIn(s, text.length)
            if (s > from) append(text, from, s)
            withStyle(SpanStyle(background = bg)) { append(text, s, e) }
            from = e
        }
        if (from < text.length) append(text, from, text.length)
    }
}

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
