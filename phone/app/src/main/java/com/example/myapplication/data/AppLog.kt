package com.example.myapplication.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One in-process log sink for the in-app Logs screen.
 *
 * Entries live in RAM only: the buffer is a drop-oldest ring of [MAX_ENTRIES] records, every
 * record is bounded, and the redactor runs before insert, so a secret never sits in the buffer.
 * The call sites still mirror to `android.util.Log`, which keeps `adb logcat` working while
 * developing; no logcat is ever read back.
 *
 * The signatures deliberately match `android.util.Log.v/d/i/w/e`, so migrating a file is one
 * import line: `import com.example.myapplication.data.AppLog as Log`.
 */
object AppLog {
    enum class Level(val label: String) {
        V("V"), D("D"), I("I"), W("W"), E("E");

        internal val priority: Int
            get() = when (this) {
                V -> android.util.Log.VERBOSE
                D -> android.util.Log.DEBUG
                I -> android.util.Log.INFO
                W -> android.util.Log.WARN
                E -> android.util.Log.ERROR
            }

        fun toLogLevel(): LogLevel = when (this) {
            V, D -> LogLevel.DEBUG
            I -> LogLevel.INFO
            W -> LogLevel.WARN
            E -> LogLevel.ERROR
        }
    }

    /** The four levels the Logs screen filters by; [Level] keeps the on-disk names. */
    enum class LogLevel(val label: String) {
        DEBUG("DEBUG"), INFO("INFO"), WARN("WARN"), ERROR("ERROR");

        internal fun toLevel(): Level = when (this) {
            DEBUG -> Level.D
            INFO -> Level.I
            WARN -> Level.W
            ERROR -> Level.E
        }
    }

    data class Entry(
        val timeMs: Long,
        val level: Level,
        val tag: String,
        val message: String,
        val throwable: String?,
    )

    /**
     * A read-only view of the ring for the Logs screen.
     *
     * [sourceRootCounts] and [packCount] are filled by the screen from the current content
     * inventory; the log itself never scans storage.
     */
    data class LogSnapshot(
        val entries: List<Entry>,
        val levelCounts: Map<LogLevel, Int>,
        val sourceRootCounts: Map<String, Int> = emptyMap(),
        val packCount: Int = 0,
    )

    const val MAX_ENTRIES = 500
    private const val MAX_MESSAGE = 2000
    private const val MAX_THROWABLE = 4000
    private const val MAX_FRAMES = 6

    private val buffer = ArrayDeque<Entry>(MAX_ENTRIES)
    private val lock = Any()
    private val version = MutableStateFlow(0)

    /** Bumped on every write and on [clear]; collectors reload [snapshot]. */
    val changes: StateFlow<Int> get() = version

    fun v(tag: String, message: String) = write(Level.V, tag, message, null)
    fun d(tag: String, message: String, error: Throwable? = null) = write(Level.D, tag, message, error)
    fun i(tag: String, message: String, error: Throwable? = null) = write(Level.I, tag, message, error)
    fun w(tag: String, message: String, error: Throwable? = null) = write(Level.W, tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = write(Level.E, tag, message, error)

    /** Explicit-level entry point for new call sites; [LogLevel] has no silent default. */
    fun log(level: LogLevel, tag: String, message: String, error: Throwable? = null) =
        write(level.toLevel(), tag, message, error)

    /** A copy of the buffer, newest first. */
    fun snapshot(): List<Entry> = synchronized(lock) { buffer.toList().asReversed() }

    /** [snapshot] plus per-level counters for the Logs summary and filter chips. */
    fun snapshotWithCounts(): LogSnapshot {
        val entries = snapshot()
        val counts = LogLevel.values().associateWith { level ->
            entries.count { it.level.toLogLevel() == level }
        }
        return LogSnapshot(entries = entries, levelCounts = counts)
    }

    fun clear() {
        synchronized(lock) { buffer.clear() }
        version.value += 1
    }

    private fun write(level: Level, tag: String, message: String, error: Throwable?) {
        val safeMessage = redact(message).take(MAX_MESSAGE)
        val safeThrowable = stackTraceOf(error)?.take(MAX_THROWABLE)
        val entry = Entry(
            timeMs = java.lang.System.currentTimeMillis(),
            level = level,
            tag = redact(tag).take(120),
            message = safeMessage,
            throwable = safeThrowable,
        )
        synchronized(lock) {
            buffer.addLast(entry)
            while (buffer.size > MAX_ENTRIES) buffer.removeFirst()
        }
        version.value += 1
        runCatching { android.util.Log.println(level.priority, entry.tag, mirrorText(entry)) }
    }

    private fun mirrorText(entry: Entry): String =
        entry.throwable?.let { "${entry.message}\n$it" } ?: entry.message

    /** First line plus up to [MAX_FRAMES] frames, so a trace cannot flood the buffer. */
    internal fun stackTraceOf(error: Throwable?): String? {
        error ?: return null
        val frames = error.stackTrace.take(MAX_FRAMES)
            .map { frame -> "    at $frame" }
        return (listOf("${error.javaClass.simpleName}: ${error.message ?: ""}") + frames)
            .joinToString("\n")
            .let(::redact)
    }

    private val REDACTIONS: List<Pair<Regex, String>> = listOf(
        // key=value / key: value secrets
        // Bearer first: otherwise the generic key=value rule eats only the word "Bearer"
        // and leaves the credential behind as a bare token.
        Regex("""(?i)\bbearer\s+\S+""") to "Bearer <redacted>",
        Regex(
            """(?i)\b(password|passwd|pwd|token|secret|api[_-]?key|authorization|auth)\b(\s*[=:]\s*)\S+""",
        ) to "$1$2<redacted>",
        Regex("""(?i)\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b""") to "<email>",
        Regex("""\b[A-Fa-f0-9]{32,}\b""") to "<token>",
        Regex("""\b[A-Za-z0-9+/]{32,}={0,2}\b""") to "<token>",
        Regex("""\b(?:content|file)://\S+""") to "<uri>",
        // Keep the host and path (useful when reading a log) and drop only the query.
        Regex("""(https?://[^\s?#]+)\?[^\s#]*""") to "$1?<redacted>",
        Regex("""(?<![:\w])/(?:data|storage|sdcard)/\S*""") to "<path>",
        Regex("""\d{11,}""") to "<number>",
    )

    internal fun redact(raw: String): String {
        var out = raw
        for ((pattern, replacement) in REDACTIONS) out = pattern.replace(out, replacement)
        return out
    }
}
