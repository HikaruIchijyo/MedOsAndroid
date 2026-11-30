package com.example.myapplication.ui

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.example.myapplication.data.MedicalQueryNormalizer
import com.example.myapplication.data.SearchDefinition
import com.example.myapplication.data.SearchDiagnostics
import com.example.myapplication.data.SearchMode
import com.example.myapplication.data.SearchRequest
import com.example.myapplication.data.SearchResponse
import com.example.myapplication.data.SearchResult
import com.example.myapplication.data.SearchService
import com.example.myapplication.data.SearchSource
import com.example.myapplication.data.SearchSuggestion

sealed interface SearchUiPhase {
    data object Idle : SearchUiPhase
    data object Loading : SearchUiPhase
    data object Results : SearchUiPhase
    data class Error(val message: String) : SearchUiPhase
}

data class SearchUiSavedState(
    val query: String,
    val selectedSource: SearchSource?,
    val listIndex: Int,
    val listOffset: Int,
)

data class SearchUiIntent(
    val query: String,
    val selectedSource: SearchSource?,
    val limit: Int = 40,
)

data class SearchUiLoadOutcome(
    val intent: SearchUiIntent,
    val request: SearchRequest,
    val installedSources: Set<SearchSource>,
    val suggestions: List<SearchSuggestion>,
    val definition: SearchDefinition?,
    val response: SearchResponse,
    val activeSource: SearchSource? = intent.selectedSource?.takeIf { it in installedSources },
)

data class SearchUiCoreOutcome(
    val intent: SearchUiIntent,
    val request: SearchRequest,
    val installedSources: Set<SearchSource>,
    val response: SearchResponse,
    val activeSource: SearchSource? = intent.selectedSource?.takeIf { it in installedSources },
)

data class SearchUiEnrichmentOutcome(
    val intent: SearchUiIntent,
    val suggestions: List<SearchSuggestion>,
    val definition: SearchDefinition?,
)

data class SearchUiSuggestionOutcome(
    val intent: SearchUiIntent,
    val installedSources: Set<SearchSource>,
    val suggestions: List<SearchSuggestion>,
    val activeSource: SearchSource? = intent.selectedSource?.takeIf { it in installedSources },
)

data class SearchUiDefinitionOutcome(
    val intent: SearchUiIntent,
    val definition: SearchDefinition?,
)

/** Injectable boundary that keeps SQLite and file probes outside composable state logic. */
interface SearchGateway {
    fun prepare() = Unit
    fun installedSources(): Set<SearchSource>
    fun suggest(query: String): List<SearchSuggestion>
    fun suggest(query: String, installedSources: Set<SearchSource>): List<SearchSuggestion> = suggest(query)
    fun definition(query: String): SearchDefinition?
    fun search(request: SearchRequest): SearchResponse
    fun search(request: SearchRequest, installedSources: Set<SearchSource>): SearchResponse = search(request)
}

class DeviceSearchGateway(context: Context) : SearchGateway {
    private val appContext = context.applicationContext

    override fun prepare() = SearchService.prepare(appContext)

    override fun installedSources(): Set<SearchSource> = SearchService.installedSources(appContext)

    override fun suggest(query: String): List<SearchSuggestion> =
        SearchService.suggest(appContext, query)

    override fun suggest(query: String, installedSources: Set<SearchSource>): List<SearchSuggestion> =
        SearchService.suggest(appContext, query, installedSources)

    override fun definition(query: String): SearchDefinition? =
        SearchService.definition(appContext, query)

    override fun search(request: SearchRequest): SearchResponse =
        SearchService.search(appContext, request)

    override fun search(request: SearchRequest, installedSources: Set<SearchSource>): SearchResponse =
        SearchService.search(appContext, request, installedSources)
}

/** Blocking work invoked from Dispatchers.IO only after the UI debounce has elapsed. */
object SearchUiLoader {
    fun load(gateway: SearchGateway, intent: SearchUiIntent): SearchUiLoadOutcome {
        val core = loadCore(gateway, intent)
        val enrichment = loadEnrichment(gateway, intent, core.installedSources)
        return SearchUiLoadOutcome(
            intent = intent,
            request = core.request,
            installedSources = core.installedSources,
            suggestions = enrichment.suggestions,
            definition = enrichment.definition,
            response = core.response,
            activeSource = core.activeSource,
        )
    }

    fun loadCore(gateway: SearchGateway, intent: SearchUiIntent): SearchUiCoreOutcome {
        val installed = gateway.installedSources().toCollection(linkedSetOf())
        val activeSource = intent.selectedSource?.takeIf { it in installed }
        val request = SearchRequest(
            query = intent.query,
            sources = activeSource?.let(::setOf) ?: installed,
            limit = intent.limit,
            mode = if (activeSource == null) SearchMode.ALL else SearchMode.SOURCE,
        )
        val response = runCatching { gateway.search(request, installed) }.getOrElse { error ->
            SearchResponse(
                flat = emptyList(),
                groups = emptyList(),
                totals = emptyMap(),
                diagnostics = SearchDiagnostics(
                    failedSources = request.sources.associateWith {
                        error.message?.takeIf(String::isNotBlank) ?: "Search index unavailable."
                    },
                ),
            )
        }
        return SearchUiCoreOutcome(
            intent = intent,
            request = request,
            installedSources = installed,
            response = response,
            activeSource = activeSource,
        )
    }

    fun loadSuggestions(gateway: SearchGateway, intent: SearchUiIntent): SearchUiSuggestionOutcome {
        val installed = gateway.installedSources().toCollection(linkedSetOf())
        return SearchUiSuggestionOutcome(
            intent = intent,
            installedSources = installed,
            suggestions = runCatching { gateway.suggest(intent.query, installed) }.getOrDefault(emptyList()),
        )
    }

    fun loadDefinition(gateway: SearchGateway, intent: SearchUiIntent): SearchUiDefinitionOutcome =
        SearchUiDefinitionOutcome(
            intent = intent,
            definition = runCatching { gateway.definition(intent.query) }.getOrNull(),
        )

    fun loadEnrichment(
        gateway: SearchGateway,
        intent: SearchUiIntent,
        installedSources: Set<SearchSource>,
    ): SearchUiEnrichmentOutcome = SearchUiEnrichmentOutcome(
        intent = intent,
        suggestions = runCatching { gateway.suggest(intent.query, installedSources) }.getOrDefault(emptyList()),
        definition = runCatching { gateway.definition(intent.query) }.getOrNull(),
    )
}

/**
 * One hoisted search state survives destination changes. Its saver persists only small stable
 * fields; a restored query is Idle with a non-zero generation so the screen re-runs it safely.
 */
@Stable
class SearchUiState(
    initialQuery: String = "",
    initialSelectedSource: SearchSource? = null,
    initialListIndex: Int = 0,
    initialListOffset: Int = 0,
) {
    var query by mutableStateOf(initialQuery)
        private set
    var selectedSource by mutableStateOf(initialSelectedSource)
        private set
    var phase by mutableStateOf<SearchUiPhase>(SearchUiPhase.Idle)
        private set
    var suggestions by mutableStateOf<List<SearchSuggestion>>(emptyList())
        private set
    var definition by mutableStateOf<SearchDefinition?>(null)
        private set
    var response by mutableStateOf<SearchResponse?>(null)
        private set
    var installedSources by mutableStateOf<List<SearchSource>>(emptyList())
        private set
    var sourceTotals by mutableStateOf<Map<SearchSource, Int>>(emptyMap())
        private set
    var hasAllSourceTotals by mutableStateOf(false)
        private set
    private var requestedSources by mutableStateOf<Set<SearchSource>>(emptySet())
    var listIndex by mutableStateOf(initialListIndex.coerceAtLeast(0))
        private set
    var listOffset by mutableStateOf(initialListOffset.coerceAtLeast(0))
        private set
    var generation by mutableLongStateOf(if (isSearchable(initialQuery)) 1L else 0L)
        private set
    var scrollRevision by mutableLongStateOf(0L)
        private set

    val results: List<SearchResult> get() = response?.flat.orEmpty()
    val correction get() = response?.correction
    val allSourceTotal: Int? get() = sourceTotals.values.sum().takeIf { hasAllSourceTotals }
    val isLoading: Boolean get() = phase is SearchUiPhase.Loading
    val needsDebouncedLoad: Boolean
        get() = isSearchable(query) && phase !is SearchUiPhase.Results && phase !is SearchUiPhase.Error
    val errorMessage: String? get() = (phase as? SearchUiPhase.Error)?.message
    val partialFailureMessage: String?
        get() {
            if (phase is SearchUiPhase.Error) return null
            val diagnostics = response?.diagnostics ?: return null
            val failed = (diagnostics.failedSources.keys + diagnostics.unavailableSources)
                .filter { it in requestedSources && it in installedSources }
                .distinct()
                .sortedBy(SearchSource::ordinal)
            if (failed.isEmpty()) return null
            return "Some installed sources could not be searched: " +
                failed.joinToString { it.displayName() } +
                ". Open Storage to check their data packs, then try again."
        }

    fun updateQuery(value: String): Long = replaceQuery(value, resetSource = false)

    /** Opens a query from a reader, deep link, or system action as a true global search. */
    fun openGlobalQuery(value: String): Long = replaceQuery(value, resetSource = true)

    private fun replaceQuery(value: String, resetSource: Boolean): Long {
        query = value.take(MAX_QUERY_CHARS)
        if (resetSource) selectedSource = null
        generation += 1L
        scrollRevision += 1L
        listIndex = 0
        listOffset = 0
        sourceTotals = emptyMap()
        hasAllSourceTotals = false
        clearTransientContent()
        return generation
    }

    fun selectSource(source: SearchSource?): Long {
        selectedSource = source
        generation += 1L
        scrollRevision += 1L
        listIndex = 0
        listOffset = 0
        clearTransientContent()
        return generation
    }

    fun applyCorrection(): Long? = correction?.text?.let(::updateQuery)

    fun beginAfterDebounce(expectedGeneration: Long): SearchUiIntent? {
        if (expectedGeneration != generation || !isSearchable(query)) return null
        phase = SearchUiPhase.Loading
        return SearchUiIntent(query.trim(), selectedSource)
    }

    fun intentForSuggestions(expectedGeneration: Long): SearchUiIntent? {
        if (expectedGeneration != generation || !isSearchable(query)) return null
        return SearchUiIntent(query.trim(), selectedSource)
    }

    fun complete(completedGeneration: Long, outcome: SearchUiLoadOutcome) {
        completeCore(
            completedGeneration,
            SearchUiCoreOutcome(
                intent = outcome.intent,
                request = outcome.request,
                installedSources = outcome.installedSources,
                response = outcome.response,
                activeSource = outcome.activeSource,
            ),
        )
        completeEnrichment(
            completedGeneration,
            SearchUiEnrichmentOutcome(outcome.intent, outcome.suggestions, outcome.definition),
        )
    }

    fun completeCore(completedGeneration: Long, outcome: SearchUiCoreOutcome) {
        if (completedGeneration != generation) return
        val previousInstalledSources = installedSources.toSet()
        val latestInstalledSources = outcome.installedSources.toSet()
        val filteredTotals = outcome.response.totals.filterKeys { it in latestInstalledSources }
        val previousAllSnapshotIsStillValid = hasAllSourceTotals &&
            previousInstalledSources == latestInstalledSources
        selectedSource = outcome.activeSource
        installedSources = latestInstalledSources.toList()
        requestedSources = outcome.request.sources.intersect(latestInstalledSources)
        val failedOrUnavailable = (
            outcome.response.diagnostics.failedSources.keys +
                outcome.response.diagnostics.unavailableSources
            ).filterTo(linkedSetOf()) { it in requestedSources }
        response = outcome.response
        sourceTotals = if (outcome.request.mode == SearchMode.ALL) {
            filteredTotals
        } else {
            sourceTotals.filterKeys { it in latestInstalledSources } + filteredTotals
        }
        hasAllSourceTotals = when (outcome.request.mode) {
            SearchMode.ALL -> failedOrUnavailable.isEmpty()
            SearchMode.SOURCE -> previousAllSnapshotIsStillValid
        }
        val allRequestedFailed = outcome.request.sources.isNotEmpty() &&
            outcome.response.flat.isEmpty() &&
            requestedSources.isNotEmpty() &&
            failedOrUnavailable.containsAll(requestedSources)
        phase = if (allRequestedFailed) {
            val sourceNames = failedOrUnavailable.sortedBy(SearchSource::ordinal)
                .joinToString { it.displayName() }
            SearchUiPhase.Error(
                "Could not search $sourceNames. Open Storage to check the installed data packs, then try again.",
            )
        } else {
            SearchUiPhase.Results
        }
    }

    fun completeSuggestions(completedGeneration: Long, outcome: SearchUiSuggestionOutcome) {
        if (completedGeneration != generation || outcome.intent.query != query.trim() ||
            outcome.intent.selectedSource != selectedSource
        ) return
        installedSources = outcome.installedSources.toList()
        selectedSource = outcome.activeSource
        suggestions = outcome.suggestions
    }

    fun completeDefinition(completedGeneration: Long, outcome: SearchUiDefinitionOutcome) {
        if (completedGeneration != generation || outcome.intent.query != query.trim() ||
            outcome.intent.selectedSource != selectedSource
        ) return
        definition = outcome.definition
    }

    fun completeEnrichment(completedGeneration: Long, outcome: SearchUiEnrichmentOutcome) {
        if (completedGeneration != generation || outcome.intent.query != query.trim() ||
            outcome.intent.selectedSource != selectedSource
        ) return
        suggestions = outcome.suggestions
        definition = outcome.definition
    }

    fun saveListPosition(index: Int, offset: Int) {
        listIndex = index.coerceAtLeast(0)
        listOffset = offset.coerceAtLeast(0)
    }

    fun savedState() = SearchUiSavedState(query, selectedSource, listIndex, listOffset)

    private fun clearTransientContent() {
        phase = SearchUiPhase.Idle
        suggestions = emptyList()
        definition = null
        response = null
        requestedSources = emptySet()
    }

    companion object {
        private const val MAX_QUERY_CHARS = 512

        private fun isSearchable(query: String): Boolean =
            MedicalQueryNormalizer.normalize(query).length >= 2

        fun restore(saved: SearchUiSavedState) = SearchUiState(
            initialQuery = saved.query,
            initialSelectedSource = saved.selectedSource,
            initialListIndex = saved.listIndex,
            initialListOffset = saved.listOffset,
        )

        val Saver = listSaver<SearchUiState, Any>(
            save = { state ->
                listOf(
                    state.query,
                    state.selectedSource?.name.orEmpty(),
                    state.listIndex,
                    state.listOffset,
                )
            },
            restore = { values ->
                restore(
                    SearchUiSavedState(
                        query = values[0] as String,
                        selectedSource = (values[1] as String).takeIf(String::isNotEmpty)
                            ?.let { name -> SearchSource.entries.firstOrNull { it.name == name } },
                        listIndex = values[2] as Int,
                        listOffset = values[3] as Int,
                    ),
                )
            },
        )
    }
}
