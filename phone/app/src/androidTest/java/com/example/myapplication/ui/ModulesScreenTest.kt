package com.example.myapplication.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Modules must list an imported pack from the app data root and open the Logs viewer. */
class ModulesScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val packDirectory: File
        get() = File(compose.activity.filesDir, "data/local-databases/imported-pack")

    @Before
    fun installImportedPack() {
        packDirectory.deleteRecursively()
        packDirectory.mkdirs()
        File(packDirectory, "imported-pack.db").writeBytes(ByteArray(64))
        File(packDirectory, "manifest.json").writeText(
            """
            {
              "manifestVersion": 1,
              "resourceId": "imported-pack",
              "displayName": "Imported Evidence Pack",
              "type": "qbank",
              "adapter": "qbank",
              "primaryDb": "imported-pack.db"
            }
            """.trimIndent()
        )
    }

    @After
    fun removeImportedPack() {
        packDirectory.deleteRecursively()
        packDirectory.parentFile?.takeIf { it.listFiles()?.isEmpty() == true }?.delete()
    }

    @Test
    fun modules_lists_an_imported_pack_and_shows_its_display_name() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                StorageScreen(onBack = {}, onOpenLogs = {})
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Imported Evidence Pack").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("modules-list").assertIsDisplayed()
        compose.onNodeWithText("Imported Evidence Pack").assertIsDisplayed()
        compose.onNodeWithTag("modules-row-local-databases/imported-pack").assertIsDisplayed()
    }

    @Test
    fun modules_opens_the_logs_screen() {
        var opened = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                StorageScreen(onBack = {}, onOpenLogs = { opened = true })
            }
        }

        compose.onNodeWithTag("modules-open-logs").performScrollTo().performClick()
        compose.waitForIdle()

        assertTrue("the View logs row should open Logs", opened)
    }
}
