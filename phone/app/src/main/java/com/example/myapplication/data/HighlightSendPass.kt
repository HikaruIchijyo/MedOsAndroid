package com.example.myapplication.data

/** Resume explicitly after each bounded turn. The caller owns I/O and scheduling outside the store locks. */
internal data class SendPass(val after: Long, val complete: Boolean)

internal fun HighlightOutbox.dispatchPass(after: Long, manual: Boolean, send: (SendTicket) -> Boolean): EditResult<SendPass> {
    if (after !in 0..HIGHLIGHT_SAFE_INTEGER) return EditResult.Invalid
    var cursor = after
    repeat(4) {
        when (val item = nextSend(cursor, manual)) {
            is EditResult.Ok -> {
                val ticket = item.value ?: return EditResult.Ok(SendPass(cursor, true))
                cursor = ticket.order
                if (!send(ticket)) return EditResult.Ok(SendPass(cursor, false))
            }
            is EditResult.ContinueIssueScan -> error("Unexpected issue pagination from dispatch")
            is EditResult.ContinueSendScan -> cursor = item.after
            EditResult.Blocked -> return EditResult.Blocked
            EditResult.Stale -> return EditResult.Stale
            EditResult.Denied -> return EditResult.Denied
            EditResult.Invalid -> return EditResult.Invalid
            EditResult.Storage -> return EditResult.Storage
        }
    }
    return EditResult.Ok(SendPass(cursor, false))
}
