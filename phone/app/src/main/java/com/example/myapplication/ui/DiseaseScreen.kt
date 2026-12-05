package com.example.myapplication.ui

import com.example.myapplication.data.AppSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.DiseasePage
import com.example.myapplication.data.DiseaseRepository
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Clinic Consult viewer. [target] is the search-result id:
 *   - "image:<file>.jpg" → full-screen zoomable algorithm image
 *   - "disease:<name>"   → assembled disease reference page (text + figures)
 * Both render through [MedOSWebView] (file:// access + pinch-zoom + dark reader CSS).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiseaseScreen(
    target: String?,
    onBack: () -> Unit,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    modifier: Modifier = Modifier,
    onReaderActiveChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val imgDir = remember { DatabaseManager.getCliniconsImageDir(context) }
    val baseUrl = remember(imgDir) { "file://" + imgDir.absolutePath.trimEnd('/') + "/" }

    val isImage = target?.startsWith("image:") == true
    val diseaseName = if (target?.startsWith("disease:") == true) target.removePrefix("disease:") else null

    var page by remember(target) { mutableStateOf<DiseasePage?>(null) }
    var loading by remember(target) { mutableStateOf(diseaseName != null) }
    LaunchedEffect(target) {
        if (diseaseName != null) {
            page = withContext(Dispatchers.IO) { DiseaseRepository.getDiseasePage(context, diseaseName) }
            loading = false
        }
    }

    val headerTitle = when {
        isImage -> page?.title ?: "Clinical image"
        else -> page?.title ?: diseaseName ?: "Diseases"
    }

    val currentOnReaderActiveChange by rememberUpdatedState(onReaderActiveChange)
    LaunchedEffect(page != null, isImage) { currentOnReaderActiveChange(page != null || isImage) }
    DisposableEffect(Unit) { onDispose { currentOnReaderActiveChange(false) } }

    Column(modifier = modifier.fillMaxSize().background(appBg)) {
        if (page == null) MedosTopBarCard(testTag = "disease-header") {
            TopAppBar(
                windowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(medosIcon(MedosIcon.Back, AppSettings.iconStyle), contentDescription = "Back", tint = MedRed)
                    }
                },
                title = { Text(headerTitle, fontWeight = FontWeight.Bold, color = MedRed, maxLines = 1) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appCard)
            )
        }

        when {
            target == null -> CenterMessage("Open a disease or clinical image from Search.")
            isImage -> {
                val file = remember(target) {
                    DatabaseManager.getCliniconsImageFile(context, target.removePrefix("image:"))
                }
                if (file == null) {
                    CenterMessage("This image isn't on the device. Re-sync the MedOS data bundle.")
                } else {
                    val html = """
                        <div style="text-align:center;padding:0">
                          <img src="file://${file.absolutePath}"
                               style="max-width:100%;height:auto;border-radius:8px;">
                        </div>
                    """.trimIndent()
                    MedOSWebView(
                        htmlContent = html,
                        baseUrl = baseUrl,
                        accentColor = "#FB7185",
                        sourceClass = "reader",
                        onTermClicked = onTermClicked,
                        onLinkClicked = onLinkClicked,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MedRed)
            }
            page == null -> CenterMessage("No reference found for \"${diseaseName ?: target}\".")
            else -> DiseaseArticleReader(page!!, target.orEmpty(), baseUrl, onBack, onTermClicked, onLinkClicked)
        }
    }
}

@Composable
private fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = appTextSecondary)
    }
}

@Composable
private fun DiseaseArticleReader(
    page: DiseasePage,
    target: String,
    baseUrl: String,
    onBack: () -> Unit,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
) {
    val context = LocalContext.current
    val prepared = remember(page.html) { com.example.myapplication.data.ArticleHtmlProcessor().prepare(page.html) }
    var outlineTarget by remember(target) { mutableStateOf<OutlineTarget?>(null) }
    var currentSection by remember(target) { mutableStateOf<ReaderSection?>(null) }
    var chromeVisible by remember(target) { mutableStateOf(true) }
    var progress by remember(target) { mutableFloatStateOf(0f) }
    var findOpen by remember(target) { mutableStateOf(false) }
    var query by remember(target) { mutableStateOf("") }
    var activeMatch by remember(target) { mutableIntStateOf(0) }
    var totalMatches by remember(target) { mutableIntStateOf(0) }
    var findNext by remember(target) { mutableStateOf<ReaderFindNextRequest?>(null) }
    var imageUrl by remember(target) { mutableStateOf<String?>(null) }
    var imageTitle by remember(target) { mutableStateOf("Figure") }
    var imageCaption by remember(target) { mutableStateOf("") }
    val documentKey = "disease:${target.length}:$target"
    val position = remember(documentKey) {
        java.util.concurrent.atomic.AtomicInteger(com.example.myapplication.data.ReaderPrefs.readDocumentPosition(context, documentKey))
    }
    val scope = rememberCoroutineScope()
    val pendingSave = remember(documentKey) { java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(documentKey) {
        onDispose {
            pendingSave.getAndSet(null)?.cancel()
            com.example.myapplication.data.ReaderPrefs.saveDocumentPosition(context, documentKey, position.get())
        }
    }
    val selectSection: (com.example.myapplication.data.ArticleOutlineItem) -> Unit = {
        outlineTarget = OutlineTarget(it.anchorId, (outlineTarget?.requestNonce ?: 0L) + 1L)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ReaderChrome(
                title = page.title, sourceLabel = "Disease reference", accent = MedRed,
                currentSection = currentSection?.title.orEmpty(), readingProgress = progress,
                outline = prepared.outline, expanded = expanded, onOutlineClick = selectSection,
                onBack = onBack, onSearch = { findOpen = true }, compactVisible = chromeVisible,
                bookmarkKey = documentKey,
            )
            if (findOpen) ReaderFindBar(
                query = query, onQueryChange = { query = it }, activeMatch = activeMatch, totalMatches = totalMatches,
                onPrevious = { findNext = ReaderFindNextRequest(false, (findNext?.requestNonce ?: 0L) + 1L) },
                onNext = { findNext = ReaderFindNextRequest(true, (findNext?.requestNonce ?: 0L) + 1L) },
                onClose = { findOpen = false; query = "" }, accent = MedRed,
            )
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (expanded) ReaderOutlinePane(prepared.outline, selectSection, Modifier.width(240.dp).fillMaxHeight(), currentSection?.anchorId)
                MedOSWebView(
                    htmlContent = prepared.html, baseUrl = baseUrl, accentColor = "#FB7185", sourceClass = "reader",
                    documentIdentity = documentKey, initialScrollPosition = position.get(),
                    onScrollPositionChanged = {
                        position.set(it.scrollY)
                        if (pendingSave.get()?.isActive != true) pendingSave.set(scope.launch {
                            delay(500)
                            com.example.myapplication.data.ReaderPrefs.saveDocumentPosition(context, documentKey, position.get())
                        })
                        progress = (it.progress.coerceIn(0f, 1f) * 100).toInt() / 100f
                    },
                    outlineTarget = outlineTarget, onSectionChanged = { currentSection = it },
                    onChromeVisibilityChanged = { chromeVisible = it },
                    findQuery = query.takeIf { findOpen }, findNextRequest = findNext,
                    onFindResultChanged = { active, total -> activeMatch = active; totalMatches = total },
                    onTermClicked = onTermClicked, onLinkClicked = onLinkClicked,
                    onImageClicked = { raw, title, caption ->
                        imageUrl = resolveReaderMediaUrl(baseUrl, stripMedosImagePrefix(raw))
                        imageTitle = title.ifBlank { "Figure" }
                        imageCaption = caption
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
    imageUrl?.let { url ->
        ReaderImageDialog(url, imageTitle, imageCaption, onDismiss = { imageUrl = null })
    }
}
