package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.discoverDataFiles
import com.medos.mobile.discoverLibraryFiles
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.ui.LocalOpenNewTab
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.localSearchHits
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.sheets.icon
import com.medos.mobile.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ───────── Home ─────────
@Composable
fun HomeScreen(settings: AppSettings, data: AppData, repo: MedRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onCycleTheme: () -> Unit) {
    val x = Med.extras
    val openNewTab = LocalOpenNewTab.current
    // Read from the snapshot loaded once off the main thread, not from the database here.
    val rd = LocalRepoData.current
    val docs = rd.documents
    val banks = rd.quizBanks
    val drugs = rd.drugs
    // Log what content is actually on this device, so the Logs screen always shows the truth.
    // The integrity scan lands after the lists, so wait for it before saying "no content".
    LaunchedEffect(rd.statusLoaded) {
        if (!rd.statusLoaded) return@LaunchedEffect
        val hasContent = rd.status.installed
        if (!hasContent) {
            data.log(LogLevel.Info, "Home", "Opened · no content pack installed · app ships no medical data")
        } else {
            data.log(LogLevel.Info, "Home", "Opened · content installed · ${rd.status.rowCount} rows · ${rd.documents.size} topics · ${drugs.size} drugs · ${rd.quizQuestionCount} questions")
        }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = true), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MedLogo(44.dp)
                Column(Modifier.weight(1f)) {
                    Text("MedOS", style = MaterialTheme.typography.titleLarge)
                    Text("Clinical decision support", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                TabBadge()
                FilledTonalIconButton(onClick = onCycleTheme, shape = RoundedCornerShape(13.dp)) { Icon(Icons.Rounded.Contrast, "Change theme") }
            }
        }
        item { SearchEntry("Search everything on this device", { onOpen("search") }) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("Quick tools")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ColorTile("Calculators", Icons.Rounded.Calculate, x.teal, Modifier.weight(1f)) { onOpen("calculators") }
                    ColorTile("Emergency", Icons.Rounded.Emergency, x.rose, Modifier.weight(1f)) { onOpen("acls") }
                }
            }
        }
        if (settings.showRecents) {
            // Real recents: the content the user actually opened, newest first.
            val recents = data.recentItems
            if (recents.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Recent", Modifier.weight(1f))
                        TextButton({ data.clearRecentItems() }) { Text("Clear") }
                    }
                }
                items(recents.take(4), key = { it.route.ifBlank { "${it.source.label}:${it.title}" } }) { r ->
                    val route = r.route.ifBlank { if (r.source == Source.Drugs) "drug" else if (r.source == Source.Calculators) "calculators" else "reader" }
                    LongPressItemCard(
                        r.source.icon(), r.source.tone(), r.title,
                        listOfNotNull(r.source.label, r.kind.takeIf { it.isNotBlank() }, r.summary.takeIf { it.isNotBlank() })
                            .joinToString(" · "),
                        { onOpen(route) },
                        onLongClick = { openNewTab(route) },
                    )
                }
            } else {
                item { SectionLabel("From your content") }
                when {
                    // Still reading the packs: placeholders instead of a false "nothing installed".
                    !rd.loaded -> {
                        item { SkeletonCard(2) }
                        item { SkeletonCard(2) }
                    }
                    docs.isEmpty() && banks.isEmpty() && drugs.isEmpty() -> item {
                        if (!rd.statusLoaded) {
                            LoadingNote("Checking the installed packs…")
                        } else {
                            ItemCard(Icons.Rounded.Folder, x.blue, "No content installed", "Import a content pack to fill Home, Search and the library", {
                                onSheet(SheetPage.Modules(back = false))
                            })
                        }
                    }
                    else -> {
                        docs.firstOrNull()?.let { d ->
                            item {
                                LongPressItemCard(Icons.Rounded.Description, x.green, d.title, d.subtitle, {
                                    data.activeDocumentId = d.id
                                    onOpen("reader")
                                }, onLongClick = { data.activeDocumentId = d.id; openNewTab("reader") })
                            }
                        }
                        banks.firstOrNull()?.let { b ->
                            item {
                                LongPressItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank · ${b.name}", "${b.usableSubjects.size} subjects · ${b.questionCount} questions", {
                                    data.activeQuizBankId = b.id
                                    data.activeQuizSubjectId = null
                                    data.activeQuizSystemId = null
                                    data.activeQuizQuestionId = null
                                    onOpen("qbank")
                                }, onLongClick = {
                                    data.activeQuizBankId = b.id
                                    data.activeQuizSubjectId = null
                                    data.activeQuizSystemId = null
                                    data.activeQuizQuestionId = null
                                    openNewTab("qbank")
                                })
                            }
                        }
                        drugs.firstOrNull()?.let { d ->
                            item {
                                LongPressItemCard(Icons.Rounded.Medication, x.violet, d.name, d.drugClass,
                                    { onOpen("drug:${d.drugId}") },
                                    onLongClick = { openNewTab("drug:${d.drugId}") })
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────── Search ─────────
@Composable
fun SearchScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null, initialQuery: String = "") {
    val x = Med.extras
    var q by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
    val query = q.trim()
    var filter by remember { mutableStateOf<Source?>(null) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val recent = data.recentSearches
    val rd = LocalRepoData.current
    // Browse destinations are real screens holding real content; the pills carry no counts, so
    // they can never advertise a number that is out of date with the loaded packs.
    val browse = listOf(
        Triple(Icons.Rounded.Description, x.green to "Topics", "reader"),
        Triple(Icons.Rounded.Medication, x.rose to "Drugs", "drugs"),
        Triple(Icons.Rounded.Quiz, x.amber to "Q-Bank", "qbank"),
        Triple(Icons.Rounded.Calculate, x.teal to "Calculators", "calculators"),
        Triple(Icons.Rounded.ViewInAr, x.blue to "Anatomy", "anatomy"),
        Triple(Icons.Rounded.AutoStories, x.violet to "Library", "library"),
    )
    // "See all" expands one source in place; a new query starts collapsed again.
    val expanded = remember(query) { mutableStateMapOf<Source, Boolean>() }
    // Log every query with its hit count; when nothing is found, say why so the Logs screen is useful.
    fun logSearch(found: Int) {
        if (query.length >= 2) {
            data.log(
                if (found == 0) LogLevel.Warn else LogLevel.Info, "Search",
                if (found == 0) "“$query” · no results (index pack or content may be missing)" else "“$query” · $found hit${if (found == 1) "" else "s"}",
            )
        }
    }

    // Typing no longer queries the packs on the UI thread: each keystroke waits 180 ms, then the
    // search runs on IO, so a slow SD card cannot stall the keyboard.
    LaunchedEffect(query, filter, repo, rd.quizBanks) {
        if (query.length < 2) {
            hits = emptyList(); searching = false; return@LaunchedEffect
        }
        searching = true
        delay(180)
        // Never let a bad query or a missing index pack crash the Search screen: surface it in the
        // Logs screen instead and keep showing what we already have.
        val found = try {
            withContext(Dispatchers.IO) { repo.search(query) }
        } catch (e: Exception) {
            data.log(LogLevel.Error, "Search", "query “$query” failed: ${e.message}")
            emptyList()
        }
        hits = (found + rd.localSearchHits(query)).filter { filter == null || it.source == filter }
            .distinctBy { "${it.source.label}:${it.title}" }
        searching = false
        logSearch(hits.size)
        // Remember the query itself, not every prefix typed on the way to it.
        data.addSearch(query)
    }
    val results = hits
    val bySource = results.groupBy { it.source }
    val topHit = results.firstOrNull()

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Search", null, onBack) { TabBadge() } }
        item { SearchField(q, { q = it }, "Search anything…", modifier = Modifier.fillMaxWidth()) }
        // Always-visible browse pills at the top, like a browser's tab strip.
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(browse) { (icon, toneAndLabel, route) ->
                    browsePill(icon, toneAndLabel.first, toneAndLabel.second) { onOpen(route) }
                }
            }
        }

        if (query.isEmpty()) {
            // ── Idle: recent searches only ──
            if (recent.isNotEmpty()) {
                item { SectionLabel("Recent") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        items(recent.toList()) { r -> FilterChip(false, { q = r }, { Text(r) }) }
                        item { IconButton({ data.clearSearches() }) { Icon(Icons.Rounded.Clear, "Clear recent") } }
                    }
                }
            }
            if (rd.loaded && rd.documents.isEmpty() && rd.drugs.isEmpty() && rd.quizBanks.isEmpty()) {
                item { Muted("Nothing is imported yet. Add a pack in Settings › Modules to search it here.", Modifier.padding(top = 24.dp)) }
            } else if (recent.isEmpty()) {
                item { Muted("No recent searches yet. Type something above.", Modifier.padding(top = 24.dp)) }
            }
        } else {
            // ── Results ──
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == null, { filter = null }, { Text("All (${results.size})") })
                    // Only sources that really have hits: a chip that can never match is a dead end.
                    bySource.keys.sortedBy { it.ordinal }.forEach { s ->
                        FilterChip(filter == s, { filter = if (filter == s) null else s }, { Text("${s.label} ${bySource[s]?.size ?: 0}") })
                    }
                }
            }
            if (searching && results.isEmpty()) {
                item {
                    Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Muted("Searching…")
                    }
                }
            } else if (results.isEmpty()) {
                item { MedCard { Text("No results for “$query”.", Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium) } }
                item { Muted("Try a different word, or import the pack that covers it in Settings › Modules.", Modifier.padding(16.dp)) }
            } else {
                // Top hit card
                topHit?.let { h ->
                    item { SectionLabel("Top result") }
                    item {
                        MedCard(onClick = { onOpen(h.route) }) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(h.source.tone().fg))
                                    Column(Modifier.weight(1f)) {
                                        Text(h.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                                        Muted("${h.source.label} · ${h.kind}")
                                    }
                                }
                                if (h.summary.isNotBlank()) Text(h.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MedButton("Open", { onOpen(h.route) }, modifier = Modifier.weight(1f), icon = Icons.Rounded.OpenInNew)
                                    MedButton("Peek", { onSheet(SheetPage.Peek(ContentItem(h.title, h.source, h.kind, h.summary), h.route)) }, tonal = true, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                // Best match in each category, expandable in place.
                bySource.entries.sortedBy { it.key.ordinal }.forEach { (source, sourceHits) ->
                    val open = expanded[source] == true
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("${source.label} (${sourceHits.size})", Modifier.weight(1f))
                            if (sourceHits.size > 3) TextButton(onClick = { expanded[source] = !open }) { Text(if (open) "Show less" else "See all") }
                        }
                    }
                    item {
                        Column {
                            (if (open) sourceHits else sourceHits.take(3)).forEach { h ->
                                ResultRow(h.title, "${h.kind}", h.source.tone(), { onOpen(h.route) },
                                    onLongClick = { onSheet(SheetPage.Peek(ContentItem(h.title, h.source, h.kind, h.summary), h.route)) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A compact browse pill: icon and label only, no count that could go stale. */
@Composable
private fun browsePill(icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = { Icon(icon, null, Modifier.size(16.dp), tint = tone.fg) },
        shape = RoundedCornerShape(20.dp),
    )
}

// ───────── Library ─────────
@Composable
fun LibraryScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val packs = LocalPacks.current
    val openNewTab = LocalOpenNewTab.current
    val docs = rd.documents
    val banks = rd.quizBanks
    val drugs = rd.drugs

    // Loose books the user copied in, plus book files inside installed packs. Both are found off
    // the main thread; the manifest reads are in-memory so they do not touch the large databases.
    val medosRoot = packs?.importFolder?.trimEnd('/').orEmpty()
    val booksFolder = if (medosRoot.isBlank()) "" else "$medosRoot/books"
    var books by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var dataFiles by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var installedPacks by remember { mutableStateOf<List<com.medos.mobile.data.packs.InstalledPack>>(emptyList()) }
    var showData by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val openFile = rememberFileOpener()
    LaunchedEffect(booksFolder, rd.revision, packs) {
        val found = withContext(Dispatchers.IO) {
            val out = ArrayList<LibraryFile>()
            if (booksFolder.isNotBlank()) out += discoverLibraryFiles(booksFolder)
            // Also scan the MedOs root so a book dropped anywhere under it is found, not only one
            // placed in books/. Installed packs are skipped — they are listed separately below.
            if (medosRoot.isNotBlank()) {
                out += discoverLibraryFiles(medosRoot).filter { "/packs/" !in it.path && "/userdata/" !in it.path }
            }
            val store = packs?.store
            installedPacks = store?.installed().orEmpty()
            installedPacks.forEach { p ->
                repo.packFiles(p.id).forEach { f ->
                    if (f.kind.isBook) store?.file(p.id, f.path)?.let { abs ->
                        out += LibraryFile(abs, f.name, f.bytes, f.kind, p.title)
                    }
                }
            }
            out.distinctBy { it.path }.sortedWith(compareBy({ it.name.lowercase() }, { it.source }))
        }
        books = found
        // Loose databases/archives in the MedOs folder. Listed here so they are visible rather than
        // silently skipped; installed packs are excluded because they have their own rows.
        dataFiles = withContext(Dispatchers.IO) {
            if (medosRoot.isBlank()) emptyList()
            else discoverDataFiles(medosRoot).filter { "/packs/" !in it.path }
        }
    }
    val shown = remember(books, query) {
        val q = query.trim()
        if (q.isBlank()) books else books.filter { it.name.contains(q, true) || it.source.contains(q, true) }
    }

    LaunchedEffect(rd.statusLoaded) {
        if (!rd.statusLoaded) return@LaunchedEffect
        val hasContent = rd.status.installed
        if (!hasContent) {
            data.log(LogLevel.Info, "Library", "Opened · no content pack installed")
        } else {
            data.log(LogLevel.Info, "Library", "Opened · content installed · ${docs.size} documents · ${books.size} book files · ${drugs.size} drugs · ${rd.quizQuestionCount} questions · ${rd.glossaryCount} glossary terms")
        }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Library", "Books, files and everything imported", onBack) { TabBadge() } }
        if (!rd.loaded) {
            item { SkeletonList(3) }
        } else {
        item { SectionLabel("Books & documents") }
        if (books.isEmpty()) {
            item {
                ItemCard(Icons.Rounded.FolderOff, x.rose, "No book files yet",
                    if (booksFolder.isBlank()) "Open a content pack to see its books"
                    else "Copy PDF, EPUB or text files into $booksFolder, then reopen this screen") { onSheet(SheetPage.Modules(back = false)) }
            }
        } else {
            item { SearchField(query, { query = it }, "Search ${books.size} books and documents") }
            items(shown, key = { it.path }) { b ->
                LongPressItemCard(
                    iconFor(b.kind), toneFor(b.kind, x), b.name,
                    listOfNotNull(b.kind.label, b.source, sizeText(b.bytes)).joinToString(" · "),
                    onClick = { data.selectBook(b); onOpen("book") },
                    onLongClick = { data.selectBook(b); openNewTab("book") },
                )
            }
        }
        // Books here are the indexed reader topics; the index searches every pack.
        item { SectionLabel("Reading & search") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigCard("Topics", "${docs.size} documents", Icons.Rounded.MenuBook, x.rose, Modifier.weight(1f)) { onOpen("reader") }
                BigCard(
                    "Index",
                    if (rd.glossaryCount > 0) "${rd.glossaryCount} terms · search all packs"
                    else "Search imported content",
                    Icons.Rounded.TravelExplore, x.blue, Modifier.weight(1f),
                ) { onOpen("search") }
            }
        }
        item {
            ItemCard(Icons.Rounded.HealthAndSafety, x.teal, "Browse topics",
                "${docs.size} documents, listed by title") { onOpen("clinical") }
        }
        item { SectionLabel("Study") }
        item {
            ItemCard(Icons.Rounded.Medication, x.violet, "Drug reference",
                "${drugs.size} drugs · ${drugs.sumOf { it.rules.size }} dosing rules") { onOpen("drugs") }
        }
        item {
            ItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank",
                "${rd.quizQuestionCount} questions across ${rd.quizSubjectCount} subjects · ${banks.size} banks") { onOpen("qbank") }
        }
        item {
            ItemCard(Icons.Rounded.ViewInAr, x.blue, "3D anatomy",
                "GLB models and the anatomy atlas · from the Anatomy pack") { onOpen("anatomy") }
        }
        item { SectionLabel("Content packs") }
        // The Library itself is the browser: every installed pack is a real row that opens its
        // tables and files directly. Managing packs stays one clearly-labelled action below.
        if (installedPacks.isNotEmpty()) {
            items(installedPacks, key = { it.id }) { p ->
                ItemCard(Icons.Rounded.Inventory2, x.green, p.title,
                    "Browse tables and files · ${sizeText(p.bytesOnDisk)}") { onOpen("data:${p.id}") }
            }
        }
        item {
            ItemCard(Icons.Rounded.Tune, x.blue, "Manage modules",
                "Import, remove and check installed packs") { onSheet(SheetPage.Modules(back = false)) }
        }
        // Loose source files (databases, archives) live outside the packs. Show them on demand so
        // the Library stays uncluttered, but nothing is hidden from the user.
        if (dataFiles.isNotEmpty()) {
            item { SectionLabel("Source files & databases") }
            item {
                MedCard(onClick = { showData = !showData }) {
                    Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(if (showData) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = x.blue.fg)
                        Column(Modifier.weight(1f)) {
                            Text(if (showData) "Hide source files" else "Show source files", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${dataFiles.size} files in $medosRoot · raw databases and archives",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (showData) {
                items(dataFiles, key = { it.path }) { f ->
                    LongPressItemCard(
                        iconFor(f.kind), toneFor(f.kind, x), f.name,
                        listOfNotNull(f.kind.label, sizeText(f.bytes)).joinToString(" · "),
                        onClick = { openFile(f.path) },
                    )
                }
                item { Muted("Old PC-data databases (FTS3/FTS4/FTS5) import directly from the converter. Only spellfix1 files need a desktop conversion first.") }
            }
        }
        item { Muted("Book files stay where you put them. Rows are verbatim copies of the source databases, imported as content packs. Nothing is bundled with the app.") }
        }
    }
}

/** One book from the Library: real file details and a hand-off to the device's PDF/EPUB reader. */
@Composable
fun BookScreen(data: AppData, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    val book = data.activeBook
    val opener = rememberFileOpener()
    var openFailed by remember(book) { mutableStateOf(false) }
    val x = Med.extras
    LaunchedEffect(book) {
        if (book == null) return@LaunchedEffect
        data.openTab(
            OpenTab(
                id = "book:${book.path}", title = book.name, subtitle = book.kind.label,
                route = "book", kind = OpenTab.KIND_BOOK,
                preview = listOfNotNull(book.source, sizeText(book.bytes)).joinToString(" · "),
            ),
        )
        data.addRecent(ContentItem(book.name, Source.Library, book.kind.label, book.path, route = "book"))
    }
    if (book == null) {
        SubScreen("Book", null, onBack) { item { Muted("No book selected. Choose one from the Library.") } }
        return
    }
    SubScreen(book.name, book.kind.label, onBack, action = { TabBadge() }) {
        item {
            MedCard {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Muted("File")
                    Text(book.name, style = MaterialTheme.typography.titleMedium)
                    Muted(listOfNotNull(book.source, sizeText(book.bytes)).joinToString(" · "))
                    Muted(book.path)
                }
            }
        }
        if (book.kind == PackEntryKind.Pdf) {
            item {
                Button(onClick = { onOpen("pdf") }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Highlight, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open in MedOS reader")
                }
                Spacer(Modifier.height(8.dp))
                Muted("Page navigation, zoom and drag-to-highlight with notes. Highlights are saved on this device; the PDF is never changed.")
            }
        }
        item {
            OutlinedButton(onClick = { openFailed = !opener(book.path) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open with another app")
            }
            if (openFailed) {
                Spacer(Modifier.height(8.dp))
                Muted("No app on this device offered to open it. The file is at ${book.path}.")
            }
        }
        item { Muted("The app does not convert or modify book files. Only your highlights and notes are stored, separately from the file.") }
    }
}

@Composable
private fun BigCard(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    MedCard(modifier, onClick) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconChip(icon, tone, size = 42.dp)
            Column { Text(title, style = MaterialTheme.typography.titleMedium); Muted(sub) }
        }
    }
}
