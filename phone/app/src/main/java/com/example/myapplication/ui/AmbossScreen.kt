package com.example.myapplication.ui

import com.example.myapplication.data.contentCell
import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.ContentFailure
import androidx.compose.runtime.collectAsState
import com.example.myapplication.data.AppLog as Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.myapplication.data.AppSettings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.crypto.AmbossCrypto
import com.example.myapplication.data.AmbossTOCNode
import com.example.myapplication.data.ArticleOutline
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.ReaderDocument
import com.example.myapplication.data.ReaderLoadCoordinator
import com.example.myapplication.data.ReaderLoadState
import com.example.myapplication.data.ReaderLoadToken
import com.example.myapplication.data.ReaderRequest
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmbossScreen(
    initialDocId: String?,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    onReaderActiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val passwords = remember(context) { context.contentCredentials() }
    val passwordStatus by passwords.status.collectAsState()
    var renderedRevision by remember { mutableLongStateOf(passwordStatus.revision) }
    var currentParentId by remember { mutableStateOf(0) }
    var breadcrumbs by remember { mutableStateOf(listOf<Pair<Int, String>>()) }
    var tocList by remember { mutableStateOf<List<AmbossTOCNode>>(emptyList()) }
    val readerCoordinator = remember { ReaderLoadCoordinator() }
    var readerState by remember { mutableStateOf<ReaderLoadState>(ReaderLoadState.Idle) }
    var activeLoadToken by remember { mutableStateOf<ReaderLoadToken?>(null) }
    val activeDocument = (readerState as? ReaderLoadState.Content)?.document.takeIf { renderedRevision == passwordStatus.revision }
    val currentOnReaderActiveChange by rememberUpdatedState(onReaderActiveChange)
    val activeDocId = activeDocument?.id?.toIntOrNull()
    val activeDocTitle = activeDocument?.title.orEmpty()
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
    var isBrowsingLoading by remember { mutableStateOf(false) }
    var docBackStack by remember { mutableStateOf<List<Int>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var viewerImageUrl by remember { mutableStateOf<String?>(null) }
    var viewerImageTitle by remember { mutableStateOf("Figure") }
    var viewerImageCaption by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val expanded = LocalConfiguration.current.screenWidthDp >= 840
    val ambossBaseUrl = remember(context) {
        "file://${DatabaseManager.getSourceDir(context, "amboss").absolutePath}/"
    }

    LaunchedEffect(readerState !is ReaderLoadState.Idle) {
        currentOnReaderActiveChange(readerState !is ReaderLoadState.Idle)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnReaderActiveChange(false) }
    }

    fun openImage(raw: String, title: String = "Figure", caption: String = "") {
        // Keep data:image;base64 payloads intact — URLDecoder would corrupt '+' bytes.
        // Prefer Images/big_* paths (desktop hydrate) over embedded thumbs.
        val cleaned = stripMedosImagePrefix(raw)
        viewerImageUrl = if (cleaned.startsWith("data:", ignoreCase = true)) {
            cleaned
        } else {
            val decoded = runCatching { URLDecoder.decode(cleaned, "UTF-8") }.getOrDefault(cleaned)
                .replace(Regex("""(?i)(^|[/\\])thumb_"""), "$1big_")
                .replace(Regex("""(?i)(^|[/\\])small_"""), "$1big_")
            resolveReaderMediaUrl(ambossBaseUrl, decoded)
        }
        viewerImageTitle = title.ifBlank { "Figure" }
        viewerImageCaption = caption.trim()
    }

    suspend fun loadDoc(docId: Int, pushBack: Boolean = false) {
        val expectedRevision = passwords.status.value.revision
        val previousDocId = activeDocId
        val token = readerCoordinator.begin(ReaderRequest(ReaderSource.AMBOSS, docId.toString()))
        activeLoadToken = token
        readerState = readerCoordinator.state
        try {
            val document = withContext(Dispatchers.IO) {
                val db = DatabaseManager.getAmbossDb(context) ?: return@withContext null
                readAmbossDocument(db, docId, ambossBaseUrl, passwords)
            }
            passwords.current(expectedRevision) {
                renderedRevision = expectedRevision
                if (document == null) {
                    readerCoordinator.fail(token, "Article unavailable offline")
                } else if (readerCoordinator.complete(token, document)) {
                    outlineTarget = null
                    if (pushBack) previousDocId?.let { docBackStack = docBackStack + it }
                    com.example.myapplication.data.RecentsStore.record(
                        context, com.example.myapplication.data.SearchSource.AMBOSS,
                        docId.toString(), document.title, "AMBOSS • Article"
                    )
                }
            }
        } catch (failure: ContentFailure) {
            readerCoordinator.fail(token, failure.message.orEmpty(), failure.settingsAction)
        } catch (cancelled: CancellationException) {
            readerCoordinator.cancel(token)
            throw cancelled
        } catch (error: Exception) {
            Log.e("AmbossScreen", "Article load error", error)
            readerCoordinator.fail(token, "Unable to load article. Retry.")
        } finally {
            if (activeLoadToken === token) activeLoadToken = null
            readerState = readerCoordinator.state
        }
    }

    LaunchedEffect(passwordStatus.revision) {
        if (renderedRevision != passwordStatus.revision) {
            renderedRevision = passwordStatus.revision
            viewerImageUrl = null
            val request = when (val state = readerState) {
                is ReaderLoadState.Content -> state.request
                is ReaderLoadState.Loading -> state.request
                is ReaderLoadState.Error -> state.request
                ReaderLoadState.Idle -> null
            }
            request?.id?.toIntOrNull()?.let { loadDoc(it) }
        }
    }

    fun goBackInAmboss() {
        if (readerState is ReaderLoadState.Loading) {
            activeLoadToken?.let(readerCoordinator::cancel)
            activeLoadToken = null
            readerState = readerCoordinator.state
        } else if (activeDocId != null) {
            val previous = docBackStack.lastOrNull()
            if (previous != null) {
                docBackStack = docBackStack.dropLast(1)
                scope.launch { loadDoc(previous) }
            } else {
                readerState = ReaderLoadState.Idle
            }
        } else if (breadcrumbs.isNotEmpty()) {
            val prev = breadcrumbs.last()
            breadcrumbs = breadcrumbs.dropLast(1)
            currentParentId = prev.first
        } else if (readerState is ReaderLoadState.Error) {
            readerState = ReaderLoadState.Idle
        }
    }

    suspend fun resolveAmbossDocId(url: String): Int? {
        val direct = Regex("""(?:amboss://|/article/|article=|doc=)(\d+)""")
            .find(url)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (direct != null) return direct

        val path = url
            .substringBefore('#')
            .substringBefore('?')
            .removePrefix(ambossBaseUrl)
            .removePrefix("file://")
            .trimStart('/')
        if (path.isBlank() || !path.endsWith(".html")) return null

        return withContext(Dispatchers.IO) {
            val db = DatabaseManager.getAmbossDb(context) ?: return@withContext null
            db.rawQuery(
                "SELECT id FROM Docs WHERE path = ? OR path LIKE ? LIMIT 1",
                arrayOf(path, "%$path")
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else null
            }
        }
    }

    LaunchedEffect(initialDocId) {
        if (!initialDocId.isNullOrEmpty() && initialDocId.all { it.isDigit() }) {
            docBackStack = emptyList()
            loadDoc(initialDocId.toInt())
        }
    }

    LaunchedEffect(currentParentId, readerState) {
        if (readerState is ReaderLoadState.Idle) {
            isBrowsingLoading = true
            try {
                val loaded = withContext(Dispatchers.IO) {
                val list = mutableListOf<AmbossTOCNode>()
                val db = DatabaseManager.getAmbossDb(context)
                if (db != null) {
                    try {
                        db.rawQuery(
                            "SELECT id, name, docId, section, parentId, leaf FROM TOC WHERE parentId = ? ORDER BY name",
                            arrayOf(currentParentId.toString())
                        ).use { cursor ->
                            val idCol = cursor.getColumnIndex("id")
                            val nameCol = cursor.getColumnIndex("name")
                            val docIdCol = cursor.getColumnIndex("docId")
                            val sectionCol = cursor.getColumnIndex("section")
                            val parentIdCol = cursor.getColumnIndex("parentId")
                            val leafCol = cursor.getColumnIndex("leaf")
                            while (cursor.moveToNext()) {
                                list.add(
                                    AmbossTOCNode(
                                        id = cursor.getInt(idCol),
                                        name = cursor.getString(nameCol) ?: "",
                                        docId = if (cursor.isNull(docIdCol)) null else cursor.getInt(docIdCol),
                                        section = cursor.getString(sectionCol),
                                        parentId = if (cursor.isNull(parentIdCol)) null else cursor.getInt(parentIdCol),
                                        leaf = cursor.getInt(leafCol)
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("AmbossScreen", "Error loading TOC", e)
                    }
                }
                list
            }
                tocList = loaded
            } finally {
                isBrowsingLoading = false
            }
        }
    }

    // Title search across all AMBOSS articles (so users can jump straight to an
    // article instead of drilling the TOC hierarchy).
    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.length < 2) { searchResults = emptyList(); return@LaunchedEffect }
        searchResults = withContext(Dispatchers.IO) {
            val out = mutableListOf<Pair<Int, String>>()
            val db = DatabaseManager.getAmbossDb(context) ?: return@withContext out
            try {
                db.rawQuery(
                    "SELECT MIN(id), title FROM Docs WHERE title LIKE ? GROUP BY title ORDER BY CASE WHEN title LIKE ? THEN 0 ELSE 1 END, length(title) LIMIT 60",
                    arrayOf("%$q%", "$q%")
                ).use { c -> while (c.moveToNext()) out.add(c.getInt(0) to (c.getString(1) ?: "")) }
            } catch (e: Exception) { Log.e("AmbossScreen", "search failed", e) }
            out
        }
    }

    BackHandler(enabled = viewerImageUrl != null || readerState !is ReaderLoadState.Idle || currentParentId != 0) {
        if (viewerImageUrl != null) {
            viewerImageUrl = null
        } else {
            goBackInAmboss()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        if (activeDocument == null) MedosTopBarCard(testTag = "amboss-header") {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                title = {
                    Text(
                        text = if (activeDocId != null) activeDocTitle else "AMBOSS",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MedTeal
                    )
                },
                navigationIcon = {
                    if (readerState !is ReaderLoadState.Idle || currentParentId != 0) {
                        IconButton(onClick = { goBackInAmboss() }) {
                            Icon(medosIcon(MedosIcon.Back, AppSettings.iconStyle), contentDescription = "Back", tint = MedTeal)
                        }
                    }
                },
                actions = {},
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appCard)
            )
        }

        if (readerState is ReaderLoadState.Loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MedTeal)
            }
        } else if (activeDocument != null) {
            Column(Modifier.fillMaxSize()) {
                ReaderChrome(
                    title = activeDocTitle,
                    sourceLabel = "AMBOSS",
                    currentSection = currentSection?.title.orEmpty(),
                    accent = MedTeal,
                    readingProgress = readingProgress,
                    outline = articleOutline,
                    expanded = expanded,
                    onOutlineClick = { item ->
                        outlineTarget = OutlineTarget(item.anchorId, (outlineTarget?.requestNonce ?: 0L) + 1L)
                    },
                    onBack = { goBackInAmboss() },
                    onSearch = { findOpen = true },
                    relatedSource = "amboss",
                    relatedId = activeDocId?.toString(),
                    onRelatedLink = onLinkClicked,
                    compactVisible = readerChromeVisible || findOpen,
                )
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
                        accent = MedTeal,
                    )
                }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (expanded) {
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
                        accentColor = "#2DD4BF",
                        sourceClass = "amboss-reader",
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
                        onImageClicked = { url, title, caption -> openImage(url, title, caption) },
                        onLinkClicked = { url ->
                            if (url.startsWith("#")) {
                                outlineTarget = OutlineTarget(url.drop(1), (outlineTarget?.requestNonce ?: 0L) + 1L)
                                return@PersistedReaderWebView
                            }
                            if (isReaderImageUrl(url)) {
                                openImage(url)
                                return@PersistedReaderWebView
                            }
                            scope.launch {
                                val nextDocId = resolveAmbossDocId(url)
                                if (nextDocId != null) {
                                    loadDoc(nextDocId, pushBack = true)
                                } else if (url.startsWith("file://") && isReaderImageUrl(url)) {
                                    openImage(url)
                                } else {
                                    onLinkClicked(url)
                                }
                            }
                        },
                    )
                }
            }
        } else if (readerState is ReaderLoadState.Error) {
            val error = readerState as ReaderLoadState.Error
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error.message, color = appTextSecondary)
                    if (error.contentSettings) ContentPasswordAction()
                    Button(onClick = { scope.launch { loadDoc(error.request.id.toInt()) } }) { Text("Retry") }
                }
            }
        } else if (isBrowsingLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MedTeal)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search AMBOSS articles...", color = appTextSecondary) },
                    leadingIcon = { Icon(medosIcon(MedosIcon.Search, AppSettings.iconStyle), contentDescription = null, tint = MedTeal) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(medosIcon(MedosIcon.Close, AppSettings.iconStyle), contentDescription = null, tint = appTextSecondary)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MedTeal, unfocusedBorderColor = appBorder,
                        focusedContainerColor = appCard, unfocusedContainerColor = appCard
                    ),
                    singleLine = true
                )

                if (searchQuery.trim().length >= 2) {
                    if (searchResults.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("No AMBOSS articles match “${searchQuery.trim()}”", color = appTextSecondary)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(searchResults) { (docId, title) ->
                                TOCNodeCard(
                                    node = AmbossTOCNode(id = docId, name = title, docId = docId, section = null, parentId = null, leaf = 1),
                                    onClick = { docBackStack = emptyList(); scope.launch { loadDoc(docId) } }
                                )
                            }
                        }
                    }
                } else if (tocList.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("No AMBOSS entries found here", color = appTextSecondary)
                            Button(
                                onClick = { breadcrumbs = emptyList(); currentParentId = 0 },
                                colors = ButtonDefaults.buttonColors(containerColor = MedTeal)
                            ) {
                                Text("Back to AMBOSS root", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tocList) { node ->
                            TOCNodeCard(node = node, onClick = {
                                if (node.docId != null && node.docId > 0) {
                                    docBackStack = emptyList()
                                    scope.launch { loadDoc(node.docId) }
                                } else {
                                    breadcrumbs = breadcrumbs + Pair(currentParentId, node.name)
                                    currentParentId = node.id
                                }
                            })
                        }
                    }
                }
            }
        }
    }

    viewerImageUrl?.let { url ->
        ReaderImageDialog(
            imageUrl = url,
            title = viewerImageTitle,
            caption = viewerImageCaption,
            baseUrl = ambossBaseUrl,
            accentColor = "#2DD4BF",
            onDismiss = {
                viewerImageUrl = null
                viewerImageCaption = ""
            }
        )
    }
}

@Composable
fun TOCNodeCard(node: AmbossTOCNode, onClick: () -> Unit) {
    val isArticle = node.docId != null && node.docId > 0
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = appCard),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isArticle) medosIcon(MedosIcon.File, AppSettings.iconStyle) else medosIcon(MedosIcon.Folder, AppSettings.iconStyle),
                contentDescription = null,
                tint = if (isArticle) MedTeal else appTextSecondary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = node.name,
                fontSize = 15.sp,
                fontWeight = if (isArticle) FontWeight.Medium else FontWeight.Normal,
                color = appOnSurface,
                modifier = Modifier.weight(1f)
            )
            if (!isArticle) {
                Icon(medosIcon(MedosIcon.ChevronRight, AppSettings.iconStyle), null, tint = appCardInset, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Keep inline thumbs for reading. Rewrite data-source paths so clicks can open
 * full-res Images/big_* files; strip stock scripts that would replace thumb src.
 */
private fun sanitizeAmbossHtml(html: String): String {
    var out = html
        .replace("src=\"images/", "src=\"Images/")
        .replace("src='images/", "src='Images/")
        .replace("href=\"images/", "href=\"Images/")
        .replace("href='images/", "href='Images/")
        .replace("src=\"../images/", "src=\"Images/")
        .replace("src=\"../Images/", "src=\"Images/")
        .replace("href=\"../images/", "href=\"Images/")
        .replace("href=\"../Images/", "href=\"Images/")
        // Preserve data-source as a file path for fullscreen (do not hydrate into src).
        .replace("data-source=\"../Images/", "data-source=\"Images/")
        .replace("data-source='../Images/", "data-source='Images/")
        .replace("data-source=\"../images/", "data-source=\"Images/")
        .replace("data-source='../images/", "data-source='Images/")
        .replace(Regex("""(?i)data-source="(?:thumb_|small_)"""), "data-source=\"big_")
        .replace(Regex("""(?i)data-source='(?:thumb_|small_)"""), "data-source='big_")

    val scriptRe = Regex("(?is)<script\\b[^>]*>.*?</script>")
    out = scriptRe.replace(out) { m ->
        val body = m.value
        when {
            "data-learningcard-id" in body && "document.location" in body -> ""
            "data-source" in body && "img.setAttribute('src'" in body -> ""
            "data-source" in body && "setAttribute(\"src\"" in body -> ""
            else -> body
        }
    }
    return out
}

internal fun readAmbossDocument(db: android.database.sqlite.SQLiteDatabase, docId: Int, baseUrl: String,
    passwords: com.example.myapplication.crypto.ContentAccess): ReaderDocument? =
    db.rawQuery("SELECT title FROM Docs WHERE id = ?", arrayOf(docId.toString())).use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val title = cursor.getString(cursor.getColumnIndexOrThrow("title")) ?: "AMBOSS Article"
        val docEnc = db.contentCell("Docs", "doc", "id", docId.toString()) ?: return@use null
        val html = sanitizeAmbossHtml(AmbossCrypto.decryptDoc(docId, docEnc, passwords))
        ReaderDocument(docId.toString(), title, html, ArticleOutline.fromHtmlHeadings(html), baseUrl, ReaderSource.AMBOSS)
    }
