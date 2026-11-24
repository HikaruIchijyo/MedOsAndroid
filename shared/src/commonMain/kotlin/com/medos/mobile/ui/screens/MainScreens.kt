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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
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
import com.medos.mobile.ui.components.inlineHtml
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.sheets.icon
import com.medos.mobile.ui.theme.*
import kotlinx.coroutines.CancellationException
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
    // A path-derived recent must only be judged against the *live* bank list. `loaded` can be set
    // from the cached snapshot before reload() finishes, and on a cold start the first composition
    // sees no banks at all — pruning there deleted every Q-Bank recent before the packs were read.
    val banksLive = rd.revision > 0
    // Prune genuinely stale Q-Bank recents in a coroutine after the live snapshot has loaded, never
    // during composition. Empty banks mean "not loaded / nothing installed yet", never "stale".
    LaunchedEffect(rd.revision) {
        if (rd.revision == 0 || rd.quizBanks.isEmpty()) return@LaunchedEffect
        val stale = data.recentItems.filter { r ->
            r.source == Source.QBank &&
                (r.targetKey.isNotBlank() || r.route.startsWith("question:")) &&
                if (r.targetKey.isNotBlank())
                    rd.quizBanks.resolveQuizRecent(r.targetKey) == null
                else rd.quizBanks.resolveLegacyQuestionRoute(r.route) == null
        }
        stale.forEach { data.removeRecent(it) }
    }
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
                items(recents.take(4), key = { it.targetKey.ifBlank { it.route.ifBlank { "${it.source.label}:${it.title}" } } }) { r ->
                    // Q-Bank recents carry path-derived ids, never trust their stored numeric route:
                    // re-import can renumber banks/subjects and leave a stale "no question" screen.
                    // Derive the route as a pure read; all state writes (activeQuiz, removeRecent,
                    // family preselection) happen in the effect above or in the destination's own
                    // validation — never during composition (BUGFIX).
                    val route = if (r.source == Source.QBank && banksLive &&
                        (r.targetKey.isNotBlank() || r.route.startsWith("question:"))
                    ) {
                        val resolved = if (r.targetKey.isNotBlank())
                            banks.resolveQuizRecent(r.targetKey)
                        else banks.resolveLegacyQuestionRoute(r.route)
                        if (resolved != null) "question:${resolved.bankId}:${resolved.subjectId}" else "qbank"
                    } else r.route.ifBlank {
                        if (r.source == Source.Drugs) "drug"
                        else if (r.source == Source.Calculators) "calculators" else "reader"
                    }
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
    val filter = data.searchSourceFilter
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val recent = data.recentSearches
    val rd = LocalRepoData.current
    // Browse destinations are real screens holding real content; shown only when the search box
    // is empty so results own the screen once the user starts typing.
    val browse = listOf(
        Triple(Icons.Rounded.Description, x.green to "Topics", "reader"),
        Triple(Icons.Rounded.Medication, x.rose to "Drugs", "drugs"),
        Triple(Icons.Rounded.Quiz, x.amber to "Q-Bank", "qbank"),
        Triple(Icons.Rounded.Calculate, x.teal to "Calculators", "calculators"),
        Triple(Icons.Rounded.ViewInAr, x.blue to "Anatomy", "anatomy"),
        Triple(Icons.Rounded.AutoStories, x.violet to "Library", "library"),
    )
    // Privacy-safe diagnostics: a query's length and hit count are logged, never its text. The
    // reason code says why a search came back empty without repeating what was typed.
    fun logSearch(found: Int) {
        if (query.length >= 2) {
            data.logEvent(
                Diagnostics.Phase.SEARCH, "search_done",
                kv = Diagnostics.sanitizeKv("qlen" to query.length, "hits" to found),
                out = if (found == 0) Diagnostics.Out.WARN else Diagnostics.Out.OK,
                reason = if (found == 0) Diagnostics.Reason.SEARCH_NO_HITS else Diagnostics.Reason.NONE,
            )
        }
    }

    // Typing no longer queries the packs on the UI thread: each keystroke waits 180 ms, then the
    // search runs on IO, so a slow SD card cannot stall the keyboard.
    LaunchedEffect(query, repo, rd.quizBanks) {
        if (query.length < 2) {
            hits = emptyList(); searching = false; return@LaunchedEffect
        }
        searching = true
        delay(180)
        // Never let a bad query or a missing index pack crash the Search screen: surface it in the
        // Logs screen instead and keep showing what we already have.
        val found = try {
            withContext(Dispatchers.IO) { repo.search(query) }
        } catch (e: CancellationException) {
            data.logEvent(
                Diagnostics.Phase.SEARCH, "search_cancelled",
                kv = Diagnostics.sanitizeKv("qlen" to query.length),
                out = Diagnostics.Out.CANCEL, reason = Diagnostics.Reason.SEARCH_CANCEL,
            )
            // Cancellation is not a search error: propagate it and write no further state.
            throw e
        } catch (e: Exception) {
            // Exception class only — e.message can carry the query, a path or a secret.
            data.logEvent(
                Diagnostics.Phase.SEARCH, "search_failed",
                kv = Diagnostics.sanitizeKv("qlen" to query.length, "error" to Diagnostics.exceptionClass(e)),
                out = Diagnostics.Out.FAIL, reason = Diagnostics.Reason.SEARCH_EXCEPTION,
            )
            emptyList()
        }
        hits = (found + rd.localSearchHits(query)).distinctBy { "${it.source.label}:${it.title}" }
        searching = false
        logSearch(hits.size)
        // Remember the query itself, not every prefix typed on the way to it.
        data.addSearch(query)
    }
    // Counts per source always describe the whole query, not the active chip: filtering must not
    // make the other categories look empty.
    val allHits = hits
    val results = if (filter == null) allHits else allHits.filter { it.source == filter }
    val bySource = allHits.groupBy { it.source }
    val topHit = results.firstOrNull()
    val expandedSource = filter

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("Search", null, onBack) { TabBadge() } }
        item { SearchField(q, { q = it; data.searchSourceFilter = null }, "Search anything…", modifier = Modifier.fillMaxWidth()) }

        if (query.isEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(browse) { (icon, toneAndLabel, route) ->
                        browsePill(icon, toneAndLabel.first, toneAndLabel.second) { onOpen(route) }
                    }
                }
            }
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
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = filter == null, onClick = { data.searchSourceFilter = null },
                            label = { Text("All (${allHits.size})") },
                        )
                    }
                    // Only sources that really have hits: a chip that can never match is a dead end.
                    bySource.keys.sortedBy { it.ordinal }.forEach { s ->
                        item(key = "chip-${s.name}") {
                            FilterChip(
                                selected = filter == s,
                                onClick = { data.searchSourceFilter = if (filter == s) null else s },
                                label = { Text("${s.label} ${bySource[s]?.size ?: 0}") },
                                leadingIcon = { Icon(s.icon(), null, Modifier.size(16.dp), tint = s.tone().fg) },
                            )
                        }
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
                // Source health: say which available sources were searched, so an empty result is
                // explained by missing packs rather than looking like a broken search.
                item {
                    val health = repo.searchSourceHealth()
                    if (health.isNotEmpty()) {
                        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            health.forEach { (label, available) ->
                                FilterChip(
                                    selected = available,
                                    onClick = {},
                                    enabled = false,
                                    label = { Text(if (available) "$label ✓" else "$label not installed") },
                                )
                            }
                        }
                    }
                }
                item { Muted("Try a different word, or import the pack that covers it in Settings › Modules.", Modifier.padding(16.dp)) }
            } else if (expandedSource == null) {
                // Top hit: the single best row, with the exact query marked in its title.
                topHit?.let { h ->
                    item { SectionLabel("Top result") }
                    item { TopHitCard(h, query, onOpen, onSheet) }
                }
                item { SectionLabel("Best match in each category") }
                // One best match per category, with See all switching the chip filter.
                bySource.entries.sortedBy { it.key.ordinal }.forEach { (source, sourceHits) ->
                    item(key = "head-${source.name}") {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(source.icon(), null, Modifier.size(18.dp), tint = source.tone().fg)
                            Spacer(Modifier.width(8.dp))
                            Text(source.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${sourceHits.size} ${if (sourceHits.size == 1) "result" else "results"}",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton({ data.searchSourceFilter = source }) { Text("See all") }
                        }
                    }
                    item(key = "best-${source.name}") {
                        SearchResultCard(sourceHits.first(), query, onOpen, onSheet)
                    }
                }
            } else {
                // See all: every result in one category, with the category named above.
                val source = expandedSource
                val sourceHits = bySource[source].orEmpty()
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(source.icon(), null, Modifier.size(18.dp), tint = source.tone().fg)
                        Spacer(Modifier.width(8.dp))
                        Text(source.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${sourceHits.size} for “$query”",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(sourceHits, key = { "${it.source.label}:${it.title}" }) { h ->
                    SearchResultCard(h, query, onOpen, onSheet)
                }
            }
        }
    }
}

/** The exact query, marked with a soft highlight so the matched text is obvious at a glance. */
private fun markedTitle(text: String, query: String): androidx.compose.ui.text.AnnotatedString {
    val base = inlineHtml(text)
    val needle = query.trim()
    if (needle.isEmpty()) return base
    val plain = base.text
    val start = plain.indexOf(needle, ignoreCase = true)
    if (start < 0) return base
    return androidx.compose.ui.text.buildAnnotatedString {
        append(base)
        addStyle(
            androidx.compose.ui.text.SpanStyle(
                background = Color(0xFFFFE066),
                color = Color(0xFF1A1A1A),
            ),
            start,
            start + needle.length,
        )
    }
}

/** One result card: category icon, highlighted title, source and a short summary. */
@Composable
private fun SearchResultCard(
    h: SearchHit, query: String,
    onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit,
) {
    val tone = h.source.tone()
    MedCard(
        onClick = { onOpen(h.route) },
        onLongClick = { onSheet(SheetPage.Peek(ContentItem(h.title, h.source, h.kind, h.summary), h.route)) },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconChip(h.source.icon(), tone, size = 42.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(markedTitle(h.title, query), style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text("${h.source.label} · ${h.kind}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val summary = cleanPreview(h.summary, 180)
                if (summary.isNotBlank()) {
                    Text(
                        summary, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** The single best result, promoted above the category sections. */
@Composable
private fun TopHitCard(h: SearchHit, query: String, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit) {
    val tone = h.source.tone()
    MedCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.clip(RoundedCornerShape(9.dp)).background(tone.bg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(h.source.icon(), null, Modifier.size(15.dp), tint = tone.fg)
                Text(h.source.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = tone.fg)
            }
            Text(markedTitle(h.title, query), style = MaterialTheme.typography.titleLarge)
            Text("${h.source.label} · ${h.kind}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val summary = cleanPreview(h.summary, 400)
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MedButton("Open", { onOpen(h.route) }, modifier = Modifier.weight(1f), icon = Icons.Rounded.OpenInNew)
                MedButton(
                    "Peek",
                    { onSheet(SheetPage.Peek(ContentItem(h.title, h.source, h.kind, h.summary), h.route)) },
                    tonal = true, modifier = Modifier.weight(1f), icon = Icons.Rounded.Visibility,
                )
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
