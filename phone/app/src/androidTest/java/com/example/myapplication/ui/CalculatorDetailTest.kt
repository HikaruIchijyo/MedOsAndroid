package com.example.myapplication.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.CalcAnswer
import com.example.myapplication.data.CalculatorRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals

@RunWith(AndroidJUnit4::class)
class CalculatorDetailTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun calculator_detail_survives_restoration_but_toolbar_close_does_not_reopen_it() {
        var initialId by mutableStateOf<String?>("bmi")
        var consumptionCount = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            CalculatorsScreen(
                initialCalculatorId = initialId,
                onClearInitialId = {
                    consumptionCount += 1
                    initialId = null
                },
            )
        }

        composeRule.waitUntil { consumptionCount == 1 }
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Clinical Calculators").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Clinical Calculators").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun system_back_closes_the_calculator_detail_before_leaving_the_screen() {
        composeRule.setContent {
            CalculatorsScreen(initialCalculatorId = "bmi")
        }
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()

        composeRule.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }

        composeRule.onNodeWithText("Clinical Calculators").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun unavailable_initial_calculator_is_consumed_once_and_remains_visible_after_restore() {
        var initialId by mutableStateOf<String?>("missing-calculator")
        var consumptionCount = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            CalculatorsScreen(
                initialCalculatorId = initialId,
                onClearInitialId = {
                    consumptionCount += 1
                    initialId = null
                },
            )
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Calculator unavailable").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, consumptionCount)

        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Calculator unavailable").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, consumptionCount)
    }

    @Test
    fun bmi_valid_values_render_and_reset_removes_result() {
        composeRule.setContent {
            CalculatorDetail(CalculatorRegistry.allCalculators.single { it.id == "bmi" })
        }

        composeRule.onNodeWithTag("calculator-input-weight").performTextInput("70")
        composeRule.onNodeWithTag("calculator-input-height").performTextInput("175")
        assertEquals(1, composeRule.onAllNodesWithText("22.9").fetchSemanticsNodes().size)

        composeRule.onNodeWithText("Reset Inputs").performClick()
        assertEquals(0, composeRule.onAllNodesWithText("22.9").fetchSemanticsNodes().size)
    }

    @Test
    fun bmi_out_of_range_height_shows_field_error() {
        composeRule.setContent {
            CalculatorDetail(CalculatorRegistry.allCalculators.single { it.id == "bmi" })
        }

        composeRule.onNodeWithTag("calculator-input-height").performTextInput("20")

        assertEquals(1, composeRule.onAllNodesWithText("Value is outside the allowed range.").fetchSemanticsNodes().size)
    }

    @Test
    fun defaulted_clinical_target_remains_unanswered_without_an_initial_answer() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "free_water_deficit" }
        composeRule.setContent {
            CalculatorDetail(
                calculator = calculator,
                initialAnswers = mapOf(
                    "weight" to CalcAnswer.Number(70.0),
                    "sodium" to CalcAnswer.Number(150.0),
                    "tbw" to CalcAnswer.Choice(0.6, "0.6 adult male / child")
                )
            )
        }

        assertEquals(0, composeRule.onAllNodesWithText("Result").fetchSemanticsNodes().size)
    }

    @Test
    fun defaulted_clinical_target_is_unanswered_after_reset() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "free_water_deficit" }
        composeRule.setContent {
            CalculatorDetail(
                calculator = calculator,
                initialAnswers = mapOf(
                    "weight" to CalcAnswer.Number(70.0),
                    "sodium" to CalcAnswer.Number(150.0),
                    "target" to CalcAnswer.Number(140.0),
                    "tbw" to CalcAnswer.Choice(0.6, "0.6 adult male / child")
                )
            )
        }

        assertEquals(1, composeRule.onAllNodesWithText("Result").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Reset Inputs").performClick()
        assertEquals(0, composeRule.onAllNodesWithText("Result").fetchSemanticsNodes().size)
    }

    @Test
    fun bmi_nonnumeric_height_shows_inline_invalid_error() {
        composeRule.setContent {
            CalculatorDetail(CalculatorRegistry.allCalculators.single { it.id == "bmi" })
        }

        composeRule.onNodeWithTag("calculator-input-height").performTextInput("abc")

        assertEquals(1, composeRule.onAllNodesWithText("Enter a valid number.").fetchSemanticsNodes().size)
        assertEquals(1, composeRule.onAllNodesWithText("Correct invalid inputs").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Result").fetchSemanticsNodes().size)
    }

    @Test
    fun rcri_result_renders_interpretation_actions_breakdown_limitations_and_references() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "rcri" }
        val answers = calculator.fields.associate { field ->
            val yes = field.id in setOf("surgery", "ihd")
            val option = field.options!!.single { it.label == if (yes) "Yes" else "No" }
            field.id to CalcAnswer.Choice(option.value, option.label)
        }
        composeRule.setContent {
            CalculatorDetail(calculator, initialAnswers = answers)
        }

        listOf(
            "Interpretation",
            "Clinical implications",
            "Next considerations",
            "How this result was calculated",
            "Limitations",
            "References",
        ).forEach { section ->
            composeRule.onNodeWithText(section).performScrollTo().assertIsDisplayed()
        }
    }
}
