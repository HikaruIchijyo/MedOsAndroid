package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class HighlightSettlementTest {
    private val mutation = HighlightMutation("old", 2, 4, true, null)
    @Test fun applied_matches_precise_submission_while_conflict_preserves_actual_state() {
        fun valid(s: HighlightReceiptStatus, seq: Long, gen: Long, rev: Long) =
            HighlightReceipt(s, seq, gen, rev, true).matchesSubmission(mutation)
        assertTrue(valid(HighlightReceiptStatus.APPLIED, 8, 2, 5))
        assertFalse(valid(HighlightReceiptStatus.APPLIED, 8, 1, 5))
        assertFalse(valid(HighlightReceiptStatus.APPLIED, 8, 2, 4))
        assertFalse(valid(HighlightReceiptStatus.APPLIED, 4, 2, 5))
        assertTrue(valid(HighlightReceiptStatus.CONFLICT, 1, 3, 0))
        assertFalse(valid(HighlightReceiptStatus.CONFLICT, 1, 3, 1))
        assertFalse(valid(HighlightReceiptStatus.CONFLICT, Long.MAX_VALUE, 3, 0))
    }
}
