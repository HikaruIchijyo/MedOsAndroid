package com.example.myapplication.ui

import com.example.myapplication.data.SearchCorrection
import com.example.myapplication.data.SearchDefinition
import com.example.myapplication.data.SearchDiagnostics
import com.example.myapplication.data.SearchMode
import com.example.myapplication.data.SearchRequest
import com.example.myapplication.data.SearchResponse
import com.example.myapplication.data.SearchResult
import com.example.myapplication.data.SearchSource
import com.example.myapplication.data.SearchSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiStateTest {
    @Test
    fun suggestions_load_independently_without_waiting_for_ranked_search_or_definition() {
        val gateway = RecordingGateway()
        val state = SearchUiState()
        val generation = state.updateQuery("sep")
        val intent = requireNotNull(state.intentForSuggestions(generation))

        val suggestions = SearchUiLoader.loadSuggestions(gateway, intent)
        state.completeSuggestions(generation, suggestions)

        assertEquals(listOf("installed", "suggest"), gateway.calls)
        assertEquals(listOf("sep"), state.suggestions.map { it.display })
        assertTrue(state.phase is SearchUiPhase.Idle)
        assertTrue(state.results.isEmpty())
    }

    @Test
    fun stale_typeahead_completion_cannot_replace_a_newer_prefix() {
        val gateway = RecordingGateway()
        val state = SearchUiState()
        val oldGeneration = state.updateQuery("sep")
        val oldIntent = requireNotNull(state.intentForSuggestions(oldGeneration))
        val oldOutcome = SearchUiLoader.loadSuggestions(gateway, oldIntent)

        state.updateQuery("sepsis")
        state.completeSuggestions(oldGeneration, oldOutcome)

        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun gateway_is_not_touched_until_the_current_generation_reaches_debounce() {
        val state = SearchUiState()
        val gateway = RecordingGateway()

        val generation = state.updateQuery("sepsis")

        assertTrue(gateway.calls.isEmpty())
        val intent = state.beginAfterDebounce(generation)
        val outcome = SearchUiLoader.load(gateway, requireNotNull(intent))
        state.complete(generation, outcome)

        assertEquals(listOf("installed", "search", "suggest", "definition"), gateway.calls)
        assertTrue(state.phase is SearchUiPhase.Results)
    }

    @Test
    fun one_installed_snapshot_is_reused_by_suggestions_and_ranked_search() {
        val installed = linkedSetOf(SearchSource.FIRSTAID, SearchSource.AMBOSS)
        val gateway = object : SearchGateway {
            var probes = 0
            var suggestionSnapshot: Set<SearchSource>? = null
            var searchSnapshot: Set<SearchSource>? = null
            override fun installedSources(): Set<SearchSource> = installed.also { probes += 1 }
            override fun suggest(query: String): List<SearchSuggestion> = error("snapshot overload required")
            override fun suggest(query: String, installedSources: Set<SearchSource>): List<SearchSuggestion> {
                suggestionSnapshot = installedSources
                return emptyList()
            }
            override fun definition(query: String): SearchDefinition? = null
            override fun search(request: SearchRequest): SearchResponse = error("snapshot overload required")
            override fun search(request: SearchRequest, installedSources: Set<SearchSource>): SearchResponse {
                searchSnapshot = installedSources
                return SearchResponse(emptyList(), emptyList(), emptyMap())
            }
        }

        SearchUiLoader.load(gateway, SearchUiIntent("sepsis", null))

        assertEquals(1, gateway.probes)
        assertEquals(installed, gateway.suggestionSnapshot)
        assertEquals(installed, gateway.searchSnapshot)
    }

    @Test
    fun core_results_render_before_optional_enrichment_and_stale_enrichment_is_ignored() {
        val gateway = RecordingGateway()
        val state = SearchUiState()
        val generation = state.updateQuery("sepsis")
        val intent = requireNotNull(state.beginAfterDebounce(generation))

        val core = SearchUiLoader.loadCore(gateway, intent)
        state.completeCore(generation, core)

        assertTrue(state.phase is SearchUiPhase.Results)
        assertEquals(listOf("sepsis"), state.results.map { it.title })
        assertTrue(state.suggestions.isEmpty())

        val enrichment = SearchUiLoader.loadEnrichment(gateway, intent, core.installedSources)
        state.updateQuery("asthma")
        state.completeEnrichment(generation, enrichment)

        assertTrue(state.suggestions.isEmpty())
        assertNull(state.definition)
    }

    @Test
    fun clear_and_short_queries_synchronously_return_to_idle_without_a_spinner() {
        val state = SearchUiState()
        val active = state.updateQuery("shock")
        assertTrue(state.beginAfterDebounce(active) != null)
        assertTrue(state.phase is SearchUiPhase.Loading)

        assertNull(state.beginAfterDebounce(state.updateQuery("s")))
        assertTrue(state.phase is SearchUiPhase.Idle)
        assertTrue(state.results.isEmpty())
        assertNull(state.correction)

        state.updateQuery("")
        assertTrue(state.phase is SearchUiPhase.Idle)
        assertFalse(state.isLoading)
    }

    @Test
    fun a_late_sqlite_result_cannot_replace_the_newer_query_generation() {
        val state = SearchUiState()
        val oldGeneration = state.updateQuery("sepsis")
        val oldIntent = requireNotNull(state.beginAfterDebounce(oldGeneration))
        val newGeneration = state.updateQuery("asthma")
        val newIntent = requireNotNull(state.beginAfterDebounce(newGeneration))

        state.complete(oldGeneration, outcome(oldIntent, "Old sepsis result"))
        assertTrue(state.phase is SearchUiPhase.Loading)
        assertTrue(state.results.isEmpty())

        state.complete(newGeneration, outcome(newIntent, "Current asthma result"))
        assertEquals(listOf("Current asthma result"), state.results.map(SearchResult::title))
    }

    @Test
    fun selecting_a_source_builds_a_singleton_source_mode_request() {
        val state = SearchUiState()
        state.updateQuery("heart failure")
        val generation = state.selectSource(SearchSource.UTD)
        val gateway = RecordingGateway(
            installed = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD),
        )

        val outcome = SearchUiLoader.load(
            gateway,
            requireNotNull(state.beginAfterDebounce(generation)),
        )

        assertEquals(
            SearchRequest(
                query = "heart failure",
                sources = setOf(SearchSource.UTD),
                limit = 40,
                mode = SearchMode.SOURCE,
            ),
            outcome.request,
        )
    }

    @Test
    fun opening_a_global_query_clears_the_previous_source_in_one_generation() {
        val state = SearchUiState(initialQuery = "shock")
        val scopedGeneration = state.selectSource(SearchSource.DRUGS)

        val globalGeneration = state.openGlobalQuery("sepsis")

        assertEquals(scopedGeneration + 1L, globalGeneration)
        assertEquals("sepsis", state.query)
        assertNull(state.selectedSource)
        assertTrue(state.phase is SearchUiPhase.Idle)
        assertNull(requireNotNull(state.beginAfterDebounce(globalGeneration)).selectedSource)
    }

    @Test
    fun results_follow_the_response_flat_order_and_partial_failures_remain_visible() {
        val state = SearchUiState()
        val generation = state.updateQuery("sepsis")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        val response = SearchResponse(
            flat = listOf(
                result("calc", "Sepsis calculator", SearchSource.CALC),
                result("article", "Sepsis", SearchSource.AMBOSS),
                result("broader", "Sepsis management", SearchSource.UTD),
            ),
            groups = emptyList(),
            totals = mapOf(SearchSource.CALC to 1, SearchSource.AMBOSS to 1, SearchSource.UTD to 1),
            diagnostics = SearchDiagnostics(
                unavailableSources = setOf(SearchSource.FIRSTAID),
                failedSources = mapOf(SearchSource.DRUGS to "database unavailable"),
            ),
        )

        state.complete(
            generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("sepsis", linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS, SearchSource.CALC)),
                installedSources = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS, SearchSource.CALC),
                suggestions = emptyList(),
                definition = null,
                response = response,
            ),
        )

        assertEquals(
            listOf("Sepsis calculator", "Sepsis", "Sepsis management"),
            state.results.map(SearchResult::title),
        )
        assertTrue(state.phase is SearchUiPhase.Results)
        assertTrue(state.partialFailureMessage.orEmpty().contains("Drugs"))
        assertFalse(state.partialFailureMessage.orEmpty().contains("First Aid"))
    }

    @Test
    fun every_requested_source_failed_or_unavailable_is_an_explicit_error() {
        val state = SearchUiState()
        val generation = state.updateQuery("shock")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        val requested = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD)

        state.complete(
            generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("shock", requested),
                installedSources = requested,
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = emptyList(),
                    groups = emptyList(),
                    totals = emptyMap(),
                    diagnostics = SearchDiagnostics(
                        unavailableSources = setOf(SearchSource.UTD),
                        failedSources = mapOf(SearchSource.AMBOSS to "database unavailable"),
                    ),
                ),
            ),
        )

        assertTrue(state.phase is SearchUiPhase.Error)
        assertTrue(state.errorMessage.orEmpty().contains("AMBOSS"))
        assertTrue(state.errorMessage.orEmpty().contains("Storage"))
        assertNull(state.partialFailureMessage)
    }

    @Test
    fun an_error_is_used_only_when_every_requested_installed_source_failed_without_results() {
        val state = SearchUiState()
        val generation = state.updateQuery("shock")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        val requested = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD)

        state.complete(
            generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("shock", requested),
                installedSources = requested,
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = emptyList(),
                    groups = emptyList(),
                    totals = emptyMap(),
                    diagnostics = SearchDiagnostics(
                        failedSources = requested.associateWith { "unavailable" },
                    ),
                ),
            ),
        )

        assertTrue(state.phase is SearchUiPhase.Error)
        assertTrue(state.results.isEmpty())
    }

    @Test
    fun tapping_a_visible_correction_changes_the_query_but_never_applies_it_automatically() {
        val state = SearchUiState()
        val generation = state.updateQuery("pnemonia")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        state.complete(
            generation,
            outcome(
                intent = intent,
                title = "No exact title",
                correction = SearchCorrection("pnemonia", "pneumonia"),
            ),
        )

        assertEquals("pnemonia", state.query)
        assertEquals("pneumonia", state.correction?.text)

        state.applyCorrection()

        assertEquals("pneumonia", state.query)
        assertNull(state.correction)
        assertTrue(state.phase is SearchUiPhase.Idle)
    }

    @Test
    fun live_content_survives_navigation_and_saved_fields_restore_for_a_process_restart() {
        val state = SearchUiState()
        val generation = state.updateQuery("atrial fibrillation")
        val scopedGeneration = state.selectSource(SearchSource.AMBOSS)
        assertTrue(scopedGeneration > generation)
        val intent = requireNotNull(state.beginAfterDebounce(scopedGeneration))
        state.complete(scopedGeneration, outcome(intent, "Atrial fibrillation"))
        state.saveListPosition(index = 7, offset = 31)

        assertEquals(listOf("Atrial fibrillation"), state.results.map(SearchResult::title))
        assertFalse(state.needsDebouncedLoad)
        val restored = SearchUiState.restore(state.savedState())

        assertEquals("atrial fibrillation", restored.query)
        assertEquals(SearchSource.AMBOSS, restored.selectedSource)
        assertEquals(7, restored.listIndex)
        assertEquals(31, restored.listOffset)
        assertTrue(restored.phase is SearchUiPhase.Idle)
        assertTrue(restored.results.isEmpty())
        assertTrue(restored.needsDebouncedLoad)
        assertTrue(restored.generation > 0L)
    }

    @Test
    fun a_new_query_resets_the_saved_scroll_position_before_the_screen_is_recreated() {
        val state = SearchUiState(initialQuery = "sepsis", initialListIndex = 9, initialListOffset = 44)

        val generation = state.updateQuery("sepsis")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        state.complete(generation, outcome(intent, "Sepsis"))
        assertEquals(mapOf(SearchSource.AMBOSS to 1), state.sourceTotals)

        state.updateQuery("asthma")

        assertEquals(0, state.listIndex)
        assertEquals(0, state.listOffset)
        assertTrue(state.sourceTotals.isEmpty())
    }

    @Test
    fun a_source_refresh_prunes_removed_packs_and_invalidates_the_all_total() {
        val state = SearchUiState()
        val allGeneration = state.updateQuery("sepsis")
        val allIntent = requireNotNull(state.beginAfterDebounce(allGeneration))
        val initialInstalled = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD)
        state.complete(
            allGeneration,
            SearchUiLoadOutcome(
                intent = allIntent,
                request = SearchRequest("sepsis", initialInstalled, mode = SearchMode.ALL),
                installedSources = initialInstalled,
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = emptyList(),
                    groups = emptyList(),
                    totals = mapOf(SearchSource.AMBOSS to 4, SearchSource.UTD to 7),
                ),
            ),
        )
        assertEquals(11, state.allSourceTotal)

        val sourceGeneration = state.selectSource(SearchSource.AMBOSS)
        val sourceIntent = requireNotNull(state.beginAfterDebounce(sourceGeneration))
        state.complete(
            sourceGeneration,
            SearchUiLoadOutcome(
                intent = sourceIntent,
                request = SearchRequest(
                    "sepsis",
                    setOf(SearchSource.AMBOSS),
                    mode = SearchMode.SOURCE,
                ),
                installedSources = setOf(SearchSource.AMBOSS),
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = emptyList(),
                    groups = emptyList(),
                    totals = mapOf(SearchSource.AMBOSS to 5),
                ),
            ),
        )

        assertEquals(mapOf(SearchSource.AMBOSS to 5), state.sourceTotals)
        assertFalse(state.hasAllSourceTotals)
        assertNull(state.allSourceTotal)
    }

    @Test
    fun restoring_a_source_query_never_labels_its_single_source_total_as_all() {
        val restored = SearchUiState.restore(
            SearchUiSavedState("asthma", SearchSource.UTD, listIndex = 3, listOffset = 12),
        )
        val intent = requireNotNull(restored.beginAfterDebounce(restored.generation))
        restored.complete(
            restored.generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("asthma", setOf(SearchSource.UTD), mode = SearchMode.SOURCE),
                installedSources = setOf(SearchSource.UTD),
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = emptyList(),
                    groups = emptyList(),
                    totals = mapOf(SearchSource.UTD to 9),
                ),
            ),
        )

        assertEquals(mapOf(SearchSource.UTD to 9), restored.sourceTotals)
        assertFalse(restored.hasAllSourceTotals)
        assertNull(restored.allSourceTotal)
    }

    @Test
    fun a_partial_all_source_response_never_labels_its_partial_sum_as_all() {
        val state = SearchUiState()
        val generation = state.updateQuery("sepsis")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        val installed = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD)
        state.complete(
            generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("sepsis", installed, mode = SearchMode.ALL),
                installedSources = installed,
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = listOf(result("sepsis", "Sepsis", SearchSource.AMBOSS)),
                    groups = emptyList(),
                    totals = mapOf(SearchSource.AMBOSS to 4),
                    diagnostics = SearchDiagnostics(
                        failedSources = mapOf(SearchSource.UTD to "database unavailable"),
                    ),
                ),
            ),
        )

        assertEquals(mapOf(SearchSource.AMBOSS to 4), state.sourceTotals)
        assertFalse(state.hasAllSourceTotals)
        assertNull(state.allSourceTotal)
    }

    private fun outcome(
        intent: SearchUiIntent,
        title: String,
        correction: SearchCorrection? = null,
    ) = SearchUiLoadOutcome(
        intent = intent,
        request = SearchRequest(
            intent.query,
            setOf(SearchSource.AMBOSS),
            mode = if (intent.selectedSource == null) SearchMode.ALL else SearchMode.SOURCE,
        ),
        installedSources = linkedSetOf(SearchSource.AMBOSS),
        suggestions = listOf(SearchSuggestion(SearchSource.AMBOSS, title, title.lowercase())),
        definition = SearchDefinition(title, null, "Fixture definition", "Fixture"),
        response = SearchResponse(
            flat = listOf(result(title.lowercase().replace(' ', '-'), title, SearchSource.AMBOSS)),
            groups = emptyList(),
            totals = mapOf(SearchSource.AMBOSS to 1),
            correction = correction,
        ),
    )

    private fun result(id: String, title: String, source: SearchSource) =
        SearchResult(id, title, "Clinical preview", source, kind = "article")

    private class RecordingGateway(
        private val installed: Set<SearchSource> = linkedSetOf(SearchSource.AMBOSS),
    ) : SearchGateway {
        val calls = mutableListOf<String>()

        override fun installedSources(): Set<SearchSource> {
            calls += "installed"
            return installed
        }

        override fun suggest(query: String): List<SearchSuggestion> {
            calls += "suggest"
            return listOf(SearchSuggestion(SearchSource.AMBOSS, query, query))
        }

        override fun definition(query: String): SearchDefinition? {
            calls += "definition"
            return null
        }

        override fun search(request: SearchRequest): SearchResponse {
            calls += "search"
            return SearchResponse(
                flat = listOf(
                    SearchResult(
                        "1",
                        request.query,
                        "Clinical preview",
                        request.sources.firstOrNull() ?: SearchSource.AMBOSS,
                        kind = "article",
                    ),
                ),
                groups = emptyList(),
                totals = request.sources.associateWith { 1 },
            )
        }
    }
}
