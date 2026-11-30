package com.example.myapplication.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.myapplication.data.SearchCorrection
import com.example.myapplication.data.SearchDefinition
import com.example.myapplication.data.SearchDiagnostics
import com.example.myapplication.data.SearchMode
import com.example.myapplication.data.SearchRequest
import com.example.myapplication.data.SearchResponse
import com.example.myapplication.data.SearchResult
import com.example.myapplication.data.SearchSource
import com.example.myapplication.data.SearchSuggestion
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun typeahead_precedes_ranked_search_and_source_chip_requeries_in_source_mode() {
        val gateway = FakeGateway()
        val state = SearchUiState()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                SearchScreen(state = state, gateway = gateway, onNavigateToItem = { _, _ -> })
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitUntil(5_000) { gateway.prepareCalls == 1 }

        compose.onNodeWithTag(SearchTestTags.Query).performTextInput("sepsis")
        compose.mainClock.advanceTimeByFrame()
        assertTrue(gateway.calls.isEmpty())
        // The registration frame itself advances the test clock; stay comfortably below 80 ms.
        compose.mainClock.advanceTimeBy(40)
        assertTrue(gateway.calls.isEmpty())
        compose.mainClock.advanceTimeBy(40)
        compose.waitUntil(5_000) { "suggest" in gateway.calls }
        compose.onNodeWithTag(SearchTestTags.suggestion(0)).assertIsDisplayed()
        assertTrue(gateway.requests.isEmpty())
        compose.mainClock.advanceTimeBy(100)
        compose.waitUntil(5_000) { state.phase is SearchUiPhase.Results }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        compose.onNodeWithTag(SearchTestTags.source(SearchSource.UTD)).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(180)
        compose.waitUntil(5_000) { gateway.requests.size == 2 }

        assertEquals(SearchMode.SOURCE, gateway.requests.last().mode)
        assertEquals(setOf(SearchSource.UTD), gateway.requests.last().sources)
    }

    @Test
    fun flat_results_correction_definition_and_partial_warning_are_distinct() {
        val gateway = FakeGateway(
            correction = SearchCorrection("pnemonia", "pneumonia"),
            failedSources = mapOf(SearchSource.UTD to "fixture failure"),
        )
        val state = SearchUiState(initialQuery = "pnemonia")
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                SearchScreen(state = state, gateway = gateway, onNavigateToItem = { _, _ -> })
            }
        }

        compose.waitUntil(5_000) { state.phase is SearchUiPhase.Results }
        compose.waitForIdle()
        compose.onNodeWithTag(SearchTestTags.Correction).assertIsDisplayed()
        compose.onNodeWithTag(SearchTestTags.Definition).assertIsDisplayed()
        compose.onNodeWithTag(SearchTestTags.PartialWarning).assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            compose.onNodeWithTag(SearchTestTags.PartialWarning)
                .fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
        compose.onNodeWithTag(SearchTestTags.result(0)).assertTextContains("Calculator first")
        compose.onNodeWithTag(SearchTestTags.result(1)).assertTextContains("Article second")

        compose.onNodeWithTag(SearchTestTags.Correction).performClick()
        assertEquals("pneumonia", state.query)
    }

    @Test
    fun loading_and_result_count_are_polite_live_regions() {
        val loadingState = SearchUiState()
        val generation = loadingState.updateQuery("sepsis")
        requireNotNull(loadingState.beginAfterDebounce(generation))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                SearchScreen(
                    state = loadingState,
                    gateway = FakeGateway(),
                    onNavigateToItem = { _, _ -> },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        assertEquals(
            LiveRegionMode.Polite,
            compose.onNodeWithTag(SearchTestTags.Loading)
                .fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
    }

    @Test
    fun result_count_is_a_polite_live_region() {
        val state = completedState()
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                SearchScreen(
                    state = state,
                    gateway = FakeGateway(),
                    onNavigateToItem = { _, _ -> },
                )
            }
        }

        assertEquals(
            LiveRegionMode.Polite,
            compose.onNodeWithTag(SearchTestTags.ResultCount)
                .fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
    }

    @Test
    fun compact_large_font_header_grows_without_overlap_and_exposes_a_heading() {
        val state = completedState()
        compose.setContent {
            val density = LocalDensity.current
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale = 2f),
                ) {
                    Box(Modifier.width(320.dp)) {
                        SearchScreen(
                            state = state,
                            gateway = FakeGateway(),
                            onNavigateToItem = { _, _ -> },
                        )
                    }
                }
            }
        }

        val header = compose.onNodeWithTag(SearchTestTags.Header)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val titleNode = compose.onNodeWithTag(SearchTestTags.HeaderTitle)
            .assertIsDisplayed().fetchSemanticsNode()
        val subtitle = compose.onNodeWithTag(SearchTestTags.HeaderSubtitle)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val query = compose.onNodeWithTag(SearchTestTags.Query)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertTrue(titleNode.config.contains(SemanticsProperties.Heading))
        assertTrue(titleNode.boundsInRoot.bottom <= subtitle.top + 0.5f)
        assertTrue(subtitle.bottom <= header.bottom + 0.5f)
        assertTrue(header.bottom <= query.top + 0.5f)
    }

    private fun completedState(): SearchUiState {
        val state = SearchUiState()
        val generation = state.updateQuery("sepsis")
        val intent = requireNotNull(state.beginAfterDebounce(generation))
        val installed = linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.CALC)
        state.complete(
            generation,
            SearchUiLoadOutcome(
                intent = intent,
                request = SearchRequest("sepsis", installed, mode = SearchMode.ALL),
                installedSources = installed,
                suggestions = emptyList(),
                definition = null,
                response = SearchResponse(
                    flat = listOf(
                        SearchResult("article", "Sepsis", "Clinical guidance", SearchSource.AMBOSS),
                    ),
                    groups = emptyList(),
                    totals = mapOf(SearchSource.AMBOSS to 1),
                ),
            ),
        )
        return state
    }

    private class FakeGateway(
        private val correction: SearchCorrection? = null,
        private val failedSources: Map<SearchSource, String> = emptyMap(),
    ) : SearchGateway {
        val requests = CopyOnWriteArrayList<SearchRequest>()
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var prepareCalls = 0

        override fun prepare() {
            prepareCalls += 1
        }

        override fun installedSources(): Set<SearchSource> {
            calls += "installed"
            return linkedSetOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.CALC)
        }

        override fun suggest(query: String): List<SearchSuggestion> {
            calls += "suggest"
            return listOf(SearchSuggestion(SearchSource.AMBOSS, "Sepsis", "sepsis"))
        }

        override fun definition(query: String): SearchDefinition {
            calls += "definition"
            return SearchDefinition("Pneumonia", null, "An infection of the lung.", "Fixture")
        }

        override fun search(request: SearchRequest): SearchResponse {
            calls += "search"
            requests += request
            return SearchResponse(
                flat = listOf(
                    SearchResult("calc", "Calculator first", "A bedside score", SearchSource.CALC),
                    SearchResult("article", "Article second", "Clinical guidance", SearchSource.AMBOSS),
                ),
                groups = emptyList(),
                totals = mapOf(SearchSource.CALC to 1, SearchSource.AMBOSS to 1),
                diagnostics = SearchDiagnostics(failedSources = failedSources),
                correction = correction,
            )
        }
    }
}
