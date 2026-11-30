package com.example.myapplication.data

import com.example.myapplication.ui.evaluateCalculatorForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorRegistryValidationTest {
    @Test
    fun high_risk_calculators_do_not_compute_from_initial_answers() {
        listOf("apache2", "news2", "qsofa", "gcs", "timi_stemi").forEach { id ->
            val calculator = CalculatorRegistry.allCalculators.single { it.id == id }

            val evaluation = ClinicalToolEvaluator.evaluate(
                calculator = calculator,
                answers = emptyMap(),
                visibleFieldIds = calculator.fields.map { it.id }.toSet()
            )

            assertTrue("$id must be incomplete before required inputs are answered", evaluation is ToolEvaluation.Incomplete)
        }
    }

    @Test
    fun cha2ds2vasc_has_one_derived_age_answer() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "cha2ds2vasc" }

        assertEquals(1, calculator.fields.count { it.id.startsWith("age") })
        assertEquals("age", calculator.fields.single { it.id.startsWith("age") }.id)
        assertEquals("2", calculator.compute(mapOf("age" to 75.0)).value)
    }

    @Test
    fun timi_stemi_derives_age_points_from_the_single_age_answer() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "timi_stemi" }

        assertEquals(1, calculator.fields.count { it.id.startsWith("age") })
        assertEquals("3", calculator.compute(mapOf("age" to 75.0)).value)
    }

    @Test
    fun invalid_visible_value_is_reported_even_while_other_required_inputs_are_missing() {
        val bmi = CalculatorRegistry.allCalculators.single { it.id == "bmi" }

        val evaluation = ClinicalToolEvaluator.evaluate(
            calculator = bmi,
            answers = mapOf("height" to CalcAnswer.Number(20.0)),
            visibleFieldIds = setOf("weight", "height")
        )

        assertEquals("height", (evaluation as ToolEvaluation.Invalid).errors.single().fieldId)
    }

    @Test
    fun defaulted_clinical_target_is_incomplete_until_explicitly_answered() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "free_water_deficit" }
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "sodium" to CalcAnswer.Number(150.0),
            "tbw" to CalcAnswer.Choice(0.6, "0.6 adult male / child")
        )

        val evaluation = ClinicalToolEvaluator.evaluate(calculator, answers, calculator.fields.map { it.id }.toSet())

        assertEquals(setOf("target"), (evaluation as ToolEvaluation.Incomplete).missingFieldIds)
    }

    @Test
    fun legacy_cha2ds2_deep_link_resolves_to_the_single_age_form() {
        val calculator = CalculatorRegistry.calculatorForId("cha2ds2")

        assertEquals("cha2ds2vasc", calculator?.id)
        assertEquals(listOf("age"), calculator?.fields.orEmpty().filter { it.id.startsWith("age") }.map { it.id })
    }

    @Test
    fun evaluator_rejects_legacy_cha2ds2_age_flags_without_canonical_age() {
        val calculator = CalculatorRegistry.calculatorForId("cha2ds2")!!
        val answers = mapOf(
            "chf" to CalcAnswer.Choice(0.0, "No"),
            "htn" to CalcAnswer.Choice(0.0, "No"),
            "age75" to CalcAnswer.Choice(2.0, "Yes"),
            "dm" to CalcAnswer.Choice(0.0, "No"),
            "stroke" to CalcAnswer.Choice(0.0, "No"),
            "vasc" to CalcAnswer.Choice(0.0, "No"),
            "female" to CalcAnswer.Choice(0.0, "No")
        )

        val evaluation = ClinicalToolEvaluator.evaluate(calculator, answers, calculator.fields.map { it.id }.toSet())

        assertEquals(setOf("age"), (evaluation as ToolEvaluation.Incomplete).missingFieldIds)
    }

    @Test
    fun incoming_legacy_age_flags_are_canonicalized_before_form_evaluation() {
        val calculator = CalculatorRegistry.calculatorForId("cha2ds2")!!

        val canonical = ClinicalToolEvaluator.canonicalInitialAnswers(
            calculator,
            mapOf("age75" to CalcAnswer.Choice(2.0, "Yes"))
        )

        assertEquals(CalcAnswer.Number(75.0), canonical["age"])
        assertTrue("legacy flags must not reach the evaluator", "age75" !in canonical)
    }

    @Test
    fun raw_nonnumeric_number_input_is_invalid_instead_of_incomplete() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "bmi" }

        val evaluation = ClinicalToolEvaluator.evaluate(
            calculator = calculator,
            answers = mapOf(
                "weight" to CalcAnswer.Number(70.0),
                "height" to CalcAnswer.Unanswered
            ),
            visibleFieldIds = setOf("weight", "height"),
            rawNumberInputs = mapOf("height" to "abc")
        )

        assertEquals("height", (evaluation as ToolEvaluation.Invalid).errors.single().fieldId)
        assertEquals("Enter a valid number.", evaluation.errors.single().message)
    }

    @Test
    fun form_evaluation_changes_when_raw_input_changes_while_typed_answer_stays_unanswered() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "bmi" }
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "height" to CalcAnswer.Unanswered
        )
        val visibleFields = setOf("weight", "height")

        val incomplete = evaluateCalculatorForm(calculator, answers, visibleFields, emptyMap())
        val invalid = evaluateCalculatorForm(calculator, answers, visibleFields, mapOf("height" to "abc"))

        assertTrue(incomplete is ToolEvaluation.Incomplete)
        assertEquals("height", (invalid as ToolEvaluation.Invalid).errors.single().fieldId)
    }
}
