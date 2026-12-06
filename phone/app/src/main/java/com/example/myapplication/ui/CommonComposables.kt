package com.example.myapplication.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.QbankRepository
import com.example.myapplication.data.ReaderDocument
import com.example.myapplication.data.ReaderPositionKey
import com.example.myapplication.data.ReaderPrefs
import com.example.myapplication.data.SearchDefinition
import com.example.myapplication.data.SearchResult
import com.example.myapplication.data.SearchSource
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@Composable
fun SearchResultCard(
    result: SearchResult,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // app* tokens already resolve light/dark via LocalDarkTheme.
    val surface = appCard
    val textPri = appOnSurface
    val textSec = appTextSecondary

    MedosCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column {
            Row(
                modifier           = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment  = Alignment.CenterVertically
            ) {
                Text(
                    text       = result.title,
                    fontWeight = FontWeight.Bold,
                    fontSize   = 16.sp,
                    color      = textPri,
                    modifier   = Modifier.weight(1f)
                )
                SourceBadge(result.source)
            }
            if (result.previewText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text     = result.previewText,
                    fontSize = 13.sp,
                    color    = textSec,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // Inline thumbnail for Clinic Consult algorithm images (id = "image:<file>").
            if (result.source == SearchSource.DISEASES &&
                result.kind == "clinic_image" &&
                result.id.startsWith("image:")
            ) {
                Spacer(modifier = Modifier.height(10.dp))
                LocalImageThumb(
                    filename = result.id.removePrefix("image:"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
            if (!result.extra.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = result.extra, fontSize = 11.sp, color = MedTeal, fontWeight = FontWeight.Medium)
            }
            // Inline expandable preview for UWorld tables/exhibits (id = "exhibit:<bank>:<id>").
            if (result.source == SearchSource.QBANK &&
                result.kind == "uworld_table" &&
                result.id.contains(":")
            ) {
                Spacer(modifier = Modifier.height(4.dp))
                InlineUworldTable(result.id)
            }
        }
    }
}

/** Collapsible inline preview of a UWorld table/exhibit, rendered from the on-device qbank DB. */
@Composable
fun InlineUworldTable(exhibitRef: String) {
    val context = LocalContext.current
    val iconStyle = AppSettings.iconStyle
    val lease = rememberContentLease(context, exhibitRef)
    val readContext = remember(context, lease) { com.example.myapplication.data.MediaReadContext(context, lease) }
    var failure by remember(lease) { mutableStateOf<com.example.myapplication.crypto.ContentFailure?>(null) }
    var expanded by remember(exhibitRef) { mutableStateOf(false) }
    var html by remember(exhibitRef, lease) { mutableStateOf<String?>(null) }
    var loading by remember(exhibitRef, lease) { mutableStateOf(false) }

    val ref = exhibitRef.removePrefix("exhibit:")
    val bank = ref.substringBefore(":")
    val exhibitId = ref.substringAfterLast(":").filter { it.isDigit() }
    val mediaBaseUrl = remember(bank) {
        "file://" + DatabaseManager.getQbankMediaDir(context, bank).absolutePath.trimEnd('/') + "/"
    }

    Column(Modifier.fillMaxWidth()) {
        TextButton(
            onClick = { expanded = !expanded },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Icon(
                medosIcon(if (expanded) MedosIcon.Collapse else MedosIcon.Table, iconStyle),
                contentDescription = null, tint = MedOrange,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(if (expanded) "Hide table" else "Preview table", color = MedOrange, fontSize = 12.sp)
        }
        if (expanded) key(lease) {
            LaunchedEffect(exhibitRef) {
                if (html == null) {
                    loading = true
                    try {
                        val loaded = withContext(Dispatchers.IO) { QbankRepository.exhibitHtml(readContext, bank, exhibitId) }
                        lease.current { html = loaded }
                    } catch (error: com.example.myapplication.crypto.ContentFailure) { failure = error }
                    loading = false
                }
            }
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
                    CircularProgressIndicator(color = MedOrange, modifier = Modifier.size(22.dp))
                }
                failure != null -> Column { Text(failure?.message.orEmpty()); ContentPasswordAction() }
                html != null -> CompositionLocalProvider(LocalQbankLease provides lease) { MedOSWebView(
                    htmlContent = html!!,
                    baseUrl = mediaBaseUrl,
                    accentColor = "#F59E0B",
                    sourceClass = "qbank-exhibit",
                    autoHeight = true,
                    maxAutoHeight = 2600.dp,
                    onTermClicked = {},
                    onLinkClicked = {},
                    modifier = Modifier.fillMaxWidth()
                )
                    if (html?.contains("medos-content://settings") == true) ContentPasswordAction()
                }
                else -> Text(
                    "Table preview unavailable.",
                    color = appTextSecondary, fontSize = 12.sp,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }
    }
}

/** Lazily decodes a Clinic Consult JPG (downsampled) from the on-device image dir. */
@Composable
fun LocalImageThumb(filename: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(filename) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(filename) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                val file = DatabaseManager.getCliniconsImageFile(context, filename) ?: return@withContext null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    bitmap?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Fit
        )
    }
}

/** Section header above a source's result group: source badge + result count. */
@Composable
fun SearchSectionHeader(source: SearchSource, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SourceBadge(source)
        Text(
            text = if (count == 1) "1 result" else "$count results",
            fontSize = 11.sp,
            color = appTextSecondary,
            fontWeight = FontWeight.Medium
        )
    }
}

/** Definition chip (UMLS concept / glossary term) shown atop the result list.
 *  When a CUI is available, the card is tappable to open the cross-source concept card. */
@Composable
fun DefinitionCard(def: SearchDefinition, onShowRelated: (() -> Unit)? = null) {
    val clickable = onShowRelated != null && !def.cui.isNullOrBlank()
    val iconStyle = AppSettings.iconStyle
    Card(
        onClick = { if (clickable) onShowRelated?.invoke() },
        enabled = clickable,
        colors = CardDefaults.cardColors(containerColor = MedTeal.copy(alpha = 0.10f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = def.term,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MedTeal,
                    modifier = Modifier.weight(1f)
                )
                if (!def.source.isNullOrBlank()) {
                    Text(
                        text = def.source,
                        fontSize = 10.sp,
                        color = appTextSecondary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (!def.expansion.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = def.expansion,
                    fontSize = 13.sp,
                    color = appOnSurface,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (!def.definition.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = def.definition,
                    fontSize = 12.sp,
                    color = appTextSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (clickable) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        medosIcon(MedosIcon.Hub, iconStyle), contentDescription = null,
                        tint = MedTeal, modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Related across MedOS",
                        color = MedTeal, fontSize = 11.sp, fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun SourceBadge(source: SearchSource) {
    Surface(
        color = source.accentColor().copy(alpha = 0.15f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = source.displayName(),
            color = source.accentColor(),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/** True for offline figure URLs (file://, data:, Images/, …) or medos-image: prefix. */
fun isReaderImageUrl(url: String): Boolean {
    val u = url.trim()
    if (u.isEmpty()) return false
    if (u.startsWith("medos-image:", ignoreCase = true)) return true
    if (u.startsWith("data:image", ignoreCase = true)) return true
    val path = u.substringBefore('#').substringBefore('?').lowercase()
    if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
        path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") ||
        path.endsWith(".bmp")
    ) return true
    if ("/images/" in path || "/media/" in path || "/figures/" in path) return true
    return false
}

fun stripMedosImagePrefix(raw: String): String {
    val url = raw.trim()
    return if (url.startsWith("medos-image:", ignoreCase = true)) url.substringAfter(':') else url
}

fun resolveReaderMediaUrl(baseUrl: String, raw: String): String {
    var url = stripMedosImagePrefix(raw)
    // Never URL-decode data: URIs — '+' in base64 becomes space and corrupts the image.
    if (url.startsWith("data:", true)) return url
    url = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
    if (url.startsWith("http://", true) || url.startsWith("https://", true) ||
        url.startsWith("file://", true)
    ) return url
    val base = baseUrl.trimEnd('/') + "/"
    return base + url.trimStart('/')
}

/**
 * Full-page article WebView with per-source/document reading-position persistence.
 * Scroll callbacks do not enter Compose state; only whole-percent progress changes
 * recompose the surrounding chrome.
 */
@Composable
fun PersistedReaderWebView(
    document: ReaderDocument,
    accentColor: String,
    sourceClass: String,
    modifier: Modifier = Modifier,
    outlineTarget: OutlineTarget? = null,
    findQuery: String? = null,
    findNextRequest: ReaderFindNextRequest? = null,
    onFindResultChanged: (activeMatch: Int, totalMatches: Int) -> Unit = { _, _ -> },
    onReadingProgressChanged: (Float) -> Unit = {},
    onChromeVisibilityChanged: (Boolean) -> Unit = {},
    onSectionChanged: (ReaderSection) -> Unit = {},
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    onImageClicked: ((url: String, title: String, caption: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val positionKey = remember(document.source, document.id) {
        ReaderPositionKey(document.source, document.id)
    }
    val initialPosition = remember(positionKey) { ReaderPrefs.readPosition(context, positionKey) }
    val latestPosition = remember(positionKey) { AtomicReference<ReaderScrollPosition?>(null) }
    val pendingSave = remember(positionKey) { AtomicReference<Job?>(null) }
    val lastProgressPercent = remember(positionKey) { AtomicInteger(-1) }
    val currentProgressCallback by rememberUpdatedState(onReadingProgressChanged)

    DisposableEffect(positionKey) {
        onDispose {
            pendingSave.getAndSet(null)?.cancel()
            latestPosition.get()?.let { ReaderPrefs.savePosition(context, positionKey, it.scrollY) }
        }
    }

    MedOSWebView(
        htmlContent = document.html,
        modifier = modifier,
        baseUrl = document.baseUrl,
        accentColor = accentColor,
        sourceClass = sourceClass,
        documentIdentity = positionKey.preferenceKey,
        localUtdCalculator = document.source == com.example.myapplication.data.ReaderSource.UTD && document.localCalculator,
        outlineTarget = outlineTarget,
        initialScrollPosition = latestPosition.get()?.scrollY ?: initialPosition,
        onScrollPositionChanged = { position ->
            latestPosition.set(position)
            pendingSave.getAndSet(
                scope.launch {
                    delay(500)
                    ReaderPrefs.savePosition(context, positionKey, position.scrollY)
                },
            )?.cancel()
            val percent = (position.progress.coerceIn(0f, 1f) * 100f).toInt()
            if (lastProgressPercent.getAndSet(percent) != percent) {
                currentProgressCallback(percent / 100f)
            }
        },
        onChromeVisibilityChanged = onChromeVisibilityChanged,
        onSectionChanged = onSectionChanged,
        findQuery = findQuery,
        findNextRequest = findNextRequest,
        onFindResultChanged = onFindResultChanged,
        onTermClicked = onTermClicked,
        onLinkClicked = onLinkClicked,
        onImageClicked = onImageClicked,
        readerNotesDocument = ReaderNotesDocument(document.source, document.id),
    )
}

@Composable
fun ReaderFindBar(
    query: String,
    onQueryChange: (String) -> Unit,
    activeMatch: Int,
    totalMatches: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    val readerAccent = if (LocalDarkTheme.current) accent else MaterialTheme.colorScheme.primary
    val iconStyle = AppSettings.iconStyle
    Surface(color = appCard, modifier = modifier.fillMaxWidth().testTag("reader-find-bar")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                leadingIcon = { Icon(medosIcon(MedosIcon.Search, iconStyle), contentDescription = null, tint = readerAccent) },
                placeholder = { Text("Find in article") },
                modifier = Modifier.weight(1f).testTag("reader-find-query"),
            )
            Text(
                text = when {
                    query.isBlank() -> ""
                    totalMatches <= 0 -> "0/0"
                    else -> "${activeMatch + 1}/$totalMatches"
                },
                color = appTextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            IconButton(onClick = onPrevious, enabled = totalMatches > 0, modifier = Modifier.testTag("reader-find-previous")) {
                Icon(medosIcon(MedosIcon.Collapse, iconStyle), contentDescription = "Previous match", tint = readerAccent)
            }
            IconButton(onClick = onNext, enabled = totalMatches > 0, modifier = Modifier.testTag("reader-find-next")) {
                Icon(medosIcon(MedosIcon.Expand, iconStyle), contentDescription = "Next match", tint = readerAccent)
            }
            IconButton(onClick = onClose, modifier = Modifier.testTag("reader-find-close")) {
                Icon(medosIcon(MedosIcon.Close, iconStyle), contentDescription = "Close article search", tint = readerAccent)
            }
        }
    }
}

/** Prefer full-res AMBOSS `big_*` files over thumbnails (desktop /amboss/image workflow). */
private fun preferFullResImage(candidates: Collection<File>): File? {
    val existing = candidates.filter { it.isFile && it.length() > 0L }
    if (existing.isEmpty()) return null
    existing.firstOrNull { it.name.startsWith("big_", ignoreCase = true) }?.let { return it }
    // Largest file wins when names don't follow big_/thumb_ convention.
    return existing.maxByOrNull { it.length() }
}

/** Resolve an offline figure to a real on-disk file (AMBOSS Images/, thumbs → big_, …). */
fun resolveReaderImageFile(baseUrl: String, raw: String): File? {
    var url = stripMedosImagePrefix(raw)
    if (url.startsWith("data:", true)) return null
    url = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
    // Mirror desktop: always try the full-size sibling first.
    url = url
        .replace(Regex("""(?i)(^|[/\\])thumb_"""), "$1big_")
        .replace(Regex("""(?i)(^|[/\\])small_"""), "$1big_")

    val basePath = baseUrl
        .removePrefix("file://")
        .removePrefix("FILE://")
        .trimEnd('/')

    val seeds = mutableListOf<String>()
    when {
        url.startsWith("file:", true) -> {
            val uri = Uri.parse(url)
            uri.path?.let { seeds += it }
            seeds += url.removePrefix("file://").removePrefix("file:")
        }
        url.startsWith("/") -> seeds += url
        else -> {
            seeds += "$basePath/${url.trimStart('/')}"
            seeds += url.trimStart('/')
            val fileName = url.substringAfterLast('/').substringAfterLast('\\')
            if (fileName.isNotBlank() && '.' in fileName) {
                seeds += "$basePath/Images/$fileName"
            }
            // AMBOSS internal tokens like L9961222b0645… → try Images/big_<id>.jpg
            val token = url.trim().removePrefix("L").removePrefix("l")
            if (token.length in 8..40 && token.all { it.isLetterOrDigit() }) {
                seeds += "$basePath/Images/big_$token.jpg"
                seeds += "$basePath/Images/$token.jpg"
                seeds += "$basePath/Images/big_${token.take(13)}.jpg"
            }
        }
    }

    val candidates = LinkedHashSet<File>()
    fun addVariants(path: String) {
        val clean = path.trim().removePrefix("file://")
        if (clean.isBlank()) return
        val f = File(clean)
        val name = f.name
        val parent = f.parentFile
        // Prefer big_ candidates before the original thumb path.
        if (parent != null && name.startsWith("thumb_", ignoreCase = true)) {
            candidates += File(parent, "big_" + name.substringAfter('_'))
        }
        if (parent != null && name.startsWith("small_", ignoreCase = true)) {
            candidates += File(parent, "big_" + name.substringAfter('_'))
        }
        if (parent != null && !name.startsWith("big_", ignoreCase = true) &&
            (name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) || name.endsWith(".png", true))
        ) {
            candidates += File(parent, "big_$name")
        }
        candidates += f
        candidates += File(clean.replace("/images/", "/Images/").replace("\\images\\", "\\Images\\"))
        candidates += File(clean.replace("/Images/", "/images/").replace("\\Images\\", "\\images\\"))
        if (!name.contains('/') && basePath.isNotBlank()) {
            if (name.startsWith("thumb_", true) || name.startsWith("small_", true)) {
                val big = "big_" + name.substringAfter('_')
                candidates += File("$basePath/Images/$big")
            } else if (!name.startsWith("big_", true)) {
                candidates += File("$basePath/Images/big_$name")
            }
            candidates += File("$basePath/Images/$name")
            candidates += File("$basePath/images/$name")
        }
    }
    seeds.forEach { addVariants(it) }
    return preferFullResImage(candidates)
}

/** Decode on-disk full-res figure (preferred) or data:image…;base64,… fallback. */
fun decodeReaderBitmap(baseUrl: String, raw: String): Pair<android.graphics.Bitmap?, String?> {
    val url = stripMedosImagePrefix(raw)

    // Always try the on-disk Images/ big_ file first — even if the click payload
    // is still a data: URI thumb, resolveReaderImageFile won't match it, so we
    // only decode base64 after file lookup fails for non-data URLs.
    if (!url.startsWith("data:", ignoreCase = true)) {
        val file = resolveReaderImageFile(baseUrl, url)
        if (file != null) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            val maxEdge = 4096
            while ((bounds.outWidth / sample) > maxEdge || (bounds.outHeight / sample) > maxEdge) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                ?: return null to "Could not decode ${file.name}"
            return bmp to null
        }
        return null to "Figure file not found on device."
    }

    val comma = url.indexOf(',')
    if (comma < 0) return null to "Invalid embedded image"
    val meta = url.substring(0, comma)
    val payload = url.substring(comma + 1)
    return try {
        val bytes = if (meta.contains(";base64", ignoreCase = true)) {
            Base64.decode(payload, Base64.DEFAULT)
        } else {
            java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.ISO_8859_1)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxEdge = 4096
        while ((bounds.outWidth / sample) > maxEdge || (bounds.outHeight / sample) > maxEdge) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (bmp == null) null to "Could not decode embedded image"
        else bmp to null
    } catch (_: Exception) {
        null to "Could not decode embedded image"
    }
}

/**
 * Fullscreen figure viewer for AMBOSS / UWorld / other offline HTML readers.
 * Loads the JPEG/PNG from disk directly — WebView file:// dialogs often stay blank
 * on modern Android.
 */
@Composable
fun ReaderImageDialog(
    imageUrl: String,
    title: String = "Figure",
    caption: String = "",
    baseUrl: String = "file:///android_asset/",
    accentColor: String = "#2DD4BF",
    onDismiss: () -> Unit
) {
    var bitmap by remember(imageUrl, baseUrl) { mutableStateOf<ImageBitmap?>(null) }
    var error by remember(imageUrl, baseUrl) { mutableStateOf<String?>(null) }
    var scale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var offsetX by remember(imageUrl) { mutableFloatStateOf(0f) }
    var offsetY by remember(imageUrl) { mutableFloatStateOf(0f) }
    val displayTitle = title.ifBlank { "Figure" }
    val iconStyle = AppSettings.iconStyle
    val displayCaption = caption.trim().let { cap ->
        if (cap.isNotEmpty() && !cap.equals(displayTitle, ignoreCase = true)) cap else ""
    }
    // Some API 36 Dialog windows report zero navigation-bar insets. Keep a
    // deterministic gesture-safe footer even when the platform inset is absent.
    val captionSafeBottom = maxOf(
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        48.dp,
    )

    LaunchedEffect(imageUrl, baseUrl) {
        bitmap = null
        error = null
        val loaded = withContext(Dispatchers.IO) {
            val (bmp, err) = decodeReaderBitmap(baseUrl, imageUrl)
            (bmp?.asImageBitmap()) to err
        }
        bitmap = loaded.first
        error = loaded.second
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = appBg) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(appCard)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = displayTitle,
                        color = appOnSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = medosIcon(MedosIcon.Close, iconStyle),
                            contentDescription = "Close figure",
                            tint = appOnSurface
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(appBg)
                        .pointerInput(imageUrl) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                if (scale > 1.01f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        bitmap != null -> {
                            Image(
                                bitmap = bitmap!!,
                                contentDescription = displayTitle,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offsetX
                                        translationY = offsetY
                                    }
                            )
                        }
                        error != null -> {
                            Column(
                                Modifier
                                    .padding(24.dp)
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(error!!, color = appTextSecondary, fontSize = 14.sp)
                                val hint = resolveReaderMediaUrl(baseUrl, imageUrl)
                                Text(
                                    if (hint.startsWith("data:", true)) "Embedded image"
                                    else hint.take(120),
                                    color = appTextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        else -> {
                            CircularProgressIndicator(color = MedTeal)
                        }
                    }
                }

                if (displayCaption.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(appCard)
                            .testTag("reader-image-caption-safe")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Text(
                                text = displayCaption,
                                color = appTextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                        Spacer(Modifier.fillMaxWidth().height(captionSafeBottom))
                    }
                }
            }
        }
    }
}

/**
 * Shared card surface for screen chrome and discrete app surfaces.
 *
 * Content is a [ColumnScope] with 16 dp inner padding, an 18 dp radius and a
 * 1 dp border. Long free prose (article bodies, question stems, explanations)
 * stays outside this component so reading width is never reduced.
 */
@Composable
fun MedosCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tagged = if (testTag != null) modifier.testTag(testTag) else modifier
    val shape = RoundedCornerShape(18.dp)
    val colors = CardDefaults.cardColors(
        containerColor = appCard,
        contentColor = appOnSurface,
    )
    val border = BorderStroke(1.dp, appCardBorder)
    val elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = tagged.fillMaxWidth(),
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    } else {
        Card(
            modifier = tagged.fillMaxWidth(),
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    }
}

/**
 * Standard icon / title / subtitle / trailing row used by Home links, More
 * items, content-password rows and Modules/Logs rows.
 */
@Composable
fun MedosCardRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MedTeal,
    onClick: (() -> Unit)? = null,
    testTag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    MedosCard(modifier = modifier, onClick = onClick, testTag = testTag) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = appOnSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = appTextSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
            }
        }
        if (content != null) {
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** Wraps a top app bar or custom header row in the standard MedOS card chrome. */
@Composable
fun MedosTopBarCard(
    modifier: Modifier = Modifier,
    testTag: String? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .let { if (testTag != null) it.testTag(testTag) else it },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = appCard, contentColor = appOnSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, appCardBorder),
    ) {
        content()
    }
}

@Composable
fun MedosScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backTestTag: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    asCard: Boolean = true,
) {
    val iconStyle = AppSettings.iconStyle
    val headerRow: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(
                    start = if (onBack != null) 4.dp else 16.dp,
                    end = 16.dp,
                    top = 6.dp,
                    bottom = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier,
                ) {
                    Icon(medosIcon(MedosIcon.Back, iconStyle), contentDescription = "Back")
                }
            }
            Column(
                modifier = Modifier.weight(1f).padding(start = if (onBack != null) 2.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = appTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }

    if (asCard) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = appCard,
                contentColor = appOnSurface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            border = BorderStroke(1.dp, appCardBorder),
        ) {
            headerRow()
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = appBg,
            contentColor = appOnBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            headerRow()
        }
    }
}
