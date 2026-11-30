package com.example.myapplication.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.myapplication.data.AclsAlgorithms
import com.example.myapplication.data.AclsCommand
import com.example.myapplication.data.AclsEngine
import com.example.myapplication.data.AclsStore
import com.example.myapplication.data.CodeSession
import com.example.myapplication.data.Outcome
import com.example.myapplication.data.PatientMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AclsCodeScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val adultAlgorithm = AclsAlgorithms.byId("cardiac-arrest")!!
    private val pediatricAlgorithm = AclsAlgorithms.byId("pediatric-cardiac-arrest")!!

    @Before
    fun grantNotificationPermissionForRunningCodeTests() {
        if (Build.VERSION.SDK_INT >= 33) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                instrumentation.uiAutomation.grantRuntimePermission(
                    context.packageName,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            }
        }
    }

    @Test
    fun pediatric_code_prompts_for_rescuer_context_before_showing_a_ratio() {
        AclsStore.clearActive(InstrumentationRegistry.getInstrumentation().targetContext)
        composeRule.setContent {
            AclsAlgorithmScreen(pediatricAlgorithm, onBack = {}, onOpenAlgo = {})
        }

        composeRule.onNodeWithText("START CODE").performClick()

        composeRule.onNodeWithContentDescription("Open quick actions").performClick()
        composeRule.onNodeWithText("Select rescuers").assertExists()
        composeRule.onNodeWithText("Select rescuers").performClick()
        composeRule.onNodeWithText("1 rescuer").assertExists()
    }

    @Test
    fun quick_medication_control_persists_and_confirms_an_accepted_amiodarone() {
        val session = mutableStateOf(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8"))
        val persisted = mutableListOf<CodeSession>()
        val history = mutableListOf<CodeSession>()
        val confirmations = mutableListOf<String>()
        composeRule.setContent {
            AclsBedsideControlHarness(
                algorithm = adultAlgorithm,
                session = session,
                coordinator = coordinator(adultAlgorithm, persisted, history, confirmations),
            )
        }

        composeRule.onNodeWithTag("medication-amiodarone").performClick()

        assertEquals("Amiodarone", session.value.events.last().label)
        assertEquals(1, persisted.size)
        assertEquals(1, confirmations.size)
        assertTrue(history.isEmpty())
    }

    @Test
    fun voice_amiodarone_uses_the_same_coordinator_effects_as_the_quick_medication_control() {
        val session = sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8")
        val persisted = mutableListOf<CodeSession>()
        val confirmations = mutableListOf<String>()
        val coordinator = coordinator(adultAlgorithm, persisted, mutableListOf(), confirmations)

        val result = coordinator.dispatchVoiceToken(session, "amio", 9_000L, 109_000L)

        assertTrue(result!!.accepted)
        assertEquals("Amiodarone", result.session.events.last().label)
        assertEquals(1, persisted.size)
        assertEquals(1, confirmations.size)
    }

    @Test
    fun antiarrhythmic_conflict_cancel_keeps_the_original_session_without_effects() {
        val amiodarone = adultAlgorithm.nodes.getValue("cpr8").meds!!.first { it.name == "Amiodarone" }
        val preloaded = AclsEngine.dispatch(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8"), adultAlgorithm, AclsCommand.GiveMedication(amiodarone, "IV/IO"), 9_000L, 109_000L).session
        val session = mutableStateOf(preloaded)
        val persisted = mutableListOf<CodeSession>()
        val history = mutableListOf<CodeSession>()
        val confirmations = mutableListOf<String>()
        composeRule.setContent {
            AclsBedsideControlHarness(adultAlgorithm, session, coordinator(adultAlgorithm, persisted, history, confirmations))
        }

        composeRule.onNodeWithTag("medication-lidocaine").performClick()

        composeRule.onNodeWithText("Confirm antiarrhythmic override").assertExists()
        composeRule.onNodeWithText("Keep Amiodarone").performClick()
        assertEquals(preloaded, session.value)
        assertTrue(persisted.isEmpty())
        assertTrue(confirmations.isEmpty())
        assertTrue(history.isEmpty())
    }

    @Test
    fun antiarrhythmic_conflict_confirm_records_the_exact_pending_lidocaine_with_acknowledgement() {
        val amiodarone = adultAlgorithm.nodes.getValue("cpr8").meds!!.first { it.name == "Amiodarone" }
        val preloaded = AclsEngine.dispatch(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8"), adultAlgorithm, AclsCommand.GiveMedication(amiodarone, "IV/IO"), 9_000L, 109_000L).session
        val session = mutableStateOf(preloaded)
        val persisted = mutableListOf<CodeSession>()
        val confirmations = mutableListOf<String>()
        composeRule.setContent {
            AclsBedsideControlHarness(adultAlgorithm, session, coordinator(adultAlgorithm, persisted, mutableListOf(), confirmations))
        }

        composeRule.onNodeWithTag("medication-lidocaine").performClick()
        composeRule.onNodeWithText("Confirm Lidocaine").performClick()

        assertEquals("Lidocaine", session.value.events.last().label)
        assertTrue(session.value.events.last().clinicalData?.overrideAcknowledged == true)
        assertEquals(1, persisted.size)
        assertEquals(1, confirmations.size)
    }

    @Test
    fun active_store_refuses_a_different_unfinished_session_without_changing_the_json() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        clearAclsPreferences()
        val original = sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8").copy(id = "original")
        val replacement = sessionFor(pediatricAlgorithm.id, PatientMode.PEDIATRIC, "cpr6").copy(id = "replacement")

        assertTrue(AclsStore.saveActive(context, original))
        val preferences = context.getSharedPreferences("medos_acls_prefs", android.content.Context.MODE_PRIVATE)
        val originalJson = preferences.getString("acls_active_v1", null)

        assertFalse(AclsStore.saveActive(context, replacement))
        assertEquals(originalJson, preferences.getString("acls_active_v1", null))
        assertEquals("original", AclsStore.loadAnyActive(context)?.id)
        clearAclsPreferences()
    }

    @Test
    fun hub_resume_opens_the_saved_session_directly_without_replacing_its_json() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        clearAclsPreferences()
        AclsStore.saveActive(
            context,
            sessionFor(pediatricAlgorithm.id, PatientMode.PEDIATRIC, "cpr6").copy(
                id = "peds-active",
                soundOn = false,
                voiceOn = false,
            ),
        )
        val preferences = context.getSharedPreferences("medos_acls_prefs", android.content.Context.MODE_PRIVATE)
        val savedJson = preferences.getString("acls_active_v1", null)
        composeRule.setContent { AclsScreen() }

        composeRule.onNodeWithText("Resume active").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("code-clock").assertIsDisplayed()
        composeRule.onNodeWithText("START CODE").assertDoesNotExist()
        assertEquals(savedJson, preferences.getString("acls_active_v1", null))
        clearAclsPreferences()
    }

    @Test
    fun hub_blocks_a_different_algorithm_until_the_active_code_is_explicitly_resolved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        clearAclsPreferences()
        AclsStore.saveActive(context, sessionFor(pediatricAlgorithm.id, PatientMode.PEDIATRIC, "cpr6").copy(id = "peds-active"))
        var opened: String? = null
        composeRule.setContent { AclsHubScreen(onOpen = { opened = it }) }

        composeRule.onNodeWithText("CODE — Cardiac Arrest").performClick()

        composeRule.onNodeWithText("Active code still running").assertIsDisplayed()
        assertEquals(null, opened)
        clearAclsPreferences()
    }

    @Test
    fun system_back_during_a_running_code_requires_confirmation_before_leaving() {
        clearAclsPreferences()
        var backCount = 0
        var running = false
        val showAlgorithm = mutableStateOf(true)
        composeRule.setContent {
            if (showAlgorithm.value) {
                AclsAlgorithmScreen(
                    adultAlgorithm,
                    onBack = { backCount++; showAlgorithm.value = false },
                    onOpenAlgo = {},
                    onRunningStateChange = { running = it },
                )
            }
        }
        composeRule.onNodeWithText("START CODE").performClick()
        composeRule.runOnIdle { assertTrue(running) }

        Espresso.pressBack()

        composeRule.onNodeWithText("Leave running code?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Audible reminders, voice logging, the metronome, and the active notification stop until you resume.",
            substring = true,
        ).assertIsDisplayed()
        assertEquals(0, backCount)
        composeRule.onNodeWithText("Leave and keep active").performClick()
        composeRule.runOnIdle {
            assertEquals(1, backCount)
            assertFalse(running)
        }
        clearAclsPreferences()
    }

    @Test
    fun compact_production_code_bar_keeps_clock_terminal_actions_and_active_mic_in_bounds_at_large_font() {
        val session = sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8").copy(
            voiceLogOn = true,
            soundOn = true,
            voiceOn = true,
            narrateOn = true,
            metronomeOn = true,
        )
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) {
                Box(Modifier.width(320.dp)) {
                    AclsCodeBottomBar(
                        session = session,
                        sessionElapsedMs = 754_000L,
                        armEnd = null,
                        onToggleSound = {},
                        onToggleVoice = {},
                        onToggleNarrate = {},
                        onToggleMetronome = {},
                        onEditMetronomeRate = {},
                        onToggleVoiceLog = {},
                        onRosc = {},
                        onEnd = {},
                    )
                }
            }
        }

        val root = composeRule.onNodeWithTag("acls-bottom-bar").fetchSemanticsNode().boundsInRoot
        val controls = listOf(
            composeRule.onNodeWithTag("code-clock"),
            composeRule.onNodeWithTag("bottom-rosc"),
            composeRule.onNodeWithTag("bottom-end"),
            composeRule.onNodeWithContentDescription(
                "Turn voice logging off. Commands must start with log or record.",
            ),
        )
        controls.forEach { control ->
            control.assertIsDisplayed()
            val bounds = control.fetchSemanticsNode().boundsInRoot
            assertTrue("control starts inside compact bar", bounds.left >= root.left - 0.5f)
            assertTrue("control ends inside compact bar", bounds.right <= root.right + 0.5f)
        }
        val mic = composeRule.onNodeWithContentDescription(
            "Turn voice logging off. Commands must start with log or record.",
        ).fetchSemanticsNode()
        assertEquals("On", mic.config[SemanticsProperties.StateDescription])
    }

    @Test
    fun active_voice_logging_shows_and_announces_the_required_wake_grammar() {
        composeRule.setContent { AclsVoiceCommandGuidance() }

        composeRule.onNodeWithTag("acls-voice-command-guidance").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Voice logging: say “log …” or “record …” — for example, “log epinephrine” or “record nonshockable rhythm”.",
        ).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(
            "Voice logging requires commands beginning with log or record. Examples: log epinephrine; record nonshockable rhythm.",
        ).assertIsDisplayed()
    }

    @Test
    fun notification_permission_is_declared_and_denied_status_is_honest_and_visible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS,
        )
        assertTrue(packageInfo.requestedPermissions.orEmpty().contains(android.Manifest.permission.POST_NOTIFICATIONS))

        composeRule.setContent {
            AclsNotificationStatusBanner(AclsNotificationPermissionState.DENIED)
        }

        composeRule.onNodeWithTag("acls-notification-status").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Active notification unavailable (permission denied). Code timers still work while this MedOS code screen remains active.",
        ).assertIsDisplayed()
    }

    @Test
    fun notification_request_completion_is_persisted_and_cleared_after_a_later_grant() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AclsNotificationRequestStore.clear(context)

        AclsNotificationRequestStore.recordResult(context, granted = false)
        assertTrue(AclsNotificationRequestStore.wasCompleted(context))

        AclsNotificationRequestStore.recordResult(context, granted = true)
        assertFalse(AclsNotificationRequestStore.wasCompleted(context))
    }

    @Test
    fun every_history_row_remains_visible_after_the_first_row() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        clearAclsPreferences()
        AclsStore.pushHistory(context, sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8").copy(id = "older", endedAt = 110_000L, outcome = Outcome.ENDED))
        AclsStore.pushHistory(context, sessionFor(pediatricAlgorithm.id, PatientMode.PEDIATRIC, "cpr6").copy(id = "newer", endedAt = 111_000L, outcome = Outcome.ROSC))
        composeRule.setContent { AclsHubScreen(onOpen = {}) }

        composeRule.onNodeWithTag("history-title-newer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("history-title-older").performScrollTo().assertIsDisplayed()
        clearAclsPreferences()
    }

    @Test
    fun core_bedside_controls_expose_descriptions_and_at_least_48dp_touch_targets() {
        val session = mutableStateOf(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8"))
        composeRule.setContent {
            AclsBedsideControlHarness(adultAlgorithm, session, coordinator(adultAlgorithm, mutableListOf(), mutableListOf(), mutableListOf()))
        }
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

        composeRule.onNodeWithContentDescription("Log Amiodarone").assertExists()
        composeRule.onNodeWithContentDescription("Record ROSC").assertExists()
        assertTrue(composeRule.onNodeWithTag("medication-amiodarone").fetchSemanticsNode().boundsInRoot.height >= 48f * density - 0.5f)
        assertTrue(composeRule.onNodeWithTag("bottom-rosc").fetchSemanticsNode().boundsInRoot.height >= 48f * density - 0.5f)
    }

    @Test
    fun algorithm_back_control_exposes_a_48dp_target_and_description() {
        clearAclsPreferences()
        composeRule.setContent { AclsAlgorithmScreen(adultAlgorithm, onBack = {}, onOpenAlgo = {}) }
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

        val node = composeRule.onNodeWithContentDescription("Back from Adult Cardiac Arrest").assertExists().fetchSemanticsNode()
        assertTrue(node.boundsInRoot.height >= 48f * density - 0.5f)
    }

    @Test
    fun algorithm_rosc_choice_terminals_through_the_coordinator_and_writes_one_history_item() {
        val session = mutableStateOf(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "rosc-check"))
        val history = mutableListOf<CodeSession>()
        composeRule.setContent {
            AclsBedsideControlHarness(adultAlgorithm, session, coordinator(adultAlgorithm, mutableListOf(), history, mutableListOf()))
        }

        composeRule.onNodeWithText("ROSC achieved", useUnmergedTree = true).performClick()

        assertEquals(Outcome.ROSC, session.value.outcome)
        assertEquals(1, history.size)
    }

    @Test
    fun bottom_rosc_control_terminals_through_the_coordinator_and_writes_one_history_item() {
        val session = mutableStateOf(sessionFor(adultAlgorithm.id, PatientMode.ADULT, "cpr8"))
        val history = mutableListOf<CodeSession>()
        composeRule.setContent {
            AclsBedsideControlHarness(adultAlgorithm, session, coordinator(adultAlgorithm, mutableListOf(), history, mutableListOf()))
        }

        composeRule.onNodeWithTag("bottom-rosc").performClick()
        composeRule.onNodeWithTag("bottom-rosc").performClick()

        assertEquals(Outcome.ROSC, session.value.outcome)
        assertEquals(1, history.size)
    }

    @Test
    fun pediatric_missing_weight_medication_opens_weight_prompt_without_clinical_effects_then_sets_weight_through_gateway() {
        val session = mutableStateOf(sessionFor(pediatricAlgorithm.id, PatientMode.PEDIATRIC, "cpr6"))
        val persisted = mutableListOf<CodeSession>()
        val history = mutableListOf<CodeSession>()
        val confirmations = mutableListOf<String>()
        composeRule.setContent {
            AclsBedsideControlHarness(pediatricAlgorithm, session, coordinator(pediatricAlgorithm, persisted, history, confirmations))
        }

        composeRule.onNodeWithText("Epinephrine", useUnmergedTree = true).performClick()

        composeRule.onNodeWithTag("command-feedback").assertExists()
        composeRule.onNodeWithText("Patient weight (kg)").assertExists()
        assertTrue(persisted.isEmpty())
        assertTrue(confirmations.isEmpty())
        assertTrue(history.isEmpty())

        composeRule.onNodeWithTag("pediatric-weight-input").performTextInput("20")
        composeRule.onNodeWithTag("pediatric-weight-set").performClick()
        assertEquals(20.0, session.value.weightKg ?: -1.0, 0.001)
        assertEquals(1, persisted.size)
        assertTrue(confirmations.isEmpty())
        assertTrue(history.isEmpty())
    }

    @Test
    fun adult_shock_energy_dialog_dispatches_exact_numeric_energy_from_the_production_control() {
        var documented: Double? = null
        composeRule.setContent { AclsAdultShockEnergyDialog(onLogEnergy = { documented = it }, onLogWithoutEnergy = {}, onDismiss = {}) }
        composeRule.onNodeWithTag("adult-shock-energy").performTextInput("360")
        composeRule.onNodeWithTag("adult-log-energy").performClick()
        assertEquals(360.0, documented ?: -1.0, 0.001)
    }

    @Test
    fun adult_shock_energy_dialog_exposes_explicit_no_energy_option_from_the_production_control() {
        var noEnergyCount = 0
        composeRule.setContent { AclsAdultShockEnergyDialog(onLogEnergy = {}, onLogWithoutEnergy = { noEnergyCount++ }, onDismiss = {}) }
        composeRule.onNodeWithTag("adult-log-without-energy").performClick()
        assertEquals(1, noEnergyCount)
    }

    @Test
    fun adult_shock_energy_dialog_keeps_invalid_input_open_without_dispatch_then_accepts_valid_energy() {
        var documented: Double? = null
        composeRule.setContent { AclsAdultShockEnergyDialog(onLogEnergy = { documented = it }, onLogWithoutEnergy = {}, onDismiss = {}) }
        composeRule.onNodeWithTag("adult-log-energy").performClick()
        composeRule.onNodeWithText("Enter a finite positive shock energy.").assertExists()
        assertEquals(null, documented)
        composeRule.onNodeWithTag("adult-shock-energy").performTextInput("360")
        composeRule.onNodeWithTag("adult-log-energy").performClick()
        assertEquals(360.0, documented ?: -1.0, 0.001)
    }

    private fun coordinator(algorithm: com.example.myapplication.data.Algorithm, persisted: MutableList<CodeSession>, history: MutableList<CodeSession>, confirmations: MutableList<String>) =
        AclsBedsideCoordinator(algorithm, onPersist = persisted::add, onHistory = history::add, onConfirmation = { confirmations += "confirmed" })

    private fun clearAclsPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("medos_acls_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun sessionFor(algoId: String, mode: PatientMode, nodeId: String) = CodeSession(
        id = "test-session",
        algoId = algoId,
        startedAt = 100_000L,
        startedElapsedMs = 0L,
        clockVersion = AclsEngine.CLOCK_VERSION,
        clockOffsetMs = 0L,
        mode = mode,
        currentNodeId = nodeId,
        path = listOf(nodeId),
    )
}
