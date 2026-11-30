package com.example.myapplication.data

import java.util.UUID

const val HIGHLIGHT_DOMAIN = "study.highlight.v1"
const val HIGHLIGHT_SAFE_INTEGER = 9_007_199_254_740_991L

internal fun highlightNumber(value: Long, minimum: Long = 0): Long {
    require(value in minimum..HIGHLIGHT_SAFE_INTEGER) { "Invalid highlight revision or sequence" }
    return value
}

internal fun highlightText(value: String, cap: Int, nonempty: Boolean = false): String {
    var offset = 0
    var count = 0
    while (offset < value.length) {
        val char = value[offset++]
        if (Character.isHighSurrogate(char)) {
            require(offset < value.length && Character.isLowSurrogate(value[offset])) { "Invalid highlight Unicode" }
            offset++
        } else require(!Character.isLowSurrogate(char)) { "Invalid highlight Unicode" }
        count++
        require(count <= cap) { "Highlight text exceeds its limit" }
    }
    require(!nonempty || count > 0) { "Missing highlight text" }
    return value
}

enum class HighlightColor(val wire: String) { YELLOW("yellow"), GREEN("green"), BLUE("blue"), PINK("pink"), PURPLE("purple") }
enum class HighlightStyle(val wire: String) { HIGHLIGHT("highlight"), UNDERLINE("underline"), STRIKETHROUGH("strikethrough") }

/** Portable article identity and anchor. Offsets are UTF-16; caps are Unicode scalars. */
data class StudyHighlight(
    val source: String, val documentId: String, val section: String,
    val exact: String, val prefix: String, val suffix: String, val start: Int, val end: Int,
    val color: HighlightColor, val style: HighlightStyle, val note: String,
) {
    init {
        require(source == "uworld" && section == "article") { "This source is not supported for phone highlights" }
        require(documentId.matches(Regex("[1-9][0-9]{0,9}")) && documentId.toLong() <= Int.MAX_VALUE) { "Invalid highlight article reference" }
        highlightText(exact, 20_000, nonempty = true)
        highlightText(note, 20_000)
        highlightText(prefix, 160)
        highlightText(suffix, 160)
        require(start >= 0 && end <= 20_000_000 && end > start && end - start == exact.length) { "Invalid UTF-16 highlight range" }
    }
    override fun toString() = "StudyHighlight(source=$source, document=$documentId, text=[redacted])"
}

object HighlightIds {
    fun entity(value: String, new: Boolean = false): String {
        highlightText(value, 512, nonempty = true)
        require(value.toByteArray(Charsets.UTF_8).size <= 512 && value.none { it.code < 32 }) { "Invalid highlight identity" }
        require(!new || value.matches(Regex("[0-9a-f]{32}"))) { "New highlights require a fresh canonical identity" }
        return value
    }
    fun operation(value: String): String {
        require(value.matches(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) && UUID.fromString(value).toString() == value) { "Invalid highlight operation identity" }
        return value
    }
}

data class HighlightMutation(val entityId: String, val generation: Long, val baseRevision: Long,
                             val deleted: Boolean, val value: StudyHighlight?) {
    init {
        HighlightIds.entity(entityId)
        highlightNumber(generation, 1)
        highlightNumber(baseRevision)
        require(deleted == (value == null)) { "A highlight tombstone must have no value" }
    }
}

data class HighlightPush(val operation: String, val mutation: HighlightMutation) {
    init { HighlightIds.operation(operation) }
}

data class HighlightRecord(val entityId: String, val generation: Long, val revision: Long, val sequence: Long,
                           val deleted: Boolean, val value: StudyHighlight?) {
    init {
        HighlightIds.entity(entityId)
        highlightNumber(generation, 1)
        highlightNumber(revision, 1)
        highlightNumber(sequence, 1)
        require(revision <= sequence) { "Highlight revision exceeds its journal sequence" }
        require(deleted == (value == null)) { "A highlight tombstone must have no value" }
    }
}

enum class HighlightConflictReason { REVISION, GENERATION }
data class HighlightConflictValue(val submitted: HighlightMutation, val current: HighlightRecord?, val reason: HighlightConflictReason)

sealed interface HighlightEvent {
    val sequence: Long
    val generation: Long
    val origin: String
    val operation: String
}
data class HighlightRecordEvent(val record: HighlightRecord, override val origin: String,
                                override val operation: String) : HighlightEvent {
    override val sequence get() = record.sequence
    override val generation get() = record.generation
}
data class HighlightResetEvent(override val sequence: Long, override val generation: Long,
                               override val origin: String, override val operation: String) : HighlightEvent
data class HighlightConflictEvent(override val sequence: Long, override val generation: Long,
                                  override val origin: String, override val operation: String,
                                  val entityId: String, val conflict: HighlightConflictValue) : HighlightEvent

enum class HighlightReceiptStatus { APPLIED, CONFLICT }
data class HighlightReceipt(val status: HighlightReceiptStatus, val sequence: Long, val generation: Long,
                            val revision: Long, val duplicate: Boolean)

enum class HighlightControl(val path: String) {
    SNAPSHOT_START("snapshot/start"), SNAPSHOT_PAGE("snapshot/page"), PULL("pull"), CONFLICTS("conflicts"), ACK("ack")
}
enum class HighlightFailureKind {
    AUTHORIZATION_CHANGED, PERMISSION_DENIED, UNAVAILABLE, RETRY_LATER, RESNAPSHOT_REQUIRED,
    OPERATION_REUSED, UNSUPPORTED_DOMAIN, REPAIR_REQUEST, UNKNOWN_RESPONSE
}
data class HighlightFailure(val kind: HighlightFailureKind, val status: Int)

// Constructors are internal; the codec supplies defensive unmodifiable copies.
class HighlightSnapshotPage internal constructor(val items: List<HighlightRecordEvent>, val generations: Map<String, Long>,
                                                 val watermark: Long, val done: Boolean, val cursor: String) {
    override fun toString() = "HighlightSnapshotPage(items=${items.size}, cursor=[redacted])"
}
class HighlightTailPage internal constructor(val items: List<HighlightEvent>, val done: Boolean, val cursor: String) {
    override fun toString() = "HighlightTailPage(items=${items.size}, cursor=[redacted])"
}
class HighlightConflictPage internal constructor(val items: List<HighlightConflictEvent>, val done: Boolean, val cursor: String) {
    override fun toString() = "HighlightConflictPage(items=${items.size}, cursor=[redacted])"
}
