package com.example.myapplication.data

import com.example.myapplication.ui.AclsBackTarget
import com.example.myapplication.ui.AclsMedicationRequestDecision
import com.example.myapplication.ui.AclsMedicationSafety
import com.example.myapplication.ui.AclsNotificationPermissionPolicy
import com.example.myapplication.ui.AclsNotificationPermissionState
import com.example.myapplication.ui.AclsNotificationRequestHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AclsSafetyTest {
    private val adultAlgorithm = AclsAlgorithms.byId("cardiac-arrest")!!
    private val pediatricAlgorithm = AclsAlgorithms.byId("pediatric-cardiac-arrest")!!
    private val amiodarone = adultAlgorithm.nodes.getValue("cpr8").meds!!.single { it.name == "Amiodarone" }
    private val lidocaine = adultAlgorithm.nodes.getValue("cpr8").meds!!.single { it.name == "Lidocaine" }

    @Test
    fun partial_hypothesis_never_dispatches_and_its_final_dispatches_once() {
        val gate = AclsVoiceCommandGate(duplicateWindowMs = 1_500L)

        assertNull(gate.onPartial(listOf("log shock"), nowMs = 1_000L))
        assertEquals("shock", gate.onFinal(listOf("log shock"), nowMs = 1_100L))
        assertNull(gate.onFinal(listOf("record shock"), nowMs = 1_200L))
        assertEquals("shock", gate.onFinal(listOf("record shock"), nowMs = 2_601L))
    }

    @Test
    fun only_the_top_final_hypothesis_can_become_a_clinical_command() {
        val gate = AclsVoiceCommandGate()

        assertNull(gate.onFinal(listOf("epidural", "log epi"), nowMs = 1_000L))
        assertEquals("epi", gate.onFinal(listOf("log epi", "epidural"), nowMs = 2_000L))
    }

    @Test
    fun voice_parser_uses_word_boundaries_for_short_medication_aliases() {
        assertNull(AclsVoiceCommandParser.parse("epidural infusion"))
        assertNull(AclsVoiceCommandParser.parse("review the image"))
        assertEquals("epi", AclsVoiceCommandParser.parse("log epi now"))
        assertEquals("mag", AclsVoiceCommandParser.parse("record mag now"))
    }

    @Test
    fun voice_parser_distinguishes_shock_action_from_exact_rhythm_phrases() {
        val cases = mapOf(
            "log shock" to "shock",
            "record shock delivered" to "shock",
            "log rhythm shockable" to "rhythm-shockable",
            "record shockable rhythm" to "rhythm-shockable",
            "log rhythm nonshockable" to "rhythm-nonshockable",
            "record rhythm is non-shockable" to "rhythm-nonshockable",
            "log do not shock" to "rhythm-nonshockable",
        )

        cases.forEach { (spoken, expected) ->
            assertEquals(spoken, expected, AclsVoiceCommandParser.parse(spoken))
        }
    }

    @Test
    fun standalone_rhythm_phrases_never_mutate_state_without_the_wake_verb() {
        val bare = listOf("non shockable", "non-shockable", "nonshockable", "shockable", "shockable rhythm")
        bare.forEach { spoken -> assertNull(spoken, AclsVoiceCommandParser.parse(spoken)) }

        assertEquals("rhythm-nonshockable", AclsVoiceCommandParser.parse("record nonshockable rhythm"))
        assertEquals("rhythm-shockable", AclsVoiceCommandParser.parse("log shockable rhythm"))
    }

    @Test
    fun negated_medication_and_shock_phrases_never_dispatch_positive_tokens() {
        val withheldMedicationPhrases = listOf(
            "no epi",
            "do not give epinephrine",
            "hold amiodarone",
            "without epinephrine",
        )
        val bareNonshockablePhrases = listOf(
            "don't shock",
            "not a shockable rhythm",
            "non shockable",
            "not shockable",
            "do not shock",
            "no shock",
        )

        withheldMedicationPhrases.forEach { spoken ->
            assertNull(spoken, AclsVoiceCommandParser.parse(spoken))
        }
        bareNonshockablePhrases.forEach { spoken ->
            assertNull(spoken, AclsVoiceCommandParser.parse(spoken))
        }
        assertEquals("rhythm-nonshockable", AclsVoiceCommandParser.parse("record not a shockable rhythm"))
        assertEquals("epi", AclsVoiceCommandParser.parse("log epi"))
    }

    @Test
    fun high_risk_voice_commands_require_log_or_record_wake_grammar() {
        val explicitPositives = mapOf(
            "epi" to listOf("log epi", "record epinephrine", "log epinephrine given"),
            "amio" to listOf("log amio", "record amiodarone", "log amiodarone administered"),
            "lido" to listOf("log lido", "record lidocaine", "log lidocaine administered"),
            "bicarb" to listOf("log bicarb", "record bicarbonate", "log bicarbonate given"),
            "calcium" to listOf("log calcium", "record calcium", "log calcium given"),
            "mag" to listOf("log mag", "record magnesium", "log magnesium administered"),
            "shock" to listOf("log shock", "record shock", "log shock delivered"),
            "rhythm-shockable" to listOf("log shockable rhythm", "record rhythm is shockable"),
            "rhythm-nonshockable" to listOf("record nonshockable rhythm", "log rhythm is non shockable"),
        )

        explicitPositives.forEach { (expected, utterances) ->
            utterances.forEach { spoken ->
                assertEquals(spoken, expected, AclsVoiceCommandParser.parse(spoken))
            }
        }
    }

    @Test
    fun bare_and_question_equivalent_clinical_phrases_never_dispatch() {
        val unsafeWithoutWake = listOf(
            "epi", "epi?", "epinephrine", "epinephrine given", "epinephrine given?",
            "amiodarone", "amiodarone administered?", "lidocaine", "bicarbonate given",
            "calcium was given?", "magnesium administered", "shock", "shock?",
            "shock delivered", "shock delivered?", "shockable rhythm", "shockable rhythm?",
            "nonshockable rhythm", "not shockable", "do not shock", "was epinephrine given",
            "was shock delivered", "is this rhythm shockable",
        )

        unsafeWithoutWake.forEach { spoken ->
            assertNull(spoken, AclsVoiceCommandParser.parse(spoken))
        }
    }

    @Test
    fun high_risk_voice_command_matrix_fails_closed_for_negation_and_ambient_mentions() {
        val medications = listOf(
            "epinephrine",
            "amiodarone",
            "lidocaine",
            "bicarbonate",
            "calcium",
            "magnesium",
        )
        val rejected = buildList {
            medications.forEach { medication ->
                add("don't give the $medication")
                add("please do not administer $medication now")
                add("no more $medication")
                add("$medication was not given")
                add("$medication was not administered")
                add("hold the $medication")
                add("without $medication")
                add("we discussed $medication but did not give it")
                add("log $medication was not given")
                add("record do not give $medication")
            }
            add("don't deliver a shock")
            add("please do not deliver the shock now")
            add("shock was not delivered")
            add("no more shocks")
            add("we discussed a shock but did not deliver it")
            add("log shock was not delivered")
            add("record do not deliver shock")
            add("this is not currently a shockable rhythm")
            add("record this is not currently a shockable rhythm")
            add("we discussed whether the rhythm was shockable")
            add("the patient received epinephrine earlier")
        }

        rejected.forEach { spoken ->
            assertNull(spoken, AclsVoiceCommandParser.parse(spoken))
        }
    }

    @Test
    fun voice_gate_deduplicates_synonymous_finals_that_map_to_the_same_command() {
        val synonymPairs = listOf(
            "log epi" to "record epinephrine",
            "log shock" to "record shock delivered",
            "log amio" to "record amiodarone",
        )

        synonymPairs.forEach { (first, repeatedSynonym) ->
            val gate = AclsVoiceCommandGate(duplicateWindowMs = 1_500L)
            val expected = AclsVoiceCommandParser.parse(first)
            assertEquals(expected, gate.onFinal(listOf(first), nowMs = 1_000L))
            assertNull(gate.onFinal(listOf(repeatedSynonym), nowMs = 1_200L))
        }
    }

    @Test
    fun access_and_compressor_commands_require_clinical_context() {
        val accepted = mapOf(
            "log IV access obtained" to "access",
            "record I O access obtained" to "access",
            "log line placed" to "access",
            "record switch compressor" to "compressor",
            "log rotate compressor" to "compressor",
        )
        val rejected = listOf(
            "line",
            "central line infection",
            "switch",
            "switch medication",
            "compressor",
            "access",
        )

        accepted.forEach { (spoken, expected) ->
            assertEquals(spoken, expected, AclsVoiceCommandParser.parse(spoken))
        }
        rejected.forEach { spoken ->
            assertNull(spoken, AclsVoiceCommandParser.parse(spoken))
        }
    }

    @Test
    fun notification_permission_policy_is_explicit_for_api_33_and_remains_optional_for_code_operation() {
        assertEquals(
            AclsNotificationPermissionState.AVAILABLE,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 32,
                granted = false,
                requestCompleted = false,
                notificationsEnabled = true,
                channelImportance = 3,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.REQUEST_REQUIRED,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 33,
                granted = false,
                requestCompleted = false,
                notificationsEnabled = false,
                channelImportance = null,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.DENIED,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 33,
                granted = false,
                requestCompleted = true,
                notificationsEnabled = false,
                channelImportance = null,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.AVAILABLE,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 35,
                granted = true,
                requestCompleted = true,
                notificationsEnabled = true,
                channelImportance = 3,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.SYSTEM_DISABLED,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 35,
                granted = true,
                requestCompleted = false,
                notificationsEnabled = false,
                channelImportance = 3,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.CHANNEL_BLOCKED,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 35,
                granted = true,
                requestCompleted = false,
                notificationsEnabled = true,
                channelImportance = 0,
                postFailed = false,
            ),
        )
        assertEquals(
            AclsNotificationPermissionState.POST_FAILED,
            AclsNotificationPermissionPolicy.resolve(
                sdkInt = 35,
                granted = true,
                requestCompleted = false,
                notificationsEnabled = true,
                channelImportance = 3,
                postFailed = true,
            ),
        )
    }

    @Test
    fun notification_request_history_persists_denial_but_resets_after_permission_is_granted() {
        assertTrue(AclsNotificationRequestHistory.initial(storedCompleted = true, permissionGranted = false))
        assertFalse(AclsNotificationRequestHistory.initial(storedCompleted = true, permissionGranted = true))
        assertTrue(AclsNotificationRequestHistory.afterResult(granted = false))
        assertFalse(AclsNotificationRequestHistory.afterResult(granted = true))
    }

    @Test
    fun active_session_guard_allows_updates_but_rejects_an_unfinished_replacement() {
        val active = session("active", adultAlgorithm.id)
        val update = active.copy(notes = "updated")
        val other = session("replacement", pediatricAlgorithm.id)

        assertTrue(AclsActiveSessionGuard.canSave(active, update))
        assertFalse(AclsActiveSessionGuard.canSave(active, other))
        assertTrue(AclsActiveSessionGuard.canSave(active.copy(endedAt = 123L), other))
        assertTrue(AclsActiveSessionGuard.canSave(null, other))
    }

    @Test
    fun internal_back_precedence_is_manual_then_algorithm_then_app() {
        assertEquals(AclsBackTarget.MANUAL, AclsBackTarget.resolve(manualOpen = true, algorithmOpen = true))
        assertEquals(AclsBackTarget.ALGORITHM, AclsBackTarget.resolve(manualOpen = false, algorithmOpen = true))
        assertEquals(AclsBackTarget.APP, AclsBackTarget.resolve(manualOpen = false, algorithmOpen = false))
    }

    @Test
    fun conflicting_antiarrhythmic_is_rejected_until_the_exact_pending_medication_is_confirmed() {
        val original = AclsEngine.dispatch(
            session("active", adultAlgorithm.id),
            adultAlgorithm,
            AclsCommand.GiveMedication(amiodarone, "IV/IO"),
            nowElapsedMs = 1_000L,
            nowWallMs = 101_000L,
        ).session
        val requested = AclsCommand.GiveMedication(lidocaine, "IV/IO")

        val rejected = AclsEngine.dispatch(original, adultAlgorithm, requested, 2_000L, 102_000L)
        val decision = AclsMedicationSafety.evaluate(original, requested)

        assertFalse(rejected.accepted)
        assertSame(original, rejected.session)
        assertTrue(decision is AclsMedicationRequestDecision.ConfirmOverride)
        val pending = (decision as AclsMedicationRequestDecision.ConfirmOverride).pending
        assertSame(lidocaine, pending.command.medication)
        assertEquals("IV/IO", pending.command.route)

        val confirmedCommand = AclsMedicationSafety.confirm(pending)
        val confirmed = AclsEngine.dispatch(original, adultAlgorithm, confirmedCommand, 2_000L, 102_000L)

        assertTrue(confirmed.accepted)
        assertEquals("Lidocaine", confirmed.session.events.last().label)
        assertTrue(confirmed.session.events.last().clinicalData?.overrideAcknowledged == true)
    }

    private fun session(id: String, algorithmId: String) = CodeSession(
        id = id,
        algoId = algorithmId,
        startedAt = 100_000L,
        startedElapsedMs = 0L,
        clockVersion = AclsEngine.CLOCK_VERSION,
        clockOffsetMs = 0L,
        currentNodeId = "cpr8",
        path = listOf("cpr8"),
        mode = if (algorithmId == pediatricAlgorithm.id) PatientMode.PEDIATRIC else PatientMode.ADULT,
    )
}
