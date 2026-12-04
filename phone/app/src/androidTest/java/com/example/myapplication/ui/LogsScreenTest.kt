package com.example.myapplication.ui

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.myapplication.data.AppLog
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Logs viewer: newest first, confirmed clear, and Copy puts what is on screen on the clipboard. */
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

    @Test
    fun logs_show_newest_first_with_level_and_tag() {
        AppLog.i("Repo", "older entry")
        AppLog.w("Sync", "newer entry")
        showLogs()

        compose.onNodeWithTag("logs-list").assertIsDisplayed()
        compose.onNodeWithText("newer entry").assertIsDisplayed()
        compose.onNodeWithText("older entry").assertIsDisplayed()
        compose.onNodeWithText("Sync").assertIsDisplayed()
        compose.onNodeWithText("W").assertIsDisplayed()

        val newestTop = compose.onNode(hasText("newer entry")).fetchSemanticsNode().boundsInRoot.top
        val olderTop = compose.onNode(hasText("older entry")).fetchSemanticsNode().boundsInRoot.top
        assertTrue("newest entry should be above the older one", newestTop < olderTop)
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
        AppLog.d("Search", "copied second")
        showLogs()

        compose.onNodeWithTag("logs-copy").performClick()

        var clipText: String? = null
        compose.runOnUiThread {
            val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
            clipText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()
        }
        compose.waitForIdle()

        val copied = clipText.orEmpty()
        assertTrue("clipboard should contain the tag", copied.contains("Repo"))
        assertTrue("clipboard should contain the message", copied.contains("copied first"))
        assertTrue("clipboard should contain the newest entry too", copied.contains("copied second"))
        assertTrue("clipboard should contain the level", copied.contains(" I/"))
    }
}
