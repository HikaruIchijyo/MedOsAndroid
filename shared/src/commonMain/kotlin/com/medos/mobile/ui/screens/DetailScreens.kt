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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.SheetPage
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import com.medos.mobile.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun lazyPad(bottomBar: Boolean = false) = listPadding(main = false, bottomBar = bottomBar)

// ───────── Q-Bank question ─────────
/** Question player over the verbatim MKSAP questions bundled in pilot.db. */
@Composable
fun QuestionScreen(pilot: PilotRepository, data: AppData, onBack: () -> Unit) {
    var sel by remember(data.activeQuizSubjectId) { mutableStateOf<Int?>(null) }   // selected answerId
    var submitted by remember(data.activeQuizSubjectId) { mutableStateOf(false) }
    var flagged by remember { mutableStateOf(false) }
    var secs by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); secs++ } }
    val x = Med.extras
    val tone = x.amber
    val subjectName = remember(data.activeQuizSubjectId) {
        pilot.quizSubjects().firstOrNull { it.id == data.activeQuizSubjectId }?.name
    }
    val questions = remember(data.activeQuizSubjectId) {
        data.activeQuizSubjectId?.let { pilot.quizQuestions(it) } ?: emptyList()
    }
    var idx by remember(questions) {
        mutableIntStateOf(
            data.activeQuizQuestionId?.let { id -> questions.indexOfFirst { it.id == id } }
                ?.takeIf { it >= 0 } ?: 0
        )
    }
    val q = questions.getOrNull(idx)
    val correct = q?.correctAnswerId
    val total = questions.size

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                ScreenHeader(
                    if (total == 0) "Question" else "Question ${idx + 1} of $total",
                    listOfNotNull("MKSAP 19", subjectName, q?.sourceId).joinToString(" · "), onBack,
                ) {
                    StatusBadge("${pad2(secs / 60)}:${pad2(secs % 60)}", tone.fg, tone.bg)
                    IconButton({ flagged = !flagged }) {
                        Icon(if (flagged) Icons.Rounded.Flag else Icons.Rounded.OutlinedFlag, "Flag question",
                            tint = if (flagged) x.rose.fg else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { MedProgress(if (total == 0) 0f else (idx + 1) / total.toFloat(), color = tone.fg) }
            if (q == null) {
                item {
                    MedCard {
                        Text("No question is available for this subject. Go back and choose another one.",
                            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                item { MedCard { Text(q.prompt, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) } }
                itemsIndexed(q.answers) { i, a ->
                    val state = when {
                        !submitted -> if (sel == a.answerId) 1 else 0
                        a.answerId == correct -> 2
                        sel == a.answerId -> 3
                        else -> 0
                    }
                    OptionCard(('A'.code + i).toChar().toString(), a.text, state, tone) { if (!submitted) sel = a.answerId }
                }
                if (submitted) {
                    item {
                        MedCard {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (sel == correct) "Correct" else "Incorrect",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (sel == correct) x.green.fg else x.rose.fg)
                                Muted(q.explanation)
                            }
                        }
                    }
                    if (q.refs.isNotEmpty()) item { SectionLabel("References") }
                    items(q.refs) { r ->
                        MedCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(r.title, style = MaterialTheme.typography.labelMedium)
                                if (!r.link.isNullOrBlank()) Muted(r.link)
                            }
                        }
                    }
                }
            }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            MedButton("Previous", { if (idx > 0) { idx--; sel = null; submitted = false } }, Modifier.weight(1f))
            if (!submitted) {
                MedButton("Submit answer", {
                    if (sel != null) {
                        submitted = true
                        data.log(LogLevel.Info, "Q-Bank", "Q${idx + 1} answered ${if (sel == correct) "correctly" else "incorrectly"}")
                    }
                }, Modifier.weight(2f), primary = true)
            } else {
                val last = idx >= total - 1
                MedButton(if (last) "Finish" else "Next question", {
                    if (last) onBack() else { idx++; sel = null; submitted = false }
                }, Modifier.weight(2f), primary = true)
            }
        }
    }
}

@Composable
private fun OptionCard(letter: String, text: String, state: Int, tone: Tone, onClick: () -> Unit) {
    // state: 0 idle, 1 selected, 2 correct, 3 wrong
    val cs = MaterialTheme.colorScheme
    val x = Med.extras
    val shape = MaterialTheme.shapes.large
    val accent = when (state) { 1 -> tone.fg; 2 -> x.green.fg; 3 -> x.rose.fg; else -> cs.outlineVariant }
    val on = state != 0
    val badge = RoundedCornerShape(9.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (on) accent.copy(alpha = 0.14f) else cs.surfaceContainerLow)
            .border(if (on) 1.5.dp else 1.dp, accent, shape).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).clip(badge).background(if (on) accent else Color.Transparent).border(1.dp, accent, badge), contentAlignment = Alignment.Center) {
            val onAccent = if (accent.luminance() > 0.5f) Color(0xFF0B1214) else Color.White
            Text(letter, style = MaterialTheme.typography.labelLarge, color = if (on) onAccent else cs.onSurfaceVariant)
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
    }
}

// ───────── Topic reader (dock, no nav bar) ─────────
/**
 * LazyColumn item index of a section's body in ReaderScreen: header (0), title (1),
 * document switcher (2), highlight field (3), then heading+body pairs. Section 0 has
 * no heading, so its body is item 4; each later section's body is 4 + 2*k.
 */
fun readerSectionItemIndex(k: Int): Int = 4 + 2 * k

private fun highlightFirst(text: String, term: String, enabled: Boolean, color: Color): AnnotatedString {
    if (!enabled || term.length < 2) return AnnotatedString(text)
    val at = text.indexOf(term, ignoreCase = true)
    if (at < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, at))
        withStyle(SpanStyle(background = color.copy(alpha = 0.35f))) { append(text.substring(at, at + term.length)) }
        append(text.substring(at + term.length))
    }
}

@Composable
fun ReaderScreen(data: AppData, settings: AppSettings, vm: AppViewModel, pilot: PilotRepository, onSheet: (SheetPage) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val reader = data.reader
    val amber = Med.extras.amber.fg
    val scale = settings.readerScale
    val family = when (settings.readerFont) { ReaderFont.Sans -> FontFamily.Default; ReaderFont.Serif -> FontFamily.Serif; ReaderFont.Mono -> FontFamily.Monospace }
    val body = (15f * scale).sp; val line = (24f * scale).sp
    val list = rememberLazyListState()
    // Article bodies come from the verbatim First Aid documents in pilot.db.
    val docs = remember(pilot) { pilot.allDocuments() }
    val doc = docs.firstOrNull { it.id == data.activeDocumentId } ?: docs.firstOrNull()
    val topic = doc?.let { ContentItem(it.title, Source.UpToDate, "Topic", it.sections.firstOrNull()?.body.orEmpty()) }
    val bookmarked = topic?.let { data.isBookmarked(it.title) } ?: false
    LaunchedEffect(reader.jumpTo) { reader.jumpTo?.let { list.animateScrollToItem(it); reader.jumpTo = null } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = list, contentPadding = lazyPad(!reader.focusMode), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ScreenHeader("Reader", doc?.subtitle ?: "Bundled documents", onBack) {
                    FilledTonalIconButton({ onSheet(SheetPage.OpenTabs) }, shape = RoundedCornerShape(13.dp)) { Text("${data.openTopics.size}", style = MaterialTheme.typography.labelLarge) }
                    IconButton({ onSheet(SheetPage.ReaderTools) }) { Icon(Icons.Rounded.MoreVert, "Reader tools") }
                }
            }
            if (doc == null) {
                item {
                    MedCard {
                        Text("No reader documents are bundled on this device. Reopen the app or reinstall it to load the content pack.",
                            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                item { Text(doc.title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, lineHeight = 31.sp), color = MaterialTheme.colorScheme.onSurface) }
                if (docs.size > 1) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(docs) { d -> FilterChip(d.id == doc.id, { data.activeDocumentId = d.id }, { Text(d.title) }) }
                        }
                    }
                } else item { Spacer(Modifier.height(0.dp)) }
                item { SearchField(reader.highlightTerm, { reader.highlightTerm = it }, "Highlight a word or phrase") }
                doc.sections.forEachIndexed { k, section ->
                    if (k > 0) item { Text(section.heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface) }
                    item {
                        Text(
                            highlightFirst(section.body, reader.highlightTerm, reader.highlighting, amber),
                            fontSize = body, lineHeight = line, fontFamily = family, color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        if (reader.focusMode) {
            FilledTonalIconButton({ reader.focusMode = false }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), shape = RoundedCornerShape(13.dp)) { Icon(Icons.Rounded.CloseFullscreen, "Exit focus mode") }
        } else BottomDock(Modifier.align(Alignment.BottomCenter)) {
            DockButton(Icons.Rounded.Remove) { vm.setScale(scale - 0.1f) }
            Text("${(scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DockButton(Icons.Rounded.Add) { vm.setScale(scale + 0.1f) }
            DockDivider()
            DockButton(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, active = bookmarked) { topic?.let { data.toggleBookmark(it) } }
            DockButton(Icons.Rounded.Highlight, active = reader.highlighting) { reader.highlighting = !reader.highlighting }
            DockButton(Icons.Rounded.Notes) { onOpen("notes") }
            DockDivider()
            DockButton(Icons.Rounded.Tune) { onSheet(SheetPage.ReaderTools) }
        }
    }
}

// ───────── PDF reader (dock + page scrubber, no nav bar) ─────────
@Composable
fun PdfScreen(onBack: () -> Unit) {
    var page by remember { mutableFloatStateOf(142f) }
    var night by remember { mutableStateOf(true) }
    val amber = Med.extras.amber.fg
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 160.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("First Aid 2024", "Page ${page.roundToInt()} of 712", onBack) { IconButton({}) { Icon(Icons.Rounded.Search, "Search in book") } } }
            item {
                // TODO(agent): replace with a real renderer (android.graphics.pdf.PdfRenderer or a PDF library) per page.
                MedCard {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Renal · Electrolyte disturbances", style = MaterialTheme.typography.titleMedium)
                        listOf(0.92f, 1f, 0.9f, 1f, 0.7f, 1f, 0.85f, 1f, 0.6f, 1f, 0.95f, 0.8f).forEachIndexed { i, w ->
                            Box(Modifier.fillMaxWidth(w).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (i == 3) amber.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant))
                        }
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MedCard(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Muted("1"); Slider(page, { page = it }, Modifier.weight(1f), valueRange = 1f..712f); Muted("712")
                }
            }
            BottomDock {
                DockButton(Icons.Rounded.GridView) { /* TODO thumbnails */ }
                DockButton(Icons.Rounded.Search) { /* TODO search */ }
                DockButton(Icons.Rounded.Highlight) { /* TODO highlight */ }
                DockButton(Icons.Rounded.BookmarkBorder) { /* TODO bookmark */ }
                DockDivider()
                DockButton(Icons.Rounded.DarkMode, active = night) { night = !night }
                DockButton(Icons.Rounded.MoreHoriz) {}
            }
        }
    }
}

// ───────── Clinical ─────────
/** Clinical topics are the verbatim bundled documents; tapping one opens that exact document. */
@Composable
fun ClinicalScreen(pilot: PilotRepository, data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)?) {
    var query by rememberSaveable { mutableStateOf("") }
    val docs = remember(pilot) { pilot.allDocuments() }
    val topics = remember(query, docs) {
        docs.filter { it.title.contains(query.trim(), true) || it.subtitle.contains(query.trim(), true) }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Clinical", "Bundled First Aid topics", onBack) }
        item { Muted("Source: First Aid 2026 · verbatim bundled documents", Modifier.padding(horizontal = 4.dp)) }
        item { SearchField(query, { query = it }, "Search clinical topics") }
        items(topics) { d ->
            ItemCard(Icons.Rounded.Folder, Med.extras.teal, d.title, d.subtitle, {
                data.activeDocumentId = d.id
                onOpen("reader")
            })
        }
        if (topics.isEmpty()) item { Muted("No topics match “${query.trim()}”.", Modifier.padding(16.dp)) }
    }
}

// ───────── Calculators ─────────
@Composable
fun CalculatorsScreen(onOpen: (String) -> Unit, onBack: (() -> Unit)?) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by remember { mutableStateOf<CalcCategory?>(null) }
    val x = Med.extras
    val list = remember(query, category) {
        SampleData.calculators.filter { (category == null || it.category == category) && (it.title.contains(query.trim(), true) || it.subtitle.contains(query.trim(), true)) }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Calculators", null, onBack) }
        item { SearchField(query, { query = it }, "Search calculators") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(category == null, { category = null }, { Text("All") }) }
                items(CalcCategory.entries) { c -> FilterChip(category == c, { category = if (category == c) null else c }, { Text(c.label) }) }
            }
        }
        if (category == null && query.isBlank()) item { CalcCard("DOSING", x.violet, Icons.Rounded.Vaccines, "Dose calculator", "Weight, renal function and indication") { onOpen("dose") } }
        items(list) { c ->
            val icon = when (c.category) { CalcCategory.BodyMetrics -> Icons.Rounded.Accessibility; CalcCategory.Renal -> Icons.Rounded.WaterDrop; CalcCategory.AcidBase -> Icons.Rounded.Science }
            CalcCard(c.category.label.uppercase(), c.category.tone(), icon, c.title, c.subtitle) { onOpen(if (c.title.startsWith("eGFR")) "egfr" else "calc:${c.title}") }
        }
    }
}

@Composable
private fun CalcCard(kind: String, tone: Tone, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    MedCard(onClick = onClick) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconChip(icon, tone, size = 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kind, style = MaterialTheme.typography.labelSmall, color = tone.fg)
                Text(title, style = MaterialTheme.typography.titleMedium); Muted(sub)
            }
        }
    }
}

@Composable
fun EgfrScreen(data: AppData, onSheet: (SheetPage) -> Unit, onBack: () -> Unit) {
    val calc = data.calc
    val clipboard = LocalClipboardManager.current
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("eGFR (CKD-EPI)", "CKD-EPI 2021 · serum creatinine", onBack) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(calc.age, { calc.age = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("Age (years)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(calc.creat, { calc.creat = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.weight(1f), label = { Text(if (calc.si) "Creatinine (µmol/L)" else "Creatinine (mg/dL)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            }
            item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(calc.female, { calc.female = true }, { Text("Female") }); FilterChip(!calc.female, { calc.female = false }, { Text("Male") }) } }
            item {
                MedCard(onClick = { onSheet(SheetPage.CalcResult) }) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Muted("Result · tap for details")
                        val v = calc.egfr
                        if (v == null) Text("Enter age and creatinine", style = MaterialTheme.typography.bodyLarge)
                        else {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${v.roundToInt()}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 44.sp, lineHeight = 48.sp))
                                Muted("mL/min/1.73 m²", Modifier.padding(bottom = 6.dp))
                            }
                            StatusBadge(calc.stage(v), Med.extras.green.fg, Med.extras.green.bg)
                        }
                    }
                }
            }
        }
        BottomDock(Modifier.align(Alignment.BottomCenter)) {
            DockButton(Icons.Rounded.RestartAlt, "Reset") { calc.reset() }
            DockButton(Icons.Rounded.ContentCopy, "Copy") { calc.resultText()?.let { clipboard.setText(AnnotatedString(it)) } }
            DockButton(Icons.Rounded.Insights, "Result", active = true) { onSheet(SheetPage.CalcResult) }
            DockDivider()
            DockButton(Icons.Rounded.SwapHoriz) { calc.toggleUnits() }
        }
    }
}

// ───────── Drugs ─────────
@Composable
fun DrugsScreen(pilot: PilotRepository, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val drugs = remember(pilot) { pilot.realDrugs() }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Drugs", "Monographs, dosing and interactions", onBack) }
        item { SearchField(q, { q = it }, "Search drugs") }
        items(drugs.filter { it.name.contains(q.trim(), true) }) { drug -> ItemCard(Icons.Rounded.Medication, Med.extras.violet, drug.name, drug.drugClass, { onOpen("drug") }) }
    }
}

@Composable
fun DrugScreen(pilot: PilotRepository, onBack: () -> Unit, onOpenDose: () -> Unit, onSheet: (SheetPage) -> Unit) {
    val tabs = listOf("Dosing", "Interactions", "Renal")
    var tab by remember { mutableStateOf(tabs[0]) }
    val x = Med.extras
    val drugs = remember { pilot.realDrugs() }
    var drug by remember(drugs) { mutableStateOf(drugs.firstOrNull()) }
    var population by remember { mutableStateOf(DosePopulation.Adult) }
    val rules = remember(drug, population) { drug?.let { rulesForPopulation(it, population) } ?: emptyList() }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader(drug?.name ?: "Drug", drug?.drugClass ?: "", onBack) }
        if (drugs.isEmpty()) {
            item {
                MedCard {
                    Text("No drug data is available on this device. Reopen the app or reinstall it to load the drug pack.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            item { SectionLabel("Drug") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drugs) { d -> FilterChip(d == drug, { drug = d }, { Text(d.name) }) } } }
            item { SectionLabel("Population / dose basis") }
            item { Segmented(DosePopulation.entries, population, { it.label }, { population = it }) }
            item { Segmented(tabs, tab, { it }, { tab = it }) }
            item { ColorRow("Quick dose", "Weight-based, in a sheet", Icons.Rounded.Vaccines, x.violet) { onSheet(SheetPage.DoseSheet) } }
            item { ColorRow("Open dose calculator", "Weight and renal based", Icons.Rounded.Calculate, x.teal, onOpenDose) }
            when (tab) {
                "Dosing" -> items(rules) { r ->
                    val basis = when {
                        r.perKgLowMg != null -> "${r.perKgLowMg}${r.perKgHighMg?.takeIf { it > r.perKgLowMg }?.let { "–$it" } ?: ""} mg/kg · ${r.doseBasis ?: "basis not stated"}"
                        r.fixedMg != null -> "fixed ${formatMg(r.fixedMg)}"
                        else -> "dose from source"
                    }
                    val intv = r.intervalHours()
                    ItemCard(null, x.violet, r.indication,
                        listOfNotNull(basis, intv?.let { "every $it h" }, "source: ${r.sourceName ?: "unknown"}", r.reviewStatus).joinToString(" · "))
                }
                "Interactions" -> items(drug?.interactions ?: emptyList()) { t -> ItemCard(Icons.Rounded.WarningAmber, x.amber, t) }
                else -> items(drug?.renal ?: emptyList()) { t ->
                    ItemCard(Icons.Rounded.MonitorHeart, x.blue, t.text,
                        listOfNotNull(t.crclMin?.let { "CrCl ≥ $it" }, t.crclMax?.let { "CrCl ≤ $it" }, t.factor?.let { "×$it dose" })
                            .joinToString(" ").ifBlank { "Renal adjustment from source" })
                }
            }
        }
    }
}

@Composable
fun ColorRow(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Row(
        Modifier.fillMaxWidth().clip(shape).background(tone.fg.copy(alpha = 0.16f)).border(1.dp, tone.fg.copy(alpha = 0.4f), shape).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconChip(icon, tone, size = 40.dp)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Muted(sub) }
    }
}

// ───────── ACLS live code ─────────
@Composable
fun AclsScreen(onBack: () -> Unit) {
    val x = Med.extras
    var sec by remember { mutableIntStateOf(0) }
    var epiAt by remember { mutableStateOf<Int?>(null) }
    var shocks by remember { mutableIntStateOf(0) }
    var shockable by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(1000); sec++ } }
    val left = 120 - sec % 120
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("ACLS", "Live code mode", onBack) { StatusBadge("Live", x.rose.fg, x.rose.bg) } }
            item {
                MedCard {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Muted("Code time")
                        Text("${pad2(sec / 60)}:${pad2(sec % 60)}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 52.sp, lineHeight = 56.sp), fontFamily = FontFamily.Monospace)
                        Muted("Cycle ${sec / 120 + 1} · rhythm check in ${left / 60}:${pad2(left % 60)}")
                        MedProgress(1f - left / 120f, color = x.rose.fg)
                    }
                }
            }
            item { SectionLabel("Rhythm") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MedButton("Shockable · VF / pVT", { shockable = true }, Modifier.weight(1f), primary = shockable == true)
                    MedButton("Non-shockable", { shockable = false }, Modifier.weight(1f), primary = shockable == false)
                }
            }
            item { SectionLabel("Next") }
            item { ItemCard(Icons.Rounded.Bolt, x.amber, "Shock 200 J (biphasic)", "Then resume CPR immediately") }
            item { ItemCard(Icons.Rounded.Vaccines, x.rose, "Epinephrine 1 mg IV", epiAt?.let { "Every 3-5 min · last given ${sec - it}s ago" } ?: "Every 3-5 min") }
            item { ItemCard(Icons.Rounded.Medication, x.violet, "Amiodarone 300 mg", "After the 3rd shock") }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            MedButton("Epi given", { epiAt = sec }, Modifier.weight(1f), icon = Icons.Rounded.Vaccines)
            MedButton("Shock · $shocks", { shocks++ }, Modifier.weight(1f), icon = Icons.Rounded.Bolt)
            MedButton("End", onBack, Modifier.weight(0.7f))
        }
    }
}

// ───────── Diseases / Glossary ─────────
/** Topics are the verbatim bundled documents — no hand-written condition list. */
@Composable
fun DiseasesScreen(pilot: PilotRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val docs = remember(pilot) { pilot.allDocuments() }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Diseases", "Bundled First Aid topics", onBack) }
        item { SearchField(q, { q = it }, "Search topics") }
        items(docs.filter { it.title.contains(q.trim(), true) }) { d ->
            ItemCard(Icons.Rounded.MonitorHeart, Med.extras.blue, d.title, d.subtitle, {
                data.activeDocumentId = d.id
                onOpen("reader")
            })
        }
        if (docs.isEmpty()) item { Muted("No topics are bundled on this device.", Modifier.padding(16.dp)) }
    }
}

@Composable
fun GlossaryScreen(pilot: PilotRepository, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    // Phase 2 pilot: this screen is backed by the real SQLite file via PilotRepository.
    val entries = remember(q, pilot) { pilot.searchGlossary(q) }
    val groups = entries.groupBy { it.term.firstOrNull()?.uppercaseChar() ?: '#' }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Glossary", "Abbreviations and definitions · ${pilot.glossaryCount()} terms", onBack) }
        item { SearchField(q, { q = it }, "Search terms") }
        if (entries.isEmpty()) item { Muted("No terms match “${q.trim()}”.", Modifier.padding(16.dp)) }
        groups.forEach { (letter, group) ->
            item { SectionLabel(letter.toString()) }
            item {
                MedCard {
                    group.forEachIndexed { i, entry ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(entry.term, Modifier.width(64.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(entry.definition, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (i < group.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}
