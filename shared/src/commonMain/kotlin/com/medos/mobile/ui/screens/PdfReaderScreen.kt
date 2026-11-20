package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.medos.mobile.savePdfHighlights
import com.medos.mobile.data.AppData
import com.medos.mobile.data.AppSettings
import com.medos.mobile.data.LibraryFile
import com.medos.mobile.data.PdfHighlight
import com.medos.mobile.data.SavedHighlight
import com.medos.mobile.data.pdfNotesKey
import com.medos.mobile.ui.highlightStamp
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.flow.collect

private val HighlightColors = listOf(
    0x55FFC107L to "Yellow", 0x554CAF50L to "Green",
    0x554F86E5L to "Blue", 0x55E91E63L to "Pink",
)

/**
 * A real in-app PDF reader: page navigation, pinch/toolbar zoom, and drag-to-highlight with notes.
 * Highlights are stored as normalised coordinates in /sdcard/MedOs/pdf-notes — the PDF itself is
 * never modified. Long-press-free: toggle highlight mode, then drag across a passage; tap a mark to
 * remove it. On desktop the platform surface shows a clear fallback instead of a blank page.
 */
@Composable
fun PdfReaderScreen(data: AppData, settings: AppSettings, book: LibraryFile, onBack: () -> Unit) {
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
    var jumpPage by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PdfHighlight?>(null) }
    var draftNote by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(highlights) { savePdfHighlights(key, highlights) }
    // Remember the real page the user reached so the Library's Continue card stays truthful.
    LaunchedEffect(book.path, page, pageCount) { data.rememberBookPosition(book.path, page, pageCount) }
    LaunchedEffect(pageCount) {
        if (page >= pageCount && pageCount > 0) page = pageCount - 1
        // A highlight opened from the Highlights screen lands on its exact page.
        data.pendingPdfPage?.let { target ->
            if (pageCount > 0) { page = target.coerceIn(0, pageCount - 1); data.pendingPdfPage = null }
        }
    }
    // In continuous mode the toolbar's page is the first visible page; scroll to a requested page.
    if (settings.continuousReading) {
        LaunchedEffect(page, pageCount) {
            if (page in 0 until pageCount) listState.animateScrollToItem(page)
        }
        LaunchedEffect(Unit) {
            snapshotFlow { listState.firstVisibleItemIndex }.collect { visible ->
                if (visible in 0 until pageCount && visible != page) page = visible
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Toolbar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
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
            FilledTonalIconButton(
                { highlighting = !highlighting },
            ) {
                Icon(Icons.Rounded.Highlight, "Highlight mode", tint = if (highlighting) Med.extras.amber.fg else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalIconButton({ notesOpen = true }) {
                Icon(Icons.Rounded.Notes, "Notes", tint = if (highlights.isNotEmpty()) Med.extras.amber.fg else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalIconButton({ indexOpen = true }) {
                Icon(Icons.Rounded.List, "Page index")
            }
        }
        // Colour strip while highlighting.
        if (highlighting) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Drag to highlight", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        error?.let { msg ->
            Text(msg, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = Med.extras.rose.fg, style = MaterialTheme.typography.bodySmall)
        }
        // Page surface: one continuous strip, or a single page when the reader setting is off.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (pageCount > 0 && settings.continuousReading) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(pageCount) { index ->
                        Box(Modifier.fillMaxWidth().height(560.dp)) {
                            PdfPage(
                                index = index,
                                book = book,
                                zoom = zoom,
                                highlights = highlights,
                                highlighting = highlighting,
                                color = color,
                                onPageCount = { pageCount = it },
                                onZoom = { zoom = it.coerceIn(0.5f, 6f) },
                                onAdd = { h ->
                                    highlights = highlights + h
                                    data.addHighlight(
                                        SavedHighlight(
                                            id = h.id, kind = "Library", source = book.name,
                                            anchor = "Page ${h.page + 1} highlight", color = h.color,
                                            locator = "pdf:${book.path}", createdAt = highlightStamp(),
                                            coords = "${h.page}:${h.x}:${h.y}:${h.w}:${h.h}",
                                        ),
                                    )
                                },
                                onRemove = { id ->
                                    highlights = highlights.filterNot { it.id == id }
                                    data.highlights.firstOrNull { it.id == id }?.let(data::removeHighlight)
                                    editing = null
                                },
                                onError = { error = it },
                            )
                        }
                    }
                }
            } else {
                PdfPage(
                    index = page,
                    book = book,
                    zoom = zoom,
                    highlights = highlights,
                    highlighting = highlighting,
                    color = color,
                    onPageCount = { pageCount = it },
                    onZoom = { zoom = it.coerceIn(0.5f, 6f) },
                    onAdd = { h ->
                        highlights = highlights + h
                        data.addHighlight(
                            SavedHighlight(
                                id = h.id, kind = "Library", source = book.name,
                                anchor = "Page ${h.page + 1} highlight", color = h.color,
                                locator = "pdf:${book.path}", createdAt = highlightStamp(),
                                coords = "${h.page}:${h.x}:${h.y}:${h.w}:${h.h}",
                            ),
                        )
                    },
                    onRemove = { id ->
                        highlights = highlights.filterNot { it.id == id }
                        data.highlights.firstOrNull { it.id == id }?.let(data::removeHighlight)
                        editing = null
                    },
                    onError = { error = it },
                )
            }
        }
        // Bottom navigation / zoom bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ page = (page - 1).coerceAtLeast(0) }, enabled = page > 0) {
                    Icon(Icons.Rounded.ArrowBackIosNew, "Previous page")
                }
                Text("${page + 1} / ${pageCount.coerceAtLeast(1)}", style = MaterialTheme.typography.labelLarge)
                IconButton({ page = (page + 1).coerceAtMost(pageCount - 1) }, enabled = pageCount > 0 && page < pageCount - 1) {
                    Icon(Icons.Rounded.ArrowForwardIos, "Next page")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton({ zoom = (zoom - 0.25f).coerceIn(0.5f, 6f) }) { Icon(Icons.Rounded.ZoomOut, "Zoom out") }
                Text("${(zoom * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                FilledTonalIconButton({ zoom = (zoom + 0.25f).coerceIn(0.5f, 6f) }) { Icon(Icons.Rounded.ZoomIn, "Zoom in") }
            }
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
                                    .clickable { page = p; indexOpen = false; jumpPage = "" }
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
                        if (n in 1..pageCount) page = n - 1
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
                                highlights = highlights.filterNot { it.id == h.id }
                                data.highlights.firstOrNull { it.id == h.id }?.let(data::removeHighlight)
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
        onPageCount = onPageCount,
        onZoom = onZoom,
        onAddHighlight = onAdd,
        onRemoveHighlight = onRemove,
        onError = onError,
        modifier = Modifier.fillMaxSize(),
    )
}
