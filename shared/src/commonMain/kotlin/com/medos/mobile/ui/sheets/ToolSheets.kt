package com.medos.mobile.ui.sheets

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.listMedOsBackups
import com.medos.mobile.readMedOsBackup
import com.medos.mobile.rememberFilePicker
import com.medos.mobile.rememberShareAction
import com.medos.mobile.saveMedOsFile
import com.medos.mobile.ui.LocalDataRestored
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.LocalUserDataStore
import com.medos.mobile.ui.rememberLiveDosing
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.components.inlineHtml
import com.medos.mobile.ui.screens.readerSectionItemIndex
import com.medos.mobile.ui.screens.tone
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ───────────────────────── Open tabs ─────────────────────────
/**
 * The real tab switcher: one card per open tab, with the content it actually holds.
 *
 * Each card shows the source line, the title, and the first lines of what is inside (a topic's
 * opening text, a drug's class and first dosing rule, a calculator's basis, a question block's
 * subject). The current tab is outlined in its section's colour.
 */
@Composable
fun OpenTabsSheet(
    tabs: List<OpenTab>, activeId: String?,
    onSelect: (OpenTab) -> Unit, onClose: (OpenTab) -> Unit, onCloseAll: () -> Unit, onNew: () -> Unit,
    onCloseOthers: () -> Unit, onCloseSheet: () -> Unit,
) {
    SheetColumn {
        SheetHeader("Open tabs", if (tabs.isEmpty()) "Nothing open yet" else "${tabs.size} open") {
            OutlinedButton(onCloseAll, enabled = tabs.isNotEmpty(), shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Text("Close all") }
            IconButton(onCloseSheet) { Icon(Icons.Rounded.Close, "Close") }
        }
        if (tabs.isEmpty()) {
            MedCard {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No open tabs", style = MaterialTheme.typography.titleMedium)
                    Muted("Topics, drugs, calculators and question blocks open here as tabs, so you can jump back to one without losing your place.")
                }
            }
        }
        val cells: List<OpenTab?> = tabs + null
        cells.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { t ->
                    if (t == null) NewTabCard(Modifier.weight(1f), onNew)
                    else TabCard(t, t.id == activeId, Modifier.weight(1f), { onSelect(t) }, { onClose(t) })
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (tabs.size > 1 && activeId != null) {
            OutlinedButton(onCloseOthers, Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) {
                Text("Close other tabs")
            }
        }
        Muted("Tabs stay open across restarts. Switching to an open tab starts it fresh; Back walks the pages you visited inside it. Closing one never deletes content or progress.")
    }
}

@Composable
private fun TabCard(t: OpenTab, active: Boolean, modifier: Modifier, onClick: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tone = tabTone(t.kind)
    val shape = MaterialTheme.shapes.large
    Column(
        modifier.heightIn(min = 148.dp).clip(shape)
            .background(if (active) tone.bg.copy(alpha = 0.5f) else cs.surfaceContainerLow)
            .border(if (active) 2.dp else 1.dp, if (active) tone.fg else cs.outlineVariant, shape)
            .clickable(onClick = onClick).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TabGlyph(t)
            Text(
                t.subtitle.uppercase(), Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall, color = tone.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClose, Modifier.size(26.dp)) {
                Icon(Icons.Rounded.Close, "Close ${t.title}", Modifier.size(15.dp), tint = cs.onSurfaceVariant)
            }
        }
        Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            t.preview.ifBlank { t.subtitle },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
        if (active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(tone.fg))
                Text("Current tab", style = MaterialTheme.typography.labelSmall, color = tone.fg)
            }
        }
    }
}

@Composable
private fun NewTabCard(modifier: Modifier, onClick: () -> Unit) {
    val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Column(
        modifier.height(138.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onClick).drawBehind {
            drawRoundRect(line, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Add, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("New tab", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────── Quick peek ─────────────────────────
@Composable
fun QuickPeekSheet(item: ContentItem, related: List<ContentItem>, preview: String = "", onOpen: () -> Unit, onOpenNewTab: () -> Unit, onOpenRelated: (ContentItem) -> Unit, onSave: () -> Unit, saved: Boolean, onClose: () -> Unit) {
    val share = rememberShareAction()
    val tone = item.source.tone()
    val cs = MaterialTheme.colorScheme
    // Prefer the real source text loaded from the route; fall back to the hit's own summary.
    val body = cleanPreview(preview).ifBlank { cleanPreview(item.summary) }.ifBlank { "No preview available" }
    SheetColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconChip(item.source.icon(), tone, size = 52.dp)
            Column(Modifier.weight(1f)) {
                Text(inlineHtml(item.title), style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 30.sp))
                Text("${item.source.label} · ${item.kind}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
        }
        MedCard { Text(body, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
        if (item.facts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item.facts.forEach { f ->
                Text(
                    f, Modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MedButton("Open", onOpen, Modifier.weight(1f), primary = true, icon = Icons.Rounded.MenuBook)
            MedButton(if (saved) "Saved" else "Save", onSave, Modifier.weight(1f), icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder)
            MedButton("", { share("${item.title} · ${item.source.label}") }, Modifier.weight(1f), icon = Icons.Rounded.Share)
        }
        MedButton("Open in a new tab", onOpenNewTab, Modifier.fillMaxWidth(), icon = Icons.Rounded.OpenInNew)
        if (related.isNotEmpty()) Section("Related") {
            related.forEach { r -> ItemCard(r.source.icon(), r.source.tone(), r.title, r.source.label, { onOpenRelated(r) }) }
        }
    }
}

fun Source.icon() = when (this) {
    Source.UpToDate -> Icons.Rounded.Description; Source.Drugs -> Icons.Rounded.Medication
    Source.Calculators -> Icons.Rounded.Calculate; Source.QBank -> Icons.Rounded.Quiz
    Source.Glossary -> Icons.Rounded.Translate; Source.Library -> Icons.Rounded.MenuBook
}

// ───────────────────────── Calc result ─────────────────────────
@Composable
fun CalcResultSheet(calc: CalcState, history: List<CalcHistory>, onNote: () -> Unit, onClear: () -> Unit, onClose: () -> Unit) {
    val x = Med.extras
    val clipboard = LocalClipboardManager.current
    val share = rememberShareAction()
    val v = calc.egfr
    SheetColumn {
        SheetHeader("Result", "eGFR (CKD-EPI 2021)") { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        MedCard {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (v == null) Text(
                    if (calc.female == null) "Enter age, creatinine and choose sex" else "Enter age and creatinine",
                    style = MaterialTheme.typography.bodyLarge,
                )
                else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${v.roundToInt()}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 56.sp, lineHeight = 60.sp))
                        Muted("mL/min/1.73 m²", Modifier.padding(bottom = 10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusBadge("Stage ${calc.stageCode(v)}", x.green.fg, x.green.bg)
                        Muted(calc.stageLabel(v))
                    }
                }
            }
        }
        if (v != null) MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("What it means", style = MaterialTheme.typography.titleMedium)
                Muted(calc.meaning(v))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MedButton("Copy", { calc.resultText()?.let { clipboard.setText(AnnotatedString(it)) } }, Modifier.weight(1f), primary = true, icon = Icons.Rounded.ContentCopy)
            MedButton("Note", onNote, Modifier.weight(1f), icon = Icons.Rounded.StickyNote2)
            MedButton("", { calc.resultText()?.let(share) }, Modifier.weight(1f), icon = Icons.Rounded.Share)
        }
        Section("History") {
            if (history.isEmpty()) {
                Muted("Nothing saved yet. “Note” stores the current result here, with the inputs it came from.")
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Muted("${history.size} saved", Modifier.weight(1f))
                    TextButton(onClear) { Text("Clear") }
                }
                history.take(6).forEach { h -> ItemCard(null, x.teal, "${h.value} · ${h.stage}", "${h.whenText} · ${h.meta}") }
                if (history.size > 6) Muted("Showing the 6 most recent of ${history.size}.")
            }
        }
    }
}

// ───────────────────────── Drug dose ─────────────────────────
/** Compact quick-dose sheet over the same real data as the full dose screen. */
@Composable
fun DoseSheet(repo: MedRepository, onOpenMonograph: () -> Unit, onClose: () -> Unit) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val drugs = rd.drugs
    // Cached drugs have no rules. Show a refresh state instead of empty rules as a final answer.
    val live = rememberLiveDosing(rd)
    var drug by remember(live, drugs) { mutableStateOf(if (live) drugs.firstOrNull() else null) }
    var population by remember { mutableStateOf(DosePopulation.Adult) }
    val rules = remember(live, drug, population) {
        if (live) drug?.let { rulesForPopulation(it, population) } ?: emptyList() else emptyList()
    }
    var rule by remember(live, drug, population) { mutableStateOf(rules.firstOrNull()) }
    var weight by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val result = remember(live, drug, rule, weight) {
        if (!live) return@remember null
        val d = drug ?: return@remember null
        val r = rule ?: return@remember null
        RealDoseEngine.compute(d, r, weight.toDoubleOrNull(), null)
    }
    val confirmed = rule?.let { it.rxReady && it.reviewStatus.equals("reviewed", ignoreCase = true) } ?: false
    SheetColumn {
        SheetHeader("Dose calculator", drug?.name ?: if (live) "No drug data" else "Loading…") { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        if (!live) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Muted("Refreshing dosing data…")
            }
        } else if (drugs.isEmpty()) {
            Muted("No drug data is available on this device. Reopen the app to load the drug pack.")
        } else {
            SectionLabel("Drug")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                drugs.forEach { d -> FilterChip(d == drug, { drug = d }, { Text(d.name) }) }
            }
            SectionLabel("Population / dose basis")
            Segmented(DosePopulation.entries, population, { it.label }, { population = it })
            SectionLabel("Indication / rule")
            if (rules.isEmpty()) {
                Muted("This drug has no ${population.label.lowercase()} dosing rule in the pack. Choose another population or drug.")
            } else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rules.forEach { r -> FilterChip(r === rule, { rule = r }, { Text(r.indication) }) }
            }
            SectionLabel("Weight")
            OutlinedTextField(
                weight, { weight = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.fillMaxWidth(), singleLine = true,
                suffix = { Text("kg") }, shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            MedCard {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Muted("Recommended dose")
                    if (result == null) Text(
                        if (rule == null) "No dosing rule to calculate from" else "Enter a weight to calculate",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    else {
                        Text(result.doseLabel, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp, lineHeight = 38.sp))
                        Muted(result.intervalHours?.let { "every $it h" } ?: "interval from source")
                        Muted(result.basis)
                        Muted(result.dailyLabel)
                        result.warnings.forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = x.amber.fg) }
                        Spacer(Modifier.height(4.dp))
                        if (confirmed) StatusBadge("Reviewed · rx-ready", x.green.fg, x.green.bg)
                        else StatusBadge("UNCONFIRMED — parsed dose, verify before use", x.amber.fg, x.amber.bg)
                    }
                }
            }
            rule?.let { r -> Muted("Source: ${drug?.source} · ${r.sourceName ?: "unknown"} · ${r.reviewStatus}") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MedButton("Monograph", onOpenMonograph, Modifier.weight(1f), tonal = true, icon = Icons.Rounded.MenuBook)
                MedButton("Copy dose", {
                    result?.let {
                        clipboard.setText(AnnotatedString(
                            "${drug?.name}: ${it.doseLabel}" +
                                (it.intervalHours?.let { h -> " every $h h" } ?: "") +
                                " (${it.basis})\n${it.dailyLabel}" +
                                (it.note?.let { n -> "\nRenal: $n" } ?: "") +
                                it.warnings.joinToString("") { w -> "\n$w" } +
                                // Only say a dose is unconfirmed when it really is.
                                if (confirmed) "\nReviewed · rx-ready" else "\nUNCONFIRMED — verify before use",
                        ))
                    }
                }, Modifier.weight(1.4f), primary = true, icon = Icons.Rounded.ContentCopy, enabled = result != null)
            }
        }
    }
}

// ───────────────────────── Reader: switch topic ─────────────────────────
/**
 * Every topic on the device, searchable, so the reader never traps you in one document.
 *
 * The reader used to show a chip row only when a handful of documents were imported; with the real
 * packs there are thousands, so switching lives here instead. It is a lazy list: only the rows on
 * screen are composed.
 */
@Composable
fun ReaderDocsSheet(docs: List<ReaderDocument>, activeId: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val needle = query.trim()
    val shown = remember(docs, needle) {
        if (needle.isEmpty()) docs
        else docs.filter { it.title.contains(needle, true) || it.subtitle.contains(needle, true) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        SheetHeader("Switch topic", if (docs.isEmpty()) "No topics imported" else "${docs.size} topics on this device") {
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
        }
        SearchField(query, { query = it }, "Search topics", modifier = Modifier.fillMaxWidth())
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(shown, key = { it.id }) { d ->
                val open = d.id == activeId
                ItemCard(Icons.Rounded.Description, Med.extras.green, d.title, d.subtitle.ifBlank { "Topic" }, onClick = { onPick(d.id) }) {
                    if (open) StatusBadge("Reading", Med.extras.green.fg, Med.extras.green.bg)
                    else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
                }
            }
            if (shown.isEmpty() && docs.isNotEmpty()) item { Muted("No topic matches “$needle”.") }
            if (docs.isEmpty()) item { Muted("Import a content pack in Settings › Modules to read topics here.") }
        }
    }
}

// ───────────────────────── Reader tools ─────────────────────────
/**
 * Outline and settings for the active reader. Normal topics get their section outline and font
 * controls; PDF/EPUB pass their own [outline] (pages/chapters), [showText] and size mapping so the
 * same sheet — outline, text size, font, focus mode, theme — works for every reader.
 */
@Composable
fun ReaderToolsSheet(
    doc: ReaderDocument?,
    reader: ReaderState,
    settings: AppSettings,
    vm: AppViewModel,
    onClose: () -> Unit,
    title: String? = null,
    outline: List<String>? = null,
    outlineTitle: String = "Outline",
    emptyOutline: String = "This document has no sections.",
    outlineSelected: Int = reader.section,
    onOutline: ((Int) -> Unit)? = null,
    showText: Boolean = true,
    showFont: Boolean = showText,
    sizeTitle: String = "Text",
    sizeValue: Float = settings.readerScale,
    onSize: (Float) -> Unit = { vm.setScale(it) },
    sizeRange: ClosedFloatingPointRange<Float> = 0.8f..1.4f,
    sizeSteps: Int = 5,
) {
    val x = Med.extras
    val sections = doc?.sections.orEmpty()
    val entries = outline ?: sections.mapIndexed { i, s -> "${i + 1}. ${s.heading.ifBlank { "Section ${i + 1}" }}" }
    val clipboard = LocalClipboardManager.current
    val share = rememberShareAction()
    // The whole topic as plain text, the same order the reader shows it in. Built once per document:
    // a big topic is megabytes, and the sheet recomposes while the text slider moves.
    val text = remember(doc) {
        doc?.let { d ->
            buildString {
                append(d.title)
                if (d.subtitle.isNotBlank()) append("\n").append(d.subtitle)
                d.sections.forEach { s ->
                    append("\n\n")
                    if (s.heading.isNotBlank()) append(s.heading).append("\n")
                    append(s.body)
                }
            }
        }
    }
    SheetColumn {
        SheetHeader("Reader tools", doc?.title ?: title ?: "Reader") { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        SectionLabel(outlineTitle)
        if (entries.isEmpty()) {
            Muted(emptyOutline)
        } else MedCard {
            entries.forEachIndexed { i, name ->
                val on = i == outlineSelected
                Text(
                    name, Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable {
                            if (onOutline != null) onOutline(i)
                            else { reader.section = i; reader.jumpTo = readerSectionItemIndex(i) }
                            onClose()
                        }.padding(horizontal = 16.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                if (i < entries.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        // Every reader needs a size control: text readers scale the font, the PDF scales the page.
        run {
            SectionLabel(sizeTitle)
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("A−", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Slider(sizeValue, onSize, Modifier.weight(1f), valueRange = sizeRange, steps = sizeSteps)
                        Text("A+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (showFont) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReaderFont.entries.forEach { f -> FilterChip(settings.readerFont == f, { vm.setFont(f) }, { Text(f.label) }) }
                        }
                    }
                }
            }
        }
        SectionLabel("Display")
        SwitchCard(Icons.Rounded.Visibility, x.blue, "Focus mode", "Hide the bars while reading", reader.focusMode, { reader.focusMode = it })
        // Show the mode you are actually in (sun in Light, moon in Dark/AMOLED) instead of one
        // fixed moon that looks the same on and off, so the current theme is obvious at a glance.
        val darkMode = when (settings.themeMode) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            else -> true
        }
        ItemCard(if (darkMode) Icons.Rounded.DarkMode else Icons.Rounded.LightMode, x.amber, "Theme", settings.themeMode.label, { vm.cycleTheme() }) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
        if (text != null) {
            SectionLabel("Document")
            ItemCard(Icons.Rounded.ContentCopy, x.blue, "Copy the text", "${sections.size} sections, plain text", onClick = {
                clipboard.setText(AnnotatedString(text))
                onClose()
            })
            ItemCard(Icons.Rounded.Share, x.green, "Share topic", "Title and full text", onClick = { share(text) })
        }
    }
}

// ───────────────────────── Backup & restore ─────────────────────────
/**
 * Export/import of the local user-data database. The document contains only state the user made
 * (progress, reading positions, tabs, bookmarks, notes, recents, settings) — never medical content.
 * A restore replaces the stored values and asks the shell to rebuild its in-memory holders, so the
 * imported state takes effect immediately without an app restart.
 */
@Composable
fun UserDataSheet(data: AppData, onBack: () -> Unit, onClose: () -> Unit) {
    val store = LocalUserDataStore.current
    val dataRestored = LocalDataRestored.current
    val share = rememberShareAction()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    var exported by remember { mutableStateOf<String?>(null) }
    var backups by remember { mutableStateOf(listMedOsBackups()) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<UserDataBackup?>(null) }
    var confirmResetProgress by remember { mutableStateOf(false) }
    val pickProgress = rememberFilePicker { path ->
        scope.launch {
            val text = withContext(Dispatchers.IO) { readMedOsBackup(path) }
            if (!text.isNullOrBlank() && data.quizProgress.importText(text)) {
                note = "Study progress imported from ${path.substringAfterLast('/')}"
                error = null
                data.log(LogLevel.Info, "Progress", "Imported Q-Bank progress from a file")
            } else {
                error = "That file is not a MedOS study-progress export."
                note = null
            }
        }
    }

    fun buildExport(): String {
        val text = UserDataBackup.encode(store?.snapshot().orEmpty())
        exported = text
        return text
    }

    fun backupStamp(millis: Long): String {
        val d = kotlinx.datetime.Instant.fromEpochMilliseconds(millis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
        val p = { n: Int -> n.toString().padStart(2, '0') }
        return "${d.year}-${p(d.monthNumber)}-${p(d.dayOfMonth)} ${p(d.hour)}:${p(d.minute)}"
    }

    fun openBackup(file: com.medos.mobile.BackupFile) {
        val text = readMedOsBackup(file.path)
        val parsed = text?.let { UserDataBackup.decode(it) }
        if (parsed == null || parsed.entries.isEmpty()) {
            error = "That backup is unreadable or is not a MedOS backup."
            note = null
        } else {
            pending = parsed
            error = null
            note = null
        }
    }

    SheetColumn {
        SheetHeader("Backup & restore", "Your data stays on this device", onBack) {
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
        }
        Text(
            "Q-Bank answers, reading positions, open tabs, bookmarks, notes, recent items and settings live in a local database. A backup is a real file in the MedOs folder — never medical content.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
        )
        Section("Save a backup") {
            if (store == null) {
                MedCard { Text("A local data store is not available here.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
            } else {
                MedButton("Save to MedOs folder", {
                    val text = buildExport()
                    scope.launch {
                        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                        val p = { n: Int -> n.toString().padStart(2, '0') }
                        val stamp = "${now.year}${p(now.monthNumber)}${p(now.dayOfMonth)}-${p(now.hour)}${p(now.minute)}"
                        val path = withContext(Dispatchers.IO) { saveMedOsFile("MedOS-backup-$stamp.json", text) }
                        if (path != null) {
                            backups = withContext(Dispatchers.IO) { listMedOsBackups() }
                            note = "Saved to $path"
                            error = null
                        } else {
                            error = "Could not write to the MedOs folder. Grant storage access and try again."
                        }
                    }
                }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Rounded.Backup)
                MedButton("Share backup file", { share(exported ?: buildExport()) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Share)
                exported?.let {
                    val count = UserDataBackup.decode(it)?.entries?.size ?: 0
                    Text("$count entries · ${it.length / 1024} KB ready", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        Section("Study progress") {
            Muted("Answers, due-card schedules and streaks can be saved on their own, without the rest of your settings and bookmarks.")
            MedButton("Save progress to MedOs folder", {
                val text = data.quizProgress.exportText()
                scope.launch {
                    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                    val p = { n: Int -> n.toString().padStart(2, '0') }
                    val stamp = "${now.year}${p(now.monthNumber)}${p(now.dayOfMonth)}-${p(now.hour)}${p(now.minute)}"
                    val path = withContext(Dispatchers.IO) { saveMedOsFile("MedOS-progress-$stamp.txt", text) }
                    if (path != null) { note = "Saved to $path"; error = null }
                    else error = "Could not write to the MedOs folder. Grant storage access and try again."
                }
            }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Save)
            MedButton("Import progress from a file", pickProgress, Modifier.fillMaxWidth(), icon = Icons.Rounded.Restore)
            MedButton("Reset study progress", { confirmResetProgress = true }, Modifier.fillMaxWidth(), icon = Icons.Rounded.DeleteOutline)
        }
        Section("Restore from MedOs folder") {
            if (backups.isEmpty()) {
                MedCard {
                    Muted("No backups found yet. Save one above, or copy a MedOS-backup-*.json file into the MedOs folder.")
                }
            } else {
                backups.forEach { file ->
                    val count = readMedOsBackup(file.path)?.let { UserDataBackup.decode(it)?.entries?.size }
                    MedCard(onClick = { openBackup(file) }, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.Description, null, tint = Med.extras.teal.fg)
                            Column(Modifier.weight(1f)) {
                                Text(backupStamp(file.modified), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                Muted("${file.name} · ${file.size / 1024} KB" + if (count != null) " · $count entries" else "")
                            }
                            Icon(Icons.Rounded.Restore, "Restore", tint = cs.primary)
                        }
                    }
                }
            }
            TextButton({ backups = listMedOsBackups() }) { Text("Refresh list") }
        }
        error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
        note?.let { Text(it, color = cs.primary, style = MaterialTheme.typography.bodyMedium) }
    }

    if (confirmResetProgress) {
        AlertDialog(
            onDismissRequest = { confirmResetProgress = false },
            title = { Text("Reset study progress?") },
            text = { Text("Deletes every recorded answer, due-card schedule and streak. Your packs, bookmarks, notes and settings are untouched. This cannot be undone.") },
            confirmButton = {
                TextButton({
                    data.quizProgress.reset()
                    confirmResetProgress = false
                    note = "Study progress reset"
                    error = null
                    data.log(LogLevel.Warn, "Progress", "Study progress reset")
                }) { Text("Reset") }
            },
            dismissButton = { TextButton({ confirmResetProgress = false }) { Text("Cancel") } },
        )
    }

    pending?.let { backup ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Replace your data?") },
            text = {
                Text(
                    "This overwrites the data on this device with ${backup.entries.size} entries from the backup. " +
                        "Q-Bank progress, bookmarks, notes, tabs and settings will be replaced. This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton({
                    store?.restore(backup.entries)
                    pending = null
                    dataRestored()
                    onClose()
                }) { Text("Replace") }
            },
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } },
        )
    }
}
