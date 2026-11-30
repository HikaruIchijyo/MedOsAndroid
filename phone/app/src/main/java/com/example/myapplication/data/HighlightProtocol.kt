package com.example.myapplication.data

import java.util.Collections

/** Typed boundary for the reviewed, sealed Python highlight protocol. No I/O or state changes. */
object HighlightProtocol {
    const val MAX_PAGE_BYTES = 4 * 1024 * 1024
    const val MAX_PUSH_BYTES = 1024 * 1024 + 16 * 1024
    const val MAX_CONTROL_BYTES = 8 * 1024
    internal const val MAX_PAGE_ITEMS = 128
    private val valueKeys = setOf("source", "document_id", "section", "exact", "prefix", "suffix", "start", "end", "color", "style", "note")
    private val recordKeys = setOf("domain", "entity_id", "generation", "revision", "sequence", "deleted", "value")
    private val eventKeys = recordKeys + setOf("kind", "origin", "operation")
    private val mutationKeys = setOf("domain", "entity_id", "generation", "base_revision", "deleted", "value")

    @Suppress("UNCHECKED_CAST")
    private fun obj(value: Any?): Map<String, Any?> {
        require(value is Map<*, *> && value.keys.all { it is String })
        return value as Map<String, Any?>
    }
    private fun Map<String, Any?>.keys(expected: Set<String>) { require(keys == expected) }
    private fun Map<String, Any?>.string(key: String) = this[key] as? String ?: throw IllegalArgumentException()
    private fun Map<String, Any?>.number(key: String, minimum: Long = 0): Long =
        highlightNumber(this[key] as? Long ?: throw IllegalArgumentException(), minimum)
    private fun Map<String, Any?>.bool(key: String) = this[key] as? Boolean ?: throw IllegalArgumentException()
    private fun Map<String, Any?>.domain() { require(string("domain") == HIGHLIGHT_DOMAIN) }
    private fun Map<String, Any?>.cursor(): String = string("cursor").also { highlightText(it, 2048, nonempty = true) }
    private fun input(raw: ByteArray, maximum: Int) = obj(HighlightJson.decode(raw, maximum))
    private inline fun <T> checked(block: () -> T): T = try { block() }
        catch (_: IllegalArgumentException) { throw IllegalArgumentException("Invalid highlight protocol payload") }

    private fun highlight(value: Any?): StudyHighlight? {
        if (value == null) return null
        val data = obj(value)
        data.keys(valueKeys)
        val start = data.number("start")
        val end = data.number("end", 1)
        require(start <= 20_000_000 && end <= 20_000_000)
        return StudyHighlight(data.string("source"), data.string("document_id"), data.string("section"),
            data.string("exact"), data.string("prefix"), data.string("suffix"), start.toInt(), end.toInt(),
            HighlightColor.entries.firstOrNull { it.wire == data.string("color") } ?: throw IllegalArgumentException(),
            HighlightStyle.entries.firstOrNull { it.wire == data.string("style") } ?: throw IllegalArgumentException(), data.string("note"))
    }

    private fun value(item: StudyHighlight?) = item?.let {
        linkedMapOf("source" to it.source, "document_id" to it.documentId, "section" to it.section,
            "exact" to it.exact, "prefix" to it.prefix, "suffix" to it.suffix, "start" to it.start,
            "end" to it.end, "color" to it.color.wire, "style" to it.style.wire, "note" to it.note)
    }

    internal fun encodeStoredValue(item: StudyHighlight): ByteArray = HighlightJson.encode(value(item), MAX_PUSH_BYTES)

    internal fun decodeStoredValue(bytes: ByteArray): StudyHighlight = checked {
        requireNotNull(highlight(HighlightJson.decode(bytes, MAX_PUSH_BYTES)))
    }

    private fun mutation(data: Map<String, Any?>): HighlightMutation {
        data.domain()
        return HighlightMutation(data.string("entity_id"), data.number("generation", 1), data.number("base_revision"),
            data.bool("deleted"), highlight(data["value"]))
    }
    fun decodePush(raw: ByteArray): HighlightPush = checked {
        val data = input(raw, MAX_PUSH_BYTES)
        data.keys(mutationKeys + "operation")
        HighlightPush(data.string("operation"), mutation(data))
    }
    fun encodePush(push: HighlightPush): ByteArray = checked {
        val item = push.mutation
        HighlightJson.encode(linkedMapOf("operation" to push.operation, "domain" to HIGHLIGHT_DOMAIN,
            "entity_id" to item.entityId, "generation" to item.generation, "base_revision" to item.baseRevision,
            "deleted" to item.deleted, "value" to value(item.value)), MAX_PUSH_BYTES)
    }

    private fun record(data: Map<String, Any?>): HighlightRecord {
        data.domain()
        return HighlightRecord(data.string("entity_id"), data.number("generation", 1), data.number("revision", 1),
            data.number("sequence", 1), data.bool("deleted"), highlight(data["value"]))
    }
    private fun conflict(data: Map<String, Any?>, entity: String, generation: Long, sequence: Long): HighlightConflictValue {
        data.keys(setOf("submitted", "current", "reason"))
        val submitted = obj(data["submitted"])
        submitted.keys(mutationKeys + "kind")
        require(submitted.string("kind") == "record")
        val attempt = mutation(submitted)
        require(attempt.entityId == entity)
        val current = data["current"]?.let { raw ->
            val row = obj(raw)
            row.keys(recordKeys)
            record(row).also { require(it.entityId == entity && it.generation == generation && it.sequence < sequence) }
        }
        val reason = when (data.string("reason")) {
            "revision" -> HighlightConflictReason.REVISION
            "generation" -> HighlightConflictReason.GENERATION
            else -> throw IllegalArgumentException()
        }
        require((reason == HighlightConflictReason.GENERATION) == (attempt.generation != generation))
        if (reason == HighlightConflictReason.REVISION) require(attempt.baseRevision != (current?.revision ?: 0L))
        if (attempt.value != null && current?.value != null) {
            require(attempt.value.source == current.value.source && attempt.value.documentId == current.value.documentId && attempt.value.section == current.value.section)
        }
        return HighlightConflictValue(attempt, current, reason)
    }

    private fun origin(data: Map<String, Any?>) = data.string("origin").also { require(it.matches(Regex("[A-Za-z0-9._:-]{1,80}"))) }
    private fun event(raw: Any?): HighlightEvent {
        val data = obj(raw)
        data.keys(eventKeys)
        data.domain()
        val sequence = data.number("sequence", 1)
        val generation = data.number("generation", 1)
        val origin = origin(data)
        val operation = HighlightIds.operation(data.string("operation"))
        return when (data.string("kind")) {
            "record" -> HighlightRecordEvent(record(data), origin, operation)
            "reset" -> {
                require(data.string("entity_id").isEmpty() && generation >= 2 && data.number("revision") == 0L && data.bool("deleted") && data["value"] == null)
                HighlightResetEvent(sequence, generation, origin, operation)
            }
            "conflict" -> {
                require(!data.bool("deleted"))
                val entity = HighlightIds.entity(data.string("entity_id"))
                val conflict = conflict(obj(data["value"]), entity, generation, sequence)
                require(data.number("revision") == (conflict.current?.revision ?: 0L))
                HighlightConflictEvent(sequence, generation, origin, operation, entity, conflict)
            }
            else -> throw IllegalArgumentException()
        }
    }
    /** Stable representation of a validated record, reset or complete conflict pair for SQLite. */
    internal fun encodeStoredEvent(item: HighlightEvent): ByteArray {
        fun recordFields(r: HighlightRecord) = linkedMapOf<String, Any?>(
            "domain" to HIGHLIGHT_DOMAIN, "entity_id" to r.entityId, "generation" to r.generation,
            "revision" to r.revision, "sequence" to r.sequence, "deleted" to r.deleted, "value" to value(r.value))
        val fields = when (item) {
            is HighlightRecordEvent -> recordFields(item.record).apply { put("kind","record") }
            is HighlightResetEvent -> linkedMapOf("domain" to HIGHLIGHT_DOMAIN,"kind" to "reset","entity_id" to "",
                "sequence" to item.sequence,"generation" to item.generation,"revision" to 0L,"deleted" to true,"value" to null)
            is HighlightConflictEvent -> {
                val m = item.conflict.submitted
                val pair = linkedMapOf("submitted" to linkedMapOf("kind" to "record","domain" to HIGHLIGHT_DOMAIN,
                    "entity_id" to m.entityId,"generation" to m.generation,"base_revision" to m.baseRevision,
                    "deleted" to m.deleted,"value" to value(m.value)), "current" to item.conflict.current?.let(::recordFields),
                    "reason" to item.conflict.reason.name.lowercase(java.util.Locale.ROOT))
                linkedMapOf("kind" to "conflict","domain" to HIGHLIGHT_DOMAIN,"entity_id" to item.entityId,
                    "sequence" to item.sequence,"generation" to item.generation,"revision" to (item.conflict.current?.revision ?: 0L),
                    "deleted" to false,"value" to pair)
            }
        }
        return HighlightJson.encode(fields + mapOf("origin" to item.origin,"operation" to item.operation), MAX_PUSH_BYTES)
    }

    internal fun decodeStoredEvent(bytes: ByteArray): HighlightEvent = checked { event(input(bytes, MAX_PUSH_BYTES)) }

    private fun items(data: Map<String, Any?>): List<*> = (data["items"] as? List<*>)?.also {
        require(it.size <= MAX_PAGE_ITEMS && (data.bool("done") || it.isNotEmpty()))
    } ?: throw IllegalArgumentException()
    private fun <T> frozen(items: List<T>): List<T> = Collections.unmodifiableList(ArrayList(items))

    private fun requireUniqueOperations(events: List<HighlightEvent>) {
        val seen = mutableSetOf<Pair<String, String>>()
        require(events.all { seen.add(it.origin to it.operation) })
    }

    /** SQLite's BINARY text order follows UTF-8 scalar order, unlike String.compareTo. */
    internal fun scalarOrder(left: String, right: String): Int {
        var a = 0; var b = 0
        while (a < left.length && b < right.length) {
            val ca = left.codePointAt(a); val cb = right.codePointAt(b)
            if (ca != cb) return ca.compareTo(cb)
            a += Character.charCount(ca); b += Character.charCount(cb)
        }
        return (left.length - a).compareTo(right.length - b)
    }

    fun decodeSnapshot(raw: ByteArray): HighlightSnapshotPage = checked {
        val data = input(raw, MAX_PAGE_BYTES)
        data.keys(setOf("items", "generations", "watermark", "done", "cursor"))
        val watermark = data.number("watermark")
        val generations = obj(data["generations"])
        require(generations.keys.all { it == HIGHLIGHT_DOMAIN })
        val typedGenerations = generations.mapValues { (_, value) -> highlightNumber(value as? Long ?: throw IllegalArgumentException(), 1) }
        val records = items(data).map { event(it) as? HighlightRecordEvent ?: throw IllegalArgumentException() }
        requireUniqueOperations(records)
        val sequences = mutableSetOf<Long>()
        for ((index, item) in records.withIndex()) {
            require(sequences.add(item.sequence))
            require(item.sequence <= watermark && typedGenerations[HIGHLIGHT_DOMAIN] == item.generation)
            if (index > 0) require(scalarOrder(records[index - 1].record.entityId, item.record.entityId) < 0)
        }
        HighlightSnapshotPage(frozen(records), Collections.unmodifiableMap(LinkedHashMap(typedGenerations)), watermark, data.bool("done"), data.cursor())
    }
    fun decodeTail(raw: ByteArray): HighlightTailPage = checked {
        val data = input(raw, MAX_PAGE_BYTES)
        data.keys(setOf("items", "done", "cursor"))
        val events = items(data).map(::event)
        requireUniqueOperations(events)
        require(events.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
        HighlightTailPage(frozen(events), data.bool("done"), data.cursor())
    }
    fun decodeConflicts(raw: ByteArray): HighlightConflictPage = checked {
        val data = input(raw, MAX_PAGE_BYTES)
        data.keys(setOf("items", "done", "cursor"))
        val events = items(data).map { rawItem ->
            val item = obj(rawItem)
            item.keys(setOf("sequence", "origin", "operation", "domain", "entity_id", "submitted", "current", "reason", "generation"))
            item.domain()
            val sequence = item.number("sequence", 1)
            val generation = item.number("generation", 1)
            val entity = HighlightIds.entity(item.string("entity_id"))
            val pair = conflict(item.filterKeys { it in setOf("submitted", "current", "reason") }, entity, generation, sequence)
            HighlightConflictEvent(sequence, generation, origin(item), HighlightIds.operation(item.string("operation")), entity, pair)
        }
        requireUniqueOperations(events)
        require(events.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
        HighlightConflictPage(frozen(events), data.bool("done"), data.cursor())
    }
    fun decodeReceipt(raw: ByteArray): HighlightReceipt = checked {
        val data = input(raw, MAX_CONTROL_BYTES)
        data.keys(setOf("status", "sequence", "generation", "revision", "duplicate"))
        val status = when (data.string("status")) {
            "applied" -> HighlightReceiptStatus.APPLIED
            "conflict" -> HighlightReceiptStatus.CONFLICT
            else -> throw IllegalArgumentException()
        }
        val sequence = data.number("sequence", 1)
        val revision = data.number("revision")
        when (status) {
            HighlightReceiptStatus.APPLIED -> require(revision in 1..sequence)
            HighlightReceiptStatus.CONFLICT -> require(revision < sequence)
        }
        HighlightReceipt(status, sequence, data.number("generation", 1), revision, data.bool("duplicate"))
    }
    fun decodeStart(raw: ByteArray): String = checked {
        val data = input(raw, MAX_CONTROL_BYTES)
        data.keys(setOf("cursor"))
        data.cursor()
    }
    fun decodeAck(raw: ByteArray): Long = checked {
        val data = input(raw, MAX_CONTROL_BYTES)
        data.keys(setOf("acknowledged_sequence"))
        data.number("acknowledged_sequence")
    }

    fun encodeControl(action: HighlightControl, cursor: String? = null, limit: Int? = null): ByteArray = checked {
        if (cursor != null) highlightText(cursor, 2048, nonempty = true)
        require(limit == null || limit in 1..MAX_PAGE_ITEMS)
        when (action) {
            HighlightControl.SNAPSHOT_START -> require(cursor == null && limit == null)
            HighlightControl.ACK -> require(cursor != null && limit == null)
            HighlightControl.SNAPSHOT_PAGE, HighlightControl.PULL -> require(cursor != null)
            HighlightControl.CONFLICTS -> Unit
        }
        val body = linkedMapOf<String, Any?>()
        if (cursor != null) body["cursor"] = cursor
        if (limit != null) body["limit"] = limit
        HighlightJson.encode(body, MAX_CONTROL_BYTES)
    }

    /** Only machine codes influence recovery. Server detail text is never retained. */
    fun decodeFailure(status: Int, raw: ByteArray): HighlightFailure = checked {
        require(status in 400..599)
        val data = input(raw, MAX_CONTROL_BYTES)
        require(data.keys.all { it == "code" || it == "detail" })
        require(!data.containsKey("code") || data["code"] is String)
        require(!data.containsKey("detail") || data["detail"] is String)
        val kind = when (status) {
            401 -> HighlightFailureKind.AUTHORIZATION_CHANGED
            403 -> HighlightFailureKind.PERMISSION_DENIED
            404 -> HighlightFailureKind.UNAVAILABLE
            409 -> when (data["code"]) {
                "resnapshot_required" -> HighlightFailureKind.RESNAPSHOT_REQUIRED
                "operation_reused" -> HighlightFailureKind.OPERATION_REUSED
                "unsupported_domain" -> HighlightFailureKind.UNSUPPORTED_DOMAIN
                else -> HighlightFailureKind.UNKNOWN_RESPONSE
            }
            413, 422 -> HighlightFailureKind.REPAIR_REQUEST
            503 -> HighlightFailureKind.RETRY_LATER
            else -> HighlightFailureKind.UNKNOWN_RESPONSE
        }
        HighlightFailure(kind, status)
    }
}
