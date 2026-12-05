package com.example.myapplication.ui

import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.ContentFailure
import androidx.compose.runtime.collectAsState
import com.example.myapplication.data.AppLog as Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.myapplication.data.AppSettings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.data.AmbossTOCNode
import com.example.myapplication.data.ArticleOutline
import com.example.myapplication.data.ArticleOutlineItem
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.ReaderDocument
import com.example.myapplication.data.ReaderLoadCoordinator
import com.example.myapplication.data.ReaderLoadState
import com.example.myapplication.data.ReaderLoadToken
import com.example.myapplication.data.ReaderRequest
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.data.UtdTopicMetadata
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import android.widget.Toast

internal data class ParsedUtdTopic(
    val html: String,
    val outline: List<ArticleOutlineItem>,
    val graphics: List<UtdRelatedGraphic> = emptyList(),
    val localCalculator: Boolean = false,
)

internal data class UtdRelatedGraphic(
    val id: String,
    val title: String,
    val group: String,
    val label: String,
    val subtype: String,
)

internal data class UtdGraphicInput(
    val id: String?,
    val title: String?,
    val group: String?,
    val label: String?,
    val subtype: String?,
)

internal fun normalizeUtdRelatedGraphics(inputs: List<UtdGraphicInput>): List<UtdRelatedGraphic> =
    inputs.mapNotNull { input ->
        val id = input.id?.trim().orEmpty()
        val title = input.title?.trim().orEmpty()
        if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
        UtdRelatedGraphic(
            id = id,
            title = title,
            group = input.group?.trim().orEmpty().ifEmpty { "GRAPHICS" },
            label = input.label?.trim().orEmpty(),
            subtype = input.subtype?.trim().orEmpty(),
        )
    }.distinctBy { it.id }

private val utdTopicBodyFields = listOf("bodyHtml", "content", "html", "topicHtml")

/** Returns the first recognized, nonblank article body from a decrypted UTD payload. */
internal fun selectUtdTopicBody(fields: Map<String, String?>): String? =
    utdTopicBodyFields.asSequence()
        .mapNotNull { key -> fields[key]?.takeIf { it.isNotBlank() } }
        .firstOrNull()

/** Returns null for a malformed local payload so callers can enter a retryable error state. */
internal fun parseUtdTopic(jsonStr: String): ParsedUtdTopic? = runCatching {
    val json = JSONObject(jsonStr)
    val html = selectUtdTopicBody(utdTopicBodyFields.associateWith { key -> json.opt(key) as? String })
        ?: throw IllegalArgumentException("Topic body is missing")
    val outlineHtml = json.optString("outlineHtml").takeIf { it.isNotBlank() }
    val outline = ArticleOutline.fromUtdOutlineHtml(outlineHtml)
        .ifEmpty { ArticleOutline.fromHtmlHeadings(html) }
    val graphicInputs = buildList {
        val groups = json.optJSONArray("relatedGraphics") ?: return@buildList
        for (groupIndex in 0 until groups.length()) {
            val groupObject = groups.optJSONObject(groupIndex) ?: continue
            val groupTitle = groupObject.optString("headingTitle").trim().ifEmpty { "GRAPHICS" }
            val entries = groupObject.optJSONArray("graphics") ?: continue
            for (entryIndex in 0 until entries.length()) {
                val entry = entries.optJSONObject(entryIndex) ?: continue
                val info = entry.optJSONObject("graphicInfo") ?: continue
                val id = info.optString("id").trim()
                val title = info.optString("displayName").trim()
                if (id.isEmpty() || title.isEmpty()) continue
                add(UtdGraphicInput(id, title, groupTitle, entry.optString("label"), info.optString("subtype")))
            }
        }
    }
    ParsedUtdTopic(
        html, outline, normalizeUtdRelatedGraphics(graphicInputs),
        localCalculator = json.optJSONObject("topicInfo")?.optString("type") == "calc",
    )
}.getOrNull()

/** Shared by system and toolbar Back so a visible UTD load cannot later commit. */
internal fun cancelUtdReaderLoad(
    coordinator: ReaderLoadCoordinator,
    token: ReaderLoadToken?,
): ReaderLoadState {
    token?.let(coordinator::cancel)
    return coordinator.state
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UtdScreen(
    initialTopicId: String?,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    onImmersiveChange: (Boolean) -> Unit = {},
    onReaderActiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val passwords = remember(context) { context.contentCredentials() }
    val passwordStatus by passwords.status.collectAsState()
    var renderedRevision by remember { mutableLongStateOf(passwordStatus.revision) }
    var query by remember { mutableStateOf("") }
    var topicList by remember { mutableStateOf<List<UtdTopicMetadata>>(emptyList()) }
    // Hierarchical browse (utdtoc.db): specialty → subtopic → leaf topic.
    val hasToc = remember { DatabaseManager.getUtdTocDb(context) != null }
    var currentParentId by remember { mutableStateOf(0) }
    var breadcrumbs by remember { mutableStateOf(listOf<Pair<Int, String>>()) }
    var tocNodes by remember { mutableStateOf<List<AmbossTOCNode>>(emptyList()) }
    val readerCoordinator = remember { ReaderLoadCoordinator() }
    var readerState by remember { mutableStateOf<ReaderLoadState>(ReaderLoadState.Idle) }
    var activeLoadToken by remember { mutableStateOf<ReaderLoadToken?>(null) }
    val activeDocument = (readerState as? ReaderLoadState.Content)?.document.takeIf { renderedRevision == passwordStatus.revision }
    val currentOnReaderActiveChange by rememberUpdatedState(onReaderActiveChange)
    val activeTopicId = activeDocument?.id?.toIntOrNull()
    val activeTopicTitle = activeDocument?.title.orEmpty()
    val articleOutline = activeDocument?.outline.orEmpty()
    var outlineTarget by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf<OutlineTarget?>(null) }
    var findOpen by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf(false) }
    var findQuery by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf("") }
    var findActiveMatch by remember(activeDocument?.source, activeDocument?.id) { mutableIntStateOf(0) }
    var findTotalMatches by remember(activeDocument?.source, activeDocument?.id) { mutableIntStateOf(0) }
    var findNextRequest by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf<ReaderFindNextRequest?>(null) }
    var readingProgress by remember(activeDocument?.source, activeDocument?.id) { mutableFloatStateOf(0f) }
    var readerChromeVisible by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf(true) }
    var currentSection by remember(activeDocument?.source, activeDocument?.id) { mutableStateOf<ReaderSection?>(null) }
    var topicBackStack by remember { mutableStateOf<List<Int>>(emptyList()) }
    var graphicFailure by remember { mutableStateOf<ContentFailure?>(null) }
    var graphicRequest by remember { mutableLongStateOf(0) }
    var activeGraphicTitle by remember { mutableStateOf<String?>(null) }
    var activeGraphicHtml by remember { mutableStateOf<String?>(null) }
    var activeGraphicImageUrl by remember { mutableStateOf<String?>(null) }
    var activeGraphicCaption by remember { mutableStateOf("") }
    var relatedGraphics by remember { mutableStateOf<List<UtdRelatedGraphic>>(emptyList()) }
    var graphicsOpen by remember { mutableStateOf(false) }
    var pendingTopicAnchor by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val scope = rememberCoroutineScope()
    val expanded = LocalConfiguration.current.screenWidthDp >= 840
    val utdBaseUrl = remember(context) {
        "file://${DatabaseManager.getSourceDir(context, "uptodate").absolutePath}/images/"
    }

    LaunchedEffect(readerState !is ReaderLoadState.Idle) {
        currentOnReaderActiveChange(readerState !is ReaderLoadState.Idle)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnReaderActiveChange(false) }
    }

    suspend fun loadTopic(topicId: Int, knownTitle: String? = null, pushBack: Boolean = false, targetAnchor: String? = null) {
        val expectedRevision = passwords.status.value.revision
        val previousTopicId = activeTopicId
        val token = readerCoordinator.begin(ReaderRequest(ReaderSource.UTD, topicId.toString()))
        activeLoadToken = token
        readerState = readerCoordinator.state
        try {
            val loaded = withContext(Dispatchers.IO) {
                val dbIndex = DatabaseManager.getUtdIndexDb(context)
                var fetchedTitle = knownTitle ?: "UpToDate Topic"
                dbIndex?.rawQuery("SELECT title FROM topic WHERE topic_id = ?", arrayOf(topicId.toString()))?.use { cursor ->
                    if (cursor.moveToFirst()) fetchedTitle = cursor.getString(0) ?: fetchedTitle
                }
                val contentJson = com.example.myapplication.data.UtdRepository
                    .topicContentJson(context, topicId) ?: return@withContext null
                val topic = parseUtdTopic(contentJson)
                    ?: throw IllegalStateException("Topic content is corrupt")
                ReaderDocument(
                    topicId.toString(), fetchedTitle, topic.html, topic.outline, utdBaseUrl, ReaderSource.UTD,
                    localCalculator = topic.localCalculator,
                ) to topic.graphics
            }
            passwords.current(expectedRevision) {
                renderedRevision = expectedRevision
                if (loaded == null) {
                    readerCoordinator.fail(token, "Topic unavailable offline")
                } else if (readerCoordinator.complete(token, loaded.first)) {
                    pendingTopicAnchor = targetAnchor?.takeIf { it.isNotBlank() }?.let { topicId to it }
                    outlineTarget = null
                    relatedGraphics = loaded.second
                    graphicsOpen = false
                    if (pushBack && previousTopicId != null) topicBackStack = topicBackStack + previousTopicId
                    com.example.myapplication.data.RecentsStore.record(
                        context, com.example.myapplication.data.SearchSource.UTD,
                        topicId.toString(), loaded.first.title, "UpToDate • Topic"
                    )
                }
            }
        } catch (failure: ContentFailure) {
            readerCoordinator.fail(token, failure.message.orEmpty(), failure.settingsAction)
        } catch (cancelled: CancellationException) {
            readerCoordinator.cancel(token)
            throw cancelled
        } catch (error: Exception) {
            Log.e("UtdScreen", "Topic load error", error)
            readerCoordinator.fail(token, "Unable to load topic. Retry.")
        } finally {
            if (activeLoadToken === token) activeLoadToken = null
            readerState = readerCoordinator.state
        }
    }

    LaunchedEffect(passwordStatus.revision) {
        if (renderedRevision != passwordStatus.revision) {
            renderedRevision = passwordStatus.revision
            activeGraphicTitle = null; activeGraphicImageUrl = null; activeGraphicHtml = null; activeGraphicCaption = ""; relatedGraphics = emptyList()
            val request = when (val state = readerState) {
                is ReaderLoadState.Content -> state.request
                is ReaderLoadState.Loading -> state.request
                is ReaderLoadState.Error -> state.request
                ReaderLoadState.Idle -> null
            }
            request?.id?.toIntOrNull()?.let { loadTopic(it) }
        }
    }

    /** Precise graphic id — never match bare "id" (that broke every UTD topic link). */
    fun extractGraphicId(url: String): String? {
        if (url.startsWith("medos-utd://") || url.startsWith("uptodateappaction", ignoreCase = true)) {
            ArticleOutline.parseUtdLink(url)?.let { return ArticleOutline.graphicIdFromAction(it) }
        }
        return Regex("""graphicRef(\d+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1)
            ?: Regex("""(?:graphicId|graphic_id)\s*[=:"']+(\d+)""", RegexOption.IGNORE_CASE)
                .find(url)?.groupValues?.getOrNull(1)
            ?: Regex("""id&quot;:&quot;(\d+)&quot;""").find(url)?.groupValues?.getOrNull(1)
                ?.takeIf { url.contains("graphic", ignoreCase = true) }
    }

    graphicFailure?.let { failure ->
        AlertDialog(onDismissRequest = { graphicFailure = null }, title = { Text("Graphic unavailable") },
            text = { Text(failure.message.orEmpty()) }, confirmButton = { ContentPasswordAction() },
            dismissButton = { TextButton(onClick = { graphicFailure = null }) { Text("Close") } })
    }

    fun extractTopicId(url: String): Int? {
        ArticleOutline.parseUtdLink(url)?.let { ArticleOutline.topicIdFromAction(it) }?.let { return it }
        return Regex(
            """(?:uptodate://|[?&](?:topicId|topic_id|topic|t)=|/topic/|topicRef)(\d+)""",
            RegexOption.IGNORE_CASE
        ).find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    suspend fun loadGraphic(graphicId: String) {
        val revision = passwords.status.value.revision
        val request = ++graphicRequest
        activeGraphicTitle = null
        activeGraphicImageUrl = null
        activeGraphicHtml = null
        activeGraphicCaption = ""
        graphicFailure = null
        val graphic = try {
            withContext(Dispatchers.IO) { com.example.myapplication.data.UtdRepository.graphic(context, graphicId) }
        } catch (failure: ContentFailure) {
            if (request == graphicRequest) graphicFailure = failure
            return
        }
        if (request != graphicRequest || revision != passwords.status.value.revision) return
        if (graphic != null) {
            activeGraphicTitle = graphic.title
            activeGraphicImageUrl = graphic.imageUrl
            activeGraphicCaption = graphic.caption
            activeGraphicHtml = graphic.html.takeIf { graphic.imageUrl == null }
        } else {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "Graphic not available offline", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openTopicLink(topicId: Int, anchor: String?) {
        if (topicId == activeTopicId && !anchor.isNullOrBlank()) {
            outlineTarget = OutlineTarget(anchor, (outlineTarget?.requestNonce ?: 0L) + 1L)
        } else if (topicId != activeTopicId) {
            scope.launch { loadTopic(topicId, pushBack = true, targetAnchor = anchor) }
        }
    }

    fun handleUtdUrl(url: String) {
        val clean = url.trim()
        val action = ArticleOutline.parseUtdLink(clean)
        if (action != null) {
            ArticleOutline.graphicIdFromAction(action)?.let { gid ->
                scope.launch { loadGraphic(gid) }
                return
            }
            val section = ArticleOutline.sectionFromAction(action)
            ArticleOutline.topicIdFromAction(action)?.let { tid ->
                openTopicLink(tid, section)
                return
            }
            if (!section.isNullOrBlank()) {
                outlineTarget = OutlineTarget(section, (outlineTarget?.requestNonce ?: 0L) + 1L)
                return
            }
            Toast.makeText(context, "This reference is not included in the offline topic.", Toast.LENGTH_SHORT).show()
            return
        }
        extractGraphicId(clean)?.let { gid ->
            scope.launch { loadGraphic(gid) }
            return
        }
        val local = com.example.myapplication.data.SearchService.localContentLocator(clean)
            as? com.example.myapplication.data.LocalContentLocator.UtdTopic
        val topicId = local?.topicId?.toIntOrNull() ?: extractTopicId(clean)
        if (topicId != null) {
            openTopicLink(topicId, local?.anchor ?: clean.substringAfter('#', "").takeIf { it.isNotBlank() })
            return
        }
        if (clean.startsWith("#")) {
            outlineTarget = OutlineTarget(clean.drop(1), (outlineTarget?.requestNonce ?: 0L) + 1L)
            return
        }
        if (clean.startsWith("medos-utd-resource://") || clean.startsWith("uptodatewebaction", true) ||
            clean.startsWith("http://") || clean.startsWith("https://")
        ) {
            Toast.makeText(context, "Not available in the offline reader", Toast.LENGTH_SHORT).show()
            return
        }
        if (isReaderImageUrl(clean)) {
            activeGraphicTitle = "Image"
            activeGraphicImageUrl = resolveReaderMediaUrl(utdBaseUrl, stripMedosImagePrefix(clean))
            activeGraphicCaption = ""
            return
        }
        onLinkClicked(clean)
    }

    LaunchedEffect(activeTopicId, pendingTopicAnchor) {
        pendingTopicAnchor?.takeIf { it.first == activeTopicId }?.let { (_, anchor) ->
            outlineTarget = OutlineTarget(anchor, (outlineTarget?.requestNonce ?: 0L) + 1L)
            pendingTopicAnchor = null
        }
    }

    DisposableEffect(readerState !is ReaderLoadState.Idle) {
        onImmersiveChange(readerState !is ReaderLoadState.Idle)
        onDispose { onImmersiveChange(false) }
    }

    BackHandler(
        enabled = activeGraphicHtml != null || activeGraphicImageUrl != null ||
            graphicsOpen || readerState !is ReaderLoadState.Idle,
    ) {
        when {
            activeGraphicImageUrl != null -> {
                activeGraphicImageUrl = null
                activeGraphicCaption = ""
                activeGraphicTitle = null
            }
            activeGraphicHtml != null -> {
                activeGraphicHtml = null
                activeGraphicTitle = null
            }
            graphicsOpen -> graphicsOpen = false
            readerState is ReaderLoadState.Loading -> {
                readerState = cancelUtdReaderLoad(readerCoordinator, activeLoadToken)
                activeLoadToken = null
            }
            readerState is ReaderLoadState.Content && topicBackStack.isNotEmpty() -> {
                val prev = topicBackStack.last()
                topicBackStack = topicBackStack.dropLast(1)
                scope.launch { loadTopic(prev, pushBack = false) }
            }
            else -> {
                readerState = ReaderLoadState.Idle
                topicBackStack = emptyList()
                relatedGraphics = emptyList()
            }
        }
    }

    // Direct deep-link loading
    LaunchedEffect(initialTopicId) {
        initialTopicId?.substringBefore('#')?.toIntOrNull()?.let { topicId ->
            loadTopic(topicId, targetAnchor = initialTopicId.substringAfter('#', "").takeIf { it.isNotBlank() })
        }
    }

    // Search query monitoring
    LaunchedEffect(query) {
        if (query.length >= 2) {
            val list = mutableListOf<UtdTopicMetadata>()
            withContext(Dispatchers.IO) {
                val dbIndex = DatabaseManager.getUtdIndexDb(context)
                if (dbIndex != null) {
                    try {
                        dbIndex.rawQuery(
                            "SELECT topic_id, title FROM topic WHERE title LIKE ? ORDER BY title LIMIT 50",
                            arrayOf("%${query.trim()}%")
                        ).use { cursor ->
                            val idCol = cursor.getColumnIndex("topic_id")
                            val titleCol = cursor.getColumnIndex("title")
                            while (cursor.moveToNext()) {
                                list.add(
                                    UtdTopicMetadata(
                                        id = cursor.getInt(idCol),
                                        title = cursor.getString(titleCol) ?: "",
                                        section = "UpToDate Topic"
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("UtdScreen", "Search error", e)
                    }
                }
            }
            topicList = list
        } else if (!hasToc) {
            // Fallback browse when no hierarchical TOC is bundled: a flat A–Z slice of
            // the clinical library, so the tab opens onto content instead of an empty box.
            val list = mutableListOf<UtdTopicMetadata>()
            withContext(Dispatchers.IO) {
                DatabaseManager.getUtdIndexDb(context)?.rawQuery(
                    "SELECT topic_id, title FROM topic WHERE title IS NOT NULL " +
                        "AND title NOT LIKE 'Patient education%' ORDER BY title LIMIT 300",
                    null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex("topic_id")
                    val titleCol = cursor.getColumnIndex("title")
                    while (cursor.moveToNext()) {
                        list.add(
                            UtdTopicMetadata(
                                id = cursor.getInt(idCol),
                                title = cursor.getString(titleCol) ?: "",
                                section = "UpToDate Topic"
                            )
                        )
                    }
                }
            }
            topicList = list
        } else {
            topicList = emptyList()
        }
    }

    // Hierarchical TOC browse: load the children of the current node from utdtoc.db.
    // Leaf nodes carry a topicId (via TOCMap) and open the article; folders drill in.
    LaunchedEffect(currentParentId, readerState, query, hasToc) {
        if (!hasToc || readerState !is ReaderLoadState.Idle || query.length >= 2) return@LaunchedEffect
        val nodes = withContext(Dispatchers.IO) {
            val db = DatabaseManager.getUtdTocDb(context) ?: return@withContext emptyList()
            val list = mutableListOf<AmbossTOCNode>()
            val where = if (currentParentId == 0) "(t.parentId = 0 OR t.parentId IS NULL)" else "t.parentId = ?"
            val args = if (currentParentId == 0) null else arrayOf(currentParentId.toString())
            try {
                db.rawQuery(
                    "SELECT t.id, t.title, t.parentId, t.leaf, t.section, m.topicId " +
                        "FROM TOC t LEFT JOIN TOCMap m ON m.tocId = t.id " +
                        "WHERE $where ORDER BY t.leaf, t.title",
                    args
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val topicId = if (cursor.isNull(5)) null else cursor.getInt(5)
                        list.add(
                            AmbossTOCNode(
                                id = cursor.getInt(0),
                                name = cursor.getString(1) ?: "",
                                docId = topicId,             // leaf → UTD topic id; folder → null
                                section = cursor.getString(4),
                                parentId = if (cursor.isNull(2)) null else cursor.getInt(2),
                                leaf = cursor.getInt(3)
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e("UtdScreen", "TOC load error", e)
            }
            list
        }
        tocNodes = nodes
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        // Toolbar
        if (activeDocument == null) MedosTopBarCard(testTag = "utd-header") {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                title = {
                    Text(
                        text = when {
                            activeTopicId != null -> activeTopicTitle
                            currentParentId != 0 -> breadcrumbs.lastOrNull()?.second ?: "UpToDate"
                            else -> "UpToDate"
                        },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MedGreen
                    )
                },
                navigationIcon = {
                    if (readerState !is ReaderLoadState.Idle || (hasToc && currentParentId != 0)) {
                        IconButton(onClick = {
                            if (readerState is ReaderLoadState.Loading) {
                                readerState = cancelUtdReaderLoad(readerCoordinator, activeLoadToken)
                                activeLoadToken = null
                            } else if (activeTopicId != null) {
                                if (topicBackStack.isNotEmpty()) {
                                    val prev = topicBackStack.last()
                                    topicBackStack = topicBackStack.dropLast(1)
                                    scope.launch { loadTopic(prev, pushBack = false) }
                                } else readerState = ReaderLoadState.Idle
                            } else if (breadcrumbs.isNotEmpty()) {
                                val prev = breadcrumbs.last()
                                breadcrumbs = breadcrumbs.dropLast(1)
                                currentParentId = prev.first
                            } else {
                                currentParentId = 0
                            }
                        }) {
                            Icon(medosIcon(MedosIcon.Back, AppSettings.iconStyle), contentDescription = "Back", tint = MedGreen)
                        }
                    }
                },
                actions = {},
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = appCard
                )
            )
        }

        if (readerState is ReaderLoadState.Loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MedGreen)
            }
        } else if (activeDocument != null) {
            Column(Modifier.fillMaxSize()) {
                run {
                    ReaderChrome(
                        title = activeTopicTitle,
                        sourceLabel = "UpToDate",
                    currentSection = currentSection?.title.orEmpty(),
                        accent = MedGreen,
                        readingProgress = readingProgress,
                        outline = articleOutline,
                        expanded = expanded,
                        onOutlineClick = { item ->
                            outlineTarget = OutlineTarget(item.anchorId, (outlineTarget?.requestNonce ?: 0L) + 1L)
                        },
                        onBack = {
                            if (topicBackStack.isNotEmpty()) {
                                val previous = topicBackStack.last()
                                topicBackStack = topicBackStack.dropLast(1)
                                scope.launch { loadTopic(previous, pushBack = false) }
                            } else {
                                readerState = ReaderLoadState.Idle
                                topicBackStack = emptyList()
                            }
                        },
                        onSearch = { findOpen = true },
                        graphicsCount = relatedGraphics.size,
                        onGraphics = { graphicsOpen = true },
                        relatedSource = "utd",
                        relatedId = activeTopicId?.toString(),
                        onRelatedLink = onLinkClicked,
                        compactVisible = readerChromeVisible || findOpen,
                    )
                }
                if (findOpen) {
                    ReaderFindBar(
                        query = findQuery,
                        onQueryChange = { findQuery = it },
                        activeMatch = findActiveMatch,
                        totalMatches = findTotalMatches,
                        onPrevious = {
                            findNextRequest = ReaderFindNextRequest(false, (findNextRequest?.requestNonce ?: 0L) + 1L)
                        },
                        onNext = {
                            findNextRequest = ReaderFindNextRequest(true, (findNextRequest?.requestNonce ?: 0L) + 1L)
                        },
                        onClose = { findOpen = false; findQuery = "" },
                        accent = MedGreen,
                    )
                }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (expanded && articleOutline.isNotEmpty()) {
                        ReaderOutlinePane(
                            outline = articleOutline,
                            onOutlineClick = { item ->
                                outlineTarget = OutlineTarget(item.anchorId, (outlineTarget?.requestNonce ?: 0L) + 1L)
                            },
                            modifier = Modifier.width(240.dp).fillMaxHeight(),
                            currentAnchor = currentSection?.anchorId,
                        )
                    }
                    PersistedReaderWebView(
                        document = activeDocument,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        accentColor = "#4ADE80",
                        sourceClass = "utd-reader",
                        outlineTarget = outlineTarget,
                        findQuery = findQuery.takeIf { findOpen },
                        findNextRequest = findNextRequest,
                        onFindResultChanged = { active, total ->
                            findActiveMatch = active
                            findTotalMatches = total
                        },
                        onReadingProgressChanged = { readingProgress = it },
                        onChromeVisibilityChanged = { readerChromeVisible = it },
                        onSectionChanged = { currentSection = it },
                        onTermClicked = onTermClicked,
                        onLinkClicked = { handleUtdUrl(it) },
                    )
                }
            }
        } else if (readerState is ReaderLoadState.Error) {
            val error = readerState as ReaderLoadState.Error
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error.message, color = appTextSecondary)
                    if (error.contentSettings) ContentPasswordAction()
                    Button(onClick = { scope.launch { loadTopic(error.request.id.toInt()) } }) { Text("Retry") }
                }
            }
        } else {
            // Search / List View
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search clinical topics...", color = appTextSecondary) },
                    leadingIcon = { Icon(medosIcon(MedosIcon.Search, AppSettings.iconStyle), contentDescription = null, tint = MedGreen) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(medosIcon(MedosIcon.Close, AppSettings.iconStyle), contentDescription = null, tint = appTextSecondary)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MedGreen,
                        unfocusedBorderColor = appBorder,
                        focusedContainerColor = appCard,
                        unfocusedContainerColor = appCard
                    ),
                    singleLine = true
                )

                if (breadcrumbs.isNotEmpty() && query.length < 2) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = breadcrumbs.joinToString("  ›  ") { it.second },
                        color = appTextSecondary,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                val showToc = hasToc && query.length < 2
                if (showToc) {
                    // Hierarchical specialty → topic browse from utdtoc.db.
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tocNodes) { node ->
                            TOCNodeCard(node = node, onClick = {
                                val topicId = node.docId
                                if (topicId != null && topicId > 0) {
                                    scope.launch { loadTopic(topicId, node.name) }
                                } else {
                                    breadcrumbs = breadcrumbs + Pair(currentParentId, node.name)
                                    currentParentId = node.id
                                }
                            })
                        }
                    }
                } else if (topicList.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            medosIcon(MedosIcon.Search, AppSettings.iconStyle),
                            contentDescription = null,
                            tint = appCardInset,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Search the UpToDate clinical database",
                            color = appTextSecondary,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(topicList) { topic ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    scope.launch { loadTopic(topic.id, topic.title) }
                                },
                                colors = CardDefaults.cardColors(containerColor = appCard),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(4.dp, 24.dp).background(MedGreen, RoundedCornerShape(2.dp))
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(
                                        text = topic.title,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = appOnSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (graphicsOpen && activeDocument != null) {
        ModalBottomSheet(
            onDismissRequest = { graphicsOpen = false },
            containerColor = appCard,
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp)) {
                Text(
                    "Graphics (${relatedGraphics.size})",
                    color = appOnSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    relatedGraphics.groupBy { it.group }.forEach { (group, entries) ->
                        item(key = "group-$group") {
                            Text(
                                group.lowercase().replaceFirstChar(Char::titlecase),
                                color = MedGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                            )
                        }
                        items(entries, key = { "${it.group}-${it.id}" }) { graphic ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        graphicsOpen = false
                                        scope.launch { loadGraphic(graphic.id) }
                                    },
                                color = appCardInset,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    Text(graphic.title, color = appOnSurface, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        listOf(graphic.label, graphic.subtype.removePrefix("graphic_").replace('_', ' '))
                                            .filter(String::isNotBlank)
                                            .joinToString(" · "),
                                        color = appTextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val graphicHtml = activeGraphicHtml
    if (graphicHtml != null) {
        Dialog(
            onDismissRequest = { activeGraphicHtml = null; activeGraphicTitle = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = appBg) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeGraphicTitle ?: "UpToDate graphic",
                            color = MedGreen,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { activeGraphicHtml = null; activeGraphicTitle = null }) {
                            Icon(medosIcon(MedosIcon.Close, AppSettings.iconStyle), contentDescription = "Close full-screen graphic", tint = appOnSurface)
                        }
                    }
                    MedOSWebView(
                        htmlContent = graphicHtml,
                        modifier = Modifier.fillMaxSize(),
                        baseUrl = utdBaseUrl,
                        accentColor = "#4ADE80",
                        sourceClass = "utd-graphic",
                        onTermClicked = onTermClicked,
                        onLinkClicked = { handleUtdUrl(it) }
                    )
                }
            }
        }
    }

    activeGraphicImageUrl?.let { imageUrl ->
        ReaderImageDialog(
            imageUrl = imageUrl,
            title = activeGraphicTitle ?: "UpToDate graphic",
            caption = activeGraphicCaption,
            baseUrl = utdBaseUrl,
            accentColor = "#4ADE80",
            onDismiss = {
                activeGraphicImageUrl = null
                activeGraphicCaption = ""
                activeGraphicTitle = null
            },
        )
    }
}
