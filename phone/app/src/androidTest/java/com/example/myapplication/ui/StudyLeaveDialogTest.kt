package com.example.myapplication.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Fixture-independent guard actions: cancel never saves or completes a block. */
class StudyLeaveDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun continue_save_and_end_are_distinct_explicit_actions() {
        var continued = 0
        var saved = 0
        var ended = 0
        compose.setContent { MyApplicationTheme { StudyLeaveDialog(false, { continued++ }, { saved++ }, { ended++ }) } }
        compose.onNodeWithText("Continue").performClick()
        compose.runOnIdle { assertEquals(1, continued); assertEquals(0, saved); assertEquals(0, ended) }
        compose.onNodeWithText("Save & leave").performClick()
        compose.runOnIdle { assertEquals(1, saved); assertEquals(0, ended) }
        compose.onNodeWithText("End block").performClick()
        compose.runOnIdle { assertEquals(1, ended) }
    }

    @Test fun shows_auto_save_toggle() {
        compose.setContent { MyApplicationTheme { StudyLeaveDialog(false, {}, {}, {}) } }
        compose.onNodeWithText("Auto-save on exit/end block").assertIsDisplayed()
    }
}
