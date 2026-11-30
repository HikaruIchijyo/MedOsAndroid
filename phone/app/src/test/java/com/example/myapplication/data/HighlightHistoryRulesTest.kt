package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class HighlightHistoryRulesTest {
    private val operation = "00000000-0000-0000-0000-000000000001"
    private val value = StudyHighlight("uworld","1","article","x","","", 0, 1,
        HighlightColor.BLUE, HighlightStyle.HIGHLIGHT,"a")
    private val mutation = HighlightMutation("legacy", 1, 0, false, value)
    private val event = HighlightRecordEvent(HighlightRecord("legacy", 1, 1, 3, false, value),"desktop", operation)

    @Test fun sealed_tail_requires_next_sequence_and_exact_prior_revision() {
        assertTrue(HistoryRules.validNext(event, 2, 1, null))
        assertFalse(HistoryRules.validNext(event, 1, 1, null))
        assertFalse(HistoryRules.validNext(event, 2, 1, event.record))
        assertTrue(HistoryRules.validNext(HighlightResetEvent(4, 2,"desktop", operation), 3, 1, null))
        assertFalse(HistoryRules.validNext(HighlightResetEvent(4, 3,"desktop", operation), 3, 1, null))
    }

    @Test fun historical_delivery_requires_the_released_request_and_all_available_evidence() {
        val push = HighlightPush(operation, mutation)
        assertTrue(HistoryRules.matches(event, "desktop", push, 1, null))
        assertFalse(HistoryRules.matches(event, "desktop", push, 0, null))
        assertFalse(HistoryRules.matches(event, "elsewhere", push, 1, null))
        assertFalse(HistoryRules.matches(event, "desktop", push.copy(mutation = mutation.copy(value = value.copy(note = "b"))), 1, null))
        assertFalse(HistoryRules.matches(event, "desktop", push, 1, HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 0, false)))
    }

    @Test fun acknowledgement_requires_complete_coverage_even_for_zero() {
        assertFalse(HistoryRules.needsAck(false, 0, null))
        assertTrue(HistoryRules.needsAck(true, 0, null))
        assertFalse(HistoryRules.needsAck(true, 0, 0))
        assertTrue(HistoryRules.needsAck(true, 7, 6))
    }
    @Test fun prior_revision_from_another_generation_or_entity_cannot_validate_a_record() {
        val edit = event.copy(record = event.record.copy(revision = 2, sequence = 4))
        assertFalse(HistoryRules.validNext(edit, 3, 1, event.record.copy(entityId = "other")))
        assertFalse(HistoryRules.validNext(edit, 3, 1, event.record.copy(generation = 2)))
    }

    @Test fun historical_attribution_refuses_an_attempt_counter_outside_the_wire_range() {
        assertFalse(HistoryRules.matches(event,"desktop", HighlightPush(operation, mutation), Long.MAX_VALUE, null))
    }

    @Test fun invalid_tail_or_confirmed_position_cannot_authorize_ack() {
        assertFalse(HistoryRules.needsAck(true, -1, null))
        assertFalse(HistoryRules.needsAck(true, 0, -1))
        assertFalse(HistoryRules.needsAck(true, Long.MAX_VALUE, 1))
    }
    @Test fun historical_absence_roundtrips_its_full_submitted_variant() {
        val pair = HighlightConflictEvent(3, 1,"other", operation,"legacy", HighlightConflictValue(mutation.copy(baseRevision = 1),
            null, HighlightConflictReason.REVISION))
        assertEquals(pair, HighlightProtocol.decodeStoredEvent(HighlightProtocol.encodeStoredEvent(pair)))
    }
}
