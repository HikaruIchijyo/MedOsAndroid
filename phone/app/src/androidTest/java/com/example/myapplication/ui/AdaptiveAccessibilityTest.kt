package com.example.myapplication.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.myapplication.MedOSAppMain
import com.example.myapplication.data.CalculatorRegistry
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import java.io.File

class AdaptiveAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun clinical_tabs_expose_selection_and_48dp_targets() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                ClinicalScreen(
                    initialUtdTopicId = null,
                    initialAmbossDocId = null,
                    initialDrugId = null,
                    onTermClicked = {},
                    onLinkClicked = {},
                )
            }
        }

        compose.onNodeWithTag("clinical-tab-utd").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("clinical-tab-amboss").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("clinical-tab-amboss").assertIsSelected()
        compose.onNodeWithTag("clinical-tab-uworld").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("clinical-tab-drugs").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun drug_calculator_tabs_and_child_pugh_choices_expose_selection_and_touch_size() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) { DosageCalculatorView() }
        }

        compose.onNodeWithTag("drug-dose-tab-renal").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("drug-dose-tab-hepatic").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("drug-dose-tab-hepatic").assertIsSelected()
        compose.onNodeWithTag("child-pugh-bilirubin-score-1")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
            .assertIsSelected()
    }

    @Test
    fun acls_manual_back_target_is_at_least_48dp() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                AclsPdfScreen(File("missing-manual.pdf"), "ACLS Provider Manual", onBack = {})
            }
        }

        compose.onNodeWithTag("acls-pdf-back")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun compact_reader_uses_one_accessible_action_rail_at_large_text() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.6f)) {
                    Box(Modifier.width(320.dp)) {
                        ReaderChrome(
                            title = "A very long clinical article title with management implications",
                            sourceLabel = "UpToDate",
                            outline = emptyList(),
                            expanded = false,
                            onOutlineClick = {},
                            onBack = {},
                            onFullscreen = {},
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("reader-compact-action-rail").assertIsDisplayed()
        compose.onNodeWithTag("reader-compact-secondary-actions").assertDoesNotExist()
        compose.onNodeWithTag("reader-outline-action").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("reader-tools-action").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun uptodate_graphics_are_reachable_from_compact_reader_tools_without_another_toolbar() {
        var graphicsOpened = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                ReaderChrome(
                    title = "Sepsis syndromes in adults",
                    sourceLabel = "UpToDate",
                    outline = emptyList(),
                    expanded = false,
                    onOutlineClick = {},
                    onBack = {},
                    graphicsCount = 3,
                    onGraphics = { graphicsOpened = true },
                )
            }
        }

        compose.onNodeWithTag("reader-tools-action").performClick()
        compose.onNodeWithText("Graphics (3)").assertIsDisplayed().performClick()
        assertTrue(graphicsOpened)
    }

    @Test
    fun figure_caption_owns_a_safe_edge_to_edge_footer() {
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                ReaderImageDialog(
                    imageUrl = "data:image/png;base64," +
                        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
                    title = "Clinical figure",
                    caption = "Caption remains above the system gesture area.",
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("reader-image-caption-safe").assertIsDisplayed()
        compose.onNodeWithText("Caption remains above the system gesture area.").assertIsDisplayed()
    }

    @Test
    fun long_native_calculator_cards_stay_compact_at_large_text() {
        val named = setOf("anc", "fracture_index_no_bmd", "rcri")
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.6f)) {
                    androidx.compose.foundation.layout.Column(Modifier.width(320.dp)) {
                        CalculatorRegistry.allCalculators.filter { it.id in named }.forEach { calculator ->
                            CalculatorCard(calculator, onClick = {})
                        }
                    }
                }
            }
        }

        named.forEach { id ->
            val height = compose.onNodeWithTag("calculator-card-$id").fetchSemanticsNode().boundsInRoot.height
            assertTrue("$id card was $height px tall", height <= 164f)
        }
    }

    @Test
    fun compact_more_sheet_keeps_the_last_destination_reachable_at_large_text() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 2f)) {
                    Box(Modifier.width(320.dp).height(480.dp)) {
                        MedOSAppMain(isDarkTheme = true, themeMode = com.example.myapplication.data.ThemeMode.Dark, onThemeModeChange = {})
                    }
                }
            }
        }

        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Manage Storage").performScrollTo().assertIsDisplayed()
    }
}
