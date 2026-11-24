package com.medos.mobile.data

import kotlinx.serialization.Serializable

enum class Source(val label: String) { UpToDate("UpToDate"), Drugs("Drugs"), Calculators("Calculators"), QBank("QBank"), Glossary("Glossary"), Library("Library") }
@Serializable
data class ContentItem(
    val title: String, val source: Source, val kind: String, val summary: String = "",
    val facts: List<String> = emptyList(),
    /** Route that reopens this exact item; blank when the source has no detail screen. */
    val route: String = "",
    /**
     * Stable identity for Q-Bank recents (path-derived, survives a re-import that changes numeric
     * ids). Empty for legacy items and for content whose [route] is already stable. Defaults keep
     * older serialized recents decoding unchanged.
     */
    val targetKey: String = "",
)

/** Calculator categories matching the Lexicomp/Lexi-Calc audit taxonomy. */
enum class CalcCategory(val label: String) {
    AcidBaseElectrolytes("Acid-base / electrolytes"),
    BodyMetricsNutrition("Body metrics / nutrition"),
    Cardiology("Cardiology"),
    Conversions("Conversions"),
    CriticalCareEmergency("Critical care / emergency"),
    Dental("Dental"),
    DosingInfusions("Dosing / infusions"),
    EndocrineMetabolic("Endocrine / metabolic"),
    GastroHepatology("Gastroenterology / hepatology"),
    GeneralOther("General / other"),
    HematologyCoagulation("Hematology / coagulation"),
    InfectiousDisease("Infectious disease"),
    Neurology("Neurology"),
    ObstetricsNeonatology("Obstetrics / neonatology"),
    OrthopedicsBone("Orthopedics / bone"),
    PediatricsGrowth("Pediatrics / growth"),
    Pharmacokinetics("Pharmacokinetics"),
    Pulmonology("Pulmonology"),
    Renal("Renal"),
    Toxicology("Toxicology"),
}

/**
 * One calculator in the catalog. [id]/[nativeId]/[nativeName] come from the source audit and are
 * used for stable lookup and routing; [subtitle] is the short description shown in lists.
 */
data class Calculator(
    val id: String,
    val title: String,
    val category: CalcCategory,
    val subtitle: String,
    val status: String = "",
    val nativeId: String = "",
    val nativeName: String = "",
)

enum class LogLevel(val label: String) { Info("Info"), Warn("Warn"), Error("Error") }

/** [phase]/[event]/[kv] are blank for legacy human log lines and filled for structured diagnostics. */
data class LogEntry(
    val time: String, val level: LogLevel, val tag: String, val message: String,
    val phase: String = "", val event: String = "", val reason: String = "", val kv: String = "",
)

/**
 * One open tab, exactly as the tab switcher shows it.
 *
 * A tab remembers the route that reopens it, its title and source line, a short real preview of
 * what is inside, and where the reader was scrolled to. It is serializable because the list is
 * kept in the settings store, so the tabs you left open are still there after a restart.
 *
 * [kind] is one of [KIND_READER], [KIND_DRUG], [KIND_CALCULATOR], [KIND_QUESTION] or [KIND_BOOK];
 * it only picks the icon and colour, the route does the work.
 */
@Serializable
data class OpenTab(
    val id: String,
    val title: String,
    val subtitle: String,
    val route: String,
    val kind: String,
    /** Real first lines of the content, captured when the tab was opened. */
    val preview: String = "",
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
) {
    companion object {
        const val KIND_READER = "reader"
        const val KIND_DRUG = "drug"
        const val KIND_CALCULATOR = "calculator"
        const val KIND_QUESTION = "question"
        const val KIND_BOOK = "book"
    }
}

@Serializable
data class NoteEntry(val source: String, val text: String)
@Serializable data class CalcHistory(val value: Int, val stage: String, val meta: String, val whenText: String)

/**
 * A highlight the user saved from any text. [locator] is a route that reopens the exact place;
 * [anchor] is the passage itself so the target can mark it again on arrival. PDF highlights keep
 * their normalised position in [coords] ("page:x:y:w:h") so they can be drawn and jumped to.
 */
@Serializable
data class SavedHighlight(
    val id: String,
    val kind: String,
    val source: String,
    val anchor: String,
    val note: String = "",
    /** User-owned notebook this passage was filed under; empty means ungrouped. */
    val notebook: String = "",
    val color: Long = 0x55FFC107L,
    val locator: String = "",
    val coords: String = "",
    /** Exact character range inside the text of one screen, when the user selected a passage. */
    val startOffset: Int = -1,
    val endOffset: Int = -1,
    val createdAt: String = "",
)


