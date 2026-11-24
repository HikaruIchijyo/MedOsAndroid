package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.TimeSource

/**
 * Progress of a pack import, shared between the in-app [ImportController] (which owns the state
 * machine and the disk work) and the platform's background runner (the Android foreground service,
 * which keeps the process alive and shows the ongoing notification).
 *
 * Keeping this in commonMain lets the same controller drive a plain coroutine on desktop and a
 * foreground service on a phone without either one owning the other (plan C1). The fields are
 * Compose state so the sheet can observe them; the service reads them from its worker thread.
 */
object ImportForeground {
    var active by mutableStateOf(false)
    var label by mutableStateOf("")
    var stage by mutableStateOf("")
    var done by mutableLongStateOf(0L)
    var total by mutableLongStateOf(0L)
    /** File counts from [com.medos.mobile.data.packs.ImportProgress], for the notification detail line. */
    var doneFiles by mutableStateOf(0)
    var totalFiles by mutableStateOf(0)
    /** Bytes/second and seconds left, recomputed from real progress; -1 means unknown. */
    var speedBps by mutableLongStateOf(0L)
    var etaSeconds by mutableLongStateOf(-1L)

    /** True once the app was backgrounded while an import was active. Shown as a note in the UI. */
    var runningInBackground by mutableStateOf(false)

    private var lastBytes by mutableLongStateOf(0L)
    private var lastMark = TimeSource.Monotonic.markNow()

    fun start(label: String) {
        this.label = label
        stage = "starting"
        done = 0L
        total = 0L
        doneFiles = 0
        totalFiles = 0
        speedBps = 0L
        etaSeconds = -1L
        lastBytes = 0L
        lastMark = TimeSource.Monotonic.markNow()
        runningInBackground = false
        active = true
    }

    fun update(
        label: String, stage: String, done: Long, total: Long,
        doneFiles: Int = 0, totalFiles: Int = 0,
    ) {
        this.label = label
        this.stage = stage
        this.done = done
        this.total = total
        this.doneFiles = doneFiles
        this.totalFiles = totalFiles
        val now = TimeSource.Monotonic.markNow()
        if (done == 0L) {
            lastBytes = 0L
            lastMark = now
            speedBps = 0L
        } else if (done > lastBytes) {
            val dt = (now - lastMark).inWholeMilliseconds.coerceAtLeast(1)
            speedBps = (done - lastBytes) * 1000L / dt
            lastBytes = done
            lastMark = now
        }
        val remaining = (total - done).coerceAtLeast(0L)
        etaSeconds = if (speedBps > 0L && remaining > 0L) remaining / speedBps else -1L
    }

    fun stop() {
        active = false
        runningInBackground = false
    }
}
