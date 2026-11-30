package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportedCalculationStateTest {
    @Test
    fun input_error_records_an_input_reason_and_keeps_validated_status() {
        val state = ImportedCalculationState.initial(mapOf("age" to ""))
            .correctableError("Enter a finite number for every local input.")

        assertEquals(CalculatorExecutionStatus.VALIDATED, state.status)
        assertEquals(FormulaFailureReason.INVALID_INPUT, state.reason)
        assertTrue(state.error!!.contains("finite"))
        assertTrue(state.outputs.isEmpty())
    }

    @Test
    fun inputs_changed_clears_previous_outputs_error_and_reason() {
        val initial = ImportedCalculationState.initial(mapOf("age" to "70"))
        val completed = initial.completeSuccess(
            initial.generation,
            initial.inputSnapshot,
            listOf(ImportedCalculatorOutput("score", "2", null, null)),
        )
        val failed = completed.completeRuntimeFailure(
            initial.generation,
            initial.inputSnapshot,
            "raw runtime detail",
            FormulaFailureReason.UNSUPPORTED_OPERATION,
        )

        val edited = failed.inputsChanged(mapOf("age" to "71"))

        assertTrue(edited.outputs.isEmpty())
        assertNull(edited.error)
        assertNull(edited.reason)
        assertEquals(initial.generation + 1L, edited.generation)
    }

    @Test
    fun runtime_failure_records_reason_and_drops_outputs() {
        val initial = ImportedCalculationState.initial(mapOf("age" to "70"))
        val completed = initial.completeSuccess(
            initial.generation,
            initial.inputSnapshot,
            listOf(ImportedCalculatorOutput("score", "2", null, null)),
        )

        val failed = completed.completeRuntimeFailure(
            initial.generation,
            initial.inputSnapshot,
            "raw runtime detail",
            FormulaFailureReason.UNSUPPORTED_OPERATION,
        )

        assertEquals(CalculatorExecutionStatus.REFERENCE, failed.status)
        assertEquals(FormulaFailureReason.UNSUPPORTED_OPERATION, failed.reason)
        assertTrue(failed.outputs.isEmpty())
    }

    @Test
    fun start_after_failure_restores_validated_status_and_clears_reason() {
        val initial = ImportedCalculationState.initial(mapOf("age" to "70"))
        val failed = initial.completeRuntimeFailure(
            initial.generation,
            initial.inputSnapshot,
            "raw runtime detail",
            FormulaFailureReason.EXECUTION_BUDGET,
        )

        val started = failed.start(failed.inputSnapshot)

        assertEquals(CalculatorExecutionStatus.VALIDATED, started.status)
        assertTrue(started.loading)
        assertTrue(started.outputs.isEmpty())
        assertNull(started.error)
        assertNull(started.reason)
    }

    @Test
    fun failure_text_is_reason_specific_and_never_exposes_raw_runtime_detail() {
        assertEquals(
            "Enter a finite number for every local input.",
            ImportedCalculationMessages.failure(
                FormulaFailureReason.INVALID_INPUT,
                "Enter a finite number for every local input.",
            ),
        )
        assertEquals(
            "This formula uses unsupported local operations. Reference details are shown below.",
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, "raw detail"),
        )
        assertEquals(
            "This local formula exceeded its fixed time budget. Reference details are shown below.",
            ImportedCalculationMessages.failure(FormulaFailureReason.EXECUTION_BUDGET, "out of bound"),
        )

        val runtime = ImportedCalculationMessages.failure(FormulaFailureReason.RUNTIME, "raw runtime detail")

        assertFalse(runtime.contains("raw runtime detail"))
        assertFalse(runtime.contains("bounded local budget"))
    }
}
