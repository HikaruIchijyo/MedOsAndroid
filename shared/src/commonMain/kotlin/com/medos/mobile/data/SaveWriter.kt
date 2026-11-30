package com.medos.mobile.data

import com.medos.mobile.applicationScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The single ordered writer for every persistent user-data save.
 *
 * One unbounded queue, one IO consumer: writes are applied in the order callers enqueued them, and
 * a group of writes (tabs + active tab, for example) stays together in one job. Callers snapshot
 * Compose-backed collections on their own thread before enqueueing, so nothing mutable is ever
 * read on IO — that was the reason the old per-call `launch { … }` pieces could race and tear a
 * related pair apart.
 */
object SaveWriter {
    private sealed interface Work {
        data class Writes(val storage: SettingsStorage, val entries: List<Pair<String, String>>) : Work
        data class Barrier(val done: CompletableDeferred<Unit>) : Work
    }

    private val queue = Channel<Work>(Channel.UNLIMITED)

    init {
        applicationScope().launch(Dispatchers.IO) {
            for (work in queue) {
                when (work) {
                    is Work.Writes -> for ((key, value) in work.entries) {
                        runCatching { work.storage.write(key, value) }
                    }
                    is Work.Barrier -> work.done.complete(Unit)
                }
            }
        }
    }

    /** Enqueue [entries] as one ordered job. No-op without storage or with nothing to write. */
    fun enqueue(storage: SettingsStorage?, entries: List<Pair<String, String>>) {
        if (storage == null || entries.isEmpty()) return
        queue.trySend(Work.Writes(storage, entries.toList()))
    }

    /** Wait until every job queued before this call has been applied. Used by the offline self-tests. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        queue.send(Work.Barrier(done))
        done.await()
    }
}
