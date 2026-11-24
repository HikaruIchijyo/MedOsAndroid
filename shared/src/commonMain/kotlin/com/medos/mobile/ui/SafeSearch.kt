package com.medos.mobile.ui

import com.medos.mobile.data.AppData
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.SearchHit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One guarded repository search, shared by the phone and desktop search screens.
 *
 * A cancelled search is not an error: it is logged and rethrown so the caller's coroutine unwinds
 * normally. Any other failure is logged by exception class only — the message can contain the raw
 * query, a file path or a secret — and the caller keeps the hits it already had.
 */
object SafeSearch {
    fun <T> guard(
        queryLength: Int,
        search: () -> List<T>,
        log: (event: String, kv: String, out: String, reason: String) -> Unit,
    ): List<T> = try {
        search()
    } catch (e: CancellationException) {
        log(
            "search_cancelled",
            Diagnostics.sanitizeKv("qlen" to queryLength),
            Diagnostics.Out.CANCEL,
            Diagnostics.Reason.SEARCH_CANCEL,
        )
        throw e
    } catch (e: Exception) {
        log(
            "search_failed",
            Diagnostics.sanitizeKv("qlen" to queryLength, "error" to Diagnostics.exceptionClass(e)),
            Diagnostics.Out.FAIL,
            Diagnostics.Reason.SEARCH_EXCEPTION,
        )
        emptyList()
    }

    suspend operator fun invoke(repo: MedRepository, data: AppData, query: String): List<SearchHit> =
        withContext(Dispatchers.IO) {
            guard(query.length, { repo.search(query) }) { event, kv, out, reason ->
                data.logEvent(Diagnostics.Phase.SEARCH, event, kv = kv, out = out, reason = reason)
            }
        }
}
