package com.example.myapplication.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.DatabaseManager
import com.example.myapplication.data.SessionStore
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Isolated fixture: the Q-Bank home lists families, family banks open to detail, and the
 * detail/start/quiz flows react predictably. Deep-link recreation must preserve the same session
 * and draft.
 */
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
        createBank("fixture", 12) { id ->
            val subject = if (id == 12) "9" else "1"
            if (id == 1) {
                "INSERT INTO Questions VALUES(1,'<p>Fixture question</p>','<p>Fixture explanation</p>',2,'1','2','Fixture',1,NULL,NULL,0)"
            } else {
                "INSERT INTO Questions VALUES($id,'<p>Fixture question $id</p>','<p>Fixture explanation $id</p>',0,'$subject','2','Fixture $id',1,NULL,NULL,0)"
            }
        }
        createBank("fixture-extra", 3)
        createBank("widebank", 25)
        DatabaseManager.invalidateArtifactState()
    }

    @After fun cleanup() { DatabaseManager.invalidateArtifactState(); prefs.edit().clear().commit(); root.deleteRecursively() }

    /**
     * Creates one installed bank with [questions] questions. Question 1 keeps the two answer
     * choices the deep-link tests click; every question belongs to Cardiology/Cardiovascular
     * except the last in "fixture", which is Neurology.
     */
    private fun createBank(id: String, questions: Int, insertRow: ((Int) -> String)? = null) {
        val file = File(root, "data/qbank/$id/$id.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, question TEXT, explanation TEXT, corrAns INTEGER, subId TEXT, sysId TEXT, title TEXT, questionType INTEGER, mediaName TEXT, otherMedias TEXT, parentQId INTEGER)")
            for (questionId in 1..questions) {
                val sql = insertRow?.invoke(questionId)
                    ?: "INSERT INTO Questions VALUES($questionId,'<p>Question $questionId</p>','<p>Explanation $questionId</p>',0,'1','2','Question $questionId',1,NULL,NULL,0)"
                db.execSQL(sql)
            }
            db.execSQL("CREATE TABLE Answers(id INTEGER PRIMARY KEY,qId INTEGER,answerId INTEGER,answerText TEXT,correctPercentage INTEGER)")
            db.execSQL("INSERT INTO Answers VALUES(1,1,1,'<p>Alpha</p>',20),(2,1,2,'<p>Beta</p>',80)")
            db.execSQL("CREATE TABLE Subjects(id INTEGER PRIMARY KEY,name TEXT,count INTEGER)")
            db.execSQL("INSERT INTO Subjects VALUES(1,'Cardiology',$questions),(9,'Neurology',1)")
            db.execSQL("CREATE TABLE Systems(id INTEGER PRIMARY KEY,name TEXT,count INTEGER)")
            db.execSQL("INSERT INTO Systems VALUES(2,'Cardiovascular',$questions)")
        }
    }

    /** Leaves exactly one installed bank so the auto-open rule can fire. */
    private fun keepOnlyFixtureBank() {
        File(root, "data/qbank/fixture-extra").deleteRecursively()
        File(root, "data/qbank/widebank").deleteRecursively()
        DatabaseManager.invalidateArtifactState()
    }

    private fun setHome() {
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen(null) } }
        }
    }

    private fun awaitHome() = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag("qbank-home").fetchSemanticsNodes().isNotEmpty()
    }

    private fun openFixtureBank() {
        awaitHome()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-family-bank-fixture").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("qbank-family-bank-fixture").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("12 of 12 matching questions").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun scrollDetailToEnd() {
        val list = compose.onNode(hasScrollToIndexAction())
        repeat(3) {
            list.performTouchInput {
                swipeUp(startY = top + height * 0.7f, endY = top + height * 0.1f)
            }
        }
        compose.waitForIdle()
    }

    private fun waitForText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    @Test(timeout = 60_000) fun home_shows_family_then_inline_banks_then_detail() {
        setHome()
        awaitHome()
        compose.onNodeWithTag("qbank-home").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family-toggle-fixture").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family-bank-fixture").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family-bank-fixture").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Fixture").assertIsDisplayed()
        compose.onNodeWithTag("qbank-detail-back").assertIsDisplayed()
    }

    @Test(timeout = 60_000) fun family_card_expands_and_collapses_its_banks_inline() {
        setHome()
        awaitHome()
        compose.onNodeWithTag("qbank-family-toggle-fixture").assertIsDisplayed()
        // Families start expanded, so both members are on the home card already.
        compose.onNodeWithTag("qbank-family-bank-fixture").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family-bank-fixture-extra").assertIsDisplayed()

        compose.onNodeWithTag("qbank-family-toggle-fixture").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-family-bank-fixture").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("qbank-family-bank-fixture-extra").assertDoesNotExist()

        compose.onNodeWithTag("qbank-family-toggle-fixture").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-family-bank-fixture").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("qbank-family-bank-fixture-extra").assertIsDisplayed()
        // Banks are listed inside the one family card, never on a second page.
        compose.onNodeWithTag("qbank-family").assertDoesNotExist()
    }

    @Test(timeout = 60_000) fun one_bank_family_opens_the_bank_without_a_family_screen() {
        setHome()
        awaitHome()
        compose.onNodeWithTag("qbank-family-widebank").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-detail-back").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family").assertDoesNotExist()
        compose.onNodeWithTag("qbank-family-widebank").assertDoesNotExist()
    }

    @Test(timeout = 60_000) fun bank_detail_back_returns_home_with_the_family_still_expanded() {
        setHome()
        openFixtureBank()
        compose.onNodeWithTag("qbank-detail-back").assertIsDisplayed()
        Espresso.pressBack()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-home").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-bank-detail").assertDoesNotExist()
        compose.onNodeWithTag("qbank-family").assertDoesNotExist()
        // The inline rows survive the trip into the bank and back.
        compose.onNodeWithTag("qbank-family-bank-fixture").assertIsDisplayed()
    }

    @Test(timeout = 60_000) fun unavailable_bank_row_does_not_open_detail() {
        val file = File(root, "data/qbank/emptybank/emptybank.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, question TEXT, explanation TEXT, corrAns INTEGER, subId TEXT, sysId TEXT, title TEXT, questionType INTEGER, mediaName TEXT, otherMedias TEXT, parentQId INTEGER)")
        }
        DatabaseManager.invalidateArtifactState()
        setHome()
        awaitHome()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-family-toggle-emptybank").fetchSemanticsNodes().isNotEmpty()
        }
        // The lone bank is unavailable, so the family card lists it inline with the reason.
        compose.onNodeWithTag("qbank-family-bank-emptybank").assertIsDisplayed()
        compose.onNodeWithText("Not installed — import the pack in Storage").assertIsDisplayed()
        compose.onNodeWithTag("qbank-family-bank-emptybank").assertHasNoClickAction()
        compose.onNodeWithTag("qbank-bank-detail").assertDoesNotExist()
    }

    @Test(timeout = 60_000) fun detail_filter_and_topic_toggle_update_the_matching_line() {
        setHome()
        openFixtureBank()
        compose.onNodeWithText("12 of 12 matching questions").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Incorrect"))
        compose.onNodeWithText("Incorrect").performClick()
        waitForText("0 of 12 matching questions")
        val emptyPrompt = "Nothing is marked incorrect yet. Try Unanswered or All."
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(emptyPrompt))
        compose.onNodeWithText(emptyPrompt).assertIsDisplayed()
        compose.onNodeWithText("Start block").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Unanswered"))
        compose.onNodeWithText("Unanswered").performClick()
        waitForText("Start 12 questions")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Neurology"))
        compose.onNodeWithText("Neurology").performClick()
        waitForText("1 of 12 matching questions")
        compose.onNodeWithText("1 of 2 selected").assertIsDisplayed()
        compose.onNodeWithText("Start 1 questions").assertIsDisplayed()
    }

    @Test(timeout = 60_000) fun detail_stepper_clamps_and_updates_the_start_label() {
        setHome()
        openFixtureBank()
        compose.onNodeWithTag("qbank-start-card").assertIsDisplayed()
        compose.onNodeWithTag("qbank-count").assertTextEquals("12")
        compose.onNodeWithTag("qbank-count-dec").performClick()
        compose.onNodeWithTag("qbank-count").assertTextEquals("2")
        waitForText("Start 2 questions")
        compose.onNodeWithTag("qbank-count-dec").performClick()
        compose.onNodeWithTag("qbank-count").assertTextEquals("1")
        waitForText("Start 1 questions")
        compose.onNodeWithTag("qbank-count-dec").assertIsNotEnabled()
        compose.onNodeWithTag("qbank-count-inc").performClick()
        compose.onNodeWithTag("qbank-count").assertTextEquals("11")
        compose.onNodeWithTag("qbank-count-inc").performClick()
        compose.onNodeWithTag("qbank-count").assertTextEquals("12")
        waitForText("Start 12 questions")
        compose.onNodeWithTag("qbank-count-inc").assertIsNotEnabled()
    }

    @Test(timeout = 60_000) fun rotation_keeps_the_open_bank_detail() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen(null) } }
        }
        awaitHome()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-family-bank-fixture").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("qbank-family-bank-fixture").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("12 of 12 matching questions").fetchSemanticsNodes().isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-home").assertDoesNotExist()
        compose.onNodeWithText("Fixture").assertIsDisplayed()
    }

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

    @Test(timeout = 30_000) fun hint_toggle_is_available_before_submitting() {
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithTag("qbank-hint-toggle").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Show hint").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("qbank-hint-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Hide hint").assertIsDisplayed()
    }
    // ── Dots, action bar, start reason, floating controls and auto-open ──────

    @Test(timeout = 60_000) fun quiz_dots_show_the_position_label_above_twenty_questions() {
        setHome()
        awaitHome()
        compose.onNodeWithTag("qbank-family-widebank").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("qbank-start"))
        compose.onNodeWithText("Start 25 questions").assertIsDisplayed()
        compose.onNodeWithTag("qbank-start").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Question 1 of 25").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-question-dots").assertIsDisplayed()
        compose.onNodeWithTag("qbank-dot-position").assertTextEquals("1/25")
    }

    @Test(timeout = 60_000) fun quiz_actions_explain_why_submit_is_disabled() {
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-quiz-actions").assertIsDisplayed()
        compose.onNodeWithTag("qbank-action-reason").assertTextEquals("Select an answer first")
        compose.onNodeWithText("Submit").assertIsNotEnabled()
        compose.onNodeWithText("Alpha").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Submit").assertIsDisplayed()
    }

    @Test(timeout = 60_000) fun floating_quiz_actions_follow_the_appearance_setting() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AppSettings.setFloatingNav(base, true)
        AppSettings.setFloatingControls(base, true)
        try {
            compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("qbank-quiz-actions-floating").assertIsDisplayed()
            compose.onNodeWithTag("qbank-quiz-actions").assertIsDisplayed()

            AppSettings.setFloatingNav(base, false)
            compose.waitForIdle()
            compose.onNodeWithTag("qbank-quiz-actions").assertIsDisplayed()
            compose.onNodeWithTag("qbank-quiz-actions-floating").assertDoesNotExist()
        } finally {
            AppSettings.setFloatingNav(base, true)
            AppSettings.setFloatingControls(base, true)
        }
    }

    @Test(timeout = 60_000) fun start_card_shows_the_reason_when_nothing_matches() {
        setHome()
        openFixtureBank()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Incorrect"))
        compose.onNodeWithText("Incorrect").performClick()
        waitForText("0 of 12 matching questions")
        compose.onNodeWithTag("qbank-start-card").assertIsDisplayed()
        compose.onNodeWithText("No questions match this selection").assertIsDisplayed()
        compose.onNodeWithTag("qbank-start").assertIsNotEnabled()
    }

    @Test(timeout = 60_000) fun single_bank_catalog_back_returns_home_in_one_press() {
        keepOnlyFixtureBank()
        setHome()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-bank-detail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-home").assertDoesNotExist()

        // The family holds a single bank, so back goes home instead of a one-item card
        // and the one-time auto-open must not fire again.
        Espresso.pressBack()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-home").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qbank-bank-detail").assertDoesNotExist()
        compose.onNodeWithTag("qbank-family").assertDoesNotExist()
        compose.waitForIdle()
        compose.onNodeWithTag("qbank-bank-detail").assertDoesNotExist()
    }

    // ── Leaving an active block ──────────────────────────────────────────────

    @Test(timeout = 60_000) fun system_back_in_an_active_block_always_prompts_before_leaving() {
        // Swiping back must surface the leave prompt even when auto-save is enabled.
        AppSettings.setQbankAutoSaveOnLeave(context, true)
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()

        Espresso.pressBack()
        waitForText("Leave this block?")
        compose.onNodeWithText("Continue").assertIsDisplayed()
        compose.onNodeWithText("Save & leave").assertIsDisplayed()
        compose.onNodeWithText("End block").assertIsDisplayed()

        // Continue keeps the block open and active.
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Leave this block?").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Alpha").assertIsDisplayed()
        compose.runOnIdle { assertTrue(SessionStore.activeStudy(context) != null) }
    }

    @Test(timeout = 60_000) fun closing_a_block_with_auto_save_on_leaves_without_a_prompt() {
        AppSettings.setQbankAutoSaveOnLeave(context, true)
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Close block").performClick()
        // Auto-save pauses and leaves straight away; the prompt never appears.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-home").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Leave this block?").assertDoesNotExist()
        compose.runOnIdle {
            assertNull(SessionStore.activeStudy(context))
            val records = SessionStore.loadAll(context)
            assertTrue(records.isNotEmpty())
            assertTrue(records.any { it.optString("completedAt").isBlank() })
        }
    }

    @Test(timeout = 60_000) fun end_block_from_the_leave_prompt_finishes_and_exits_the_block() {
        compose.setContent { CompositionLocalProvider(LocalContext provides context) { MyApplicationTheme { QbankScreen("fixture:1") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()

        Espresso.pressBack()
        waitForText("Leave this block?")
        compose.onNodeWithText("End block").performClick()

        // Ending finishes the session rather than abandoning it, then returns home.
        compose.waitUntil(10_000) { SessionStore.activeStudy(context) == null }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("qbank-home").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Leave this block?").assertDoesNotExist()
        compose.runOnIdle {
            val records = SessionStore.loadAll(context)
            assertTrue(records.isNotEmpty())
            assertTrue(records.any { it.optString("completedAt").isNotBlank() })
        }
    }
}
