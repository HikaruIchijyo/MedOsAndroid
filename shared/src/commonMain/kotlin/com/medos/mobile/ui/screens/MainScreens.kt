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

private fun AppData.qProviderLabel() = (SampleData.providers.firstOrNull { it.id == qProviderId }?.name ?: "Q-Bank") + " " + qStep.label

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ───────── Home ─────────
@Composable
fun HomeScreen(settings: AppSettings, data: AppData, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onCycleTheme: () -> Unit) {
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
            item { SectionLabel("Continue") }
            item { ItemCard(Icons.Rounded.Description, x.green, "Hyponatremia: Evaluation of adults", "UpToDate · 62% read", { onOpen("reader") }) }
            item { ItemCard(Icons.Rounded.AutoStories, x.blue, "First Aid 2024", "PDF · page 142 of 712", { onOpen("pdf") }) }
            item { ItemCard(Icons.Rounded.Quiz, x.amber, "Block 2 · Question 14", "${data.qProviderLabel()} · 40 questions", { onOpen("question") }) }
        }
    }
}

// ───────── Search ─────────
@Composable
fun SearchScreen(pilot: PilotRepository, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    var q by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<Source?>(null) }
    val query = q.trim()
    val realHits = remember(query) { pilot.search(query) }
    val hits = remember(query, filter, realHits) {
        val demo = if (query.length < 2) emptyList()
        else SampleData.searchable.filter { it.title.contains(query, true) && (filter == null || it.source == filter) }
        val real = realHits.filter { filter == null || it.source == filter }
            .map { ContentItem(it.title, it.source, it.kind, it.summary) }
        (demo + real).distinctBy { "${it.source.label}:${it.title}" }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Search", null, onBack) }
        item { SearchField(q, { q = it }, "Topic, medication, score or question") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(filter == null, { filter = null }, { Text("All") }) }
                items(listOf(Source.UpToDate, Source.Drugs, Source.Glossary, Source.QBank)) { s -> FilterChip(filter == s, { filter = if (filter == s) null else s }, { Text(s.label) }) }
            }
        }
        when {
            query.length < 2 -> item { Muted("Type at least 2 characters", Modifier.padding(top = 24.dp)) }
            hits.isEmpty() -> item { Muted("No results for “$query”", Modifier.padding(top = 24.dp)) }
            else -> {
                item { Muted("Long-press a result for a quick peek", Modifier.padding(start = 4.dp)) }
                items(hits) { h ->
                    ResultRow(h.title, "${h.source.label} · ${h.kind}", h.source.tone(),
                        { onOpen(when (h.source) { Source.Drugs -> "drug"; Source.Glossary -> "glossary"; Source.Calculators -> if (h.title.startsWith("eGFR")) "egfr" else "calc:${h.title}"; else -> "reader" }) },
                        onLongClick = { onSheet(SheetPage.Peek(h)) })
                }
            }
        }
    }
}

// ───────── Library ─────────
@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val tones = listOf(x.green, x.blue, x.violet, x.amber)
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Library", "Books, First Aid and downloads", onBack) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigCard("First Aid", "Board review index", Icons.Rounded.LocalHospital, x.rose, Modifier.weight(1f)) { onOpen("pdf") }
                BigCard("Get books", "Download · offload", Icons.Rounded.Download, x.blue, Modifier.weight(1f)) { onSheet(SheetPage.Modules(back = false)) }
            }
        }
        item { SectionLabel("Books") }
        itemsIndexed(Content.books) { i, b ->
            val tone = tones[i % tones.size]
            MedCard(onClick = { onOpen("pdf") }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(46.dp, 60.dp).clip(RoundedCornerShape(10.dp)).background(tone.bg), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.AutoStories, null, tint = tone.fg)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(b.title, style = MaterialTheme.typography.titleMedium)
                        Muted(b.meta)
                        MedProgress(b.progress, Modifier.padding(top = 4.dp), tone.fg)
                    }
                }
            }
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
