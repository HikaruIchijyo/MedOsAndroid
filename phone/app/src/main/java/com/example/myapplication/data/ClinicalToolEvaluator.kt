package com.example.myapplication.data

object ClinicalToolEvaluator {
    /** Converts legacy deep-link answers before they become form state. */
    fun canonicalInitialAnswers(
        calculator: Calculator,
        incomingAnswers: Map<String, CalcAnswer>
    ): Map<String, CalcAnswer> {
        if (calculator.id !in setOf("cha2ds2vasc", "timi_stemi")) return incomingAnswers

        val canonical = incomingAnswers - setOf("age75", "age65")
        if ("age" in canonical) return canonical

        val age75 = incomingAnswers["age75"].numericValue()
        val age65 = incomingAnswers["age65"].numericValue()
        val age = when {
            age75 != null && age75 > 0.0 -> 75.0
            age65 != null && age65 > 0.0 -> 65.0
            age75 != null || age65 != null -> 64.0
            else -> null
        }
        return age?.let { canonical + ("age" to CalcAnswer.Number(it)) } ?: canonical
    }

    fun evaluate(
        calculator: Calculator,
        answers: Map<String, CalcAnswer>,
        visibleFieldIds: Set<String>,
        rawNumberInputs: Map<String, String> = emptyMap()
    ): ToolEvaluation {
        val errors = calculator.fields
            .filter { it.id in visibleFieldIds }
            .mapNotNull { field ->
                val rawValue = rawNumberInputs[field.id]
                if (field.type == "number" && !rawValue.isNullOrBlank() && rawValue.toDoubleOrNull() == null) {
                    FieldError(field.id, "Enter a valid number.")
                } else when (val answer = answers[field.id]) {
                    is CalcAnswer.Number -> {
                        when {
                            field.type != "number" -> FieldError(field.id, "A choice is required.")
                            !answer.value.isFinite() -> FieldError(field.id, "Value must be finite.")
                            answer.value < (field.min ?: Double.NEGATIVE_INFINITY) ||
                                answer.value > (field.max ?: Double.POSITIVE_INFINITY) ->
                                FieldError(field.id, "Value is outside the allowed range.")
                            else -> null
                        }
                    }
                    is CalcAnswer.Choice -> {
                        if (field.options.orEmpty().none {
                                it.value == answer.value && it.label == answer.optionLabel
                            }
                        ) {
                            FieldError(field.id, "Select a declared option.")
                        } else {
                            null
                        }
                    }
                    null, CalcAnswer.Unanswered -> null
                }
            }

        if (errors.isNotEmpty()) {
            return ToolEvaluation.Invalid(errors)
        }

        val missingFieldIds = calculator.fields
            .filter { it.id in visibleFieldIds && it.required }
            .filter { answers[it.id] == null || answers[it.id] is CalcAnswer.Unanswered }
            .mapTo(linkedSetOf()) { it.id }

        if (missingFieldIds.isNotEmpty()) {
            return ToolEvaluation.Incomplete(missingFieldIds)
        }

        val inputs = calculator.fields
            .filter { it.id in visibleFieldIds }
            .mapNotNull { field ->
                val value = when (val answer = answers[field.id]) {
                    is CalcAnswer.Number -> answer.value
                    is CalcAnswer.Choice -> answer.value
                    null, CalcAnswer.Unanswered -> null
                }
                value?.let { field.id to it }
            }
            .toMap()
        val computed = calculator.compute(inputs)
        val numericValue = computed.value.toDoubleOrNull()
        val band = numericValue?.let { value ->
            calculator.bands.firstOrNull { candidate ->
                (candidate.min == null || value >= candidate.min) &&
                    (candidate.max == null || value <= candidate.max)
            }
        }?.let { ResultBand(it.label, it.color) }

        val guidance = NativeCalculatorGuidance.build(
            calculator = calculator,
            computed = computed,
            inputs = inputs,
            answers = answers,
            visibleFieldIds = visibleFieldIds,
            declaredBand = band,
        )

        return ToolEvaluation.Ready(
            ClinicalResult(
                displayValue = computed.value,
                unit = computed.unit.takeIf { it.isNotBlank() },
                band = guidance.band,
                interpretation = guidance.interpretation,
                implications = guidance.implications,
                suggestedActions = guidance.suggestedActions,
                breakdown = guidance.breakdown,
                limitations = guidance.limitations,
                references = guidance.references,
                provenance = ResultProvenance(
                    toolId = calculator.id,
                    toolName = calculator.name
                )
            )
        )
    }

    private fun CalcAnswer?.numericValue(): Double? = when (this) {
        is CalcAnswer.Number -> value
        is CalcAnswer.Choice -> value
        null, CalcAnswer.Unanswered -> null
    }

}
