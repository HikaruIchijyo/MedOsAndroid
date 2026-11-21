package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.discoverLibraryFiles
import com.medos.mobile.loadPdfHighlights
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.data.*
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.LongPressText
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SearchField
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.listPadding
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class BookType(val label: String) { Pdf("PDF"), Epub("EPUB"), Doc("Doc") }

private enum class LibraryFilter(val label: String) {
    All("All"), PDFs("PDFs"), EPUBs("EPUBs");
}

private data class ShelfBook(
    val file: LibraryFile,
    val title: String,
    val shortTitle: String,
    val author: String,
    val type: BookType,
    val tone: Tone,
)

/** Type comes from the real file extension or its pack path — never from a guessed title. */
private fun classifyBook(file: LibraryFile): BookType = when (file.kind) {
    PackEntryKind.Pdf -> BookType.Pdf
    PackEntryKind.Epub -> BookType.Epub
    else -> BookType.Doc
}

private fun bookTitle(name: String): String = name
    .substringBeforeLast('.')
    .replace('_', ' ').replace('-', ' ')
    .replace(Regex("\\s+"), " ")
    .trim()
    .ifEmpty { name }

private fun shortTitle(title: String): String =
    if (title.length <= 34) title else "${title.take(33).trimEnd()}…"

/** PDF and EPUB only — text files, databases, manifests and other pack files never appear. */
private fun isReadable(file: LibraryFile): Boolean =
    file.kind == PackEntryKind.Pdf || file.kind == PackEntryKind.Epub

/** The route of the screen that can actually open this file, not a guess from its title. */
private fun LibraryFile.readerRoute(): String = when (kind) {
    PackEntryKind.Pdf -> "pdf"
    PackEntryKind.Epub -> "epub"
    else -> "book"
}

/**
 * The library is a real shelf: only readable files that exist on this device (or are listed in an
 * installed pack) appear, always as a list. Counts and progress come from those files and from
 * positions the reader actually saved. The app bundles no books of its own.
 */
@Composable
fun LibraryScreen(
    repo: com.medos.mobile.data.MedRepository,
    data: AppData,
    onOpen: (String) -> Unit,
    onSheet: (SheetPage) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val packs = LocalPacks.current
    val rd = LocalRepoData.current
    val x = Med.extras
    val tones = x.all

    var books by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }

    val medosRoot = packs?.importFolder?.trimEnd('/').orEmpty()
    val booksFolder = if (medosRoot.isBlank()) "" else "$medosRoot/books"

    LaunchedEffect(medosRoot, rd.revision, packs, rd.statusLoaded) {
        val found = withContext(Dispatchers.IO) {
            val store = packs?.store
            val out = ArrayList<LibraryFile>()
            if (booksFolder.isNotBlank()) out += discoverLibraryFiles(booksFolder).filter(::isReadable)
            if (medosRoot.isNotBlank()) {
                out += discoverLibraryFiles(medosRoot)
                    .filter { "/packs/" !in it.path && "/userdata/" !in it.path && isReadable(it) }
            }
            store?.installed().orEmpty().forEach { p ->
                repo.packFiles(p.id).forEach { f ->
                    if (!f.kind.isBook || !isReadable(LibraryFile("", f.name, 0, f.kind, ""))) return@forEach
                    val abs = store?.file(p.id, f.path)
                    out += LibraryFile(
                        path = abs.orEmpty(),
                        name = f.name,
                        bytes = f.bytes,
                        kind = f.kind,
                        source = p.title,
                        available = abs != null,
                    )
                }
            }
            out.distinctBy { it.path.ifBlank { "${it.source}/${it.name}" } }
                .sortedWith(compareBy({ it.name.lowercase() }, { it.source }))
        }
        books = found
    }

    val shelf = remember(books) {
        books.mapIndexed { index, file ->
            val title = bookTitle(file.name)
            ShelfBook(
                file = file,
                title = title,
                shortTitle = shortTitle(title),
                author = file.source.ifBlank { "On this device" },
                type = classifyBook(file),
                tone = tones[index % tones.size],
            )
        }
    }

    val counts = remember(shelf) {
        mapOf(
            LibraryFilter.All to shelf.size,
            LibraryFilter.PDFs to shelf.count { it.type == BookType.Pdf },
            LibraryFilter.EPUBs to shelf.count { it.type == BookType.Epub },
        )
    }

    val shown = remember(shelf, filter, query) {
        val q = query.trim()
        shelf.filter { b ->
            val passesFilter = when (filter) {
                LibraryFilter.All -> true
                LibraryFilter.PDFs -> b.type == BookType.Pdf
                LibraryFilter.EPUBs -> b.type == BookType.Epub
            }
            val passesQuery = q.isBlank() || b.title.contains(q, true) || b.author.contains(q, true)
            passesFilter && passesQuery
        }
    }

    val current = remember(shelf, data.bookProgress.size) {
        shelf.filter { b ->
            val p = data.bookProgress[b.file.path] ?: return@filter false
            b.file.available && p.pageCount > 0 && p.percent in 1..99
        }.maxByOrNull { data.bookProgress[it.file.path]?.updatedAt ?: 0L }
    }

    LaunchedEffect(rd.statusLoaded) {
        if (!rd.statusLoaded) return@LaunchedEffect
        data.log(
            LogLevel.Info, "Library",
            "Opened · ${shelf.size} readable files · ${shelf.count { it.file.available }} on device",
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                "Library",
                "${shelf.count { it.file.available }} on device · ${sizeText(shelf.filter { it.file.available }.sumOf { it.file.bytes })}",
                onBack,
            ) {
                FilledTonalIconButton({ onSheet(SheetPage.Modules(back = false)) }) {
                    Icon(Icons.Rounded.Add, "Add books")
                }
            }
        }

        item { SearchField(query, { query = it }, "Search PDFs and EPUBs") }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LibraryFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text("${f.label} ${counts[f] ?: 0}", maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(),
                    )
                }
            }
        }

        item {
            SectionLabel("Continue reading")
            if (current == null) {
                MedCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Nothing in progress yet", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Open a PDF or EPUB and your place is saved automatically. It appears here when you come back.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val progress = data.bookProgress[current.file.path]
                val openCurrent = {
                    data.selectBook(current.file)
                    onOpen(current.file.readerRoute())
                }
                MedCard(onClick = openCurrent) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ShelfCover(current, Modifier.width(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(current.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (progress != null) {
                                Text("Page ${progress.page + 1} of ${progress.pageCount}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { progress.percent / 100f },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                )
                                Spacer(Modifier.height(6.dp))
                                Text("${progress.percent}% · ${progress.pagesLeft} pages left", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        FilledTonalIconButton(openCurrent) { Icon(Icons.Rounded.PlayArrow, "Continue") }
                    }
                }
            }
        }

        item { SectionLabel("Your shelf") }

        if (shown.isEmpty()) {
            item {
                MedCard {
                    Text(
                        if (books.isEmpty()) "Copy PDF or EPUB files into $booksFolder, or install a content pack, then reopen this screen."
                        else "Nothing here matches this filter.",
                        Modifier.fillMaxWidth().padding(18.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            items(shown, key = { it.file.path.ifBlank { it.file.name } }) { b ->
                ListBook(b, data, onOpen)
            }
        }
    }
}

@Composable
private fun ShelfCover(book: ShelfBook, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.aspectRatio(2f / 3f).clip(shape).background(
            Brush.linearGradient(listOf(book.tone.fg.copy(alpha = 0.9f), book.tone.fg.copy(alpha = 0.5f))),
        ).padding(8.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Text(book.type.label.uppercase(), style = MaterialTheme.typography.labelSmall.copy(color = Color.White.copy(alpha = 0.85f)))
            Text(book.shortTitle, style = MaterialTheme.typography.labelSmall.copy(color = Color.White, fontWeight = FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (!book.file.available) {
            Box(
                Modifier.align(Alignment.TopEnd).size(22.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.CloudDownload, "Not downloaded", tint = Color.White, modifier = Modifier.size(14.dp)) }
        }
    }
}

@Composable
private fun ListBook(book: ShelfBook, data: AppData, onOpen: (String) -> Unit) {
    val progress = data.bookProgress[book.file.path]
    MedCard(onClick = {
        data.selectBook(book.file)
        onOpen(book.file.readerRoute())
    }) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ShelfCover(book, Modifier.width(44.dp))
            Column(Modifier.weight(1f)) {
                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(book.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BookPill(book.type.label)
                    BookPill(if (book.file.available) sizeText(book.file.bytes) else "In cloud")
                    if (progress != null && progress.pageCount > 0) BookPill("${progress.percent}%")
                }
            }
            Icon(
                if (book.file.available) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.Rounded.CloudDownload,
                null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BookPill(label: String) {
    Text(
        label, style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 3.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Book detail: real file facts and saved progress, with a Start button to the correct reader. */
@Composable
fun BookScreen(data: AppData, onBack: () -> Unit, onOpen: (String) -> Unit = {}, onSheet: (SheetPage) -> Unit = {}) {
    val book = data.activeBook
    val x = Med.extras
    val opener = rememberFileOpener()
    var highlights by remember { mutableStateOf<List<com.medos.mobile.data.PdfHighlight>>(emptyList()) }

    LaunchedEffect(book) {
        highlights = book?.takeIf { it.kind == PackEntryKind.Pdf && it.path.isNotBlank() }
            ?.let { runCatching { loadPdfHighlights(pdfNotesKey(it.path)) }.getOrDefault(emptyList()) }
            ?: emptyList()
    }

    if (book == null) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = false)) {
            item { ScreenHeader("Book", null, onBack) }
            item { Text("No book selected. Choose one from the Library.", style = MaterialTheme.typography.bodyMedium) }
        }
        return
    }

    val shelfBook = remember(book) {
        val title = bookTitle(book.name)
        ShelfBook(book, title, shortTitle(title), book.source.ifBlank { "On this device" }, classifyBook(book), x.teal)
    }
    val progress = data.bookProgress[book.path]
    val bookmarked = data.isBookmarked(book.name)
    val route = book.readerRoute()

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = false),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Spacer(Modifier.weight(1f))
                IconButton({
                    data.toggleBookmark(ContentItem(book.name, Source.Library, book.kind.label, book.path, route = route))
                }) {
                    Icon(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkAdd, "Bookmark")
                }
                IconButton({ onSheet(SheetPage.UserData) }) { Icon(Icons.Rounded.MoreVert, "More") }
            }
        }

        item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(
                    Brush.linearGradient(listOf(shelfBook.tone.fg.copy(alpha = 0.3f), MaterialTheme.colorScheme.surface)),
                ).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp)).padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ShelfCover(shelfBook, Modifier.width(104.dp))
                    Column(Modifier.weight(1f)) {
                        Text(book.name, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        Text(book.source.ifBlank { "On this device" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth()) {
                StatCell(if (progress != null) "${progress.pageCount}" else "—", "Pages", Modifier.weight(1f))
                StatCell(if (progress != null) "${progress.percent}%" else "—", "Read", Modifier.weight(1f))
                StatCell(sizeText(book.bytes), "Size", Modifier.weight(1f))
            }
        }

        if (progress != null && progress.pageCount > 0) {
            item {
                LinearProgressIndicator(
                    progress = { progress.percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }

        if (highlights.isNotEmpty()) {
            item { SectionLabel("Contents") }
            items(highlights.take(20), key = { it.id }) { h ->
                MedCard(onClick = {
                    data.selectBook(book)
                    data.pendingPdfPage = h.page
                    onOpen("pdf")
                }) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(50)).background(x.teal.fg),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
                        Column(Modifier.weight(1f)) {
                            if (h.note.isBlank()) Text("Highlighted passage", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            else LongPressText(h.note, source = "Book highlight", locator = "pdf:${book.path}", maxLines = 2,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("p. ${h.page + 1}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            if (!book.available) {
                MedCard(onClick = { onSheet(SheetPage.Modules(back = false)) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.CloudDownload, null, tint = x.blue.fg)
                        Spacer(Modifier.width(8.dp))
                        Text("Get from pack · ${sizeText(book.bytes)}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            } else {
                MedCard(onClick = { data.selectBook(book); onOpen(route) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (progress == null) "Start reading" else "Continue · page ${progress.page + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }

        item {
            OutlinedButton({ opener(book.path) }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open with another app")
            }
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
