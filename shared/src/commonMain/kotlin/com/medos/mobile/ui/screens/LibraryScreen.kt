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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.medos.mobile.discoverDataFiles
import com.medos.mobile.discoverLibraryFiles
import com.medos.mobile.loadPdfHighlights
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.ui.LocalOpenNewTab
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SearchField
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.TabBadge
import com.medos.mobile.ui.components.listPadding
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class BookType(val label: String) { Book("Book"), Pdf("PDF"), Chapter("Chapter") }

private enum class LibraryFilter(val label: String) {
    All("All"), Books("Books"), PDFs("PDFs"), Chapters("Chapters"), NotDownloaded("Not downloaded");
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
private fun classifyBook(file: LibraryFile): BookType = when {
    file.kind == PackEntryKind.Pdf -> BookType.Pdf
    file.path.contains("chapter", true) || file.name.contains("chapter", true) -> BookType.Chapter
    else -> BookType.Book
}

private fun bookTitle(name: String): String = name
    .substringBeforeLast('.')
    .replace('_', ' ').replace('-', ' ')
    .replace(Regex("\\s+"), " ")
    .trim()
    .ifEmpty { name }

private fun shortTitle(title: String): String =
    if (title.length <= 34) title else "${title.take(33).trimEnd()}…"

/**
 * The library as a real shelf: only files that exist on this device (or are listed but missing from
 * an installed pack) appear here. Counts, sizes, progress and storage are all computed from those
 * files and from positions the reader actually saved. The app bundles no books of its own.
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
    val openNewTab = LocalOpenNewTab.current
    val x = Med.extras
    val tones = x.all

    var books by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var dataFiles by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var installedPacks by remember { mutableStateOf<List<InstalledPack>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    var grid by rememberSaveable { mutableStateOf(true) }
    var showData by rememberSaveable { mutableStateOf(false) }

    val medosRoot = packs?.importFolder?.trimEnd('/').orEmpty()
    val booksFolder = if (medosRoot.isBlank()) "" else "$medosRoot/books"

    LaunchedEffect(medosRoot, rd.revision, packs, rd.statusLoaded) {
        val (found, looseData, installed) = withContext(Dispatchers.IO) {
            val store = packs?.store
            val out = ArrayList<LibraryFile>()
            if (booksFolder.isNotBlank()) out += discoverLibraryFiles(booksFolder)
            if (medosRoot.isNotBlank()) {
                out += discoverLibraryFiles(medosRoot).filter { "/packs/" !in it.path && "/userdata/" !in it.path }
            }
            val packsNow = store?.installed().orEmpty()
            installedPacks = packsNow
            packsNow.forEach { p ->
                repo.packFiles(p.id).forEach { f ->
                    if (!f.kind.isBook) return@forEach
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
            val distinct = out.distinctBy { it.path.ifBlank { "${it.source}/${it.name}" } }
                .sortedWith(compareBy({ it.name.lowercase() }, { it.source }))
            val dataNow = if (medosRoot.isBlank()) emptyList()
            else discoverDataFiles(medosRoot).filter { "/packs/" !in it.path }
            Triple(distinct, dataNow, packsNow)
        }
        books = found
        dataFiles = looseData
        installedPacks = installed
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
            LibraryFilter.Books to shelf.count { it.type == BookType.Book },
            LibraryFilter.PDFs to shelf.count { it.type == BookType.Pdf },
            LibraryFilter.Chapters to shelf.count { it.type == BookType.Chapter },
            LibraryFilter.NotDownloaded to shelf.count { !it.file.available },
        )
    }

    val shown = remember(shelf, filter, query) {
        val q = query.trim()
        shelf.filter { b ->
            val passesFilter = when (filter) {
                LibraryFilter.All -> true
                LibraryFilter.Books -> b.type == BookType.Book
                LibraryFilter.PDFs -> b.type == BookType.Pdf
                LibraryFilter.Chapters -> b.type == BookType.Chapter
                LibraryFilter.NotDownloaded -> !b.file.available
            }
            val passesQuery = q.isBlank() || b.title.contains(q, true) || b.author.contains(q, true)
            passesFilter && passesQuery
        }
    }

    // The Continue card points at the book the user most recently actually opened and did not finish.
    val current = remember(shelf, data.bookProgress.size) {
        shelf.filter { b ->
            val p = data.bookProgress[b.file.path] ?: return@filter false
            b.file.available && p.pageCount > 0 && p.percent in 1..99
        }.maxByOrNull { data.bookProgress[it.file.path]?.updatedAt ?: 0L }
    }

    LaunchedEffect(rd.statusLoaded) {
        if (!rd.statusLoaded) return@LaunchedEffect
        data.log(
            com.medos.mobile.data.LogLevel.Info, "Library",
            "Opened · ${shelf.size} book files · ${shelf.count { it.file.available }} on device · ${installedPacks.size} pack(s)",
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader("Library", "${shelf.count { it.file.available }} on device · ${sizeText(shelf.filter { it.file.available }.sumOf { it.file.bytes })}", onBack) {
                FilledTonalIconButton({ onSheet(SheetPage.Modules(back = false)) }) {
                    Icon(Icons.Rounded.Add, "Add books")
                }
            }
        }

        item { SearchField(query, { query = it }, "Search books and PDFs") }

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
                            "Open a book from your shelf and your place is saved automatically. It will appear here when you come back.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val progress = data.bookProgress[current.file.path]
                MedCard(onClick = {
                    data.selectBook(current.file)
                    if (current.kindIsPdf()) onOpen("pdf") else onOpen("book")
                }) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ShelfCover(current, false, Modifier.width(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(current.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (progress != null) {
                                Text("Page ${progress.page + 1} of ${progress.pageCount}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                androidx.compose.material3.LinearProgressIndicator(
                                    progress = { progress.percent / 100f },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                )
                                Spacer(Modifier.height(6.dp))
                                Text("${progress.percent}% · ${progress.pagesLeft} pages left", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        FilledTonalIconButton({ data.selectBook(current.file); if (current.kindIsPdf()) onOpen("pdf") else onOpen("book") }) {
                            Icon(Icons.Rounded.PlayArrow, "Continue")
                        }
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Your shelf", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))) {
                    IconButton({ grid = true }) {
                        Icon(Icons.Rounded.GridOn, "Grid view", tint = if (grid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ grid = false }) {
                        Icon(Icons.Rounded.ViewList, "List view", tint = if (!grid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (shown.isEmpty()) {
            item {
                MedCard {
                    Text(
                        if (books.isEmpty()) "Copy PDF, EPUB or text files into $booksFolder, or install a content pack, then reopen this screen."
                        else "Nothing here yet.",
                        Modifier.fillMaxWidth().padding(18.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else if (grid) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    shown.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { b -> Box(Modifier.weight(1f)) { GridBook(b, data, onOpen, openNewTab) } }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        } else {
            items(shown, key = { it.file.path.ifBlank { it.file.name } }) { b ->
                ListBook(b, data, onOpen, openNewTab)
            }
        }

        item {
            SectionLabel("Storage")
            val available = shelf.filter { it.file.available }
            val used = available.sumOf { it.file.bytes }
            val bookBytes = available.filter { it.type == BookType.Book }.sumOf { it.file.bytes }
            val pdfBytes = available.filter { it.type == BookType.Pdf }.sumOf { it.file.bytes }
            val chapterBytes = available.filter { it.type == BookType.Chapter }.sumOf { it.file.bytes }
            MedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sizeText(used), style = MaterialTheme.typography.headlineSmall)
                        Text("of library content", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    }
                    if (used > 0) {
                        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                            // Compose rejects a weight of 0. A shelf with books but no chapters
                            // (the common case) used to crash here on `chapterBytes.toFloat()`.
                            // Draw only the segments that have real bytes; the rest have no width.
                            if (bookBytes > 0) Box(Modifier.weight(bookBytes.toFloat()).background(MaterialTheme.colorScheme.primary))
                            if (pdfBytes > 0) Box(Modifier.weight(pdfBytes.toFloat()).background(x.blue.fg))
                            if (chapterBytes > 0) Box(Modifier.weight(chapterBytes.toFloat()).background(x.violet.fg))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        StorageLegend(MaterialTheme.colorScheme.primary, "Books ${sizeText(bookBytes)}")
                        StorageLegend(x.blue.fg, "PDFs ${sizeText(pdfBytes)}")
                        StorageLegend(x.violet.fg, "Chapters ${sizeText(chapterBytes)}")
                    }
                }
            }
        }

        if (installedPacks.isNotEmpty()) {
            item { SectionLabel("Content packs") }
            items(installedPacks, key = { it.id }) { p ->
                MedCard(onClick = { onOpen("data:${p.id}") }) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Inventory2, null, tint = x.green.fg)
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = MaterialTheme.typography.titleSmall)
                            Text("Browse tables and files · ${sizeText(p.bytesOnDisk)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item {
            MedCard(onClick = { onSheet(SheetPage.Modules(back = false)) }) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.Tune, null, tint = x.blue.fg)
                    Column {
                        Text("Manage modules", style = MaterialTheme.typography.titleSmall)
                        Text("Import, remove and check installed packs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (dataFiles.isNotEmpty()) {
            item { SectionLabel("Source files & databases") }
            item {
                MedCard(onClick = { showData = !showData }) {
                    Text(
                        if (showData) "Hide ${dataFiles.size} source files" else "Show ${dataFiles.size} source files",
                        Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            if (showData) {
                items(dataFiles, key = { it.path }) { f ->
                    MedCard {
                        Text(f.name, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun ShelfBook.kindIsPdf() = file.kind == PackEntryKind.Pdf

@Composable
private fun StorageLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShelfCover(book: ShelfBook, badge: Boolean, modifier: Modifier = Modifier) {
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
        if (badge && !book.file.available) {
            Box(Modifier.align(Alignment.TopEnd).size(22.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CloudDownload, "Not downloaded", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun GridBook(book: ShelfBook, data: AppData, onOpen: (String) -> Unit, openNewTab: (String) -> Unit) {
    val open = {
        data.selectBook(book.file)
        if (book.kindIsPdf()) onOpen("pdf") else onOpen("book")
    }
    Column(Modifier.clickable { open() }) {
        Box {
            ShelfCover(book, true)
            Box(
                Modifier.matchParentSize().clickable {
                    data.selectBook(book.file)
                    openNewTab("book")
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(book.shortTitle, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        val progress = data.bookProgress[book.file.path]
        if (progress != null && progress.pageCount > 0) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { progress.percent / 100f },
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
            )
        } else {
            Text(if (book.file.available) "Not started" else "In cloud", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ListBook(book: ShelfBook, data: AppData, onOpen: (String) -> Unit, openNewTab: (String) -> Unit) {
    val progress = data.bookProgress[book.file.path]
    MedCard(onClick = {
        data.selectBook(book.file)
        if (book.kindIsPdf()) onOpen("pdf") else onOpen("book")
    }) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfCover(book, false, Modifier.width(44.dp))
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

/** Book detail, matching the library's second screen: real file facts and real saved progress. */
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
    LaunchedEffect(book) {
        if (book == null) return@LaunchedEffect
        data.openTab(
            com.medos.mobile.data.OpenTab(
                id = "book:${book.path}", title = book.name, subtitle = book.kind.label,
                route = "book", kind = com.medos.mobile.data.OpenTab.KIND_BOOK,
                preview = listOfNotNull(book.source, sizeText(book.bytes)).joinToString(" · "),
            ),
        )
        data.addRecent(ContentItem(book.name, Source.Library, book.kind.label, book.path, route = "book"))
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
                    data.toggleBookmark(ContentItem(book.name, Source.Library, book.kind.label, book.path, route = "book"))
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
                    ShelfCover(shelfBook, false, Modifier.width(104.dp))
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
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { progress.percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }

        item { SectionLabel("Contents") }
        if (highlights.isEmpty()) {
            item {
                Text(
                    "No saved passages in this book yet. Highlights you make in the reader appear here with their page numbers.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(highlights.take(20), key = { it.id }) { h ->
                MedCard(onClick = {
                    data.selectBook(book)
                    data.pendingPdfPage = h.page
                    onOpen("pdf")
                }) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(50)).background(x.teal.fg),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(h.note.ifBlank { "Highlighted passage" }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text("p. ${h.page + 1}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            if (!book.available) {
                MedCard(onClick = { onSheet(SheetPage.Modules(back = false)) }) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Rounded.CloudDownload, null, tint = x.blue.fg)
                        Spacer(Modifier.width(8.dp))
                        Text("Get from pack · ${sizeText(book.bytes)}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            } else {
                MedCard(onClick = {
                    data.selectBook(book)
                    onOpen("pdf")
                }) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (progress == null) "Start reading" else "Continue · page ${progress.page + 1}",
                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimary,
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
        item {
            Text(
                "The app does not convert or modify book files. Only your highlights and reading position are stored, separately from the file.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
