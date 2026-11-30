package com.example.myapplication.ui

import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import com.example.myapplication.crypto.ContentField
import com.example.myapplication.data.ContentCredentials
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalTestApi::class)
class ContentPasswordsDialogAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val alias = "medos_fixture_" + UUID.randomUUID()
    private lateinit var root: File
    private lateinit var credentials: ContentCredentials

    @Before fun setup() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.noBackupFilesDir, alias)
        credentials = ContentCredentials(object : ContextWrapper(base) {
            override fun getNoBackupFilesDir() = root
        }, alias)
    }
    @After fun cleanup() {
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        root.deleteRecursively()
    }

    @Test fun secure_nonrestorable_editor_never_prefills_and_removal_requires_confirmation() {
        credentials.change(ContentField.COMMON, UUID.randomUUID().toString().toByteArray(), credentials.refresh().revision)
        compose.setContent { ContentPasswordsDialog(credentials) {} }
        compose.onNodeWithText("Replace").performScrollTo().performClick()
        Espresso.onView(isAssignableFrom(ContentPasswordInput::class.java)).check { view, _ ->
            val input = view as ContentPasswordInput
            assertEquals(0, input.length())
            assertTrue(input.transformationMethod is android.text.method.PasswordTransformationMethod)
            assertTrue(input.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, input.importantForAutofill)
            assertFalse(input.isSaveEnabled)
            assertFalse(input.isSaveFromParentEnabled)
            assertFalse(input.isLongClickable)
            assertFalse(input.onTextContextMenuItem(android.R.id.copy))
            val layout = input.rootView.layoutParams as WindowManager.LayoutParams
            assertTrue(layout.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        Espresso.pressBack()
        compose.onNodeWithText("Remove").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(ContentField.COMMON in credentials.refresh().fields)
        compose.onNodeWithText("Remove").performScrollTo().performClick()
        compose.onNodeWithText("Confirm removal").performScrollTo().performClick()
        compose.waitUntil { ContentField.COMMON !in credentials.status.value.fields }
    }

    @Test fun confirmed_reset_survives_back_while_worker_is_queued() {
        val envelope = File(root, "medos-content/credentials.v1")
        envelope.parentFile!!.mkdirs()
        envelope.writeBytes(ByteArray(40))
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        val dispatcher = worker.asCoroutineDispatcher()
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            compose.setContent { ContentPasswordsDialog(credentials, dispatcher) {} }
            compose.onNodeWithText("Reset content settings on this device").performScrollTo().performClick()
            worker.execute { check(release.await(15, java.util.concurrent.TimeUnit.SECONDS)) }
            compose.onNodeWithText("Confirm reset").performScrollTo().performClick()
            Espresso.pressBack()
            release.countDown()
            compose.waitUntil(10000) { !envelope.exists() && credentials.status.value.issue == null }
        } finally { release.countDown(); dispatcher.close() }
    }

    @Test fun compact_rail_and_expanded_windows_keep_final_action_reachable_at_large_font() {
        val width = mutableIntStateOf(400)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.intValue.dp, 420.dp)) then DeviceConfigurationOverride.FontScale(1.6f)) {
                ContentPasswordsDialog(credentials) {}
            }
        }
        for (size in listOf(400,610,900)) {
            compose.runOnIdle { width.intValue = size }
            compose.onNodeWithText("Done").performScrollTo().assertIsDisplayed()
        }
    }
}
