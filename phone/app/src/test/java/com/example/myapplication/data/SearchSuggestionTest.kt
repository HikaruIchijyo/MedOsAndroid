package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestionTest {
    @Test
    fun suggestions_include_only_installed_routable_sources() {
        val selected = SearchSuggestionRanking.select(
            rows = listOf(
                row("Asthma", "asthma", "utd", 90.0),
                row("Asthma action plan", "asthma action plan", "amboss", 80.0),
                row("Asthma antibiotics", "asthma antibiotics", "sanford", 120.0),
                row("Asthma atlas", "asthma atlas", "unknown", 110.0),
            ),
            installed = setOf(SearchSource.AMBOSS),
            limit = 8,
        )

        assertEquals(listOf(SearchSource.AMBOSS), selected.map { it.source })
        assertEquals(listOf("Asthma action plan"), selected.map { it.display })
    }

    @Test
    fun a_shared_term_survives_through_its_installed_owner() {
        val selected = SearchSuggestionRanking.select(
            rows = listOf(
                row("Sepsis", "sepsis", "utd", 100.0),
                row("Sepsis", "sepsis", "amboss", 80.0),
            ),
            installed = setOf(SearchSource.AMBOSS),
            limit = 8,
        )

        assertEquals(1, selected.size)
        assertEquals(SearchSource.AMBOSS, selected.single().source)
    }

    @Test
    fun unavailable_legacy_entry_artifacts_do_not_become_suggestions() {
        val selected = SearchSuggestionRanking.select(
            rows = listOf(
                row("Missing book", "missing book", "books", 100.0, artifactAvailable = false),
                row("Installed book", "installed book", "books", 80.0, artifactAvailable = true),
            ),
            installed = setOf(SearchSource.BOOKS),
            limit = 8,
        )

        assertEquals(listOf("Installed book"), selected.map { it.display })
    }

    @Test
    fun suggestion_order_and_limit_are_deterministic() {
        val rows = (1..12).map { index ->
            row("Term $index", "term $index", "amboss", index.toDouble(), abbreviation = index == 1)
        }

        val first = SearchSuggestionRanking.select(rows, setOf(SearchSource.AMBOSS), limit = 5)
        val second = SearchSuggestionRanking.select(rows.reversed(), setOf(SearchSource.AMBOSS), limit = 5)

        assertEquals(first, second)
        assertEquals(5, first.size)
        assertTrue(first.first().isAbbreviation)
    }

    @Test
    fun extreme_public_limits_are_clamped_once_before_overfetch() {
        assertNull(boundedSuggestionLimit(0))
        assertNull(boundedSuggestionLimit(-1))
        assertEquals(1, boundedSuggestionLimit(1))
        assertEquals(20, boundedSuggestionLimit(Int.MAX_VALUE))
    }

    @Test
    fun multiplexed_sources_require_entry_evidence() {
        assertTrue(suggestionRequiresEntryEvidence(SearchSource.BOOKS))
        assertTrue(suggestionRequiresEntryEvidence(SearchSource.QBANK))
        assertTrue(suggestionRequiresEntryEvidence(SearchSource.CALC))
        assertTrue(suggestionRequiresEntryEvidence(SearchSource.DISEASES))
        assertTrue(!suggestionRequiresEntryEvidence(SearchSource.AMBOSS))
        assertTrue(!suggestionRequiresEntryEvidence(SearchSource.DRUGS))
    }

    @Test
    fun hybrid_schema_falls_back_for_unrepresented_and_multiplexed_sources() {
        val fallback = fallbackSuggestionSources(
            installed = setOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.BOOKS),
            representedByOwnedRows = setOf(SearchSource.AMBOSS, SearchSource.BOOKS),
        )

        assertEquals(setOf(SearchSource.UTD, SearchSource.BOOKS), fallback)
    }

    @Test
    fun partially_migrated_abbreviation_needs_owned_entry_evidence() {
        val selected = SearchSuggestionRanking.select(
            rows = listOf(
                row("Chronic obstructive pulmonary disease", "chronic obstructive pulmonary disease", "", 200.0),
                row(
                    "Chronic obstructive pulmonary disease",
                    "chronic obstructive pulmonary disease",
                    "utd",
                    100.0,
                    abbreviation = true,
                    artifactAvailable = true,
                ),
            ),
            installed = setOf(SearchSource.UTD),
            limit = 8,
        )

        assertEquals(1, selected.size)
        assertEquals(SearchSource.UTD, selected.single().source)
    }

    @Test
    fun correction_cache_reuses_a_fingerprint_and_invalidates_on_index_or_install_change() {
        val cache = CorrectionLexiconCache()
        var loads = 0
        val first = SuggestionIndexFingerprint("index-a", setOf(SearchSource.AMBOSS))
        val changedIndex = SuggestionIndexFingerprint("index-b", setOf(SearchSource.AMBOSS))
        val changedInstall = SuggestionIndexFingerprint("index-b", setOf(SearchSource.UTD))

        assertEquals(listOf("asthma"), cache.getOrLoad(first) { loads++; listOf("asthma") })
        assertEquals(listOf("asthma"), cache.getOrLoad(first) { loads++; listOf("unused") })
        assertEquals(listOf("sepsis"), cache.getOrLoad(changedIndex) { loads++; listOf("sepsis") })
        assertEquals(listOf("shock"), cache.getOrLoad(changedInstall) { loads++; listOf("shock") })
        assertEquals(3, loads)
    }

    @Test
    fun legacy_prefixes_cover_dotted_acronym_and_diacritic_indexes() {
        assertEquals(setOf("dka", "d k a"), legacyPrefixVariants("D.K.A.", "dka"))
        assertEquals(setOf("meniere", "m ni re"), legacyPrefixVariants("Ménière", "meniere"))
    }

    @Test
    fun legacy_acceptance_deduplicates_normalized_term_within_source_only() {
        val deduper = LegacySuggestionDeduper()

        assertTrue(deduper.accept("amboss", "sepsis"))
        assertTrue(!deduper.accept("amboss", "sepsis"))
        assertTrue(deduper.accept("utd", "sepsis"))
    }

    @Test
    fun legacy_schema_uses_owned_entry_fallback() {
        assertEquals(
            SuggestionSchemaMode.SOURCE_OWNED,
            suggestionSchemaMode(setOf("term", "term_norm", "weight", "source")),
        )
        assertEquals(
            SuggestionSchemaMode.LEGACY_ENTRY_FALLBACK,
            suggestionSchemaMode(setOf("term", "term_norm", "weight")),
        )
    }

    @Test
    fun weak_response_gets_correction_without_replacing_results_or_query() {
        val response = SearchResponse(
            flat = listOf(SearchResult("1", "Respiratory overview", "", SearchSource.AMBOSS)),
            groups = emptyList(),
            totals = emptyMap(),
        )
        val request = SearchRequest("pnemonia", setOf(SearchSource.AMBOSS))

        val corrected = SearchCorrectionPolicy.attach(
            request,
            response,
            MedicalQueryNormalizer(lexicon = setOf("pneumonia")),
        )

        assertEquals(response.flat, corrected.flat)
        assertEquals("pnemonia", corrected.correction?.original)
        assertEquals("pneumonia", corrected.correction?.text)
    }

    @Test
    fun strong_response_does_not_offer_a_correction() {
        val response = SearchResponse(
            flat = listOf(SearchResult("1", "Pneumonia management", "", SearchSource.AMBOSS)),
            groups = emptyList(),
            totals = emptyMap(),
        )

        val corrected = SearchCorrectionPolicy.attach(
            SearchRequest("pneumonia", setOf(SearchSource.AMBOSS)),
            response,
            MedicalQueryNormalizer(lexicon = setOf("pneumonic")),
        )

        assertNull(corrected.correction)
    }

    private fun row(
        display: String,
        normalized: String,
        source: String,
        weight: Double,
        abbreviation: Boolean = false,
        artifactAvailable: Boolean = true,
    ) = OwnedSuggestionRow(
        display = display,
        normalized = normalized,
        sourceKey = source,
        weight = weight,
        abbreviation = abbreviation,
        artifactAvailable = artifactAvailable,
    )
}
