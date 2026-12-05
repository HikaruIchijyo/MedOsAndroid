package com.example.myapplication.ui

import android.content.ClipData
import android.content.ClipboardManager
import com.example.myapplication.data.AppLog as Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import com.example.myapplication.data.AppSettings
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.DoseEngine
import com.example.myapplication.data.DoseIndication
import com.example.myapplication.data.DoseRequest
import com.example.myapplication.data.DoseRequestKey
import com.example.myapplication.data.DoseResolution
import com.example.myapplication.data.DoseResolutionUiState
import com.example.myapplication.data.DrugQuickInfo
import com.example.myapplication.data.DrugSection
import com.example.myapplication.data.DrugDocumentLoader
import com.example.myapplication.data.DrugDocumentPayload
import com.example.myapplication.data.DrugDocumentRepository
import com.example.myapplication.data.DrugSectionContent
import com.example.myapplication.data.ReaderDocument
import com.example.myapplication.data.ReaderLoadCoordinator
import com.example.myapplication.data.ReaderLoadState
import com.example.myapplication.data.ReaderRequest
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.data.ClinicalSex
import com.example.myapplication.data.OrganCalculation
import com.example.myapplication.data.OrganCalculatorState
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrugsScreen(
    initialDrugId: String?,
    onLinkClicked: (String) -> Unit = {},
    onTermClicked: (String) -> Unit = {},
    onReaderActiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var drugList by remember { mutableStateOf<List<DrugQuickInfo>>(emptyList()) }
    val readerCoordinator = remember { ReaderLoadCoordinator() }
    var readerState by remember { mutableStateOf<ReaderLoadState>(ReaderLoadState.Idle) }
    val activeDocument = (readerState as? ReaderLoadState.Content)?.document
    val currentOnReaderActiveChange by rememberUpdatedState(onReaderActiveChange)
    var loadJob by remember { mutableStateOf<Job?>(null) }
    var activeToken by remember { mutableStateOf<com.example.myapplication.data.ReaderLoadToken?>(null) }

    LaunchedEffect(readerState !is ReaderLoadState.Idle) {
        currentOnReaderActiveChange(readerState !is ReaderLoadState.Idle)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnReaderActiveChange(false) }
    }

    fun requestDrug(id: String) {
        loadJob?.cancel()
        val token = readerCoordinator.begin(ReaderRequest(ReaderSource.DRUGS, id))
        activeToken = token
        readerState = readerCoordinator.state
        loadJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    DrugDocumentLoader(SqliteDrugDocumentRepository(context)).load(id)
                }
                if (!isActive) return@launch
                when (result) {
                    is ReaderLoadState.Content -> readerCoordinator.complete(token, result.document)
                    is ReaderLoadState.Error -> readerCoordinator.fail(token, result.message)
                    else -> readerCoordinator.fail(token, "Drug monograph unavailable")
                }
                readerState = readerCoordinator.state
                (readerState as? ReaderLoadState.Content)?.document?.let { document ->
                    com.example.myapplication.data.RecentsStore.record(context, com.example.myapplication.data.SearchSource.DRUGS, document.id, document.title, "Drugs • Reference")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && readerCoordinator.fail(token, "Unable to read the local drug monograph.")) {
                    readerState = readerCoordinator.state
                }
            }
        }
    }

    BackHandler(enabled = readerState !is ReaderLoadState.Idle) {
        loadJob?.cancel()
        activeToken?.let(readerCoordinator::cancel)
        activeToken = null
        readerState = ReaderLoadState.Idle
    }

    LaunchedEffect(initialDrugId) {
        initialDrugId?.takeIf { it.isNotBlank() }?.let(::requestDrug)
    }

    // Search query monitoring
    LaunchedEffect(query) {
        if (query.length >= 2) {
            withContext(Dispatchers.IO) {
                val q = query.trim()
                val like = "%$q%"
                val byId = LinkedHashMap<Int, DrugQuickInfo>()
                val db = DatabaseManager.getDrugsDb(context)
                if (db != null) {
                    try {
                        val cols = "qi.drug_id, qi.generic_name, qi.brand_names, qi.drug_class, " +
                            "qi.dose_snippet, qi.bbw_snippet, qi.regulatory_status"
                        fun addFrom(sql: String, args: Array<String>) {
                            db.rawQuery(sql, args).use { cursor ->
                                while (cursor.moveToNext() && byId.size < 40) {
                                    val id = cursor.getInt(0)
                                    if (byId.containsKey(id)) continue
                                    byId[id] = DrugQuickInfo(
                                        drugId = id,
                                        genericName = cursor.getString(1) ?: "",
                                        brandNames = cursor.getString(2),
                                        drugClass = cursor.getString(3),
                                        doseSnippet = cursor.getString(4),
                                        bbwSnippet = cursor.getString(5),
                                        regulatoryStatus = cursor.getString(6)
                                    )
                                }
                            }
                        }
                        // 1) Brand/alias resolution first (e.g. "Tylenol" -> Acetaminophen),
                        //    shortest alias = most exact match.
                        addFrom(
                            "SELECT DISTINCT $cols FROM drug_aliases a " +
                                "JOIN drug_quick_info qi ON qi.drug_id = a.drug_id " +
                                "WHERE a.alias_norm LIKE ? ORDER BY length(a.alias) LIMIT 40",
                            arrayOf("${q.lowercase()}%")
                        )
                        // 2) Generic name / class / brand_names match.
                        addFrom(
                            "SELECT $cols FROM drug_quick_info qi " +
                                "WHERE qi.generic_name LIKE ? OR qi.brand_names LIKE ? OR qi.drug_class LIKE ? LIMIT 40",
                            arrayOf(like, like, like)
                        )
                        withContext(Dispatchers.Main) { drugList = byId.values.toList() }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
        } else {
            drugList = emptyList()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        if (activeDocument == null) MedosTopBarCard(testTag = "drug-reference-header") {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                title = {
                    Text(
                        text = "Drug reference",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MedPurple
                    )
                },
                navigationIcon = {
                    if (readerState !is ReaderLoadState.Idle) {
                        IconButton(onClick = {
                            loadJob?.cancel()
                            activeToken?.let(readerCoordinator::cancel)
                            activeToken = null
                            readerState = ReaderLoadState.Idle
                        }) {
                            Icon(medosIcon(MedosIcon.Back, AppSettings.iconStyle), contentDescription = "Back", tint = MedPurple)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appCard)
            )
        }

        when (val state = readerState) {
            ReaderLoadState.Idle -> SearchDrugsView(
                query = query,
                onQueryChange = { query = it },
                drugList = drugList,
                onDrugClick = { quickInfo -> requestDrug(quickInfo.drugId.toString()) },
            )
            is ReaderLoadState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MedPurple)
            }
            is ReaderLoadState.Content -> DrugDetailsView(
                document = state.document,
                onLinkClicked = onLinkClicked,
                onTermClicked = onTermClicked,
                onBack = { readerState = ReaderLoadState.Idle },
            )
            is ReaderLoadState.Error -> DrugReaderError(
                id = state.request.id,
                message = state.message,
                onRetry = { requestDrug(state.request.id) },
            )
        }
    }
}

@Composable
fun SearchDrugsView(
    query: String,
    onQueryChange: (String) -> Unit,
    drugList: List<DrugQuickInfo>,
    onDrugClick: (DrugQuickInfo) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Search generics or brands...", color = appTextSecondary) },
            leadingIcon = { Icon(medosIcon(MedosIcon.Search, AppSettings.iconStyle), null, tint = MedPurple) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MedPurple,
                unfocusedBorderColor = appBorder,
                focusedContainerColor = appCard,
                unfocusedContainerColor = appCard
            ),
            singleLine = true
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        if (query.length < 2) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Enter a drug name to begin search", color = appTextSecondary)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(drugList) { drug ->
                    Card(
                        onClick = { onDrugClick(drug) },
                        colors = CardDefaults.cardColors(containerColor = appCard),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(drug.genericName, fontWeight = FontWeight.Bold, color = appOnSurface)
                            if (!drug.brandNames.isNullOrEmpty()) {
                                Text(drug.brandNames, fontSize = 12.sp, color = appTextSecondary)
                            }
                            if (!drug.drugClass.isNullOrEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(drug.drugClass, fontSize = 11.sp, color = MedPurple, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrugReaderError(
    id: String,
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).testTag("drug-reader-error"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(medosIcon(MedosIcon.Warning, AppSettings.iconStyle), contentDescription = null, tint = MedRed, modifier = Modifier.size(36.dp))
        Spacer(Modifier.height(12.dp))
        Text("Unable to load drug $id", fontWeight = FontWeight.Bold, color = appOnSurface)
        Text(message, color = appTextSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retry") }
    }
}

// Clinical reading order for the drug sections (the DB returns them alphabetically,
// which buries dosing). Anything not listed sorts after these, in DB order.
private val DRUG_SECTION_ORDER = listOf(
    "adult_dosing", "adult_dosing_elderly", "pediatric_dosing",
    "renal_dosing", "renal_dosing_pediatric", "hepatic_dosing", "hepatic_dosing_pediatric",
    "indications", "indications_off_label",
    "black_box_warning", "contraindications", "precautions", "adverse_effects",
    "interactions_contraindicated", "interactions_major", "interactions_moderate",
    "monitoring", "administration", "how_supplied", "mechanism",
    "pregnancy", "breast_feeding",
    "absorption", "distribution", "metabolism", "excretion", "half_life",
    "toxicology_effects", "toxicology_treatment"
)
private fun drugSectionRank(key: String): Int =
    DRUG_SECTION_ORDER.indexOf(key).let { if (it >= 0) it else DRUG_SECTION_ORDER.size }
private fun prettyDrugSection(key: String): String =
    key.replace("_", " ").split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

/** Reads one complete installed monograph; callers run it on Dispatchers.IO. */
private class SqliteDrugDocumentRepository(
    private val context: android.content.Context,
) : DrugDocumentRepository {
    override fun load(id: String): DrugDocumentPayload? {
        val drugId = id.toIntOrNull() ?: return null
        val db = DatabaseManager.getDrugsDb(context) ?: return null
        val metadata = db.rawQuery(
            "SELECT generic_name, brand_names, drug_class, bbw_snippet FROM drug_quick_info WHERE drug_id = ?",
            arrayOf(drugId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            com.example.myapplication.data.DrugReaderMetadata(
                genericName = cursor.getString(0)?.trim().orEmpty(),
                brandNames = cursor.getString(1),
                drugClass = cursor.getString(2),
                blackBoxWarning = cursor.getString(3),
            )
        }?.takeIf { it.genericName.isNotBlank() } ?: return null

        val sections = buildList {
            db.rawQuery(
                "SELECT section_key, content_html, content_text FROM drug_sections WHERE drug_id = ?",
                arrayOf(drugId.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val key = cursor.getString(0)?.trim().orEmpty()
                    if (key.isBlank()) continue
                    add(
                        DrugSection(
                            id = 0,
                            drugId = drugId,
                            sectionKey = key,
                            source = null,
                            contentHtml = cursor.getString(1),
                            contentText = cursor.getString(2),
                        ),
                    )
                }
            }
        }.sortedWith(compareBy<DrugSection> { drugSectionRank(it.sectionKey) }.thenBy { it.sectionKey })
            .map { section ->
                DrugSectionContent(
                    title = prettyDrugSection(section.sectionKey),
                    html = section.contentHtml,
                    text = section.contentText,
                )
            }
        val sourceDir = DatabaseManager.getSourceDir(context, "drugs")
        val baseUrl = sourceDir.toURI().toString().let { if (it.endsWith('/')) it else "$it/" }
        return DrugDocumentPayload(
            title = metadata.genericName,
            sections = sections,
            baseUrl = baseUrl,
            metadata = metadata,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrugDetailsView(
    document: ReaderDocument,
    onLinkClicked: (String) -> Unit,
    onTermClicked: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val expanded = LocalConfiguration.current.screenWidthDp >= 840
    var outlineTarget by remember(document.id) { mutableStateOf<OutlineTarget?>(null) }
    var tool by remember(document.id) { mutableStateOf<DrugReaderTool?>(null) }
    var glossaryTerm by remember(document.id) { mutableStateOf<String?>(null) }
    var viewerImageUrl by remember(document.id) { mutableStateOf<String?>(null) }
    var viewerImageTitle by remember(document.id) { mutableStateOf("Figure") }
    var viewerImageCaption by remember(document.id) { mutableStateOf("") }
    var readerChromeVisible by remember(document.id) { mutableStateOf(true) }
    var currentSection by remember(document.id) { mutableStateOf<ReaderSection?>(null) }
    var readingProgress by remember(document.id) { mutableFloatStateOf(0f) }
    var findOpen by remember(document.id) { mutableStateOf(false) }
    var findQuery by remember(document.id) { mutableStateOf("") }
    var findActiveMatch by remember(document.id) { mutableIntStateOf(0) }
    var findTotalMatches by remember(document.id) { mutableIntStateOf(0) }
    var findNextRequest by remember(document.id) { mutableStateOf<ReaderFindNextRequest?>(null) }

    val metadata = document.drugMetadata
    val drugId = document.id.toIntOrNull()
    val selectOutline: (com.example.myapplication.data.ArticleOutlineItem) -> Unit = { item ->
        outlineTarget = OutlineTarget(item.anchorId, (outlineTarget?.requestNonce ?: 0L) + 1L)
    }

    Column(Modifier.fillMaxSize()) {
        ReaderChrome(
            title = document.title,
            sourceLabel = "Drug reference",
            currentSection = currentSection?.title.orEmpty(),
            readingProgress = readingProgress,
            onBack = onBack,
            outline = document.outline,
            expanded = expanded,
            onOutlineClick = selectOutline,
            onSearch = { findOpen = true },
            onDose = { tool = DrugReaderTool.DOSE },
            onRenalHepatic = { tool = DrugReaderTool.ORGAN_CONTEXT },
            onInteractions = {
                document.outline.firstOrNull { it.title.contains("interaction", ignoreCase = true) }
                    ?.let(selectOutline)
                    ?: run { tool = DrugReaderTool.INTERACTIONS }
            },
            onRelated = {},
            relatedSource = "drugs",
            relatedId = document.relatedId,
            onRelatedLink = onLinkClicked,
            compactVisible = readerChromeVisible,
        )
        if (findOpen) {
            ReaderFindBar(
                query = findQuery, onQueryChange = { findQuery = it },
                activeMatch = findActiveMatch, totalMatches = findTotalMatches,
                onPrevious = { findNextRequest = ReaderFindNextRequest(false, (findNextRequest?.requestNonce ?: 0L) + 1L) },
                onNext = { findNextRequest = ReaderFindNextRequest(true, (findNextRequest?.requestNonce ?: 0L) + 1L) },
                onClose = { findOpen = false; findQuery = "" }, accent = MedPurple,
            )
        }
        metadata?.let { header ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                header.drugClass?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                header.brandNames?.takeIf { it.isNotBlank() }?.let {
                    Text("Brands: $it", color = appTextSecondary, fontSize = 12.sp)
                }
                header.blackBoxWarning?.takeIf { it.isNotBlank() }?.let {
                    Text("Black box warning: $it", color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        Row(Modifier.fillMaxSize()) {
            if (expanded) {
                ReaderOutlinePane(document.outline, selectOutline, Modifier.width(240.dp).fillMaxHeight(), currentSection?.anchorId)
            }
            PersistedReaderWebView(
                document = document,
                accentColor = "#A78BFA",
                sourceClass = "drugs",
                outlineTarget = outlineTarget,
                findQuery = findQuery.takeIf { findOpen },
                findNextRequest = findNextRequest,
                onFindResultChanged = { active, total -> findActiveMatch = active; findTotalMatches = total },
                onReadingProgressChanged = { readingProgress = it },
                onSectionChanged = { currentSection = it },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onChromeVisibilityChanged = { readerChromeVisible = it },
                onTermClicked = { term ->
                    glossaryTerm = term
                    onTermClicked(term)
                },
                onLinkClicked = onLinkClicked,
                onImageClicked = { raw, title, caption ->
                    val cleaned = stripMedosImagePrefix(raw)
                    viewerImageUrl = if (cleaned.startsWith("data:image", ignoreCase = true)) cleaned
                    else resolveReaderMediaUrl(document.baseUrl, cleaned)
                    viewerImageTitle = title.ifBlank { "Figure" }
                    viewerImageCaption = caption.trim()
                },
            )
        }
    }

    tool?.let { currentTool ->
        ModalBottomSheet(onDismissRequest = { tool = null }, containerColor = appCard) {
            when (currentTool) {
                DrugReaderTool.DOSE -> if (drugId == null) {
                    DrugToolUnavailable("Dose calculation is unavailable because this monograph has no numeric local drug ID.")
                } else {
                    DrugDoseCalculatorPanel(drugId, document.title, onClose = { tool = null })
                }
                DrugReaderTool.ORGAN_CONTEXT -> if (drugId == null) {
                    DrugToolUnavailable("Renal and hepatic context is unavailable because this monograph has no numeric local drug ID.")
                } else {
                    Column {
                        Text("Selected-drug renal and hepatic dose context", color = appOnSurface, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
                        DrugDoseCalculatorPanel(drugId, document.title, onClose = { tool = null })
                    }
                }
                DrugReaderTool.SEARCH -> DrugDocumentSearch(document, selectOutline, onSelected = { tool = null })
                DrugReaderTool.INTERACTIONS -> DrugDocumentSearch(document, selectOutline, initialQuery = "interaction", onSelected = { tool = null })
            }
        }
    }
    glossaryTerm?.let { term ->
        GlossaryBottomSheet(
            term = term,
            onDismissRequest = { glossaryTerm = null },
            onConceptLinkClicked = { source, id -> onLinkClicked("$source://$id") },
        )
    }
    viewerImageUrl?.let { url ->
        ReaderImageDialog(
            imageUrl = url,
            title = viewerImageTitle,
            caption = viewerImageCaption,
            baseUrl = document.baseUrl,
            accentColor = "#7C3AED",
            onDismiss = {
                viewerImageUrl = null
                viewerImageCaption = ""
            },
        )
    }
}

private enum class DrugReaderTool { SEARCH, DOSE, ORGAN_CONTEXT, INTERACTIONS }

@Composable
private fun DrugToolUnavailable(message: String) {
    Text(message, color = appTextSecondary, modifier = Modifier.padding(24.dp))
}

@Composable
internal fun DrugDocumentSearch(
    document: ReaderDocument,
    onOutlineClick: (com.example.myapplication.data.ArticleOutlineItem) -> Unit,
    onSelected: () -> Unit,
    initialQuery: String = "",
) {
    var query by remember(document.id, initialQuery) { mutableStateOf(initialQuery) }
    val matchingSections = remember(query, document.outline) {
        document.outline.filter { query.isNotBlank() && it.title.contains(query, ignoreCase = true) }
    }
    val bodyMatchSection = remember(query, document.html, document.outline) {
        findDrugBodySection(document.html, query, document.outline)
    }
    val foundInBody = bodyMatchSection != null || (query.isNotBlank() && document.html.contains(query, ignoreCase = true))
    Column(
        Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Search within ${document.title}", fontWeight = FontWeight.Bold, color = appOnSurface)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("drug-reader-search"),
            label = { Text("Find in monograph") },
        )
        if (query.isNotBlank() && !foundInBody) {
            Text("No local matches found.", color = appTextSecondary)
        } else if (query.isNotBlank() && matchingSections.isEmpty() && bodyMatchSection != null) {
            Text(
                "Jump to ${bodyMatchSection.title}",
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOutlineClick(bodyMatchSection); onSelected() }.padding(12.dp),
                color = MedPurple,
                fontWeight = FontWeight.Medium,
            )
        } else if (query.isNotBlank() && matchingSections.isEmpty()) {
            Text("Match found before the first indexed section.", color = appTextSecondary)
        } else {
            matchingSections.forEach { item ->
                Text(
                    item.title,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOutlineClick(item); onSelected() }.padding(12.dp),
                    color = MedPurple,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** Finds the real heading anchor preceding a body-text match in the prepared document. */
fun findDrugBodySection(
    html: String,
    query: String,
    outline: List<com.example.myapplication.data.ArticleOutlineItem>,
): com.example.myapplication.data.ArticleOutlineItem? {
    if (query.isBlank()) return null
    val matchAt = html.indexOf(query, ignoreCase = true)
    if (matchAt < 0) return null
    val anchor = Regex("""<h[1-6][^>]*\bid="([^"]+)""", RegexOption.IGNORE_CASE)
        .findAll(html)
        .lastOrNull { it.range.first <= matchAt }
        ?.groupValues
        ?.getOrNull(1)
    return outline.firstOrNull { it.anchorId == anchor }
}

@Composable
fun ClassBrowserView(onDrugClick: (DrugQuickInfo) -> Unit) {
    // Basic implementation of a class browser
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Drug Class Browser coming soon", color = appTextSecondary)
    }
}

// ─── Per-drug dose CALCULATOR (opens from inside a drug reader) ───────────────
// Uses the on-device DoseEngine (a port of the desktop dose_engine.py) to compute
// a real dose + prescription + calculation steps, with renal AND hepatic guidance
// together — matching the MedOS web app.

@Composable
private fun GuidanceCard(title: String, message: String) {
    Card(colors = CardDefaults.cardColors(containerColor = appCardInset), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.Black, color = MedPurple)
            Spacer(Modifier.height(3.dp))
            Text(message, fontSize = 13.sp, color = appOnSurface, lineHeight = 18.sp)
        }
    }
}

private fun trimNum(n: Double): String =
    if (n == n.toLong().toDouble()) n.toLong().toString() else n.toString().trimEnd('0').trimEnd('.')

@Composable
fun DrugDoseCalculatorPanel(
    drugId: Int,
    drugName: String,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    var indications by remember(drugId) { mutableStateOf<List<DoseIndication>>(emptyList()) }
    var indicationId by remember(drugId) { mutableStateOf<Int?>(null) }
    var indMenuOpen by remember { mutableStateOf(false) }
    var routes by remember(drugId) { mutableStateOf<List<String>>(emptyList()) }
    var route by remember(drugId) { mutableStateOf<String?>(null) }
    var routeMenuOpen by remember { mutableStateOf(false) }
    var populations by remember(drugId) { mutableStateOf<List<String>>(emptyList()) }
    var patientPopulation by remember(drugId) { mutableStateOf<String?>(null) }
    var populationMenuOpen by remember { mutableStateOf(false) }
    var weight by remember(drugId) { mutableStateOf("") }
    var renalOn by remember(drugId) { mutableStateOf(false) }
    var hepaticOn by remember(drugId) { mutableStateOf(false) }
    var crcl by remember(drugId) { mutableStateOf("") }
    var childPugh by remember(drugId) { mutableStateOf<String?>(null) }
    var cpMenuOpen by remember { mutableStateOf(false) }
    val currentRequestKey = DoseRequestKey(
        indicationId = indicationId,
        route = route,
        patientPopulation = patientPopulation,
        weightText = weight,
        renalEnabled = renalOn,
        crClText = crcl,
        hepaticEnabled = hepaticOn,
        childPugh = childPugh,
    )
    var resultState by remember(drugId) { mutableStateOf(DoseResolutionUiState.initial(currentRequestKey)) }

    LaunchedEffect(drugId) {
        indications = withContext(Dispatchers.IO) {
            DatabaseManager.getDrugsDb(context)?.let { DoseEngine.indicationsFor(it, drugId) } ?: emptyList()
        }
    }
    LaunchedEffect(drugId, indicationId) {
        route = null
        patientPopulation = null
        populations = emptyList()
        routes = indicationId?.let { selectedIndication ->
            withContext(Dispatchers.IO) {
                DatabaseManager.getDrugsDb(context)?.let { DoseEngine.routesFor(it, drugId, selectedIndication) } ?: emptyList()
            }
        } ?: emptyList()
    }
    LaunchedEffect(drugId, indicationId, route) {
        patientPopulation = null
        populations = if (indicationId != null && route != null) {
            withContext(Dispatchers.IO) {
                DatabaseManager.getDrugsDb(context)?.let { DoseEngine.populationsFor(it, drugId, indicationId!!, route!!) } ?: emptyList()
            }
        } else emptyList()
    }
    LaunchedEffect(drugId, indicationId, route, patientPopulation, weight, renalOn, hepaticOn, crcl, childPugh) {
        val requestKey = currentRequestKey
        val started = resultState.begin(requestKey)
        resultState = started
        val resolved = withContext(Dispatchers.IO) {
            val selectedIndication = indications.firstOrNull { it.id == indicationId }?.text
            val weightValue = weight.toDoubleOrNull()
            val crClValue = crcl.toDoubleOrNull()
            if (weight.isNotBlank() && weightValue == null) return@withContext DoseResolution.Error("Weight must be a valid number.")
            if (renalOn && crcl.isNotBlank() && crClValue == null) return@withContext DoseResolution.Error("Creatinine clearance must be a valid number.")
            val db = DatabaseManager.getDrugsDb(context)
                ?: return@withContext DoseResolution.Unsupported("Local drug data is unavailable.")
            try {
                DoseEngine.resolve(
                    db = db,
                    drugId = drugId,
                    request = DoseRequest(
                        medication = drugName,
                        indication = selectedIndication,
                        indicationId = indicationId,
                        route = route,
                        weightKg = weightValue,
                        useRenalContext = renalOn,
                        crCl = if (renalOn) crClValue else null,
                        useHepaticContext = hepaticOn,
                        childPugh = if (hepaticOn) childPugh else null,
                        patientPopulation = patientPopulation,
                    )
                )
            } catch (e: Exception) {
                Log.e("DrugDoseCalc", "calc failed", e)
                DoseResolution.Error("Dose calculation could not be completed. Verify the local source guidance.")
            }
        }
        resultState = resultState.complete(started.generation, requestKey, resolved)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = appCard),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MedPurple.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(medosIcon(MedosIcon.Calculator, AppSettings.iconStyle), null, tint = MedPurple, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Dose Calculator", fontSize = 15.sp, fontWeight = FontWeight.Black, color = appOnBg)
                    Text(drugName, fontSize = 12.sp, color = appTextSecondary, maxLines = 1)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(medosIcon(MedosIcon.Close, AppSettings.iconStyle), contentDescription = "Close dose calculator", tint = appTextSecondary)
                }
            }

            if (indications.isNotEmpty()) {
                Box {
                    OutlinedButton(
                        onClick = { indMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            indications.firstOrNull { it.id == indicationId }?.text
                                ?: "Select indication",
                            color = appOnSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        Icon(medosIcon(MedosIcon.Expand, AppSettings.iconStyle), null, tint = appTextSecondary)
                    }
                    DropdownMenu(expanded = indMenuOpen, onDismissRequest = { indMenuOpen = false }) {
                        indications.forEach { ind ->
                            DropdownMenuItem(
                                text = { Text(ind.text) },
                                onClick = { indicationId = ind.id; indMenuOpen = false }
                            )
                        }
                    }
                }
            }

            if (indicationId != null) {
                Box {
                    OutlinedButton(
                        onClick = { routeMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(route ?: "Select route", color = appOnSurface, modifier = Modifier.weight(1f), maxLines = 1)
                        Icon(medosIcon(MedosIcon.Expand, AppSettings.iconStyle), null, tint = appTextSecondary)
                    }
                    DropdownMenu(expanded = routeMenuOpen, onDismissRequest = { routeMenuOpen = false }) {
                        routes.forEach { sourceRoute ->
                            DropdownMenuItem(
                                text = { Text(sourceRoute) },
                                onClick = { route = sourceRoute; routeMenuOpen = false }
                            )
                        }
                    }
                }
            }

            if (populations.isNotEmpty()) {
                Box {
                    OutlinedButton(
                        onClick = { populationMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(patientPopulation ?: "Select patient population", color = appOnSurface, modifier = Modifier.weight(1f), maxLines = 1)
                        Icon(medosIcon(MedosIcon.Expand, AppSettings.iconStyle), null, tint = appTextSecondary)
                    }
                    DropdownMenu(expanded = populationMenuOpen, onDismissRequest = { populationMenuOpen = false }) {
                        populations.forEach { population ->
                            DropdownMenuItem(
                                text = { Text(population) },
                                onClick = { patientPopulation = population; populationMenuOpen = false }
                            )
                        }
                    }
                }
            }

            DoseTextField("Weight (kg; required only for weight-based local rules)", weight, KeyboardType.Decimal) { weight = it }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = renalOn,
                    onCheckedChange = { renalOn = it },
                    colors = CheckboxDefaults.colors(checkedColor = MedPurple)
                )
                Text("Renal", color = appOnSurface, modifier = Modifier.weight(1f), fontSize = 13.sp)
                Checkbox(
                    checked = hepaticOn,
                    onCheckedChange = { hepaticOn = it },
                    colors = CheckboxDefaults.colors(checkedColor = MedPurple)
                )
                Text("Hepatic", color = appOnSurface, modifier = Modifier.weight(1f), fontSize = 13.sp)
            }

            if (renalOn || hepaticOn) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (renalOn) {
                        Box(Modifier.weight(1f)) {
                            DoseTextField("CrCl mL/min", crcl, KeyboardType.Number) { crcl = it }
                        }
                    }
                    if (hepaticOn) {
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { cpMenuOpen = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    childPugh?.let { "Child-Pugh $it" } ?: "Select Child-Pugh class",
                                    color = appOnSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1
                                )
                                Icon(medosIcon(MedosIcon.Expand, AppSettings.iconStyle), null, tint = appTextSecondary)
                                DropdownMenu(
                                    expanded = cpMenuOpen,
                                    onDismissRequest = { cpMenuOpen = false }
                                ) {
                                    listOf("A", "B", "C").forEach { cls ->
                                        DropdownMenuItem(
                                            text = { Text("Class $cls") },
                                            onClick = { childPugh = cls; cpMenuOpen = false }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val r = resultState.currentResolution.takeIf { resultState.request == currentRequestKey }
            when {
                r == null -> Text("Complete the dosing context to calculate from local source data.", color = appTextSecondary, fontSize = 12.sp)
                r is DoseResolution.Exact -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                r.display,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                color = appOnBg,
                                lineHeight = 22.sp
                            )
                            Text("Final daily amount: ${trimNum(r.finalDose.perDayMg)} mg", fontSize = 12.sp, color = appTextSecondary)
                        }
                        Text(
                            "EXACT",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = MedGreen,
                            modifier = Modifier
                                .border(1.dp, MedGreen, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MedPurple.copy(alpha = 0.14f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MedPurple.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("PRESCRIPTION", fontSize = 10.sp, fontWeight = FontWeight.Black, color = MedPurple)
                            Spacer(Modifier.height(3.dp))
                            Text(r.prescription, fontSize = 14.sp, color = appOnBg, lineHeight = 20.sp)
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("Prescription", r.prescription))
                            }) {
                                Icon(medosIcon(MedosIcon.Copy, AppSettings.iconStyle), null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy prescription")
                            }
                        }
                    }
                }
                else -> Text(
                    when (r) {
                        is DoseResolution.NeedsClarification -> r.message
                        is DoseResolution.Unsupported -> r.message
                        is DoseResolution.Error -> r.message
                        is DoseResolution.Exact -> error("handled above")
                        null -> error("handled above")
                    },
                    color = appTextSecondary,
                    fontSize = 13.sp
                )
            }

            Text(
                "For clinical reference only — verify every dose against the full prescribing information.",
                fontSize = 11.sp,
                color = MedOrange
            )
        }
    }
}

// ─── Renal/Hepatic Dose Adjustment Calculator ─────────────────────────────────

private enum class DoseCalcTab { RENAL, HEPATIC }

@Composable
fun DosageCalculatorView() {
    var activeTab by remember { mutableStateOf(DoseCalcTab.RENAL) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Tab selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            listOf(DoseCalcTab.RENAL to "Renal (CrCl)", DoseCalcTab.HEPATIC to "Hepatic (Child-Pugh)")
                .forEach { (tab, label) ->
                    val sel = activeTab == tab
                    Surface(
                        onClick   = { activeTab = tab },
                        color     = if (sel) MedPurple.copy(alpha = 0.18f) else appCardInset,
                        shape     = RoundedCornerShape(10.dp),
                        border    = androidx.compose.foundation.BorderStroke(
                            1.dp, if (sel) MedPurple.copy(alpha = 0.7f) else androidx.compose.ui.graphics.Color.Transparent
                        ),
                        modifier  = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("drug-dose-tab-${tab.name.lowercase()}")
                            .semantics {
                                role = Role.Tab
                                this.selected = sel
                                stateDescription = if (sel) "$label selected" else "$label not selected"
                            }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier         = Modifier.padding(vertical = 10.dp)
                        ) {
                            Text(
                                label,
                                fontSize   = 12.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                color      = if (sel) MedPurple else appTextSecondary
                            )
                        }
                    }
                }
        }

        when (activeTab) {
            DoseCalcTab.RENAL    -> RenalDoseView()
            DoseCalcTab.HEPATIC  -> HepaticDoseView()
        }
    }
}

// ── Renal Dose — Cockcroft-Gault ─────────────────────────────────────────────

@Composable
private fun RenalDoseView() {
    var age    by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf("") }
    var scr    by remember { mutableStateOf("") }
    var sex by remember { mutableStateOf<ClinicalSex?>(null) }
    var crcl   by remember { mutableStateOf<Double?>(null) }
    var inputPrompt by remember { mutableStateOf<String?>(null) }
    var ckdStage by remember { mutableStateOf("") }
    var doseAdj  by remember { mutableStateOf("") }
    var doseColor by remember { mutableStateOf(MedGreen) }

    fun calculate() {
        val result = OrganCalculatorState.cockcroftGault(age.toDoubleOrNull(), weight.toDoubleOrNull(), scr.toDoubleOrNull(), sex)
        if (result !is OrganCalculation.Value) {
            crcl = null
            inputPrompt = when (result) {
                is OrganCalculation.Incomplete -> result.prompt
                is OrganCalculation.Invalid -> result.prompt
                is OrganCalculation.Value -> null
            }
            return
        }
        inputPrompt = null
        val cl = result.value
        crcl = cl
        when {
            cl >= 60 -> { ckdStage = "CKD Stage 1–2 / Normal-Mild"; doseColor = MedGreen }
            cl >= 30 -> { ckdStage = "CKD Stage 3 / Moderate"; doseColor = MedOrange }
            cl >= 15 -> { ckdStage = "CKD Stage 4 / Severe"; doseColor = MedOrange }
            cl >  0  -> { ckdStage = "CKD Stage 5 / ESRD"; doseColor = MedRed }
            else     -> { ckdStage = "Unable to calculate"; doseColor = MedRed }
        }
        doseAdj = if (cl > 0) {
            "Use the selected drug's specific local renal guidance; CrCl alone does not determine a dose."
        } else {
            "Check input values."
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Renal Dose Adjustment", fontSize = 18.sp, fontWeight = FontWeight.Black, color = MedPurple)
            Text("Cockcroft-Gault equation → CrCl → CKD stage", fontSize = 12.sp, color = appTextSecondary)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = appCard), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DoseTextField("Age (years)", age, KeyboardType.Number) { age = it }
                    DoseTextField("Weight (kg)", weight, KeyboardType.Decimal) { weight = it }
                    DoseTextField("Serum Creatinine (mg/dL)", scr, KeyboardType.Decimal) { scr = it }
                    Text("Sex (required)", color = appOnSurface, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = sex == ClinicalSex.MALE,
                            onClick = { sex = ClinicalSex.MALE; crcl = null },
                            label = { Text("Male") },
                        )
                        FilterChip(
                            selected = sex == ClinicalSex.FEMALE,
                            onClick = { sex = ClinicalSex.FEMALE; crcl = null },
                            label = { Text("Female (×0.85)") },
                        )
                    }
                    inputPrompt?.let { Text(it, color = MedOrange, fontSize = 12.sp) }
                }
            }
        }
        item {
            Button(
                onClick = { calculate() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MedPurple)
            ) {
                Icon(medosIcon(MedosIcon.Calculator, AppSettings.iconStyle), null)
                Spacer(Modifier.width(8.dp))
                Text("Calculate CrCl", fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
            }
        }
        crcl?.let { cl ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = doseColor.copy(alpha = 0.10f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, doseColor.copy(alpha = 0.5f)),
                    shape  = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("CrCl:", color = appTextSecondary, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Text("${"%.1f".format(cl)} mL/min", fontSize = 22.sp, fontWeight = FontWeight.Black, color = doseColor)
                        }
                        Text(ckdStage, color = doseColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        HorizontalDivider(color = doseColor.copy(alpha = 0.25f))
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(medosIcon(MedosIcon.Info, AppSettings.iconStyle), null, tint = doseColor, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(doseAdj, color = appOnSurface, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        Text(
                            "⚠ Always verify drug-specific renal dosing with prescribing information.",
                            fontSize = 11.sp, color = appTextSecondary, lineHeight = 15.sp
                        )
                    }
                }
            }
        }
    }
}

// ── Hepatic Dose — Child-Pugh ─────────────────────────────────────────────────

@Composable
private fun HepaticDoseView() {
    // Child-Pugh criteria scores (1-3 each)
    var bilirubin  by remember { mutableStateOf<Int?>(null) }
    var albumin    by remember { mutableStateOf<Int?>(null) }
    var inr        by remember { mutableStateOf<Int?>(null) }
    var ascites    by remember { mutableStateOf<Int?>(null) }
    var encephalop by remember { mutableStateOf<Int?>(null) }

    val classification = OrganCalculatorState.childPughClass(bilirubin, albumin, inr, ascites, encephalop)
    val classColor = when (classification?.classification) {
        "A" -> MedGreen
        "B" -> MedOrange
        "C" -> MedRed
        else -> MedOrange
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Hepatic Dose Adjustment", fontSize = 18.sp, fontWeight = FontWeight.Black, color = MedPurple)
            Text("Child-Pugh score → Class A/B/C", fontSize = 12.sp, color = appTextSecondary)
        }
        if (classification == null) item {
            Text("Select all five Child-Pugh criteria to calculate a class.", color = MedOrange, fontSize = 13.sp)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = appCard), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ChildPughRow("child-pugh-bilirubin", "Bilirubin (mg/dL)", listOf("< 2","2–3","> 3"), bilirubin) { bilirubin = it }
                    ChildPughRow("child-pugh-albumin", "Albumin (g/dL)",    listOf("> 3.5","2.8–3.5","< 2.8"), albumin) { albumin = it }
                    ChildPughRow("child-pugh-inr", "INR",                listOf("< 1.7","1.7–2.2","> 2.2"), inr)     { inr = it }
                    ChildPughRow("child-pugh-ascites", "Ascites",            listOf("None","Mild","Severe"), ascites) { ascites = it }
                    ChildPughRow("child-pugh-encephalopathy", "Encephalopathy",     listOf("None","Grade 1–2","Grade 3–4"), encephalop) { encephalop = it }
                }
            }
        }
        classification?.let { result -> item {
            Card(
                colors = CardDefaults.cardColors(containerColor = classColor.copy(alpha = 0.10f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, classColor.copy(alpha = 0.5f)),
                shape  = RoundedCornerShape(16.dp),
                modifier = Modifier.testTag("child-pugh-result")
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Score:", color = appTextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.width(8.dp))
                        Text("${result.score} / 15", fontSize = 22.sp, fontWeight = FontWeight.Black, color = classColor)
                        Spacer(Modifier.width(16.dp))
                        Surface(color = classColor.copy(alpha = 0.2f), shape = RoundedCornerShape(8.dp)) {
                            Text("Class ${result.classification}", modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                fontWeight = FontWeight.Black, color = classColor, fontSize = 14.sp)
                        }
                    }
                    HorizontalDivider(color = classColor.copy(alpha = 0.25f))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(medosIcon(MedosIcon.Info, AppSettings.iconStyle), null, tint = classColor, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Use the selected drug's specific local hepatic guidance; Child-Pugh class alone does not determine a dose.",
                            color = appOnSurface,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                    Text("⚠ Always verify drug-specific hepatic dosing with prescribing information.",
                        fontSize = 11.sp, color = appTextSecondary, lineHeight = 15.sp)
                }
            }
        } }
    }
}

// ─── Shared helpers ────────────────────────────────────────────────────────────

@Composable
private fun DoseTextField(label: String, value: String, keyType: KeyboardType, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value          = value,
        onValueChange  = onValueChange,
        label          = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = keyType),
        modifier       = Modifier.fillMaxWidth(),
        singleLine     = true,
        shape          = RoundedCornerShape(10.dp),
        colors         = OutlinedTextFieldDefaults.colors(
            focusedBorderColor      = MedPurple,
            unfocusedBorderColor    = appBorder,
            focusedContainerColor   = appCardInset,
            unfocusedContainerColor = appCardInset,
            focusedTextColor        = appOnSurface,
            unfocusedTextColor      = appOnSurface
        )
    )
}

@Composable
private fun DoseRow(label: String, rec: String, color: Color) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(label, color = appTextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(rec, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ChildPughRow(tag: String, label: String, options: List<String>, selected: Int?, onSelect: (Int) -> Unit) {
    Column(modifier = Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = appOnSurface, fontWeight = FontWeight.Medium, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, opt ->
                val score = i + 1
                val sel = selected == score
                Surface(
                    onClick  = { onSelect(score) },
                    color    = if (sel) MedPurple.copy(alpha = 0.2f) else appCardInset,
                    shape    = RoundedCornerShape(8.dp),
                    border   = androidx.compose.foundation.BorderStroke(
                        1.dp, if (sel) MedPurple.copy(alpha = 0.7f) else androidx.compose.ui.graphics.Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("$tag-score-$score")
                        .semantics {
                            role = Role.RadioButton
                            this.selected = sel
                            stateDescription = if (sel) "$opt selected" else "$opt not selected"
                        }
                ) {
                    Column(
                        modifier            = Modifier.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text       = score.toString(),
                            fontSize   = 14.sp,
                            fontWeight = FontWeight.Black,
                            color      = if (sel) MedPurple else appTextSecondary
                        )
                        Text(
                            text     = opt,
                            fontSize = 10.sp,
                            color    = if (sel) MedPurple else appTextSecondary,
                            lineHeight = 12.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DrugComparisonView() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Drug Comparison Tool coming soon", color = appTextSecondary)
    }
}
