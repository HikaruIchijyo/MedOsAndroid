package com.example.myapplication.data

// --- Amboss Models ---
data class AmbossTOCNode(
    val id: Int,
    val name: String,
    val docId: Int?,
    val section: String?,
    val parentId: Int?,
    val leaf: Int
)

data class AmbossDoc(
    val id: Int,
    val title: String,
    val path: String?,
    val docEnc: String
)

// --- UpToDate Models ---
data class UtdTopic(
    val id: Int,
    val contentJson: String
)

data class UtdTopicMetadata(
    val id: Int,
    val title: String,
    val section: String
)

// --- Drugs Models ---
data class Drug(
    val drugId: Int,
    val genericName: String,
    val drugClass: String?,
    val regulatoryStatus: String?,
    val hasBlackBox: Boolean
)

data class DrugBrand(
    val id: Int,
    val drugId: Int,
    val brandName: String,
    val country: String?
)

data class DrugQuickInfo(
    val drugId: Int,
    val genericName: String,
    val brandNames: String?,
    val drugClass: String?,
    val doseSnippet: String?,
    val bbwSnippet: String?,
    val regulatoryStatus: String?
)

data class DrugSection(
    val id: Int,
    val drugId: Int,
    val sectionKey: String,
    val source: String?,
    val contentHtml: String?,
    val contentText: String?
)

// --- Glossary and Concepts ---
data class GlossaryTerm(
    val term: String,
    val expansion: String?,
    val definition: String?,
    val source: String?,
    val sourceId: String?
)

data class ConceptLink(
    val sourceA: String,
    val idA: String,
    val titleA: String,
    val sourceB: String,
    val idB: String,
    val titleB: String,
    val similarity: Double
)

// --- QBank Models ---
data class Subject(
    val id: Int,
    val name: String,
    val count: Int
)

data class System(
    val id: Int,
    val name: String,
    val count: Int
)

data class QbankQuestion(
    val bank: String = "step2",
    val id: Int,
    val questionEnc: String,
    val explanationEnc: String,
    val corrAns: Int, // 1-based index
    val subId: Int,
    val sysId: Int,
    val title: String?,
    val questionType: Int?,
    val mediaName: String?,
    val otherMedias: String?,
    val parentQId: Int?
)

data class QbankAnswer(
    val id: Int,
    val qId: Int,
    val answerId: Int,
    val answerTextEnc: String,
    val correctPercentage: Int?
)

data class QbankBankInfo(
    val id: String,
    val label: String,
    val questionCount: Int,
    val available: Boolean
)

data class CalculatorCatalogEntry(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val source: String,
    val references: List<String> = emptyList(),
    val searchText: String = "",
    val executionStatus: CalculatorExecutionStatus = CalculatorExecutionStatus.REFERENCE,
    val localContent: LocalContentLocator? = null,
    val importedDefinition: ImportedCalculatorDefinition? = null,
)

enum class CalculatorExecutionStatus { VALIDATED, REFERENCE, UNAVAILABLE_DATA }

sealed interface LocalContentLocator {
    data class NativeCalculator(val calculatorId: String) : LocalContentLocator
    data class LexiDocument(val documentId: String) : LocalContentLocator
    data class UtdTopic(val topicId: String, val anchor: String?) : LocalContentLocator
}

/** Canonical stable IDs shared by search, catalog loading, and deep-link routing. */
object CalculatorCatalogIds {
    private val nativeAliases = mapOf(
        "creatinine" to "cockcroft",
        "meld-na" to "meld_na",
        "curb-65" to "curb65",
        "chads-vasc" to "cha2ds2vasc",
        "wells-dvt" to "wells_dvt",
    )

    fun normalize(rawId: String): String {
        val cleaned = rawId.trim().lowercase()
            .substringBefore('&')
            .substringBefore('?')
            .removePrefix("calc://")
            .removePrefix("calculator://")
        val canonical = when {
            cleaned.startsWith("lexi-calc:") -> normalizeLexiCalculator(cleaned.substringAfter(':'))
            cleaned.startsWith("lexi:") -> "lexi_${cleaned.substringAfter(':')}"
            cleaned.startsWith("lexi-") -> "lexi_${cleaned.substringAfter('-')}"
            cleaned.startsWith("mdcalc:") -> "mdcalc_${cleaned.substringAfter(':')}"
            cleaned.startsWith("mdcalc-") -> "mdcalc_${cleaned.substringAfter('-')}"
            cleaned.startsWith("native:") -> cleaned.substringAfter(':')
            cleaned.startsWith("calculator:") -> cleaned.substringAfter(':')
            cleaned.startsWith("calc:") -> cleaned.substringAfter(':')
            else -> cleaned
        }
        return nativeAliases[canonical] ?: canonical
    }

    private fun normalizeLexiCalculator(nestedId: String): String = when {
        nestedId.startsWith("mdcalc_") -> nestedId
        nestedId.startsWith("mdcalc:") -> "mdcalc_${nestedId.substringAfter(':')}"
        nestedId.startsWith("mdcalc-") -> "mdcalc_${nestedId.substringAfter('-')}"
        else -> "lexi_$nestedId"
    }
}

data class ImportedCalculatorField(
    val id: String,
    val label: String,
    val type: String?,
    val unit: String?,
    val options: List<ImportedCalculatorOption> = emptyList(),
)

data class ImportedCalculatorOption(
    val value: String,
    val label: String,
)

data class ImportedCalculatorDetails(
    val whenToUseText: String?,
    val notesText: String?,
    val rawText: String?,
)

data class ImportedCalculatorReference(
    val text: String,
    val locator: String?,
)

data class ImportedCalculatorDefinition(
    val sourceId: String,
    val title: String,
    val fields: List<ImportedCalculatorField>,
    val formula: String?,
    val equationLogicText: String?,
    val details: ImportedCalculatorDetails,
    val references: List<ImportedCalculatorReference>,
)

data class ImportedCalculatorOutput(
    val name: String,
    val value: String,
    val valueText: String?,
    val message: String?,
)

/** Small, user-facing taxonomy for why a bundled local formula did not produce results. */
enum class FormulaFailureReason {
    INVALID_INPUT,
    BLOCKED_ACCESS,
    UNSUPPORTED_OPERATION,
    STATIC_VALIDATION,
    EXECUTION_BUDGET,
    RUNTIME,
}

object ImportedCalculationMessages {
    private const val MAX_FAILURE_DETAIL_CHARS = 160

    fun failure(
        reason: FormulaFailureReason?,
        fallback: String? = null,
        detail: String? = null,
    ): String = when (reason) {
        FormulaFailureReason.INVALID_INPUT ->
            fallback?.takeIf { it.isNotBlank() } ?: "Enter a finite number for every local input."
        FormulaFailureReason.BLOCKED_ACCESS ->
            "This formula uses blocked local operations. Reference details are shown below."
        FormulaFailureReason.UNSUPPORTED_OPERATION, FormulaFailureReason.STATIC_VALIDATION ->
            withVisibleDetail(
                "This formula uses unsupported local operations. Reference details are shown below.",
                detail,
            )
        FormulaFailureReason.EXECUTION_BUDGET ->
            "This local formula exceeded its fixed time budget. Reference details are shown below."
        FormulaFailureReason.RUNTIME ->
            "This local formula could not be evaluated. Reference details are shown below."
        null -> fallback?.takeIf { it.isNotBlank() }
            ?: "This local formula could not be evaluated. Reference details are shown below."
    }

    /**
     * Appends an engine rejection detail only when it adds visible information: one line,
     * no control characters, bounded length, and never a copy of the headline itself.
     */
    private fun withVisibleDetail(headline: String, detail: String?): String {
        val cleaned = detail
            ?.map { character ->
                if (character == '\n' || character == '\r' || character == '\t' ||
                    Character.isISOControl(character)
                ) {
                    ' '
                } else {
                    character
                }
            }
            ?.joinToString("")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals(headline, ignoreCase = true) }
            ?: return headline
        val capped = if (cleaned.length > MAX_FAILURE_DETAIL_CHARS) {
            cleaned.take(MAX_FAILURE_DETAIL_CHARS - 1).trimEnd() + "…"
        } else {
            cleaned
        }
        return "$headline $capped"
    }

    fun inputNeeded(): String = "Enter values, then calculate locally."
}

/** Immutable imported-calculator execution state, keyed to the exact raw input snapshot. */
data class ImportedCalculationState(
    val inputSnapshot: Map<String, String>,
    val generation: Long,
    val outputs: List<ImportedCalculatorOutput> = emptyList(),
    val error: String? = null,
    val loading: Boolean = false,
    val status: CalculatorExecutionStatus = CalculatorExecutionStatus.VALIDATED,
    val reason: FormulaFailureReason? = null,
) {
    fun inputsChanged(inputs: Map<String, String>): ImportedCalculationState =
        if (inputs == inputSnapshot) this
        else ImportedCalculationState(
            inputs.toMap(),
            generation + 1L,
            status = status,
        )

    fun start(inputs: Map<String, String>): ImportedCalculationState {
        val current = inputsChanged(inputs)
        return current.copy(
            outputs = emptyList(),
            error = null,
            loading = true,
            status = CalculatorExecutionStatus.VALIDATED,
            reason = null,
        )
    }

    fun correctableError(
        message: String,
        reason: FormulaFailureReason = FormulaFailureReason.INVALID_INPUT,
    ): ImportedCalculationState = copy(
        outputs = emptyList(),
        error = message,
        loading = false,
        status = CalculatorExecutionStatus.VALIDATED,
        reason = reason,
    )

    fun completeSuccess(
        completedGeneration: Long,
        completedInputs: Map<String, String>,
        result: List<ImportedCalculatorOutput>,
    ): ImportedCalculationState =
        if (completedGeneration == generation && completedInputs == inputSnapshot) {
            copy(outputs = result, error = null, loading = false, reason = null)
        } else this

    fun completeRuntimeFailure(
        completedGeneration: Long,
        completedInputs: Map<String, String>,
        message: String,
        reason: FormulaFailureReason = FormulaFailureReason.RUNTIME,
    ): ImportedCalculationState =
        if (completedGeneration == generation && completedInputs == inputSnapshot) {
            copy(
                outputs = emptyList(),
                error = message,
                loading = false,
                status = CalculatorExecutionStatus.REFERENCE,
                reason = reason,
            )
        } else this

    companion object {
        fun initial(inputs: Map<String, String>): ImportedCalculationState =
            ImportedCalculationState(inputs.toMap(), generation = 0L)
    }
}

/** Holds a calculator deep-link until the local catalog is ready to resolve it. */
class CalculatorSelectionState(requestedId: String? = null) {
    var requestedId: String? = requestedId?.let(CalculatorCatalogIds::normalize)
        private set
    var selectedEntry: CalculatorCatalogEntry? = null
        private set
    var unavailableId: String? = null
        private set

    fun onCatalogLoaded(entries: List<CalculatorCatalogEntry>) {
        val id = requestedId ?: return
        selectedEntry = entries.firstOrNull { CalculatorCatalogIds.normalize(it.id) == id }
        unavailableId = if (selectedEntry == null) id else null
        requestedId = null
    }
}

// --- Global Search Models ---
data class SearchResult(
    val id: String, // String representation of doc_id or qid
    val title: String,
    val previewText: String,
    val source: SearchSource,
    val extra: String? = null, // Optional extra info (e.g. drug class, question subject)
    val kind: String? = null,  // global_search kind: question, uworld_table, clinic_image, topic, ...
    val href: String? = null   // original href from the index, used to resolve non-question targets
)

/**
 * A definition chip shown above the result list — UMLS concept or glossary term.
 * Mirrors the desktop `/search` `definition` payload.
 */
data class SearchDefinition(
    val term: String,
    val expansion: String?,   // e.g. MI → "Myocardial infarction"
    val definition: String?,  // one-line concept definition
    val source: String?,      // "UMLS · disease", "Glossary", ...
    val cui: String? = null   // UMLS concept id — powers the cross-source concept card
)

/** Results for one source, capped, in relevance order (one section in the grouped UI). */
data class SearchGroup(
    val source: SearchSource,
    val items: List<SearchResult>
)

/**
 * Grouped, source-balanced search result — the structural twin of the desktop
 * `unified_search(grouped=true)` response. [groups] are in clinical-priority order
 * and each is capped so no single high-volume source (UpToDate has 21k topics)
 * can bury the others; [flat] is a diversified round-robin merge for the "All" tab.
 */
data class GroupedSearch(
    val definition: SearchDefinition?,
    val groups: List<SearchGroup>,
    val flat: List<SearchResult>
)

enum class SearchSource {
    AMBOSS,
    UTD,
    DRUGS,
    QBANK,
    UWORLD_LIB,
    CALC,
    FIRSTAID,
    DISEASES,
    BOOKS;

    fun displayName(): String = when (this) {
        AMBOSS -> "AMBOSS"
        UTD -> "UpToDate"
        DRUGS -> "Drugs"
        QBANK -> "QBank"
        UWORLD_LIB -> "UWorld Lib"
        CALC -> "Calculators"
        FIRSTAID -> "First Aid"
        DISEASES -> "Diseases"
        BOOKS -> "Library"
    }

    fun accentColor(): androidx.compose.ui.graphics.Color = when (this) {
        AMBOSS -> com.example.myapplication.ui.theme.MedTeal
        UTD -> com.example.myapplication.ui.theme.MedGreen
        DRUGS -> com.example.myapplication.ui.theme.MedPurple
        QBANK -> com.example.myapplication.ui.theme.MedOrange
        UWORLD_LIB -> com.example.myapplication.ui.theme.MedCyan
        CALC -> com.example.myapplication.ui.theme.MedTeal
        FIRSTAID -> com.example.myapplication.ui.theme.MedPink
        DISEASES -> com.example.myapplication.ui.theme.MedRed
        BOOKS -> com.example.myapplication.ui.theme.MedCyan
    }
}
