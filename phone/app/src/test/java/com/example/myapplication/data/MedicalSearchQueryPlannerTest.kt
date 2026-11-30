package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicalSearchQueryPlannerTest {
    @Test
    fun exact_clinical_abbreviation_uses_installed_source_expansions() {
        val variants = MedicalSearchQueryPlanner.variants(
            query = "MI",
            suggestions = listOf(
                SearchSuggestion(SearchSource.AMBOSS, "Myocardial infarction", "myocardial infarction", true),
                SearchSuggestion(SearchSource.UTD, "Mitral insufficiency", "mitral insufficiency", true),
                SearchSuggestion(SearchSource.AMBOSS, "Migraine", "migraine", false),
            ),
        )

        assertEquals(
            listOf("Myocardial infarction", "Mitral insufficiency"),
            variants.map(QueryVariant::text),
        )
        assertTrue(variants.all { it.kind == QueryVariantKind.ABBREVIATION })
    }

    @Test
    fun ordinary_terms_and_multiword_queries_are_not_silently_rewritten() {
        val suggestions = listOf(
            SearchSuggestion(SearchSource.AMBOSS, "Myocardial infarction", "myocardial infarction", true),
        )

        // The installed suggestion query is exact for abbreviations; an ordinary term returns no
        // abbreviation-owned rows before it reaches this pure planner.
        assertTrue(MedicalSearchQueryPlanner.variants("migraine", emptyList()).isEmpty())
        assertTrue(MedicalSearchQueryPlanner.variants("mi treatment", suggestions).isEmpty())
    }

    @Test
    fun abbreviation_expansion_retrieves_results_without_replacing_the_typed_query() {
        val requests = mutableListOf<BackendSearchRequest>()
        val backend = SearchBackend { request ->
            requests += request
            if (request.tokens == listOf("myocardial", "infarction")) {
                listOf(
                    SearchCandidate(
                        result = SearchResult(
                            id = "mi-article",
                            title = "Myocardial infarction",
                            previewText = "Diagnosis and treatment",
                            source = SearchSource.AMBOSS,
                            kind = "article",
                        ),
                    ),
                )
            } else emptyList()
        }
        val coordinator = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.AMBOSS) },
        )

        val response = coordinator.search(
            request = SearchRequest("mi", setOf(SearchSource.AMBOSS)),
            variants = listOf(QueryVariant("Myocardial infarction", QueryVariantKind.ABBREVIATION, 45.0)),
        )

        assertEquals(listOf("mi-article"), response.flat.map(SearchResult::id))
        assertEquals(listOf(listOf("mi"), listOf("myocardial", "infarction")), requests.map { it.tokens })
    }
}
