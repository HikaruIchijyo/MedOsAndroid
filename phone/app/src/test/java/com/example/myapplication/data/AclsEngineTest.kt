package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.myapplication.ui.AclsCadence
import com.example.myapplication.ui.AclsBedsideCoordinator
import com.example.myapplication.ui.AclsEffectRegistry
import com.example.myapplication.ui.AclsFanfareGate
import com.example.myapplication.ui.AclsUiAction
import com.example.myapplication.ui.AclsUiGateway

class AclsEngineTest {

    private val adultAlgorithm = AclsAlgorithms.byId("cardiac-arrest")!!
    private val pediatricAlgorithm = AclsAlgorithms.byId("pediatric-cardiac-arrest")!!
    private val bradycardiaAlgorithm = AclsAlgorithms.byId("bradycardia")!!
    private val adultEpinephrine = adultAlgorithm.nodes.getValue("cpr6").meds!!.single { it.name == "Epinephrine" }
    private val pediatricEpinephrine = pediatricAlgorithm.nodes.getValue("cpr6").meds!!.single { it.name == "Epinephrine" }
    private val lidocaine = adultAlgorithm.nodes.getValue("cpr8").meds!!.single { it.name == "Lidocaine" }
    private val amiodarone = adultAlgorithm.nodes.getValue("cpr8").meds!!.single { it.name == "Amiodarone" }

    @Test
    fun rosc_command_ends_session_at_injected_wall_time_and_stops_cpr() {
        val result = AclsEngine.dispatch(
            runningSession(mode = PatientMode.ADULT, cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L),
            adultAlgorithm,
            AclsCommand.Rosc,
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertTrue(result.accepted)
        assertEquals(Outcome.ROSC, result.session.outcome)
        assertEquals(109_000L, result.session.endedAt)
        assertNull(result.session.cprStartedAt)
        assertEquals(EventType.CPR_STOP, result.session.events[result.session.events.lastIndex - 1].type)
    }

    @Test
    fun rhythm_check_stops_active_cpr_interval() {
        val result = AclsEngine.dispatch(
            runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L),
            adultAlgorithm,
            AclsCommand.RhythmCheck("VF"),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertTrue(result.accepted)
        assertNull(result.session.cprStartedAt)
        assertEquals(EventType.CPR_STOP, result.session.events.last { it.type == EventType.CPR_STOP }.type)
    }

    @Test
    fun pediatric_weight_based_med_records_actual_mg() {
        val result = AclsEngine.dispatch(
            runningSession(mode = PatientMode.PEDIATRIC, weightKg = 35.0),
            pediatricAlgorithm,
            AclsCommand.GiveMedication(pediatricEpinephrine, route = "IV/IO", overrideAcknowledged = false),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertTrue(result.accepted)
        assertEquals(0.35, result.session.events.last().clinicalData?.amount ?: -1.0, 0.001)
        assertEquals("mg", result.session.events.last().clinicalData?.unit)
        assertEquals("IV/IO", result.session.events.last().clinicalData?.route)
    }

    @Test
    fun pediatric_shock_records_joules_and_joules_per_kg() {
        val result = AclsEngine.dispatch(
            runningSession(mode = PatientMode.PEDIATRIC, weightKg = 20.0).copy(currentNodeId = "shock1"),
            pediatricAlgorithm,
            AclsCommand.DeliverShock,
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertTrue(result.accepted)
        assertEquals(40.0, result.session.events.last().clinicalData?.energyJ ?: -1.0, 0.001)
        assertEquals(2.0, result.session.events.last().clinicalData?.energyJPerKg ?: -1.0, 0.001)
    }

    @Test
    fun conflicting_antiarrhythmic_requires_acknowledged_override_without_mutating_session() {
        val afterAmiodarone = sessionWithMedication(amiodarone)

        val result = AclsEngine.dispatch(
            afterAmiodarone,
            adultAlgorithm,
            AclsCommand.GiveMedication(lidocaine, "IV/IO", false),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertFalse(result.accepted)
        assertEquals(afterAmiodarone, result.session)
    }

    @Test
    fun rejected_pediatric_weight_based_action_leaves_session_identical() {
        val session = runningSession(mode = PatientMode.PEDIATRIC, weightKg = null)

        val result = AclsEngine.dispatch(
            session,
            pediatricAlgorithm,
            AclsCommand.GiveMedication(pediatricEpinephrine, "IV/IO", false),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertFalse(result.accepted)
        assertEquals(session, result.session)
    }

    @Test
    fun algorithm_rosc_choice_uses_the_same_terminal_command() {
        val choice = adultAlgorithm.nodes.getValue("rosc-check").choices!!.first { it.to == "rosc" }

        val result = AclsEngine.dispatch(
            runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L).copy(currentNodeId = "rosc-check"),
            adultAlgorithm,
            AclsCommand.Choose(choice),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertEquals(Outcome.ROSC, result.session.outcome)
        assertEquals(109_000L, result.session.endedAt)
        assertNull(result.session.cprStartedAt)
    }

    @Test
    fun metrics_use_completed_cpr_intervals() {
        val session = runningSession(
            cprStartedAt = 300_000L,
            events = listOf(
                cprEvent(EventType.CPR_START, 1_000L), cprEvent(EventType.CPR_STOP, 121_000L),
                cprEvent(EventType.CPR_START, 130_000L), cprEvent(EventType.CPR_STOP, 250_000L),
            ),
        )

        assertEquals(120_000L, AclsEngine.metrics(session).meanCycleMs)
    }

    @Test
    fun terminal_command_rejection_returns_the_identical_session() {
        val session = runningSession().copy(endedAt = 110_000L, outcome = Outcome.ROSC)

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.RhythmCheck("VF"), 10_000L, 110_000L)

        assertFalse(result.accepted)
        assertSame(session, result.session)
    }

    @Test
    fun mode_mismatch_rejection_returns_the_identical_session() {
        val session = runningSession(mode = PatientMode.PEDIATRIC).copy(algoId = adultAlgorithm.id)

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.RhythmCheck("VF"), 9_000L, 109_000L)

        assertFalse(result.accepted)
        assertSame(session, result.session)
    }

    @Test
    fun retrograde_event_clock_rejection_returns_the_identical_session() {
        val session = runningSession(events = listOf(cprEvent(EventType.NOTE, 9_000L)))

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.RhythmCheck("VF"), 8_000L, 109_001L)

        assertFalse(result.accepted)
        assertSame(session, result.session)
    }

    @Test
    fun rhythm_check_rejects_elapsed_time_before_the_active_cpr_start() {
        val session = runningSession(cprStartedAt = 105_000L, cprStartedElapsedMs = 5_000L)

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.RhythmCheck("VF"), 4_999L, 106_000L)

        assertFalse(result.accepted)
        assertSame(session, result.session)
    }

    @Test
    fun quick_rhythm_uses_canonical_rhythm_check_and_stops_cpr() {
        val result = AclsEngine.dispatch(
            runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L),
            adultAlgorithm,
            AclsCommand.LogQuick(EventType.RHYTHM, "VF"),
            9_000L,
            109_000L,
        )

        assertTrue(result.accepted)
        assertNull(result.session.cprStartedAt)
        assertEquals(listOf(EventType.CPR_STOP, EventType.RHYTHM), result.session.events.map { it.type })
        assertEquals("Rhythm: VF", result.session.events.last().label)
    }

    @Test
    fun quick_cpr_commands_delegate_to_canonical_cpr_state_transitions() {
        val started = AclsEngine.dispatch(
            runningSession(), adultAlgorithm, AclsCommand.LogQuick(EventType.CPR_START, "ignored"), 1_000L, 101_000L,
        )
        val stopped = AclsEngine.dispatch(
            started.session, adultAlgorithm, AclsCommand.LogQuick(EventType.CPR_STOP, "ignored"), 2_000L, 102_000L,
        )

        assertTrue(started.accepted)
        assertEquals(101_000L, started.session.cprStartedAt)
        assertTrue(stopped.accepted)
        assertNull(stopped.session.cprStartedAt)
        assertEquals(listOf(EventType.CPR_START, EventType.CPR_STOP), stopped.session.events.map { it.type })
    }

    @Test
    fun pediatric_manual_shock_with_noncanonical_energy_is_rejected_without_mutation() {
        val session = runningSession(mode = PatientMode.PEDIATRIC, weightKg = 20.0).copy(currentNodeId = "shock1")

        val result = AclsEngine.dispatch(session, pediatricAlgorithm, AclsCommand.DeliverShockAtEnergy(100.0), 9_000L, 109_000L)

        assertFalse(result.accepted)
        assertSame(session, result.session)
    }

    @Test
    fun transcript_times_are_relative_to_a_large_monotonic_session_origin() {
        val started = AclsEngine.start(
            adultAlgorithm,
            nowElapsedMs = 5_000_000L,
            nowWallMs = 1_000_000L,
        )
        val logged = AclsEngine.dispatch(
            started,
            adultAlgorithm,
            AclsCommand.LogQuick(EventType.NOTE, "Nine seconds later"),
            nowElapsedMs = 5_009_000L,
            nowWallMs = 1_009_000L,
        )

        assertTrue(logged.accepted)
        assertEquals(5_000_000L, started.startedElapsedMs)
        val startAndNote = logged.session.events.filter { it.type == EventType.START || it.type == EventType.NOTE }
        assertEquals(listOf(0L, 9_000L), startAndNote.map { it.t })
        assertEquals(listOf(5_000_000L, 5_009_000L), startAndNote.map { it.elapsedMs })
    }

    @Test
    fun absolute_monotonic_markers_reject_a_retrograde_command_without_changing_relative_transcript() {
        val started = AclsEngine.start(adultAlgorithm, nowElapsedMs = 5_000_000L, nowWallMs = 1_000_000L)
        val logged = AclsEngine.dispatch(
            started, adultAlgorithm, AclsCommand.LogQuick(EventType.NOTE, "Nine seconds later"), 5_009_000L, 1_009_000L,
        ).session

        val result = AclsEngine.dispatch(
            logged, adultAlgorithm, AclsCommand.LogQuick(EventType.NOTE, "Too early"), 5_008_999L, 2_000_000L,
        )

        assertFalse(result.accepted)
        assertSame(logged, result.session)
    }

    @Test
    fun computed_weight_based_dose_rejects_nonfinite_weight() {
        assertNull(pediatricEpinephrine.computedDose(Double.NaN))
        assertNull(pediatricEpinephrine.computedDose(Double.POSITIVE_INFINITY))
    }

    @Test
    fun persistence_helpers_default_legacy_fields_and_round_trip_structured_data() {
        val clinicalData = ClinicalEventData(amount = 0.35, unit = "mg", route = "IV/IO", energyJ = 40.0, energyJPerKg = 2.0)

        assertEquals(PatientMode.PEDIATRIC, AclsStore.patientModeFromStored(null, pediatricAlgorithm.id))
        assertNull(AclsStore.clinicalEventDataFromStored(null))
        assertEquals(clinicalData, AclsStore.clinicalEventDataFromStored(AclsStore.clinicalEventDataToStored(clinicalData)))
    }

    @Test
    fun adult_shock_command_records_undocumented_energy_at_first_shock_step() {
        val session = runningSession().copy(currentNodeId = "shock1")

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.DeliverShock, 9_000L, 109_000L).session

        assertEquals(1, result.events.size)
        assertEquals(EventType.SHOCK, result.events.single().type)
        assertTrue(result.events.single().clinicalData != null)
        assertNull(result.events.single().clinicalData?.energyJ)
        assertEquals("Energy not documented", result.events.single().detail)
    }

    @Test
    fun adult_shock_command_records_undocumented_energy_at_later_shock_step() {
        val session = runningSession().copy(currentNodeId = "shock5")

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.DeliverShock, 9_000L, 109_000L).session

        assertEquals(EventType.SHOCK, result.events.single().type)
        assertTrue(result.events.single().clinicalData != null)
        assertNull(result.events.single().clinicalData?.energyJ)
        assertEquals("Energy not documented", result.events.single().detail)
    }

    @Test
    fun adult_manual_shock_records_the_explicit_documented_energy() {
        val session = runningSession().copy(currentNodeId = "shock1")

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.DeliverShockAtEnergy(360.0), 9_000L, 109_000L)

        assertTrue(result.accepted)
        assertEquals(360.0, result.session.events.single().clinicalData?.energyJ ?: -1.0, 0.001)
    }

    @Test
    fun non_rhythm_choice_logs_a_neutral_decision_without_stopping_cpr() {
        val choice = bradycardiaAlgorithm.nodes.getValue("b2").choices!!.first { it.to == "b4" }
        val session = runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L).copy(
            algoId = bradycardiaAlgorithm.id,
            currentNodeId = "b2",
        )

        val result = AclsEngine.dispatch(session, bradycardiaAlgorithm, AclsCommand.Choose(choice), 9_000L, 109_000L).session

        assertEquals(101_000L, result.cprStartedAt)
        assertEquals("Bradycardia: cardiopulmonary compromise", result.events.single().label)
        assertEquals(EventType.NOTE, result.events.single().type)
        assertFalse(result.events.single().label.startsWith("Rhythm:"))
    }

    @Test
    fun rhythm_choice_uses_rhythm_event_and_stops_cpr() {
        val choice = adultAlgorithm.nodes.getValue("rhythm1").choices!!.first { it.to == "vf" }
        val session = runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L).copy(currentNodeId = "rhythm1")

        val result = AclsEngine.dispatch(session, adultAlgorithm, AclsCommand.Choose(choice), 9_000L, 109_000L).session

        assertNull(result.cprStartedAt)
        assertEquals(EventType.RHYTHM, result.events.last().type)
    }

    @Test
    fun only_explicitly_flagged_rhythm_nodes_stop_cpr_for_a_choice() {
        val choice = NodeChoice("VF", to = "next", log = "Rhythm: VF")
        val target = AlgoNode(id = "next", kind = NodeKind.ACTION, title = "Next")
        val rhythmLike = AlgoNode(
            id = "rhythm-like", kind = NodeKind.DECISION, title = "Rhythm check",
            question = "Is the rhythm shockable?", choices = listOf(choice),
            onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
        )
        val unflaggedAlgorithm = adultAlgorithm.copy(nodes = mapOf("rhythm-like" to rhythmLike, "next" to target))
        val flaggedAlgorithm = unflaggedAlgorithm.copy(nodes = unflaggedAlgorithm.nodes +
            ("rhythm-like" to rhythmLike.copy(isRhythmCheck = true)))
        val session = runningSession(cprStartedAt = 101_000L, cprStartedElapsedMs = 1_000L).copy(currentNodeId = "rhythm-like")

        val unflagged = AclsEngine.dispatch(session, unflaggedAlgorithm, AclsCommand.Choose(choice), 9_000L, 109_000L).session
        val flagged = AclsEngine.dispatch(session, flaggedAlgorithm, AclsCommand.Choose(choice), 9_000L, 109_000L).session

        assertEquals(101_000L, unflagged.cprStartedAt)
        assertEquals(EventType.NOTE, unflagged.events.single().type)
        assertNull(flagged.cprStartedAt)
        assertEquals(EventType.RHYTHM, flagged.events.last().type)
    }

    @Test
    fun persistence_helpers_reject_malformed_wall_and_elapsed_cpr_timestamps() {
        val malformedLegacyRecord = mapOf<String, Any?>("cprStartedAt" to "junk", "cprStartedElapsedMs" to 0L)

        assertNull(AclsStore.cprStartedAtFromStored(null))
        assertNull(AclsStore.cprStartedAtFromStored(malformedLegacyRecord["cprStartedAt"]))
        assertNull(AclsStore.cprStartedAtFromStored(-1L))
        assertNull(AclsStore.cprStartedAtFromStored("999999999999999999999999"))
        assertNull(AclsStore.cprElapsedMsFromStored(null))
        assertEquals(0L, AclsStore.cprElapsedMsFromStored(malformedLegacyRecord["cprStartedElapsedMs"]))
        assertNull(AclsStore.cprElapsedMsFromStored(-1L))
        assertEquals(123L, AclsStore.cprStartedAtFromStored(123L))
        assertEquals(123L, AclsStore.cprElapsedMsFromStored(123L))
    }

    @Test
    fun active_session_rebases_absolute_markers_after_reboot_without_changing_transcript_times() {
        val stored = runningSession(
            cprStartedAt = 108_000L,
            cprStartedElapsedMs = 508_000L,
            events = listOf(
                CodeEvent("one", 5_000L, 105_000L, EventType.CPR_START, "CPR started", elapsedMs = 505_000L),
                CodeEvent("two", 10_000L, 110_000L, EventType.NOTE, "Note", elapsedMs = 510_000L),
            ),
        ).copy(startedElapsedMs = 500_000L)

        val rebased = AclsStore.rebaseActiveSession(stored, currentElapsedMs = 20_000L, currentWallMs = 115_000L)

        assertEquals(500_000L, rebased.startedElapsedMs)
        assertEquals(listOf(5_000L, 10_000L), rebased.events.map { it.t })
        assertEquals(listOf(505_000L, 510_000L), rebased.events.map { it.elapsedMs })
        assertEquals(508_000L, rebased.cprStartedElapsedMs)
        assertEquals(490_000L, rebased.clockOffsetMs)
        assertTrue(rebased.events.zipWithNext().all { (a, b) -> a.t <= b.t })
    }

    @Test
    fun wall_clock_correction_does_not_corrupt_valid_same_boot_elapsed_markers() {
        val stored = runningSession(
            cprStartedAt = 1_008_000L,
            cprStartedElapsedMs = 8_000L,
            events = listOf(CodeEvent("one", 5_000L, 1_005_000L, EventType.NOTE, "Note", elapsedMs = 5_000L)),
        ).copy(startedElapsedMs = 5_000L)

        val restored = AclsStore.rebaseActiveSession(stored, currentElapsedMs = 20_000L, currentWallMs = 900_000L)

        assertEquals(5_000L, restored.events.single().t)
        assertEquals(5_000L, restored.events.single().elapsedMs)
        assertEquals(5_000L, restored.startedElapsedMs)
        assertEquals(8_000L, restored.cprStartedElapsedMs)
    }

    @Test
    fun legacy_session_without_monotonic_origin_uses_safe_relative_defaults() {
        val restored = runningSession(events = listOf(
            CodeEvent("event", 9_000L, 109_000L, EventType.NOTE, "Legacy note"),
        )).copy(startedElapsedMs = null, clockVersion = null, clockOffsetMs = null)

        assertNull(restored.startedElapsedMs)
        assertEquals(9_000L, restored.events.single().t)
        assertEquals(9_000L, restored.events.single().elapsedMs)
    }

    @Test
    fun legacy_active_session_always_rebases_at_large_uptime_before_cpr_and_epi_dispatch() {
        val legacy = runningSession(
            cprStartedAt = 100_000L,
            cprStartedElapsedMs = 0L,
            events = listOf(
                CodeEvent("cpr", 0L, 100_000L, EventType.CPR_START, "CPR started", elapsedMs = 0L),
                CodeEvent("epi-1", 180_000L, 280_000L, EventType.MED, "Epinephrine", elapsedMs = 180_000L),
            ),
            counters = mapOf(CounterKey.CPR to 1, CounterKey.EPI to 1),
        ).copy(startedElapsedMs = null, clockVersion = null, clockOffsetMs = null)

        val restored = AclsStore.rebaseActiveSession(
            legacy,
            currentElapsedMs = 50_000_000L,
            currentWallMs = 280_000L,
        )
        val secondEpi = AclsEngine.dispatch(
            restored,
            adultAlgorithm,
            AclsCommand.GiveMedication(adultEpinephrine),
            nowElapsedMs = 50_120_000L,
            nowWallMs = 400_000L,
        )
        val stopped = AclsEngine.dispatch(
            secondEpi.session,
            adultAlgorithm,
            AclsCommand.StopCprCycle,
            nowElapsedMs = 50_120_001L,
            nowWallMs = 400_001L,
        )

        assertEquals(49_820_000L, restored.startedElapsedMs)
        assertEquals(listOf(49_820_000L, 50_000_000L), restored.events.map { it.elapsedMs })
        assertEquals(49_820_000L, restored.cprStartedElapsedMs)
        assertTrue(secondEpi.accepted)
        assertEquals(300_000L, secondEpi.session.events.last().t)
        assertEquals(listOf(120_000L), AclsEngine.metrics(secondEpi.session).epiIntervals)
        assertTrue(stopped.accepted)
        assertEquals(300_001L, AclsEngine.metrics(stopped.session).meanCycleMs)
    }

    @Test
    fun prior_build_absolute_markers_keep_cpr_and_reminder_timing_after_new_boot() {
        val priorBuild = runningSession(
            cprStartedAt = 200_000L,
            cprStartedElapsedMs = 600_000L,
            events = listOf(
                CodeEvent("start", 0L, 100_000L, EventType.START, "Code start", elapsedMs = 500_000L),
                CodeEvent("cpr", 100_000L, 200_000L, EventType.CPR_START, "CPR started", elapsedMs = 600_000L),
                CodeEvent("epi", 200_000L, 300_000L, EventType.MED, "Epinephrine", elapsedMs = 700_000L),
                CodeEvent("note", 600_000L, 700_000L, EventType.NOTE, "Later note", elapsedMs = 1_100_000L),
            ),
            counters = mapOf(CounterKey.CPR to 1, CounterKey.EPI to 1),
        ).copy(
            startedElapsedMs = 500_000L,
            elapsedClockVersion = null,
            clockVersion = null,
            clockOffsetMs = null,
        )

        val restored = AclsStore.rebaseActiveSession(priorBuild, currentElapsedMs = 20_000L, currentWallMs = 700_000L)
        val logicalNow = AclsEngine.logicalNow(restored, 20_000L)
        val reminder = AclsEngine.dispatch(
            restored,
            adultAlgorithm,
            AclsCommand.Reminder("Epinephrine due"),
            nowElapsedMs = logicalNow,
            nowWallMs = 700_000L,
        )
        val stopped = AclsEngine.dispatch(
            reminder.session,
            adultAlgorithm,
            AclsCommand.StopCprCycle,
            nowElapsedMs = logicalNow,
            nowWallMs = 700_001L,
        )

        assertEquals(100_000L, restored.cprStartedElapsedMs!! - restored.startedElapsedMs!!)
        assertEquals(listOf(0L, 100_000L, 200_000L, 600_000L), restored.events.map { it.t })
        assertEquals(400_000L, logicalNow - restored.events[2].elapsedMs)
        assertEquals(ACLS_ELAPSED_CLOCK_VERSION, restored.elapsedClockVersion)
        assertEquals(ACLS_ELAPSED_CLOCK_VERSION, AclsEngine.start(adultAlgorithm).elapsedClockVersion)
        assertTrue(reminder.accepted)
        assertTrue(stopped.accepted)
        assertEquals(500_000L, AclsEngine.metrics(stopped.session).meanCycleMs)
    }

    @Test
    fun legacy_rebase_does_not_reactivate_a_completed_cpr_cycle() {
        val legacy = runningSession(
            events = listOf(
                CodeEvent("cpr", 0L, 100_000L, EventType.CPR_START, "CPR started", elapsedMs = 0L),
                CodeEvent("stop", 120_000L, 220_000L, EventType.CPR_STOP, "CPR stopped", elapsedMs = 120_000L),
            ),
        ).copy(
            startedElapsedMs = null,
            clockVersion = null,
            clockOffsetMs = null,
            cprStartedAt = null,
            cprStartedElapsedMs = null,
        )

        val restored = AclsStore.rebaseActiveSession(legacy, currentElapsedMs = 9_000_000L, currentWallMs = 220_000L)

        assertNull(restored.cprStartedElapsedMs)
    }

    @Test
    fun legacy_rebase_preserves_explicit_zero_cpr_marker() {
        val legacy = runningSession(
            cprStartedAt = 100_000L,
            cprStartedElapsedMs = 0L,
            events = listOf(
                CodeEvent("late-cpr-log", 10_000L, 110_000L, EventType.CPR_START, "CPR started", elapsedMs = 10_000L),
            ),
        ).copy(startedElapsedMs = null, clockVersion = null, clockOffsetMs = null)

        val restored = AclsStore.rebaseActiveSession(legacy, currentElapsedMs = 9_000_000L, currentWallMs = 110_000L)

        assertEquals(restored.startedElapsedMs, restored.cprStartedElapsedMs)
    }

    @Test
    fun reboot_rebase_preserves_duration_longer_than_current_boot_and_accepts_next_dispatch() {
        val stored = runningSession(
            cprStartedAt = 500_000L,
            cprStartedElapsedMs = 900_000L,
            events = listOf(
                CodeEvent("cpr", 400_000L, 500_000L, EventType.CPR_START, "CPR started", elapsedMs = 900_000L),
                CodeEvent("note", 600_000L, 700_000L, EventType.NOTE, "Long code", elapsedMs = 1_100_000L),
            ),
            counters = mapOf(CounterKey.CPR to 1),
        ).copy(startedElapsedMs = 500_000L)

        val restored = AclsStore.rebaseActiveSession(
            stored,
            currentElapsedMs = 20_000L,
            currentWallMs = 700_000L,
        )
        val logicalNow = AclsEngine.logicalNow(restored, 25_000L)
        val stopped = AclsEngine.dispatch(
            restored,
            adultAlgorithm,
            AclsCommand.StopCprCycle,
            nowElapsedMs = logicalNow,
            nowWallMs = 705_000L,
        )

        assertTrue(restored.events.all { it.elapsedMs <= logicalNow })
        assertTrue(restored.cprStartedElapsedMs!! <= logicalNow)
        assertEquals(500_000L, restored.startedElapsedMs)
        assertTrue(stopped.accepted)
        assertEquals(listOf(400_000L, 600_000L, 605_000L), stopped.session.events.map { it.t })
        assertEquals(listOf(EventType.CPR_START, EventType.NOTE, EventType.CPR_STOP), stopped.session.events.map { it.type })
        assertEquals(205_000L, AclsEngine.metrics(stopped.session).meanCycleMs)
    }

    @Test
    fun pediatric_rescuer_context_starts_unanswered_and_is_set_through_gateway() {
        val session = AclsEngine.start(pediatricAlgorithm)
        assertNull(session.rescuerContext)

        val result = AclsUiGateway.dispatch(
            session,
            pediatricAlgorithm,
            AclsUiAction.SetRescuerContext(AclsRescuerContext.TWO_RESCUERS),
            9_000L,
            109_000L,
        )

        assertTrue(result.accepted)
        assertEquals(AclsRescuerContext.TWO_RESCUERS, result.session.rescuerContext)
        assertEquals(AclsRescuerContext.TWO_RESCUERS, AclsStore.rescuerContextFromStored("two_rescuers"))
        assertNull(AclsStore.rescuerContextFromStored(null))
    }

    @Test
    fun pediatric_bag_mask_coaching_withholds_ratio_until_rescuer_context_is_selected() {
        val cadence = AclsCadence.forContext(PatientMode.PEDIATRIC, advancedAirway = false, rescuerContext = null)

        assertTrue(cadence.rescuerSelectionRequired)
        assertNull(cadence.compressionsPerCycle)
        assertNull(cadence.breathsPerCycle)
    }

    @Test
    fun start_normalizes_invalid_weight_to_unanswered_and_keeps_valid_weight() {
        assertNull(AclsEngine.start(pediatricAlgorithm, Double.NaN).weightKg)
        assertNull(AclsEngine.start(pediatricAlgorithm, Double.POSITIVE_INFINITY).weightKg)
        assertNull(AclsEngine.start(pediatricAlgorithm, -1.0).weightKg)
        assertNull(AclsEngine.start(pediatricAlgorithm, 501.0).weightKg)
        assertEquals(20.0, AclsEngine.start(pediatricAlgorithm, 20.0).weightKg ?: -1.0, 0.0)
    }

    @Test
    fun pediatric_two_rescuer_bag_mask_cadence_uses_local_15_to_2_definition() {
        val cadence = AclsCadence.forContext(
            mode = PatientMode.PEDIATRIC,
            advancedAirway = false,
            rescuerContext = AclsRescuerContext.TWO_RESCUERS,
        )

        assertEquals(15, cadence.compressionsPerCycle)
        assertEquals(2, cadence.breathsPerCycle)
        assertNull(cadence.ventilationIntervalMs)
    }

    @Test
    fun pediatric_advanced_airway_cadence_uses_local_two_to_three_second_interval() {
        val cadence = AclsCadence.forContext(
            mode = PatientMode.PEDIATRIC,
            advancedAirway = true,
            rescuerContext = AclsRescuerContext.TWO_RESCUERS,
        )

        assertNull(cadence.compressionsPerCycle)
        assertEquals(2_500L, cadence.ventilationIntervalMs)
    }

    @Test
    fun adult_bag_mask_and_advanced_airway_cadences_use_distinct_local_intervals() {
        val bagMask = AclsCadence.forContext(PatientMode.ADULT, advancedAirway = false, AclsRescuerContext.TWO_RESCUERS)
        val advancedAirway = AclsCadence.forContext(PatientMode.ADULT, advancedAirway = true, AclsRescuerContext.TWO_RESCUERS)

        assertEquals(30, bagMask.compressionsPerCycle)
        assertEquals(2, bagMask.breathsPerCycle)
        assertEquals(6_000L, advancedAirway.ventilationIntervalMs)
    }

    @Test
    fun pediatric_one_rescuer_bag_mask_cadence_uses_local_30_to_2_definition() {
        val cadence = AclsCadence.forContext(PatientMode.PEDIATRIC, advancedAirway = false, AclsRescuerContext.ONE_RESCUER)

        assertEquals(30, cadence.compressionsPerCycle)
        assertEquals(2, cadence.breathsPerCycle)
    }

    @Test
    fun ui_gateway_rejects_invalid_pediatric_weight_without_mutating_session() {
        val session = runningSession(mode = PatientMode.PEDIATRIC, weightKg = 20.0)
        val result = AclsUiGateway.dispatch(
            session,
            pediatricAlgorithm,
            AclsUiAction.SetWeight(501.0),
            nowElapsedMs = 9_000L,
            nowWallMs = 109_000L,
        )

        assertSame(session, result.session)
        assertFalse(result.accepted)
        assertEquals("Enter a valid pediatric weight between 0.1 and 500 kg.", result.message)
    }

    @Test
    fun ui_gateway_clears_weight_only_through_explicit_clear_action() {
        val result = AclsUiGateway.dispatch(runningSession(mode = PatientMode.PEDIATRIC, weightKg = 20.0), pediatricAlgorithm, AclsUiAction.ClearWeight, 9_000L, 109_000L)

        assertTrue(result.accepted)
        assertNull(result.session.weightKg)
    }

    @Test
    fun ui_gateway_keeps_existing_rate_when_rate_is_invalid() {
        val session = runningSession().copy(compressionsPerMin = 112)
        val result = AclsUiGateway.dispatch(session, adultAlgorithm, AclsUiAction.SetCompressionRate(0), 9_000L, 109_000L)

        assertSame(session, result.session)
        assertFalse(result.accepted)
        assertEquals("Enter a compression rate from 60 to 160/min.", result.message)
    }

    @Test
    fun terminal_effect_registry_cancels_each_owned_effect_once_and_rejects_new_work() {
        val registry = AclsEffectRegistry()
        var cancelled = 0
        registry.track("metronome") { cancelled++ }
        registry.track("pulse") { cancelled++ }

        registry.cancelAll()
        registry.cancelAll()
        registry.track("late") { cancelled++ }

        assertEquals(2, cancelled)
        assertTrue(registry.isCancelled)
        assertEquals(0, registry.activeCount)
    }

    @Test
    fun rosc_fanfare_is_owned_once_and_cancellable_by_the_next_terminal_owner() {
        val gate = AclsFanfareGate()
        val registry = AclsEffectRegistry()
        var cancelled = 0

        assertTrue(gate.consume())
        assertFalse(gate.consume())
        registry.track("rosc-fanfare") { cancelled++ }
        registry.cancelAll()

        assertEquals(1, cancelled)
        assertTrue(registry.isCancelled)
    }

    @Test
    fun ui_gateway_rejects_late_setting_result_after_terminal_session() {
        val terminal = runningSession().copy(endedAt = 109_000L, outcome = Outcome.ROSC)

        val result = AclsUiGateway.dispatch(
            terminal, adultAlgorithm, AclsUiAction.UpdateSettings { it.copy(voiceLogOn = true) }, 9_000L, 109_000L,
        )

        assertFalse(result.accepted)
        assertSame(terminal, result.session)
        assertEquals("This code session has ended.", result.message)
    }

    @Test
    fun coordinator_persists_and_confirms_accepted_medication_but_not_rejected_conflict() {
        var persists = 0
        var confirmations = 0
        var histories = 0
        val coordinator = AclsBedsideCoordinator(adultAlgorithm, { persists++ }, { histories++ }, { confirmations++ })
        val accepted = coordinator.dispatch(runningSession(), AclsUiAction.Clinical(AclsCommand.GiveMedication(amiodarone, "IV/IO")), 9_000L, 109_000L, confirmationRequested = true)
        val rejected = coordinator.dispatch(accepted.session, AclsUiAction.Clinical(AclsCommand.GiveMedication(lidocaine, "IV/IO")), 10_000L, 110_000L)

        assertTrue(accepted.accepted)
        assertFalse(rejected.accepted)
        assertEquals(1, persists)
        assertEquals(1, confirmations)
        assertEquals(0, histories)
    }

    private fun runningSession(
        mode: PatientMode = PatientMode.ADULT,
        weightKg: Double? = null,
        cprStartedAt: Long? = null,
        cprStartedElapsedMs: Long? = null,
        events: List<CodeEvent> = emptyList(),
        counters: Map<CounterKey, Int> = emptyMap(),
    ) = CodeSession(
        id = "session",
        algoId = if (mode == PatientMode.PEDIATRIC) pediatricAlgorithm.id else adultAlgorithm.id,
        startedAt = 100_000L,
        startedElapsedMs = 0L,
        clockVersion = AclsEngine.CLOCK_VERSION,
        clockOffsetMs = 0L,
        currentNodeId = "cpr6",
        path = listOf("start", "cpr6"),
        mode = mode,
        weightKg = weightKg,
        cprStartedAt = cprStartedAt,
        cprStartedElapsedMs = cprStartedElapsedMs,
        events = events,
        counters = counters,
    )

    private fun sessionWithMedication(medication: MedDose): CodeSession = runningSession(
        events = listOf(
            CodeEvent(
                id = "amio",
                t = 1_000L,
                at = 101_000L,
                type = EventType.MED,
                label = medication.name,
                clinicalData = ClinicalEventData(amount = 300.0, unit = "mg", route = "IV/IO"),
            ),
        ),
        counters = mapOf(medication.counter!! to 1),
    )

    private fun cprEvent(type: EventType, t: Long) = CodeEvent(
        id = "$type-$t",
        t = t,
        at = 100_000L + t,
        type = type,
        label = if (type == EventType.CPR_START) "CPR started" else "CPR stopped",
    )
}
