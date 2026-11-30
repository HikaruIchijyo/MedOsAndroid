package com.example.myapplication.data

enum class ClinicalSex { MALE, FEMALE }

sealed interface OrganCalculation {
    data class Incomplete(val prompt: String) : OrganCalculation
    data class Invalid(val prompt: String) : OrganCalculation
    data class Value(val value: Double) : OrganCalculation
}

data class ChildPughClassification(val score: Int, val classification: String)

object OrganCalculatorState {
    fun cockcroftGault(
        age: Double?,
        weightKg: Double?,
        creatinineMgDl: Double?,
        sex: ClinicalSex?,
    ): OrganCalculation {
        if (age == null || weightKg == null || creatinineMgDl == null) {
            return OrganCalculation.Incomplete("Enter age, weight, and serum creatinine.")
        }
        if (sex == null) return OrganCalculation.Incomplete("Select sex for the Cockcroft-Gault equation.")
        if (!age.isFinite() || age !in 0.0..140.0 || !weightKg.isFinite() || weightKg !in 0.1..500.0 ||
            !creatinineMgDl.isFinite() || creatinineMgDl <= 0.0
        ) return OrganCalculation.Invalid("Enter valid age, weight, and positive serum creatinine values.")
        val sexFactor = if (sex == ClinicalSex.FEMALE) 0.85 else 1.0
        return OrganCalculation.Value((((140.0 - age) * weightKg) / (72.0 * creatinineMgDl) * sexFactor).coerceAtLeast(0.0))
    }

    fun childPughClass(
        bilirubin: Int?,
        albumin: Int?,
        inr: Int?,
        ascites: Int?,
        encephalopathy: Int?,
    ): ChildPughClassification? {
        val scores = listOf(bilirubin, albumin, inr, ascites, encephalopathy)
        if (scores.any { it == null || it !in 1..3 }) return null
        val total = scores.sumOf { it!! }
        val classification = when {
            total <= 6 -> "A"
            total <= 9 -> "B"
            else -> "C"
        }
        return ChildPughClassification(total, classification)
    }
}
