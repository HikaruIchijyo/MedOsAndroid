package com.example.myapplication.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.webkit.WebView
import com.example.myapplication.data.ReaderHighlight
import com.example.myapplication.data.ReaderHighlightSegment
import com.example.myapplication.data.ReaderHighlightsStore
import com.example.myapplication.data.ReaderSource
import com.example.myapplication.data.encodeReaderHighlights
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Identity of the reader document that owns local highlights and notes. */
data class ReaderNotesDocument(
    val source: ReaderSource,
    val documentId: String,
)

/** Selection returned by the reader WebView's `__medosGetSelection` helper. */
private data class ReaderSelection(
    val text: String,
    val segments: List<ReaderHighlightSegment>,
)

private fun parseReaderSelection(raw: String?): ReaderSelection? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
        val json = JSONObject(raw)
        val text = json.optString("text").trim()
        val segmentsJson = json.optJSONArray("segments") ?: JSONArray()
        val segments = buildList {
            for (index in 0 until segmentsJson.length()) {
                val segment = segmentsJson.optJSONObject(index) ?: continue
                val path = segment.optString("path").trim()
                val length = segment.optInt("length", 0)
                if (path.isEmpty() || length <= 0) continue
                add(ReaderHighlightSegment(path, segment.optInt("start", -1), length))
            }
        }
        if (text.isEmpty() || segments.isEmpty()) null else ReaderSelection(text, segments)
    }.getOrNull()
}

private fun jsString(value: String): String = JSONObject.quote(value)

/**
 * Owns local reader highlights and notes for one reader document: loads them,
 * applies them to the page, and hosts the floating capture/list controls. The
 * page marks are re-applied whenever the stored list or the loaded DOM changes.
 */
@Composable
internal fun ReaderNotesHost(
    source: ReaderSource,
    documentId: String,
    documentToken: String?,
    webView: WebView?,
    selectionAvailable: Boolean,
    tappedHighlightId: String? = null,
    onHighlightTapConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var highlights by remember(source, documentId) {
        mutableStateOf(ReaderHighlightsStore.read(context, source, documentId))
    }
    var notesOpen by remember(source, documentId) { mutableStateOf(false) }
    var editorOpen by remember(source, documentId) { mutableStateOf(false) }
    var editorText by remember(source, documentId) { mutableStateOf("") }
    var editorNote by remember(source, documentId) { mutableStateOf("") }
    var editorSegments by remember(source, documentId) { mutableStateOf(emptyList<ReaderHighlightSegment>()) }
    var editorTargetId by remember(source, documentId) { mutableStateOf<String?>(null) }

    fun persist(updated: List<ReaderHighlight>) {
        highlights = updated
        val applicationContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            ReaderHighlightsStore.write(applicationContext, source, documentId, updated)
        }
    }

    fun jumpTo(id: String) {
        webView?.evaluateJavascript(
            "window.__medosScrollToHighlight && window.__medosScrollToHighlight(${jsString(id)});",
            null,
        )
    }

    LaunchedEffect(documentToken, highlights) {
        val view = webView ?: return@LaunchedEffect
        if (documentToken == null) return@LaunchedEffect
        val json = encodeReaderHighlights(highlights)
        view.evaluateJavascript(
            "window.__medosApplyHighlights && window.__medosApplyHighlights(${jsString(json)});",
            null,
        )
    }

    fun captureSelection() {
        val view = webView ?: return
        view.evaluateJavascript("window.__medosGetSelection && window.__medosGetSelection();") { raw ->
            val selection = parseReaderSelection(raw) ?: return@evaluateJavascript
            editorTargetId = null
            editorText = selection.text
            editorNote = ""
            editorSegments = selection.segments
            editorOpen = true
        }
    }

    fun openEditor(highlight: ReaderHighlight) {
        editorTargetId = highlight.id
        editorText = highlight.text
        editorNote = highlight.note
        editorSegments = highlight.segments
        notesOpen = false
        editorOpen = true
    }

    fun saveEditor(note: String) {
        val existing = editorTargetId?.let { id -> highlights.firstOrNull { it.id == id } }
        val updated = if (existing != null) {
            highlights.map { item -> if (item.id == existing.id) item.copy(note = note.trim()) else item }
        } else {
            if (editorSegments.isEmpty()) return
            highlights + ReaderHighlight(
                id = UUID.randomUUID().toString(),
                text = editorText,
                note = note.trim(),
                segments = editorSegments,
                createdAt = System.currentTimeMillis(),
            )
        }
        persist(updated)
        editorOpen = false
        editorTargetId = null
        editorNote = ""
        editorSegments = emptyList()
    }

    // A tap on an in-page highlight opens its note editor.
    LaunchedEffect(tappedHighlightId, highlights) {
        val id = tappedHighlightId ?: return@LaunchedEffect
        highlights.firstOrNull { it.id == id }?.let(::openEditor)
        onHighlightTapConsumed()
    }

    Box(modifier = modifier.fillMaxSize()) {
        // MedOsApp-like floating toolkit dock.
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("reader-notes-toolkit"),
            shape = RoundedCornerShape(999.dp),
            color = appSurface,
            tonalElevation = 2.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, appBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (selectionAvailable) {
                    FilledTonalIconButton(
                        onClick = { captureSelection() },
                        modifier = Modifier.size(44.dp).testTag("reader-highlight-selection"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Default.BorderColor, contentDescription = "Highlight selection")
                    }
                }
                FilledTonalIconButton(
                    onClick = { notesOpen = true },
                    modifier = Modifier.size(44.dp).testTag("reader-notes-open"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Outlined.Notes, contentDescription = "Open notes")
                }
                if (highlights.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            "${highlights.size}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }

    if (notesOpen) {
        ReaderNotesSheet(
            highlights = highlights,
            sourceLabel = "${source.name.lowercase().replace('_', ' ')} · $documentId",
            onDismiss = { notesOpen = false },
            onJump = { highlight ->
                notesOpen = false
                jumpTo(highlight.id)
            },
            onEdit = ::openEditor,
            onDelete = { highlight ->
                persist(highlights.filterNot { it.id == highlight.id })
            },
        )
    }

    if (editorOpen) {
        ReaderHighlightEditorDialog(
            selectedText = editorText,
            initialNote = editorNote,
            allowSave = editorTargetId != null || editorSegments.isNotEmpty(),
            isEditing = editorTargetId != null,
            onDismiss = {
                editorOpen = false
                editorTargetId = null
                editorSegments = emptyList()
            },
            onSave = ::saveEditor,
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderNotesSheet(
    highlights: List<ReaderHighlight>,
    sourceLabel: String,
    onDismiss: () -> Unit,
    onJump: (ReaderHighlight) -> Unit,
    onEdit: (ReaderHighlight) -> Unit,
    onDelete: (ReaderHighlight) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = appSurface) {
        Column(
            Modifier
                .heightIn(max = 620.dp)
                .padding(bottom = 20.dp)
                .testTag("reader-notes-sheet"),
        ) {
            // MedOsApp-like header card.
            Card(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
            ) {
                Row(
                    Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Icon(
                            Icons.Outlined.Notes,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(10.dp).size(20.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Highlights & notes",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = appOnSurface,
                        )
                        Text(
                            if (highlights.isEmpty()) "Nothing saved for this page yet"
                            else "${highlights.size} saved · $sourceLabel",
                            fontSize = 12.sp,
                            color = appTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (highlights.isEmpty()) {
                Text(
                    "Select text, then use the floating Highlight tool. Notes stay on this device and the marked text stays highlighted.",
                    color = appTextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(highlights, key = { it.id }) { highlight ->
                        ReaderNotesRow(
                            highlight = highlight,
                            onJump = { onJump(highlight) },
                            onEdit = { onEdit(highlight) },
                            onDelete = { onDelete(highlight) },
                        )
                        HorizontalDivider(color = appBorder.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderNotesRow(
    highlight: ReaderHighlight,
    onJump: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onJump),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant.copy(alpha = 0.65f)),
        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .padding(top = 3.dp)
                        .size(width = 4.dp, height = 34.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .then(Modifier)
                ) {
                    Surface(color = if (highlight.hasNote) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary, modifier = Modifier.fillMaxSize()) {}
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        highlight.text,
                        color = appOnSurface,
                        fontSize = 14.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                    )
                    if (highlight.hasNote) {
                        Text(
                            highlight.note,
                            color = appTextSecondary,
                            fontSize = 13.sp,
                            fontStyle = FontStyle.Italic,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    } else {
                        Text(
                            "No note yet",
                            color = appTextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            Row(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Tap card to locate",
                    color = appTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit note", tint = appTextSecondary)
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete highlight", tint = appTextSecondary)
                }
            }
        }
    }
}

/**
 * PDF reader notes/highlights host. PDF selections don't provide DOM segments,
 * so highlights are anchored by page + selected text and rendered as page marks.
 */
@Composable
internal fun PdfReaderNotesHost(
    documentId: String,
    currentPage: Int,
    selectedText: String?,
    onClearSelection: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fallbackText: String? = null,
    source: ReaderSource = ReaderSource.LIBRARY_PDF,
    onHighlightsChanged: (List<ReaderHighlight>) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var highlights by remember(documentId, source) {
        mutableStateOf(ReaderHighlightsStore.read(context, source, documentId))
    }
    var notesOpen by remember(documentId) { mutableStateOf(false) }
    var editorOpen by remember(documentId) { mutableStateOf(false) }
    var editorText by remember(documentId) { mutableStateOf("") }
    var editorNote by remember(documentId) { mutableStateOf("") }
    var editorTargetId by remember(documentId) { mutableStateOf<String?>(null) }
    var editorPage by remember(documentId) { mutableIntStateOf(-1) }

    LaunchedEffect(highlights) { onHighlightsChanged(highlights) }

    fun persist(updated: List<ReaderHighlight>) {
        highlights = updated
        val applicationContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            ReaderHighlightsStore.write(applicationContext, source, documentId, updated)
        }
    }

    fun openEditor(highlight: ReaderHighlight) {
        editorTargetId = highlight.id
        editorText = highlight.text
        editorNote = highlight.note
        editorPage = highlight.page
        notesOpen = false
        editorOpen = true
    }

    fun captureSelection() {
        val text = selectedText?.trim().orEmpty().ifEmpty { (fallbackText ?: "").trim() }
        if (text.isEmpty()) {
            // No selectable text; allow a page note.
            editorTargetId = null
            editorText = "Page ${currentPage + 1}"
            editorNote = ""
            editorPage = currentPage
            editorOpen = true
            return
        }
        editorTargetId = null
        editorText = text
        editorNote = ""
        editorPage = currentPage
        editorOpen = true
    }

    fun saveEditor(note: String) {
        val existing = editorTargetId?.let { id -> highlights.firstOrNull { it.id == id } }
        val updated = if (existing != null) {
            highlights.map { item -> if (item.id == existing.id) item.copy(note = note.trim()) else item }
        } else {
            val text = editorText.trim()
            if (text.isEmpty()) return
            highlights + ReaderHighlight(
                id = UUID.randomUUID().toString(),
                text = text,
                note = note.trim(),
                segments = emptyList(),
                createdAt = System.currentTimeMillis(),
                page = editorPage,
            )
        }
        persist(updated)
        onClearSelection()
        editorOpen = false
        editorTargetId = null
        editorNote = ""
    }

    Box(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("reader-notes-toolkit"),
            shape = RoundedCornerShape(999.dp),
            color = appSurface,
            tonalElevation = 2.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, appBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { captureSelection() },
                    modifier = Modifier.size(44.dp).testTag("reader-highlight-selection"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Default.BorderColor, contentDescription = "Highlight or add note")
                }
                FilledTonalIconButton(
                    onClick = { notesOpen = true },
                    modifier = Modifier.size(44.dp).testTag("reader-notes-open"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Outlined.Notes, contentDescription = "Open notes")
                }
                if (highlights.isNotEmpty()) {
                    Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            "${highlights.size}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        // Visible page marker for notes on current page (auto-marked).
        val pageNotes = highlights.filter { it.page == currentPage }
        if (pageNotes.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 72.dp)
                    .testTag("reader-pdf-page-notes"),
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
            ) {
                Text(
                    if (pageNotes.size == 1) "1 note on this page" else "${pageNotes.size} notes on this page",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }

    if (notesOpen) {
        ReaderNotesSheet(
            highlights = highlights,
            sourceLabel = "${source.name.lowercase().replace('_', ' ')} · $documentId",
            onDismiss = { notesOpen = false },
            onJump = { highlight ->
                notesOpen = false
                if (highlight.page >= 0) onJumpToPage(highlight.page)
            },
            onEdit = ::openEditor,
            onDelete = { highlight -> persist(highlights.filterNot { it.id == highlight.id }) },
        )
    }

    if (editorOpen) {
        ReaderHighlightEditorDialog(
            selectedText = editorText,
            initialNote = editorNote,
            allowSave = editorText.isNotBlank(),
            isEditing = editorTargetId != null,
            onDismiss = {
                editorOpen = false
                editorTargetId = null
            },
            onSave = ::saveEditor,
        )
    }
}

@Composable
private fun ReaderHighlightEditorDialog(
    selectedText: String,
    initialNote: String,
    allowSave: Boolean,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var note by remember(selectedText, initialNote, isEditing) { mutableStateOf(initialNote) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = appSurface,
        title = { Text(if (isEditing) "Edit note" else "Add highlight", color = appOnSurface) },
        text = {
            Column(Modifier.testTag("reader-highlight-editor")) {
                Surface(
                    color = appSurfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        selectedText,
                        color = appOnSurface,
                        fontSize = 13.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    placeholder = { Text("Optional note") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().testTag("reader-highlight-note"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(note) }, enabled = allowSave) {
                Text(if (isEditing) "Save" else "Highlight", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = appTextSecondary) }
        },
    )
}
