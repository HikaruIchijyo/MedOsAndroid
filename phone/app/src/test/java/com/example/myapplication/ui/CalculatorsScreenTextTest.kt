package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculatorsScreenTextTest {
    @Test
    fun output_names_drop_the_source_row_id_and_read_as_words() {
        assertEquals("AIRQ result", calculatorOutputName("10495_AIRQ_result"))
        assertEquals("AIRQ interpretation", calculatorOutputName("10495_AIRQ_interpretation"))
        assertEquals("Score", calculatorOutputName("score"))
        assertEquals("Corrected sodium", calculatorOutputName("Corrected_sodium"))
    }

    @Test
    fun blank_output_names_are_omitted() {
        assertNull(calculatorOutputName(""))
        assertNull(calculatorOutputName("<b></b>"))
    }
}
