package com.example.myapplication.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.IconStyle
import com.example.myapplication.data.ThemeMode
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenStateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(
        themeMode: ThemeMode = ThemeMode.Dark,
        onThemeModeChange: (ThemeMode) -> Unit = {},
        onOpenContentPasswords: () -> Unit = {},
        onOpenLaptopConnection: () -> Unit = {},
        onBack: () -> Unit = {},
    ) {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                SettingsScreen(
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                    onOpenContentPasswords = onOpenContentPasswords,
                    onOpenLaptopConnection = onOpenLaptopConnection,
                    onBack = onBack,
                )
            }
        }
    }

    private fun openCategory(tag: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        compose.waitForIdle()
    }

    @Test
    fun appearance_shows_exactly_three_themes() {
        show()
        openCategory("settings-category-appearance")
        compose.onNodeWithTag("settings-theme-light").assertIsDisplayed()
        compose.onNodeWithTag("settings-theme-dark").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("settings-theme-amoled").assertIsDisplayed()
        compose.onNodeWithTag("settings-theme-system").assertDoesNotExist()
    }

    @Test
    fun icon_style_shows_exactly_two_options() {
        val context = compose.activity
        AppSettings.setIconStyle(context, IconStyle.Material)
        show()
        openCategory("settings-category-appearance")
        compose.onNodeWithTag("settings-icons-material").assertIsDisplayed().assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("settings-icons-lucide"))
        compose.onNodeWithTag("settings-icons-lucide").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(IconStyle.Lucide, AppSettings.iconStyle)
        compose.onNodeWithTag("settings-icon-preview").assertIsDisplayed()
        compose.onNodeWithTag("settings-icons-lucide").assertIsSelected()
        AppSettings.setIconStyle(context, IconStyle.Material)
    }

    @Test
    fun selecting_amoled_calls_back_with_amoled() {
        var selected: ThemeMode? = null
        show(onThemeModeChange = { selected = it })
        openCategory("settings-category-appearance")
        compose.onNodeWithTag("settings-theme-amoled").performClick()
        compose.waitForIdle()
        assertEquals(ThemeMode.Amoled, selected)
    }

    @Test
    fun floating_controls_row_hidden_when_floating_nav_off() {
        val context = compose.activity
        AppSettings.setFloatingNav(context, false)
        try {
            show()
            openCategory("settings-category-navigation")
            compose.onNodeWithTag("settings-floating-nav").assertIsDisplayed()
            compose.onNodeWithTag("settings-floating-controls").assertDoesNotExist()
        } finally {
            AppSettings.setFloatingNav(context, true)
        }
    }

    @Test
    fun floating_controls_row_visible_when_nav_on() {
        val context = compose.activity
        AppSettings.init(context)
        AppSettings.setFloatingNav(context, true)
        try {
            show()
            openCategory("settings-category-navigation")
            compose.onNodeWithTag("settings-floating-nav").assertHeightIsAtLeast(48.dp)
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("settings-floating-controls"))
            compose.onNodeWithTag("settings-floating-controls")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            assertTrue(AppSettings.floatingControls)
        } finally {
            AppSettings.setFloatingNav(context, true)
        }
    }

    @Test
    fun system_back_returns_to_the_category_list_before_leaving_settings() {
        var backs = 0
        show(onBack = { backs++ })
        openCategory("settings-category-appearance")
        compose.onNodeWithTag("settings-section-appearance").assertIsDisplayed()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithTag("settings-section-appearance").assertDoesNotExist()
        compose.onNodeWithTag("settings-category-appearance").assertIsDisplayed()
        assertEquals("a category back must not leave Settings", 0, backs)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun content_and_device_rows_invoke_callbacks() {
        var passwords = 0
        var laptop = 0
        show(
            onOpenContentPasswords = { passwords++ },
            onOpenLaptopConnection = { laptop++ },
        )
        openCategory("settings-category-content-device")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("settings-content-passwords"))
        compose.onNodeWithTag("settings-content-passwords")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("settings-laptop-connection"))
        compose.onNodeWithTag("settings-laptop-connection")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.waitForIdle()
        assertEquals(1, passwords)
        assertEquals(1, laptop)
    }
}
