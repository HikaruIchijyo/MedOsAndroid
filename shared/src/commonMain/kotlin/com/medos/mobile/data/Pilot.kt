package com.medos.mobile.data

/**
 * Phase 2 pilot data contract.
 *
 * One screen (Glossary) and the Reader are backed by a real SQLite file so we can prove the
 * DB path end to end before the full data layer (Phase 3) lands. The schema here is deliberately
 * tiny and will be replaced when the production schema is finalised — the UI only depends on
 * these types, so that swap does not touch any screen.
 */

data class GlossaryEntry(val term: String, val definition: String)

data class ReaderSection(val heading: String, val body: String)

data class ReaderDocument(val id: String, val title: String, val subtitle: String, val sections: List<ReaderSection>)

/**
 * A dose rule extracted verbatim from the drug reference. [provenance] encodes source_name,
 * review_status and rx_ready so the UI can mark unreviewed doses as unconfirmed (safety gate).
 */
data class RealDoseRule(
    val indication: String,
    val fixedMg: Double?,
    val perKgLowMg: Double?,
    val perKgHighMg: Double?,
    val doseUnit: String,
    val doseBasis: String?,
    val divisionsPerDay: Double?,
    val frequencyCode: String?,
    val maxPerDayMg: Double?,
    val maxPerDoseMg: Double?,
    val maxPerKgDayMg: Double?,
    val maxPerKgDoseMg: Double?,
    val minAgeYears: Double?,
    val maxAgeYears: Double?,
    val maxWeightKg: Double?,
    val route: String?,
    val population: String,
    val reviewStatus: String,
    val rxReady: Boolean,
    val sourceName: String?,
)
data class RealRenalAdjust(val crclMin: Double?, val crclMax: Double?, val factor: Double?, val text: String)
data class RealDrug(
    val drugId: Int, val name: String, val drugClass: String,
    val rules: List<RealDoseRule>, val renal: List<RealRenalAdjust>,
    val interactions: List<String>, val source: String,
)

/** A real-data search result; [route] is the screen it opens. */
data class PilotSearchHit(
    val title: String, val kind: String, val summary: String,
    val source: Source, val route: String,
)

interface PilotRepository {
    /** Number of indexed glossary terms — shown in the pilot screen header. */
    fun glossaryCount(): Int

    /**
     * FTS5 MATCH first, single LIKE fallback if FTS is unavailable or returns nothing.
     * Empty query returns every term in alphabetical order.
     */
    fun searchGlossary(query: String): List<GlossaryEntry>

    /** Full document body for the reader, or null if the id is unknown. */
    fun document(id: String): ReaderDocument?

    /** Every bundled reader document with its real sections. */
    fun allDocuments(): List<ReaderDocument>

    /** Real drug subset with verbatim dosing rules for the dose screen (Phase 5). */
    fun realDrugs(): List<RealDrug>

    /** Cross-content search over real bundled data (drugs, glossary). */
    fun search(query: String): List<PilotSearchHit>

    /** Verbatim MKSAP subject list with real question counts. */
    fun quizSubjects(): List<QuizSubject>

    /** Complete verbatim questions for a subject, with answers and source explanations. */
    fun quizQuestions(subjectId: Int): List<QuizQuestion>

    /** Build-time provenance ledger, live table counts, DB fingerprint and self-tests. */
    fun dataStatus(): DataStatus
}
