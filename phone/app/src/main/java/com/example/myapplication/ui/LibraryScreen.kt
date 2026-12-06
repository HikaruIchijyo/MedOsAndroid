package com.example.myapplication.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.pdf.Highlight
import androidx.pdf.PdfDocument
import androidx.pdf.PdfRect
import androidx.pdf.SandboxedPdfLoader
import androidx.pdf.compose.PdfViewer
import androidx.pdf.compose.PdfViewerState
import androidx.pdf.selection.model.TextSelection
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.PdfBookEngine
import com.example.myapplication.data.ReaderHighlight
import com.example.myapplication.data.ReaderHighlightsStore
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.ui.theme.MedCyan
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder

private data class BookChapter(
    val title: String,
    val page: Int,
    val depth: Int,
    val hierarchy: String
)

/** One page of in-book search hits (count + snippet around the first hit). */
private data class BookSearchHit(val page: Int, val count: Int, val snippet: String)

internal enum class LibraryBackTarget {
    RESULTS_SHEET,
    TEXT_SHEET,
    INDEX_SHEET,
    SEARCH_BAR,
    IMMERSIVE,
    BOOK
}

/** Resolves reader-local Back before navigation leaves the Library destination. */
internal fun libraryBackTarget(
    resultsSheetVisible: Boolean,
    textSheetVisible: Boolean,
    indexSheetVisible: Boolean,
    searchBarVisible: Boolean,
    immersive: Boolean,
    bookOpen: Boolean
): LibraryBackTarget? = when {
    resultsSheetVisible -> LibraryBackTarget.RESULTS_SHEET
    textSheetVisible -> LibraryBackTarget.TEXT_SHEET
    indexSheetVisible -> LibraryBackTarget.INDEX_SHEET
    searchBarVisible -> LibraryBackTarget.SEARCH_BAR
    immersive -> LibraryBackTarget.IMMERSIVE
    bookOpen -> LibraryBackTarget.BOOK
    else -> null
}

// Amber, semi-transparent — search-match highlight drawn by PdfView.
private const val SEARCH_HIGHLIGHT_COLOR = 0x59F59E0B
private const val SAVED_HIGHLIGHT_COLOR = 0x55FDE68AL
private const val NOTE_HIGHLIGHT_COLOR = 0x66F59E0BL

internal fun libraryReaderFocused(bookOpen: Boolean, immersive: Boolean): Boolean = bookOpen || immersive

/** Publishes app-navigation focus separately from Android system-bar fullscreen. */
@Composable
internal fun LibraryReaderFocusEffect(bookOpen: Boolean, immersive: Boolean, onFocusChange: (Boolean) -> Unit) {
    val currentOnFocusChange by rememberUpdatedState(onFocusChange)
    val focused = libraryReaderFocused(bookOpen, immersive)
    LaunchedEffect(focused) {
        currentOnFocusChange(focused)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnFocusChange(false) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    initialBookPath: String?,
    initialPage: Int?,
    onOpenFirstAid: () -> Unit = {},
    onManageStorage: () -> Unit = {},
    onSearchMedOS: (String) -> Unit = {},
    onImmersiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("medos_library_prefs", Context.MODE_PRIVATE) }
    val libraryDir = remember {
        DatabaseManager.getLibraryBooksDir(context).also { if (!it.exists()) it.mkdirs() }
    }
    val pdfLoader = remember { SandboxedPdfLoader(context) }

    var pdfFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var pdfDocument by remember { mutableStateOf<PdfDocument?>(null) }
    // Non-null when the selected PDF failed to open (corrupt / password-protected /
    // missing) — the reader shows an error card instead of an endless spinner.
    var openError by remember { mutableStateOf<String?>(null) }
    val pdfState = remember(selectedFile?.absolutePath) { PdfViewerState() }
    var pageCount by remember { mutableIntStateOf(0) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var pageInputText by remember { mutableStateOf("1") }
    var showIndexSheet by remember { mutableStateOf(false) }
    var immersive by remember { mutableStateOf(false) }
    var chapters by remember { mutableStateOf<List<BookChapter>>(emptyList()) }
    var chapterQuery by remember { mutableStateOf("") }

    // In-book text search (androidx.pdf searchDocument + on-page highlights)
    var showSearchBar by remember(selectedFile?.absolutePath) { mutableStateOf(false) }
    var bookQuery by remember(selectedFile?.absolutePath) { mutableStateOf("") }
    var searchResults by remember(selectedFile?.absolutePath) { mutableStateOf<List<BookSearchHit>>(emptyList()) }
    var searchScanned by remember(selectedFile?.absolutePath) { mutableIntStateOf(-1) } // -1 idle, pageCount done
    var activeHitIndex by remember(selectedFile?.absolutePath) { mutableIntStateOf(-1) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var showResultsSheet by remember { mutableStateOf(false) }

    // Page-text sheet (select / copy / send to global search)
    var showTextSheet by remember { mutableStateOf(false) }

    // Local reader notes/highlights for this PDF (persisted by file path key).
    var pdfHighlights by remember(selectedFile?.absolutePath) { mutableStateOf(emptyList<ReaderHighlight>()) }
    var searchHighlightRects by remember(selectedFile?.absolutePath) { mutableStateOf<List<Highlight>>(emptyList()) }

    fun closeCurrentDocument() {
        searchJob?.cancel()
        runCatching { pdfDocument?.close() }
        pdfDocument = null
        pageCount = 0
    }

    fun resolveBookPath(value: String): File? {
        val cleaned = value.substringBefore("?").substringBefore("#")
        val decoded = runCatching { URLDecoder.decode(cleaned, "UTF-8") }.getOrDefault(cleaned)
        val direct = File(decoded)
        if (direct.exists()) return direct
        val candidates = listOf(
            File(libraryDir, decoded),
            File(libraryDir.parentFile ?: libraryDir, decoded),
            File(DatabaseManager.getDataDir(context), decoded)
        )
        candidates.firstOrNull { it.exists() }?.let { return it }
        return pdfFiles.firstOrNull { file ->
            file.name.equals(decoded, ignoreCase = true) ||
                file.nameWithoutExtension.equals(decoded, ignoreCase = true) ||
                file.absolutePath.replace('\\', '/').endsWith(decoded.replace('\\', '/'), ignoreCase = true)
        }
    }

    fun refreshPdfList() {
        pdfFiles = if (libraryDir.exists()) {
            libraryDir.walkTopDown()
                .maxDepth(5)
                .filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
                .sortedWith(compareBy<File> { it.parentFile?.name ?: "" }.thenBy { it.name })
                .toList()
        } else {
            emptyList()
        }
    }

    fun jumpToPage(page: Int) {
        scope.launch { pdfState.scrollToPage(page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))) }
    }

    fun gotoHit(index: Int) {
        if (searchResults.isEmpty()) return
        val idx = ((index % searchResults.size) + searchResults.size) % searchResults.size
        activeHitIndex = idx
        jumpToPage(searchResults[idx].page)
    }

    fun applyPdfHighlights(search: List<Highlight>, saved: List<ReaderHighlight>) {
        val doc = pdfDocument ?: run {
            pdfState.setHighlights(search)
            return
        }
        val noteHighlights = mutableListOf<Highlight>()
        val byPage = saved.filter { it.page >= 0 && it.text.isNotBlank() }.groupBy { it.page }
        // Best-effort: mark noted pages by reusing search-hit rect lookup is expensive; instead
        // keep a lightweight page-level marker by highlighting nothing here and rely on sheet/jump.
        // (Text-rect lookup for arbitrary saved snippets is done in search path; skip heavy scan.)
        // We still merge any search highlights and keep saved list for jump/list UI.
        pdfState.setHighlights(search + noteHighlights)
        // Opportunistically try to mark saved highlights by searching their text on their page.
        if (byPage.isEmpty()) return
        scope.launch {
            val found = mutableListOf<Highlight>()
            for ((page, items) in byPage) {
                if (page < 0 || page >= doc.pageCount) continue
                for (h in items.take(10)) {
                    val needle = h.text.trim().take(80)
                    if (needle.length < 3) continue
                    val matches = withContext(Dispatchers.IO) {
                        runCatching { doc.searchDocument(needle, page until (page + 1)) }.getOrNull()
                    } ?: continue
                    for (i in 0 until matches.size()) {
                        val pageMatches = matches.valueAt(i)
                        pageMatches.forEach { m ->
                            m.bounds.firstOrNull()?.let { r ->
                                found.add(Highlight(PdfRect(page, r), if (h.hasNote) NOTE_HIGHLIGHT_COLOR else SAVED_HIGHLIGHT_COLOR))
                            }
                        }
                        if (found.isNotEmpty()) break
                    }
                }
            }
            if (found.isNotEmpty()) pdfState.setHighlights(search + found)
        }
    }

    fun startBookSearch(query: String) {
        searchJob?.cancel()
        searchHighlightRects = emptyList()
        applyPdfHighlights(emptyList(), pdfHighlights)
        searchResults = emptyList()
        activeHitIndex = -1
        val trimmed = query.trim()
        val doc = pdfDocument
        if (trimmed.length < 2 || doc == null) {
            searchScanned = -1
            applyPdfHighlights(emptyList(), pdfHighlights)
            return
        }
        searchScanned = 0
        searchJob = scope.launch {
            val hits = mutableListOf<BookSearchHit>()
            val highlights = mutableListOf<Highlight>()
            val total = doc.pageCount
            val chunk = 96
            var from = 0
            try {
                while (from < total && isActive && hits.size < 400) {
                    val range = from until minOf(from + chunk, total)
                    val matches = withContext(Dispatchers.IO) {
                        runCatching { doc.searchDocument(trimmed, range) }.getOrNull()
                    }
                    if (matches != null) {
                        for (i in 0 until matches.size()) {
                            val page = matches.keyAt(i)
                            val pageMatches = matches.valueAt(i)
                            if (pageMatches.isEmpty()) continue
                            val pageText = withContext(Dispatchers.IO) {
                                runCatching {
                                    doc.getPageContent(page)?.textContents?.joinToString("\n") { it.text }
                                }.getOrNull().orEmpty()
                            }
                            val at = pageMatches.first().textStartIndex.coerceIn(0, (pageText.length - 1).coerceAtLeast(0))
                            val snippet = if (pageText.isNotEmpty()) {
                                val s = (at - 44).coerceAtLeast(0)
                                val e = (at + trimmed.length + 44).coerceAtMost(pageText.length)
                                buildString {
                                    if (s > 0) append("…")
                                    append(pageText.substring(s, e).replace(Regex("\\s+"), " ").trim())
                                    if (e < pageText.length) append("…")
                                }
                            } else ""
                            hits.add(BookSearchHit(page, pageMatches.size, snippet))
                            pageMatches.forEach { m ->
                                m.bounds.forEach { r ->
                                    highlights.add(Highlight(PdfRect(page, r), SEARCH_HIGHLIGHT_COLOR))
                                }
                            }
                        }
                        searchResults = hits.toList()
                        searchHighlightRects = highlights.toList()
                        applyPdfHighlights(searchHighlightRects, pdfHighlights)
                    }
                    searchScanned = range.last + 1
                    from += chunk
                }
            } finally {
                searchScanned = total
            }
            if (hits.isNotEmpty()) gotoHit(0) else applyPdfHighlights(searchHighlightRects, pdfHighlights)
        }
    }

    LibraryReaderFocusEffect(selectedFile != null, immersive, onImmersiveChange)

    // Fullscreen controls Android system bars independently of app navigation.
    DisposableEffect(immersive, view) {
        val activity = context.findActivity()
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (immersive) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(Unit) {
        refreshPdfList()
    }

    LaunchedEffect(initialBookPath, initialPage, pdfFiles) {
        val file = when {
            !initialBookPath.isNullOrBlank() -> resolveBookPath(initialBookPath)
            initialPage != null -> pdfFiles.firstOrNull {
                it.name.contains("first", ignoreCase = true) && it.name.contains("aid", ignoreCase = true)
            } ?: pdfFiles.firstOrNull()
            else -> null
        }
        if (file != null) selectedFile = file
    }

    // Open the selected book: load the document, then the chapter index
    // (curated DB first, the PDF's own outline as fallback — via pdfium).
    LaunchedEffect(selectedFile) {
        closeCurrentDocument()
        val file = selectedFile
        chapters = emptyList()
        openError = null
        pdfHighlights = emptyList()
        if (file != null && !file.exists()) {
            openError = "This book isn't on the device. Re-download it from your desktop on the same Wi-Fi, or re-import the data bundle."
        } else if (file != null) {
            pdfHighlights = ReaderHighlightsStore.read(context, ReaderSource.LIBRARY_PDF, file.absolutePath)
            try {
                val doc = withContext(Dispatchers.IO) {
                    pdfLoader.openDocument(Uri.fromFile(file))
                }
                pdfDocument = doc
                pageCount = doc.pageCount
                com.example.myapplication.data.RecentsStore.record(
                    context, com.example.myapplication.data.SearchSource.BOOKS,
                    file.name, file.nameWithoutExtension, "Library • PDF"
                )
                chapters = withContext(Dispatchers.IO) {
                    loadBookChapters(context, file).ifEmpty {
                        runCatching {
                            PdfBookEngine.open(context, file)?.use { engine ->
                                engine.outline().map { BookChapter(it.title, it.page, it.depth, "") }
                            }
                        }.getOrNull() ?: emptyList()
                    }
                }
                // Restore position once the viewer has content: deep-linked page wins,
                // otherwise the last page read in this book.
                val savedPage = prefs.getInt(file.pagePrefKey(), 0)
                val target = (initialPage?.minus(1) ?: savedPage).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
                if (target > 0) {
                    snapshotFlow { pdfState.visiblePagesCount }.first { it > 0 }
                    pdfState.scrollToPage(target)
                }
                applyPdfHighlights(emptyList(), pdfHighlights)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("LibraryScreen", "Error opening PDF ${file.name}", e)
                closeCurrentDocument()
                openError = "This PDF could not be opened — it may be corrupt or password-protected. Try re-copying or re-downloading it."
            }
        }
    }

    // Track + persist the reading position.
    LaunchedEffect(pdfDocument, selectedFile) {
        if (pdfDocument == null) return@LaunchedEffect
        snapshotFlow { pdfState.firstVisiblePage }
            .distinctUntilChanged()
            .collect { page ->
                if (pageCount > 0) {
                    currentPageIndex = page.coerceIn(0, pageCount - 1)
                    pageInputText = (currentPageIndex + 1).toString()
                    selectedFile?.let { prefs.edit().putInt(it.pagePrefKey(), currentPageIndex).apply() }
                }
            }
    }

    DisposableEffect(Unit) {
        onDispose { closeCurrentDocument() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        if (selectedFile == null) {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                title = {
                    Text(
                        text = "Library",
                        color = MedCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appSurface)
            )
            LibraryList(
                files = pdfFiles,
                libraryDir = libraryDir,
                onOpen = { selectedFile = it },
                onOpenFirstAid = onOpenFirstAid,
                onManageStorage = onManageStorage
            )
        } else {
            val doc = pdfDocument
            val loading = doc == null || pageCount == 0

            // ── Single compact reader bar. Search mode REPLACES it (no stacking). ──
            if (!immersive && openError == null) {
                if (showSearchBar && !loading) {
                    ReaderSearchRow(
                        query = bookQuery,
                        onQueryChange = { bookQuery = it },
                        onSearch = { startBookSearch(bookQuery) },
                        results = searchResults,
                        scanned = searchScanned,
                        pageCount = pageCount,
                        activeHitIndex = activeHitIndex,
                        onPrev = { gotoHit(activeHitIndex - 1) },
                        onNext = { gotoHit(activeHitIndex + 1) },
                        onShowAll = { showResultsSheet = true },
                        onClose = {
                            showSearchBar = false
                            searchJob?.cancel()
                            searchHighlightRects = emptyList()
                            applyPdfHighlights(emptyList(), pdfHighlights)
                        }
                    )
                } else {
                    ReaderBar(
                        pageInputText = pageInputText,
                        pageCount = pageCount,
                        loading = loading,
                        indexEnabled = chapters.isNotEmpty(),
                        onPageTextChange = { text ->
                            pageInputText = text
                            text.toIntOrNull()?.let { page ->
                                if (page in 1..pageCount) jumpToPage(page - 1)
                            }
                        },
                        onBack = {
                            selectedFile = null
                            immersive = false
                        },
                        onSearch = { showSearchBar = true },
                        onCopyText = { showTextSheet = true },
                        onIndex = { showIndexSheet = true },
                        onFullscreen = { immersive = true }
                    )
                }
            }

            Box(Modifier.fillMaxSize()) {
                val err = openError
                if (err != null) {
                    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("Couldn't open this book", color = MedCyan, fontWeight = FontWeight.Bold)
                            Text(err, color = Color(0xFF94A3B8), textAlign = TextAlign.Center, lineHeight = 20.sp)
                            Button(onClick = { openError = null; selectedFile = null; immersive = false }) {
                                Text("Back to library")
                            }
                        }
                    }
                } else if (loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MedCyan)
                    }
                } else {
                    // The reading surface: androidx.pdf's viewer — native pinch zoom with
                    // sharp tile re-rendering, long-press text selection with copy, fast
                    // scroller, link handling. A custom selection-menu entry sends the
                    // selected text to MedOS global search.
                    PdfViewer(
                        pdfDocument = doc,
                        state = pdfState,
                        modifier = Modifier.fillMaxSize(),
                        appendContextMenuComponents = {
                            item(
                                key = "medosSearch",
                                label = "Search MedOS",
                                contentDescription = "Search selected text in MedOS"
                            ) {
                                val text = (pdfState.currentSelection as? TextSelection)
                                    ?.text?.toString()?.trim().orEmpty()
                                if (text.isNotEmpty()) {
                                    pdfState.clearCurrentSelection()
                                    onSearchMedOS(text.take(80))
                                }
                            }
                        }
                    )

                    // Local highlights/notes (MedOsApp-like floating toolkit + bottom-sheet card).
                    val selectedPdfText = (pdfState.currentSelection as? TextSelection)?.text?.toString()
                    PdfReaderNotesHost(
                        documentId = selectedFile?.absolutePath ?: "",
                        currentPage = currentPageIndex,
                        selectedText = selectedPdfText,
                        fallbackText = "Page ${currentPageIndex + 1}",
                        onClearSelection = { pdfState.clearCurrentSelection() },
                        onJumpToPage = { page -> jumpToPage(page) },
                        source = ReaderSource.LIBRARY_PDF,
                        onHighlightsChanged = { saved ->
                            pdfHighlights = saved
                            applyPdfHighlights(searchHighlightRects, saved)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // Fullscreen: everything is hidden (bars, bottom nav, system bars) —
                // one floating chip exits; swipe from an edge peeks the system bars;
                // the back gesture also exits.
                if (immersive) {
                    Surface(
                        onClick = { immersive = false },
                        color = appSurface.copy(alpha = 0.72f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 14.dp, end = 12.dp)
                            .size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.FullscreenExit,
                            contentDescription = "Exit fullscreen",
                            tint = MedCyan,
                            modifier = Modifier.padding(13.dp).size(22.dp)
                        )
                    }
                }
            }
        }
    }

    if (showIndexSheet) {
        ChapterIndexSheet(
            chapters = chapters,
            query = chapterQuery,
            onQueryChange = { chapterQuery = it },
            onDismiss = { showIndexSheet = false },
            onChapterClick = { chapter ->
                showIndexSheet = false
                jumpToPage(chapter.page - 1)
            }
        )
    }

    if (showResultsSheet && searchResults.isNotEmpty()) {
        SearchResultsSheet(
            query = bookQuery,
            results = searchResults,
            onDismiss = { showResultsSheet = false },
            onResultClick = { index ->
                showResultsSheet = false
                gotoHit(index)
            }
        )
    }

    val docForText = pdfDocument
    if (showTextSheet && docForText != null) {
        PageTextSheet(
            document = docForText,
            pageIndex = currentPageIndex,
            onDismiss = { showTextSheet = false },
            onSearchMedOS = { term ->
                showTextSheet = false
                onSearchMedOS(term)
            }
        )
    }

    val backTarget = libraryBackTarget(
        resultsSheetVisible = showResultsSheet && searchResults.isNotEmpty(),
        textSheetVisible = showTextSheet && docForText != null,
        indexSheetVisible = showIndexSheet,
        searchBarVisible = showSearchBar,
        immersive = immersive,
        bookOpen = selectedFile != null
    )
    BackHandler(enabled = backTarget != null) {
        when (backTarget) {
            LibraryBackTarget.RESULTS_SHEET -> showResultsSheet = false
            LibraryBackTarget.TEXT_SHEET -> showTextSheet = false
            LibraryBackTarget.INDEX_SHEET -> showIndexSheet = false
            LibraryBackTarget.SEARCH_BAR -> {
                showSearchBar = false
                searchJob?.cancel()
                searchHighlightRects = emptyList()
                applyPdfHighlights(emptyList(), pdfHighlights)
            }
            LibraryBackTarget.IMMERSIVE -> immersive = false
            LibraryBackTarget.BOOK -> {
                selectedFile = null
                immersive = false
            }
            null -> Unit
        }
    }
}

/** Small bordered single-line text field (Material fields are 56dp tall — too chunky here). */
@Composable
private fun CompactField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    textAlign: TextAlign = TextAlign.Start,
    focusRequester: FocusRequester? = null,
    onImeSearch: () -> Unit = {}
) {
    val sizedModifier = modifier.heightIn(min = 48.dp)
    val fieldModifier = if (focusRequester != null) sizedModifier.focusRequester(focusRequester) else sizedModifier
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = fieldModifier,
        singleLine = true,
        textStyle = TextStyle(color = appOnBg, fontSize = 14.sp, textAlign = textAlign),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onSearch = { onImeSearch() }),
        cursorBrush = SolidColor(MedCyan),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .background(appSurfaceVariant, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, color = appTextSecondary, fontSize = 14.sp)
                }
                inner()
            }
        }
    )
}

/** Accessible two-row reader bar that remains usable on compact-width phones. */
@Composable
private fun ReaderBar(
    pageInputText: String,
    pageCount: Int,
    loading: Boolean,
    indexEnabled: Boolean,
    onPageTextChange: (String) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onCopyText: () -> Unit,
    onIndex: () -> Unit,
    onFullscreen: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(appSurface)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MedCyan)
            }
            CompactField(
                value = pageInputText,
                onValueChange = onPageTextChange,
                modifier = Modifier.width(64.dp),
                keyboardType = KeyboardType.Number,
                textAlign = TextAlign.Center
            )
            Text(
                " / $pageCount",
                color = appTextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp)
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSearch, enabled = !loading, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Search, contentDescription = "Search in book", tint = if (loading) appTextSecondary else MedCyan)
            }
            IconButton(onClick = onFullscreen, enabled = !loading, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen", tint = if (loading) appTextSecondary else MedCyan)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCopyText, enabled = !loading, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Page text (select and copy)", tint = if (loading) appTextSecondary else MedCyan)
            }
            IconButton(onClick = onIndex, enabled = indexEnabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(Icons.Default.FormatListBulleted, contentDescription = "Index", tint = if (indexEnabled) MedCyan else appTextSecondary)
            }
        }
    }
}

/** Search mode for the reader bar — swaps in place of [ReaderBar], still one row. */
@Composable
private fun ReaderSearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<BookSearchHit>,
    scanned: Int,
    pageCount: Int,
    activeHitIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onShowAll: () -> Unit,
    onClose: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val searching = scanned in 0 until pageCount
    val totalMatches = results.sumOf { it.count }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(appSurface)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, contentDescription = "Close search", tint = appTextSecondary)
        }
        CompactField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            placeholder = "Search this book…",
            imeAction = ImeAction.Search,
            focusRequester = focusRequester,
            onImeSearch = onSearch
        )
        when {
            searching -> {
                CircularProgressIndicator(
                    color = MedCyan, strokeWidth = 2.dp,
                    modifier = Modifier.padding(start = 8.dp).size(15.dp)
                )
                Text(
                    "$totalMatches",
                    color = appTextSecondary, fontSize = 11.sp,
                    modifier = Modifier.padding(start = 5.dp)
                )
            }
            results.isNotEmpty() -> Text(
                if (activeHitIndex >= 0) "${activeHitIndex + 1}/${results.size}p · $totalMatches" else "$totalMatches",
                color = appTextSecondary, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.padding(start = 6.dp)
            )
            scanned == pageCount -> Text(
                "0", color = appTextSecondary, fontSize = 11.sp,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
        IconButton(onClick = onPrev, enabled = results.isNotEmpty(), modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match", tint = if (results.isNotEmpty()) MedCyan else appTextSecondary)
        }
        IconButton(onClick = onNext, enabled = results.isNotEmpty(), modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match", tint = if (results.isNotEmpty()) MedCyan else appTextSecondary)
        }
        IconButton(onClick = onShowAll, enabled = results.isNotEmpty(), modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.FormatListBulleted, contentDescription = "All matches", tint = if (results.isNotEmpty()) MedCyan else appTextSecondary)
        }
    }
}

@Composable
private fun LibActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = appSurface),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MedCyan.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp)) {
                Icon(icon, null, tint = MedCyan, modifier = Modifier.padding(9.dp).size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = appOnSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(subtitle, color = appTextSecondary, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun LibraryList(
    files: List<File>,
    libraryDir: File,
    onOpen: (File) -> Unit,
    onOpenFirstAid: () -> Unit = {},
    onManageStorage: () -> Unit = {}
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Library", color = appOnBg, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Text("Books, First Aid and downloads", color = appTextSecondary, fontSize = 12.sp)
            Spacer(Modifier.padding(top = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LibActionCard("First Aid", "Board review index", Icons.Default.MenuBook, Modifier.weight(1f), onOpenFirstAid)
                LibActionCard("Get books", "Download · offload", Icons.Default.Search, Modifier.weight(1f), onManageStorage)
            }
        }
        if (files.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("No PDF books on this device", color = appOnSurface, fontWeight = FontWeight.Bold)
                    Text("Tap “Get books” to download some from your desktop.", color = appTextSecondary, fontSize = 12.sp)
                }
            }
        }
        items(files, key = { it.absolutePath }) { file ->
            Card(
                onClick = { onOpen(file) },
                colors = CardDefaults.cardColors(containerColor = appSurface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = MedCyan.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = MedCyan, modifier = Modifier.padding(10.dp).size(24.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(file.nameWithoutExtension, color = appOnSurface, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(file.parentFile?.name, file.length().takeIf { it > 0 }?.let { "%.1f MB".format(it / 1024.0 / 1024.0) }).joinToString(" • "),
                            color = appTextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchResultsSheet(
    query: String,
    results: List<BookSearchHit>,
    onDismiss: () -> Unit,
    onResultClick: (Int) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = appSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                "“$query” — ${results.sumOf { it.count }} matches on ${results.size} pages",
                color = MedCyan, fontWeight = FontWeight.Black, fontSize = 16.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                itemsIndexed(results, key = { index, _ -> index }) { index, hit ->
                    Surface(
                        onClick = { onResultClick(index) },
                        color = appSurfaceVariant.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                            Text(
                                "Page ${hit.page + 1}" + if (hit.count > 1) " · ${hit.count} hits" else "",
                                color = MedCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold
                            )
                            if (hit.snippet.isNotBlank()) {
                                Text(
                                    hit.snippet,
                                    color = appOnSurface,
                                    fontSize = 13.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageTextSheet(
    document: PdfDocument,
    pageIndex: Int,
    onDismiss: () -> Unit,
    onSearchMedOS: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val pageText by produceState<String?>(initialValue = null, document, pageIndex) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                document.getPageContent(pageIndex)?.textContents?.joinToString("\n\n") { it.text }
            }.getOrNull().orEmpty()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = appSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Page ${pageIndex + 1} — text",
                    color = MedCyan, fontWeight = FontWeight.Black, fontSize = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = appTextSecondary)
                }
            }
            Text(
                "Tip: you can also select text directly on the page (long-press) — the selection menu has Copy and Search MedOS.",
                color = appTextSecondary, fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                Button(
                    onClick = { pageText?.let { clipboard.setText(AnnotatedString(it)) } },
                    enabled = !pageText.isNullOrBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = MedCyan.copy(alpha = 0.18f), contentColor = MedCyan),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy page", fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        val term = clipboard.getText()?.text?.trim().orEmpty()
                        if (term.isNotEmpty()) onSearchMedOS(term.take(80))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MedOrange.copy(alpha = 0.18f), contentColor = MedOrange),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Search copied text", fontSize = 13.sp)
                }
            }
            when {
                pageText == null -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MedCyan)
                }
                pageText!!.isBlank() -> Text(
                    "No selectable text on this page (it may be a scanned image).",
                    color = appTextSecondary, fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
                else -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    SelectionContainer {
                        Text(pageText!!, color = appOnSurface, fontSize = 14.sp, lineHeight = 21.sp)
                    }
                }
            }
        }
    }
}

// ── Hierarchical chapter index ────────────────────────────────────────────────

private class ChapterNode(
    val chapter: BookChapter,
    val id: Int,
    val children: MutableList<ChapterNode> = mutableListOf()
)

/** Builds a tree from the flat, in-order chapter list using each entry's depth. */
private fun buildChapterTree(chapters: List<BookChapter>): List<ChapterNode> {
    val roots = mutableListOf<ChapterNode>()
    val stack = ArrayDeque<ChapterNode>()
    chapters.forEachIndexed { index, chapter ->
        val node = ChapterNode(chapter, index)
        while (stack.isNotEmpty() && stack.last().chapter.depth >= chapter.depth) stack.removeLast()
        if (stack.isEmpty()) roots.add(node) else stack.last().children.add(node)
        stack.addLast(node)
    }
    return roots
}

/** Depth-first flatten of only the visible (expanded) nodes. */
private fun flattenVisible(nodes: List<ChapterNode>, expanded: Set<Int>, out: MutableList<ChapterNode>) {
    nodes.forEach { node ->
        out.add(node)
        if (node.children.isNotEmpty() && node.id in expanded) {
            flattenVisible(node.children, expanded, out)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChapterIndexSheet(
    chapters: List<BookChapter>,
    query: String,
    onQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onChapterClick: (BookChapter) -> Unit
) {
    val tree = remember(chapters) { buildChapterTree(chapters) }
    var expandedIds by remember(chapters) { mutableStateOf(setOf<Int>()) }
    val q = query.trim().lowercase()
    // Searching flattens the tree to matching entries; otherwise show the collapsed
    // hierarchy with expand/collapse chevrons.
    val visible: List<ChapterNode> = remember(tree, expandedIds, q, chapters) {
        if (q.isBlank()) {
            mutableListOf<ChapterNode>().also { flattenVisible(tree, expandedIds, it) }
        } else {
            chapters.mapIndexedNotNull { index, ch ->
                if (ch.title.lowercase().contains(q) || ch.hierarchy.lowercase().contains(q)) {
                    ChapterNode(ch, index)
                } else null
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = appSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Book Index", color = MedCyan, fontWeight = FontWeight.Black, fontSize = 18.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = appTextSecondary)
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search chapter index", color = appTextSecondary) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MedCyan) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MedCyan,
                    unfocusedBorderColor = appBorder,
                    focusedContainerColor = appBg,
                    unfocusedContainerColor = appBg,
                    focusedTextColor = appOnBg,
                    unfocusedTextColor = appOnBg,
                    cursorColor = MedCyan
                )
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                items(visible, key = { it.id }) { node ->
                    val chapter = node.chapter
                    val hasChildren = q.isBlank() && node.children.isNotEmpty()
                    val isExpanded = node.id in expandedIds
                    val indentDepth = if (q.isBlank()) chapter.depth.coerceIn(0, 5) else 0
                    Surface(
                        onClick = {
                            if (hasChildren && !isExpanded) {
                                // First tap on a collapsed folder expands it; jumping is
                                // still one tap away (leaf rows or the expanded row again).
                                expandedIds = expandedIds + node.id
                            } else {
                                onChapterClick(chapter)
                            }
                        },
                        color = appSurfaceVariant.copy(alpha = if (chapter.depth == 0) 0.92f else 0.52f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                start = (8 + indentDepth * 14).dp,
                                top = 10.dp,
                                end = 6.dp,
                                bottom = 10.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Book, contentDescription = null, tint = MedCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(chapter.title, color = appOnSurface, fontWeight = if (chapter.depth == 0) FontWeight.Bold else FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("Page ${chapter.page}", color = appTextSecondary, fontSize = 11.sp)
                            }
                            if (hasChildren) {
                                IconButton(
                                    onClick = {
                                        expandedIds = if (isExpanded) expandedIds - node.id else expandedIds + node.id
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                                        tint = appTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun loadBookChapters(context: Context, file: File): List<BookChapter> {
    val db = DatabaseManager.getBookChapterDb(context) ?: return emptyList()
    val titleKey = file.nameWithoutExtension.lowercase().replace("'", "")
    val pathNeedle = "%${file.name.lowercase().replace("'", "%")}%"
    return try {
        db.rawQuery(
            """
            SELECT h.title, h.page, h.depth, h.hierarchy
            FROM headings h
            JOIN books b ON b.id = h.book_id
            WHERE replace(lower(b.title), '''', '') = ?
               OR lower(b.path) LIKE ?
               OR lower(b.id) LIKE ?
            ORDER BY h.position
            LIMIT 900
            """.trimIndent(),
            arrayOf(titleKey, pathNeedle, pathNeedle)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val page = cursor.getInt(1)
                    if (page > 0) {
                        add(
                            BookChapter(
                                title = cursor.getString(0) ?: "Chapter",
                                page = page,
                                depth = cursor.getInt(2),
                                hierarchy = cursor.getString(3) ?: ""
                            )
                        )
                    }
                }
            }
        }
    } catch (e: Exception) {
        Log.e("LibraryScreen", "Unable to load book chapter index", e)
        emptyList()
    }
}

private fun File.pagePrefKey(): String = "book_page_${absolutePath.hashCode()}"

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
