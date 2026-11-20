package com.medos.mobile.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.PackEntryKind
import com.medos.mobile.data.PackFileRef
import com.medos.mobile.data.PackTableRef
import com.medos.mobile.data.TablePage
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.MedExtras
import com.medos.mobile.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything one imported pack contains: its tables and its files.
 *
 * Screens exist for the content the app understands (reader, drugs, Q-Bank). This is the honest
 * fallback for the rest: every table the pack declares can be opened and read row by row, and every
 * file it carries can be previewed when it is text or handed to another app when it is not, so
 * importing a pack never hides data behind a missing screen.
 */
@Composable
fun PackScreen(
    repo: MedRepository, packId: String,
    onOpenTable: (relPath: String, table: String) -> Unit,
    onOpenFile: (relPath: String) -> Unit,
    onBack: () -> Unit,
) {
    val x = Med.extras
    var tables by remember(packId) { mutableStateOf<List<PackTableRef>?>(null) }
    var files by remember(packId) { mutableStateOf<List<PackFileRef>?>(null) }
    LaunchedEffect(packId) {
        val loaded = withContext(Dispatchers.IO) { repo.packTables(packId) to repo.packFiles(packId) }
        tables = loaded.first
        files = loaded.second
    }
    var query by remember(packId) { mutableStateOf("") }
    val tableList = tables.orEmpty()
    // Grouping tens of thousands of entries is not something to redo on every keystroke.
    val byFile = remember(tableList) { tableList.groupBy { it.relPath } }
    // A database is represented by its tables, so its file entry is not repeated. A database that
    // has no readable table (an empty one, or one the manifest does not describe) is still listed
    // as a file: otherwise a pack could contain a database the user can never reach.
    val filesWithTables = remember(tableList) { tableList.map { it.relPath }.toSet() }
    val fileList = files.orEmpty().filter {
        it.kind != PackEntryKind.Database || it.path !in filesWithTables
    }
    val byFolder = remember(fileList) { fileList.groupBy { it.folder } }
    val title = files?.firstOrNull()?.packTitle ?: tableList.firstOrNull()?.packTitle ?: packId

    // AO carries 8,784 cached files and UpToDate tens of thousands of graphics: scrolling is not
    // how anyone finds one of them. The filter matches the path, so a folder name works too.
    val needle = query.trim().lowercase()
    val matchedTables = if (needle.isEmpty()) emptyList()
        else tableList.filter { it.table.lowercase().contains(needle) || it.relPath.lowercase().contains(needle) }
    val matchedFiles = if (needle.isEmpty()) emptyList()
        else fileList.filter { it.path.lowercase().contains(needle) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = false),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader(title, "Everything in this pack", onBack) { IconButton(onBack) { Icon(Icons.Rounded.Close, "Close") } } }
        if (tables != null && files != null && (tableList.isNotEmpty() || fileList.isNotEmpty())) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Filter ${tableList.size + fileList.size} entries") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(20.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear", Modifier.size(20.dp)) }
                        }
                    },
                    shape = MaterialTheme.shapes.large,
                )
            }
        }
        if (tables == null || files == null) {
            item { Muted("Reading the pack…") }
        } else if (needle.isNotEmpty()) {
            if (matchedTables.isEmpty() && matchedFiles.isEmpty()) {
                item { Muted("Nothing in this pack matches \"$query\".") }
            }
            if (matchedTables.isNotEmpty()) {
                item { SectionLabel("Tables · ${matchedTables.size}") }
                items(matchedTables.size) { i ->
                    val t = matchedTables[i]
                    ItemCard(
                        Icons.Rounded.TableChart, if (i % 2 == 0) x.blue else x.teal,
                        t.table, t.relPath.substringAfterLast('/') + (t.rows?.let { " · $it rows" } ?: ""),
                    ) { onOpenTable(t.relPath, t.table) }
                }
            }
            if (matchedFiles.isNotEmpty()) {
                item { SectionLabel("Files · ${matchedFiles.size}") }
                items(matchedFiles.size) { i ->
                    val f = matchedFiles[i]
                    ItemCard(
                        iconFor(f.kind), toneFor(f.kind, x), f.name,
                        "${sizeText(f.bytes)} · ${f.kind.label} · ${f.folder.ifBlank { "pack root" }}",
                    ) { onOpenFile(f.path) }
                }
            }
        } else if (tableList.isEmpty() && fileList.isEmpty()) {
            item {
                MedCard {
                    Text(
                        "This pack is empty. Open Settings › Modules to check what is installed.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            if (tableList.isNotEmpty()) {
                item { SectionLabel("Tables · ${tableList.size}") }
                item {
                    Muted(
                        "Read row by row from the pack, exactly as the source stored it.",
                        Modifier.padding(horizontal = 4.dp),
                    )
                }
                byFile.forEach { (rel, group) ->
                    item { Muted(rel.substringAfterLast('/'), Modifier.padding(start = 10.dp, top = 4.dp)) }
                    items(group.size) { i ->
                        val t = group[i]
                        ItemCard(
                            Icons.Rounded.TableChart, if (i % 2 == 0) x.blue else x.teal,
                            t.table, t.rows?.let { "$it rows" } ?: "row count not recorded",
                        ) { onOpenTable(t.relPath, t.table) }
                    }
                }
            }
            if (fileList.isNotEmpty()) {
                item { SectionLabel("Files · ${fileList.size}") }
                item {
                    Muted(
                        "Text opens in the app; anything else goes to an app that can read it.",
                        Modifier.padding(horizontal = 4.dp),
                    )
                }
                byFolder.forEach { (folder, group) ->
                    item {
                        Muted(
                            folder.ifBlank { "pack root" },
                            Modifier.padding(start = 10.dp, top = 4.dp),
                        )
                    }
                    items(group.size) { i ->
                        val f = group[i]
                        ItemCard(
                            iconFor(f.kind), toneFor(f.kind, x), f.name, "${sizeText(f.bytes)} · ${f.kind.label}",
                        ) { onOpenFile(f.path) }
                    }
                }
            }
        }
    }
}

/**
 * One file of a pack. Text is shown as it is stored (monospace, selectable, sideways-scrollable so
 * structure survives); everything else is handed to the app the user has for that format.
 */
@Composable
fun FileScreen(repo: MedRepository, packId: String, relPath: String, onBack: () -> Unit) {
    val opener = rememberFileOpener()
    val packs = LocalPacks.current
    val kind = com.medos.mobile.data.packEntryKind(relPath)
    var text by remember(packId, relPath) { mutableStateOf<String?>(null) }
    var loading by remember(packId, relPath) { mutableStateOf(true) }
    var failed by remember(packId, relPath) { mutableStateOf(false) }
    var openFailed by remember(packId, relPath) { mutableStateOf(false) }

    LaunchedEffect(packId, relPath) {
        if (kind == PackEntryKind.Text || kind == PackEntryKind.Data) {
            val body = withContext(Dispatchers.IO) { repo.packText(packId, relPath, TextPreviewLimit) }
            text = body
            failed = body == null
        }
        loading = false
    }

    val absolute = remember(packId, relPath, packs) { packs?.store?.file(packId, relPath) }
    val entry = remember(packId, relPath, packs) {
        packs?.store?.find(packId)?.manifest?.entries?.firstOrNull { it.path == relPath }
    }
    val packTitle = remember(packId, packs) { packs?.store?.find(packId)?.title ?: packId }
    // Only claim a size when the manifest gives one, and name the pack the user knows.
    val subtitle = listOfNotNull(entry?.bytes?.let { sizeText(it) }, kind.label, packTitle)
        .joinToString(" · ")

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(relPath.substringAfterLast('/'), subtitle, onBack) { IconButton(onBack) { Icon(Icons.Rounded.Close, "Close") } }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                text != null -> {
                    val size = entry?.bytes
                    if (size != null && size > TextPreviewLimit) {
                        // Bytes, not characters: the preview is cut by bytes, so saying "400 KB of
                        // 12 MB" is the truth, while a character count would not be.
                        Muted("Showing the first ${sizeText(TextPreviewLimit.toLong())} of ${sizeText(size)}.")
                        Spacer(Modifier.height(8.dp))
                    }
                    LongPressText(
                        text!!,
                        Modifier.horizontalScroll(rememberScrollState()),
                        source = "Data: ${relPath.substringAfterLast('/')}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        locator = "file:$packId|$relPath",
                    )
                }
                failed -> Muted("This file is not text, or it could not be read from the pack.")
                else -> {
                    Muted(
                        if (kind == PackEntryKind.Database) {
                            // A database is read through its tables, not as text; say where they are.
                            "This is a SQLite database, not text. Its tables are listed in the pack view, one page of rows at a time."
                        } else {
                            "This file is ${kind.label.lowercase()}. The app has no screen for that format, " +
                                "so it is passed to another app instead — the file itself stays in the pack, unchanged."
                        },
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            if (absolute != null) {
                Button(
                    onClick = { openFailed = !opener(absolute) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open with another app")
                }
                if (openFailed) {
                    Spacer(Modifier.height(8.dp))
                    Muted("No app on this device offered to open it. The file is at $absolute.")
                }
            } else {
                Muted("The file is not on this device right now: the pack may have been removed.")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * One table, one page of rows at a time. Wide tables scroll sideways; long values are cut on
 * screen but the pack keeps them whole.
 */
@Composable
fun TableScreen(
    repo: MedRepository, packId: String, relPath: String, table: String, onBack: () -> Unit,
) {
    val pageSize = 50
    val scope = rememberCoroutineScope()
    var page by remember(packId, relPath, table) { mutableStateOf<TablePage?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(packId, relPath, table) {
        page = null
        failed = false
        loading = true
        val first = withContext(Dispatchers.IO) { repo.tablePage(packId, relPath, table, 0, pageSize) }
        loading = false
        if (first == null) failed = true else page = first
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(table, relPath.substringAfterLast('/'), onBack) { IconButton(onBack) { Icon(Icons.Rounded.Close, "Close") } }
        val p = page
        when {
            failed -> Muted("This table could not be read from the pack.", Modifier.padding(18.dp))
            p == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                Muted(
                    "Showing ${p.rows.size} of ${p.total ?: "?"} rows · ${p.columns.size} columns",
                    Modifier.padding(horizontal = 18.dp),
                )
                HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.weight(1f)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Row(Modifier.padding(vertical = 8.dp)) {
                        p.columns.forEach { c ->
                            Text(
                                c, Modifier.width(CellWidth).padding(horizontal = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val tableLocator = "table:$packId|$relPath|$table"
                    p.rows.forEachIndexed { i, row ->
                        Row(Modifier.padding(vertical = 6.dp)) {
                            row.forEach { cell ->
                                LongPressText(
                                    cell ?: "∅", Modifier.width(CellWidth).padding(horizontal = 8.dp),
                                    source = "Data: $table",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = if (cell == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                    ),
                                    locator = tableLocator,
                                )
                            }
                        }
                        if (i < p.rows.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
                if (p.hasMore) {
                    Button(
                        onClick = {
                            if (loading) return@Button
                            loading = true
                            scope.launch {
                                val next = withContext(Dispatchers.IO) {
                                    repo.tablePage(packId, relPath, table, p.rows.size, pageSize)
                                }
                                loading = false
                                if (next != null) page = p.copy(rows = p.rows + next.rows)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        enabled = !loading,
                    ) { Text(if (loading) "Loading…" else "Load $pageSize more") }
                } else {
                    Muted("End of table", Modifier.padding(16.dp))
                }
            }
        }
    }
}

private val CellWidth = 180.dp

/** How much of a text file is shown in the app; the file itself keeps everything. */
private const val TextPreviewLimit = 400_000

internal val PackEntryKind.label: String
    get() = when (this) {
        PackEntryKind.Database -> "SQLite database"
        PackEntryKind.Image -> "Image"
        PackEntryKind.Pdf -> "PDF"
        PackEntryKind.Epub -> "Book"
        PackEntryKind.Audio -> "Audio"
        PackEntryKind.Video -> "Video"
        PackEntryKind.Model -> "3-D model"
        PackEntryKind.Text -> "Text"
        PackEntryKind.Data -> "Data file"
        PackEntryKind.Archive -> "Archive"
        PackEntryKind.Other -> "File"
    }

internal fun iconFor(kind: PackEntryKind): ImageVector = when (kind) {
    PackEntryKind.Database -> Icons.Rounded.Storage
    PackEntryKind.Image -> Icons.Rounded.Image
    PackEntryKind.Pdf -> Icons.Rounded.PictureAsPdf
    PackEntryKind.Epub -> Icons.Rounded.MenuBook
    PackEntryKind.Audio -> Icons.Rounded.Audiotrack
    PackEntryKind.Video -> Icons.Rounded.Movie
    PackEntryKind.Model -> Icons.Rounded.ViewInAr
    PackEntryKind.Text -> Icons.Rounded.Description
    PackEntryKind.Data -> Icons.Rounded.DataObject
    PackEntryKind.Archive -> Icons.Rounded.FolderZip
    PackEntryKind.Other -> Icons.Rounded.InsertDriveFile
}

internal fun toneFor(kind: PackEntryKind, x: MedExtras): Tone = when (kind) {
    PackEntryKind.Database -> x.blue
    PackEntryKind.Image, PackEntryKind.Video, PackEntryKind.Model -> x.violet
    PackEntryKind.Pdf, PackEntryKind.Epub -> x.amber
    PackEntryKind.Audio -> x.teal
    PackEntryKind.Text -> x.green
    PackEntryKind.Data -> x.blue
    PackEntryKind.Archive, PackEntryKind.Other -> x.rose
}

internal fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.0f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
