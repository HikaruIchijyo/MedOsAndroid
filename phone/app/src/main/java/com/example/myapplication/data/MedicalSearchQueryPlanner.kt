package com.example.myapplication.data

/**
 * Bounded clinical abbreviation planning. Known abbreviations may broaden retrieval, but spelling
 * corrections remain opt-in and multiword clinical queries are never silently rewritten.
 */
internal object MedicalSearchQueryPlanner {
    private const val MAX_ABBREVIATION_LENGTH = 12
    private const val MAX_EXPANSIONS = 2
    private const val ABBREVIATION_PENALTY = 45.0

    fun isAbbreviationCandidate(query: String): Boolean {
        val normalized = MedicalQueryNormalizer().normalized(query)
        return normalized.tokens.size == 1 && normalized.normalized.length in 2..MAX_ABBREVIATION_LENGTH
    }

    fun variants(
        query: String,
        suggestions: List<SearchSuggestion>,
    ): List<QueryVariant> {
        if (!isAbbreviationCandidate(query)) return emptyList()
        val normalized = MedicalQueryNormalizer.normalize(query)
        val installedExpansions = suggestions.asSequence()
            .filter(SearchSuggestion::isAbbreviation)
            .map(SearchSuggestion::display)
        val fallbackExpansions = COMMON_CLINICAL_ABBREVIATIONS[normalized].orEmpty().asSequence()
        return (installedExpansions + fallbackExpansions)
            .map(String::trim)
            .filter(String::isNotBlank)
            .filter { MedicalQueryNormalizer.normalize(it) != normalized }
            .distinctBy(MedicalQueryNormalizer::normalize)
            .take(MAX_EXPANSIONS)
            .map { QueryVariant(it, QueryVariantKind.ABBREVIATION, ABBREVIATION_PENALTY) }
            .toList()
    }

    private val COMMON_CLINICAL_ABBREVIATIONS = mapOf(
        "acs" to listOf("acute coronary syndrome"),
        "af" to listOf("atrial fibrillation"),
        "afib" to listOf("atrial fibrillation"),
        "aki" to listOf("acute kidney injury"),
        "anc" to listOf("absolute neutrophil count"),
        "ards" to listOf("acute respiratory distress syndrome"),
        "bmi" to listOf("body mass index"),
        "chf" to listOf("heart failure"),
        "ckd" to listOf("chronic kidney disease"),
        "copd" to listOf("chronic obstructive pulmonary disease"),
        "crcl" to listOf("creatinine clearance"),
        "cva" to listOf("stroke"),
        "dka" to listOf("diabetic ketoacidosis"),
        "dvt" to listOf("deep vein thrombosis"),
        "gfr" to listOf("glomerular filtration rate"),
        "hf" to listOf("heart failure"),
        "mi" to listOf("myocardial infarction"),
        "pe" to listOf("pulmonary embolism"),
        "pna" to listOf("pneumonia"),
        "qtc" to listOf("corrected qt interval"),
        "rcri" to listOf("revised cardiac risk index"),
        "sirs" to listOf("systemic inflammatory response syndrome"),
        "uti" to listOf("urinary tract infection"),
    )
}
