package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculatorTextTest {
    @Test
    fun html_blocks_become_readable_lines() {
        val raw = "<p>First <strong>line</strong></p><p>Second<br>line</p><ul><li>One</li><li>Two</li></ul>"

        assertEquals(
            "First line\nSecond\nline\n• One\n• Two",
            CalculatorText.toReadableText(raw),
        )
    }

    @Test
    fun named_and_numeric_entities_are_decoded() {
        val raw = "A &amp; B &lt; C &gt; D <em>&ndash;</em> E &#39;high&#39; &#x2265; 5"

        assertEquals(
            "A & B < C > D – E 'high' ≥ 5",
            CalculatorText.toReadableText(raw),
        )
    }

    @Test
    fun script_and_style_blocks_are_removed_before_text_is_shown() {
        val raw = "<script>alert('x')</script><p>Safe</p><style>.a { color: red }</style>"

        assertEquals("Safe", CalculatorText.toReadableText(raw))
    }

    @Test
    fun cleanup_is_idempotent_and_blank_markup_returns_null() {
        val once = CalculatorText.toReadableText("  Plain   text \n\n  next  ")

        assertEquals("Plain text\nnext", once)
        assertEquals(once, CalculatorText.toReadableText(once))
        assertNull(CalculatorText.toReadableText("<p> &nbsp; </p>"))
    }

    @Test
    fun half_point_scores_keep_their_decimal_without_trailing_zero() {
        assertEquals("3", CalculatorText.formatScore(3.0))
        assertEquals("1.5", CalculatorText.formatScore(1.5))
    }
}
