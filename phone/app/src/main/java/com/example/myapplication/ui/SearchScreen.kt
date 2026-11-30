package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import com.example.myapplication.data.MedicalQueryNormalizer
import com.example.myapplication.data.RelatedContentRepository
import com.example.myapplication.data.SearchResult
import com.example.myapplication.data.SearchSource
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runInterruptible

object SearchTestTags {
    const val Query = "search-query"
    const val Idle = "search-idle"
    const val Loading = "search-loading"
    const val Results = "search-results"
    const val Error = "search-error"
    const val Correction = "search-correction"
    const val Definition = "search-definition"
    const val PartialWarning = "search-partial-warning"
    const val ResultCount = "search-result-count"
    const val Header = "search-header"
    const val HeaderTitle = "search-header-title"
    const val HeaderSubtitle = "search-header-subtitle"

    fun source(source: SearchSource) = "search-source-${source.name.lowercase()}"
    fun suggestion(index: Int) = "search-suggestion-$index"
    fun result(index: Int) = "search-result-$index"
}

private const val TYPEAHEAD_DEBOUNCE_MS = 80L
private const val SEARCH_DEBOUNCE_MS = 180L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    onNavigateToItem: (SearchSource, String) -> Unit,
    modifier: Modifier = Modifier,
    gateway: SearchGateway? = null,
) {
    val context = LocalContext.current
    val activeGateway = gateway ?: remember(context) { DeviceSearchGateway(context) }
    val currentGateway by rememberUpdatedState(activeGateway)
    val listState = rememberLazyListState(state.listIndex, state.listOffset)
    val initialScrollRevision = remember { state.scrollRevision }

    LaunchedEffect(activeGateway) {
        runInterruptible(Dispatchers.IO) { currentGateway.prepare() }
    }

    LaunchedEffect(state.generation) {
        val scheduledGeneration = state.generation
        val intent = state.intentForSuggestions(scheduledGeneration) ?: return@LaunchedEffect
        delay(TYPEAHEAD_DEBOUNCE_MS)
        val outcome = runInterruptible(Dispatchers.IO) {
            SearchUiLoader.loadSuggestions(currentGateway, intent)
        }
        state.completeSuggestions(scheduledGeneration, outcome)
    }

    LaunchedEffect(state.generation) {
        val scheduledGeneration = state.generation
        if (!state.needsDebouncedLoad) return@LaunchedEffect
        delay(SEARCH_DEBOUNCE_MS)
        val intent = state.beginAfterDebounce(scheduledGeneration) ?: return@LaunchedEffect
        val core = runInterruptible(Dispatchers.IO) {
            SearchUiLoader.loadCore(currentGateway, intent)
        }
        state.completeCore(scheduledGeneration, core)
        val definition = runInterruptible(Dispatchers.IO) {
            SearchUiLoader.loadDefinition(currentGateway, intent)
        }
        state.completeDefinition(scheduledGeneration, definition)
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) -> state.saveListPosition(index, offset) }
    }
    LaunchedEffect(state.scrollRevision) {
        if (state.scrollRevision > initialScrollRevision) listState.scrollToItem(0)
    }
    DisposableEffect(Unit) {
        onDispose {
            state.saveListPosition(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }
    }

    fun openRelated(item: RelatedContentRepository.RelatedItem) {
        val target = com.example.myapplication.data.SearchService.navTargetFor(
            item.source,
            item.id,
            item.href,
        ) ?: return
        if (target.second.isNotBlank()) onNavigateToItem(target.first, target.second)
    }

    var conceptDefinition = remember { androidx.compose.runtime.mutableStateOf<com.example.myapplication.data.SearchDefinition?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg),
    ) {
        SearchHeader(state.installedSources.size)

        OutlinedTextField(
            value = state.query,
            onValueChange = state::updateQuery,
            placeholder = { Text("Topic, medication, score, or question", color = appTextSecondary) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MedTeal) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { state.updateQuery("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search", tint = appTextSecondary)
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag(SearchTestTags.Query),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MedTeal,
                unfocusedBorderColor = appBorder,
                focusedContainerColor = appSurface,
                unfocusedContainerColor = appSurface,
                focusedTextColor = appOnSurface,
                unfocusedTextColor = appOnSurface,
            ),
            singleLine = true,
        )

        if (state.installedSources.isNotEmpty()) {
            SourceScopeRow(state)
        }

        if (state.suggestions.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            ) {
                itemsIndexed(
                    items = state.suggestions,
                    key = { index, suggestion -> "${suggestion.source}:${suggestion.normalized}:$index" },
                ) { index, suggestion ->
                    AssistChip(
                        onClick = { state.updateQuery(suggestion.display) },
                        label = {
                            Text(
                                if (suggestion.isAbbreviation) {
                                    "${suggestion.source.displayName()} · ${suggestion.display}"
                                } else {
                                    suggestion.display
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            SourceDot(suggestion.source)
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = appSurface,
                            labelColor = appOnSurface,
                        ),
                        modifier = Modifier.testTag(SearchTestTags.suggestion(index)),
                    )
                }
            }
        }

        when (val phase = state.phase) {
            SearchUiPhase.Idle -> SearchIdle(state.query)
            SearchUiPhase.Loading -> SearchLoading()
            is SearchUiPhase.Error -> SearchError(phase.message)
            SearchUiPhase.Results -> {
                SearchResults(
                    state = state,
                    listState = listState,
                    onNavigateToItem = onNavigateToItem,
                    onShowRelated = { conceptDefinition.value = state.definition },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    val shownDefinition = conceptDefinition.value
    if (shownDefinition != null && !shownDefinition.cui.isNullOrBlank()) {
        ConceptLinksSheet(
            title = shownDefinition.term,
            cuis = listOf(shownDefinition.cui),
            onOpenItem = ::openRelated,
            onDismiss = { conceptDefinition.value = null },
        )
    }
}

@Composable
private fun SourceScopeRow(state: SearchUiState) {
    val allCount = state.allSourceTotal
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    ) {
        item(key = "all") {
            FilterChip(
                selected = state.selectedSource == null,
                onClick = { state.selectSource(null) },
                label = { Text(allCount?.let { "All · $it" } ?: "All") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MedTeal.copy(alpha = 0.20f),
                    selectedLabelColor = MedTeal,
                    containerColor = appSurface,
                    labelColor = appTextSecondary,
                ),
            )
        }
        items(state.installedSources, key = SearchSource::name) { source ->
            val count = state.sourceTotals[source]
                ?: if (state.hasAllSourceTotals) 0 else null
            FilterChip(
                selected = state.selectedSource == source,
                onClick = {
                    state.selectSource(if (state.selectedSource == source) null else source)
                },
                label = {
                    Text(if (count != null) "${source.displayName()} · $count" else source.displayName())
                },
                leadingIcon = { SourceDot(source) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = source.accentColor().copy(alpha = 0.20f),
                    selectedLabelColor = source.accentColor(),
                    containerColor = appSurface,
                    labelColor = appTextSecondary,
                ),
                modifier = Modifier.testTag(SearchTestTags.source(source)),
            )
        }
    }
}

@Composable
private fun SearchHeader(installedSourceCount: Int) {
    Surface(
        color = appSurface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(SearchTestTags.Header),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "Search MedOS",
                fontWeight = FontWeight.Bold,
                color = MedTeal,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .testTag(SearchTestTags.HeaderTitle)
                    .semantics { heading() },
            )
            if (installedSourceCount > 0) {
                Text(
                    "$installedSourceCount searchable sources on this device",
                    color = appTextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag(SearchTestTags.HeaderSubtitle),
                )
            }
        }
    }
}

@Composable
private fun SourceDot(source: SearchSource) {
    Surface(
        color = source.accentColor(),
        shape = RoundedCornerShape(50),
        modifier = Modifier.size(8.dp),
        content = {},
    )
}

@Composable
private fun SearchIdle(query: String) {
    val searchable = MedicalQueryNormalizer.normalize(query).length >= 2
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(SearchTestTags.Idle),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (searchable) "Pause typing to search installed content"
            else "Enter at least 2 letters or numbers",
            color = appTextSecondary,
        )
    }
}

@Composable
private fun SearchLoading() {
    Box(
        Modifier
            .fillMaxSize()
            .testTag(SearchTestTags.Loading)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MedTeal)
            Spacer(Modifier.height(12.dp))
            Text("Searching installed content…", color = appTextSecondary)
        }
    }
}

@Composable
private fun SearchError(message: String) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        StatusSurface(
            icon = { Icon(Icons.Outlined.WarningAmber, null) },
            title = "Search unavailable",
            message = message,
            modifier = Modifier.testTag(SearchTestTags.Error),
        )
    }
}

@Composable
private fun SearchResults(
    state: SearchUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onNavigateToItem: (SearchSource, String) -> Unit,
    onShowRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .testTag(SearchTestTags.Results),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        state.partialFailureMessage?.let { warning ->
            item(key = "partial-warning") {
                StatusSurface(
                    icon = { Icon(Icons.Outlined.WarningAmber, null) },
                    title = "Some results may be missing",
                    message = warning,
                    modifier = Modifier.testTag(SearchTestTags.PartialWarning),
                )
            }
        }
        state.correction?.let { correction ->
            item(key = "correction") {
                AssistChip(
                    onClick = { state.applyCorrection() },
                    label = {
                        Text("Did you mean ${correction.text}?")
                    },
                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = MedTeal.copy(alpha = 0.12f),
                        labelColor = MedTeal,
                    ),
                    modifier = Modifier.testTag(SearchTestTags.Correction),
                )
            }
        }
        state.definition?.let { definition ->
            item(key = "definition") {
                Box(
                    Modifier
                        .testTag(SearchTestTags.Definition)
                        .semantics(mergeDescendants = true) {},
                ) {
                    DefinitionCard(definition, onShowRelated = onShowRelated)
                }
            }
        }
        if (state.installedSources.isEmpty()) {
            item(key = "no-installed-sources") {
                StatusSurface(
                    icon = { Icon(Icons.Outlined.Info, null) },
                    title = "No searchable data installed",
                    message = "Add a MedOS data pack, then search again.",
                )
            }
        } else if (state.results.isEmpty()) {
            item(key = "empty") {
                StatusSurface(
                    icon = { Icon(Icons.Outlined.Info, null) },
                    title = "No installed matches",
                    message = "Try a shorter term, an abbreviation, or another installed source.",
                )
            }
        } else {
            item(key = "count") {
                Text(
                    if (state.results.size == 1) "1 ranked result" else "${state.results.size} ranked results",
                    color = appTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .testTag(SearchTestTags.ResultCount)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            itemsIndexed(
                items = state.results,
                key = { index, result -> "${result.source}:${result.kind}:${result.id}:$index" },
            ) { index, result ->
                SearchResultCard(
                    result = result,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(SearchTestTags.result(index))
                        .semantics(mergeDescendants = true) {},
                ) {
                    onNavigateToItem(result.source, result.id)
                }
            }
        }
    }
}

@Composable
private fun StatusSurface(
    icon: @Composable () -> Unit,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = appSurface,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                color = MedTeal.copy(alpha = 0.12f),
                contentColor = MedTeal,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) { icon() }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = appOnSurface,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(3.dp))
                Text(message, color = appTextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
