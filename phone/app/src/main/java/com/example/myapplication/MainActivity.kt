package com.example.myapplication

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.DataImporter
import com.example.myapplication.data.SearchSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.myapplication.ui.BottomNavItem
import com.example.myapplication.ui.Screen
import com.example.myapplication.ui.HomeScreen
import com.example.myapplication.ui.ClinicalScreen
import com.example.myapplication.ui.QbankScreen
import com.example.myapplication.ui.FirstAidScreen
import com.example.myapplication.ui.CalculatorsScreen
import com.example.myapplication.ui.LibraryScreen
import com.example.myapplication.ui.AclsScreen
import com.example.myapplication.ui.GlossaryBottomSheet
import com.example.myapplication.ui.resolveFirstAidBookPath
import com.example.myapplication.ui.theme.*
import java.io.File
import java.util.Locale

@Composable
internal fun AccountTheme(content: @Composable (Boolean, () -> Unit) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("medos_prefs", Context.MODE_PRIVATE) }
    var dark by remember(context) { mutableStateOf(prefs.getBoolean("dark_theme", true)) }
    MyApplicationTheme(darkTheme = dark) {
        content(dark) {
            dark = !dark
            prefs.edit().putBoolean("dark_theme", dark).apply()
        }
    }
}

class MainActivity : ComponentActivity() {
    private val TAG = "MainActivity"
    // Text a user selected in another app (or our own reader) via the system
    // "Search MedOS" text-selection action; consumed once to open global search.
    private val pendingSearch = androidx.compose.runtime.mutableStateOf<String?>(null)
    // A .zip opened in a file manager or shared from another app; consumed once.
    private val pendingImport = androidx.compose.runtime.mutableStateOf<String?>(null)
    // Survives recreation so an already-confirmed share is not offered a second time.
    private val consumedImportUris = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumedImportUris.clear()
        savedInstanceState?.getStringArrayList(KEY_CONSUMED_IMPORTS)?.let { consumedImportUris += it }
        pendingSearch.value = extractIncomingSearch(intent)
        pendingImport.value = extractIncomingImport(intent)
        setContent {
            com.example.myapplication.ui.CompanionAccountHost {
              val context = LocalContext.current
              AccountTheme { isDarkTheme, toggleTheme ->
                var dbCheckTrigger by remember { mutableStateOf(0) }
                val databasesExist by produceState<Boolean?>(initialValue = null, dbCheckTrigger) {
                    value = withContext(Dispatchers.IO) { checkDatabasesExist(context) }
                }

                if (databasesExist == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text("MedOS", style = MaterialTheme.typography.headlineMedium)
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                } else if (databasesExist == false) {
                    val dataDir = DatabaseManager.getDataDir(context).absolutePath
                    SetupGuideScreen(
                        dataDirPath = dataDir,
                        onRetry = { dbCheckTrigger++ },
                        pendingImportUri = pendingImport.value,
                        onConsumePendingImport = ::consumePendingImport,
                    )
                } else {
                    MedOSAppMain(
                        isDarkTheme     = isDarkTheme,
                        onToggleTheme   = toggleTheme,
                        pendingSearch          = pendingSearch.value,
                        onConsumePendingSearch = { pendingSearch.value = null },
                        pendingImportUri       = pendingImport.value,
                        onConsumePendingImport = ::consumePendingImport,
                    )
                }
              }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingSearch(intent)?.let { pendingSearch.value = it }
        // A fresh share is a new request even if it points at the same previously consumed URI.
        val fresh = incomingImportUri(intent)?.toString()?.let { raw ->
            IncomingImportRequest.resolve(intent.action, raw, intent.type)
        }
        if (fresh != null) {
            consumedImportUris.remove(fresh)
            extractIncomingImport(intent, consumedUris = emptySet())?.let { pendingImport.value = it }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_CONSUMED_IMPORTS, ArrayList(consumedImportUris))
    }

    // Selected text or medos://search?q=... enters one guarded navigation path.
    private fun extractIncomingSearch(intent: Intent?): String? {
        val deepLinkQuery = intent?.data?.takeIf { uri ->
            intent.action == Intent.ACTION_VIEW &&
                uri.scheme.equals("medos", ignoreCase = true) &&
                uri.host.equals("search", ignoreCase = true)
        }?.let { uri -> uri.getQueryParameter("q") ?: uri.getQueryParameter("query") }
        return IncomingSearchRequest.resolve(
            action = intent?.action,
            processText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString(),
            deepLinkQuery = deepLinkQuery,
        )
    }

    private fun incomingImportUri(intent: Intent?): Uri? = when (intent?.action) {
        // ACTION_SEND carries a single stream in EXTRA_STREAM; ACTION_VIEW puts it in data.
        Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        else -> intent?.data
    }

    // External .zip intents keep read access only while the grant is persisted. A file:// URI or
    // a provider that does not allow persistence still works for this session; failure is benign.
    private fun extractIncomingImport(
        intent: Intent?,
        consumedUris: Set<String> = consumedImportUris,
    ): String? {
        val incomingUri = incomingImportUri(intent)
        val raw = IncomingImportRequest.resolve(
            action = intent?.action,
            data = incomingUri?.toString(),
            streamType = intent?.type,
            consumedUris = consumedUris,
        ) ?: return null
        runCatching {
            incomingUri?.let { uri ->
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }.onFailure { Log.w(TAG, "Could not persist import permission", it) }
        return raw
    }

    /** Marks a shown import as handled and clears the URI so recreation cannot resurface it. */
    private fun consumePendingImport() {
        val uri = pendingImport.value ?: return
        consumedImportUris += uri
        clearIncomingImportUri(intent, uri)
        pendingImport.value = null
    }

    private fun clearIncomingImportUri(intent: Intent?, uri: String) {
        if (intent == null || incomingImportUri(intent)?.toString() != uri) return
        if (intent.action == Intent.ACTION_SEND) {
            intent.removeExtra(Intent.EXTRA_STREAM)
        } else {
            intent.data = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Closing all database connections.")
        DatabaseManager.closeAll()
    }

    companion object {
        private const val KEY_CONSUMED_IMPORTS = "medos_consumed_import_uris"
    }

    private fun checkDatabasesExist(context: Context): Boolean {
        return DatabaseManager.hasInstalledContent(context)
    }
}

internal fun shouldShowPrimaryNavigation(readerImmersive: Boolean, aclsCodeRunning: Boolean, qbankActive: Boolean = false): Boolean =
    !readerImmersive && !aclsCodeRunning && !qbankActive

internal data class MainNavigationState(
    val currentScreen: Screen = Screen.Home,
    val screenHistory: List<Screen> = emptyList(),
) {
    fun navigateTo(screen: Screen): MainNavigationState = if (screen == currentScreen) {
        this
    } else {
        copy(currentScreen = screen, screenHistory = screenHistory + currentScreen)
    }

    fun replaceCurrent(screen: Screen): MainNavigationState = copy(currentScreen = screen)

    fun navigateBack(): MainNavigationState = screenHistory.lastOrNull()?.let { previous ->
        copy(currentScreen = previous, screenHistory = screenHistory.dropLast(1))
    } ?: MainNavigationState()

    fun savedNames(): List<String> = listOf(currentScreen.name) + screenHistory.map(Screen::name)

    companion object {
        fun restore(names: List<String>): MainNavigationState {
            val current = names.firstOrNull()?.let(::screenFromName) ?: Screen.Home
            val history = names.drop(1).mapNotNull(::screenFromName)
            return MainNavigationState(current, history)
        }

        val Saver = listSaver<MainNavigationState, String>(
            save = { state -> state.savedNames() },
            restore = { values -> restore(values) },
        )

        private fun screenFromName(name: String): Screen? =
            Screen.entries.firstOrNull { it.name == name }
    }
}

@Stable
internal class MainReaderTargets(
    ambossDocId: String? = null,
    utdTopicId: String? = null,
    drugId: String? = null,
    qbankQuestionId: String? = null,
    calculatorId: String? = null,
    firstAidHeadingId: String? = null,
    libraryBookPath: String? = null,
    libraryPage: Int? = null,
    uworldLibraryDocId: String? = null,
    diseaseTarget: String? = null,
    activeGlossaryTerm: String? = null,
) {
    var ambossDocId by mutableStateOf(ambossDocId)
    var utdTopicId by mutableStateOf(utdTopicId)
    var drugId by mutableStateOf(drugId)
    var qbankQuestionId by mutableStateOf(qbankQuestionId)
    var calculatorId by mutableStateOf(calculatorId)
    var firstAidHeadingId by mutableStateOf(firstAidHeadingId)
    var libraryBookPath by mutableStateOf(libraryBookPath)
    var libraryPage by mutableStateOf(libraryPage)
    var uworldLibraryDocId by mutableStateOf(uworldLibraryDocId)
    var diseaseTarget by mutableStateOf(diseaseTarget)
    var activeGlossaryTerm by mutableStateOf(activeGlossaryTerm)

    fun selectClinical(source: SearchSource, id: String) {
        if (source !in setOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS)) return
        ambossDocId = id.takeIf { source == SearchSource.AMBOSS }
        utdTopicId = id.takeIf { source == SearchSource.UTD }
        drugId = id.takeIf { source == SearchSource.DRUGS }
    }

    /** The child copied this request into its saveable selection state. */
    fun acknowledgeCalculatorOpened() {
        calculatorId = null
    }

    fun clear() {
        ambossDocId = null
        utdTopicId = null
        drugId = null
        qbankQuestionId = null
        calculatorId = null
        firstAidHeadingId = null
        libraryBookPath = null
        libraryPage = null
        uworldLibraryDocId = null
        diseaseTarget = null
        activeGlossaryTerm = null
    }

    fun savedValues(): List<Any> = listOf(
        ambossDocId.orEmpty(),
        utdTopicId.orEmpty(),
        drugId.orEmpty(),
        qbankQuestionId.orEmpty(),
        calculatorId.orEmpty(),
        firstAidHeadingId.orEmpty(),
        libraryBookPath.orEmpty(),
        libraryPage ?: -1,
        uworldLibraryDocId.orEmpty(),
        diseaseTarget.orEmpty(),
        activeGlossaryTerm.orEmpty(),
    )

    companion object {
        fun restore(values: List<Any>): MainReaderTargets = MainReaderTargets(
            ambossDocId = values.stringOrNull(0),
            utdTopicId = values.stringOrNull(1),
            drugId = values.stringOrNull(2),
            qbankQuestionId = values.stringOrNull(3),
            calculatorId = values.stringOrNull(4),
            firstAidHeadingId = values.stringOrNull(5),
            libraryBookPath = values.stringOrNull(6),
            libraryPage = (values.getOrNull(7) as? Int)?.takeIf { it >= 0 },
            uworldLibraryDocId = values.stringOrNull(8),
            diseaseTarget = values.stringOrNull(9),
            activeGlossaryTerm = values.stringOrNull(10),
        )

        val Saver = listSaver<MainReaderTargets, Any>(
            save = { targets -> targets.savedValues() },
            restore = { values -> restore(values) },
        )

        private fun List<Any>.stringOrNull(index: Int): String? =
            (getOrNull(index) as? String)?.takeIf(String::isNotEmpty)
    }
}

internal fun mainNavigationItems(wide: Boolean): List<BottomNavItem> = buildList {
    add(BottomNavItem.Home)
    add(BottomNavItem.Search)
    add(BottomNavItem.Qbank)
    add(BottomNavItem.Clinical)
    add(BottomNavItem.More)
}

private val MORE_DESTINATIONS = setOf(
    Screen.More,
    Screen.FirstAid,
    Screen.Library,
    Screen.Storage,
    Screen.Emergency,
    Screen.Calculators,
    Screen.UworldLibrary,
    Screen.Diseases,
)

internal fun isMainNavigationItemSelected(
    item: BottomNavItem,
    currentScreen: Screen,
    compact: Boolean,
): Boolean = if (item.screen == Screen.More) {
    currentScreen in MORE_DESTINATIONS
} else {
    currentScreen == item.screen
}

internal object IncomingSearchRequest {
    fun resolve(
        action: String?,
        processText: String?,
        deepLinkQuery: String?,
    ): String? {
        val raw = when (action) {
            Intent.ACTION_PROCESS_TEXT -> processText
            Intent.ACTION_VIEW -> deepLinkQuery
            else -> null
        }
        return raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 }
    }
}

/**
 * Pure intake rule for external .zip imports. Kept Android-free so VIEW/SEND parsing is unit
 * tested without a Uri; the Activity only converts the accepted string back into a Uri.
 */
internal object IncomingImportRequest {
    private const val VIEW = "android.intent.action.VIEW"
    private const val SEND = "android.intent.action.SEND"
    private val ZIP_MIME_TYPES = setOf(
        "application/zip",
        "application/x-zip-compressed",
    )
    private val ALLOWED_SCHEMES = setOf("content", "file")

    fun resolve(
        action: String?,
        data: String?,
        streamType: String?,
        consumedUris: Set<String> = emptySet(),
    ): String? {
        if (action != VIEW && action != SEND) return null
        val raw = data?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val scheme = raw.lowercase(Locale.ROOT).substringBefore(':', "")
        if (scheme !in ALLOWED_SCHEMES) return null
        val name = raw.substringBefore('?').substringBefore('#')
        val hasZipName = name.endsWith(".zip", ignoreCase = true)
        val type = streamType?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val accepted = when {
            type in ZIP_MIME_TYPES -> true
            type == "application/octet-stream" -> hasZipName
            else -> hasZipName
        }
        return raw.takeIf { accepted && it !in consumedUris }
    }
}

internal data class GuardedSearchState(
    val queuedQuery: String? = null,
    val confirmationVisible: Boolean = false,
)

internal data class GuardedSearchTransition(
    val state: GuardedSearchState,
    val openQuery: String? = null,
)

/** Pure state transitions for search requests that arrive while a code owns navigation. */
internal object GuardedSearchNavigation {
    fun receive(
        state: GuardedSearchState,
        rawQuery: String?,
        aclsCodeRunning: Boolean,
    ): GuardedSearchTransition {
        val query = rawQuery?.trim()?.takeIf(String::isNotEmpty)
            ?: return GuardedSearchTransition(state)
        return if (aclsCodeRunning) {
            GuardedSearchTransition(GuardedSearchState(query, confirmationVisible = true))
        } else {
            GuardedSearchTransition(GuardedSearchState(), openQuery = query)
        }
    }

    fun keepCode(state: GuardedSearchState): GuardedSearchState =
        state.copy(confirmationVisible = false)

    fun leaveAndOpen(state: GuardedSearchState): GuardedSearchTransition =
        GuardedSearchTransition(GuardedSearchState(), openQuery = state.queuedQuery)

    fun onRunningChanged(
        state: GuardedSearchState,
        aclsCodeRunning: Boolean,
    ): GuardedSearchTransition = if (!aclsCodeRunning && state.queuedQuery != null) {
        GuardedSearchTransition(GuardedSearchState(), openQuery = state.queuedQuery)
    } else {
        GuardedSearchTransition(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MedOSAppMain(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    pendingSearch: String? = null,
    onConsumePendingSearch: () -> Unit = {},
    pendingImportUri: String? = null,
    onConsumePendingImport: () -> Unit = {},
) {
    val context = LocalContext.current
    var navigationState by rememberSaveable(stateSaver = MainNavigationState.Saver) {
        mutableStateOf(MainNavigationState())
    }
    val currentScreen = navigationState.currentScreen
    val activeScreen by rememberUpdatedState(currentScreen)
    var showContentPasswords by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    val moreSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Reader focus belongs to this destination, survives resizes, and hides primary navigation.
    var readerImmersive by remember(currentScreen) { mutableStateOf(false) }
    // A live ACLS code owns navigation so a tab tap cannot bypass its leave guard.
    var aclsCodeRunning by remember { mutableStateOf(false) }
    var qbankActive by remember { mutableStateOf(false) }
    var qbankLeaveGuard by remember { mutableStateOf<((() -> Unit) -> Unit)?>(null) }
    var showSync by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var externalImportUri by remember { mutableStateOf<Uri?>(null) }
    var externalImportConfirmed by remember { mutableStateOf(false) }
    var importInProgress by remember { mutableStateOf(false) }

    fun closeImportDialog() {
        showImportDialog = false
        externalImportUri = null
        externalImportConfirmed = false
    }

    fun requestNavigation(action: () -> Unit) {
        val guard = qbankLeaveGuard
        if (currentScreen == Screen.Qbank && guard != null) guard(action) else action()
    }

    // ── Deep-link targets ─────────────────────────────────────────────────────
    val readerTargets = rememberSaveable(saver = MainReaderTargets.Saver) {
        MainReaderTargets()
    }
    var guardedSearchState          by remember { mutableStateOf(GuardedSearchState()) }
    // Hoisted outside AnimatedContent so query, live results, and list position survive readers.
    val searchUiState = rememberSaveable(saver = com.example.myapplication.ui.SearchUiState.Saver) {
        com.example.myapplication.ui.SearchUiState()
    }

    fun navigateTo(screen: Screen) {
        navigationState = navigationState.navigateTo(screen)
    }

    fun navigateBack() {
        readerImmersive = false
        navigationState = navigationState.navigateBack()
    }

    fun openSearch(query: String) {
        requestNavigation {
        searchUiState.openGlobalQuery(query)
        navigateTo(Screen.Search)
        }
    }

    // Predictive back / edge swipe now unwinds overlays and screen history instead of
    // finishing the Activity from every top-level destination.
    BackHandler(
        enabled = showMoreSheet || readerTargets.activeGlossaryTerm != null ||
            readerImmersive || currentScreen != Screen.Home || navigationState.screenHistory.isNotEmpty()
    ) {
        when {
            showMoreSheet -> showMoreSheet = false
            readerTargets.activeGlossaryTerm != null -> readerTargets.activeGlossaryTerm = null
            readerImmersive -> readerImmersive = false
            else -> navigateBack()
        }
    }

    // Incoming search requests are retained locally before the Activity intent is consumed.
    // A live code keeps ownership of navigation until the user explicitly leaves or ends it.
    LaunchedEffect(pendingSearch) {
        if (pendingSearch != null) {
            val transition = GuardedSearchNavigation.receive(
                state = guardedSearchState,
                rawQuery = pendingSearch,
                aclsCodeRunning = aclsCodeRunning,
            )
            guardedSearchState = transition.state
            transition.openQuery?.let(::openSearch)
            onConsumePendingSearch()
        }
    }

    // An external .zip opens a confirmation dialog; it never hijacks the current screen.
    LaunchedEffect(pendingImportUri) {
        val raw = pendingImportUri ?: return@LaunchedEffect
        externalImportUri = runCatching { Uri.parse(raw) }.getOrNull()
        externalImportConfirmed = false
        onConsumePendingImport()
        showImportDialog = true
    }

    LaunchedEffect(aclsCodeRunning) {
        val transition = GuardedSearchNavigation.onRunningChanged(guardedSearchState, aclsCodeRunning)
        guardedSearchState = transition.state
        transition.openQuery?.let(::openSearch)
    }

    // Theme-aware colours
    val navBg     = if (isDarkTheme) DarkSurface       else LightSurface
    val navBorder = if (isDarkTheme) BorderColor        else BorderColorLight
    val textSec   = if (isDarkTheme) TextSecondary      else TextSecondaryLight
    val bg        = if (isDarkTheme) DarkBg             else LightBg

    // ── URL handler (links inside WebViews) ───────────────────────────────────
    val handleLinkClicked: (String) -> Unit = { url ->
        requestNavigation {
        Log.d("MainActivity", "Link clicked: $url")
        val clean = Uri.decode(url.trim())
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
        try {
            when {
                clean.contains("amboss.com") || clean.startsWith("amboss://") || (clean.contains("/article/") && !clean.contains("uptodate")) -> {
                    val id = Regex("""(?:amboss://|[?&](?:doc|id)=|/article/)(\d+)""", RegexOption.IGNORE_CASE)
                        .find(clean)?.groupValues?.getOrNull(1)
                    if (!id.isNullOrEmpty()) {
                        readerTargets.selectClinical(SearchSource.AMBOSS, id)
                        navigateTo(Screen.Clinical)
                    }
                }
                clean.contains("uptodate.com") || clean.startsWith("uptodate://") || clean.contains("/topic/") -> {
                    val id = Regex("""(?:uptodate://|[?&](?:topicId|topic_id|topic|t|id)=|/topic/)(\d+)""", RegexOption.IGNORE_CASE)
                        .find(clean)?.groupValues?.getOrNull(1)
                    if (!id.isNullOrEmpty()) {
                        val anchor = clean.substringAfter('#', "").takeIf { it.isNotBlank() }
                        readerTargets.selectClinical(SearchSource.UTD, id + (anchor?.let { "#$it" } ?: ""))
                        navigateTo(Screen.Clinical)
                    }
                }
                clean.startsWith("drugs://") || clean.contains("/drug/") -> {
                    val id = Regex("""(?:drugs?://|[?&]id=|/drug/)(\d+)""", RegexOption.IGNORE_CASE)
                        .find(clean)?.groupValues?.getOrNull(1)
                    if (!id.isNullOrEmpty()) {
                        readerTargets.selectClinical(SearchSource.DRUGS, id)
                        navigateTo(Screen.Clinical)
                    }
                }
                clean.startsWith("uworld://") -> {
                    val id = Regex("""uworld://(\d+)""", RegexOption.IGNORE_CASE)
                        .find(clean)?.groupValues?.getOrNull(1)
                    if (!id.isNullOrEmpty()) {
                        readerTargets.uworldLibraryDocId = id
                        navigateTo(Screen.UworldLibrary)
                    }
                }
                clean.startsWith("qbank://") || clean.contains("/question/") -> {
                    val id = if (clean.startsWith("qbank://")) clean.removePrefix("qbank://").substringBefore('?').trim('/')
                        else clean.substringAfter("/question/").substringBefore('?').trim('/')
                    if (id.isNotEmpty()) { readerTargets.qbankQuestionId = id; navigateTo(Screen.Qbank) }
                }
                clean.startsWith("calc://") || clean.contains("/calculators") -> {
                    readerTargets.calculatorId = com.example.myapplication.data.CalculatorCatalogIds.normalize(
                        clean.substringAfter("calc://").substringAfter("calc=").substringAfter("q=")
                    )
                    navigateTo(Screen.Calculators)
                }
                clean.startsWith("firstaid://") || clean.contains("/first-aid/") -> {
                    val id = clean.substringAfterLast('/').substringAfter("firstaid://").substringBefore('?')
                    if (id.isNotBlank()) { readerTargets.firstAidHeadingId = id; navigateTo(Screen.FirstAid) }
                }
                clean.startsWith("book://") -> {
                    readerTargets.libraryBookPath = clean.removePrefix("book://").substringBefore("?").substringBefore("#")
                    readerTargets.libraryPage = Regex("""[?#&]page=(\d+)""").find(clean)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    navigateTo(Screen.Library)
                }
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error parsing link: $url", e)
        }
        }
    }

    // ── Navigate to search result ─────────────────────────────────────────────
    val navigateToSearchResult: (SearchSource, String) -> Unit = { source, id ->
        requestNavigation {
        when (source) {
            SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS -> {
                readerTargets.selectClinical(source, id)
                navigateTo(Screen.Clinical)
            }
            SearchSource.QBANK -> { readerTargets.qbankQuestionId = id; navigateTo(Screen.Qbank) }
            SearchSource.UWORLD_LIB -> { readerTargets.uworldLibraryDocId = id; navigateTo(Screen.UworldLibrary) }
            SearchSource.CALC -> { readerTargets.calculatorId = id; navigateTo(Screen.Calculators) }
            SearchSource.FIRSTAID -> { readerTargets.firstAidHeadingId = id; navigateTo(Screen.FirstAid) }
            SearchSource.DISEASES -> { readerTargets.diseaseTarget = id; navigateTo(Screen.Diseases) }
            SearchSource.BOOKS   -> {
                readerTargets.libraryBookPath = id.substringBefore("?").substringBefore("#")
                readerTargets.libraryPage = Regex("""[?#&]page=(\d+)""").find(id)?.groupValues?.getOrNull(1)?.toIntOrNull()
                navigateTo(Screen.Library)
            }
        }
        }
    }

    // ── Tab selection (clears all deep-links) ─────────────────────────────────
    val onTabSelected = { screen: Screen ->
        requestNavigation {
        readerTargets.clear()
        readerImmersive = false
        navigationState = MainNavigationState(currentScreen = screen)
        }
    }

    // ── Adaptive navigation destinations (shared by bottom bar + rail) ─────────
    val primaryAccent = MaterialTheme.colorScheme.primary
    fun accentFor(screen: Screen): Color = primaryAccent
    val onNavClick: (BottomNavItem) -> Unit = { item ->
        if (item.screen == Screen.More) showMoreSheet = true else onTabSelected(item.screen)
    }

    // Screen content + glossary overlay, shared between the compact (bottom-bar) and
    // wide (navigation-rail) layouts. On expanded widths the content is centred and
    // width-capped so articles/cards don't stretch across an ultrawide window.
    val appBody: @Composable (Modifier, Boolean) -> Unit = { contentModifier, expanded ->
        Box(modifier = contentModifier.background(bg)) {
            val contentSlot = if (expanded && currentScreen != Screen.Qbank)
                Modifier.fillMaxHeight().widthIn(max = 1100.dp).align(Alignment.TopCenter)
            else
                Modifier.fillMaxSize()
            AnimatedContent(targetState = currentScreen, label = "screen", modifier = contentSlot) { screen ->
                when (screen) {
                    Screen.Home -> HomeScreen(
                        onNavigateToItem = navigateToSearchResult,
                        onNavigateToTab  = onTabSelected,
                        onToggleTheme    = onToggleTheme,
                        isDarkTheme      = isDarkTheme,
                        onOpenSearch     = { openSearch("") },
                        onOpenSync       = { showSync = true },
                        modifier         = Modifier.fillMaxSize()
                    )
                    Screen.Search -> com.example.myapplication.ui.SearchScreen(
                        state                = searchUiState,
                        onNavigateToItem = navigateToSearchResult,
                        modifier         = Modifier.fillMaxSize()
                    )
                    Screen.Clinical -> ClinicalScreen(
                        initialUtdTopicId = readerTargets.utdTopicId,
                        initialAmbossDocId = readerTargets.ambossDocId,
                        initialDrugId = readerTargets.drugId,
                        onTermClicked = { term -> readerTargets.activeGlossaryTerm = term },
                        onLinkClicked      = handleLinkClicked,
                        onImmersiveChange  = { if (activeScreen == Screen.Clinical) readerImmersive = it },
                        modifier           = Modifier.fillMaxSize()
                    )
                    Screen.Calculators -> CalculatorsScreen(
                        modifier = Modifier.fillMaxSize(),
                        initialCalculatorId = readerTargets.calculatorId,
                        onClearInitialId = readerTargets::acknowledgeCalculatorOpened,
                    )
                    Screen.Qbank -> QbankScreen(
                        initialQuestionId = readerTargets.qbankQuestionId,
                        onInitialQuestionConsumed = { readerTargets.qbankQuestionId = null },
                        onTermClicked = { term -> readerTargets.activeGlossaryTerm = term },
                        onLinkClicked = handleLinkClicked,
                        onActiveChange = { qbankActive = it },
                        onLeaveGuardChange = { qbankLeaveGuard = it },
                        modifier          = Modifier.fillMaxSize()
                    )
                    Screen.FirstAid -> FirstAidScreen(
                        initialHeadingId = readerTargets.firstAidHeadingId,
                        onBack = {
                            navigationState = navigationState.replaceCurrent(Screen.Library)
                        },
                        onLinkClicked    = handleLinkClicked,
                        onOpenPdf        = { bookPath, page ->
                            readerTargets.libraryBookPath = bookPath
                                ?: resolveFirstAidBookPath(context, null)
                            readerTargets.libraryPage = page
                            navigateTo(Screen.Library)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    Screen.Library -> LibraryScreen(
                        initialBookPath = readerTargets.libraryBookPath,
                        initialPage = readerTargets.libraryPage,
                        onOpenFirstAid = {
                            navigationState = navigationState.replaceCurrent(Screen.FirstAid)
                        },
                        onManageStorage = {
                            navigationState = navigationState.replaceCurrent(Screen.Storage)
                        },
                        onSearchMedOS   = { term ->
                            openSearch(term)
                        },
                        onImmersiveChange = { if (activeScreen == Screen.Library) readerImmersive = it },
                        modifier        = Modifier.fillMaxSize()
                    )
                    Screen.Storage -> com.example.myapplication.ui.StorageScreen(
                        modifier = Modifier.fillMaxSize()
                    )
                    Screen.UworldLibrary -> com.example.myapplication.ui.UworldLibraryScreen(
                        initialDocId = readerTargets.uworldLibraryDocId,
                        onTermClicked = { term -> readerTargets.activeGlossaryTerm = term },
                        onLinkClicked = handleLinkClicked,
                        onReaderActiveChange = { if (activeScreen == Screen.UworldLibrary) readerImmersive = it },
                        modifier      = Modifier.fillMaxSize()
                    )
                    Screen.Diseases -> com.example.myapplication.ui.DiseaseScreen(
                        target = readerTargets.diseaseTarget,
                        onBack = {
                            navigationState = navigationState.replaceCurrent(Screen.Search)
                        },
                        onTermClicked = { term -> readerTargets.activeGlossaryTerm = term },
                        onLinkClicked = handleLinkClicked,
                        onReaderActiveChange = { if (activeScreen == Screen.Diseases) readerImmersive = it },
                        modifier      = Modifier.fillMaxSize()
                    )
                    Screen.Emergency -> AclsScreen(
                        onRunningStateChange = { aclsCodeRunning = it },
                        modifier = Modifier.fillMaxSize()
                    )
                    Screen.More -> HomeScreen(
                        onNavigateToItem = navigateToSearchResult,
                        onNavigateToTab  = onTabSelected,
                        onToggleTheme    = onToggleTheme,
                        isDarkTheme      = isDarkTheme,
                        modifier         = Modifier.fillMaxSize()
                    )
                }
            }

            // ── Glossary bottom sheet overlay ─────────────────────────────────
            val term = readerTargets.activeGlossaryTerm
            if (term != null) {
                GlossaryBottomSheet(
                    term             = term,
                    onDismissRequest = { readerTargets.activeGlossaryTerm = null },
                    onConceptLinkClicked = { source, id ->
                        requestNavigation {
                        readerTargets.activeGlossaryTerm = null
                        when (source.lowercase()) {
                            "amboss" -> {
                                readerTargets.selectClinical(SearchSource.AMBOSS, id)
                                navigationState = navigationState.replaceCurrent(Screen.Clinical)
                            }
                            "utd", "uptodate" -> {
                                readerTargets.selectClinical(SearchSource.UTD, id)
                                navigationState = navigationState.replaceCurrent(Screen.Clinical)
                            }
                            "drugs" -> {
                                readerTargets.selectClinical(SearchSource.DRUGS, id)
                                navigationState = navigationState.replaceCurrent(Screen.Clinical)
                            }
                            "qbank" -> {
                                readerTargets.qbankQuestionId = id
                                navigationState = navigationState.replaceCurrent(Screen.Qbank)
                            }
                            "firstaid", "first_aid" -> {
                                readerTargets.firstAidHeadingId = id
                                navigationState = navigationState.replaceCurrent(Screen.FirstAid)
                            }
                        }
                        }
                    }
                )
            }
        }
    }

    // ── Adaptive shell: rail + two-pane-ready content on ≥600dp, bottom bar below ──
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val expanded = maxWidth >= 840.dp
        val navItems = mainNavigationItems(wide)
        val showPrimaryNavigation = shouldShowPrimaryNavigation(readerImmersive, aclsCodeRunning, qbankActive)
        // Keep the content in the same Scaffold subcomposition and Row across
        // breakpoints. Moving it between a Row and Scaffold loses reader state.
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!wide && showPrimaryNavigation) NavigationBar(
                    containerColor = navBg,
                    tonalElevation = 0.dp,
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                ) {
                    navItems.forEach { item ->
                        val selected = isMainNavigationItemSelected(
                            item = item,
                            currentScreen = currentScreen,
                            compact = true,
                        )
                        val accent = accentFor(item.screen)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { onNavClick(item) },
                            modifier = Modifier.semantics { contentDescription = item.title },
                            icon = {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.icon,
                                    contentDescription = null,
                                    tint = if (selected) accent else textSec
                                )
                            },
                            label = {
                                Text(
                                    text = item.title,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) accent else textSec
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = accent.copy(alpha = 0.15f))
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier.fillMaxSize().background(bg)
                    .padding(innerPadding).consumeWindowInsets(innerPadding)
            ) {
                if (wide && showPrimaryNavigation) NavigationRail(
                    containerColor = navBg,
                    windowInsets = WindowInsets(0.dp),
                    modifier = Modifier.fillMaxHeight().verticalScroll(rememberScrollState())
                ) {
                    Spacer(Modifier.height(8.dp))
                    navItems.forEach { item ->
                        val selected = isMainNavigationItemSelected(
                            item = item,
                            currentScreen = currentScreen,
                            compact = false,
                        )
                        val accent = accentFor(item.screen)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { onNavClick(item) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.icon,
                                    contentDescription = item.title,
                                    tint = if (selected) accent else textSec
                                )
                            },
                            label = {
                                Text(
                                    text = item.title,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) accent else textSec
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(indicatorColor = accent.copy(alpha = 0.15f))
                        )
                    }
                }
                appBody(Modifier.weight(1f).fillMaxHeight(), expanded)
            }
        }
    }

    // ── "More" bottom sheet ───────────────────────────────────────────────────
    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState       = moreSheetState,
            containerColor   = navBg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "More",
                    color      = if (isDarkTheme) OnDarkBg else OnLightBg,
                    fontSize   = 20.sp,
                    fontWeight = FontWeight.Black,
                    modifier   = Modifier.padding(bottom = 6.dp)
                )

                // Theme toggle shortcut at top of More sheet
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isDarkTheme) DarkSurfaceVariant else LightSurfaceVariant
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier          = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            null,
                            tint = if (isDarkTheme) MedOrange else MedPurple
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (isDarkTheme) "Switch to Light Mode" else "Switch to Dark Mode",
                                color      = if (isDarkTheme) OnDarkSurface else OnLightSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize   = 15.sp
                            )
                            Text("Tap to toggle app theme", color = textSec, fontSize = 12.sp)
                        }
                        Switch(
                            checked         = !isDarkTheme,
                            onCheckedChange = { onToggleTheme() },
                            colors          = SwitchDefaults.colors(
                                checkedThumbColor  = MedPurple,
                                checkedTrackColor  = MedPurple.copy(alpha = 0.35f)
                            )
                        )
                    }
                }

                // Reader text size — applies to every article reader (UTD, AMBOSS, QBank…)
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isDarkTheme) DarkSurfaceVariant else LightSurfaceVariant
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val readerZoom = com.example.myapplication.data.ReaderPrefs.textZoom
                    Row(
                        modifier          = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FormatSize, null, tint = MedCyan)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Reader text size",
                                color      = if (isDarkTheme) OnDarkSurface else OnLightSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize   = 15.sp
                            )
                            Text("Applies to all articles & explanations", color = textSec, fontSize = 12.sp)
                        }
                        IconButton(
                            enabled = readerZoom > com.example.myapplication.data.ReaderPrefs.MIN_ZOOM,
                            onClick = {
                                com.example.myapplication.data.ReaderPrefs.setTextZoom(
                                    context, readerZoom - com.example.myapplication.data.ReaderPrefs.STEP
                                )
                            }
                        ) { Text("A−", color = MedCyan, fontWeight = FontWeight.Black, fontSize = 15.sp) }
                        Text(
                            "$readerZoom%",
                            color = if (isDarkTheme) OnDarkSurface else OnLightSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            enabled = readerZoom < com.example.myapplication.data.ReaderPrefs.MAX_ZOOM,
                            onClick = {
                                com.example.myapplication.data.ReaderPrefs.setTextZoom(
                                    context, readerZoom + com.example.myapplication.data.ReaderPrefs.STEP
                                )
                            }
                        ) { Text("A+", color = MedCyan, fontWeight = FontWeight.Black, fontSize = 17.sp) }
                    }
                }

                MoreSheetItem(
                    title = "Calculators",
                    subtitle = "Clinical calculators and reference tools",
                    icon = Icons.Default.Calculate,
                    color = primaryAccent,
                    isDark = isDarkTheme,
                ) {
                    showMoreSheet = false
                    onTabSelected(Screen.Calculators)
                }
                MoreSheetItem("Content passwords", "Manage passwords for encrypted items on this device", Icons.Default.Lock, primaryAccent, isDarkTheme) {
                    showMoreSheet = false
                    showContentPasswords = true
                }
                MoreSheetItem("Laptop connection", "Pair your phone and check the desktop connection", Icons.Default.Devices, primaryAccent, isDarkTheme) {
                    showMoreSheet = false
                    showSync = true
                }
                MoreSheetItem(
                    title    = "Emergency · ACLS",
                    subtitle = "Walkable resuscitation algorithms + live code mode",
                    icon     = Icons.Default.Emergency,
                    color    = MedRed,
                    isDark   = isDarkTheme
                ) {
                    showMoreSheet = false
                    onTabSelected(Screen.Emergency)
                }
                MoreSheetItem(
                    title    = "Library",
                    subtitle = "Books, First Aid & downloads",
                    icon     = Icons.Default.LibraryBooks,
                    color    = MedCyan,
                    isDark   = isDarkTheme
                ) {
                    showMoreSheet = false
                    onTabSelected(Screen.Library)
                }
                MoreSheetItem(
                    title    = "Manage Storage",
                    subtitle = "Offload content, download books from desktop",
                    icon     = Icons.Default.Storage,
                    color    = MedTeal,
                    isDark   = isDarkTheme
                ) {
                    showMoreSheet = false
                    onTabSelected(Screen.Storage)
                }
                MoreSheetItem(
                    title    = "Import data (.zip)",
                    subtitle = "Install a MedOS bundle or MingMing pack from this phone",
                    icon     = Icons.Default.UploadFile,
                    color    = MedTeal,
                    isDark   = isDarkTheme
                ) {
                    showMoreSheet = false
                    externalImportUri = null
                    externalImportConfirmed = false
                    showImportDialog = true
                }
                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }

    if (showContentPasswords) com.example.myapplication.ui.ContentPasswordsDialog { showContentPasswords = false }
    if (showSync) com.example.myapplication.ui.SyncDialog(onDismiss = { showSync = false })

    if (showImportDialog) {
        val awaitingExternalImport = externalImportUri != null && !externalImportConfirmed
        AlertDialog(
            onDismissRequest = { if (!importInProgress) closeImportDialog() },
            title = { Text("Import data (.zip)") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        if (awaitingExternalImport) {
                            "Import “${externalImportUri?.lastPathSegment ?: "this zip"}” from the app that shared it? " +
                                "Only the folders carried by the zip are replaced."
                        } else {
                            "Choose a MedOS data bundle or MingMing pack zip from this phone. " +
                                "Only the folders carried by the zip are replaced."
                        },
                        color = textSec,
                        fontSize = 14.sp
                    )
                    if (!awaitingExternalImport) {
                        ImportDataControls(
                            initialUri = externalImportUri.takeIf { externalImportConfirmed },
                            onImported = { closeImportDialog() },
                            onImportingChanged = { importInProgress = it },
                        )
                    }
                }
            },
            dismissButton = {
                if (awaitingExternalImport) {
                    TextButton(onClick = { closeImportDialog() }) { Text("Cancel") }
                }
            },
            confirmButton = {
                if (awaitingExternalImport) {
                    TextButton(onClick = { externalImportConfirmed = true }) { Text("Import") }
                } else {
                    TextButton(
                        enabled = !importInProgress,
                        onClick = { closeImportDialog() },
                    ) { Text("Close") }
                }
            },
        )
    }

    if (guardedSearchState.confirmationVisible) {
        AlertDialog(
            onDismissRequest = {
                guardedSearchState = GuardedSearchNavigation.keepCode(guardedSearchState)
            },
            title = { Text("Leave active code to search?") },
            text = {
                Text(
                    "The code remains saved, but audible reminders, voice logging, the metronome, " +
                        "and the active notification stop until you resume.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val transition = GuardedSearchNavigation.leaveAndOpen(guardedSearchState)
                    guardedSearchState = transition.state
                    transition.openQuery?.let(::openSearch)
                }) { Text("Leave and search") }
            },
            dismissButton = {
                TextButton(onClick = {
                    guardedSearchState = GuardedSearchNavigation.keepCode(guardedSearchState)
                }) { Text("Keep code") }
            },
        )
    }
}

@Composable
private fun MoreSheetItem(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val surfaceVar = if (isDark) DarkSurfaceVariant else LightSurfaceVariant
    val textPri    = if (isDark) OnDarkSurface     else OnLightSurface
    val textSec    = if (isDark) TextSecondary     else TextSecondaryLight

    Card(
        onClick = onClick,
        colors  = CardDefaults.cardColors(containerColor = surfaceVar),
        shape   = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier          = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(12.dp)) {
                Icon(icon, null, tint = color, modifier = Modifier.padding(10.dp).size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title,    color = textPri, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(subtitle, color = textSec, fontSize = 12.sp)
            }
            Icon(Icons.Default.ChevronRight, null, tint = textSec)
        }
    }
}

/** Shared setup/dialog import control. Owns only import state, not navigation. */
@Composable
internal fun ImportDataControls(
    onImported: () -> Unit,
    modifier: Modifier = Modifier,
    initialUri: Uri? = null,
    onImportingChanged: (Boolean) -> Unit = {},
    buttonLabel: String = "Choose .zip file",
    showTip: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imported by rememberUpdatedState(onImported)
    val importingChanged by rememberUpdatedState(onImportingChanged)
    var importing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<DataImporter.Progress?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    fun startImport(uri: Uri) {
        if (importing) return
        importError = null
        importing = true
        importingChanged(true)
        progress = null
        scope.launch {
            val result = DataImporter.importZip(context, uri) { p -> progress = p }
            importing = false
            importingChanged(false)
            result.onSuccess { imported() }
                .onFailure { importError = it.message ?: "Import failed." }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) startImport(uri)
    }

    LaunchedEffect(initialUri) {
        initialUri?.let(::startImport)
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (importing) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MedTeal,
            )
            Text(
                "Importing data…",
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Text(
                "${progress?.files ?: 0} files · ${"%,.0f".format((progress?.bytes ?: 0L) / 1048576.0)} MB",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
            )
            Text(
                "This takes a few minutes — keep MedOS open.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        } else {
            Button(
                onClick = {
                    picker.launch(
                        arrayOf(
                            "application/zip",
                            "application/x-zip-compressed",
                            "application/octet-stream",
                            "*/*",
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = MedTeal),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.UploadFile, null, tint = Color.Black)
                Spacer(Modifier.width(8.dp))
                Text(buttonLabel, color = Color.Black, fontWeight = FontWeight.Bold)
            }
            if (showTip) {
                Text(
                    "Tip: connect by USB, choose “File transfer”, and drag the zip into the phone's Download folder first.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            importError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun SetupGuideScreen(
    dataDirPath: String,
    onRetry: () -> Unit,
    pendingImportUri: String? = null,
    onConsumePendingImport: () -> Unit = {},
) {
    var initialImportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingExternalImportUri by remember { mutableStateOf<Uri?>(null) }
    var showConnection by remember { mutableStateOf(false) }

    // A .zip shared into the app while setup is showing needs the same explicit confirmation
    // as the main screen. Keep the parsed Uri locally so consuming the Activity intent cannot
    // cancel it, and pass it to ImportDataControls only after the user confirms.
    LaunchedEffect(pendingImportUri) {
        val raw = pendingImportUri ?: return@LaunchedEffect
        pendingExternalImportUri = runCatching { Uri.parse(raw) }.getOrNull()
        onConsumePendingImport()
    }

    Box(
        modifier        = Modifier.fillMaxSize().background(DarkBg).padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        ) {
            Text("MedOS Offline Setup", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MedTeal)

            Text(
                "No clinical data yet. Import a MedOS data bundle or MingMing pack zip " +
                    "that you copied to this phone.",
                fontSize = 14.sp, color = OnDarkSurface, textAlign = TextAlign.Center
            )
            com.example.myapplication.ui.ContentPasswordAction()
            OutlinedButton(onClick = { showConnection = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Connect to desktop")
            }
            ImportDataControls(
                modifier = Modifier.fillMaxWidth(),
                initialUri = initialImportUri,
                onImported = onRetry,
                buttonLabel = "Import data (.zip)",
                showTip = true,
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Advanced (PC / adb):", fontWeight = FontWeight.Bold, color = MedPurple, fontSize = 12.sp)
                    Text(dataDirPath, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = OnDarkBg)
                    Text("or run  phone/tools/pack_phone.ps1 -Mode adb", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = TextSecondary)
                }
            }
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant)
            ) {
                Text("Retry / I've already loaded data", color = OnDarkSurface)
            }
        }
    }
    if (pendingExternalImportUri != null) {
        AlertDialog(
            onDismissRequest = { pendingExternalImportUri = null },
            title = { Text("Import data (.zip)") },
            text = {
                Text(
                    "Import “${pendingExternalImportUri?.lastPathSegment ?: "this zip"}” from the app that shared it? " +
                        "Only the folders carried by the zip are replaced.",
                    color = OnDarkSurface,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    initialImportUri = pendingExternalImportUri
                    pendingExternalImportUri = null
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalImportUri = null }) { Text("Cancel") }
            },
        )
    }
    if (showConnection) com.example.myapplication.ui.SyncDialog(onDismiss = { showConnection = false })
}
