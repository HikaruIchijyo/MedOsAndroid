package com.example.myapplication.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.SessionStore
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Isolated fixture: deep-link recreation must preserve the same session and draft. */
class QbankScreenStateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var prefs: SharedPreferences
    @Before fun fixture() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val suffix = "qbank-state-${java.lang.System.nanoTime()}"
        root = File(base.cacheDir, suffix).apply { mkdirs() }
        prefs = base.getSharedPreferences(suffix, Context.MODE_PRIVATE)
        context = object : ContextWrapper(base) {
            override fun getExternalFilesDir(type: String?): File = root
            override fun getFilesDir(): File = File(root, "internal").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        val file = File(root, "data/qbank/fixture/fixture.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, question TEXT, explanation TEXT, corrAns INTEGER, subId TEXT, sysId TEXT, title TEXT, questionType INTEGER, mediaName TEXT, otherMedias TEXT, parentQId INTEGER)")
            db.execSQL("INSERT INTO Questions VALUES(1,'<p>Fixture question</p>','<p>Fixture explanation</p>',2,'1','2','Fixture',1,NULL,NULL,0)")
            db.execSQL("CREATE TABLE Answers(id INTEGER PRIMARY KEY,qId INTEGER,answerId INTEGER,answerText TEXT,correctPercentage INTEGER)")
            db.execSQL("INSERT INTO Answers VALUES(1,1,1,'<p>Alpha</p>',20),(2,1,2,'<p>Beta</p>',80)")
        }
        DatabaseManager.invalidateArtifactState()
    }
    @After fun cleanup() { DatabaseManager.invalidateArtifactState(); prefs.edit().clear().commit(); root.deleteRecursively() }

    @Test(timeout = 30_000) fun rotation_of_deep_link_keeps_session_and_selected_choice() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Alpha").performClick()
        compose.waitUntil(10_000) { SessionStore.activeStudy(context)?.drafts?.get(0) == 0 }
        val before = SessionStore.activeStudy(context)!!.id
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Question 1 of 1").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(before, SessionStore.activeStudy(context)!!.id)
            assertEquals(0, SessionStore.activeStudy(context)!!.drafts[0])
            assertEquals(1, SessionStore.loadAll(context).size)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test(timeout = 30_000) fun unfolded_reference_pane_switches_with_navigator_without_changing_the_block() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(932.dp, 750.dp))) {
                CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        val blockId = SessionStore.activeStudy(context)!!.id
        compose.onNodeWithTag("qbank-navigator-pane").assertIsDisplayed()
        compose.onNodeWithText("References", substring = false).performClick()
        compose.onNodeWithTag("qbank-reference-pane").assertIsDisplayed()
        compose.onNodeWithTag("qbank-navigator-pane").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close references").performClick()
        compose.onNodeWithTag("qbank-navigator-pane").assertIsDisplayed()
        compose.onNodeWithText("References", substring = false).performClick()
        compose.onNodeWithContentDescription("Question navigator").performClick()
        compose.onNodeWithTag("qbank-navigator-pane").assertIsDisplayed()
        compose.onNodeWithTag("qbank-reference-pane").assertDoesNotExist()
        compose.onNodeWithText("Hide navigator").performClick()
        compose.onNodeWithText("References", substring = false).performClick()
        compose.onNodeWithContentDescription("Close references").performClick()
        compose.onNodeWithTag("qbank-navigator-pane").assertDoesNotExist()
        compose.runOnIdle { assertEquals(blockId, SessionStore.activeStudy(context)!!.id) }
    }

    @Test(timeout = 30_000) fun hints_toggle_is_available_before_submitting() {
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Show hints").assertIsDisplayed()
        compose.onNodeWithText("Show hints").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Hide hints").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Hide hints").assertIsDisplayed()
    }
}
