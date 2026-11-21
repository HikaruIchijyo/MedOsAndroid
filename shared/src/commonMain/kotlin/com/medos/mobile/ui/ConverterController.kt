package com.medos.mobile.ui

import com.medos.mobile.cancelConverterWork
import com.medos.mobile.startConverterWork
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Shared state for the on-device converter, observed by the Convert screen and written by whichever
 * platform runner is doing the work (the Android foreground service or a desktop coroutine).
 *
 * The primitive update surface keeps this object in `commonMain`: the converter engine itself lives
 * in `jvmCommonMain`, so the platform side translates its progress into [update] calls.
 */
object ConverterController {
    var running by mutableStateOf(false)
    var fileName by mutableStateOf("")
    var stage by mutableStateOf("")
    var index by mutableIntStateOf(0)
    var count by mutableIntStateOf(0)
    var bytes by mutableLongStateOf(0L)
    var totalBytes by mutableLongStateOf(0L)
    var message by mutableStateOf("")

    /**
     * Archive password for this conversion run only. Kept here instead of in an Intent extra so it
     * never appears in `dumpsys` or a log; cleared as soon as the run finishes.
     */
    @Volatile
    var secret: String? = null
        private set

    private val _log = mutableStateListOf<String>()
    val log: List<String> get() = _log

    val fraction: Float get() = if (totalBytes > 0) (bytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    /** Start a conversion. Ignored if one is already running; the runner sets [running]. */
    fun start(sources: List<String>, packsRoot: String, secret: String? = null) {
        if (running || sources.isEmpty()) return
        _log.clear()
        message = ""
        this.secret = secret?.takeIf { it.isNotBlank() }
        running = true
        startConverterWork(sources, packsRoot)
    }

    fun cancel() = cancelConverterWork()

    /** One progress report from the platform runner. */
    fun update(name: String, phase: String, done: Int, total: Int, doneBytes: Long, allBytes: Long) {
        fileName = name
        stage = phase
        index = done
        count = total
        bytes = doneBytes
        totalBytes = allBytes
    }

    fun line(text: String) {
        _log.add(text)
        if (_log.size > 200) _log.removeAt(0)
    }

    /** Called by the runner when the whole job is over. */
    fun finish(summary: String) {
        running = false
        secret = null
        message = summary
        line(summary)
    }
}
