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
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.SheetPage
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
        item { SearchEntry("Search topics, drugs and glossary", { onOpen("search") }) }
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
                            ItemCard(Icons.Rounded.Description, x.green, d.title, d.subtitle, {
                                data.activeDocumentId = d.id
                                onOpen("reader")
                            })
                        }
                    }
                    banks.firstOrNull()?.let { b ->
                        item {
                            ItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank · ${b.name}", "${b.usableSubjects.size} subjects · ${b.questionCount} questions", {
                                data.activeQuizBankId = b.id
                                data.activeQuizSubjectId = null
                                data.activeQuizSystemId = null
                                data.activeQuizQuestionId = null
                                onOpen("qbank")
                            })
                        }
                    }
                    drugs.firstOrNull()?.let { d ->
                        item { ItemCard(Icons.Rounded.Medication, x.violet, d.name, d.drugClass, { onOpen("drug:${d.drugId}") }) }
                    }
                }
            }
        }
    }
}

// ───────── Search ─────────
@Composable
fun SearchScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    var q by rememberSaveable { mutableStateOf("") }
    val query = q.trim()
    var filter by remember { mutableStateOf<Source?>(null) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val recent = data.recentSearches
    val rd = LocalRepoData.current
    // Real suggestions from the packs, shown only when they actually return a hit: a "Try" chip
    // that leads to "no results" is worse than no chip at all.
    val candidates = remember(rd.documents, rd.drugs, rd.quizBanks) {
        buildList {
            rd.drugs.take(4).forEach { add(it.name) }
            rd.documents.take(4).forEach { add(it.title.split(" ").take(3).joinToString(" ")) }
            rd.quizBanks.firstOrNull()?.usableSubjects?.take(2)?.forEach { add(it.name) }
        }.map { it.trim() }.filter { it.length >= 2 }.distinct().take(8)
    }
    var tryTerms by remember(repo, candidates) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(candidates, repo) {
        if (candidates.isEmpty()) { tryTerms = emptyList(); return@LaunchedEffect }
        tryTerms = withContext(Dispatchers.IO) {
            candidates.filter { c -> runCatching { repo.search(c) }.getOrNull()?.isNotEmpty() == true }
        }
    }
    val calcCount = remember { calculatorCatalog().size }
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
        hits = (found + localSearchHits(query, rd)).filter { filter == null || it.source == filter }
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

        if (query.isEmpty()) {
            // ── Idle: recent, real suggestions, browse by type ──
            if (recent.isNotEmpty()) {
                item { SectionLabel("Recent") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        items(recent.toList()) { r -> FilterChip(false, { q = r }, { Text(r) }) }
                        item { IconButton({ data.clearSearches() }) { Icon(Icons.Rounded.Clear, "Clear recent") } }
                    }
                }
            }
            if (tryTerms.isNotEmpty()) {
                item { SectionLabel("Try") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tryTerms) { t -> FilterChip(false, { q = t }, { Text(t) }) }
                    }
                }
            }
            item { SectionLabel("Browse by type") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Each card opens the screen that really holds that content, with its real count.
                    val chips = listOf(
                        typeChip(Icons.Rounded.Description, x.green, "Topics", "${rd.documents.size} documents") { onOpen("reader") },
                        typeChip(Icons.Rounded.Medication, x.rose, "Drugs", "${rd.drugs.size} monographs") { onOpen("drugs") },
                        typeChip(Icons.Rounded.Quiz, x.amber, "Q-Bank", "${rd.quizQuestionCount} questions") { onOpen("qbank") },
                        typeChip(Icons.Rounded.Calculate, x.teal, "Calculators", "$calcCount formulas") { onOpen("calculators") },
                        typeChip(Icons.Rounded.AutoStories, x.violet, "Library", "${rd.quizBanks.size} banks · packs") { onOpen("library") },
                    )
                    chunks(3, chips).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { it } }
                    }
                }
            }
            if (rd.loaded && rd.documents.isEmpty() && rd.drugs.isEmpty() && rd.quizBanks.isEmpty()) {
                item { Muted("Nothing is imported yet. Add a pack in Settings › Modules to search it here.", Modifier.padding(top = 24.dp)) }
            } else if (recent.isEmpty() && tryTerms.isEmpty()) {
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

/** Browse-by-type chip with an accent colour. */
@Composable
private fun typeChip(icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, label: String, sub: String, onClick: () -> Unit) {
    MedCard(onClick = onClick) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconChip(icon, tone, size = 32.dp)
            Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Muted(sub)
        }
    }
}

/** Split a list into fixed-size chunks. */
private fun <T> chunks(size: Int, list: List<T>): List<List<T>> =
    list.chunked(size)

/**
 * Hits for content the app already holds in memory rather than in the global search index:
 * calculators and the Q-Bank's own banks and subjects. Searching "qSOFA" or "Step 2 CK" used to
 * find nothing even though both are one tap away.
 */
private fun localSearchHits(query: String, rd: com.medos.mobile.ui.RepoData): List<SearchHit> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (terms.isEmpty()) return emptyList()
    fun matches(vararg fields: String) = terms.all { t -> fields.any { it.contains(t, true) } }
    val out = ArrayList<SearchHit>()
    calculatorCatalog().forEach { c ->
        if (matches(c.title, c.subtitle)) out += SearchHit(
            title = c.title,
            kind = "Calculator · ${c.category.label}",
            summary = c.subtitle,
            source = Source.Calculators,
            route = if (c.title.startsWith("eGFR")) "egfr" else "calc:${c.title}",
        )
    }
    rd.quizBanks.forEach { b ->
        if (matches(b.name)) out += SearchHit(
            title = b.name,
            kind = "Q-Bank · bank",
            summary = "${b.questionCount} questions · ${b.usableSubjects.size} subjects",
            source = Source.QBank,
            route = "qbank:${b.id}",
        )
        b.usableSubjects.forEach { s ->
            if (matches(s.name)) out += SearchHit(
                title = s.name,
                kind = "Q-Bank · ${b.name}",
                summary = "${s.questionCount} questions in this subject",
                source = Source.QBank,
                route = "qbank:${b.id}:${s.id}",
            )
        }
    }
    return out.take(40)
}

// ───────── Library ─────────
@Composable
fun LibraryScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val docs = rd.documents
    val banks = rd.quizBanks
    val drugs = rd.drugs
    LaunchedEffect(rd.statusLoaded) {
        if (!rd.statusLoaded) return@LaunchedEffect
        val hasContent = rd.status.installed
        if (!hasContent) {
            data.log(LogLevel.Info, "Library", "Opened · no content pack installed")
        } else {
            data.log(LogLevel.Info, "Library", "Opened · content installed · ${docs.size} documents · ${drugs.size} drugs · ${rd.quizQuestionCount} questions · ${rd.glossaryCount} glossary terms")
        }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Library", "Imported reference content", onBack) { TabBadge() } }
        if (!rd.loaded) {
            item { SkeletonList(3) }
        } else {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigCard("Reader", "${docs.size} documents", Icons.Rounded.LocalHospital, x.rose, Modifier.weight(1f)) { onOpen("reader") }
                BigCard("Content", "Installed packs and integrity", Icons.Rounded.Download, x.blue, Modifier.weight(1f)) { onSheet(SheetPage.Modules(back = false)) }
            }
        }
        item { SectionLabel("Installed content") }
        item {
            ItemCard(Icons.Rounded.Description, x.green, "Reference documents",
                "${docs.size} documents from your packs") { onOpen("reader") }
        }
        item {
            ItemCard(Icons.Rounded.Medication, x.violet, "Drug reference",
                "${drugs.size} drugs · ${drugs.sumOf { it.rules.size }} dosing rules") { onOpen("drugs") }
        }
        item {
            ItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank",
                "${rd.quizQuestionCount} questions across ${rd.quizSubjectCount} subjects · ${banks.size} banks") { onOpen("qbank") }
        }
        item { Muted("Rows are verbatim copies of the source databases, imported as content packs. Nothing is bundled with the app.") }
        }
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
