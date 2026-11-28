package com.medos.mobile.data

import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Commit 0 diagnostics: one bounded, structured line per event and a separate, shorter phase
 * timeline. This is pure formatting and sanitising — no behaviour, no storage, no settings.
 *
 * The privacy rule is enforced here at the sinks: file names and pack-relative paths are real, but
 * absolute device paths, secrets and free text (search queries, document bodies, exception
 * messages) never reach a log line. Callers pass counts/codes, not content.
 */
object Diagnostics {
    const val TIMELINE_CAP = 64
    const val LOG_CAP = 500

    enum class Phase(val wire: String) {
        START("start"), MODULE("module"), NAV("nav"), TAB("tab"),
        SEARCH("search"), READER("reader"), IMPORT("import"),
    }

    object Out {
        const val OK = "ok"
        const val WARN = "warn"
        const val FAIL = "fail"
        const val CANCEL = "cancel"
        const val SKIP = "skip"
        const val PENDING = "pending"
    }

    /** Stable reason codes. PENDING_* is reserved for files genuinely waiting for import. */
    object Reason {
        const val NONE = "-"
        const val NO_PACK = "NO_PACK"
        const val PACK_READY = "PACK_READY"
        const val PACK_LIST_CHANGED = "PACK_LIST_CHANGED"
        /** A complete-looking cache whose clinical identities are missing despite installed packs. */
        const val CACHE_INCOMPLETE = "CACHE_INCOMPLETE"
        const val PENDING_NEW_PACK = "PENDING_NEW_PACK"
        const val PENDING_NEW_DATABASE = "PENDING_NEW_DATABASE"
        const val PENDING_VERSION_CHANGED = "PENDING_VERSION_CHANGED"
        const val PENDING_BYTES_CHANGED = "PENDING_BYTES_CHANGED"
        const val PENDING_UNKNOWN_ZIP = "PENDING_UNKNOWN_ZIP"
        const val PENDING_CONTAINER_NEW = "PENDING_CONTAINER_NEW"
        const val PENDING_UNPARSEABLE_MANIFEST = "PENDING_UNPARSEABLE_MANIFEST"
        const val PENDING_OTHER = "PENDING_OTHER"
        const val READER_NO_DOC = "READER_NO_DOC"
        const val READER_MISSING = "READER_MISSING"
        const val SEARCH_NO_HITS = "SEARCH_NO_HITS"
        const val SEARCH_CANCEL = "SEARCH_CANCEL"
        const val SEARCH_EXCEPTION = "SEARCH_EXCEPTION"
        const val NAV_STALE_ROUTE = "NAV_STALE_ROUTE"
        const val NOT_SQLITE = "NOT_SQLITE"
        const val LOAD_ERROR = "LOAD_ERROR"
        const val IMPORT_BAD_FILE = "IMPORT_BAD_FILE"
        const val IMPORT_PASSWORD = "IMPORT_PASSWORD"
        const val IMPORT_BAD_SECRET = "IMPORT_BAD_SECRET"
        const val IMPORT_SKIPPED = "IMPORT_SKIPPED"
        const val IMPORT_CANCEL = "IMPORT_CANCEL"
    }

    /** One clock read feeds both fields of an emitted line. */
    data class Stamp(val elapsedMs: Long, val wall: String)

    private val mono = TimeSource.Monotonic
    private val started = mono.markNow()
    private val wireRe = Regex("[^a-z0-9_]+")
    private val keyRe = Regex("[^a-z0-9_]+")
    private val spaceRe = Regex("\\s+")
    private val secretKeyRe = Regex("password|secret|token|cookie|authorization|query|term|text", RegexOption.IGNORE_CASE)
    private val windowsAbsoluteRe = Regex("^[A-Za-z]:/")

    /** A monotonic mark for callers that time a phase and then emit one line. */
    fun mark(): TimeMark = mono.markNow()

    /** Elapsed milliseconds from [mark], read once at the call site. */
    fun elapsedMs(mark: TimeMark): Long = mark.elapsedNow().inWholeMilliseconds

    fun stamp(): Stamp {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val wall = "${pad2(t.hour)}:${pad2(t.minute)}:${pad2(t.second)}." +
            (t.nanosecond / 1_000_000).toString().padStart(3, '0')
        return Stamp(started.elapsedNow().inWholeMilliseconds, wall)
    }

    /** Real file names are allowed; directories and control characters are not. */
    fun sanitizeFileName(raw: String): String = field(raw.trim().replace('\\', '/').substringAfterLast('/'), 120)

    /**
     * Pack-relative paths are allowed; absolute device paths are reduced to their pack tail when
     * possible, otherwise to the file name. Archive secrets and passwords are never passed here.
     */
    fun sanitizeRelPath(raw: String): String {
        val s = raw.trim().replace('\\', '/')
        if (s.isEmpty()) return "-"
        val marker = s.lastIndexOf("/packs/")
        val rel = when {
            marker >= 0 -> s.substring(marker + "/packs/".length)
            s.startsWith("/") || windowsAbsoluteRe.containsMatchIn(s) -> s.substringAfterLast('/')
            else -> s.removePrefix("./")
        }
        val clean = rel.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.joinToString("/")
        return if (clean.isEmpty()) "-" else clean.take(160)
    }

    /** Deterministic key=value pairs in the order supplied. Free-text-looking keys are redacted. */
    fun sanitizeKv(vararg pairs: Pair<String, Any?>): String {
        if (pairs.isEmpty()) return "-"
        return pairs.joinToString(",") { (rawKey, value) ->
            val key = rawKey.lowercase().replace(keyRe, "_").trim('_').take(32).ifEmpty { "k" }
            val v = if (secretKeyRe.containsMatchIn(key)) "REDACTED" else field(value?.toString().orEmpty(), 64)
            "$key=$v"
        }
    }

    /** Exception class only — never [Throwable.message], which can carry paths or query text. */
    fun exceptionClass(error: Throwable): String = error::class.simpleName?.let { field(it, 64) } ?: "Exception"

    /**
     * Fixed field order, fixed placeholders, one clock read. Every value is bounded so a long file
     * name or a bad caller cannot turn the timeline into a memory sink.
     */
    fun format(
        phase: Phase,
        event: String,
        target: String = "-",
        kv: String = "-",
        durMs: Long = -1L,
        out: String = Out.OK,
        reason: String = Reason.NONE,
        stamp: Stamp = stamp(),
    ): String {
        val e = event.lowercase().replace(wireRe, "_").trim('_').take(64).ifEmpty { "event" }
        val t = field(target, 120)
        // kv is the output of sanitizeKv(), where every value has already had the pair delimiter
        // escaped; keep its "=" pairs intact while removing the line's own "|" delimiter.
        val k = kvField(kv, 240)
        val d = if (durMs < 0) "-" else durMs.toString()
        return "t=+${stamp.elapsedMs}ms w=${stamp.wall} | phase=${phase.wire} | event=$e | " +
            "target=$t | k=$k | dur=$d | out=${field(out, 24)} | reason=${field(reason, 48)}"
    }

    /** Bounded single field: wire delimiters are escaped so a file name cannot forge a field. */
    private fun field(raw: String, cap: Int): String = cleanField(raw, cap, escapePairs = true)

    /** Already-structured key=value pairs: keep the pair separators, still bound and escape "|". */
    private fun kvField(raw: String, cap: Int): String = cleanField(raw, cap, escapePairs = false)

    private fun cleanField(raw: String, cap: Int, escapePairs: Boolean): String {
        var clean = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').replace(spaceRe, " ").trim()
        clean = clean.replace('|', '_')
        if (escapePairs) clean = clean.replace('=', '_').replace(',', '_')
        return if (clean.isEmpty() || clean == "-") "-" else clean.take(cap)
    }
}
