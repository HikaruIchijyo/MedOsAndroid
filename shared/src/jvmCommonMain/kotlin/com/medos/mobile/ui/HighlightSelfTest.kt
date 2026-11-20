package com.medos.mobile.ui

import androidx.compose.ui.graphics.Color
import com.medos.mobile.data.SavedHighlight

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

        return "highlight self-test OK · exact range · legacy first-only · find paints all · menu gating"
    }
}
