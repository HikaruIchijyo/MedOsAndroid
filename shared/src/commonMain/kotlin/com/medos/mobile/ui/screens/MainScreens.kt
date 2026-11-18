package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
    val subjects = rd.quizSubjects
    val drugs = rd.drugs
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = true), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MedLogo(44.dp)
                Column(Modifier.weight(1f)) {
                    Text("MedOS", style = MaterialTheme.typography.titleLarge)
                    Text("Clinical decision support", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                FilledTonalIconButton(onClick = { onSheet(SheetPage.OpenTabs) }, shape = RoundedCornerShape(13.dp)) {
                    Text("${data.openTopics.size}", style = MaterialTheme.typography.labelLarge)
                }
                FilledTonalIconButton(onClick = onCycleTheme, shape = RoundedCornerShape(13.dp)) { Icon(Icons.Rounded.Contrast, "Change theme") }
            }
        }
        item { SearchEntry("Search drugs, glossary and Q-Bank", { onOpen("search") }) }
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
            if (docs.isEmpty() && subjects.isEmpty() && drugs.isEmpty()) item {
                ItemCard(Icons.Rounded.Folder, x.blue, "No content installed", "Import a content pack to fill Home, Search and the library", {
                    onSheet(SheetPage.Modules(back = false))
                })
            }
            docs.firstOrNull()?.let { d ->
                item {
                    ItemCard(Icons.Rounded.Description, x.green, d.title, d.subtitle, {
                        data.activeDocumentId = d.id
                        onOpen("reader")
                    })
                }
            }
            subjects.firstOrNull()?.let { s ->
                item {
                    ItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank · ${s.name}", "${s.questionCount} questions", {
                        data.activeQuizSubjectId = s.id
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

// ───────── Search ─────────
@Composable
fun SearchScreen(repo: MedRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    var q by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<Source?>(null) }
    val query = q.trim()
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    // Typing no longer queries the packs on the UI thread: each keystroke waits 180 ms, then the
    // search runs on IO, so a slow SD card cannot stall the keyboard.
    LaunchedEffect(query, filter, repo) {
        if (query.length < 2) {
            hits = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(180)
        val found = withContext(Dispatchers.IO) { repo.search(query) }
        hits = found.filter { filter == null || it.source == filter }
            .distinctBy { "${it.source.label}:${it.title}" }
        searching = false
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Search", null, onBack) }
        item { SearchField(q, { q = it }, "Topic, medication, score or question") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(filter == null, { filter = null }, { Text("All") }) }
                items(listOf(Source.UpToDate, Source.Drugs, Source.Glossary)) { s -> FilterChip(filter == s, { filter = if (filter == s) null else s }, { Text(s.label) }) }
            }
        }
        when {
            query.length < 2 -> item { Muted("Type at least 2 characters", Modifier.padding(top = 24.dp)) }
            searching && hits.isEmpty() -> item {
                Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Muted("Searching…")
                }
            }
            hits.isEmpty() -> item { Muted("No results for “$query”", Modifier.padding(top = 24.dp)) }
            else -> {
                item { Muted("Long-press a result for a quick peek", Modifier.padding(start = 4.dp)) }
                items(hits) { h ->
                    ResultRow(h.title, "${h.source.label} · ${h.kind}", h.source.tone(),
                        { onOpen(h.route) },
                        onLongClick = { onSheet(SheetPage.Peek(ContentItem(h.title, h.source, h.kind, h.summary), h.route)) })
                }
            }
        }
    }
}

// ───────── Library ─────────
@Composable
fun LibraryScreen(repo: MedRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val docs = rd.documents
    val subjects = rd.quizSubjects
    val drugs = rd.drugs
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Library", "Imported reference content", onBack) }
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
                "${subjects.sumOf { it.questionCount }} questions across ${subjects.size} subjects") { onOpen("qbank") }
        }
        item {
            ItemCard(Icons.Rounded.Translate, x.blue, "Glossary",
                "${rd.glossaryCount} indexed terms") { onOpen("glossary") }
        }
        item { Muted("Rows are verbatim copies of the source databases, imported as content packs. Nothing is bundled with the app.") }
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
