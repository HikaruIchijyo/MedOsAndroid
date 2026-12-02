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

    @Test
    fun identifier_like_units_use_the_label_hint() {
        assertEquals("cm", CalculatorText.displayUnit("height_cm", "Height"))
        assertEquals("%", CalculatorText.displayUnit("spo2_percent", "SpO2"))
        assertEquals("bpm", CalculatorText.displayUnit("heart_rate", "Pulse"))
        assertEquals("years", CalculatorText.displayUnit("age_years", "Age"))
    }

    @Test
    fun a_real_unit_is_never_replaced() {
        assertEquals("in", CalculatorText.displayUnit("in", "Height"))
        assertEquals("lbs", CalculatorText.displayUnit("lbs", "Weight"))
        assertEquals("kg", CalculatorText.displayUnit("<p>kg</p>", "Weight"))
        assertEquals("°F", CalculatorText.displayUnit("°F", "Temperature"))
    }

    @Test
    fun remaining_label_hints_are_readable() {
        assertEquals("cm", CalculatorText.displayUnit(null, "Height"))
        assertEquals("kg", CalculatorText.displayUnit("  ", "Weight"))
        assertEquals("breaths/min", CalculatorText.displayUnit(null, "Respiratory rate"))
        assertEquals("%", CalculatorText.displayUnit(null, "Oxygen saturation"))
        assertEquals("%", CalculatorText.displayUnit(null, "SpO2"))
        assertEquals("kg/m²", CalculatorText.displayUnit(null, "BMI"))
        assertEquals("mmHg", CalculatorText.displayUnit(null, "Systolic blood pressure"))
        assertEquals("mmHg", CalculatorText.displayUnit(null, "Diastolic"))
        assertEquals("mmHg", CalculatorText.displayUnit(null, "Blood pressure"))
        assertEquals("bpm", CalculatorText.displayUnit(null, "Heart rate"))
        assertEquals("bpm", CalculatorText.displayUnit(null, "Pulse"))
        assertEquals("°C", CalculatorText.displayUnit(null, "Temperature"))
        assertEquals("m", CalculatorText.displayUnit(null, "Distance"))
        assertEquals("years", CalculatorText.displayUnit(null, "Age"))
    }

    @Test
    fun unmatched_labels_have_no_hint() {
        assertNull(CalculatorText.displayUnit(null, "Sodium"))
        assertNull(CalculatorText.displayUnit(null, null))
        assertNull(CalculatorText.displayUnit(null, "Age (months)"))
        assertNull(CalculatorText.displayUnit(null, "Percentage"))
    }
}
