package com.medos.mobile.ui.desktop

import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.*

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.rememberShareAction
import com.medos.mobile.ui.screens.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment as Al
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.availableFeatures
import com.medos.mobile.ui.saveTextHighlight
import com.medos.mobile.ui.removeTextHighlight
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.ImportForeground
import com.medos.mobile.ui.LocalOpenNewTab
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.IconChip
import com.medos.mobile.ui.components.LocalTabHost
import com.medos.mobile.ui.components.LocalTextActions
import com.medos.mobile.ui.components.TextActions
import com.medos.mobile.ui.components.MedLogo
import com.medos.mobile.ui.components.TabHost
import com.medos.mobile.ui.components.tabIcon
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.ui.sheets.SheetPageContent
import com.medos.mobile.ui.sheets.SheetEnv
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * A tab in the desktop strip: either a main section of the shell or a real content tab from
 * [AppData.openTabs] (a topic, drug, calculator or question block). Content tabs carry the model
 * so closing one also clears it from the shared list.
 */
private data class TabView(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val content: OpenTab? = null,
)

private fun sectionTab(id: String): TabView = when (id) {
    "home" -> TabView(id, "Home", Lucide.House)
    "clinical" -> TabView(id, "Reader", Feature.Clinical.icon)
    "calculators" -> TabView(id, "Calculators", Feature.Calculators.icon)
    "settings" -> TabView(id, "Settings", Lucide.Settings)
    "bookmarks" -> TabView(id, "Bookmarks", Lucide.Bookmark)
    "book" -> TabView(id, "Book", Lucide.BookOpen)
    "pdf" -> TabView(id, "PDF reader", Lucide.Highlighter)
    else -> when {
        id.startsWith("data:") -> TabView(id, "Pack", Lucide.Package)
        id.startsWith("table:") -> TabView(id, id.substringAfterLast('|'), Lucide.Table2)
        id.startsWith("file:") -> TabView(id, id.substringAfterLast('|').substringAfterLast('/'), Lucide.File)
        else -> Feature.fromRoute(id)?.let { TabView(id, it.label, it.icon) } ?: TabView(id, id, Lucide.House)
    }
}

/**
 * Wide-window shell: floating sidebar | content surface with floating top tabs + contextual dock | right drawer.
 * Screens are in DesktopScreens.kt. Spec: design/DESKTOP.md
 */
@Composable
fun DesktopApp(settings: AppSettings, vm: AppViewModel, data: AppData, repo: MedRepository, import: ImportController) {
    var current by rememberSaveable {
        val resume = if (settings.continueOnLaunch) data.activeTabId?.let { id -> data.tabFor(id)?.route } else null
        mutableStateOf(resume ?: "home")
    }
    val open = remember { mutableStateListOf("home", "clinical", "calculators") }
    var drawer by remember { mutableStateOf<SheetPage?>(null) }
    // Every direct drawer write goes through one stable setter. It cancels a queued import request
    // first, so a request that arrived just before a user navigation cannot steal the page later.
    val setDrawer: (SheetPage?) -> Unit = remember(import) { { p -> import.consumeSheetRequest(); drawer = p } }
    var forceTabNext by remember { mutableStateOf(false) }
    var searchSeed by remember { mutableStateOf("") }
    val calc = data.calc
    val repoData = LocalRepoData.current

    // An import opens its log in the drawer, like the phone opens its sheet. This shell only takes
    // the one-shot token: the root effects raise a fresh one on stage success OR failure, and a
    // direct navigation consumes it so no stale request can reopen the drawer.
    LaunchedEffect(import.sheetRequest) {
        if (import.takeSheetRequest() != null) setDrawer(SheetPage.Import())
    }
    // Stable callbacks: the drawer's SheetEnv is memoised, and an env rebuilt on every recomposition
    // made the More sheet's memoised info (and its first-scroll timing) start over.
    val closeDrawer: (SheetPage?) -> Unit = remember(setDrawer) { { p -> setDrawer(p) } }

    // Same resolution as the phone: numeric ids first, then the owning recent's path key so a
    // re-import that renumbers ids still opens the right bank instead of an empty screen.
    val questionResolves: (String) -> QuizRecentResolution? = remember(repoData, data) { { r ->
        val banks = repoData.quizBanks
        banks.resolveLegacyQuestionRoute(r)
            ?: data.recentItems.firstOrNull { it.route == r }?.targetKey?.takeIf { it.isNotBlank() }
                ?.let { banks.resolveQuizRecent(it) }
    } }

    val go: (String) -> Unit = remember(data, settings, repoData, questionResolves, closeDrawer, setDrawer) { { raw ->
        // Validate a question block before opening it: ids can be stale after a re-import or come
        // from a restored tab. Mirror the phone's validation so no empty "no question" screen opens.
        val qParts = if (raw.startsWith("question:")) raw.removePrefix("question:").split(":") else null
        val qResolved = if (raw.startsWith("question:")) questionResolves(raw) else null
        val qValid = qResolved != null
        // Mirror the phone's stale-route hint: a recent whose bank is gone falls back to its
        // family, and the dead recent is pruned once the live banks have been checked.
        if (raw.startsWith("question:") && !qValid) {
            val stale = data.recentItems.firstOrNull { it.route == raw }
            data.activeQuizFamily = stale?.targetKey?.let(QuizRecent::familyOf).orEmpty().ifBlank { null }
            if (stale != null) data.removeRecent(stale)
        }
        // Detail-style routes still land on their section; the ids/query are set below.
        val dest = when {
            raw.startsWith("qbank:") -> "qbank"
            raw.startsWith("search:") -> "search"
            raw.startsWith("question:") && !qValid -> "qbank"
            else -> raw
        }
        // Log the destination, never the raw argument: `search:<text>` and `glb:<path>` carry free
        // text or paths that must not reach a log line. The reader's document id is sanitised.
        val logTarget = if (raw.startsWith("reader:")) Diagnostics.sanitizeFileName(raw.removePrefix("reader:"))
        else dest.substringBefore(':')
        data.logEvent(
            Diagnostics.Phase.NAV, "route_go", target = logTarget,
            kv = if (raw.startsWith("question:")) Diagnostics.sanitizeKv("resolved" to qValid) else "-",
            out = if (raw == "logs") Diagnostics.Out.SKIP else Diagnostics.Out.OK,
            reason = if (raw.startsWith("question:") && !qValid) Diagnostics.Reason.NAV_STALE_ROUTE else Diagnostics.Reason.NONE,
        )
        // Focusing an open tab always registers it; a fresh open follows the setting, so desktop
        // and phone behave the same. A topic list's forced-push request wins over all of them so
        // its reader returns to the list on Back (same one-shot flag as the phone shell).
        val forcePush = data.forcePushNextRoute
        data.forcePushNextRoute = false
        data.openNextAsTab = !forcePush && (forceTabNext || data.tabFor(dest) != null ||
            (settings.browserTabs && settings.tabOpenMode == TabOpenMode.Always))
        forceTabNext = false
        if (raw == "logs") setDrawer(SheetPage.Logs(false)) else {
            // Content routes stay content routes on desktop too, so a tab reopens the exact topic,
            // drug, calculator or question block rather than a generic section.
            when {
                // Grandfathered: this is an event handler, not composition, so the logging setter is
                // safe here. The phone shell had to move the same write into a LaunchedEffect.
                raw.startsWith("reader:") -> data.activeDocumentId = raw.removePrefix("reader:")
                raw.startsWith("qbank:") -> {
                    val parts = raw.removePrefix("qbank:").split(":")
                    parts.getOrNull(0)?.toIntOrNull()?.let { data.activeQuizBankId = it }
                    data.activeQuizSubjectId = parts.getOrNull(1)?.toIntOrNull()
                    data.activeQuizSystemId = null
                    data.activeQuizQuestionId = null
                }
                raw.startsWith("question:") && qValid -> {
                    data.activeQuizBankId = qResolved!!.bankId
                    data.activeQuizSubjectId = qResolved!!.subjectId
                    data.activeQuizQuestionId = qParts?.getOrNull(2)?.toIntOrNull()
                }
                raw.startsWith("search:") -> searchSeed = raw.removePrefix("search:")
            }
            if (!isContentRoute(dest) && dest !in open) open.add(dest)
            current = dest
            closeDrawer(null)
        }
    } }
    // A restored question tab is placed in `current` directly and never passes through go(). Validate
    // it once the live banks have loaded so a stale id lands on the picker, not the empty state.
    LaunchedEffect(current, repoData.revision > 0) {
        if (!current.startsWith("question:") || repoData.revision == 0) return@LaunchedEffect
        val resolved = questionResolves(current)
        if (repoData.quizBanks.isNotEmpty()) {
            data.logEvent(
                Diagnostics.Phase.NAV, "route_validate", target = Diagnostics.sanitizeRelPath(current),
                kv = Diagnostics.sanitizeKv("resolved" to (resolved != null)),
                out = if (resolved != null) Diagnostics.Out.OK else Diagnostics.Out.WARN,
                reason = if (resolved != null) Diagnostics.Reason.NONE else Diagnostics.Reason.NAV_STALE_ROUTE,
            )
        }
        if (resolved != null) {
            data.activeQuizBankId = resolved.bankId
            data.activeQuizSubjectId = resolved.subjectId
            data.activeQuizQuestionId = current.removePrefix("question:").split(":").getOrNull(2)?.toIntOrNull()
        } else {
            // Restored tabs never pass through go(), so carry the same one-shot family hint and
            // prune the stale recent before landing on the picker.
            val stale = data.recentItems.firstOrNull { it.route == current }
            data.activeQuizFamily = stale?.targetKey?.let(QuizRecent::familyOf).orEmpty().ifBlank { null }
            if (stale != null) data.removeRecent(stale)
            go("qbank")
        }
    }
    // Leaving a question block through the shell (sidebar, dock, Escape, a tab) bypasses
    // QBankScreen's own back handler. Mirror the phone's route-change cleanup so the Q-Bank
    // detail state cannot linger and hide the dock on the screen we land on. A qbank deep link
    // or a restored question route keeps its ids: those are the routes that need them.
    LaunchedEffect(current) {
        val inQBankDetail = data.activeQuizBankId != null || data.activeQuizSubjectId != null ||
            data.activeQuizSystemId != null || data.activeQuizQuestionId != null
        val qbankDetailRoute = current == "question" || current.startsWith("question:") ||
            (current == "qbank" && inQBankDetail)
        if (!qbankDetailRoute && inQBankDetail) {
            data.activeQuizBankId = null
            data.activeQuizSubjectId = null
            data.activeQuizQuestionId = null
            data.activeQuizSystemId = null
            data.activeQuizFamily = null
            data.quizMixedSubjectIds = emptySet()
        }
    }
    val selectTab: (String) -> Unit = { id ->
        data.logEvent(Diagnostics.Phase.TAB, "tab_select", target = Diagnostics.sanitizeRelPath(id))
        data.openTabs.firstOrNull { it.route == id }?.let { data.activateTab(it.id) }
        go(id)
    }
    val closeTab: (TabView) -> Unit = { t ->
        data.logEvent(
            Diagnostics.Phase.TAB, "tab_close", target = Diagnostics.sanitizeRelPath(t.id),
            kv = Diagnostics.sanitizeKv("content" to (t.content != null)),
        )
        if (t.content != null) {
            val wasActive = current == t.content.route
            data.closeTab(t.content.id)
            if (wasActive) current = data.openTabs.lastOrNull()?.route ?: open.lastOrNull() ?: "home"
        } else {
            val i = open.indexOf(t.id)
            open.remove(t.id)
            if (current == t.id) current = open.getOrElse(i - 1) { "home" }
        }
    }
    val tabs = buildList {
        open.forEach { add(sectionTab(it)) }
        data.openTabs.forEach { t -> if (none { it.id == t.route }) add(TabView(t.route, t.title, tabIcon(t.kind), t)) }
    }
    val tabHost = remember(data, setDrawer) { TabHost({ data.openTabs.size }, { setDrawer(SheetPage.OpenTabs) }) }
    val visibleTabHost = if (settings.browserTabs) tabHost else null
    // Long-press any text to copy it, search it globally, highlight it or add a note.
    val textActions = remember(data, go, current) {
        TextActions(
            onSearch = { text -> go("search:$text") },
            onHighlight = { text, source, locator, start, end -> saveTextHighlight(data, current, text, source, locator, start, end) },
            onUnhighlight = { text, source, locator -> removeTextHighlight(data, text, source, locator) },
            onNote = { source, note -> data.addNote(source, note) },
        )
    }

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val canvas = if (isLight) Color(0xFFE4EAEC) else MaterialTheme.colorScheme.surfaceContainerLowest
    val shape = RoundedCornerShape(22.dp)
    val hasDock = current in setOf("home", "clinical", "calculators")
    val topPad = if (settings.browserTabs && settings.showTopTabs) 64.dp else 24.dp
    val bottomPad = if (settings.showDock && hasDock) 80.dp else 24.dp

    CompositionLocalProvider(
        LocalTabHost provides visibleTabHost,
        LocalOpenNewTab provides { r -> forceTabNext = settings.browserTabs; go(r) },
        LocalTextActions provides textActions,
    ) {
    Box(
        Modifier.fillMaxSize().background(canvas).onPreviewKeyEvent {
            when {
                it.type != KeyEventType.KeyDown -> false
                it.isCtrlPressed && it.key == Key.K -> { go("search"); true }
                it.key == Key.Escape && drawer != null -> { closeDrawer(null); true }
                it.key == Key.Escape && current != "home" -> { go("home"); true }
                else -> false
            }
        },
    ) {
        Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Sidebar(current, settings.sidebarLabels, drawer, import, go) { setDrawer(it) }
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(shape).background(MaterialTheme.colorScheme.background)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            ) {
                Box(Modifier.fillMaxSize().padding(top = topPad, bottom = bottomPad)) {
                    when (current) {
                        "home" -> DesktopHome(go, { setDrawer(SheetPage.Modules(false)) }, repo)
                        "clinical" -> DesktopClinical(settings.readerScale, repo, data)
                        "calculators" -> DesktopCalculators(calc)
                        "search" -> DesktopSearch(repo, data, go, searchSeed) { setDrawer(SheetPage.Peek(it)) }
                        "settings" -> DesktopSettings(settings, vm, repo)
                        "qbank" -> Centered { QBankScreen(repo, data, go, null) }
                        "incorrect" -> Centered { IncorrectQuestionsScreen(repo, data, go) { go("qbank") } }
                        "library" -> Centered { LibraryScreen(repo, data, go, { setDrawer(it) }, null) }
                        "drugs" -> Centered { DrugsScreen(repo, data, go) { go("home") } }
                        "dose" -> Centered { DoseScreen(repo, { go("home") }) { go("drugs") } }
                        "acls" -> Centered { AclsScreen(data, repo, go) { go("home") } }
                        "glossary" -> Centered { GlossaryScreen(repo, data, { go("home") }) }
                        "diseases" -> Centered { DiseasesScreen(repo, data, go) { go("home") } }
                        "ddx" -> Centered { DdxScreen(repo, data, go) { go("home") } }
                        "pathways" -> Centered { PathwaysScreen(repo, data, go) { go("home") } }
                        "anatomy" -> Centered { AnatomyScreen(data, { go("library") }, go) }
                        "anatomy3d" -> Centered { Anatomy3DScreen(data, go) { go("library") } }
                        "bookmarks" -> Centered { BookmarksScreen(data, go) { go("home") } }
                        "book" -> Centered { BookScreen(data = data, onBack = { go("library") }, onOpen = go) }
                        "pdf" -> Centered {
                            val b = data.activeBook
                            if (b != null) PdfReaderScreen(data, settings, vm, b) { go("book") }
                            else BookScreen(data = data, onBack = { go("library") }, onOpen = go)
                        }
                        "epub" -> Centered {
                            val b = data.activeBook
                            if (b != null) EpubReaderScreen(data, settings, vm, b) { go("book") }
                            else BookScreen(data = data, onBack = { go("library") }, onOpen = go)
                        }
                        "notes" -> Centered { NotesScreen(data) { go("home") } }
                        "highlights" -> Centered { HighlightsScreen(data, go) { go("home") } }
                        "help" -> Centered { HelpScreen(data, go) { go("home") } }
                        // Content tabs: the same screens the phone shows, so a tab reopens exactly
                        // the topic, drug, calculator or question block it was opened from.
                        else -> if (current == "reader" || current.startsWith("reader:")) {
                            Centered { ReaderScreen(data, settings, vm, repo, { setDrawer(it) }, go) { go("clinical") } }
                        } else if (current == "question" || current.startsWith("question:")) {
                            Centered { QuestionScreen(repo, data, onBack = { go("qbank") }) }
                        } else if (current == "drug" || current.startsWith("drug:")) {
                            Centered {
                                DrugScreen(repo, data, { go("drugs") }, { go("dose") }, { setDrawer(it) }, current.removePrefix("drug:").toIntOrNull())
                            }
                        } else if (current == "egfr") {
                            Centered { EgfrScreen(data, { setDrawer(it) }) { go("calculators") } }
                        } else if (current.startsWith("glb:")) {
                            val parts = current.removePrefix("glb:").split("|", limit = 2)
                            if (parts.size == 2) Centered { GlbViewerScreen(parts[0], parts[1]) { go("anatomy") } }
                            else DesktopUnavailable("3D model", "This model path is no longer available.") { go("anatomy") }
                        } else if (current.startsWith("calc:")) {
                            val spec = CalcSpec.find(current.removePrefix("calc:"))
                            if (spec != null) Centered { GenericCalcScreen(spec, data) { go("calculators") } }
                            else DesktopUnavailable("Calculator", "This calculator is no longer available.") { go("calculators") }
                        // data:/file:/table: have no route on Desktop either. A module tap shows its
                        // manifest metadata in the drawer; no database is ever opened from Modules.
                        } else {
                            DesktopUnavailable(
                                Feature.fromRoute(current)?.label ?: current.replaceFirstChar { it.uppercase() },
                                Feature.fromRoute(current)?.blurb,
                            ) { go("home") }
                        }
                    }
                }
                if (settings.browserTabs && settings.showTopTabs) TopTabs(tabs, current, selectTab, closeTab, Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
                if (settings.showDock && hasDock) FloatingPill(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)) {
                    DockFor(current, go, settings.readerScale, vm::setScale, calc, data, repo) { setDrawer(it) }
                }
            }
        }

        val d = drawer
        if (d != null) {
            // Stable env keeps MoreSheet's memoised info from being rebuilt on every drawer frame.
            val drawerEnv = remember(d, data, settings, vm, repo, import, closeDrawer, go) {
                SheetEnv(
                    data, settings, vm, repo, import, emptyList(), closeDrawer,
                    onNavigate = { r -> go(r) }, onClose = { closeDrawer(null) },
                )
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { closeDrawer(null) },
            )
            Box(
                Modifier.align(Alignment.CenterEnd).padding(10.dp).width(340.dp).fillMaxHeight()
                    .shadow(24.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            ) {
                Column(Modifier.padding(top = 20.dp)) { SheetPageContent(d, drawerEnv) }
                IconButton({ closeDrawer(null) }, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Lucide.X, "Close") }
            }
        }
    }
    }
}

/** Routes that show content in a tab rather than a section of the shell. */
private fun isContentRoute(r: String): Boolean =
    r == "reader" || r.startsWith("reader:") || r == "drug" || r.startsWith("drug:") ||
        r == "egfr" || r.startsWith("calc:") || r == "question" || r.startsWith("question:") || r == "book" ||
        r == "pdf" || r.startsWith("glb:")

/**
 * The shell item a detail route belongs to. Keeping this next to [isContentRoute] lets the
 * sidebar and top tabs highlight the parent instead of looking unselected while a child is open.
 */
private fun desktopNavParent(route: String): String = when {
    route == "reader" || route.startsWith("reader:") -> "clinical"
    route == "egfr" || route == "dose" || route.startsWith("calc:") -> "calculators"
    route == "drug" || route.startsWith("drug:") -> "drugs"
    route == "book" || route == "pdf" || route == "epub" || route.startsWith("glb:") -> "library"
    route == "question" || route.startsWith("question:") || route == "qbank" ||
        route.startsWith("qbank:") || route == "incorrect" -> "qbank"
    route == "notes" || route == "highlights" || route == "help" -> "home"
    else -> route
}

/** Module metadata stays in the drawer; every page in that stack keeps the Modules rail lit. */
private fun isModulePage(page: SheetPage?): Boolean = when (page) {
    is SheetPage.Modules, is SheetPage.ModuleDetails, is SheetPage.ModuleGroupDetail, is SheetPage.GenericDb -> true
    else -> false
}

// ───────────── Sidebar ─────────────
/** Phone screens reused on desktop: centred, max 760dp wide. */
@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Al.TopCenter) { Box(Modifier.widthIn(max = 760.dp).fillMaxHeight()) { content() } }
}

@Composable
private fun Sidebar(
    current: String,
    labels: Boolean,
    drawer: SheetPage?,
    import: ImportController,
    go: (String) -> Unit,
    openDrawer: (SheetPage) -> Unit,
) {
    val availableRoutes = availableFeatures().map { it.route }.toSet()
    val selected = desktopNavParent(current)
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.width(if (labels) 168.dp else 56.dp).fillMaxHeight().clip(shape)
            .background(MaterialTheme.colorScheme.background).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(Modifier.padding(start = 4.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MedLogo(32.dp)
            if (labels) Text("MedOS", style = MaterialTheme.typography.titleMedium)
        }
        listOf(Feature.Home, Feature.Clinical, Feature.QBank, Feature.Library, Feature.Diseases, Feature.Glossary)
            .filter { it.route in availableRoutes }
            .forEach { f ->
                RailItem(f.icon, f.label, selected == f.route && drawer == null, labels) { go(f.route) }
            }
        HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
        listOf(Feature.Calculators, Feature.Drugs, Feature.Acls)
            .filter { it.route in availableRoutes }
            .forEach { f ->
                RailItem(f.icon, f.label, selected == f.route && drawer == null, labels) { go(f.route) }
            }
        Spacer(Modifier.weight(1f))
        // Desktop has no ongoing notification or tray icon. This is the one live surface while a
        // batch runs: closing the Import drawer never hides all progress. No foreground service,
        // no system notification, and no forced re-open when the batch finishes.
        if (ImportForeground.active) {
            val pr = import.progress
            val detail = when {
                pr != null && pr.totalFiles > 0 -> "${pr.doneFiles}/${pr.totalFiles}"
                import.batchTotal > 0 -> "${import.batchDone}/${import.batchTotal}"
                else -> pr?.stage?.takeIf { it.isNotBlank() } ?: "running"
            }
            RailItem(Lucide.Download, "Import $detail", drawer is SheetPage.Import, labels) {
                openDrawer(SheetPage.Import())
            }
        }
        RailItem(Lucide.Folder, "Modules", isModulePage(drawer), labels) { openDrawer(SheetPage.Modules(false)) }
        RailItem(Lucide.Terminal, "Logs", drawer is SheetPage.Logs, labels) { openDrawer(SheetPage.Logs(false)) }
        RailItem(Lucide.Bookmark, "Bookmarks", selected == "bookmarks" && drawer == null, labels) { go("bookmarks") }
        RailItem(Lucide.Settings, "Settings", selected == "settings" && drawer == null, labels) { go("settings") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailItem(icon: ImageVector, label: String, selected: Boolean, labels: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val item = @Composable {
        Row(
            Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp)).background(bg)
                .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, label, tint = fg, modifier = Modifier.size(20.dp))
            if (labels) Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
        }
    }
    if (labels) item() else TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState(),
    ) { item() }
}

// ───────────── Floating pills ─────────────
@Composable
private fun FloatingPill(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.shadow(12.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.35f))
            .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = content,
    )
}

@Composable
private fun TopTabs(tabs: List<TabView>, current: String, onSelect: (String) -> Unit, onClose: (TabView) -> Unit, modifier: Modifier) {
    val selected = desktopNavParent(current)
    FloatingPill(modifier) {
        tabs.forEach { t ->
            val on = t.id == current || t.id == selected
            val fg = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            Row(
                Modifier.height(28.dp).clip(RoundedCornerShape(16.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onSelect(t.id) }.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(t.icon, null, tint = fg, modifier = Modifier.size(15.dp))
                Text(t.title, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
                if (t.id != "home") Icon(Lucide.X, "Close tab", tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(13.dp).clickable { onClose(t) })
            }
        }
        DockButton(Lucide.Plus, null) { onSelect("search") }
        DockDivider()
        Row(
            Modifier.height(28.dp).clip(RoundedCornerShape(16.dp)).clickable { onSelect("search") }.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Lucide.Search, "Search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Text("Ctrl K", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DockFor(
    current: String, go: (String) -> Unit, scale: Float, onScale: (Float) -> Unit,
    calc: CalcState, data: AppData, repo: MedRepository, onPage: (SheetPage) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val share = rememberShareAction()
    when (current) {
        "home" -> {
            DockButton(Lucide.Play, "Resume", primary = true) { go("clinical") }
            DockDivider()
            DockButton(Feature.Drugs.icon, "Dosing") { go("drugs") }
            DockButton(Feature.Calculators.icon, "Calculators") { go("calculators") }
            DockButton(Feature.Acls.icon, "Emergency") { go("acls") }
        }
        "clinical" -> {
            val docs = LocalRepoData.current.documents
            val activeId = data.activeDocumentId ?: docs.firstOrNull()?.id
            // Share needs the body, so read the full topic on IO rather than the titles-only list.
            val doc by produceState<ReaderDocument?>(null, repo, activeId) {
                value = withContext(Dispatchers.IO) { activeId?.let { repo.document(it) } }
            }
            val item = doc?.let { ContentItem(it.title, Source.UpToDate, it.subtitle, route = "reader:${it.id}") }
            val bookmarked = item?.let { data.isBookmarked(it.title) } ?: false
            DockButton(Lucide.Minus, null) { onScale(scale - 0.1f) }
            Text("${(scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DockButton(Lucide.Plus, null) { onScale(scale + 0.1f) }
            DockDivider()
            DockButton(if (bookmarked) Lucide.Bookmark else Lucide.Bookmark, null, active = bookmarked) {
                item?.let { data.toggleBookmark(it) }
            }
            DockButton(Lucide.Highlighter, null, active = data.reader.highlighting) {
                data.reader.highlighting = !data.reader.highlighting
            }
            DockButton(Lucide.FileText, null) { go("notes") }
            DockButton(Lucide.Copy, null) {
                doc?.let { d ->
                    clipboard.setText(AnnotatedString(
                        listOfNotNull(d.title.takeIf { it.isNotBlank() }, d.subtitle.takeIf { it.isNotBlank() })
                            .joinToString("\n") + "\n\n" + d.sections.joinToString("\n\n") { s ->
                                listOfNotNull(s.heading.takeIf { it.isNotBlank() }, s.body.takeIf { it.isNotBlank() }).joinToString("\n")
                            },
                    ))
                }
            }
            DockButton(Lucide.Share2, null) {
                doc?.let { d ->
                    val text = buildString {
                        append(d.title); append('\n'); append(d.subtitle); append("\n\n")
                        d.sections.forEach { s -> append(s.heading); append('\n'); append(s.body); append("\n\n") }
                    }.trim()
                    share(text)
                }
            }
            DockDivider()
            DockButton(Lucide.List, "Outline") { onPage(SheetPage.ReaderTools) }
        }
        "calculators" -> {
            DockButton(Lucide.RotateCcw, "Reset") { calc.reset() }
            DockButton(Lucide.Copy, "Copy result", primary = true) { calc.resultText()?.let { clipboard.setText(AnnotatedString(it)) } }
            DockButton(Lucide.History, "History") { onPage(SheetPage.CalcResult) }
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String?, primary: Boolean = false, active: Boolean = false, onClick: () -> Unit = {}) {
    val hi = primary || active
    val fg = if (hi) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.height(36.dp).defaultMinSize(minWidth = 36.dp).clip(RoundedCornerShape(16.dp))
            .background(if (hi) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = if (label != null) 12.dp else 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = fg, modifier = Modifier.size(18.dp))
        if (label != null) Text(label, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

@Composable
private fun DockDivider() = Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(MaterialTheme.colorScheme.outlineVariant))
