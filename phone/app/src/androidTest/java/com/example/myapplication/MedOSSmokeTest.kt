package com.example.myapplication

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.ui.SearchTestTags
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Release smoke journey over the real app root and existing offline screen implementations. */
@RunWith(AndroidJUnit4::class)
class MedOSSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun core_offline_destinations_open_from_the_app_shell() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("MedOS Offline Setup").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Your study, in one place.").fetchSemanticsNodes().isNotEmpty()
        }
        val setup = compose.onAllNodesWithText("MedOS Offline Setup").fetchSemanticsNodes()
        if (setup.isNotEmpty()) {
            compose.onNodeWithText("MedOS Offline Setup").assertIsDisplayed()
            assumeTrue(
                "Smoke navigation requires at least one installed clinical data pack; " +
                    "the app explicitly displayed MedOS Offline Setup.",
                false,
            )
        }

        compose.onNodeWithText("MedOS").assertIsDisplayed()

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithTag(SearchTestTags.Header).assertIsDisplayed()

        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Calculators").performClick()
        compose.onNodeWithText("Clinical Calculators").assertIsDisplayed()

        compose.onNodeWithContentDescription("Clinical").performClick()
        compose.onNodeWithTag("clinical-tab-utd").assertIsDisplayed()
        compose.onNodeWithTag("clinical-tab-drugs").performClick()
        compose.onNodeWithText("Drug reference").assertIsDisplayed()
        // The search shell is fixture-independent; monograph assertions belong to pack tests.
        compose.onNodeWithText("Enter a drug name to begin search").assertIsDisplayed()

        compose.onNodeWithContentDescription("Home").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("ACLS"))
        compose.onNodeWithText("ACLS").performClick()
        compose.onNodeWithText("Emergency · ACLS").assertIsDisplayed()
        compose.onNodeWithText("CODE — Cardiac Arrest").assertIsDisplayed()
    }
}
