package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.HighlightOff
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medos.mobile.PdfPageCanvas
import com.medos.mobile.loadPdfHighlights
import com.medos.mobile.preloadPdfPages
import com.medos.mobile.savePdfHighlights
import com.medos.mobile.data.AppData
import com.medos.mobile.data.AppSettings
import com.medos.mobile.data.LibraryFile
import com.medos.mobile.data.PdfHighlight
import com.medos.mobile.data.SavedHighlight
import com.medos.mobile.data.pdfNotesKey
import com.medos.mobile.ui.components.BottomDock
import com.medos.mobile.ui.components.DockButton
import com.medos.mobile.ui.components.DockDivider
import com.medos.mobile.ui.sheets.ReaderToolsSheet
import com.medos.mobile.ui.highlightStamp
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val HighlightColors = listOf(
    0x55FFC107L to "Yellow", 0x554CAF50L to "Green",
    0x554F86E5L to "Blue", 0x55E91E63L to "Pink",
)

/**
 * A real in-app PDF reader. The page fills the screen under a normal reader header, and every
 * control lives in the bottom dock (page turn, highlight, notes, page index, reader tools) so
 * nothing crowds the status bar. Continuous mode scrolls page after page without stopping between
 * them; highlights are stored as normalised coordinates in /sdcard/MedOs/pdf-notes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(data: AppData, settings: AppSettings, vm: com.medos.mobile.data.AppViewModel, book: LibraryFile, onBack: () -> Unit) {
    val key = remember(book.path) { pdfNotesKey(book.path) }
    var highlights by remember(book.path) { mutableStateOf(loadPdfHighlights(key)) }
    var page by rememberSaveable(book.path) { mutableIntStateOf(0) }
    var pageCount by remember { mutableIntStateOf(0) }
    var zoom by rememberSaveable(book.path) { mutableFloatStateOf(1f) }
    var highlighting by remember { mutableStateOf(false) }
    var color by remember { mutableStateOf(HighlightColors[0].first) }
    var error by remember { mutableStateOf<String?>(null) }
    var notesOpen by remember { mutableStateOf(false) }
    var indexOpen by remember { mutableStateOf(false) }
    var toolsOpen by remember { mutableStateOf(false) }
    var jumpPage by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PdfHighlight?>(null) }
    var draftNote by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reader = data.reader
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val continuous = settings.continuousReading

    fun addHighlight(h: PdfHighlight) {
        highlights = highlights + h
        data.addHighlight(
            SavedHighlight(
                id = h.id, kind = "Library", source = book.name,
                anchor = "Page ${h.page + 1} highlight", color = h.color,
                locator = "pdf:${book.path}", createdAt = highlightStamp(),
                coords = "${h.page}:${h.x}:${h.y}:${h.w}:${h.h}",
            ),
        )
    }

    fun removeHighlight(id: String) {
        highlights = highlights.filterNot { it.id == id }
        data.highlights.firstOrNull { it.id == id }?.let(data::removeHighlight)
        editing = null
    }

    // Jumping is explicit: only a page turn or the page index scrolls the continuous list. Tracking
    // the first visible page must never scroll it back, or the list fights the finger and stutters.
    fun goToPage(target: Int, smooth: Boolean = true) {
        if (pageCount <= 0) return
        val next = target.coerceIn(0, pageCount - 1)
        page = next
        if (continuous) scope.launch {
            if (smooth) listState.animateScrollToItem(next) else listState.scrollToItem(next)
        }
    }

    LaunchedEffect(highlights) { savePdfHighlights(key, highlights) }
    // Remember the real page the user reached so the Library's Continue card stays truthful.
    // Debounced: page changes during a continuous scroll are not disk writes.
    LaunchedEffect(book.path, page, pageCount) {
        if (pageCount > 0) {
            delay(350)
            data.rememberBookPosition(book.path, page, pageCount)
        }
    }
    // Warm the next pages off the UI thread only after the scroll settles. Preloading on every
    // visible page made the renderer compete with the page being drawn under the finger.
    LaunchedEffect(book.path, page, pageCount) {
        if (pageCount > 0) {
            delay(400)
            withContext(Dispatchers.IO) { preloadPdfPages(book.path, page, 2) }
        }
    }
    LaunchedEffect(pageCount) {
        if (page >= pageCount && pageCount > 0) page = pageCount - 1
        // A highlight opened from the Highlights screen lands on its exact page.
        data.pendingPdfPage?.let { target ->
            if (pageCount > 0) {
                goToPage(target, smooth = false)
                data.pendingPdfPage = null
            }
        }
    }
    LaunchedEffect(continuous, pageCount) {
        if (!continuous || pageCount == 0) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }.collect { visible ->
            if (visible in 0 until pageCount && visible != page) page = visible
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            if (!reader.focusMode) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
                    Column(Modifier.weight(1f)) {
                        Text(book.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (pageCount > 0) "Page ${page + 1} of $pageCount" else "Opening…",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            error?.let { msg ->
                Text(msg, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = Med.extras.rose.fg, style = MaterialTheme.typography.bodySmall)
            }
            // Page surface: one continuous strip, or a single page when the reader setting is off.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    // The first page always renders, even before the page count is known: that
                    // render is what discovers the count. Continuous mode takes over afterwards.
                    !continuous || pageCount == 0 -> Box(Modifier.fillMaxSize().padding(bottom = 88.dp)) {
                        PdfPage(
                            index = page,
                            book = book,
                            zoom = zoom,
                            highlights = highlights,
                            highlighting = highlighting,
                            color = color,
                            parentScrolls = false,
                            onPageCount = { pageCount = it },
                            onZoom = { zoom = it.coerceIn(0.5f, 3f) },
                            onAdd = ::addHighlight,
                            onRemove = ::removeHighlight,
                            onError = { error = it },
                        )
                        if (pageCount == 0) {
                            Row(
                                Modifier.align(Alignment.Center).clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Opening this PDF…", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    continuous -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(pageCount, key = { it }) { index ->
                            Box(Modifier.fillMaxWidth().height(560.dp)) {
                                PdfPage(
                                    index = index,
                                    book = book,
                                    zoom = zoom,
                                    highlights = highlights,
                                    highlighting = highlighting,
                                    color = color,
                                    parentScrolls = true,
                                    onPageCount = { pageCount = it },
                                    onZoom = { zoom = it.coerceIn(0.5f, 3f) },
                                    onAdd = ::addHighlight,
                                    onRemove = ::removeHighlight,
                                    onError = { error = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Colour strip while highlighting, floating just above the dock.
        if (highlighting && !reader.focusMode) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (continuous) {
                    Text("Highlighting on · drag to mark", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Drag to highlight", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HighlightColors.forEach { (argb, label) ->
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
                            .background(Color(argb.toInt()))
                            .border(if (color == argb) 2.dp else 1.dp, if (color == argb) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { color = argb },
                    )
                }
            }
        }

        if (reader.focusMode) {
            FilledTonalIconButton(
                { reader.focusMode = false },
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
                shape = RoundedCornerShape(13.dp),
            ) { Icon(Icons.Rounded.CloseFullscreen, "Exit focus mode") }
        } else {
            BottomDock(Modifier.align(Alignment.BottomCenter)) {
                DockButton(Icons.Rounded.ArrowBackIosNew) { goToPage(page - 1) }
                Text("${page + 1} / ${pageCount.coerceAtLeast(1)}", style = MaterialTheme.typography.labelMedium)
                DockButton(Icons.Rounded.ArrowForwardIos) { goToPage(page + 1) }
                DockDivider()
                DockButton(
                    if (highlighting) Icons.Rounded.Highlight else Icons.Rounded.HighlightOff,
                    active = highlighting,
                ) { highlighting = !highlighting }
                DockButton(Icons.Rounded.Notes, active = highlights.isNotEmpty()) { notesOpen = true }
                DockButton(Icons.Rounded.List) { indexOpen = true }
                DockDivider()
                DockButton(Icons.Rounded.Tune) { toolsOpen = true }
            }
        }
    }

    if (toolsOpen) {
        ModalBottomSheet(
            onDismissRequest = { toolsOpen = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
        ) {
            ReaderToolsSheet(
                doc = null, reader = reader, settings = settings, vm = vm,
                onClose = { toolsOpen = false },
                title = book.name,
                outline = highlights.map { it.page }.distinct().sorted().map { "Page ${it + 1}" },
                outlineTitle = "Highlighted pages",
                emptyOutline = "No highlighted pages yet. Use the page index to jump to a page.",
                outlineSelected = highlights.map { it.page }.distinct().sorted().indexOf(page),
                onOutline = { i ->
                    val targets = highlights.map { it.page }.distinct().sorted()
                    targets.getOrNull(i)?.let { goToPage(it, smooth = false) }
                },
                sizeTitle = "Zoom",
                sizeValue = zoom.coerceIn(0.5f, 3f),
                onSize = { zoom = it.coerceIn(0.5f, 3f) },
                sizeRange = 0.5f..3f,
                sizeSteps = 9,
                showFont = false,
            )
        }
    }

    if (indexOpen) {
        AlertDialog(
            onDismissRequest = { indexOpen = false },
            title = { Text("Go to page") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        jumpPage, { jumpPage = it.filter(Char::isDigit) },
                        label = { Text("Page number (1–$pageCount)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Pages with highlights", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val marked = highlights.map { it.page }.distinct().sorted()
                    if (marked.isEmpty()) {
                        Text("No pages highlighted yet.", style = MaterialTheme.typography.bodySmall)
                    } else LazyColumn(Modifier.fillMaxWidth()) {
                        items(marked) { p ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .clickable { indexOpen = false; jumpPage = ""; goToPage(p, smooth = false) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(Med.extras.amber.fg))
                                Spacer(Modifier.width(8.dp))
                                Text("Page ${p + 1}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    jumpPage.toIntOrNull()?.let { n ->
                        if (n in 1..pageCount) goToPage(n - 1, smooth = false)
                    }
                    indexOpen = false
                }) { Text("Go") }
            },
            dismissButton = { TextButton({ indexOpen = false }) { Text("Cancel") } },
        )
    }

    if (notesOpen) {
        AlertDialog(
            onDismissRequest = { notesOpen = false },
            title = { Text("Highlights & notes") },
            text = {
                if (highlights.isEmpty()) {
                    Text("No highlights yet. Turn on the highlighter and drag across a passage.")
                } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(highlights.sortedBy { it.page }) { h ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .clickable { editing = h; draftNote = h.note }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(Color(h.color.toInt())))
                            Column(Modifier.weight(1f)) {
                                Text("Page ${h.page + 1}", style = MaterialTheme.typography.labelMedium)
                                if (h.note.isNotBlank()) Text(h.note, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                else Text("Tap to add a note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({
                                removeHighlight(h.id)
                            }) {
                                Icon(Icons.Rounded.Close, "Remove highlight")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ notesOpen = false }) { Text("Done") } },
        )
    }

    editing?.let { h ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Note on page ${h.page + 1}") },
            text = {
                OutlinedTextField(
                    draftNote, { draftNote = it },
                    label = { Text("Your note") }, modifier = Modifier.fillMaxWidth(), maxLines = 5,
                )
            },
            confirmButton = {
                TextButton({
                    val note = draftNote.trim()
                    highlights = highlights.map { if (it.id == h.id) it.copy(note = note) else it }
                    data.highlights.firstOrNull { it.id == h.id }?.let { data.setHighlightNote(it, note) }
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
}

/** One real PDF page. Shared so continuous and single-page modes use identical rendering. */
@Composable
private fun PdfPage(
    index: Int,
    book: LibraryFile,
    zoom: Float,
    highlights: List<PdfHighlight>,
    highlighting: Boolean,
    color: Long,
    parentScrolls: Boolean,
    onPageCount: (Int) -> Unit,
    onZoom: (Float) -> Unit,
    onAdd: (PdfHighlight) -> Unit,
    onRemove: (String) -> Unit,
    onError: (String) -> Unit,
) {
    PdfPageCanvas(
        path = book.path,
        page = index,
        zoom = zoom,
        highlights = highlights,
        highlightMode = highlighting,
        highlightColor = color,
        parentScrolls = parentScrolls,
        onPageCount = onPageCount,
        onZoom = onZoom,
        onAddHighlight = onAdd,
        onRemoveHighlight = onRemove,
        onError = onError,
        modifier = Modifier.fillMaxSize(),
    )
}
