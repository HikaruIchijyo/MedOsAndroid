package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class HighlightProtocolTest {
    private val operation = "10000000-0000-4000-8000-000000000000"
    private val entity = "a".repeat(32)
    private val value = """{"source":"uworld","document_id":"42","section":"article","exact":"A😀B","prefix":"","suffix":"","start":1,"end":5,"color":"yellow","style":"underline","note":"private note"}"""
    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)
    private fun push(payload: String = value, extra: String = "") = """{"operation":"$operation","domain":"study.highlight.v1","entity_id":"$entity","generation":1,"base_revision":0,"deleted":false,"value":$payload$extra}"""
    private fun op(sequence: Long) = "10000000-0000-4000-8000-" + sequence.toString().padStart(12, '0')
    private fun record(id: String = entity, sequence: Long = 1, operationId: String = op(sequence), origin: String = "desktop") =
        """{"sequence":$sequence,"kind":"record","domain":"study.highlight.v1","entity_id":"$id","generation":1,"revision":1,"deleted":false,"value":$value,"origin":"$origin","operation":"$operationId"}"""
    private fun snapshot(items: String = record(), extra: String = "", watermark: Int = 5) =
        """{"items":[$items],"generations":{"study.highlight.v1":1},"watermark":$watermark,"done":true,"cursor":"opaque-cursor"$extra}"""
    private fun page(items: String) = bytes("""{"items":[$items],"done":true,"cursor":"opaque"}""")
    private fun conflictItem(sequence: Long, operationId: String = op(sequence), asTailEvent: Boolean = false): String {
        val identity = """"domain":"study.highlight.v1","entity_id":"$entity","generation":1"""
        val provenance = """"sequence":$sequence,"operation":"$operationId","origin":"desktop""""
        val submitted = """{$identity,"kind":"record","base_revision":0,"deleted":false,"value":$value}"""
        val current = """{$identity,"sequence":1,"revision":1,"deleted":false,"value":$value}"""
        val conflict = """"submitted":$submitted,"current":$current,"reason":"revision""""
        return if (asTailEvent) """{$identity,$provenance,"kind":"conflict","revision":1,"deleted":false,"value":{$conflict}}"""
            else """{$identity,$provenance,$conflict}"""
    }
    private fun rejected(block: () -> Unit) {
        try { block(); fail("Malformed protocol input was accepted") }
        catch (error: IllegalArgumentException) {
            assertFalse(error.message.orEmpty().contains("private note"))
        }
    }

    @Test fun push_roundtrip_preserves_every_field_and_frozen_bytes() {
        val parsed = HighlightProtocol.decodePush(bytes(push()))
        assertEquals(operation, parsed.operation)
        assertEquals("private note", parsed.mutation.value!!.note)
        assertEquals(HighlightStyle.UNDERLINE, parsed.mutation.value!!.style)
        val encoded = HighlightProtocol.encodePush(parsed)
        assertEquals(parsed, HighlightProtocol.decodePush(encoded))
        encoded[0] = 0
        assertEquals(parsed, HighlightProtocol.decodePush(HighlightProtocol.encodePush(parsed)))
        assertFalse(parsed.toString().contains("private note"))
    }

    @Test fun rejects_duplicate_unknown_missing_and_coerced_fields_at_every_depth() {
        val cases = listOf(push(extra = ",\"generation\":1"), push(extra = ",\"owner\":\"alice\""),
            push().replace("\"deleted\":false", "\"deleted\":0"),
            push().replace("\"generation\":1", "\"generation\":\"1\""),
            push().replace("\"generation\":1", "\"generation\":1.0"),
            push().replace("\"generation\":1", "\"generation\":1e0"),
            push().replace("\"generation\":1", "\"generation\":9007199254740992"),
            push().replace("\"generation\":1", "\"generation\":01"),
            push().replace("\"generation\":1", "\"generation\":-0"),
            push().replace("\"generation\":1", "\"generation\":NaN"),
            push(value.dropLast(1) + ",\"note\":\"duplicate\"}"),
            push(value.replace(",\"style\":\"underline\"", "")),
            push(value.replace("\"start\":1", "\"start\":true")))
        cases.forEach { raw -> rejected { HighlightProtocol.decodePush(bytes(raw)) } }
    }

    @Test fun rejects_invalid_utf8_surrogates_trailing_text_and_deep_input() {
        rejected { HighlightProtocol.decodePush(byteArrayOf(0xc3.toByte(), 0x28)) }
        rejected { HighlightProtocol.decodePush(bytes(push().replace("private note", "\\ud800"))) }
        rejected { HighlightProtocol.decodePush(bytes(push() + " {}")) }
        rejected { HighlightProtocol.decodePush(bytes(push("[".repeat(40) + "0" + "]".repeat(40)))) }
        val literal = "\\u003cscript\\u003e\\n\\\"\\\\"
        val parsed = HighlightProtocol.decodePush(bytes(push().replace("private note", literal)))
        assertEquals("<script>\n\"\\", parsed.mutation.value!!.note)
    }

    @Test fun parses_snapshot_by_entity_order_not_event_sequence() {
        val page = HighlightProtocol.decodeSnapshot(bytes(snapshot(record("a", 5) + "," + record("b", 2))))
        assertEquals(listOf(5L, 2L), page.items.map { it.record.sequence })
        assertEquals(5L, page.watermark)
        assertEquals(1L, page.generations["study.highlight.v1"])
        assertEquals("opaque-cursor", page.cursor)
        assertTrue(page.done)
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record("b", 1) + "," + record("a", 2)))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record("a", 1) + "," + record("a", 2)))) }
        // SQLite BINARY order compares Unicode scalars; JVM UTF-16 differs here.
        HighlightProtocol.decodeSnapshot(bytes(snapshot(record("\ue000", 1) + "," + record("😀", 2))))
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record("😀", 1) + "," + record("\ue000", 2)))) }
    }

    @Test fun snapshot_rejects_reused_sequence_even_when_operations_differ() {
        val rows = listOf(record("a", 3), record("b", 2), record("c", 3, op(4)))
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(rows.joinToString(",")))) }
    }

    @Test fun snapshot_rejects_reused_origin_and_operation() {
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record("a", 1) + "," + record("b", 2, op(1))))) }
    }

    @Test fun tail_rejects_reused_origin_and_operation_across_different_event_kinds() {
        rejected { HighlightProtocol.decodeTail(page(record(sequence = 1) + "," + conflictItem(2, op(1), asTailEvent = true))) }
    }

    @Test fun history_rejects_reused_origin_and_operation() {
        rejected { HighlightProtocol.decodeConflicts(page(conflictItem(2) + "," + conflictItem(3, op(2)))) }
    }

    @Test fun operations_can_repeat_for_different_origins() {
        val rows = record("a", 2) + "," + record("b", 3, op(2), "phone")
        assertEquals(2, HighlightProtocol.decodeSnapshot(bytes(snapshot(rows))).items.size)
        assertEquals(2, HighlightProtocol.decodeTail(page(rows)).items.size)
    }

    @Test fun rejects_whole_page_when_last_item_or_domain_is_invalid() {
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record() + "," + record("b", 2).replace("\"end\":5", "\"end\":4")))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot().replace("study.highlight.v1", "unknown.domain"))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(extra = ",\"owner\":\"alice\""))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(record(sequence = 6)))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot().replace("\"watermark\":5", "\"watermark\":true"))) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot().replace("\"generations\":{\"study.highlight.v1\":1}", "\"generations\":{}"))) }
    }

    @Test fun enforces_streamed_envelope_and_page_item_limits() {
        rejected { HighlightProtocol.decodeSnapshot(ByteArray(4 * 1024 * 1024 + 1) { 32 }) }
        rejected { HighlightProtocol.decodePush(ByteArray(1024 * 1024 + 16 * 1024 + 1) { 32 }) }
        fun rows(count: Int) = (1..count).joinToString(",") { record(it.toString().padStart(3, '0'), it.toLong()) }
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(rows(129), watermark = 129))) }
        rejected { HighlightProtocol.decodeStart(bytes("""{"cursor":"${"x".repeat(2049)}"}""")) }
        val page = HighlightProtocol.decodeSnapshot(bytes(snapshot(rows(128), watermark = 128)))
        assertEquals(128, page.items.size)
        try { (page.items as MutableList).clear(); fail("Page exposed a mutable list") }
        catch (_: UnsupportedOperationException) { }
        try { (page.generations as MutableMap).clear(); fail("Page exposed a mutable generation map") }
        catch (_: UnsupportedOperationException) { }
    }

    @Test fun largest_tail_of_conflicts_with_both_full_values_is_accepted() {
        val rows = (2L..129L).joinToString(",") { conflictItem(it, asTailEvent = true) }
        val events = HighlightProtocol.decodeTail(page(rows)).items
        assertEquals(128, events.size)
        assertEquals(129L, events.last().sequence)
    }

    @Test fun json_decoder_limits_the_combined_structure_of_individually_small_containers() {
        val manyObjects = List(128) { "{}" }.joinToString(",", "[", "]")
        val raw = page(List(128) { manyObjects }.joinToString(","))
        assertTrue(raw.size < HighlightProtocol.MAX_PAGE_BYTES)
        rejected { HighlightJson.decode(raw, HighlightProtocol.MAX_PAGE_BYTES) }
    }

    @Test fun tail_keeps_tombstones_and_resets_and_checks_strict_sequences() {
        val tombstone = record(sequence = 2).replace("\"deleted\":false", "\"deleted\":true").replace(value, "null")
        val reset = """{"sequence":3,"kind":"reset","domain":"study.highlight.v1","entity_id":"","generation":2,"revision":0,"deleted":true,"value":null,"origin":"desktop","operation":"$operation"}"""
        val page = HighlightProtocol.decodeTail(bytes("""{"items":[$tombstone,$reset],"done":true,"cursor":"tail"}"""))
        assertTrue((page.items[0] as HighlightRecordEvent).record.deleted)
        assertTrue(page.items[1] is HighlightResetEvent)
        rejected { HighlightProtocol.decodeTail(bytes("""{"items":[$reset,$tombstone],"done":true,"cursor":"tail"}""")) }
        rejected { HighlightProtocol.decodeTail(bytes("""{"items":[${record().replace("\"deleted\":false", "\"deleted\":true")}],"done":true,"cursor":"tail"}""")) }
    }

    @Test fun validates_receipts_without_inventing_current_values_or_cursors() {
        val receipt = HighlightProtocol.decodeReceipt(bytes("""{"status":"applied","sequence":9,"generation":1,"revision":2,"duplicate":true}"""))
        assertTrue(receipt.duplicate)
        assertEquals(9L, receipt.sequence)
        assertEquals(2L, receipt.revision)
        rejected { HighlightProtocol.decodeReceipt(bytes("""{"status":"applied","sequence":9,"generation":1,"revision":0,"duplicate":false}""")) }
        assertEquals(0L, HighlightProtocol.decodeAck(bytes("""{"acknowledged_sequence":0}""")))
    }

    @Test fun revision_cannot_exceed_the_sequence_of_its_record() {
        val bad = record().replace("\"revision\":1", "\"revision\":2")
        rejected { HighlightProtocol.decodeSnapshot(bytes(snapshot(bad))) }
    }

    private fun receipt(status: String, revision: Int) = HighlightProtocol.decodeReceipt(bytes(
        """{"status":"$status","sequence":1,"generation":1,"revision":$revision,"duplicate":false}"""))

    @Test fun applied_revision_can_equal_but_cannot_exceed_its_sequence() {
        assertEquals(1L, receipt("applied", 1).revision)
        rejected { receipt("applied", 2) }
    }

    @Test fun conflict_receipt_requires_a_revision_older_than_the_conflict() {
        assertEquals(0L, receipt("conflict", 0).revision)
        rejected { receipt("conflict", 1) }
        rejected { receipt("conflict", 2) }
    }

    @Test fun reads_real_python_storage_vectors_including_conflict_and_reset() {
        fun fixture(name: String) = requireNotNull(javaClass.getResourceAsStream("/highlight-wire/$name.json")).use { it.readBytes() }
        val request = HighlightProtocol.decodePush(fixture("push"))
        assertEquals(HighlightStyle.STRIKETHROUGH, request.mutation.value!!.style)
        assertEquals(1L, HighlightProtocol.decodeReceipt(fixture("receipt")).revision)
        assertTrue(HighlightProtocol.decodeReceipt(fixture("duplicate_receipt")).duplicate)
        assertTrue(HighlightProtocol.decodeStart(fixture("snapshot_start")).isNotEmpty())
        val snapshot = HighlightProtocol.decodeSnapshot(fixture("snapshot"))
        assertEquals(request.mutation.value, snapshot.items.single().record.value)
        val tail = HighlightProtocol.decodeTail(fixture("tail"))
        assertEquals(listOf(2L, 3L, 4L, 5L), tail.items.map { it.sequence })
        val conflictEvent = tail.items.last() as HighlightConflictEvent
        val conflicts = HighlightProtocol.decodeConflicts(fixture("conflicts"))
        val conflictPush = HighlightProtocol.decodePush(fixture("conflict_push"))
        assertEquals(conflictPush.operation, conflictEvent.operation)
        assertEquals(conflictPush.mutation.entityId, conflictEvent.entityId)
        assertEquals(conflictPush.mutation, conflictEvent.conflict.submitted)
        assertEquals(conflictEvent, conflicts.items.single())
        assertEquals("stale phone intent", conflictEvent.conflict.submitted.value!!.note)
        assertEquals("edited on desktop", conflictEvent.conflict.current!!.value!!.note)
        assertEquals(HighlightReceiptStatus.CONFLICT, HighlightProtocol.decodeReceipt(fixture("conflict_receipt")).status)
        assertTrue(HighlightProtocol.decodeTail(fixture("reset_tail")).items.single() is HighlightResetEvent)
        assertEquals(6L, HighlightProtocol.decodeAck(fixture("ack")))
        for (field in listOf("\"reason\":\"revision\"", "\"generation\":1", "\"revision\":2")) {
            val invalid = String(fixture("conflicts"), Charsets.UTF_8).replaceFirst(field,
                when (field) {
                    "\"reason\":\"revision\"" -> "\"reason\":\"invented\""
                    "\"generation\":1" -> "\"generation\":0"
                    else -> "\"revision\":-1"
                })
            rejected { HighlightProtocol.decodeConflicts(bytes(invalid)) }
        }
    }

    @Test fun control_requests_have_only_the_fields_for_that_operation() {
        fun text(action: HighlightControl, cursor: String? = null, limit: Int? = null) =
            String(HighlightProtocol.encodeControl(action, cursor, limit), Charsets.UTF_8)
        assertEquals("{}", text(HighlightControl.SNAPSHOT_START))
        assertEquals("{\"cursor\":\"cursor\",\"limit\":128}", text(HighlightControl.SNAPSHOT_PAGE, "cursor", 128))
        assertEquals("{\"cursor\":\"cursor\"}", text(HighlightControl.ACK, "cursor"))
        assertEquals("{}", text(HighlightControl.CONFLICTS))
        rejected { text(HighlightControl.PULL) }
        rejected { text(HighlightControl.SNAPSHOT_START, "cursor") }
        rejected { text(HighlightControl.ACK, "cursor", 1) }
        rejected { text(HighlightControl.PULL, "cursor", 129) }
    }

    @Test fun failure_classification_preserves_recovery_choices_and_never_echoes_body() {
        val cases = mapOf("resnapshot_required" to HighlightFailureKind.RESNAPSHOT_REQUIRED,
            "operation_reused" to HighlightFailureKind.OPERATION_REUSED,
            "unsupported_domain" to HighlightFailureKind.UNSUPPORTED_DOMAIN)
        for ((code, kind) in cases) {
            val failure = HighlightProtocol.decodeFailure(409, bytes("""{"code":"$code","detail":"private note"}"""))
            assertEquals(kind, failure.kind)
            assertFalse(failure.toString().contains("private note"))
        }
        assertEquals(HighlightFailureKind.REPAIR_REQUEST, HighlightProtocol.decodeFailure(422, bytes("{}" )).kind)
        assertEquals(HighlightFailureKind.RETRY_LATER, HighlightProtocol.decodeFailure(503, bytes("{}")).kind)
        assertEquals(HighlightFailureKind.AUTHORIZATION_CHANGED, HighlightProtocol.decodeFailure(401, bytes("{}")).kind)
        rejected { HighlightProtocol.decodeFailure(409, bytes("""{"code":"resnapshot_required","code":"operation_reused"}""")) }
    }
}
