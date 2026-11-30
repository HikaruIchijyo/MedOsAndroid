package com.example.myapplication.data

sealed interface CalcAnswer {
    data object Unanswered : CalcAnswer
    data class Number(val value: Double) : CalcAnswer
    data class Choice(val value: Double, val optionLabel: String) : CalcAnswer
}

data class FieldError(
    val fieldId: String,
    val message: String
)

data class ResultBand(
    val label: String,
    val color: String
)

data class ResultComponent(
    val label: String,
    val value: String,
    val unit: String? = null
)

data class LocalReference(
    val text: String,
    val locator: String? = null
)

data class ResultProvenance(
    val toolId: String,
    val toolName: String,
    val source: String = "Native calculator"
)

data class ClinicalResult(
    val displayValue: String,
    val unit: String?,
    val band: ResultBand?,
    val interpretation: String?,
    val implications: List<String>,
    val suggestedActions: List<String>,
    val breakdown: List<ResultComponent>,
    val limitations: List<String>,
    val references: List<LocalReference>,
    val provenance: ResultProvenance
)

sealed interface ToolEvaluation {
    data class Incomplete(val missingFieldIds: Set<String>) : ToolEvaluation
    data class Invalid(val errors: List<FieldError>) : ToolEvaluation
    data class Ready(val result: ClinicalResult) : ToolEvaluation
}
