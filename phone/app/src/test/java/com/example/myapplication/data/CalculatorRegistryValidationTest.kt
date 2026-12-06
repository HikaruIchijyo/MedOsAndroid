package com.example.myapplication.data

import com.example.myapplication.ui.calculatorSearchText
import com.example.myapplication.ui.evaluateCalculatorForm
import com.example.myapplication.ui.invalidFieldErrorLines
import com.example.myapplication.ui.isFieldVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun wells_pe_preserves_half_point_scores() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "wells_pe" }

        assertEquals("1.5", calculator.compute(mapOf("hr100" to 1.5)).value)
        assertEquals("3", calculator.compute(mapOf("hr100" to 1.5, "immob" to 1.5)).value)
    }

    @Test
    fun anion_gap_albumin_is_truly_optional() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "anion_gap" }

        assertFalse(calculator.fields.single { it.id == "albumin" }.required)

        val answers = mapOf(
            "na" to CalcAnswer.Number(140.0),
            "cl" to CalcAnswer.Number(104.0),
            "bicarb" to CalcAnswer.Number(24.0),
        )
        val evaluation = ClinicalToolEvaluator.evaluate(calculator, answers, calculator.fields.map { it.id }.toSet())

        val ready = evaluation as ToolEvaluation.Ready
        assertEquals("12.0", ready.result.displayValue)
    }

    @Test
    fun news2_shows_only_the_active_spo2_scale_and_validates_it() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "news2" }
        val scale2Inputs = mapOf("failure" to 1.0)
        val visibleIds = calculator.fields
            .filter { isFieldVisible(calculator.id, it.id, scale2Inputs) }
            .map { it.id }
            .toSet()

        assertFalse("spo2" in visibleIds)
        assertTrue("spo2_scale2" in visibleIds)
        assertTrue(isFieldVisible("news2", "spo2", mapOf("failure" to 0.0)))
        assertFalse(isFieldVisible("news2", "spo2_scale2", mapOf("failure" to 0.0)))

        val choices = mapOf(
            "rr" to 0.0,
            "failure" to 1.0,
            "spo2_scale2" to 0.0,
            "oxygen" to 0.0,
            "sbp" to 0.0,
            "pulse" to 0.0,
            "temp" to 0.0,
            "acvpu" to 0.0,
        )
        val answers = visibleIds.associateWith { id ->
            val option = calculator.fields.single { it.id == id }.options!!.single { it.value == choices[id] }
            CalcAnswer.Choice(option.value, option.label)
        }

        assertTrue(ClinicalToolEvaluator.evaluate(calculator, answers, visibleIds) is ToolEvaluation.Ready)
    }

    @Test
    fun invalid_field_errors_keep_their_field_label() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "bmi" }

        assertEquals(
            listOf("Height: Enter a valid number."),
            invalidFieldErrorLines(
                listOf(FieldError("height", "Enter a valid number.")),
                calculator.fields,
            ),
        )
    }

    @Test
    fun native_search_text_is_readable() {
        val calculator = object : Calculator {
            override val id = "html_calc"
            override val name = "HTML calc"
            override val category = "General"
            override val description = "<p>Body <b>metrics</b> &amp; more</p>"
            override val fields = emptyList<CalcField>()
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>) = CalcResult("0", "points")
        }

        assertTrue(calculatorSearchText(calculator).contains("Body metrics & more"))
        assertFalse(calculatorSearchText(calculator).contains("<b>"))
    }
}
