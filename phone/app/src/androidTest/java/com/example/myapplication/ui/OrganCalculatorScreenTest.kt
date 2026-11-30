package com.example.myapplication.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OrganCalculatorScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun child_pugh_keeps_all_criteria_reachable_until_an_explicit_classification() {
        composeRule.setContent { DosageCalculatorView() }

        composeRule.onNodeWithText("Hepatic (Child-Pugh)").performClick()

        composeRule.onNodeWithText("Hepatic Dose Adjustment").assertExists()
        composeRule.onNodeWithText("Child-Pugh score → Class A/B/C").assertExists()
        composeRule.onNodeWithText("Select all five Child-Pugh criteria to calculate a class.").assertExists()
        composeRule.onNodeWithTag("child-pugh-bilirubin").assertExists()
        composeRule.onNodeWithTag("child-pugh-albumin").assertExists()
        composeRule.onNodeWithTag("child-pugh-inr").assertExists()
        composeRule.onNodeWithTag("child-pugh-ascites").assertExists()
        composeRule.onNodeWithTag("child-pugh-encephalopathy").assertExists()
        composeRule.onNodeWithTag("child-pugh-result").assertDoesNotExist()
        composeRule.onNodeWithText("Class A").assertDoesNotExist()

        listOf(
            "child-pugh-bilirubin-score-1",
            "child-pugh-albumin-score-1",
            "child-pugh-inr-score-1",
            "child-pugh-ascites-score-1",
            "child-pugh-encephalopathy-score-1"
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }

        composeRule.onNodeWithTag("child-pugh-result").assertExists()
        composeRule.onNodeWithText("Score:").assertExists()
        composeRule.onNodeWithText("5 / 15").assertExists()
        composeRule.onNodeWithText("Class A").assertExists()
    }
}
