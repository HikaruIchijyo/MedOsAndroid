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
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.theme.*

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ───────── Home ─────────
@Composable
fun HomeScreen(settings: AppSettings, data: AppData, pilot: PilotRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onCycleTheme: () -> Unit) {
    val x = Med.extras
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
        item { SearchEntry("Search UpToDate, AMBOSS, drugs, QBank", { onOpen("search") }) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("Quick tools")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ColorTile("Dose calc", Icons.Rounded.Vaccines, x.violet, Modifier.weight(1f)) { onOpen("dose") }
                    ColorTile("Calculators", Icons.Rounded.Calculate, x.teal, Modifier.weight(1f)) { onOpen("calculators") }
                    ColorTile("Emergency", Icons.Rounded.Emergency, x.rose, Modifier.weight(1f)) { onOpen("acls") }
                }
            }
        }
        if (settings.showRecents) {
            item { SectionLabel("Bundled content") }
            pilot.allDocuments().firstOrNull()?.let { d ->
                item {
                    ItemCard(Icons.Rounded.Description, x.green, d.title, d.subtitle, {
                        data.activeDocumentId = d.id
                        onOpen("reader")
                    })
                }
            }
            pilot.quizSubjects().firstOrNull()?.let { s ->
                item {
                    ItemCard(Icons.Rounded.Quiz, x.amber, "Q-Bank · ${s.name}", "${s.bundledCount} bundled questions", {
                        data.activeQuizSubjectId = s.id
                        data.activeQuizQuestionId = null
                        onOpen("qbank")
                    })
                }
            }
            pilot.realDrugs().firstOrNull()?.let { d ->
                item { ItemCard(Icons.Rounded.Medication, x.violet, d.name, d.drugClass, { onOpen("drug") }) }
            }
        }
    }
}

// ───────── Search ─────────
@Composable
fun SearchScreen(pilot: PilotRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    var q by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<Source?>(null) }
    val query = q.trim()
    // Only real, provenance-tracked rows reach search results — no demo catalogue.
    val hits = remember(query, filter) {
        pilot.search(query).filter { filter == null || it.source == filter }
            .distinctBy { "${it.source.label}:${it.title}" }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Search", null, onBack) }
        item { SearchField(q, { q = it }, "Topic, medication, score or question") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(filter == null, { filter = null }, { Text("All") }) }
                items(listOf(Source.Drugs, Source.Glossary, Source.QBank)) { s -> FilterChip(filter == s, { filter = if (filter == s) null else s }, { Text(s.label) }) }
            }
        }
        when {
            query.length < 2 -> item { Muted("Type at least 2 characters", Modifier.padding(top = 24.dp)) }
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
fun LibraryScreen(pilot: PilotRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val docs = remember(pilot) { pilot.allDocuments() }
    val subjects = remember(pilot) { pilot.quizSubjects() }
    val drugs = remember(pilot) { pilot.realDrugs() }
    val counts = remember(pilot) { pilot.dataStatus().counts }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Library", "Bundled reference content", onBack) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigCard("Reader", "${docs.size} First Aid documents", Icons.Rounded.LocalHospital, x.rose, Modifier.weight(1f)) { onOpen("reader") }
                BigCard("Data pack", "Bundled content and integrity", Icons.Rounded.Download, x.blue, Modifier.weight(1f)) { onSheet(SheetPage.Modules(back = false)) }
            }
        }
        item { SectionLabel("Bundled content") }
        item {
            ItemCard(Icons.Rounded.Description, x.green, "First Aid documents",
                "${docs.size} documents · ${counts["document_sections"] ?: 0} verbatim sections") { onOpen("reader") }
        }
        item {
            ItemCard(Icons.Rounded.Medication, x.violet, "Drug reference",
                "${drugs.size} drugs · ${counts["drug_dosing_rules"] ?: 0} dosing rules") { onOpen("drugs") }
        }
        item {
            ItemCard(Icons.Rounded.Quiz, x.amber, "MKSAP Q-Bank",
                "${subjects.sumOf { it.bundledCount }} questions across ${subjects.size} subjects") { onOpen("qbank") }
        }
        item {
            ItemCard(Icons.Rounded.Translate, x.blue, "Glossary",
                "${pilot.glossaryCount()} indexed terms") { onOpen("glossary") }
        }
        item { Muted("Bundled rows are verbatim, provenance-tracked copies of the source databases. Additional content arrives as optional packs.") }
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
