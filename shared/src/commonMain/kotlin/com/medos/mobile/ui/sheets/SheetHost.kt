package com.medos.mobile.ui.sheets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.ModuleGroup
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.pinnedFeatures
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.LocalModuleIndex
import com.medos.mobile.ui.LocalOpenNewTab
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.SheetHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every pop-up is one page. Phone: pages of a bottom sheet. Desktop: pages of the right drawer. */
sealed interface SheetPage {
    data object More : SheetPage
    data class Modules(val back: Boolean = true) : SheetPage
    /**
     * Metadata for installed module(s). Opens instead of the old pack/table/file database browser:
     * everything shown here comes from the in-memory manifest, so no SQLite file is ever opened and
     * the "can't close the database" loop cannot be reached from a module tap.
     */
    data class ModuleDetails(val packs: List<InstalledPack>, val back: Boolean = true) : SheetPage
    /**
     * The members of one group from the main-module classifier. Like ModuleDetails this is a sheet
     * page, not a browser route — no `data:`/`table:`/`file:` deep link can reach it.
     */
    data class ModuleGroupDetail(val group: ModuleGroup, val back: Boolean = true) : SheetPage
    /**
     * Metadata-only view of one discovered SQLite file. No route is registered for it: it lives on
     * the sheet stack only, so no `data:`/`table:`/`file:` browser can be reached by a deep link.
     */
    data class GenericDb(val db: GenericDbRef, val back: Boolean = true) : SheetPage
    data class Import(val back: Boolean = true) : SheetPage
    data class Logs(val back: Boolean = true) : SheetPage
    data object OpenTabs : SheetPage
    data object UserData : SheetPage
    data object ReaderTools : SheetPage
    data object ReaderDocs : SheetPage
    data object CalcResult : SheetPage
    data object DoseSheet : SheetPage
    data class Peek(val item: ContentItem, val route: String? = null) : SheetPage
}

/**
 * A real, verbatim preview for the Peek sheet, resolved from the route when the search hit's own
 * summary is blank (which it usually is). Runs on IO. Returns blank when the pack has no text, so
 * the sheet falls back to the item's own summary rather than inventing anything.
 */
private fun peekPreview(repo: MedRepository, route: String?): String {
    val r = route?.ifBlank { null } ?: return ""
    return when {
        r.startsWith("reader:") -> {
            val id = r.removePrefix("reader:")
            repo.document(id)?.sections?.asSequence()?.map { it.body }
                ?.firstOrNull { it.isNotBlank() }.orEmpty()
        }
        r.startsWith("glossary:") -> repo.glossaryDefinition(r.removePrefix("glossary:")).orEmpty()
        r.startsWith("drug:") -> {
            val id = r.removePrefix("drug:").toIntOrNull() ?: return ""
            repo.drugDetail(id)?.let { d ->
                listOfNotNull(
                    d.drugClass.takeIf { it.isNotBlank() },
                    d.rules.firstOrNull()?.notes?.takeIf { !it.isNullOrBlank() },
                ).joinToString(" · ")
            }.orEmpty()
        }
        r == "egfr" -> CalcSpec.find("eGFR (CKD-EPI)")?.subtitle
            ?: "CKD-EPI 2021 · serum creatinine, age and sex"
        r.startsWith("calc:") -> CalcSpec.find(r)?.subtitle.orEmpty()
        r.startsWith("qbank:") -> {
            val id = r.removePrefix("qbank:").split(':').firstOrNull()?.toIntOrNull()
            repo.quizBanks().firstOrNull { it.id == id }?.let { b ->
                "${b.questionCount} questions · ${b.usableSubjects.size} subjects"
            }.orEmpty()
        }
        else -> ""
    }
}

/** Everything a sheet page might need. [onNavigate] closes the sheet first, [onClose] just closes it. */
class SheetEnv(
    val data: AppData, val settings: AppSettings, val vm: AppViewModel, val repo: MedRepository,
    val import: ImportController, val unpinned: List<Feature>,
    val onPage: (SheetPage?) -> Unit, val onNavigate: (String) -> Unit, val onClose: () -> Unit,
    /** Lets the shell drop a closed tab's route from its back-stack so Back cannot reopen it. */
    val onTabClosed: (String) -> Unit = {},
    /**
     * On the phone Modules is a full screen, so metadata sheets opened from it have a route (not a
     * Modules sheet) underneath: Back on such a sheet just dismisses it. The desktop drawer still
     * keeps the sheet-stack behaviour (false).
     */
    val modulesIsRoute: Boolean = false,
)

@Composable
fun SheetPageContent(p: SheetPage, env: SheetEnv) {
    val data = env.data
    val openNewTab = LocalOpenNewTab.current
    val clipboard = LocalClipboardManager.current
    // Reuse the shell's single grouping: classifying here made opening any sheet re-walk all packs.
    val moduleIndex = LocalModuleIndex.current
    when (p) {
        SheetPage.More -> {
            // Build the sheet's inputs once per opening. The lazy list reads the counts inside its
            // own keyed item, so a new log line cannot recompose the whole sheet or its tile rows.
            // The log count itself is a per-opening snapshot: data.logs is a mutable state list and
            // reading its size inside the provider invalidated the Data item on every diagnostic
            // event (which startup emits in bursts), adding a frame to the first scroll.
            val logCount = remember(data) { data.logs.size }
            val more = remember(moduleIndex, data, env, logCount) {
                MoreSheetInfo(
                    unpinned = env.unpinned,
                    counts = {
                        MoreCounts(
                            mainModules = moduleIndex.mainModuleCount,
                            searchFeeds = moduleIndex.hidden.sumOf { it.count },
                            logCount = logCount,
                        )
                    },
                    canPin = env.settings.pinnedFeatures().size < MaxPinned,
                    onTogglePin = { route -> env.vm.togglePin(route) },
                    onNavigate = env.onNavigate,
                    onClose = env.onClose,
                    onTiming = { event, durMs ->
                        data.logEvent(Diagnostics.Phase.START, event, durMs = durMs)
                    },
                )
            }
            MoreSheet(more)
        }
        is SheetPage.Modules -> ModulesSheet(
            env.import, moduleIndex, p.back,
            onBack = { if (p.back) env.onPage(SheetPage.More) else env.onClose() },
            onOpenGroup = { group -> env.onPage(SheetPage.ModuleGroupDetail(group, p.back)) },
            // A module tap never navigates to a DB route — it pushes a metadata-only sheet on this
            // same sheet stack. Back returns to Modules; close dismisses everything.
            onOpenPack = { packs -> env.onPage(SheetPage.ModuleDetails(packs, p.back)) },
            onOpenDb = { db -> env.onPage(SheetPage.GenericDb(db, p.back)) },
            onClose = env.onClose,
        )
        is SheetPage.ModuleDetails -> {
            val backToModules: () -> Unit =
                if (env.modulesIsRoute && !p.back) env.onClose else { { env.onPage(SheetPage.Modules(p.back)) } }
            ModuleDetailsSheet(p.packs, onBack = backToModules, onClose = env.onClose)
        }
        is SheetPage.ModuleGroupDetail -> {
            val backToModules: () -> Unit =
                if (env.modulesIsRoute && !p.back) env.onClose else { { env.onPage(SheetPage.Modules(p.back)) } }
            ModuleGroupDetailSheet(
                env.import, p.group,
                onBack = backToModules,
                onClose = env.onClose,
                onOpenPack = { packs -> env.onPage(SheetPage.ModuleDetails(packs, p.back)) },
                onOpenDb = { db -> env.onPage(SheetPage.GenericDb(db, p.back)) },
            )
        }
        is SheetPage.GenericDb -> {
            // Section link reuses the existing module-group sheet — no new route is introduced.
            val section = dbSection(p.db)
            val sectionGroup = moduleIndex.groups.firstOrNull { it.kind == section }
            val backToModules: () -> Unit =
                if (env.modulesIsRoute && !p.back) env.onClose else { { env.onPage(SheetPage.Modules(p.back)) } }
            GenericDbDetailSheet(
                p.db,
                onBack = backToModules,
                onClose = env.onClose,
                onOpenSection = sectionGroup?.let { g -> { env.onPage(SheetPage.ModuleGroupDetail(g, p.back)) } },
            )
        }
        is SheetPage.Import -> ImportSheet(env.import, onClose = env.onClose)
        is SheetPage.Logs -> LogsSheet(
            data.displayLogs(), p.back, onBack = { env.onPage(SheetPage.More) }, onClear = { data.clearLogs() },
            onCopy = { clipboard.setText(AnnotatedString(data.logsAsText())) },
        )
        SheetPage.UserData -> UserDataSheet(data, onBack = { env.onPage(SheetPage.More) }, onClose = env.onClose)
        SheetPage.OpenTabs -> OpenTabsSheet(
            data.openTabs, data.activeTabId,
            onSelect = { t -> data.activateTab(t.id); env.onNavigate(t.route) },
            onClose = { t ->
                val wasActive = data.activeTabId == t.id
                val i = data.openTabs.indexOfFirst { it.id == t.id }
                data.closeTab(t.id)
                env.onTabClosed(t.id)
                // Closing the tab you are looking at lands on the one to its right, else the one to
                // its left, else Home: never on a blank screen.
                if (wasActive) {
                    val next = data.openTabs.getOrNull(i) ?: data.openTabs.getOrNull(i - 1)
                    if (next != null) { data.activateTab(next.id); env.onNavigate(next.route) }
                    else env.onNavigate("home")
                }
            },
            onCloseAll = { data.closeAllTabs(); env.onNavigate("home") },
            onCloseOthers = {
                data.activeTabId?.let { id ->
                    data.closeOtherTabs(id).forEach { env.onTabClosed(it.id) }
                }
            },
            onNew = { env.onNavigate("search") },
            onCloseSheet = env.onClose,
        )
        SheetPage.ReaderTools -> {
            // The outline needs the document's sections, which only the full read has: the cached
            // allDocuments() list carries titles. Load it off the main thread.
            val repo = env.repo
            val doc by produceState<ReaderDocument?>(null, repo, data.activeDocumentId) {
                value = withContext(Dispatchers.IO) {
                    data.activeDocumentId?.let { repo.document(it) } ?: repo.allDocuments().firstOrNull()
                }
            }
            ReaderToolsSheet(doc, data.reader, env.settings, env.vm, env.onClose)
        }
        SheetPage.ReaderDocs -> ReaderDocsSheet(
            LocalRepoData.current.documents, data.activeDocumentId,
            // Switching happens in place, like changing tabs: no back-stack of every topic visited.
            onPick = { id -> data.activeDocumentId = id; env.onClose() },
            onClose = env.onClose,
        )
        SheetPage.CalcResult -> CalcResultSheet(data.calc, data.calcHistory, onNote = data::saveCalcToHistory, onClear = data::clearCalcHistory, onClose = env.onClose)
        SheetPage.DoseSheet -> DoseSheet(env.repo, onOpenMonograph = { env.onNavigate("drug") }, onClose = env.onClose)
        is SheetPage.Peek -> {
            // Saving really saves: the sheet used to flip a local flag and log "Saved" while the
            // Bookmarks screen stayed empty. The route travels with the item so reopening it lands
            // on the same topic, drug or calculator instead of a generic screen.
            val item = remember(p.item, p.route) { p.item.copy(route = p.route ?: p.item.route) }
            val saved = data.bookmarks.any { it.title == item.title && it.source == item.source }
            // Search hits rarely carry a summary. Resolve the same route the Open button uses to
            // its real source text, off the main thread, so the peek shows something substantive.
            val preview by produceState("", p.route, item.route) {
                value = withContext(Dispatchers.IO) { peekPreview(env.repo, p.route ?: item.route) }
            }
            QuickPeekSheet(
                item, emptyList(), preview = preview,
                onOpen = { env.onNavigate(item.route.ifBlank { if (item.source == Source.Drugs) "drug" else if (item.source == Source.Calculators) "egfr" else "reader" }) },
                onOpenNewTab = { openNewTab(item.route.ifBlank { if (item.source == Source.Drugs) "drug" else if (item.source == Source.Calculators) "egfr" else "reader" }) },
                onOpenRelated = { r -> env.onPage(SheetPage.Peek(r)) },
                onSave = { data.toggleBookmark(item) }, saved = saved,
                onClose = env.onClose,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheetHost(page: SheetPage?, data: AppData, settings: AppSettings, vm: AppViewModel, repo: MedRepository, import: ImportController, unpinned: List<Feature>, onPage: (SheetPage?) -> Unit, onNavigate: (String, SheetPage?) -> Unit, onTabClosed: (String) -> Unit = {}) {
    if (page == null) return
    // Every sheet opens part-way and can be dragged up or down to dismiss. This keeps the page
    // underneath visible while you read a table, a module's metadata or the import log, and gives
    // the same gesture everywhere instead of a few sheets that refuse to move.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val scope = rememberCoroutineScope()
    // Clearing the sheet must be synchronous with navigation. The old animated `close { navigate }`
    // left `sheet` set for the duration of the hide animation, so the first Back/X on the screen
    // that opened (a pack browser, a table) was swallowed by the sheet branch and the route never
    // popped — the "can't exit the database" loop. Drop the sheet first, then navigate; the sheet
    // disappearing instantly is a fair trade for a back stack that always works.
    val hide: () -> Unit = remember(state, scope) { { scope.launch { state.hide() }; Unit } }
    // A fresh SheetEnv on every recomposition invalidated MoreSheet's memoised info and rebuilt its
    // tile rows on the first scroll. Keep the env (and its lambdas) stable for the life of the sheet;
    // rememberUpdatedState keeps callbacks pointing at the latest caller without breaking identity.
    val onPageLatest = rememberUpdatedState(onPage)
    val onNavigateLatest = rememberUpdatedState(onNavigate)
    val onTabClosedLatest = rememberUpdatedState(onTabClosed)
    val env = remember(
        data, settings, vm, repo, import, unpinned, page, hide,
        onPageLatest, onNavigateLatest, onTabClosedLatest,
    ) {
        SheetEnv(
            data, settings, vm, repo, import, unpinned, { p -> onPageLatest.value(p) },
            onNavigate = { r -> onPageLatest.value(null); onNavigateLatest.value(r, page) },
            onClose = { onPageLatest.value(null); hide() },
            onTabClosed = { id -> onTabClosedLatest.value(id) },
            modulesIsRoute = true,
        )
    }

    ModalBottomSheet(
        onDismissRequest = { onPage(null) }, sheetState = state,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp,
        dragHandle = { SheetHandle() },
    ) {
        AnimatedContent(
            targetState = page, modifier = Modifier.fillMaxWidth(), label = "sheetPage",
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
        ) { p -> SheetPageContent(p, env) }
    }
}
