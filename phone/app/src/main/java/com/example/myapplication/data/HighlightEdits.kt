package com.example.myapplication.data

/** A positive status observation is usable only by this paired session revision. */
@ConsistentCopyVisibility
internal data class HighlightAdmission private constructor(val namespace: String, val origin: String, val revision: Long, val tenure: String) {
    companion object {
        fun verified(session: CompanionCredentials.Session) =
            HighlightAdmission(session.profile.namespace, session.profile.deviceId, session.revision, session.originTenure)
    }
}

internal sealed interface EditResult<out T> {
    class Ok<T>(val value: T) : EditResult<T>
    /** nextSend reached its inspection limit. Resume the same pass after this order. */
    class ContinueSendScan(val after: Long) : EditResult<Nothing>
    /** listIssues inspected sixteen ineligible candidates. Continue after their last order. */
    class ContinueIssueScan(val after: Long) : EditResult<Nothing>
    data object Stale : EditResult<Nothing>
    data object Denied : EditResult<Nothing>
    data object Blocked : EditResult<Nothing>
    data object Invalid : EditResult<Nothing>
    data object Storage : EditResult<Nothing>
}

internal enum class EditState { DRAFT, WAITING, PREPARED, RELEASED, ACCEPTED, REVIEW }
internal enum class EditReason(val stream: Boolean = false) {
    BASELINE, HISTORY, OLD_ORIGIN, CONFLICT, CONTRADICTION, NETWORK, UNAVAILABLE(true),
    AUTHORIZATION(true), PERMISSION(true), TLS(true), UNSUPPORTED_DOMAIN(true), RESNAPSHOT(true),
    OPERATION_REUSED, CORRECTION, UNKNOWN_REPLY
}

internal fun HighlightReceipt.matchesSubmission(m: HighlightMutation): Boolean {
    if (sequence !in 1..HIGHLIGHT_SAFE_INTEGER || generation !in 1..HIGHLIGHT_SAFE_INTEGER) return false
    return when (status) {
        HighlightReceiptStatus.APPLIED -> generation == m.generation && revision in 1..sequence && revision == m.baseRevision + 1
        HighlightReceiptStatus.CONFLICT -> revision in 0 until sequence
    }
}

internal class SendTicket internal constructor(
    val scope: HighlightAdmission, val checkpoint: HighlightCheckpoint, val operation: String, val version: Long,
    val order: Long, val attempt: Long, bytes: ByteArray,
) {
    private val frozen = bytes.copyOf()
    val bytes get() = frozen.copyOf()
}

@ConsistentCopyVisibility
internal data class EditObservation internal constructor(
    internal val scope: HighlightAdmission, internal val checkpoint: HighlightCheckpoint,
    val entity: String, val article: String, val observedGeneration: Long?, val version: Long, val state: EditState?, val reason: EditReason?,
    val installed: HighlightRecordEvent?, val accepted: HighlightRecordEvent?, val desired: StudyHighlight?,
    val visible: StudyHighlight?, internal val creating: Boolean,
) {
    override fun toString() = "EditObservation(version=$version,state=$state)"
}
internal class HighlightIssue(val order: Long, val observation: EditObservation, val version: Long,
                             val reason: EditReason, val proposed: StudyHighlight?, val receipt: HighlightReceipt?,
                             val observedEpoch: String?, val observedGeneration: Long?, val observedRecord: HighlightRecordEvent?,
                             val origin: String?, val operation: String?, val baseRevision: Long?, val attempt: Long?)

internal enum class HistoryChoice { KEEP_CURRENT, USE_EDITED, CONFIRMED_DELETE, SAVE_AS_NEW }
internal data class HistoryIssueKey(val id: Long,val entity: String,val epoch: String?,val closed: Boolean)
internal data class HistoryResponse(val status: HighlightReceiptStatus,val sequence: Long,val generation: Long,val revision: Long)
internal data class HistorySubmission(val version: Long,val epoch: String?,val generation: Long?,
    val original: HighlightRecordEvent?,val origin: String?,val operation: String?,val base: Long?,val attempt: Long?,
    val receipt: HighlightReceipt?,val contradiction: HistoryResponse?)
internal data class HistoryIssueDetail(val key: HistoryIssueKey,val revision: Long,val observation: EditObservation,
    val evidence: HighlightEvent?,val selectedIntent: Long?,val proposed: StudyHighlight?,val hasProposal: Boolean,
    val submission: HistorySubmission?) {
    override fun toString() = "HistoryIssueDetail(closed=${key.closed})"
}
