package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.javascript.Context

class ReaderSectionNavigationTest {
    @Test
    fun current_section_uses_cached_heading_offsets_in_both_scroll_directions() {
        val context = Context.enter()
        try {
            val scope = context.initStandardObjects()
            val result = context.evaluateString(scope, """
                ${readerSectionIndexJavascript()}
                var sections = [{top: 20}, {top: 400}, {top: 1200}];
                [sectionIndexAt(sections, 0), sectionIndexAt(sections, 900),
                 sectionIndexAt(sections, 1500), sectionIndexAt(sections, 40),
                 sectionIndexAt([], 40)].join(',');
            """.trimIndent(), "reader-section-test", 1, null)
            assertEquals("0,1,2,0,-1", Context.toString(result))
        } finally {
            Context.exit()
        }
    }
}
