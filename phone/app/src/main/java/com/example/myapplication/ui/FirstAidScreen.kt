package com.example.myapplication.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.FirstAidArtifactResolver
import com.example.myapplication.data.FirstAidAvailability
import com.example.myapplication.data.FirstAidHit
import com.example.myapplication.data.FirstAidLookupResponse
import com.example.myapplication.data.FirstAidRepository
import com.example.myapplication.data.FirstAidSearchResponse
import com.example.myapplication.data.MedicalQueryNormalizer
import com.example.myapplication.data.PdfBookEngine
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.data.validatedPdfPageIndex
import com.example.myapplication.ui.theme.MedPink
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

interface FirstAidGateway {
    suspend fun search(query: String, limit: Int = 80): FirstAidSearchResponse
    suspend fun findByHeadingId(headingId: String): FirstAidLookupResponse
}

private class RepositoryFirstAidGateway(
    private val repository: FirstAidRepository,
) : FirstAidGateway {
    override suspend fun search(query: String, limit: Int): FirstAidSearchResponse =
        repository.searchWithFallback(query, limit)

    override suspend fun findByHeadingId(headingId: String): FirstAidLookupResponse =
        repository.findByHeadingId(headingId)
}

object FirstAidTestTags {
    const val Query = "firstaid-query"
    const val Diagnostic = "firstaid-diagnostic"
    const val IntegrityWarning = "firstaid-integrity-warning"
    const val BroadenedMatch = "firstaid-broadened-match"
    fun result(headingId: String) = "firstaid-result-$headingId"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstAidScreen(
    initialHeadingId: String?,
    onBack: (() -> Unit)? = null,
    onOpenPdf: (bookPath: String?, page: Int?) -> Unit,
    onLinkClicked: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    gateway: FirstAidGateway? = null,
    initialQuery: String = "",
    onInitialHeadingConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val activeGateway = gateway ?: remember(context) {
        RepositoryFirstAidGateway(FirstAidRepository.from(context))
    }
    val pdfSession = remember(context) { FirstAidPdfSession(context.applicationContext) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var response by remember { mutableStateOf(FirstAidSearchResponse(emptyList())) }
    var selectedHit by remember { mutableStateOf<FirstAidHit?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }

    DisposableEffect(pdfSession) {
        onDispose { pdfSession.close() }
    }

    LaunchedEffect(query, activeGateway) {
        val normalized = MedicalQueryNormalizer().normalized(query)
        generation += 1
        val requestGeneration = generation
        if (normalized.normalized.isNotEmpty() && normalized.normalized.length < 2) {
            response = FirstAidSearchResponse(emptyList())
            isLoading = false
            return@LaunchedEffect
        }
        if (normalized.normalized.isNotEmpty()) delay(FIRST_AID_DEBOUNCE_MS)
        if (requestGeneration != generation) return@LaunchedEffect
        isLoading = true
        val loaded = try {
            withContext(Dispatchers.IO) { activeGateway.search(normalized.original, 80) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FirstAidSearchResponse(
                emptyList(),
                com.example.myapplication.data.FirstAidDiagnostics(
                    FirstAidAvailability.QUERY_FAILED,
                    error.message ?: "First Aid search failed.",
                ),
            )
        }
        if (requestGeneration == generation) {
            response = loaded
            isLoading = false
        }
    }

    LaunchedEffect(initialHeadingId, activeGateway) {
        val headingId = initialHeadingId?.trim().orEmpty()
        if (headingId.isNotEmpty()) {
            val resolved = try {
                withContext(Dispatchers.IO) { activeGateway.findByHeadingId(headingId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            coroutineContext.ensureActive()
            selectedHit = resolved?.hit
            if (resolved?.hit == null && resolved != null) {
                response = FirstAidSearchResponse(emptyList(), resolved.diagnostics)
            }
            onInitialHeadingConsumed()
        }
    }

    BackHandler(enabled = selectedHit != null) { selectedHit = null }

    Column(modifier.fillMaxSize().background(appBg)) {
        TopAppBar(
            windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
            title = { Text("First Aid", color = MedPink, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MedPink)
                    }
                }
            },
            actions = {
                RelatedContentButton(
                    source = "firstaid",
                    docId = selectedHit?.headingId,
                    accent = MedPink,
                    onOpen = onLinkClicked,
                )
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = appSurface),
        )

        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search First Aid headings…", color = appTextSecondary) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MedPink) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear", tint = appTextSecondary)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag(FirstAidTestTags.Query),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MedPink,
                    unfocusedBorderColor = appBorder,
                    focusedContainerColor = appSurface,
                    unfocusedContainerColor = appSurface,
                    focusedTextColor = appOnBg,
                    unfocusedTextColor = appOnBg,
                    cursorColor = MedPink,
                ),
            )

            val diagnostic = response.diagnostics
            if (diagnostic.availability != FirstAidAvailability.READY) {
                FirstAidDiagnosticCard(diagnostic.message ?: availabilityMessage(diagnostic.availability))
            } else {
                if (!diagnostic.message.isNullOrBlank()) {
                    FirstAidIntegrityCard(diagnostic.message)
                }
                if (response.broadenedMatch) {
                    FirstAidBroadenedMatchCard()
                }
                if (isLoading) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MedPink)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(320.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(response.hits, key = { "${it.headingId}:${it.edition}" }) { hit ->
                            FirstAidHitCard(hit, query, onClick = { selectedHit = hit })
                        }
                        if (response.hits.isEmpty()) {
                            item {
                                Box(
                                    Modifier.fillMaxWidth().padding(top = 80.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (query.isBlank()) "No First Aid headings available" else "No First Aid headings found",
                                        color = appTextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedHit?.let { hit ->
        FirstAidViewerDialog(
            hit = hit,
            session = pdfSession,
            onDismiss = { selectedHit = null },
            onOpenPdf = {
                selectedHit = null
                onOpenPdf(hit.verifiedPdfPath, hit.page)
            },
        )
    }
}

@Composable
private fun FirstAidBroadenedMatchCard() {
    Surface(
        color = MedPink.copy(alpha = 0.08f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(FirstAidTestTags.BroadenedMatch)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            "No heading matched every term, so these are broader matches from the installed First Aid index.",
            color = appOnSurface,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun FirstAidIntegrityCard(message: String) {
    Surface(
        color = MedPink.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(FirstAidTestTags.IntegrityWarning)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(message, color = appOnSurface, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun FirstAidDiagnosticCard(message: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(FirstAidTestTags.Diagnostic)
            .semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("First Aid unavailable", color = MedPink, fontWeight = FontWeight.Black, fontSize = 17.sp)
            Text(message, color = appOnSurface, fontSize = 13.sp, lineHeight = 19.sp)
            Text(
                "Expected index: firstaid/firstaid_index.sqlite",
                color = appTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun FirstAidHitCard(hit: FirstAidHit, query: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = appSurface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag(FirstAidTestTags.result(hit.headingId)),
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Description, contentDescription = null, tint = MedPink, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    hit.title,
                    color = appOnSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hit.hierarchy.isNotBlank() && hit.hierarchy != hit.title) {
                    Text(
                        hit.hierarchy,
                        color = MedPink.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hit.snippet.isNotBlank()) {
                    Text(
                        highlightedSnippet(hit.snippet, query),
                        color = appTextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "Page ${hit.page} · ${hit.edition.ifBlank { "First Aid" }} · ${hit.bookLabel}",
                    color = appTextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FirstAidViewerDialog(
    hit: FirstAidHit,
    session: FirstAidPdfSession,
    onDismiss: () -> Unit,
    onOpenPdf: () -> Unit,
) {
    // API 36 full-screen Dialog windows can report a zero navigation-bar inset even while the
    // system bar occludes the footer. Preserve a real larger inset, with one standard-bar floor.
    val footerBottomPadding = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
        .coerceAtLeast(48.dp)
    var bitmap by remember(hit.headingId, hit.edition) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(hit.headingId, hit.edition) { mutableStateOf(true) }
    var error by remember(hit.headingId, hit.edition) { mutableStateOf<String?>(null) }
    var scale by remember(hit.headingId, hit.edition) { mutableFloatStateOf(1f) }
    var translationX by remember(hit.headingId, hit.edition) { mutableFloatStateOf(0f) }
    var translationY by remember(hit.headingId, hit.edition) { mutableFloatStateOf(0f) }

    LaunchedEffect(hit.headingId, hit.edition, hit.verifiedPdfPath) {
        loading = true
        error = null
        var unowned: Bitmap? = null
        try {
            // Native Pdfium rendering itself is not cancellable. Always receive ownership of the
            // returned bitmap, then observe cancellation, so a dismissed dialog cannot leak it.
            unowned = withContext(Dispatchers.IO + NonCancellable) { session.render(hit) }
            coroutineContext.ensureActive()
            bitmap = unowned
            unowned = null
            if (bitmap == null) error = "Could not render this indexed region. Open its verified PDF page instead."
        } finally {
            unowned?.takeUnless(Bitmap::isRecycled)?.recycle()
            loading = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = appBg) {
            Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().background(appSurface).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(color = MedPink.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp)) {
                        Icon(
                            Icons.Outlined.LocalHospital,
                            contentDescription = null,
                            tint = MedPink,
                            modifier = Modifier.padding(8.dp).size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(hit.title, color = appOnSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text("${hit.bookLabel} · page ${hit.page}", color = appTextSecondary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = appOnSurface)
                    }
                }

                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        loading -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MedPink)
                        }
                        bitmap != null -> {
                            val rendered = bitmap!!
                            DisposableEffect(rendered) {
                                onDispose { rendered.takeUnless(Bitmap::isRecycled)?.recycle() }
                            }
                            Box(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(appSurface)
                                    .padding(6.dp)
                                    .pointerInput(hit.headingId) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            scale = (scale * zoom).coerceIn(1f, 4f)
                                            val bound = 520f * (scale - 1f)
                                            translationX = (translationX + pan.x).coerceIn(-bound, bound)
                                            translationY = (translationY + pan.y).coerceIn(-bound, bound)
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    rendered.asImageBitmap(),
                                    contentDescription = hit.title,
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = translationX
                                        translationY = translationY
                                    },
                                )
                            }
                        }
                        else -> Text(error ?: "Snippet unavailable", color = appTextSecondary, fontSize = 13.sp)
                    }

                    if (hit.hierarchy.isNotBlank()) {
                        Text(hit.hierarchy, color = MedPink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (hit.snippet.isNotBlank()) {
                        Text(hit.snippet, color = appOnSurface, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }

                Button(
                    onClick = onOpenPdf,
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 16.dp,
                            top = 16.dp,
                            end = 16.dp,
                            bottom = 16.dp + footerBottomPadding,
                        ),
                    colors = ButtonDefaults.buttonColors(containerColor = MedPink),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Open verified PDF · page ${hit.page}", fontWeight = FontWeight.Bold)
                }
            }

            // Reader tools: MedOsApp-like floating toolkit + bottom-sheet notes card.
            PdfReaderNotesHost(
                documentId = hit.verifiedPdfPath.ifBlank { "${hit.bookId}:${hit.headingId}" },
                currentPage = (hit.page - 1).coerceAtLeast(0),
                selectedText = null,
                fallbackText = hit.title,
                onClearSelection = {},
                onJumpToPage = { _ -> },
                source = ReaderSource.FIRST_AID,
                modifier = Modifier.fillMaxSize(),
            )
            }
        }
    }
}

private fun highlightedSnippet(text: String, query: String) = buildAnnotatedString {
    append(text)
    val lower = text.lowercase(Locale.ROOT)
    MedicalQueryNormalizer().normalized(query).tokens.forEach { token ->
        var start = lower.indexOf(token)
        while (start >= 0) {
            if (start < text.length) {
                addStyle(
                    SpanStyle(
                        color = MedPink,
                        background = MedPink.copy(alpha = 0.12f),
                        fontWeight = FontWeight.SemiBold,
                    ),
                    start,
                    (start + token.length).coerceAtMost(text.length),
                )
            }
            start = lower.indexOf(token, start + token.length)
        }
    }
}

private class FirstAidPdfSession(
    private val context: Context,
) : Closeable {
    private var path: String? = null
    private var engine: PdfBookEngine? = null
    private var closed = false

    @Synchronized
    fun render(hit: FirstAidHit): Bitmap? {
        if (closed) return null
        val file = runCatching { File(hit.verifiedPdfPath).canonicalFile }.getOrNull()
            ?.takeIf { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
            ?: return null
        if (path != file.absolutePath || engine == null) {
            engine?.close()
            engine = PdfBookEngine.open(context, file)
            path = file.absolutePath
        }
        val active = engine ?: return null
        val pageIndex = validatedPdfPageIndex(hit.page, active.pageCount) ?: return null
        val region = hit.coordinates
        return if (region == null) {
            active.renderPage(pageIndex, 1080)
        } else {
            active.renderPageRegion(pageIndex, region.x0, region.y0, region.x1, region.y1, 1080)
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        engine?.close()
        engine = null
        path = null
    }
}

fun resolveFirstAidBookPath(context: Context, bookId: String?): String? {
    val safeId = bookId?.trim()?.takeIf(String::isNotBlank) ?: return null
    return FirstAidArtifactResolver(DatabaseManager.dataDirectories(context)).resolve(safeId)?.canonicalPath
}

private fun availabilityMessage(availability: FirstAidAvailability): String = when (availability) {
    FirstAidAvailability.INDEX_MISSING -> "Add the First Aid heading index and matching PDF to the offline data bundle."
    FirstAidAvailability.SCHEMA_UNSUPPORTED -> "The installed First Aid index uses an unsupported schema. Rebuild or update the data pack."
    FirstAidAvailability.PDF_MISSING -> "The exact PDF referenced by this First Aid index is missing."
    FirstAidAvailability.INDEX_INVALID -> "The installed First Aid index contains invalid page or region data."
    FirstAidAvailability.QUERY_FAILED -> "The First Aid index could not be read. Re-copy or rebuild the data pack."
    FirstAidAvailability.READY -> ""
}

private const val FIRST_AID_DEBOUNCE_MS = 220L
