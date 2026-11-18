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
}
