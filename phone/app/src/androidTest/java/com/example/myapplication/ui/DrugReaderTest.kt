package com.example.myapplication.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.ArticleOutlineItem
import com.example.myapplication.data.ReaderDocument
import com.example.myapplication.data.ReaderSource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse

@RunWith(AndroidJUnit4::class)
class DrugReaderTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun system_back_closes_find_before_leaving_article() {
        var findClosed = false
        var articleClosed = false
        composeRule.setContent {
            androidx.activity.compose.BackHandler { articleClosed = true }
            ReaderFindBar(
                query = "kidney", onQueryChange = {}, activeMatch = 0, totalMatches = 1,
                onPrevious = {}, onNext = {}, onClose = { findClosed = true },
                accent = androidx.compose.ui.graphics.Color.Green,
            )
        }
        androidx.test.espresso.Espresso.pressBack()
        assertTrue(findClosed)
        assertFalse(articleClosed)
    }

    @Test
    fun scrolling_keeps_reader_bounds_back_title_and_tools_stable() {
        var visible by mutableStateOf(true)
        composeRule.setContent {
            ReaderChrome(
                title = "Acute kidney injury",
                sourceLabel = "UpToDate",
                outline = emptyList(),
                expanded = false,
                compactVisible = visible,
                onOutlineClick = {},
                onBack = {},
            )
        }
        val initial = composeRule.onNodeWithTag("drug-reader-chrome").fetchSemanticsNode().boundsInRoot
        composeRule.runOnIdle { visible = false }
        composeRule.onNodeWithTag("reader-back-action").assertIsDisplayed()
        composeRule.onNodeWithTag("reader-tools-action").assertIsDisplayed()
        composeRule.onNodeWithTag("reader-title").assertIsDisplayed()
        val scrolling = composeRule.onNodeWithTag("drug-reader-chrome").fetchSemanticsNode().boundsInRoot
        assertEquals(initial, scrolling)
    }

    @Test
    fun reader_chrome_exposes_tool_actions_and_opens_the_real_outline() {
        var selectedAnchor: String? = null
        var doseClicked = false
        composeRule.setContent {
            ReaderChrome(
                title = "Amoxicillin",
                outline = listOf(ArticleOutlineItem("dosing", "Dosing", 2)),
                expanded = false,
                onOutlineClick = { selectedAnchor = it.anchorId },
                onSearch = {},
                onDose = { doseClicked = true },
                onRenalHepatic = {},
                onInteractions = {},
                onRelated = {},
                relatedSource = "drugs",
                relatedId = "amoxicillin",
            )
        }

        composeRule.onNodeWithTag("drug-reader-chrome").assertExists()
        composeRule.onNodeWithTag("reader-outline-action").performClick()
        composeRule.onNodeWithText("Dosing").assertExists()
        composeRule.onNodeWithText("Dosing").performClick()
        assertEquals("dosing", selectedAnchor)
        composeRule.onNodeWithTag("reader-tools-action").performClick()
        composeRule.onNodeWithTag("reader-related-action").assertExists()
        composeRule.onNodeWithTag("reader-dose-action").performClick()
        assertTrue(doseClicked)
    }

    @Test
    fun clinical_reader_chrome_shows_shared_actions_without_drug_only_tools() {
        composeRule.setContent {
            ReaderChrome(
                title = "Acute kidney injury",
                sourceLabel = "UpToDate",
                accent = androidx.compose.ui.graphics.Color.Green,
                readingProgress = 0.5f,
                outline = listOf(ArticleOutlineItem("treatment", "Treatment", 2)),
                expanded = false,
                onOutlineClick = {},
                onBack = {},
                onSearch = {},
            )
        }

        composeRule.onNodeWithTag("reader-compact-action-rail").assertExists()
        composeRule.onNodeWithTag("reader-reading-progress").assertExists()
        composeRule.onNodeWithTag("reader-back-action").assertExists()
        composeRule.onNodeWithTag("reader-tools-action").performClick()
        composeRule.onNodeWithTag("reader-search-action").assertExists()
        composeRule.onNodeWithTag("reader-text-decrease-action").assertExists()
        composeRule.onNodeWithTag("reader-text-increase-action").assertExists()
        composeRule.onNodeWithTag("reader-dose-action").assertDoesNotExist()
        composeRule.onNodeWithTag("reader-renal-hepatic-action").assertDoesNotExist()
        composeRule.onNodeWithTag("reader-interactions-action").assertDoesNotExist()
    }

    @Test
    fun search_selection_commits_outline_and_requests_sheet_dismissal() {
        var selectedAnchor: String? = null
        var dismissRequested = false
        composeRule.setContent {
            DrugDocumentSearch(
                document = ReaderDocument(
                    id = "1",
                    title = "Drug",
                    html = "<h2 id=\"dosing\">Dosing</h2><p>Take with food.</p>",
                    outline = listOf(ArticleOutlineItem("dosing", "Dosing", 2)),
                    baseUrl = "file:///drugs/",
                    source = ReaderSource.DRUGS,
                ),
                onOutlineClick = { selectedAnchor = it.anchorId },
                onSelected = { dismissRequested = true },
                initialQuery = "dosing",
            )
        }

        composeRule.onNodeWithText("Dosing").performClick()

        assertEquals("dosing", selectedAnchor)
        assertTrue(dismissRequested)
    }
}
