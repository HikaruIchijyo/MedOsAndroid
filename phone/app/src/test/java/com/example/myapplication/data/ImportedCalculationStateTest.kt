package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        val unsupportedHeadline =
            "This formula uses unsupported local operations. Reference details are shown below."

        assertEquals(
            "Enter a finite number for every local input.",
            ImportedCalculationMessages.failure(
                FormulaFailureReason.INVALID_INPUT,
                "Enter a finite number for every local input.",
            ),
        )
        assertEquals(
            unsupportedHeadline,
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, "raw detail"),
        )
        assertEquals(
            "This local formula exceeded its fixed time budget. Reference details are shown below.",
            ImportedCalculationMessages.failure(FormulaFailureReason.EXECUTION_BUDGET, "out of bound"),
        )

        val unsupported = ImportedCalculationMessages.failure(
            FormulaFailureReason.UNSUPPORTED_OPERATION,
            detail = "Formula requests unsupported self-referential text growth.",
        )
        val static = ImportedCalculationMessages.failure(
            FormulaFailureReason.STATIC_VALIDATION,
            detail = "Formula could not be parsed for local evaluation.",
        )

        assertNotEquals(unsupported, static)
        assertTrue(unsupported.startsWith(unsupportedHeadline))
        assertTrue(static.startsWith(unsupportedHeadline))
        assertTrue(unsupported.endsWith("unsupported self-referential text growth."))
        assertTrue(static.endsWith("could not be parsed for local evaluation."))

        val runtime = ImportedCalculationMessages.failure(FormulaFailureReason.RUNTIME, "raw runtime detail")

        assertFalse(runtime.contains("raw runtime detail"))
        assertFalse(runtime.contains("bounded local budget"))
    }

    @Test
    fun failure_detail_is_single_line_sanitised_and_capped() {
        val headline =
            "This formula uses unsupported local operations. Reference details are shown below."

        val messy = ImportedCalculationMessages.failure(
            FormulaFailureReason.STATIC_VALIDATION,
            detail = "Formula\tcould\r\nnot\u0007  be\nparsed",
        )
        assertTrue(messy.startsWith(headline))
        assertTrue(messy.endsWith("Formula could not be parsed"))
        assertFalse(messy.contains("\n"))
        assertFalse(messy.contains("\r"))
        assertFalse(messy.contains("\t"))
        assertFalse(messy.any { it.isISOControl() })

        val capped = ImportedCalculationMessages.failure(
            FormulaFailureReason.UNSUPPORTED_OPERATION,
            detail = "x".repeat(400),
        )
        val appended = capped.removePrefix(headline).trim()
        assertTrue(appended.isNotEmpty())
        assertTrue(appended.length <= 160)
    }

    @Test
    fun blank_or_duplicated_failure_detail_falls_back_to_the_headline() {
        val headline =
            "This formula uses unsupported local operations. Reference details are shown below."

        assertEquals(
            headline,
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, detail = "   "),
        )
        assertEquals(
            headline,
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, detail = "\n\t"),
        )
        assertEquals(
            headline,
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, detail = headline),
        )
        assertEquals(
            headline,
            ImportedCalculationMessages.failure(FormulaFailureReason.STATIC_VALIDATION, detail = null),
        )
    }

    @Test
    fun failure_detail_never_leaks_for_headline_only_reasons() {
        // INVALID_INPUT keeps its documented fallback: the detail argument is ignored there,
        // and the second positional argument is the caller's own input message.
        assertFalse(
            ImportedCalculationMessages.failure(FormulaFailureReason.INVALID_INPUT, detail = "raw detail")
                .contains("raw detail"),
        )

        val headlineOnlyReasons = listOf(
            FormulaFailureReason.BLOCKED_ACCESS,
            FormulaFailureReason.EXECUTION_BUDGET,
            FormulaFailureReason.RUNTIME,
        )

        headlineOnlyReasons.forEach { reason ->
            assertFalse(
                ImportedCalculationMessages.failure(reason, detail = "raw detail")
                    .contains("raw detail"),
            )
            assertFalse(
                ImportedCalculationMessages.failure(reason, "raw detail")
                    .contains("raw detail"),
            )
        }
    }

    @Test
    fun failure_without_reason_keeps_its_documented_fallback() {
        // A null reason is not one of the headline-only engine reasons: it returns the caller's
        // fallback (the UI's own input prompt), and still ignores the detail argument.
        assertFalse(
            ImportedCalculationMessages.failure(null, detail = "raw detail")
                .contains("raw detail"),
        )
        assertEquals(
            "Enter a finite number for every local input.",
            ImportedCalculationMessages.failure(null, "Enter a finite number for every local input."),
        )
    }
}
