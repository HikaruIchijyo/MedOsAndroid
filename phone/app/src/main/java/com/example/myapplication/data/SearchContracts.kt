package com.example.myapplication.data

/** Whether search should balance all selected sources or return a deeper single-source list. */
enum class SearchMode { ALL, SOURCE }

/** Immutable input to the offline medical-search pipeline. */
data class SearchRequest(
    val query: String,
    val sources: Set<SearchSource>,
    val limit: Int = 40,
    val mode: SearchMode = SearchMode.ALL,
)

/** Per-source failures never erase useful results returned by the other installed sources. */
data class SearchDiagnostics(
    val unavailableSources: Set<SearchSource> = emptySet(),
    val failedSources: Map<SearchSource, String> = emptyMap(),
)

/** A visible, opt-in query correction. Typo generation is added by the next search task. */
data class SearchCorrection(
    val original: String,
    val text: String,
)

/** A completion that is owned by a searchable, installed source. */
data class SearchSuggestion(
    val source: SearchSource,
    val display: String,
    val normalized: String,
    val isAbbreviation: Boolean = false,
)

/** Ranked search output shared by All and source-scoped phone search. */
data class SearchResponse(
    val flat: List<SearchResult>,
    val groups: List<SearchGroup>,
    val totals: Map<SearchSource, Int>,
    val diagnostics: SearchDiagnostics = SearchDiagnostics(),
    val correction: SearchCorrection? = null,
)

enum class SearchAvailabilityState {
    AVAILABLE,
    MISSING_ARTIFACTS,
    UNROUTABLE,
}

/** Why an indexed source can or cannot participate in phone search. */
data class SourceAvailability(
    val indexKeys: Set<String>,
    val source: SearchSource?,
    val displayName: String,
    val state: SearchAvailabilityState,
    val missingArtifacts: Set<String> = emptySet(),
) {
    val available: Boolean get() = state == SearchAvailabilityState.AVAILABLE
}

/** Availability of the exact local artifact needed by an individual index row. */
data class ResultArtifactCapability(
    val available: Boolean,
    val reason: String? = null,
)
