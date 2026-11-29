package com.medos.mobile.ui.desktop

import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.*

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.rememberAppVersion
import com.medos.mobile.rememberFolderPicker
import com.medos.mobile.setStorageRoot
import com.medos.mobile.storageRoot
import com.medos.mobile.storageRootEditable
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.SafeSearch
import com.medos.mobile.ui.localSearchHits
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.screens.AccentPicker
import com.medos.mobile.ui.screens.AppIconPicker
import com.medos.mobile.ui.screens.DeveloperTabControls
import com.medos.mobile.ui.screens.GenericCalcBody
import com.medos.mobile.ui.screens.ThemeTile
import com.medos.mobile.ui.screens.tone
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ───────────── shared bits ─────────────
@Composable private fun H1(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp, lineHeight = 30.sp))
@Composable private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable private fun Dot(color: Color) = Box(Modifier.size(7.dp).clip(CircleShape).background(color))

/** Desktop list row: flat, hairline divider, optional selection. Put several inside one MedCard. */
@Composable
private fun FlatRow(
    title: String, meta: String?, selected: Boolean = false, last: Boolean = false,
    lead: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit = {},
) {
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Column {
        Row(
            Modifier.fillMaxWidth().background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lead?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = fg)
                if (meta != null) Text(meta, style = MaterialTheme.typography.labelMedium, color = if (selected) fg.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trailing?.invoke()
        }
        if (!last) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun NavListItem(title: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        title, Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ───────────── Home ─────────────
@Composable
fun DesktopHome(go: (String) -> Unit, onManage: () -> Unit, repo: MedRepository) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val docs = rd.documents
    val installed = rd.statusLoaded && rd.status.installed
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp)) {
        Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            H1("Good evening"); Muted(if (!rd.loaded) "Reading your content…" else if (installed) "Reference content from your imported pack." else "No content pack installed yet.")
            Spacer(Modifier.height(8.dp)); SectionLabel("Documents")
            MedCard {
                if (docs.isEmpty()) Muted(if (!rd.loaded) "Reading your content…" else "No documents available. Import a content pack to fill the library.", Modifier.padding(16.dp))
                else docs.forEachIndexed { i, d ->
                    FlatRow(d.title, d.subtitle, last = i == docs.lastIndex, lead = { Dot(x.green.fg) }) { go("clinical") }
                }
            }
            Spacer(Modifier.height(8.dp)); SectionLabel("Content")
            MedCard {
                FlatRow(if (installed) "1 content pack installed" else "No content pack installed", "Integrity and fingerprint", last = true,
                    lead = { IconChip(Lucide.Folder, x.blue, 28.dp) }, trailing = { OutlinedButton(onManage) { Text("View") } }, onClick = onManage)
            }
        }
    }
}

// ───────────── Clinical: topic list | verbatim reader ─────────────
@Composable
private fun highlighted(text: String, term: String, enabled: Boolean, color: Color): AnnotatedString {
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
fun DesktopClinical(scale: Float, repo: MedRepository, data: AppData) {
    val amber = Med.extras.amber.fg
    val docs = LocalRepoData.current.documents
    val activeId = data.activeDocumentId ?: docs.firstOrNull()?.id
    // The body is parsed off the main thread; the list of titles is already in the snapshot.
    val doc by produceState<ReaderDocument?>(null, repo, activeId) {
        value = withContext(Dispatchers.IO) { activeId?.let { repo.document(it) } }
    }
    var filter by rememberSaveable { mutableStateOf("") }
    // Tens of thousands of topics: only the visible rows are composed.
    val shown = remember(docs, filter) {
        val q = filter.trim()
        if (q.isEmpty()) docs else docs.filter { it.title.contains(q, ignoreCase = true) }
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(250.dp).fillMaxHeight().padding(start = 32.dp, end = 12.dp)) {
            Text("Topics", Modifier.padding(start = 10.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
            SearchField(filter, { filter = it }, "Filter topics")
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (docs.isEmpty()) item { Muted("No documents available.") }
                else if (shown.isEmpty()) item { Muted("No topic matches “$filter”.") }
                items(shown, key = { it.id }) { d ->
                    NavListItem(d.title, d.id == doc?.id) {
                        data.activeDocumentId = d.id
                        data.addRecent(ContentItem(d.title, Source.UpToDate, "Topic", d.subtitle, route = "reader:${d.id}"))
                    }
                }
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp)) {
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val d = doc
                if (d == null) {
                    Muted("No topic available. Import a content pack to read topics here.")
                } else {
                    Muted(d.subtitle)
                    Text(d.title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 22.sp, lineHeight = 28.sp), color = MaterialTheme.colorScheme.onSurface)
                    SearchField(data.reader.highlightTerm, { data.reader.highlightTerm = it }, "Highlight a word or phrase")
                    val body = (13.5f * scale).sp; val line = (21.5f * scale).sp
                    d.sections.forEachIndexed { i, s ->
                        if (i > 0) Text(s.heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            highlighted(s.body, data.reader.highlightTerm, data.reader.highlighting, amber),
                            fontSize = body, lineHeight = line, color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

// ───────────── Calculators: list | form + result ─────────────
private const val EGFR_CATALOG_ID = "7246238"

@Composable
fun DesktopCalculators(calc: CalcState) {
    val catalog = remember { calculatorCatalog() }
    // The old default title was never in the audit catalog; select the real CKD-EPI row instead.
    var sel by remember(catalog) {
        mutableStateOf(catalog.firstOrNull { it.id == EGFR_CATALOG_ID }?.title ?: catalog.firstOrNull()?.title.orEmpty())
    }
    val picked = catalog.firstOrNull { it.title == sel } ?: catalog.firstOrNull() ?: return
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 32.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            catalog.groupBy { it.category }.forEach { (cat, list) ->
                SectionLabel(cat.label)
                list.forEach { c -> NavListItem(c.title, c.title == sel) { sel = c.title } }
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp)) {
            Column(Modifier.widthIn(max = 540.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(picked.category.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = picked.category.tone().fg)
                H1(picked.title); Muted(picked.subtitle)
                if (picked.id == EGFR_CATALOG_ID) {
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(calc.age, { calc.age = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text("Age (years)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(calc.creat, { calc.creat = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.fillMaxWidth(), label = { Text(if (calc.si) "Creatinine (µmol/L)" else "Creatinine (mg/dL)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    TextButton({ calc.toggleUnits() }) {
                        Icon(Lucide.ArrowLeftRight, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (calc.si) "Use mg/dL" else "Use µmol/L")
                    }
                    Muted("Sex is required by the CKD-EPI equation")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(calc.female == true, { calc.female = true }, { Text("Female") })
                        FilterChip(calc.female == false, { calc.female = false }, { Text("Male") })
                    }
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Muted("Result")
                            val v = calc.egfr
                            if (v == null) Text(
                                if (calc.female == null) "Enter age, creatinine and choose sex" else "Enter age and creatinine",
                                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else {
                                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("${v.roundToInt()}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 38.sp, lineHeight = 42.sp))
                                    Muted("mL/min/1.73 m²", Modifier.padding(bottom = 6.dp))
                                }
                                StatusBadge(calc.stage(v), Med.extras.green.fg, Med.extras.green.bg)
                            }
                        }
                    }
                } else CalcSpec.find(picked.title)?.let { GenericCalcBody(it, Modifier.padding(top = 6.dp)) }
            }
        }
    }
}

// ───────────── Search ─────────────
@Composable
fun DesktopSearch(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, initialQuery: String = "", onPeek: (ContentItem) -> Unit = {}) {
    val rd = LocalRepoData.current
    var q by remember(initialQuery) { mutableStateOf(initialQuery) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    LaunchedEffect(q, repo, rd.quizBanks) {
        val query = q.trim()
        if (query.length < 2) {
            hits = emptyList()
            return@LaunchedEffect
        }
        delay(180)
        val found = SafeSearch(repo, data, query)
        hits = (found + rd.localSearchHits(query)).distinctBy { "${it.source.label}:${it.title}" }
        data.logEvent(
            Diagnostics.Phase.SEARCH, "search_done",
            kv = Diagnostics.sanitizeKv("qlen" to query.length, "hits" to hits.size),
            out = if (hits.isEmpty()) Diagnostics.Out.WARN else Diagnostics.Out.OK,
            reason = if (hits.isEmpty()) Diagnostics.Reason.SEARCH_NO_HITS else Diagnostics.Reason.NONE,
        )
        // Same history as the phone, so a term searched on one is offered on the other.
        data.addSearch(query)
    }
    val recent = data.recentSearches
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp)) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            H1("Search")
            SearchField(q, { q = it }, "Topic, medication, score or question")
            when {
                q.trim().length < 2 -> {
                    if (recent.isNotEmpty()) {
                        SectionLabel("Recent")
                        MedCard {
                            recent.forEachIndexed { i, r ->
                                FlatRow(r, null, last = i == recent.lastIndex) { q = r }
                            }
                        }
                    } else {
                        Muted("Type at least 2 characters")
                    }
                }
                hits.isEmpty() -> Muted("No results for “${q.trim()}”")
                else -> MedCard {
                    hits.forEachIndexed { i, h ->
                        val item = ContentItem(h.title, h.source, h.kind, h.summary, route = h.route)
                        FlatRow(
                            h.title, "${h.source.label} · ${h.kind}", last = i == hits.lastIndex,
                            lead = { Dot(h.source.tone().fg) },
                            trailing = { TextButton({ onPeek(item) }) { Text("Peek") } },
                            // Open the item itself; the Peek button keeps the quick look.
                            onClick = { if (h.route.isNotBlank()) onOpen(h.route) else onPeek(item) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Honest fallback for a route the desktop shell does not have a screen for. It never claims a
 * feature exists: it names the destination and offers a way back, so there is no dead end.
 */
@Composable
fun DesktopUnavailable(label: String, blurb: String?, onHome: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        H1(label)
        if (blurb != null) Muted(blurb)
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This screen isn't part of the desktop build yet.", style = MaterialTheme.typography.bodyMedium)
                MedButton("Go to Home", onHome, icon = Lucide.House)
            }
        }
    }
}

// ───────────── Settings: categories | detail ─────────────
@Composable
fun DesktopSettings(settings: AppSettings, vm: AppViewModel, repo: MedRepository) {
    var cat by remember { mutableStateOf("Appearance") }
    // Hidden door: five taps on About → Version reveals the Developer category. No visible hint.
    var devTaps by remember { mutableStateOf(0) }
    var devUnlocked by remember { mutableStateOf(false) }
    LaunchedEffect(devTaps) {
        if (devTaps > 0) {
            delay(3000)
            devTaps = 0
        }
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(210.dp).fillMaxHeight().padding(start = 32.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Settings", Modifier.padding(start = 10.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            (listOf("Profile", "Appearance", "Window", "Reading", "Data", "About") +
                if (devUnlocked) listOf("Developer") else emptyList())
                .forEach { c -> NavListItem(c, c == cat) { cat = c } }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp)) {
            Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                H1(cat)
                when (cat) {
                    "Profile" -> {
                        SectionLabel("Name")
                        var name by remember { mutableStateOf(settings.profileName) }
                        MedCard { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(name, { name = it; vm.setProfileName(it.trim().take(60)) }, label = { Text("Your name") }, placeholder = { Text("Optional — shown only here") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Muted("Used only to greet you on this device. Never sent anywhere.", Modifier.padding(4.dp))
                        } }
                        SectionLabel("App lock")
                        MedCard { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlatRow("Require device unlock", "Available in the phone app", last = true)
                            Muted("App lock uses the native Android prompt and is available in the phone app.", Modifier.padding(4.dp))
                        } }
                    }
                    "Appearance" -> {
                        SectionLabel("Theme")
                        MedCard { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ThemeMode.entries.forEach { m -> ThemeTile(m, m == settings.themeMode, Modifier.weight(1f)) { vm.setTheme(m) } }
                        } }
                        SectionLabel("Accent")
                        MedCard { Box(Modifier.padding(14.dp)) { AccentPicker(settings.accent, vm::setAccent) } }
                        SectionLabel("App icon")
                        MedCard { Box(Modifier.padding(14.dp)) { AppIconPicker(settings.appIcon, vm::setAppIcon) } }
                    }
                    "Window" -> {
                        SectionLabel("Layout")
                        MedCard {
                            ToggleRow("Sidebar labels", "Off shows icons only, with tooltips", settings.sidebarLabels, vm::setSidebarLabels)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            ToggleRow("Bottom dock", "Context actions for the current screen", settings.showDock, vm::setDock)
                        }
                    }
                    "Reading" -> {
                        SectionLabel("Text size")
                        MedCard { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("A−"); Slider(settings.readerScale, { vm.setScale(it) }, Modifier.weight(1f), valueRange = 0.8f..1.4f, steps = 5); Text("A+")
                        } }
                        Muted("${(settings.readerScale * 100).roundToInt()}%")
                        SectionLabel("Typeface")
                        MedCard { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReaderFont.entries.forEach { f -> FilterChip(settings.readerFont == f, { vm.setFont(f) }, { Text(f.label) }) }
                        } }
                        SectionLabel("Working with text")
                        Muted("Long-press any passage to copy, search, highlight or note it. The reader's menu also has the outline, copy/share and focus mode.", Modifier.padding(4.dp))
                    }
                    "Data" -> {
                        val status = LocalRepoData.current.status
                        SectionLabel("Storage location")
                        val currentRoot = storageRoot()
                        var newRoot by remember { mutableStateOf(currentRoot) }
                        var rootMessage by remember { mutableStateOf("") }
                        val pickStorageFolder = rememberFolderPicker { path ->
                            newRoot = path
                            rootMessage = ""
                        }
                        MedCard {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    newRoot, { newRoot = it; rootMessage = "" },
                                    label = { Text("MedOS folder") }, singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = pickStorageFolder) { Text("Choose folder") }
                                    Button(onClick = {
                                        rootMessage = if (storageRootEditable()) {
                                            setStorageRoot(newRoot) ?: "Saved. Applies after restarting MedOS."
                                        } else "Storage location can only be changed on Windows."
                                    }) { Text("Apply") }
                                }
                                Muted("Current: $currentRoot", Modifier.padding(4.dp))
                                Muted(
                                    "Applies after restart · no files are moved. Back up your data and copy the MedOs folder yourself before applying.",
                                    Modifier.padding(4.dp),
                                )
                                if (rootMessage.isNotBlank()) Muted(rootMessage, Modifier.padding(4.dp))
                            }
                        }
                        SectionLabel("Integrity self-test")
                        MedCard {
                            if (status.tests.isEmpty()) Muted("No content pack is installed.", Modifier.padding(16.dp))
                            else status.tests.forEach { t ->
                                FlatRow("${if (t.passed) "✓" else "✗"} ${t.name}", t.detail, last = false)
                            }
                        }
                        SectionLabel("Installed tables")
                        MedCard {
                            if (status.counts.isEmpty()) Muted("Nothing installed.", Modifier.padding(16.dp))
                            else status.counts.entries.sortedBy { it.key }.forEach { (table, rows) ->
                                FlatRow(table, "$rows rows", last = false)
                            }
                        }
                        SectionLabel("Fingerprint")
                        MedCard { FlatRow("SHA-256", status.fingerprint.ifBlank { "unavailable" }, last = true) }
                    }
                    "Developer" -> {
                        SectionLabel("Developer options")
                        Muted("Experimental switches, off by default.")
                        DeveloperTabControls(settings, vm)
                    }
                    else -> {
                        SectionLabel("App")
                        MedCard {
                            FlatRow("Version", rememberAppVersion(), last = true) {
                                devTaps++
                                if (devTaps >= 5) {
                                    devTaps = 0
                                    devUnlocked = true
                                    cat = "Developer"
                                }
                            }
                        }
                        SectionLabel("Licenses")
                        MedCard {
                            listOf(
                                "Kotlin standard library" to "Apache 2.0",
                                "Compose Multiplatform" to "Apache 2.0",
                                "AndroidX Activity, Core, Lifecycle" to "Apache 2.0",
                                "kotlinx-coroutines, kotlinx-datetime" to "Apache 2.0",
                                "Material Icons (extended)" to "Apache 2.0",
                            ).forEachIndexed { i, (name, license) -> FlatRow(name, license, last = i == 4) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    ListRow(null, Med.extras.teal, title, subtitle, onClick = { onChange(!checked) }) { Switch(checked, onChange) }
