package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class StudyHighlightTest {
    private fun value(exact: String = "A😀B", note: String = "note") = StudyHighlight(
        source = "uworld", documentId = "42", section = "article", exact = exact,
        prefix = "", suffix = "", start = 1, end = 1 + exact.length,
        color = HighlightColor.YELLOW, style = HighlightStyle.HIGHLIGHT, note = note,
    )

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Invalid highlight was accepted") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun keeps_all_fifteen_appearances_and_exact_non_bmp_anchor() {
        assertEquals(5, HighlightColor.entries.size)
        assertEquals(3, HighlightStyle.entries.size)
        for (color in HighlightColor.entries) for (style in HighlightStyle.entries) {
            val item = value().copy(color = color, style = style)
            assertEquals("A😀B", item.exact)
            assertEquals(4, item.end - item.start)
            assertEquals(color, item.color)
            assertEquals(style, item.style)
        }
    }

    @Test fun counts_unicode_scalars_for_caps_but_utf16_for_offsets() {
        val text = "😀".repeat(20_000)
        assertEquals(40_000, value(text, text).exact.length)
        rejected { value(text + "😀") }
        rejected { value(note = text + "😀") }
        assertEquals(160, value().copy(prefix = "😀".repeat(160)).prefix.codePointCount(0, 320))
        rejected { value().copy(prefix = "😀".repeat(161)) }
        rejected { value().copy(end = 4) }
        rejected { value().copy(start = -1, end = 3) }
        rejected { value().copy(start = 19_999_998, end = 20_000_002) }
    }

    @Test fun rejects_unpaired_surrogates_without_lossy_replacement() {
        for (bad in listOf("\ud800", "\udfff", "a\ud800b")) {
            rejected { value(bad) }
            rejected { value(note = bad) }
            rejected { value().copy(prefix = bad) }
            rejected { HighlightIds.entity(bad) }
        }
    }

    @Test fun article_reference_is_exact_and_not_a_path_or_qbank_identity() {
        assertEquals("2147483647", value().copy(documentId = "2147483647").documentId)
        for (bad in listOf("0", "042", "+42", "42.0", "2147483648", " 42", "/article/42")) {
            rejected { value().copy(documentId = bad) }
        }
        rejected { value().copy(source = "qbank") }
        rejected { value().copy(section = "question") }
    }

    @Test fun historic_ids_survive_but_new_ids_and_operations_are_canonical() {
        assertEquals("old/😀", HighlightIds.entity("old/😀"))
        assertEquals("f".repeat(32), HighlightIds.entity("f".repeat(32), new = true))
        rejected { HighlightIds.entity("historic", new = true) }
        rejected { HighlightIds.entity("x".repeat(513)) }
        rejected { HighlightIds.entity("bad\nidentity") }
        assertEquals("10000000-0000-4000-8000-000000000000", HighlightIds.operation("10000000-0000-4000-8000-000000000000"))
        for (bad in listOf("1-1-1-1-1", "10000000000040008000000000000000", "FFFFFFFF-0000-4000-8000-000000000000")) {
            rejected { HighlightIds.operation(bad) }
        }
    }

    @Test fun diagnostics_do_not_include_quote_or_note() {
        val item = value("private quote", "private note")
        assertFalse(item.toString().contains("private quote"))
        assertFalse(item.toString().contains("private note"))
    }
}
