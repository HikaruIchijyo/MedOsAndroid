package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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

    /** True once the app was backgrounded while an import was active. Shown as a note in the UI. */
    var runningInBackground by mutableStateOf(false)

    fun start(label: String) {
        this.label = label
        stage = "starting"
        done = 0L
        total = 0L
        runningInBackground = false
        active = true
    }

    fun update(label: String, stage: String, done: Long, total: Long) {
        this.label = label
        this.stage = stage
        this.done = done
        this.total = total
    }

    fun stop() {
        active = false
        runningInBackground = false
    }
}
