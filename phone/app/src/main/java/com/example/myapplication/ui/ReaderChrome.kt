package com.example.myapplication.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.ArticleOutlineItem
import com.example.myapplication.data.LocalTopicRepository
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.data.ReaderPrefs
import com.example.myapplication.data.RelatedContentRepository
import com.example.myapplication.data.RelatedContentResult
import com.example.myapplication.data.TopicIdentity
import com.example.myapplication.data.TopicResolution
import com.example.myapplication.data.TopicResolver
import com.example.myapplication.data.installedReaderSources
import com.example.myapplication.data.readerLabel
import com.example.myapplication.data.readerSourceFromDatabaseName
import com.example.myapplication.data.readerUrl
import com.example.myapplication.ui.theme.MedCyan
import com.example.myapplication.ui.theme.MedGreen
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedPurple
import com.example.myapplication.ui.theme.MedRed
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appCard
import com.example.myapplication.ui.theme.appCardBorder
import com.example.myapplication.ui.theme.appCardInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stable controls shared by local article readers. Compact layouts present an
 * outline and tools in modal sheets; expanded layouts pair this header with
 * [ReaderOutlinePane] as a persistent side pane. Drug-only actions are optional.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderChrome(
    title: String,
    sourceLabel: String? = null,
    currentSection: String = "",
    accent: Color = MedPurple,
    readingProgress: Float? = null,
    outline: List<ArticleOutlineItem>,
    expanded: Boolean,
    onOutlineClick: (ArticleOutlineItem) -> Unit,
    onBack: (() -> Unit)? = null,
    onFullscreen: (() -> Unit)? = null,
    onSearch: () -> Unit = {},
    onDose: (() -> Unit)? = null,
    onRenalHepatic: (() -> Unit)? = null,
    onInteractions: (() -> Unit)? = null,
    onRelated: () -> Unit = {},
    graphicsCount: Int = 0,
    onGraphics: (() -> Unit)? = null,
    relatedSource: String? = null,
    relatedId: String? = null,
    onRelatedLink: (String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") compactVisible: Boolean = true,
    bookmarkKey: String? = relatedSource?.let { source -> relatedId?.let { "$source:${it.length}:$it" } },
    modifier: Modifier = Modifier,
) {
    val readerAccent = if (com.example.myapplication.ui.theme.LocalDarkTheme.current) accent else MaterialTheme.colorScheme.primary
    val iconStyle = AppSettings.iconStyle
    val context = LocalContext.current
    val readerZoom = ReaderPrefs.textZoom
    val relatedAvailable = !relatedSource.isNullOrBlank() && !relatedId.isNullOrBlank()
    var outlineOpen by remember(title, outline) { mutableStateOf(false) }
    var relatedOpen by remember(title, relatedId) { mutableStateOf(false) }
    var toolsOpen by remember(title) { mutableStateOf(false) }
    var bookmarked by remember(bookmarkKey) { mutableStateOf(bookmarkKey?.let { ReaderPrefs.isBookmarked(context, it) } == true) }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("drug-reader-chrome"),
        color = appCard,
        contentColor = appOnSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, appCardBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column {
            // Current-section updates never change this rail's height. Removing
            // this row used to resize the native WebView halfway through an upward drag.
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp)
                    .testTag("reader-compact-action-rail"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                onBack?.let { back ->
                    ReaderChromeAction("reader-back-action", "Back", medosIcon(MedosIcon.Back, iconStyle), readerAccent, back)
                }
                ReaderChromeTitle(
                    title = title,
                    sourceLabel = currentSection.takeIf { it.isNotBlank() } ?: sourceLabel,
                    accent = readerAccent,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    maxTitleLines = 1,
                )
                if (!expanded) {
                    ReaderChromeAction("reader-outline-action", "Outline", medosIcon(MedosIcon.List, iconStyle), readerAccent) { outlineOpen = true }
                } else {
                    ReaderChromeAction("reader-search-action", "Search within article", medosIcon(MedosIcon.Search, iconStyle), readerAccent, onSearch)
                }
                ReaderChromeAction("reader-tools-action", "Reader tools", medosIcon(MedosIcon.MoreVert, iconStyle), readerAccent) { toolsOpen = true }
            }
            readingProgress?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    color = readerAccent,
                    trackColor = appCardInset,
                    modifier = Modifier.fillMaxWidth().height(3.dp).testTag("reader-reading-progress"),
                )
            }
        }
    }

    if (outlineOpen && !expanded) {
        ModalBottomSheet(onDismissRequest = { outlineOpen = false }, containerColor = appCard) {
            Column(Modifier.heightIn(max = 620.dp).padding(bottom = 20.dp)) {
                Text("Outline", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = appOnSurface, modifier = Modifier.padding(16.dp))
                ReaderOutlinePane(outline, onOutlineClick = {
                    onOutlineClick(it)
                    outlineOpen = false
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    if (toolsOpen) {
        ModalBottomSheet(onDismissRequest = { toolsOpen = false }, containerColor = appCard) {
            Column(Modifier.heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("Reader tools", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = appOnSurface)
                Text(
                    listOfNotNull(title.takeIf(String::isNotBlank), sourceLabel?.takeIf(String::isNotBlank)).joinToString(" · "),
                    color = appOnSurface.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
                if (!relatedSource.isNullOrBlank() && !relatedId.isNullOrBlank()) {
                    ReaderSourceSwitcher(
                        currentSourceName = relatedSource,
                        currentId = relatedId,
                        currentTitle = title,
                        onOpen = { toolsOpen = false; onRelatedLink(it) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                onFullscreen?.let { action ->
                    ReaderToolSheetAction("reader-fullscreen-action", "Read full screen", medosIcon(MedosIcon.Fullscreen, iconStyle), readerAccent) {
                        action()
                        toolsOpen = false
                    }
                }
                ReaderToolSheetAction("reader-search-action", "Search within article", medosIcon(MedosIcon.Search, iconStyle), readerAccent) { onSearch(); toolsOpen = false }
                bookmarkKey?.let { key ->
                    ReaderToolSheetAction(
                        "reader-bookmark-action",
                        if (bookmarked) "Remove bookmark" else "Bookmark article",
                        medosIcon(MedosIcon.Mark, iconStyle, selected = bookmarked),
                        readerAccent,
                    ) {
                        bookmarked = !bookmarked
                        ReaderPrefs.setBookmarked(context, key, bookmarked)
                    }
                }
                onDose?.let { action -> ReaderToolSheetAction("reader-dose-action", "Dose", medosIcon(MedosIcon.Calculator, iconStyle), readerAccent) { action(); toolsOpen = false } }
                onRenalHepatic?.let { action -> ReaderToolSheetAction("reader-renal-hepatic-action", "Renal and hepatic context", medosIcon(MedosIcon.Warning, iconStyle), readerAccent) { action(); toolsOpen = false } }
                onInteractions?.let { action -> ReaderToolSheetAction("reader-interactions-action", "Interactions", medosIcon(MedosIcon.Hub, iconStyle), readerAccent) { action(); toolsOpen = false } }
                if (relatedAvailable) ReaderToolSheetAction("reader-related-action", "Related content", medosIcon(MedosIcon.Hub, iconStyle), readerAccent) {
                    onRelated()
                    relatedOpen = true
                    toolsOpen = false
                }
                if (graphicsCount > 0 && onGraphics != null) {
                    ReaderToolSheetAction("reader-graphics-action", "Graphics ($graphicsCount)", medosIcon(MedosIcon.Image, iconStyle), readerAccent) {
                        onGraphics()
                        toolsOpen = false
                    }
                }
                ReaderTextSizeControls(context, readerZoom, readerAccent)
            }
        }
    }
    if (relatedOpen) {
        val context = LocalContext.current
        var relatedResult by remember(relatedSource, relatedId) { mutableStateOf<RelatedContentResult?>(null) }
        var retryNonce by remember(relatedSource, relatedId) { mutableIntStateOf(0) }
        LaunchedEffect(relatedSource, relatedId, retryNonce) {
            relatedResult = null
            relatedResult = withContext(Dispatchers.IO) {
                RelatedContentRepository.relatedFor(context, relatedSource.orEmpty(), relatedId.orEmpty())
            }
        }
        ModalBottomSheet(onDismissRequest = { relatedOpen = false }, containerColor = appCard) {
            Column(Modifier.heightIn(max = 620.dp).padding(16.dp)) {
                Text("Related content", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = appOnSurface)
                when (val current = relatedResult) {
                    null -> Text("Loading local related content…", color = appOnSurface, modifier = Modifier.padding(vertical = 20.dp))
                    RelatedContentResult.Empty -> {
                        Text("No linked topics found for this article.", color = appOnSurface, modifier = Modifier.padding(vertical = 20.dp))
                    }
                    is RelatedContentResult.Failure -> Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 20.dp),
                    ) {
                        Text(current.message, color = appOnSurface)
                        OutlinedButton(onClick = { retryNonce += 1 }) { Text("Retry") }
                    }
                    is RelatedContentResult.Success -> LazyColumn {
                        items(current.items) { item ->
                            Text(
                                item.title,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    relatedOpen = false
                                    onRelatedLink(item.url)
                                }.padding(vertical = 14.dp),
                                color = readerAccent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderChromeTitle(
    title: String,
    sourceLabel: String?,
    accent: Color,
    modifier: Modifier = Modifier,
    maxTitleLines: Int,
) {
    Column(modifier) {
        Text(
            text = title,
            color = appOnSurface,
            fontWeight = FontWeight.Bold,
            maxLines = maxTitleLines,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.testTag("reader-title"),
        )
        sourceLabel?.takeIf { it.isNotBlank() }?.let { label ->
            Text(
                text = label,
                color = accent,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("reader-source-identity"),
            )
        }
    }
}

private sealed interface SourceSwitchUiState {
    data object Idle : SourceSwitchUiState
    data class Loading(val target: ReaderSource) : SourceSwitchUiState
    data class Candidates(val target: ReaderSource, val items: List<com.example.myapplication.data.TopicCandidate>) : SourceSwitchUiState
    data class NotFound(val target: ReaderSource, val query: String, val searched: Boolean = false) : SourceSwitchUiState
}

/** Installed-only, offline source switcher shared by every local reader surface. */
@Composable
fun ReaderSourceSwitcher(
    currentSourceName: String,
    currentId: String,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    currentTitle: String = "",
    compact: Boolean = false,
) {
    val currentSource = remember(currentSourceName) { readerSourceFromDatabaseName(currentSourceName) } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { LocalTopicRepository(context.applicationContext) }
    var installed by remember(context) { mutableStateOf<Set<ReaderSource>?>(null) }
    var identity by remember(currentSource, currentId, currentTitle) { mutableStateOf<TopicIdentity?>(null) }
    var switchState by remember(currentSource, currentId) { mutableStateOf<SourceSwitchUiState>(SourceSwitchUiState.Idle) }

    LaunchedEffect(currentSource, currentId, currentTitle) {
        val loaded = withContext(Dispatchers.IO) {
            installedReaderSources(context) to repository.identity(currentSource, currentId, currentTitle)
        }
        installed = loaded.first
        identity = loaded.second
    }

    fun resolve(target: ReaderSource, queryIdentity: TopicIdentity, searched: Boolean = false) {
        val available = installed ?: return
        switchState = SourceSwitchUiState.Loading(target)
        scope.launch {
            val resolution = withContext(Dispatchers.IO) {
                TopicResolver(repository, available).resolve(queryIdentity, target)
            }
            when (resolution) {
                is TopicResolution.Exact -> {
                    switchState = SourceSwitchUiState.Idle
                    onOpen(resolution.candidate.source.readerUrl(resolution.candidate.id))
                }
                is TopicResolution.Candidates -> {
                    switchState = SourceSwitchUiState.Candidates(target, resolution.items)
                }
                is TopicResolution.NotFound -> {
                    switchState = SourceSwitchUiState.NotFound(target, resolution.query, searched)
                }
            }
        }
    }

    val orderedSources = remember(installed) {
        val available = installed.orEmpty()
        listOf(ReaderSource.UTD, ReaderSource.AMBOSS, ReaderSource.UWORLD_LIBRARY, ReaderSource.DRUGS)
            .filter(available::contains)
    }
    if (installed == null && !compact) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth().height(2.dp), color = sourceAccent(currentSource))
    } else if (orderedSources.isNotEmpty()) {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                Text("Open in", color = appOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
            }
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = if (compact) 0.dp else 4.dp),
            ) {
                items(
                    if (compact) orderedSources.filter { it != currentSource } else orderedSources,
                    key = ReaderSource::name,
                ) { source ->
                    if (compact) {
                        TextButton(
                            enabled = identity?.title?.isNotBlank() == true,
                            onClick = { identity?.let { resolve(source, it) } },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = sourceAccent(source)),
                            modifier = Modifier
                                .widthIn(min = 48.dp)
                                .heightIn(min = 48.dp)
                                .semantics { contentDescription = "Open in ${source.readerLabel()}" }
                                .testTag("reader-source-${source.name.lowercase()}"),
                        ) {
                            Text(source.shortReaderLabel(), maxLines = 1, fontWeight = FontWeight.Black)
                        }
                    } else {
                        FilterChip(
                            selected = source == currentSource,
                            enabled = source == currentSource || identity?.title?.isNotBlank() == true,
                            onClick = {
                                if (source != currentSource) identity?.let { resolve(source, it) }
                            },
                            label = { Text(source.readerLabel(), maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = sourceAccent(source).copy(alpha = 0.2f),
                                selectedLabelColor = sourceAccent(source),
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reader-source-${source.name.lowercase()}"),
                        )
                    }
                }
            }
        }
    }

    when (val state = switchState) {
        SourceSwitchUiState.Idle -> Unit
        is SourceSwitchUiState.Loading -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Opening ${state.target.readerLabel()}") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = sourceAccent(state.target))
                    Text("Matching this topic in local content…", modifier = Modifier.padding(start = 12.dp))
                }
            },
        )
        is SourceSwitchUiState.Candidates -> AlertDialog(
            onDismissRequest = { switchState = SourceSwitchUiState.Idle },
            dismissButton = {
                TextButton(onClick = {
                    switchState = SourceSwitchUiState.NotFound(
                        target = state.target,
                        query = identity?.title.orEmpty(),
                    )
                }) { Text("Search") }
            },
            confirmButton = {
                TextButton(onClick = { switchState = SourceSwitchUiState.Idle }) { Text("Cancel") }
            },
            title = { Text("Choose ${state.target.readerLabel()} topic") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(state.items, key = { it.id }) { candidate ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    switchState = SourceSwitchUiState.Idle
                                    onOpen(candidate.source.readerUrl(candidate.id))
                                }
                                .padding(vertical = 12.dp),
                        ) {
                            Text(candidate.title, color = appOnSurface, fontWeight = FontWeight.Medium)
                            candidate.context?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = appOnSurface.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 2)
                            }
                        }
                    }
                }
            },
        )
        is SourceSwitchUiState.NotFound -> {
            var searchText by remember(state.target, state.query) { mutableStateOf(state.query) }
            AlertDialog(
                onDismissRequest = { switchState = SourceSwitchUiState.Idle },
                dismissButton = {
                    TextButton(onClick = { switchState = SourceSwitchUiState.Idle }) { Text("Cancel") }
                },
                confirmButton = {
                    TextButton(
                        enabled = searchText.isNotBlank(),
                        onClick = {
                            resolve(
                                state.target,
                                TopicIdentity(title = searchText.trim()),
                                searched = true,
                            )
                        },
                    ) { Text("Search ${state.target.readerLabel()}") }
                },
                title = { Text("Search ${state.target.readerLabel()}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (state.searched) "No local match yet. Try a broader title."
                            else "No confident match. Search only the installed ${state.target.readerLabel()} library.",
                            color = appOnSurface,
                        )
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            singleLine = true,
                            label = { Text("Topic") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun sourceAccent(source: ReaderSource): Color {
    if (!com.example.myapplication.ui.theme.LocalDarkTheme.current) return MaterialTheme.colorScheme.primary
    return when (source) {
    ReaderSource.UTD -> MedGreen
    ReaderSource.AMBOSS -> MedTeal
    ReaderSource.UWORLD_LIBRARY -> MedCyan
    ReaderSource.DRUGS -> MedPurple
    ReaderSource.LIBRARY_PDF -> MedOrange
    ReaderSource.FIRST_AID -> MedRed
    }
}

internal fun ReaderSource.shortReaderLabel(): String = when (this) {
    ReaderSource.UTD -> "UT"
    ReaderSource.AMBOSS -> "AB"
    ReaderSource.UWORLD_LIBRARY -> "UW"
    ReaderSource.DRUGS -> "Rx"
    ReaderSource.LIBRARY_PDF -> "PDF"
    ReaderSource.FIRST_AID -> "FA"
}

@Composable
private fun ReaderToolSheetAction(
    tag: String,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = MedPurple,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(label, color = appOnSurface, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun ReaderChromeAction(
    tag: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = MedPurple,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag(tag),
    ) {
        Icon(icon, contentDescription = description, tint = tint)
    }
}

@Composable
private fun ReaderTextSizeControls(
    context: android.content.Context,
    readerZoom: Int,
    accent: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            enabled = readerZoom > ReaderPrefs.MIN_ZOOM,
            onClick = { ReaderPrefs.setTextZoom(context, readerZoom - ReaderPrefs.STEP) },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Decrease text size" }.testTag("reader-text-decrease-action"),
        ) { Text("A−", color = accent, fontWeight = FontWeight.Black) }
        Text("$readerZoom%", color = appOnSurface, fontSize = 12.sp)
        TextButton(
            enabled = readerZoom < ReaderPrefs.MAX_ZOOM,
            onClick = { ReaderPrefs.setTextZoom(context, readerZoom + ReaderPrefs.STEP) },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Increase text size" }.testTag("reader-text-increase-action"),
        ) { Text("A+", color = accent, fontWeight = FontWeight.Black) }
    }
}

/** Persistent outline surface used next to the full-page WebView on wide displays. */
@Composable
fun ReaderOutlinePane(
    outline: List<ArticleOutlineItem>,
    onOutlineClick: (ArticleOutlineItem) -> Unit,
    modifier: Modifier = Modifier,
    currentAnchor: String? = null,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .testTag("reader-outline-pane"),
    ) {
        if (outline.isEmpty()) {
            Text("No outline available", color = appOnSurface, modifier = Modifier.padding(16.dp))
        } else {
            outline.forEach { item ->
                Text(
                    item.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics { selected = item.anchorId == currentAnchor }
                        .clickable { onOutlineClick(item) }
                        .padding(start = (12 + (item.level - 1) * 12).dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                    color = if (item.anchorId == currentAnchor) MaterialTheme.colorScheme.primary else appOnSurface,
                    fontWeight = if (item.anchorId == currentAnchor) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
