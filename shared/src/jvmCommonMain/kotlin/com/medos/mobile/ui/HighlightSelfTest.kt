package com.medos.mobile.ui

import androidx.compose.ui.graphics.Color
import com.medos.mobile.data.EpubBook
import com.medos.mobile.data.EpubChapter
import com.medos.mobile.data.EpubRow
import com.medos.mobile.data.SavedHighlight
import com.medos.mobile.data.readingRows
import com.medos.mobile.data.splitEpubText

/**
 * Guards the two selection bugs this replaced: a saved "it" must mark only the exact characters
 * the user selected, and an old highlight without a recorded range must mark only its first
 * occurrence — never every "it" in the document.
 */
object HighlightSelfTest {
    fun run(): String {
        val text = "it is it and it again"
        // The second "it" in "it is it and it again" sits at 6..8. Only that one must be painted.
        val exact = SavedHighlight(
            id = "1", kind = "Reader", source = "S", anchor = "it",
            startOffset = 6, endOffset = 8,
        )
        val one = highlightSaved(text, listOf(exact), Color.Red)
            .spanStyles.filter { it.item.background != Color.Unspecified }
        check(one.size == 1) { "exact range: expected 1 span, got ${one.size}" }
        check(one[0].start == 6 && one[0].end == 8) { "exact range: wrong offsets ${one[0]}" }

        val legacy = exact.copy(startOffset = -1, endOffset = -1)
        val first = highlightSaved(text, listOf(legacy), Color.Red)
            .spanStyles.filter { it.item.background != Color.Unspecified }
        check(first.size == 1) { "legacy fallback: expected 1 span, got ${first.size}" }
        check(first[0].start == 0 && first[0].end == 2) { "legacy fallback: wrong offsets ${first[0]}" }

        val findAll = highlightSaved(text, emptyList(), Color.Red, listOf("it"))
            .spanStyles.filter { it.item.background != Color.Unspecified }
        check(findAll.size == 3) { "find-in-page: expected 3 spans, got ${findAll.size}" }

        // "Remove highlight" must only be offered for a selection that actually overlaps a span.
        val annotated = highlightSaved(text, listOf(exact), Color.Red)
        check(annotated.hasHighlightIn(6, 8)) { "highlighted selection should offer removal" }
        check(annotated.hasHighlightIn(7, 12)) { "overlapping selection should offer removal" }
        check(!annotated.hasHighlightIn(0, 2)) { "plain selection must not offer removal" }
        check(!annotated.hasHighlightIn(2, 2)) { "empty selection must not offer removal" }
        check(annotated.hasHighlightedWords("is it")) { "desktop captured words inside span" }
        check(!annotated.hasHighlightedWords("again")) { "desktop plain words must not offer removal" }

        // Folded in: EPUB reader chunking keeps chapter-relative highlight offsets working. Chunks
        // are contiguous and lossless, an exact range spanning chunks paints each part once, and a
        // legacy range-less highlight still paints only its first occurrence.
        val chapter = "alpha beta gamma delta epsilon zeta"
        val chunks = splitEpubText(chapter, 12)
        check(chunks.joinToString("") { it.text } == chapter) { "chunk join changed the chapter text" }
        check(chunks.zipWithNext().all { (a, b) -> a.end == b.start }) { "chunks are not contiguous" }
        check(chunks.all { it.end - it.start == it.text.length }) { "chunk offsets do not match its text" }
        val from = chapter.indexOf("gamma delta")
        val to = from + "gamma delta".length
        val spanning = SavedHighlight(
            id = "span", kind = "Reader", source = "EPUB", anchor = "gamma delta",
            startOffset = from, endOffset = to,
        )
        val painted = chunks.map { c -> highlightsForChunk(listOf(spanning), chapter, c) }
        val paintedChars = painted.sumOf { list -> list.sumOf { it.endOffset - it.startOffset } }
        check(painted.count { it.isNotEmpty() } >= 1 && paintedChars == to - from) {
            "exact highlight lost or duplicated across chunks: $paintedChars"
        }
        val legacySpan = spanning.copy(startOffset = -1, endOffset = -1)
        check(chunks.count { highlightsForChunk(listOf(legacySpan), chapter, it).isNotEmpty() } == 1) {
            "legacy highlight repeated across chunks"
        }
        val book = EpubBook("Book", listOf(EpubChapter("One", "short"), EpubChapter("Two", chapter)))
        val rows = book.readingRows(12)
        check(rows.count { it is EpubRow.Heading } == 2 && rows.last().chapter == 1) {
            "reading rows lost a chapter heading"
        }

        return "highlight self-test OK · exact range · legacy first-only · find paints all · epub chunks · menu gating"
    }
}
