package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicalToolEvaluatorTest {
    private val bmi = CalculatorRegistry.allCalculators.single { it.id == "bmi" }

    @Test
    fun required_number_is_incomplete_when_unanswered() {
        val result = ClinicalToolEvaluator.evaluate(bmi, emptyMap(), setOf("weight", "height"))

        assertEquals(
            setOf("weight", "height"),
            (result as ToolEvaluation.Incomplete).missingFieldIds
        )
    }

    @Test
    fun required_choice_is_not_silently_first_option() {
        val ibw = CalculatorRegistry.allCalculators.single { it.id == "ibw" }
        val result = ClinicalToolEvaluator.evaluate(
            ibw,
            mapOf("height" to CalcAnswer.Number(170.0)),
            setOf("height", "sex")
        )

        assertEquals(setOf("sex"), (result as ToolEvaluation.Incomplete).missingFieldIds)
    }

    @Test
    fun out_of_range_value_is_invalid() {
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "height" to CalcAnswer.Number(20.0)
        )
        val result = ClinicalToolEvaluator.evaluate(bmi, answers, setOf("weight", "height"))

        assertEquals("height", (result as ToolEvaluation.Invalid).errors.single().fieldId)
    }

    @Test
    fun hidden_required_field_is_not_missing() {
        val egfr = CalculatorRegistry.allCalculators.single { it.id == "egfr" }
        val answers = mapOf(
            "calc" to CalcAnswer.Choice(3.0, "2021 CKD-EPI Creatinine"),
            "sex" to CalcAnswer.Choice(1.0, "Male"),
            "age" to CalcAnswer.Number(60.0),
            "creatinine" to CalcAnswer.Number(1.0)
        )

        assertTrue(ClinicalToolEvaluator.evaluate(egfr, answers, answers.keys) is ToolEvaluation.Ready)
    }

    @Test
    fun valid_answers_return_ready_with_provenance() {
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "height" to CalcAnswer.Number(175.0)
        )
        val ready = ClinicalToolEvaluator.evaluate(bmi, answers, answers.keys) as ToolEvaluation.Ready

        assertEquals("22.9", ready.result.displayValue)
        assertEquals("bmi", ready.result.provenance.toolId)
    }

    @Test
    fun non_finite_number_is_invalid() {
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "height" to CalcAnswer.Number(Double.NaN)
        )
        val result = ClinicalToolEvaluator.evaluate(bmi, answers, answers.keys)

        assertEquals("height", (result as ToolEvaluation.Invalid).errors.single().fieldId)
    }

    @Test
    fun choice_outside_declared_options_is_invalid() {
        val ibw = CalculatorRegistry.allCalculators.single { it.id == "ibw" }
        val answers = mapOf(
            "height" to CalcAnswer.Number(170.0),
            "sex" to CalcAnswer.Choice(99.0, "Unknown")
        )
        val result = ClinicalToolEvaluator.evaluate(ibw, answers, answers.keys)

        assertEquals("sex", (result as ToolEvaluation.Invalid).errors.single().fieldId)
    }

    @Test
    fun number_answer_for_select_field_is_invalid() {
        val ibw = CalculatorRegistry.allCalculators.single { it.id == "ibw" }
        val answers = mapOf(
            "height" to CalcAnswer.Number(170.0),
            "sex" to CalcAnswer.Number(1.0)
        )
        val result = ClinicalToolEvaluator.evaluate(ibw, answers, answers.keys)

        assertEquals("sex", (result as ToolEvaluation.Invalid).errors.single().fieldId)
    }

    @Test
    fun visible_optional_unanswered_field_is_omitted_without_blocking_or_defaulting() {
        var receivedInputs: Map<String, Double> = emptyMap()
        val calculator = object : Calculator {
            override val id = "optional"
            override val name = "Optional input fixture"
            override val category = "Test"
            override val description = "Optional input behavior fixture"
            override val fields = listOf(
                CalcField("required", "Required", "number"),
                CalcField("optional", "Optional", "number", default = 99.0, required = false),
            )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                receivedInputs = inputs
                return CalcResult(inputs.getValue("required").toString(), "points")
            }
        }

        val result = ClinicalToolEvaluator.evaluate(
            calculator,
            answers = mapOf("required" to CalcAnswer.Number(1.0)),
            visibleFieldIds = setOf("required", "optional"),
        )

        assertTrue(result is ToolEvaluation.Ready)
        assertEquals(mapOf("required" to 1.0), receivedInputs)
    }

    @Test
    fun audit_c_uses_registry_threshold_text_as_structured_result_band() {
        val audit = CalculatorRegistry.allCalculators.single { it.id == "audit_c" }
        val answers = audit.fields.associate { field ->
            field.id to CalcAnswer.Choice(
                value = if (field.id == "frequency") 3.0 else 0.0,
                optionLabel = field.options!!.single { it.value == if (field.id == "frequency") 3.0 else 0.0 }.label,
            )
        }

        val ready = ClinicalToolEvaluator.evaluate(audit, answers, answers.keys) as ToolEvaluation.Ready

        assertEquals("For females: score >=3 is consistent with alcohol misuse. For males: normal alcohol consumption.", ready.result.band?.label)
    }

    @Test
    fun anc_returns_severity_implications_actions_breakdown_and_reference() {
        val anc = CalculatorRegistry.allCalculators.single { it.id == "anc" }
        val answers = mapOf(
            "wbc" to CalcAnswer.Number(1.0),
            "neutrophils" to CalcAnswer.Number(40.0),
            "bands" to CalcAnswer.Number(0.0),
        )

        val result = (ClinicalToolEvaluator.evaluate(anc, answers, answers.keys) as ToolEvaluation.Ready).result

        assertEquals("Severe neutropenia", result.band?.label)
        assertEquals("red", result.band?.color)
        assertTrue(result.interpretation.orEmpty().contains("400"))
        assertTrue(result.implications.any { it.contains("infection", ignoreCase = true) })
        assertTrue(result.suggestedActions.any { it.contains("fever", ignoreCase = true) })
        assertTrue(result.breakdown.any { it.label == "ANC formula" })
        assertTrue(result.limitations.any { it.contains("reference range", ignoreCase = true) })
        assertTrue(result.references.isNotEmpty())
    }

    @Test
    fun fracture_index_uses_published_age_and_chair_rise_points_and_explains_scope() {
        val fracture = CalculatorRegistry.allCalculators.single { it.id == "fracture_index_no_bmd" }
        val age85 = fracture.fields.single { it.id == "age" }.options!!.single { it.label.contains("85") }
        val armsYes = fracture.fields.single { it.id == "arms" }.options!!.single { it.label == "Yes" }
        assertEquals(5.0, age85.value, 0.0)
        assertEquals(2.0, armsYes.value, 0.0)
        val answers = fracture.fields.associate { field ->
            val option = when (field.id) {
                "age" -> age85
                "arms" -> armsYes
                else -> field.options!!.single { it.label == "No" }
            }
            field.id to CalcAnswer.Choice(option.value, option.label)
        }

        val result = (ClinicalToolEvaluator.evaluate(fracture, answers, answers.keys) as ToolEvaluation.Ready).result

        assertEquals("7", result.displayValue)
        assertTrue(result.interpretation.orEmpty().contains("higher", ignoreCase = true))
        assertTrue(result.suggestedActions.any { it.contains("BMD", ignoreCase = true) || it.contains("fracture", ignoreCase = true) })
        assertTrue(result.limitations.any { it.contains("postmenopausal", ignoreCase = true) })
        assertTrue(result.references.any { it.text.contains("Black", ignoreCase = true) })
    }

    @Test
    fun rcri_two_factors_returns_clinical_context_and_factor_breakdown() {
        val rcri = CalculatorRegistry.allCalculators.single { it.id == "rcri" }
        val answers = rcri.fields.associate { field ->
            val yes = field.id in setOf("surgery", "ihd")
            val option = field.options!!.single { it.label == if (yes) "Yes" else "No" }
            field.id to CalcAnswer.Choice(option.value, option.label)
        }

        val result = (ClinicalToolEvaluator.evaluate(rcri, answers, answers.keys) as ToolEvaluation.Ready).result

        assertEquals("Elevated perioperative cardiac risk", result.band?.label)
        assertTrue(result.implications.any { it.contains("noncardiac surgery", ignoreCase = true) })
        assertTrue(result.suggestedActions.any { it.contains("functional capacity", ignoreCase = true) })
        assertEquals(6, result.breakdown.size)
        assertTrue(result.limitations.any { it.contains("testing", ignoreCase = true) })
        assertTrue(result.references.any { it.text.contains("Lee", ignoreCase = true) })
    }

    @Test
    fun every_ready_native_result_has_an_input_breakdown_and_limitation() {
        val answers = mapOf(
            "weight" to CalcAnswer.Number(70.0),
            "height" to CalcAnswer.Number(175.0),
        )

        val result = (ClinicalToolEvaluator.evaluate(bmi, answers, answers.keys) as ToolEvaluation.Ready).result

        assertEquals(listOf("Weight", "Height"), result.breakdown.map(ResultComponent::label))
        assertTrue(result.limitations.isNotEmpty())
    }
}
