package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.rememberShareAction
import com.medos.mobile.rememberShareFileAction
import com.medos.mobile.saveMedOsFile
import com.medos.mobile.ui.LocalOpenNewTab
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.LogCard
import com.medos.mobile.ui.sheets.icon
import com.medos.mobile.ui.sheets.tone
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, title: String, message: String) {
    MedCard {
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconChip(icon, tone, size = 52.dp)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Muted(message)
        }
    }
}

// ───────────────────────── Logs ─────────────────────────
@Composable
fun LogsScreen(data: AppData, onBack: () -> Unit) {
    val logs = data.displayLogs()
    val timeline = data.displayPhaseTimeline()
    var filter by remember { mutableStateOf<LogLevel?>(null) }
    var q by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val shareFile = rememberShareFileAction()
    val scope = rememberCoroutineScope()
    val x = Med.extras
    val shown = logs.filter { (filter == null || it.level == filter) && (q.isBlank() || it.message.contains(q.trim(), true) || it.tag.contains(q.trim(), true)) }
    // Logs read oldest → newest downwards, so open at the bottom (the latest event) and follow new
    // lines even after the cap is reached. A reader who scrolled up keeps their place.
    val listState = rememberLazyListState()
    FollowLatestLogs(listState, shown.size, shown.lastOrNull())
    // Save to the shared MedOs folder first; sharing the real file keeps a long log complete and
    // avoids truncating it into a text intent extra. Nothing is removed from the screen by saving.
    val exportLogs: (Boolean) -> Unit = { share ->
        scope.launch {
            val name = data.logsFileName()
            val path = withContext(Dispatchers.IO) { saveMedOsFile(name, data.logsFileText()) }
            if (path == null) {
                status = "Could not save logs"
                data.log(LogLevel.Warn, "Logs", "Save failed · storage refused the file")
            } else {
                val delivered = !share || shareFile(path)
                status = if (share && delivered) "Saved and shared $name"
                    else if (share) "Saved to MedOs/$name · no app accepted the share"
                    else "Saved to MedOs/$name"
                data.log(LogLevel.Info, "Logs", if (share && delivered) "Shared logs file" else "Saved logs file")
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = listState, contentPadding = listPadding(main = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            ScreenHeader("Logs", "${logs.size} events", onBack) {
                IconButton({ clipboard.setText(AnnotatedString(data.logsAsText())); data.log(LogLevel.Info, "Logs", "Copied ${logs.size} events") }, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.ContentCopy, "Copy logs") }
                IconButton({ exportLogs(false) }, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.Save, "Save logs") }
                IconButton({ exportLogs(true) }, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.Share, "Share logs") }
                IconButton({ confirmClear = true }, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.DeleteSweep, "Clear logs") }
            }
        }
        status?.let { s -> item { MedCard { Muted(s, Modifier.padding(16.dp)) } } }
        if (confirmClear) item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Clear all ${logs.size} events?", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MedButton("Cancel", { confirmClear = false }, Modifier.weight(1f))
                        Button(
                            { data.clearLogs(); confirmClear = false }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.surface),
                        ) { Text("Clear") }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryTile("Info", logs.count { it.level == LogLevel.Info }, x.blue, Modifier.weight(1f))
                SummaryTile("Warn", logs.count { it.level == LogLevel.Warn }, x.amber, Modifier.weight(1f))
                SummaryTile("Error", logs.count { it.level == LogLevel.Error }, x.rose, Modifier.weight(1f))
            }
        }
        if (timeline.isNotEmpty()) item {
            MedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Phase timeline · latest ${timeline.size}", style = MaterialTheme.typography.titleMedium)
                    Muted("Oldest first · ${Diagnostics.TIMELINE_CAP} entries, separate from the ${Diagnostics.LOG_CAP}-line event log.")
                    timeline.forEach { entry ->
                        Text(entry.message, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            }
        }
        item { SearchField(q, { q = it }, "Search tag or message") }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == null, { filter = null }, { Text("All ${logs.size}") })
                LogLevel.entries.forEach { l -> FilterChip(filter == l, { filter = if (filter == l) null else l }, { Text("${l.label} ${logs.count { it.level == l }}") }) }
            }
        }
        if (shown.isEmpty()) item { EmptyState(Icons.Rounded.Terminal, x.amber, "No log events", if (logs.isEmpty()) "Events from imports, modules and storage show up here." else "Nothing matches this filter.") }
        else items(shown) { LogCard(it) }
    }
}

@Composable
private fun SummaryTile(label: String, count: Int, tone: Tone, modifier: Modifier) {
    val shape = MaterialTheme.shapes.large
    Column(
        modifier.clip(shape).background(tone.fg.copy(alpha = 0.12f)).border(1.dp, tone.fg.copy(alpha = 0.35f), shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("$count", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp), color = tone.fg)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────── Bookmarks / Notes / Help ─────────────────────────
@Composable
fun BookmarksScreen(data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val openNewTab = LocalOpenNewTab.current
    SubScreen("Bookmarks", "Saved topics and pages", onBack) {
        if (data.bookmarks.isEmpty()) item { EmptyState(Icons.Rounded.BookmarkBorder, Med.extras.amber, "Nothing saved yet", "Tap the bookmark in the reader dock, or Save in a quick peek.") }
        else items(data.bookmarks.toList()) { b ->
            // Reopen the exact item that was saved, not whatever happens to be active.
            val route = b.route.ifBlank { if (b.source == Source.Drugs) "drug" else "reader" }
            LongPressItemCard(b.source.icon(), b.source.tone(), b.title, "${b.source.label} · ${b.kind}",
                { onOpen(route) }, onLongClick = { openNewTab(route) }) {
                IconButton({ data.toggleBookmark(b) }, Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Remove bookmark", Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
fun NotesScreen(data: AppData, onBack: () -> Unit) {
    var text by remember { mutableStateOf("") }
    // Notes attach to whatever tab is open, so they name the topic being read rather than "General".
    val topic = data.activeTabId?.let { data.tabFor(it)?.title } ?: "General"
    SubScreen("Notes", "Highlights and notes", onBack) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Write a note") }, shape = RoundedCornerShape(16.dp), minLines = 2)
                MedButton(
                    "Add note",
                    { if (text.isNotBlank()) { data.addNote(topic, text.trim()); text = "" } },
                    Modifier.fillMaxWidth(), primary = true, icon = Icons.Rounded.Add, enabled = text.isNotBlank(),
                )
            }
        }
        if (data.notes.isEmpty()) item { EmptyState(Icons.Rounded.StickyNote2, Med.extras.green, "No notes yet", "Notes you add are listed here, newest first.") }
        else items(data.notes.toList()) { n ->
            MedCard {
                Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(n.source.uppercase(), style = MaterialTheme.typography.labelSmall, color = Med.extras.green.fg)
                        Text(n.text, style = MaterialTheme.typography.bodyLarge)
                    }
                    IconButton({ data.removeNote(n) }) { Icon(Icons.Rounded.Close, "Delete note", Modifier.size(18.dp)) }
                }
            }
        }
    }
}

@Composable
fun HelpScreen(data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    val share = rememberShareAction()
    var open by remember { mutableStateOf<Int?>(null) }
    val faq = listOf(
        "What content is included?" to "Nothing by default. Content arrives as packs you import: UpToDate, AMBOSS, Lexi, Sanford, drug references and question banks. Settings > Modules shows row counts and integrity checks.",
        "Can I add more content?" to "Yes. Each pack is imported separately and can be removed again; the app works with any subset.",
        "Which Q-Bank questions are available?" to "Every complete question of the Q-bank packs you imported, with source answers, explanations and references.",
        "Is the dose calculator a prescription?" to "No. Doses are calculated from verbatim imported drug rules; a rule the pack marks reviewed is labelled so, but every dose still needs checking against your local protocol.",
    )
    SubScreen("Help and feedback", "Guides, report a problem", onBack) {
        item { Section("Quick fixes") {
            ItemCard(Icons.Rounded.Terminal, x.amber, "View logs", "Warnings and errors from the last session", { onOpen("logs") })
            ItemCard(Icons.Rounded.Share, x.blue, "Send logs to support", "Opens the share sheet", { share(data.logsAsText()) })
        } }
        item { SectionLabel("Questions") }
        items(faq.size) { i ->
            val (q, a) = faq[i]
            MedCard(onClick = { open = if (open == i) null else i }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(q, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Icon(if (open == i) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.outline)
                    }
                    if (open == i) Muted(a)
                }
            }
        }
    }
}

// ───────────────────────── Generic calculator ─────────────────────────
/**
 * A dropdown for select-style calculator inputs. The field's question is the floating label, exactly
 * like the numeric fields beside it, so a Yes/No score never shows a bare "No" with no idea what it
 * answers. Selection is tracked by [CalcOption.key] (the option's identity), never its [CalcOption.value]
 * (the points it contributes): a 2-point "Yes" and a 1-point "Yes" must stay distinct or the score
 * silently reads back as "No".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalcSelectField(f: CalcField, selected: Double, onSelect: (Double) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val chosen = f.options.firstOrNull { it.key == selected }?.label ?: "Select…"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = chosen,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(f.label, maxLines = 2) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = RoundedCornerShape(15.dp),
            modifier = Modifier.fillMaxWidth().menuAnchor(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            f.options.forEach { o ->
                DropdownMenuItem(
                    text = { Text(o.label) },
                    onClick = { onSelect(o.key); expanded = false },
                    trailingIcon = { if (o.key == selected) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

@Composable
fun GenericCalcBody(spec: CalcSpec, modifier: Modifier = Modifier) {
    // Every field starts empty. A prefilled weight, age or reference constant is invented patient
    // data, and a result computed from it is one the user never asked for. The spec's example text
    // is a placeholder hint only — it is never written into the field or used in a calculation.
    val values = remember(spec) { mutableStateMapOf<String, String>() }
    val selected = remember(spec) {
        mutableStateMapOf<String, Double>().also { m ->
            spec.fields.forEach { f -> if (f.isSelect) f.options.firstOrNull()?.key?.let { m[f.key] = it } }
        }
    }
    var female by remember(spec) { mutableStateOf<Boolean?>(null) }
    val nums = spec.fields.associate { f ->
        f.key to when {
            f.isSelect -> f.options.firstOrNull { it.key == selected[f.key] }?.value ?: f.options.firstOrNull()?.value
            else -> {
                val raw = values[f.key]?.trim().orEmpty()
                raw.toDoubleOrNull() ?: if (f.optional) 0.0 else null
            }
        }
    }
    val allEntered = nums.values.all { it != null } && (!spec.usesSex || female != null)
    val out = if (!allEntered) null else spec.run(nums.mapValues { it.value!! }, female ?: true)
    val x = Med.extras
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        spec.fields.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { f ->
                    if (f.isSelect) {
                        CalcSelectField(f, selected[f.key] ?: f.options.first().key, { selected[f.key] = it }, Modifier.weight(1f))
                    } else {
                        OutlinedTextField(
                            values[f.key] ?: "", { values[f.key] = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.weight(1f),
                            label = { Text(f.label) }, placeholder = { Text("e.g. ${f.example}") }, singleLine = true,
                            shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (spec.usesSex) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(female == true, { female = true }, { Text("Female") }); FilterChip(female == false, { female = false }, { Text("Male") })
        }
        MedCard {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Muted("Result")
                if (out == null) Text(
                    when {
                        !allEntered && spec.usesSex && female == null -> "Enter the values and choose sex"
                        !allEntered -> "Enter all values"
                        // Everything is filled in but the formula cannot use it (a zero height, a
                        // value outside its domain): say that instead of asking for the same input again.
                        else -> "These values give no result — check for a zero or an out-of-range input."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val longValue = out.value.length > 16
                        Text(
                            out.value,
                            style = if (longValue) MaterialTheme.typography.titleMedium
                            else MaterialTheme.typography.headlineMedium.copy(fontSize = 44.sp, lineHeight = 48.sp),
                        )
                        if (out.unit.isNotBlank()) Muted(out.unit, Modifier.padding(bottom = 6.dp))
                    }
                    if (out.label.isNotBlank()) StatusBadge(out.label, x.teal.fg, x.teal.bg)
                }
            }
        }
    }
}

@Composable
fun GenericCalcScreen(spec: CalcSpec, data: AppData, onBack: () -> Unit) {
    // A calculator opens as a tab too, with its formula as the preview.
    LaunchedEffect(spec) {
        data.openTab(
            OpenTab(
                id = "calc:${spec.title}",
                title = spec.title,
                subtitle = "Calculator",
                route = "calc:${spec.title}",
                kind = OpenTab.KIND_CALCULATOR,
                preview = spec.subtitle + " · " + spec.fields.joinToString(", ") { it.label },
            ),
        )
        // Calculators are tools, not content the user opened — they never enter Home recents.
    }
    SubScreen(spec.title, "Formula calculator", onBack, action = { TabBadge() }) { item { GenericCalcBody(spec) } }
}
