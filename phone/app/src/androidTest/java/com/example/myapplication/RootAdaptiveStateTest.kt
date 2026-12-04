package com.example.myapplication

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.RecentsStore
import com.example.myapplication.data.SearchSource
import com.example.myapplication.ui.SearchTestTags
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.io.File
import java.util.Collections
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated content roots; never open or change the installed medical pack. */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class RootAdaptiveStateTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var fixtureRoot: File
    private lateinit var fixtureContext: IsolatedContext
    private var showApp by mutableStateOf(true)

    @Before
    fun setUp() {
        val unique = "root-adaptive-${java.lang.System.nanoTime()}"
        fixtureRoot = File(compose.activity.cacheDir, unique).apply { mkdirs() }
        fixtureContext = IsolatedContext(compose.activity, fixtureRoot, unique)
        DatabaseManager.invalidateArtifactState()
    }

    @After
    fun tearDown() {
        // Dispose readers and their effects before invalidating handles or removing fixtures.
        compose.runOnIdle { showApp = false }
        compose.waitForIdle()
        DatabaseManager.invalidateArtifactState()
        fixtureContext.clearPreferences()
        fixtureRoot.deleteRecursively()
    }

    @Test
    fun drug_query_and_selected_clinical_source_survive_both_rail_breakpoint_crossings() {
        var windowSize by mutableStateOf(DpSize(400.dp, 800.dp))
        val query = "adaptive-private-query"
        compose.setContent {
            if (showApp) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(windowSize)) {
                    CompositionLocalProvider(LocalContext provides fixtureContext) {
                        MyApplicationTheme(darkTheme = true) {
                            MedOSAppMain(isDarkTheme = true, themeMode = com.example.myapplication.data.ThemeMode.Dark, onThemeModeChange = {})
                        }
                    }
                }
            }
        }

        compose.onNodeWithContentDescription("Clinical").performClick()
        compose.onNodeWithTag("clinical-tab-drugs").performClick()
        compose.onNodeWithText("Drug reference").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput(query)
        // ForcedSize scales content density, while the real keyboard keeps its
        // physical height. Remove that external inset before testing resize state.
        compose.runOnIdle {
            WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
        compose.waitUntil(5_000) {
            val insets = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
            insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime()) &&
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom == 0
        }
        assertDrugState(query, windowSize)

        compose.runOnIdle { windowSize = DpSize(900.dp, 800.dp) }
        assertDrugState(query, windowSize)

        compose.runOnIdle { windowSize = DpSize(400.dp, 800.dp) }
        assertDrugState(query, windowSize)
    }

    @Test
    fun reader_focus_survives_resize_and_search_restores_primary_navigation() {
        val topicId = 731
        val recentTitle = "Isolated reader navigation fixture"
        val contentFile = File(fixtureContext.getExternalFilesDir(null), "data/uptodate/utd_content.db")
        contentFile.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(contentFile, null).use { database ->
            database.execSQL("CREATE TABLE topic_content(id INTEGER PRIMARY KEY, content TEXT NOT NULL)")
            database.execSQL(
                "INSERT INTO topic_content(id, content) VALUES (?, ?)",
                arrayOf(topicId, """{"bodyHtml":"<h2 id='fixture'>Reader fixture</h2><p>Isolated article body.</p>"}"""),
            )
        }
        RecentsStore.record(fixtureContext, SearchSource.UTD, topicId.toString(), recentTitle)

        var windowSize by mutableStateOf(DpSize(400.dp, 800.dp))
        var incomingSearch by mutableStateOf<String?>(null)
        val query = "root-reader-search-query"
        compose.setContent {
            if (showApp) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(windowSize)) {
                    CompositionLocalProvider(LocalContext provides fixtureContext) {
                        MyApplicationTheme(darkTheme = true) {
                            MedOSAppMain(
                                isDarkTheme = true,
                                themeMode = com.example.myapplication.data.ThemeMode.Dark,
                                onThemeModeChange = {},
                                pendingSearch = incomingSearch,
                                onConsumePendingSearch = { incomingSearch = null },
                            )
                        }
                    }
                }
            }
        }

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Continue reading"))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(recentTitle).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(recentTitle).performClick()
        // The loaded article's native chrome confirms that the real reader opened.
        // Its default title is used because this fixture intentionally needs no index DB.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("UpToDate Topic").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("UpToDate Topic").assertIsDisplayed()
        primaryNavigationItem("Home").assertDoesNotExist()

        compose.runOnIdle { windowSize = DpSize(900.dp, 800.dp) }
        compose.onNodeWithText("UpToDate Topic").assertIsDisplayed()
        primaryNavigationItem("Home").assertDoesNotExist()

        // Exercise the Activity's incoming-search contract while the reader owns focus.
        compose.runOnIdle { incomingSearch = query }
        compose.onNodeWithTag(SearchTestTags.Query).assertTextEquals(query)
        primaryNavigationItem("Search").assertIsSelected()
        primaryNavigationItem("Home").assertIsDisplayed()

        compose.runOnIdle { windowSize = DpSize(400.dp, 800.dp) }
        compose.onNodeWithTag(SearchTestTags.Query).assertTextEquals(query)
        primaryNavigationItem("Search").assertIsSelected()
        primaryNavigationItem("Home").assertIsDisplayed().performClick()
        primaryNavigationItem("Home").assertIsSelected()
        compose.onNodeWithText("Your study, in one place.").assertIsDisplayed()
    }

    // The rail clears its icon's description in the merged tree when it has a label.
    // Match the labeled selectable item, which owns both selection and click semantics.
    private fun primaryNavigationItem(title: String) =
        compose.onNode(hasText(title) and isSelectable())

    private fun assertDrugState(query: String, requestedSize: DpSize) {
        try {
            compose.onNodeWithTag("clinical-tab-drugs").assertIsSelected()
            compose.onNodeWithText("Drug reference").assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertTextEquals(query)
        } catch (failure: AssertionError) {
            val root = compose.activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(root)
            val metrics = compose.activity.resources.displayMetrics
            val titleBounds = runCatching {
                val node = compose.onNodeWithText("Drug reference").fetchSemanticsNode()
                "title boundsInRoot=${node.boundsInRoot}; boundsInWindow=${node.boundsInWindow}"
            }.getOrElse { "title unavailable: ${it.message}" }
            val queryState = runCatching { compose.onNode(hasSetTextAction()).printToString() }
                .getOrElse { "query unavailable: ${it.message}" }
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString() }
                .getOrElse { "tree unavailable: ${it.message}" }
            throw AssertionError(
                "ROOT_ADAPTIVE_DIAGNOSTIC requested=$requestedSize; " +
                    "window=${root.width}x${root.height}; density=${metrics.density}; " +
                    "imeVisible=${insets?.isVisible(WindowInsetsCompat.Type.ime())}; " +
                    "imeInsets=${insets?.getInsets(WindowInsetsCompat.Type.ime())}; " +
                    "systemInsets=${insets?.getInsets(WindowInsetsCompat.Type.systemBars())}\n" +
                    "$titleBounds\n$queryState\n$tree",
                failure,
            )
        }
    }

    private class IsolatedContext(
        base: Context,
        private val root: File,
        private val preferencePrefix: String,
    ) : ContextWrapper(base) {
        private val preferenceNames = Collections.synchronizedSet(mutableSetOf<String>())

        override fun getApplicationContext(): Context = this
        override fun getExternalFilesDir(type: String?): File =
            File(root, "external").apply { mkdirs() }
        override fun getFilesDir(): File = File(root, "internal").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = "$preferencePrefix-$name"
            preferenceNames.add(isolatedName)
            return baseContext.getSharedPreferences(isolatedName, mode)
        }

        fun clearPreferences() {
            synchronized(preferenceNames) {
                preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
            }
        }
    }
}
