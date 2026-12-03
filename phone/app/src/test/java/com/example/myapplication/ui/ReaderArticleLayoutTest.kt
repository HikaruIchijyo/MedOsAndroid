package com.example.myapplication.ui

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.javascript.Context

class ReaderArticleLayoutTest {
    @Test
    fun embedded_height_measures_content_without_feeding_viewport_height_back_into_layout() {
        val context = Context.enter()
        try {
            val scope = context.initStandardObjects()
            val result = context.evaluateString(scope, """
                var contentHeight = 120;
                var document = {
                    body: { offsetHeight: 120, scrollHeight: 600,
                        getBoundingClientRect: function() { return { height: contentHeight }; } },
                    documentElement: { clientHeight: 600, scrollHeight: 600, offsetHeight: 600 }
                };
                ${readerMeasuredHeightJavascript(embedInScrollParent = true)}
                var before = measuredHeight();
                document.documentElement.clientHeight = 2000;
                document.body.scrollHeight = 2000;
                var afterViewportChange = measuredHeight();
                contentHeight = 340;
                document.body.offsetHeight = 340;
                [before, afterViewportChange, measuredHeight()].join(',');
            """.trimIndent(), "reader-embedded-height-test", 1, null)
            assertEquals("120,120,340", Context.toString(result))
        } finally {
            Context.exit()
        }
    }

    @Test
    fun uptodate_article_css_distinguishes_sections_leads_and_nested_pointer_paragraphs() {
        val css = readerClinicalLayoutCss()

        assertTrue(css.contains(".utd-reader .medos-section-heading"))
        assertTrue(css.contains("border-bottom"))
        assertTrue(css.contains(".utd-reader .medos-lead-paragraph > .medos-heading-label"))
        assertTrue(css.contains(".utd-reader .medos-section-heading > .headingEndMark"))
        assertTrue(css.contains(".utd-reader p[class*=\"bulletIndent\"]"))
        assertTrue(css.contains(".utd-reader .bulletIndent2"))
        assertTrue(css.contains(".utd-reader .bulletIndent3"))
        assertTrue(css.contains(".utd-reader p[class*=\"bulletIndent\"] > .glyph"))
        assertTrue(css.contains("p:empty"))
    }

    @Test
    fun reader_media_css_and_script_make_tables_and_figures_phone_responsive() {
        val css = readerClinicalLayoutCss()
        val script = readerArticleEnhancementJavascript()

        assertTrue(css.contains(".table-container.medos-scrollable::before"))
        assertTrue(css.contains("position: sticky"))
        assertTrue(css.contains("figcaption"))
        assertTrue(css.contains("object-fit: contain"))
        assertTrue(script.contains("aria-label"))
        assertTrue(script.contains("Scrollable clinical table"))
        assertTrue(script.contains("loading', 'lazy"))
        assertTrue(script.contains("decoding', 'async"))
        assertTrue(script.contains("medos-scrollable"))
        assertTrue(script.contains("__medosReportHeight"))
    }
}
