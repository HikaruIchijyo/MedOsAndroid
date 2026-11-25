package com.medos.mobile.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Main-thread stall detector. One tick on the UI dispatcher measures the gap to the previous tick;
 * a block longer than 500 ms emits one structured line — no stack capture, no content, no repeated
 * lines for the same stall. Installed once for the process; the count is exposed for self-tests and
 * debug screens only.
 */
object MainThreadWatchdog {
    private const val TICK_MS = 100L
    private const val THRESHOLD_MS = 500L

    private var installed = false
    @Volatile var stallCount: Int = 0
        private set
    @Volatile var lastStallMs: Long = 0L
        private set

    fun install(scope: CoroutineScope, emit: (stallMs: Long) -> Unit) {
        if (installed) return
        installed = true
        scope.launch(Dispatchers.Main) {
            var previous = Diagnostics.mark()
            while (true) {
                delay(TICK_MS)
                val now = Diagnostics.mark()
                val gap = Diagnostics.elapsedMs(previous)
                previous = now
                record(gap, emit)
            }
        }
    }

    /** One line per detected stall. [emit] receives only the duration, never a stack or text. */
    internal fun record(stallMs: Long, emit: (stallMs: Long) -> Unit) {
        if (stallMs <= THRESHOLD_MS) return
        stallCount++
        lastStallMs = stallMs
        emit(stallMs)
    }

    /** Self-test only: resets the exposed counters without touching the installed ticker. */
    internal fun resetForTest() { stallCount = 0; lastStallMs = 0L }
}
