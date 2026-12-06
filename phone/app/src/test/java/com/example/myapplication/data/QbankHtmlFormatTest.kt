package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QbankHtmlFormatTest {
    @Test fun raw_plaintext_is_escaped_once() {
        assertEquals(
            "Increase compliance in days&#39;",
            qbankHtml("Increase compliance in days'")
        )
        assertEquals("BP &lt; 90 &amp; pulse &gt; 100", qbankHtml("BP < 90 & pulse > 100"))
    }

    @Test fun already_escaped_plaintext_is_not_escaped_again() {
        assertEquals("Increase compliance in days&#39;", qbankHtml("Increase compliance in days&#39;"))
        assertEquals("A &amp; B", qbankHtml("A &amp; B"))
        assertEquals("&lt;3 months", qbankHtml("&lt;3 months"))
    }

    @Test fun annotated_plaintext_keeps_its_span_and_entities() {
        val annotated = """Increase <span class="glossary medos-ref-term" title="compliance" data-term="compliance">compliance</span> in days&#39;"""
        val rendered = qbankHtml(annotated)
        assertEquals(annotated, rendered)
        assertFalse(rendered.contains("&lt;span"))
        assertFalse(rendered.contains("&amp;#39;"))
    }

    @Test fun pack_html_passes_through() {
        val html = "<p>Normal &amp; benign</p>"
        assertEquals(html, qbankHtml(html))
        val table = "<table><tr><td>7.4</td></tr></table>"
        assertEquals(table, qbankHtml(table))
    }

    @Test fun style_blocks_and_stylesheet_links_are_stripped() {
        assertEquals(
            "<p>Text</p>",
            qbankHtml("<style>body{color:#000}</style><link rel=\"stylesheet\" href=\"x.css\"><p>Text</p>")
        )
    }

    @Test fun newlines_in_raw_text_become_line_breaks() {
        assertEquals("Hemoglobin<br>7.4 g/dL", qbankHtml("Hemoglobin\n7.4 g/dL"))
    }

    @Test fun a_less_than_sign_before_a_number_stays_text() {
        assertEquals("&lt;3 months", qbankHtml("<3 months"))
        assertEquals("p &lt; 0.05", qbankHtml("p < 0.05"))
    }

    @Test fun blank_values_become_empty() {
        assertEquals("", qbankHtml(""))
        assertEquals("", qbankHtml("   "))
    }
}
