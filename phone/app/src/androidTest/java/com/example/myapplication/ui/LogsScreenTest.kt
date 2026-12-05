package com.example.myapplication.ui

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.myapplication.data.AppLog
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Logs viewer: newest first, quiet levels hidden by default, collapsible, copyable. */
class LogsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun clearBefore() = AppLog.clear()
    @After fun clearAfter() = AppLog.clear()

    private fun showLogs() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                LogsScreen(onBack = {})
            }
        }
    }

    private fun clipboardText(): String {
        var clipText: String? = null
        compose.runOnUiThread {
            val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
            clipText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()
        }
        compose.waitForIdle()
        return clipText.orEmpty()
    }

    @Test
    fun logs_show_newest_first_with_level_and_tag() {
        AppLog.i("Repo", "older entry")
        AppLog.e("Sync", "newer entry")
        showLogs()

        compose.onNodeWithTag("logs-list").assertIsDisplayed()
        compose.onNodeWithText("newer entry").assertIsDisplayed()
        compose.onNodeWithText("older entry").assertIsDisplayed()
        compose.onNodeWithText("Sync").assertIsDisplayed()
        compose.onNodeWithText("E").assertIsDisplayed()
        compose.onNodeWithText("I").assertIsDisplayed()

        val newestTop = compose.onNode(hasText("newer entry")).fetchSemanticsNode().boundsInRoot.top
        val olderTop = compose.onNode(hasText("older entry")).fetchSemanticsNode().boundsInRoot.top
        assertTrue("newest entry should be above the older one", newestTop < olderTop)
    }

    @Test
    fun default_view_hides_debug_and_warn_until_their_chip_is_picked() {
        AppLog.d("Verbose", "hidden debug entry")
        AppLog.w("Noise", "hidden warn entry")
        AppLog.i("Repo", "visible info entry")
        AppLog.e("Repo", "visible error entry")
        showLogs()

        compose.onNodeWithText("visible info entry").assertIsDisplayed()
        compose.onNodeWithText("visible error entry").assertIsDisplayed()
        compose.onNodeWithText("hidden debug entry").assertDoesNotExist()
        compose.onNodeWithText("hidden warn entry").assertDoesNotExist()

        compose.onNodeWithText("WARN 1").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("hidden warn entry").assertIsDisplayed()
        compose.onNodeWithText("hidden debug entry").assertDoesNotExist()
    }

    @Test
    fun clear_confirms_then_empties_the_list() {
        AppLog.e("Repo", "boom")
        showLogs()

        compose.onNodeWithTag("logs-clear").performClick()
        compose.onNodeWithText("Clear logs?").assertIsDisplayed()
        compose.onNodeWithTag("logs-clear-confirm").performClick()

        compose.onNodeWithTag("logs-empty").assertIsDisplayed()
        compose.onAllNodesWithText("boom").assertCountEquals(0)
    }

    @Test
    fun copy_puts_the_visible_entries_on_the_clipboard() {
        AppLog.i("Repo", "copied first")
        AppLog.d("Search", "hidden debug")
        AppLog.e("Repo", "copied second")
        showLogs()

        compose.onNodeWithTag("logs-copy").performClick()

        val copied = clipboardText()
        assertTrue("clipboard should contain the tag", copied.contains("Repo"))
        assertTrue("clipboard should contain the message", copied.contains("copied first"))
        assertTrue("clipboard should contain the newest entry too", copied.contains("copied second"))
        assertTrue("clipboard should contain the level", copied.contains(" I/"))
        assertFalse("hidden levels must not be copied", copied.contains("hidden debug"))
    }

    @Test
    fun long_press_on_a_log_card_copies_only_that_entry() {
        AppLog.i("Repo", "older entry")
        AppLog.e("Repo", "newer entry")
        showLogs()

        compose.onNodeWithTag("logs-entry-0").performTouchInput { longClick() }
        compose.waitForIdle()

        val copied = clipboardText()
        assertTrue("the pressed entry should be copied", copied.contains("newer entry"))
        assertFalse("other entries should not be copied", copied.contains("older entry"))
        compose.onNodeWithText("Copied this entry").assertIsDisplayed()
    }

    @Test
    fun a_long_entry_collapses_until_it_is_expanded() {
        val longMessage = (1..40).joinToString(" ") { "line-$it" }
        AppLog.i("Repo", longMessage)
        showLogs()

        compose.onNodeWithText("Show all").assertIsDisplayed()
        compose.onNodeWithText("Show less").assertDoesNotExist()

        compose.onNodeWithTag("logs-entry-0").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Show less").assertIsDisplayed()
        compose.onNodeWithText("Show all").assertDoesNotExist()
    }

    @Test
    fun a_short_entry_offers_nothing_to_collapse() {
        AppLog.i("Repo", "short entry")
        showLogs()

        compose.onNodeWithText("short entry").assertIsDisplayed()
        compose.onNodeWithText("Show all").assertDoesNotExist()
    }
}
