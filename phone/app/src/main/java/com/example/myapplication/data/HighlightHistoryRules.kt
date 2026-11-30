package com.example.myapplication.data

internal object HistoryRules {
    fun validNext(event: HighlightEvent, tail: Long, generation: Long, previous: HighlightRecord?): Boolean {
        if (event.sequence != tail + 1) return false
        if (event is HighlightResetEvent) return event.generation == generation + 1
        if (event.generation != generation) return false
        return when (event) {
            is HighlightRecordEvent -> {
                val r = event.record
                if (previous != null && (previous.entityId != r.entityId || previous.generation != generation)) return false
                r.revision == (previous?.revision ?: 0L) + 1 && previous?.deleted != true &&
                    (previous != null || !r.deleted) &&
                    (previous?.value == null || r.value == null || previous.value.documentId == r.value.documentId)
            }
            is HighlightConflictEvent -> event.conflict.current == previous
            else -> false
        }
    }

    fun matches(event: HighlightEvent, origin: String, push: HighlightPush, attempts: Long, receipt: HighlightReceipt?): Boolean {
        if (attempts !in 1..HIGHLIGHT_SAFE_INTEGER || event.origin != origin || event.operation != push.operation) return false
        val m = push.mutation
        val status: HighlightReceiptStatus
        val revision: Long
        when (event) {
            is HighlightRecordEvent -> {
                val r = event.record
                if (r.entityId != m.entityId || r.generation != m.generation || r.revision != m.baseRevision + 1 ||
                    r.deleted != m.deleted || r.value != m.value) return false
                status = HighlightReceiptStatus.APPLIED
                revision = r.revision
            }
            is HighlightConflictEvent -> {
                if (event.entityId != m.entityId || event.conflict.submitted != m) return false
                status = HighlightReceiptStatus.CONFLICT
                revision = event.conflict.current?.revision ?: 0L
            }
            else -> return false
        }
        return receipt == null || receipt.status == status && receipt.generation == event.generation &&
            receipt.sequence == event.sequence && receipt.revision == revision
    }

    fun needsAck(complete: Boolean, tail: Long, confirmed: Long?) = complete && tail in 0..HIGHLIGHT_SAFE_INTEGER &&
        (confirmed == null || confirmed in 0 until tail)
}
