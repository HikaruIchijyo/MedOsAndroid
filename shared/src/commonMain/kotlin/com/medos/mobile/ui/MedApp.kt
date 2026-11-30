package com.medos.mobile.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.PlatformBackHandler
import com.medos.mobile.HapticTick
import com.medos.mobile.applicationScope
import com.medos.mobile.exitApp
import com.medos.mobile.platformOwnsBackGesture
import com.medos.mobile.rememberHaptics
import com.medos.mobile.rememberAppIconSetter
import com.medos.mobile.rememberAppLock
import com.medos.mobile.rememberFilePicker
import com.medos.mobile.migratePackFolders
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.classify
import com.medos.mobile.ui.components.BarItem
import com.medos.mobile.ui.components.edgeSwipeBack
import com.medos.mobile.ui.components.FloatingNavBar
import com.medos.mobile.ui.components.LocalAppIcon
import com.medos.mobile.ui.components.LocalBarLift
import com.medos.mobile.ui.components.LocalTabHost
import com.medos.mobile.ui.components.LocalTextActions
import com.medos.mobile.ui.components.TextActions
import com.medos.mobile.ui.components.NavBarHeight
import com.medos.mobile.ui.components.TabHost
import com.medos.mobile.ui.components.StorageAccessBanner
import com.medos.mobile.ui.desktop.DesktopApp
import com.medos.mobile.ui.screens.*
import com.medos.mobile.ui.sheets.*
import com.medos.mobile.ui.theme.MedTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Windows at least this wide get the desktop shell (also tablets, foldables, ChromeOS, desktop JVM). */
private val DesktopBreakpoint = 840.dp

/** Long-pressing a content item forces it into its own tab, whatever the default setting is. */
val LocalOpenNewTab = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Entry point shared by Android and Desktop. Each platform passes its own [SettingsStorage]. */
@Composable
fun MedApp(storage: SettingsStorage, repo: MedRepository, packs: PackSources? = null) {
    // A restore replaces the backing data wholesale. Bumping this rebuilds the in-memory holders
    // so imported Q-Bank progress, tabs, bookmarks and settings take effect without a restart.
    val userStore = storage as? UserDataStore
    var dataRevision by remember { mutableStateOf(0) }
    val vm = remember(storage, dataRevision) { AppViewModel(storage) }
    // The nine saved-state reads are SQLite reads: the app defers them to IO and paints the shell
    // only once the restored tab bookmarks the Router will read are available.
    val data = remember(storage, dataRevision) { AppData(storage, restoreOnCreate = false) }
    var restored by remember(dataRevision) { mutableStateOf(false) }
    LaunchedEffect(data) { data.restoreAllOnIo(); restored = true }
    val settings = vm.settings
    // Logs stay human-readable by default; the structured phase trail is opt-in in Settings.
    LaunchedEffect(settings.debugLogs) { data.debugLogs = settings.debugLogs }
    val applyIcon = rememberAppIconSetter()
    val appLock = rememberAppLock()
    // First run asks for an optional local name; App lock sits in front of the whole UI when on.
    var showOnboarding by remember { mutableStateOf(!settings.onboardingDone) }
    // Delete-all-data clears the store and bumps dataRevision. The new AppViewModel then reports
    // onboardingDone=false, so bring onboarding back instead of leaving a half-empty shell on screen.
    LaunchedEffect(dataRevision) { if (!vm.settings.onboardingDone) showOnboarding = true }
    var unlocked by remember { mutableStateOf(!settings.appLock) }
    var wentBackground by remember { mutableStateOf(false) }
    LaunchedEffect(settings.appLock) { if (!settings.appLock) unlocked = true }
    // Returning from the background re-locks the app, just like the native lock screen.
    LaunchedEffect(appLock.foreground) {
        if (!appLock.foreground) {
            wentBackground = true
            // If an import is running while the app is backgrounded, remember it so the sheet can
            // say progress is continuing in the background (plan C1).
            if (ImportForeground.active) ImportForeground.runningInBackground = true
        } else if (wentBackground && settings.appLock) { unlocked = false; wentBackground = false }
    }
    // A process-lifetime scope: an import must not be cancelled by closing the Logs sheet, leaving
    // the Modules screen, or the Activity being recreated (plan C1).
    val import = remember(repo, packs, data) { ImportController(repo, packs, data, applicationScope()) }
    // The heavy lists are read once, off the main thread, and shared by every screen. The last
    // snapshot in the packs folder is painted first, so a restart shows content immediately. The
    // fingerprint is a pure read of the controller's published state — never a pack scan here.
    val repoData = remember(repo, packs, import) {
        RepoData(
            repo,
            packs?.store?.root?.let { repoSnapshotCache(it) },
            epochProvider = { import.importEpoch },
            fingerprintProvider = { import.installedFingerprint },
            packsProvider = { import.installed },
            nestedDiscovery = { packs?.store?.discoverNestedOnIo() },
        )
    }
    // Repository/RepoData diagnostics used to die in the no-op default sink. Install the bridge
    // before the first reload() below (effects run in declaration order), so a startup load is
    // visible in the phase timeline. kv/dur/out/reason/target are already bounded by the producer
    // (kv via Diagnostics.sanitizeKv); forward them unchanged. Tests and previews keep the no-op.
    DisposableEffect(repo, data) {
        repo.setDiagnosticSink { d ->
            data.logEvent(
                Diagnostics.Phase.MODULE, d.event,
                target = d.target, kv = d.kv, durMs = d.durMs,
                out = d.out, reason = d.reason,
            )
        }
        onDispose { repo.setDiagnosticSink(null) }
    }
    // One ticker for the process: report a main-thread block once, as a duration and a phase tag
    // only. No stack samples, no content, no per-tick allocation beyond the time mark.
    DisposableEffect(data) {
        MainThreadWatchdog.install(applicationScope()) { stallMs ->
            data.logEvent(
                Diagnostics.Phase.START, "main_thread_stall",
                kv = Diagnostics.sanitizeKv("stall_ms" to stallMs),
            )
        }
        onDispose { }
    }
    // Onboarding's "Import full app data" opens the system file picker directly. importPath() starts
    // exactly that one file and raises the Import sheet itself, so no intermediate scan screen is
    // involved and a folder full of other ZIPs can never be bulk-imported by accident.
    val pickImportZip = rememberFilePicker { path -> import.importPath(path) }
    var startupLogged by remember { mutableStateOf(false) }

    LaunchedEffect(settings.appIcon) { applyIcon(settings.appIcon.id) }

    // Reloads once the saved-state restore has landed, and again whenever a pack is installed or
    // removed, so an import shows up everywhere without restarting the app. All disk reads happen
    // on Dispatchers.IO; a restored tab is available before the shell builds its Router.
    LaunchedEffect(repo, repoData, restored) {
        if (!restored) return@LaunchedEffect
        // One owner for reloads. The installed latch and repository ticks only enqueue requests,
        // so a latch that flips while changes are arriving cannot start two overlapping reads. The
        // conflated channel keeps the newest request, and re-reading changes.value after each reload
        // drops ticks that landed while IO was running — one refresh per settled pack state.
        val requests = Channel<Unit>(Channel.CONFLATED)
        var seen = repo.changes.value
        var installedSettled = false
        launch {
            for (ignored in requests) {
                repoData.reload()
                // Discard requests that arrived during the reload; they are already reflected in
                // the snapshot just published. Collection resumes on Main, so no tick can slip
                // between this drain and the seen update.
                while (requests.tryReceive().isSuccess) { /* already reloaded */ }
                seen = repo.changes.value
            }
        }
        launch {
            repo.changes.collect { change ->
                if (change != seen) {
                    seen = change
                    // Ticks before the installed snapshot are remembered, not reloaded: prime()
                    // must see the real fingerprint, not the empty first-run seed.
                    if (installedSettled) requests.trySend(Unit)
                }
            }
        }
        launch {
            // The controller reads the installed list on IO (~1 s on a large install). Wait beside
            // the changes collector so the first targeted reload sees the real fingerprint; the
            // latch flip enqueues that reload immediately instead of after a serial wait. A bounded
            // timeout still falls back to a reload so a broken/first-run store cannot hold the
            // shell empty forever.
            if (packs != null && !import.installedReady) {
                withTimeoutOrNull(3_000L) {
                    snapshotFlow { import.installedReady }.first { it }
                }
            }
            installedSettled = true
            requests.trySend(Unit)
        }
    }

    // Seed diagnostics once, from what is actually installed — no invented history.
    LaunchedEffect(repoData.revision) {
        // The status scan runs after the lists now, so wait for it before claiming what is installed.
        if (repoData.revision == 0 || !repoData.statusLoaded || startupLogged) return@LaunchedEffect
        startupLogged = true
        val st = repoData.status
        if (!st.installed) {
            data.log(LogLevel.Info, "Data", "No content pack installed · the app ships no medical data")
        } else {
            val failed = st.tests.count { !it.passed }
            data.log(
                if (failed == 0) LogLevel.Info else LogLevel.Warn, "Data",
                "Pack ready · ${st.rowCount} rows · ${st.tests.size - failed}/${st.tests.size} checks passed · sha ${st.fingerprint.take(8)}",
            )
        }
    }

    // The platform shell signals once storage is reachable. Scan only — a launch must never bulk
    // import every archive in the folder; the user picks the file (or explicitly presses Import all).
    LaunchedEffect(StartupImport.requested) {
        if (StartupImport.requested) {
            StartupImport.requested = false
            // Legacy folders must be renamed before any scan reads them; a store created earlier
            // holds a stale directory list, so drop it too. Both run off the main thread.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                migratePackFolders(import.packsRoot)
                packs?.store?.invalidate()
            }
            import.scanAtStartup()
        }
    }

    // Open-with / Share-to (e.g. a qbank.zip tapped in Telegram): import exactly the staged file.
    // This lives at the app root so a zip opened while locked or during onboarding is still handled;
    // clearing the one-shot signal before the call makes a replay harmless. Both shells watch the
    // one-shot sheet request token, so never set their sheet state from here (that raced with the
    // shell's own state and could leave the import running with nothing on screen). ImportController
    // requests the sheet itself before every visible rejection or import, so the sheet is open
    // whenever the pending card has something to show. No sibling-zip scan: this path owns one file.
    LaunchedEffect(StartupImport.incomingPath) {
        val path = StartupImport.incomingPath ?: return@LaunchedEffect
        StartupImport.incomingPath = null
        import.importPath(path)
    }
    LaunchedEffect(StartupImport.incomingError) {
        val error = StartupImport.incomingError ?: return@LaunchedEffect
        StartupImport.incomingError = null
        data.log(LogLevel.Error, "Import", error)
        import.reportVisibleError(error)
    }

    // Android cannot watch a folder, so while the app is open we quietly check for packs the user
    // copied in. A changed pack list reloads the content; an unchanged one costs a manifest read and
    // writes nothing, so this is safe to leave running for the whole session. An in-flight import
    // is never disturbed: the guard lives here too, so the timer does not even start a scan that
    // would have to be dropped mid-flight (P0: the periodic check must not block or race an import).
    LaunchedEffect(import) {
        while (true) {
            delay(45_000)
            if (!import.running) import.rescan(silent = true)
        }
    }

    // The shell groups the two loaded snapshots once and shares the result. Screens, sheets and
    // feature gating all read this index; rebuilding it per call made opening the More sheet re-walk
    // every installed manifest on the UI thread.
    val installedPacks = import.installed
    val moduleIndex = remember(installedPacks, repoData.genericDbIndex) {
        classify(installedPacks, repoData.genericDbIndex)
    }
    MedTheme(settings.themeMode, settings.dynamicColor, settings.accent) {
        // One icon choice reaches every place the mark is drawn, plus the launcher (above).
        CompositionLocalProvider(
            LocalAppIcon provides settings.appIcon,
            LocalPacks provides packs,
            // The cached snapshot is the ONLY installed list composition reads. ImportController
            // refreshes it off the IO thread; no composable walks the packs folder any more.
            LocalInstalledPacks provides installedPacks,
            LocalModuleIndex provides moduleIndex,
            LocalRepoData provides repoData,
            LocalUserDataStore provides userStore,
            LocalDataRestored provides { dataRevision++ },
            LocalUiDiagnostics provides { d ->
                data.logEvent(
                    d.phase, d.event, d.target, d.kv, d.durMs, d.out, d.reason,
                )
            },
        ) {
            // Inside the provider so the features_ready count sees the same index as the shell.
            FeaturesReadyLog(data)
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                when {
                    showOnboarding -> OnboardingScreen(
                        vm,
                        // A restored content tab would make the first thing after onboarding a
                        // reader. Clear it so both exit paths land on Home; the reader is still
                        // reachable from there (or from the content the user just imported).
                        onDone = { data.clearActiveTab(); showOnboarding = false },
                        // Open the file picker immediately. Only the chosen file is imported; there
                        // is no scan step and no chance of pulling in every archive in the folder.
                        onImport = {
                            data.clearActiveTab(); showOnboarding = false
                            pickImportZip()
                        },
                    )
                    settings.appLock && !unlocked -> AppLockScreen(appLock) { unlocked = true }
                    // A single short IO wait before the first content frame: both shells read the
                    // restored active tab when they are created, so create them only after it lands.
                    !restored -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    else -> {
                        StorageAccessBanner()
                        BoxWithConstraints(Modifier.fillMaxSize().weight(1f)) {
                            if (maxWidth >= DesktopBreakpoint) DesktopApp(settings, vm, data, repo, import)
                            else PhoneApp(settings, vm, data, repo, import)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Emits one features_ready line once the first content scan has landed. The feature list is read
 * where it is already composed; only the log call moves into an effect, so the pure helper that
 * computes the list stays pure and composition never writes state.
 */
@Composable
private fun FeaturesReadyLog(data: AppData) {
    val available = availableFeatures()
    val rd = LocalRepoData.current
    var logged by remember { mutableStateOf(false) }
    LaunchedEffect(rd.revision) {
        if (logged || rd.revision == 0) return@LaunchedEffect
        logged = true
        data.logEvent(
            Diagnostics.Phase.START, "features_ready",
            kv = Diagnostics.sanitizeKv("features" to available.size),
            out = if (available.isEmpty()) Diagnostics.Out.WARN else Diagnostics.Out.OK,
            reason = if (available.isEmpty()) Diagnostics.Reason.NO_PACK else Diagnostics.Reason.PACK_READY,
        )
    }
}

/**
 * Minimal back stack (no navigation library, so the same code runs on Android and Desktop).
 *
 * Each top-level destination owns its own stack: switching tabs no longer throws away where you
 * were, so returning to a tab lands on the screen you left (and Back walks that tab's history)
 * instead of jumping to its root. Home stays the floor of every stack.
 *
 * [logNav] is a logging-only sink: every navigation/tab mutation emits one structured line, and
 * the default no-op keeps the class usable from tests without an AppData.
 */
class Router(
    start: String,
    private val logNav: (
        phase: Diagnostics.Phase, event: String, target: String,
        out: String, reason: String,
    ) -> Unit = { _, _, _, _, _ -> },
) {
    private fun emit(
        phase: Diagnostics.Phase, event: String, target: String,
        out: String = Diagnostics.Out.OK, reason: String = Diagnostics.Reason.NONE,
    ) = logNav(phase, event, Diagnostics.sanitizeRelPath(target), out, reason)

    private val stacks = LinkedHashMap<String, MutableList<String>>()
    var currentTab by mutableStateOf(if (start == "home") "home" else start)
        private set

    init {
        stacks["home"] = mutableStateListOf("home")
        if (start != "home") stacks[start] = mutableStateListOf("home", start)
    }

    private val current: MutableList<String>
        get() = stacks.getOrPut(currentTab) { mutableStateListOf("home") }

    /** Read-only view of the current tab's stack, for the shell's back handling. */
    val stack: List<String> get() = current
    val route: String get() = current.lastOrNull() ?: "home"
    val canGoBack: Boolean get() = current.size > 1

    /** Switch tab at its preserved position; a first visit starts at that tab's root. */
    fun tab(r: String) {
        val dest = if (r == "home") "home" else r
        val same = dest == currentTab
        currentTab = dest
        val s = current
        if (currentTab != "home" && s.size == 1) s.add(currentTab)
        emit(Diagnostics.Phase.TAB, "tab_switch", dest, out = if (same) Diagnostics.Out.SKIP else Diagnostics.Out.OK)
    }

    fun push(r: String) {
        val same = route == r
        if (!same) current.add(r)
        emit(Diagnostics.Phase.NAV, "route_push", r, out = if (same) Diagnostics.Out.SKIP else Diagnostics.Out.OK)
    }

    fun back() {
        val from = route
        val s = current
        val moved = s.size > 1
        if (moved) s.removeAt(s.lastIndex)
        emit(Diagnostics.Phase.NAV, "route_back", from, out = if (moved) Diagnostics.Out.OK else Diagnostics.Out.SKIP)
    }

    /**
     * A closed tab must not be resurrected by swiping back: every screen re-registers its tab from
     * its route in a LaunchedEffect, so a stale route in the stack would open the tab again. Drop
     * every occurrence of a closed tab's route from every tab, keeping Home as a floor.
     */
    fun closeTabRoute(r: String) {
        val existed = stacks.values.any { it.contains(r) }
        stacks.values.forEach { it.removeAll { route -> route == r } }
        stacks.values.filter { it.isEmpty() }.forEach { it.add("home") }
        emit(Diagnostics.Phase.TAB, "tab_close", r, out = if (existed) Diagnostics.Out.OK else Diagnostics.Out.SKIP)
    }
}

/** Detail screens that keep the floating bar (with their parent tab highlighted) and show a dock above it. */
private fun parentTab(route: String): String? = when {
    route == "reader" || route.startsWith("reader:") -> "clinical"
    route == "egfr" || route == "dose" || route.startsWith("calc:") -> "calculators"
    route == "drug" || route.startsWith("drug:") -> "drugs"
    route == "search" || route.startsWith("search:") -> "search"
    else -> null
}

@Composable
private fun PhoneApp(settings: AppSettings, vm: AppViewModel, data: AppData, repo: MedRepository, import: ImportController) {
    // Reopen the tab the last session ended on — unless the user turned that off in Navigation,
    // in which case every launch starts cleanly at Home. The logger reads the current AppData
    // through rememberUpdatedState so a restore never leaves the router holding a stale sink.
    val navData = rememberUpdatedState(data)
    val router = remember {
        val resume = if (settings.continueOnLaunch && settings.resumeScreens) data.activeTabId?.let { id -> data.tabFor(id)?.route } else null
        Router(resume ?: "home") { phase, event, target, out, reason ->
            navData.value.logEvent(phase, event, target = target, out = out, reason = reason)
        }
    }
    var sheet by remember { mutableStateOf<SheetPage?>(null) }
    // Every direct sheet write goes through one stable setter. It cancels a queued import request
    // first, so a request that arrived just before a user navigation cannot steal the page later.
    val setSheet: (SheetPage?) -> Unit = remember(import) { { p -> import.consumeSheetRequest(); sheet = p } }
    // When a sheet navigates to a full screen, remember the page it came from so the shared Back
    // handler can restore it instead of dropping the user on Home/last tab. Keyed by the exact
    // route: a Back on any other screen must not resurrect a sheet opened somewhere else.
    var sheetOrigin by remember { mutableStateOf<Pair<String, SheetPage>?>(null) }
    // Back from Home and back out of a live question block are both destructive enough to confirm:
    // a swipe can be accidental, and a half-answered block should not vanish without asking.
    var confirmExit by remember { mutableStateOf(false) }
    var confirmLeaveQuiz by remember { mutableStateOf(false) }
    // A finished block leaves freely (system/edge back and the header arrow both use navigateBack);
    // only an in-progress block still asks before discarding the session.
    var questionBlockFinished by remember { mutableStateOf(false) }
    val route = router.route
    // Navigation callbacks live below the route-change effects; keep the current route current
    // there so a Home shortcut that targets the screen already on screen can drop its one-shot
    // marker instead of leaving it for the next navigation to consume.
    val routeLatest = rememberUpdatedState(route)
    LaunchedEffect(route) {
        questionBlockFinished = false
        // An origin applies only while its route is on screen. Switching to any other screen
        // retires it, so a later Back cannot bring back a sheet from a different place.
        val origin = sheetOrigin
        if (origin != null && origin.first != route) sheetOrigin = null
    }
    val repoData = LocalRepoData.current
    val available = availableFeatures()
    val availableRoutes = available.map { it.route }.toSet()
    val pinned = settings.pinnedFeatures().filter { it.route in availableRoutes }
    val pinnedRoutes = pinned.map { it.route }
    val parent = parentTab(route)
    val focus = route == "reader" && data.reader.focusMode
    // The dock belongs to top-level tabs only. A pushed/secondary screen (reader, drug, calc,
    // settings, ...), a deep link with arguments (qbank:1:2, search:term, reader:<id>) and a Q-Bank
    // drill-down all hide it; LocalBarLift then drops to 0.dp so the floating dock owns the gap.
    // Back restores the exact pinned route, so the bar reappears by itself.
    val topLevel = Feature.fromRoute(route)?.route == route
    val inQBankDetail = data.activeQuizBankId != null || data.activeQuizSubjectId != null ||
        data.activeQuizSystemId != null || data.activeQuizQuestionId != null ||
        data.activeQuizFamily != null
    val qbankDetailRoute = route == "question" || route.startsWith("question:") ||
        route.startsWith("qbank:")
    val showBar = !focus && topLevel && !inQBankDetail && route in pinnedRoutes

    // Resolve a question route against the live banks, falling back to the path key of the recent
    // that owns it. A re-import renumbers numeric ids but not the path key, so a restored/tapped
    // route with stale ids still opens the right bank instead of pruning a valid recent (BUGFIX).
    val questionResolves: (String) -> QuizRecentResolution? = { r ->
        val banks = repoData.quizBanks
        banks.resolveLegacyQuestionRoute(r)
            ?: data.recentItems.firstOrNull { it.route == r }?.targetKey?.takeIf { it.isNotBlank() }
                ?.let { banks.resolveQuizRecent(it) }
    }

    // Validate a tapped or restored `question:` route only after the live bank list has loaded.
    // Every state write for this route — activeQuiz ids, family preselection, stale-recent removal —
    // happens here in a coroutine, never during composition, where an empty cold-start bank list
    // used to prune valid recents before the packs were read (BUGFIX). This effect runs before the
    // cleanup below, which consumes the marker once the route has taken ownership of the ids.
    LaunchedEffect(route, repoData.revision > 0) {
        if (!route.startsWith("question:") || repoData.revision == 0) return@LaunchedEffect
        val resolved = questionResolves(route)
        if (repoData.quizBanks.isNotEmpty()) {
            data.logEvent(
                Diagnostics.Phase.NAV, "route_validate", target = Diagnostics.sanitizeRelPath(route),
                kv = Diagnostics.sanitizeKv("resolved" to (resolved != null)),
                out = if (resolved != null) Diagnostics.Out.OK else Diagnostics.Out.WARN,
                reason = if (resolved != null) Diagnostics.Reason.NONE else Diagnostics.Reason.NAV_STALE_ROUTE,
            )
        }
        if (resolved != null) {
            data.qbankRoutePopulated = true
            data.activeQuizBankId = resolved.bankId
            data.activeQuizSubjectId = resolved.subjectId
            data.activeQuizQuestionId = route.removePrefix("question:").split(":").getOrNull(2)?.toIntOrNull()
        } else if (repoData.quizBanks.isNotEmpty()) {
            // Genuinely stale: live banks loaded and no match. Preselect its family and drop it.
            // The route itself is still a question detail route, so nothing clears the hint here.
            val stale = data.recentItems.firstOrNull { it.route == route }
            data.activeQuizFamily = stale?.targetKey?.let(QuizRecent::familyOf).orEmpty().ifBlank { null }
            if (stale != null) data.removeRecent(stale)
        }
    }

    // Leaving a question block through the shell (dock, tab, deep link target, etc.) bypasses
    // QBankScreen's own back handler. Clear stale Q-Bank detail state so the dock cannot be
    // hidden on the screen we land on. A plain `qbank` reached through a deep link or an explicit
    // Home shortcut carries the one-shot marker; everything else on plain `qbank` is stale.
    LaunchedEffect(route, repoData.revision > 0) {
        val populated = data.qbankRoutePopulated
        data.qbankRoutePopulated = false
        if (!qbankDetailRoute && inQBankDetail && !populated) {
            data.activeQuizBankId = null
            data.activeQuizSubjectId = null
            data.activeQuizQuestionId = null
            data.activeQuizSystemId = null
            data.activeQuizFamily = null
            data.quizMixedSubjectIds = emptySet()
        }
    }
    val activeTab = if (route in pinnedRoutes) route else parent

    // An import opens its log sheet by itself, over whatever the user is looking at. This shell
    // only takes the one-shot token: the root effects raise a fresh one on stage success OR failure,
    // and a direct navigation consumes it so no stale request can reopen the Import sheet.
    LaunchedEffect(import.sheetRequest) {
        if (import.takeSheetRequest() != null) setSheet(SheetPage.Import())
    }
    val closeSheetLatest = rememberUpdatedState<(SheetPage?) -> Unit> { p -> setSheet(p) }
    val closeSheet: (SheetPage?) -> Unit = remember { { p: SheetPage? -> closeSheetLatest.value(p) } }

    // A restored content tab can be the only entry on the stack (the app reopens the last tab at
    // startup). Back from there must close that tab and land on Home — otherwise back is disabled,
    // Android treats the press as "leave the app", and swiping back quits instead of closing the tab.
    val atTabRoot = router.stack.size == 1 && route != "home" && data.openTabs.any { it.route == route }
    val inQuestionBlock = route == "question" || route.startsWith("question:")
    val closeQuestionBlock: () -> Unit = {
        if (router.canGoBack) router.back()
        else {
            data.openTabs.firstOrNull { it.route == route }?.let { data.closeTab(it.id) }
            router.closeTabRoute(route)
        }
    }
    // A sheet has its own little back-stack (Modules -> module metadata). System/edge back must
    // step through it exactly like the sheet's own back arrow; closing the whole stack here is what
    // dropped the user on Home instead of returning to the Modules list.
    val previousSheet: (SheetPage) -> SheetPage? = { p ->
        when (p) {
            // A detail sheet opened from the full-screen Modules route has a route underneath, not
            // another sheet: Back dismisses it. Only sheets from the More stack step back to Modules.
            is SheetPage.ModuleDetails -> if (p.back) SheetPage.Modules(true) else null
            is SheetPage.ModuleGroupDetail -> if (p.back) SheetPage.Modules(true) else null
            is SheetPage.GenericDb -> if (p.back) SheetPage.Modules(true) else null
            is SheetPage.Modules -> if (p.back) SheetPage.More else null
            is SheetPage.Logs -> SheetPage.More
            SheetPage.UserData -> SheetPage.More
            else -> null
        }
    }
    val haptic = rememberHaptics()
    val navigateBack: () -> Unit = {
        if (settings.haptics) haptic(HapticTick.Selection)
        val openSheet = sheet
        when {
            // A sheet owns Back while it is open: one press steps back through its own little
            // stack (or dismisses it) without touching the route underneath.
            openSheet != null -> closeSheet(previousSheet(openSheet))
            // The sheet was dismissed to open this full screen. Back restores it and stops there:
            // one press is one action, so the route underneath is not also popped.
            sheetOrigin?.first == route -> {
                setSheet(sheetOrigin?.second)
                sheetOrigin = null
            }
            inQuestionBlock && !questionBlockFinished -> confirmLeaveQuiz = true
            router.canGoBack -> router.back()
            atTabRoot -> {
                data.openTabs.firstOrNull { it.route == route }?.let { data.closeTab(it.id) }
                router.closeTabRoute(route)
            }
            else -> confirmExit = true
        }
    }
    // Always enabled: at Home the handler shows the exit prompt instead of letting Android close
    // the Activity behind the user's back. The same prompt covers the edge-swipe gesture below.
    PlatformBackHandler(enabled = true, navigateBack)

    // Main sections are not tabs: arriving at one means no content tab is current any more.
    LaunchedEffect(route) {
        // Old versions could leave a database-browser route in a restored tab. Those screens no
        // longer exist; drop the stale tab and land on Home instead of rendering a blank frame.
        if (route.startsWith("data:") || route.startsWith("file:") || route.startsWith("table:")) {
            data.logEvent(
                Diagnostics.Phase.NAV, "route_stale", target = Diagnostics.sanitizeRelPath(route),
                out = Diagnostics.Out.WARN, reason = Diagnostics.Reason.NAV_STALE_ROUTE,
            )
            data.openTabs.filter { it.route == route }.forEach { data.closeTab(it.id) }
            router.closeTabRoute(route)
            router.tab("home")
            return@LaunchedEffect
        }
        val content = route == "reader" || route.startsWith("reader:") ||
            route == "drug" || route.startsWith("drug:") ||
            route == "egfr" || route.startsWith("calc:") ||
            route == "question" || route.startsWith("question:") || route == "book" ||
            route.startsWith("glb:")
        if (!content) data.clearActiveTab()
    }

    val tabHost = remember(data, setSheet) { TabHost({ data.openTabs.size }, { setSheet(SheetPage.OpenTabs) }) }
    // With browser tabs disabled there is no multi-tab switcher to show on the headers.
    val visibleTabHost = if (settings.browserTabs) tabHost else null

    // Stable callback identities matter: a sheet opening recomposes this shell, and a fresh lambda
    // for every screen would invalidate the whole route content. rememberUpdatedState keeps the
    // bodies current while the references handed to screens stay the same.
    val openLatest = rememberUpdatedState<(String) -> Unit> { r ->
        // A Home Q-Bank shortcut marked its ids for this navigation. If we are already on qbank no
        // route-change effect will consume the marker, so drop it here instead of letting a later
        // plain visit inherit it.
        if (r == "qbank" && routeLatest.value == "qbank") data.qbankRoutePopulated = false
        // A topic list (DDx/Pathways) asks for its reader to be pushed so Back returns to the list.
        // Consume the one-shot request here, before any tab decision, so "Always open in tab" cannot
        // turn that reader into a tab with no way back.
        val forcePush = data.forcePushNextRoute
        data.forcePushNextRoute = false
        if (!forcePush && r in availableRoutes) router.tab(r)
        else {
            // Focusing an already-open tab is always tab behaviour; a brand-new open follows the
            // setting. Like a browser, switching to an open tab starts that tab at its own root
            // instead of stacking it on top of whichever tab you were reading — Back still walks
            // the pages you visited inside a tab. Back-navigation never comes through here, so a
            // closed tab stays closed.
            val focused = !forcePush && settings.browserTabs && data.tabFor(r) != null
            data.openNextAsTab = !forcePush && (focused || (settings.browserTabs && settings.tabOpenMode == TabOpenMode.Always))
            if (focused) router.tab(r) else router.push(r)
        }
    }
    val open = remember { { r: String -> openLatest.value(r) } }
    val openNewTabLatest = rememberUpdatedState<(String) -> Unit> { r ->
        // Same marker housekeeping as a tap: no route change means no cleanup effect will consume it.
        if (r == "qbank" && routeLatest.value == "qbank") data.qbankRoutePopulated = false
        // With browser tabs off, a long-press still just opens the item in place.
        data.openNextAsTab = settings.browserTabs
        if (settings.browserTabs && r in availableRoutes) router.tab(r) else router.push(r)
    }
    val openNewTab = remember { { r: String -> openNewTabLatest.value(r) } }
    // Detail screens used to get a bare router.back(), which did nothing when the browser route was
    // the only entry on the stack — the screen looked frozen and the only way out was to kill the
    // app. Route all backs through the same guarded handler the system back button uses.
    val backLatest = rememberUpdatedState(navigateBack)
    val back: () -> Unit = remember { { backLatest.value() } }
    // The generic pack/table/file browser is gone: a module tap opens a metadata-only sheet, so
    // there is no SQLite-loading screen to get stuck and no browser-specific back handler.
    val backIfDetail: (String) -> (() -> Unit)? = { r -> if (r in pinnedRoutes) null else back }
    val onSheetLatest = rememberUpdatedState { p: SheetPage -> setSheet(p) }
    val onSheet: (SheetPage) -> Unit = remember { { p: SheetPage -> onSheetLatest.value(p) } }
    // One provider for the whole app: long-press any text to copy it, search it, highlight it or
    // add a note, without each screen having to know how those actions are wired.
    val textActions = remember(data, open) {
        TextActions(
            onSearch = { text -> open("search:$text") },
            onHighlight = { text, source, locator, start, end ->
                saveTextHighlight(data, routeLatest.value, text, source, locator, start, end)
            },
            onUnhighlight = { text, source, locator -> removeTextHighlight(data, text, source, locator) },
            onNote = { source, note -> data.addNote(source, note) },
        )
    }

    val items = pinned.map { f ->
        BarItem(f.shortLabel, f.icon, f.idleIcon, selected = sheet == null && activeTab == f.route) { setSheet(null); router.tab(f.route) }
    } + BarItem("More", Lucide.Ellipsis, Lucide.Ellipsis, selected = sheet == SheetPage.More) { setSheet(SheetPage.More) }

    CompositionLocalProvider(
        LocalBarLift provides if (showBar) NavBarHeight else 0.dp,
        LocalTabHost provides visibleTabHost,
        LocalOpenNewTab provides openNewTab,
        LocalTextActions provides textActions,
    ) {
        Box(Modifier.fillMaxSize().edgeSwipeBack(!platformOwnsBackGesture(), navigateBack)) {
            AnimatedContent(
                targetState = route, modifier = Modifier.fillMaxSize(), label = "route",
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            ) { r ->
                when {
                    // main tabs (when unpinned they behave as detail screens with a back arrow)
                    r == "home" -> HomeScreen(settings, data, repo, open, onSheet, vm::cycleTheme)
                    r == "search" || r.startsWith("search:") -> {
                        val seed = if (r.startsWith("search:")) r.removePrefix("search:") else ""
                        SearchScreen(repo, data, open, onSheet, backIfDetail(r), seed)
                    }
                    r == "library" -> LibraryScreen(repo, data, open, onSheet, backIfDetail(r))
                    r == "book" -> BookScreen(data, back, open)
                    r == "pdf" -> data.activeBook?.let { PdfReaderScreen(data, settings, vm, it, back) }
                        ?: run { BookScreen(data, back, open) }
                    r == "epub" -> data.activeBook?.let { EpubReaderScreen(data, settings, vm, it, back) }
                        ?: run { BookScreen(data, back, open) }
                    // qbank:<bankId>[:<subjectId>] lands on that bank (and subject) directly.
                    r == "qbank" || r.startsWith("qbank:") -> {
                        if (r.startsWith("qbank:")) {
                            val parts = r.removePrefix("qbank:").split(":")
                            parts.getOrNull(0)?.toIntOrNull()?.let { data.activeQuizBankId = it }
                            data.activeQuizSubjectId = parts.getOrNull(1)?.toIntOrNull()
                            data.activeQuizSystemId = null
                            data.activeQuizQuestionId = null
                        }
                        QBankScreen(repo, data, open, backIfDetail(r))
                    }
                    r == "clinical" -> ClinicalScreen(repo, data, settings, vm, { setSheet(it) }, open, backIfDetail(r))
                    r == "ddx" -> DdxScreen(repo, data, open, back)
                    r == "pathways" -> PathwaysScreen(repo, data, open, back)
                    r == "calculators" -> CalculatorsScreen(data, open, backIfDetail(r))
                    // tools and browse
                    r == "dose" -> DoseScreen(repo, back) { router.push("drug") }
                    r == "drugs" -> DrugsScreen(repo, data, open, back)
                    r == "acls" -> AclsScreen(data, repo, open, back)
                    r == "glossary" -> GlossaryScreen(repo, data, back)
                    r.startsWith("glossary:") -> GlossaryScreen(repo, data, back, r.removePrefix("glossary:"))
                    r == "diseases" -> DiseasesScreen(repo, data, open, back)
                    r == "anatomy" -> AnatomyScreen(data, backIfDetail(r) ?: back, open)
                    r == "anatomy3d" -> Anatomy3DScreen(data, open, backIfDetail(r) ?: back)
                    r == "tools" -> ToolsScreen(open, backIfDetail(r) ?: back)
                    r == "modules" -> ModulesScreen(import, onSheet, back)
                    // data:/file:/table: intentionally have no route: opening a database from a
                    // module is impossible by design. Modules show metadata; content is read by the
                    // app's own study screens (reader, drugs, glossary, Q-Bank).
                    // detail screens
                    r == "reader" -> ReaderScreen(data, settings, vm, repo, onSheet, open, back)
                    r.startsWith("reader:") -> {
                        // A search hit opens its own topic. The setter logs an actual change, so the
                        // write belongs in an effect, never in composition.
                        LaunchedEffect(r) {
                            val id = r.removePrefix("reader:")
                            data.activeDocumentId = id
                            data.logEvent(
                                Diagnostics.Phase.NAV, "reader_route",
                                target = Diagnostics.sanitizeFileName(id),
                            )
                        }
                        ReaderScreen(data, settings, vm, repo, onSheet, open, back)
                    }
                    r == "incorrect" -> IncorrectQuestionsScreen(repo, data, open, back)
                    r == "flashcards" -> FlashcardsScreen(repo, data, open, backIfDetail(r) ?: back)
                    r == "stats" -> StatsScreen(data, open, backIfDetail(r) ?: back)
                    r == "question" -> QuestionScreen(repo, data, back, { questionBlockFinished = it })
                    r.startsWith("question:") -> {
                        // question:<bankId>:<subjectId>:<questionId>. Validation and all state writes
                        // for this route live in the LaunchedEffect above; composition only chooses
                        // the screen from the current snapshot, so a cold start can't prune recents.
                        if (questionResolves(r) != null) QuestionScreen(repo, data, back, { questionBlockFinished = it })
                        else QBankScreen(repo, data, open, backIfDetail(r))
                    }
                    r.startsWith("glb:") -> {
                        // glb:<display name>|<absolute path>; '|' keeps Windows drive colons intact.
                        val parts = r.removePrefix("glb:").split("|", limit = 2)
                        if (parts.size == 2) GlbViewerScreen(parts[0], parts[1], back)
                        else if (parts[0].startsWith("/")) GlbViewerScreen(parts[0].substringAfterLast('/'), parts[0], back)
                    }
                    // A bare absolute GLB path (older callers) must still open the viewer instead of
                    // falling through to a blank screen.
                    r.startsWith("/") && (r.endsWith(".glb", true) || r.endsWith(".gltf", true)) -> {
                        GlbViewerScreen(r.substringAfterLast('/'), r, back)
                    }
                    r == "egfr" -> EgfrScreen(data, onSheet, back)
                    r == "drug" -> DrugScreen(repo, data, back, { router.push("dose") }, onSheet)
                    r.startsWith("drug:") -> DrugScreen(
                        repo, data, back, { router.push("dose") }, onSheet,
                        drugId = r.removePrefix("drug:").toIntOrNull(),
                    )
                    r.startsWith("calc:") -> {
                        val spec = CalcSpec.find(r.removePrefix("calc:"))
                        if (spec != null) GenericCalcScreen(spec, data, back) else CalculatorsScreen(data, open, back)
                    }
                    r == "convert" -> ConverterScreen(import.packsRoot, import.importFolder, backIfDetail(r) ?: back)
                    r == "logs" -> LogsScreen(data, back)
                    r == "bookmarks" -> BookmarksScreen(data, open, back)
                    r == "notes" -> NotesScreen(data, back)
                    r == "highlights" -> HighlightsScreen(data, open, back)
                    r == "help" -> HelpScreen(data, open, back)
                    // settings
                    r == "settings" -> SettingsHub(settings, back, router::push, onSheet)
                    r == "settings/data" -> DeleteAllDataSettings(data, back)
                    r == "settings/profile" -> ProfileSecuritySettings(settings, vm, back)
                    r == "settings/appearance" -> AppearanceSettings(settings, vm, back)
                    r == "settings/navigation" -> NavigationSettings(settings, vm, back)
                    r == "settings/reader-toolkit" -> ReadingSettings(settings, vm, back)
                    r == "settings/reading" -> ReadingSettings(settings, vm, back)
                    r == "settings/experience" -> ExperienceSettings(settings, vm, back)
                    r == "settings/developer" -> DeveloperSettings(settings, vm, data, back)
                    r == "settings/about" -> AboutSettings(back, router::push)
                    r == "settings/licenses" -> LicensesScreen(back)
                }
            }

            AnimatedVisibility(
                visible = showBar, modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it },
            ) { FloatingNavBar(items, settings.haptics) }

            AppSheetHost(sheet, data, settings, vm, repo, import, available.filter { it !in pinned }, onPage = closeSheet,
                // The More sheet is a launcher, not a parent: leaving it for a full screen must not
                // leave an origin behind, or Back would resurrect More over the screen just opened
                // (Modules → More → closed More → Home). Its own sheet pages still have their stack.
                onNavigate = { r, from ->
                    if (from == SheetPage.More) sheetOrigin = null
                    else if (from != null) sheetOrigin = r to from
                    open(r)
                },
                onTabClosed = { id -> router.closeTabRoute(id) })
        }

        if (confirmExit) AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("Leave MedOS?") },
            text = { Text("You are on Home. Exit closes the app; nothing is lost.") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; exitApp() }) { Text("Exit") }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false }) { Text("Stay") }
            },
        )
        if (confirmLeaveQuiz) AlertDialog(
            onDismissRequest = { confirmLeaveQuiz = false },
            title = { Text("Leave this question block?") },
            text = { Text("Answers are saved on this device. You can reopen the block from its tab later.") },
            confirmButton = {
                TextButton(onClick = { confirmLeaveQuiz = false; closeQuestionBlock() }) { Text("Leave block") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeaveQuiz = false }) { Text("Keep answering") }
            },
        )
    }
}
