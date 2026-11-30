package com.example.myapplication.data

import java.util.Locale

internal data class NativeCalculatorResultGuidance(
    val band: ResultBand?,
    val interpretation: String,
    val implications: List<String>,
    val suggestedActions: List<String>,
    val breakdown: List<ResultComponent>,
    val limitations: List<String>,
    val references: List<LocalReference>,
)

/** Independently authored, source-cited interpretation layered over validated native formulas. */
internal object NativeCalculatorGuidance {
    fun build(
        calculator: Calculator,
        computed: CalcResult,
        inputs: Map<String, Double>,
        answers: Map<String, CalcAnswer>,
        visibleFieldIds: Set<String>,
        declaredBand: ResultBand?,
    ): NativeCalculatorResultGuidance {
        val genericBreakdown = calculator.fields
            .filter { it.id in visibleFieldIds }
            .mapNotNull { field -> breakdown(field, answers[field.id], computed.unit == "points") }
        val existingReferences = calculator.references.map(::LocalReference)
        return when (calculator.id) {
            "anc" -> anc(computed, inputs, genericBreakdown, existingReferences)
            "fracture_index_no_bmd" -> fractureIndex(computed, genericBreakdown, existingReferences)
            "rcri" -> rcri(computed, genericBreakdown, existingReferences)
            else -> NativeCalculatorResultGuidance(
                band = declaredBand,
                interpretation = computed.label?.takeIf(String::isNotBlank)
                    ?: declaredBand?.label
                    ?: buildString {
                        append(calculator.name)
                        append(" result: ")
                        append(computed.value)
                        computed.unit.takeIf(String::isNotBlank)?.let { append(" ").append(it) }
                        append('.')
                    },
                implications = emptyList(),
                suggestedActions = listOf(
                    "Interpret this result with the patient's presentation, trend, and applicable local guidance.",
                ),
                breakdown = genericBreakdown,
                limitations = listOf(
                    "This calculator supports but does not replace clinical assessment; verify the inputs and intended population.",
                ),
                references = existingReferences,
            )
        }
    }

    private fun anc(
        computed: CalcResult,
        inputs: Map<String, Double>,
        genericBreakdown: List<ResultComponent>,
        references: List<LocalReference>,
    ): NativeCalculatorResultGuidance {
        val value = computed.value.toDoubleOrNull() ?: 0.0
        val band = when {
            value < 500.0 -> ResultBand("Severe neutropenia", "red")
            value < 1_000.0 -> ResultBand("Moderate neutropenia", "orange")
            value < 1_500.0 -> ResultBand("Mild neutropenia", "yellow")
            else -> ResultBand("No neutropenia by the conventional 1,500 cells/µL cutoff", "green")
        }
        val implications = when {
            value < 500.0 -> listOf(
                "Risk of serious bacterial and fungal infection is substantially increased, especially if the neutropenia is prolonged.",
            )
            value < 1_500.0 -> listOf(
                "Infection risk depends on the depth, duration, trajectory, cause, and the patient's immune status.",
            )
            else -> listOf(
                "The calculated ANC is above the conventional adult neutropenia cutoff; clinical context and the laboratory range still apply.",
            )
        }
        val actions = buildList {
            if (value < 1_000.0) {
                add("If fever (38.0 °C or higher) or systemic illness is present, use the urgent local neutropenic-fever pathway.")
            }
            add("Review the CBC trend, medications, recent infection or chemotherapy, and the expected duration of neutropenia.")
        }
        val formula = "${format(inputs["wbc"])} × 1,000 × (${format(inputs["neutrophils"])} + ${format(inputs["bands"])}) / 100"
        return NativeCalculatorResultGuidance(
            band = band,
            interpretation = "ANC is ${computed.value} cells/µL, classified here as ${band.label.lowercase(Locale.ROOT)}.",
            implications = implications,
            suggestedActions = actions,
            breakdown = genericBreakdown + ResultComponent("ANC formula", formula, "cells/µL"),
            limitations = listOf(
                "ANC reference ranges vary by age, laboratory, ancestry, and Duffy-null status; interpret the trend and clinical setting.",
                "A single ANC does not describe neutropenia duration or marrow reserve.",
            ),
            references = references,
        )
    }

    private fun fractureIndex(
        computed: CalcResult,
        breakdown: List<ResultComponent>,
        references: List<LocalReference>,
    ): NativeCalculatorResultGuidance {
        val score = computed.value.toIntOrNull() ?: 0
        val band = when (score) {
            in 0..2 -> ResultBand("Lower FRACTURE Index score", "green")
            in 3..5 -> ResultBand("Intermediate FRACTURE Index score", "yellow")
            in 6..9 -> ResultBand("Higher FRACTURE Index score", "orange")
            else -> ResultBand("Very high FRACTURE Index score", "red")
        }
        return NativeCalculatorResultGuidance(
            band = band,
            interpretation = "A score of $score is a ${band.label.lowercase(Locale.ROOT)}; higher scores were associated with greater five-year fracture risk in the validation cohorts.",
            implications = listOf(
                "The index is a risk-stratification aid, not a diagnosis of osteoporosis or an individual treatment threshold.",
            ),
            suggestedActions = listOf(
                "Integrate prior fragility fracture, falls risk, medications, and current guideline-based fracture assessment.",
                "Consider BMD testing or a contemporary validated fracture-risk tool when it would change management.",
            ),
            breakdown = breakdown,
            limitations = listOf(
                "Developed in older postmenopausal women and validated in predominantly White female cohorts; generalizability is limited.",
                "This no-BMD version predicts five-year fracture risk and is not interchangeable with FRAX or a DXA result.",
            ),
            references = references,
        )
    }

    private fun rcri(
        computed: CalcResult,
        breakdown: List<ResultComponent>,
        references: List<LocalReference>,
    ): NativeCalculatorResultGuidance {
        val score = computed.value.toIntOrNull() ?: 0
        val band = when (score) {
            0 -> ResultBand("Lowest RCRI class", "green")
            1 -> ResultBand("Increased perioperative cardiac risk", "yellow")
            2 -> ResultBand("Elevated perioperative cardiac risk", "orange")
            else -> ResultBand("High perioperative cardiac risk", "red")
        }
        return NativeCalculatorResultGuidance(
            band = band,
            interpretation = "$score of 6 RCRI predictors are present: ${band.label.lowercase(Locale.ROOT)}.",
            implications = listOf(
                "RCRI estimates the relative risk of major cardiac complications in adults undergoing noncardiac surgery; risk rises as predictors accumulate.",
            ),
            suggestedActions = listOf(
                "Combine the score with active cardiac conditions, surgical urgency and risk, functional capacity, and current perioperative guidance.",
                "Order further testing only when its result is expected to change perioperative management.",
            ),
            breakdown = breakdown,
            limitations = listOf(
                "RCRI alone does not decide whether surgery should proceed or whether cardiac testing is indicated.",
                "Absolute event rates vary across procedures, populations, outcome definitions, and contemporary care.",
            ),
            references = references,
        )
    }

    private fun breakdown(field: CalcField, answer: CalcAnswer?, pointScore: Boolean): ResultComponent? =
        when (answer) {
            is CalcAnswer.Number -> ResultComponent(field.label, format(answer.value), field.unit)
            is CalcAnswer.Choice -> ResultComponent(
                field.label,
                if (pointScore) "${answer.optionLabel} (${formatPoints(answer.value)})" else answer.optionLabel,
            )
            null, CalcAnswer.Unanswered -> null
        }

    private fun format(value: Double?): String = when {
        value == null -> "0"
        value % 1.0 == 0.0 -> value.toLong().toString()
        else -> String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }

    private fun formatPoints(value: Double): String = when {
        value == 0.0 -> "+0 points"
        value == 1.0 -> "+1 point"
        else -> "+${format(value)} points"
    }
}
