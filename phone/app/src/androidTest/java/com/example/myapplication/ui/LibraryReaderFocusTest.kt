package com.example.myapplication.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Fixture-independent lifecycle signal; no PDF loader or installed pack is used. */
class LibraryReaderFocusTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun opening_pdf_focuses_reader_until_book_is_closed_or_library_leaves_composition() {
        var bookOpen by mutableStateOf(false)
        var immersive by mutableStateOf(false)
        var visible by mutableStateOf(true)
        val reports = mutableListOf<Boolean>()
        composeRule.setContent {
            if (visible) LibraryReaderFocusEffect(bookOpen, immersive, reports::add)
        }
        composeRule.runOnIdle { assertEquals(false, reports.last()); bookOpen = true }
        composeRule.runOnIdle {
            assertEquals("An open PDF must hide global navigation before fullscreen", true, reports.last())
            reports.clear()
            immersive = true
        }
        composeRule.runOnIdle { immersive = false }
        composeRule.runOnIdle {
            assertEquals("Fullscreen transitions must not release PDF reader focus", emptyList<Boolean>(), reports)
            bookOpen = false
        }
        composeRule.runOnIdle { assertEquals(false, reports.last()); bookOpen = true }
        composeRule.runOnIdle { assertEquals(true, reports.last()); visible = false }
        composeRule.runOnIdle { assertEquals("Leaving Library must restore navigation", false, reports.last()) }
    }
}
