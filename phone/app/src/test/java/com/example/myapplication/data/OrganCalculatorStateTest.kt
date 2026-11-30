package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganCalculatorStateTest {
    @Test
    fun cockcroft_gault_requires_explicit_sex_selection() {
        val result = OrganCalculatorState.cockcroftGault(age = 60.0, weightKg = 70.0, creatinineMgDl = 1.0, sex = null)

        assertTrue(result is OrganCalculation.Incomplete)
        assertTrue((result as OrganCalculation.Incomplete).prompt.contains("sex", ignoreCase = true))
    }

    @Test
    fun child_pugh_has_no_class_until_all_five_criteria_are_selected() {
        assertNull(OrganCalculatorState.childPughClass(1, 1, 1, 1, null))
        val classification = OrganCalculatorState.childPughClass(1, 1, 1, 1, 1)

        assertEquals(5, classification?.score)
        assertEquals("A", classification?.classification)
    }

    @Test
    fun invalid_child_pugh_score_is_rejected_instead_of_defaulted() {
        assertNull(OrganCalculatorState.childPughClass(0, 1, 1, 1, 1))
        assertNull(OrganCalculatorState.childPughClass(4, 1, 1, 1, 1))
    }
}
