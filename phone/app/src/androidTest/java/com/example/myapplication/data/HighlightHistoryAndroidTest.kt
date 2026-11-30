package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.util.UUID

class HighlightHistoryAndroidTest {
    private val tag = UUID.randomUUID().toString()
    private val alias = "medos.fixture.replica.$tag"
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(app.cacheDir, tag)
    private val prefs = mutableSetOf<String>()
    private val base = object : ContextWrapper(app) {
        override fun getApplicationContext() = this
        override fun getDataDir() = root
        override fun getDatabasePath(name: String) = File(root, "databases/$name")
        override fun getSharedPreferences(name: String, mode: Int) =
            app.getSharedPreferences("$tag-$name".also { prefs.add(it) }, mode)
    }
    private val profile = CompanionProfile("a".repeat(32), "fixture@medos", "b".repeat(32),
        "https://192.168.1.1", "c".repeat(64), "d".repeat(43), "e".repeat(64))
    private val database get() = base.getDatabasePath("companion_highlights_${profile.namespace}.sqlite")
    private fun credentials() = CompanionCredentials(base, keyAlias = alias)
    private fun store(grant: Boolean = true): HighlightOutbox {
        val session = requireNotNull(credentials().capture())
        return CompanionStore(session).outbox(if (grant) HighlightAdmission.verified(session) else null)
    }
    private fun snapshot() = CompanionStore(requireNotNull(credentials().capture()))
    private val sample = StudyHighlight("uworld", "42", "article", "x", "", "", 0, 1,
        HighlightColor.BLUE, HighlightStyle.HIGHLIGHT, "A")
    private fun baseline(vararg events: HighlightRecordEvent, watermark: Long = 0) {
        val db = snapshot()
        db.applySnapshotPage(db.startSnapshot(db.checkpoint(), "start"), HighlightSnapshotPage(events.toList(),
            if (events.isEmpty()) emptyMap() else mapOf(HIGHLIGHT_DOMAIN to 1L), watermark, true, if (watermark == 0L) "tail" else "tail-$watermark"))
    }
    private fun <T> EditResult<T>.ok() = (this as EditResult.Ok).value
    private fun sql(statement: String) = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(statement) }

    @Before fun pair() { credentials().save(profile) }
    @After fun cleanup() {
        prefs.forEach(app::deleteSharedPreferences)
        root.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }


    private fun history() = snapshot().let { it.history(HighlightAdmission.verified(it.session)) }
    private fun op() = UUID.randomUUID().toString()
    private fun event(id: String, seq: Long, gen: Long = 1, rev: Long = 1, value: StudyHighlight? = sample) =
        HighlightRecordEvent(HighlightRecord(id, gen, rev, seq, value == null, value),"desktop", op())
    private fun conflict(id: String, seq: Long, gen: Long = 1, current: HighlightRecord? = null) = HighlightConflictEvent(
        seq, gen,"other", op(), id, HighlightConflictValue(HighlightMutation(id, gen, (current?.revision ?: 0)+1, false,
            sample.copy(note = "submitted")), current, HighlightConflictReason.REVISION))
    private fun scan(vararg events: HighlightConflictEvent, done: Boolean = true, cursor: String = "scan-${events.lastOrNull()?.sequence ?: history().workState().ok().lastConflict}") =
        history().applyConflictsPage(history().workState().ok(), historyWire(events.toList(), done, cursor, true))
    private fun pull(vararg events: HighlightEvent, done: Boolean = true, cursor: String = "pull-${events.lastOrNull()?.sequence ?: snapshot().checkpoint().tailSequence}") =
        history().applyTailPage(history().workState().ok(), historyWire(events.toList(), done, cursor, false))

    @Test fun ordered_pages_reset_projection_while_preserving_snapshot_and_history() {
        val seed = event("a", 1)
        baseline(seed, watermark = 1)
        scan().ok()
        val b = event("b", 2)
        val edited = event("a", 3, rev = 2, value = sample.copy(note = "edited"))
        val deleted = event("b", 4, rev = 2, value = null)
        val pair = conflict("a", 5, current = edited.record)
        pull(b, edited, deleted, pair, done = false, cursor = "part").ok()
        assertEquals(5L, history().pendingAck().ok()!!.sequence)
        assertEquals(edited, snapshot().listArticle("42").single())
        assertEquals(deleted, store().observe("42","b").ok().installed)
        val reset = HighlightResetEvent(6, 2,"desktop", op())
        pull(reset).ok()
        assertTrue(snapshot().listArticle("42").isEmpty())
        assertNull(store().observe("42","a").ok().installed)
        val n = event("a", 7, 2)
        pull(n, cursor = "seven").ok()
        assertEquals(n, store().listEffective("42").ok().single().installed)
        assertEquals(pair, history().readIssue(history().listHistoryIssues().ok().single().id).ok()!!.evidence)
        assertEquals(1L, snapshot().transaction { db, cp -> db.historyLong("SELECT watermark FROM epochs WHERE epoch=?", cp.activeEpoch!!) })
    }

    @Test fun independent_scan_and_overlap_gate_initial_and_renewed_ack() {
        val seed = event("a", 5)
        baseline(seed, watermark = 5)
        assertNull(history().pendingAck().ok())
        val historical = conflict("a", 3)
        val future = conflict("a", 6, current = seed.record)
        scan(historical, done = false, cursor = "continue").ok()
        assertEquals("continue", history().workState().ok().conflictCursor)
        assertNull(history().pendingAck().ok())
        assertEquals(EditResult.Blocked, pull(future))
        scan(future, cursor = "scan-end").ok()
        val a = checkNotNull(history().pendingAck().ok())
        assertEquals(5L, a.sequence)
        assertEquals("tail-5", a.cursor)
        pull(future, done = false, cursor = "six").ok()
        val b = checkNotNull(history().pendingAck().ok())
        assertEquals(6L, b.sequence)
        assertEquals(EditResult.Stale, history().ackSent(a, ackResponse(100)))
        assertEquals(EditResult.Invalid, history().ackSent(b, ackResponse(5)))
        assertEquals(EditResult.Invalid, history().ackSent(b,"{}".toByteArray()))
        assertEquals(b, history().pendingAck().ok())
        history().ackSent(b, ackResponse(100)).ok()
        pull(cursor = "renewed").ok()
        assertNull(history().pendingAck().ok())
        assertEquals(6L, snapshot().checkpoint().tailSequence)
        assertEquals(2, history().listHistoryIssues().ok().size)
    }

    @Test fun rejected_last_event_and_commit_faults_do_not_publish_any_partial_page() {
        baseline()
        val first = event("one", 1)
        scan().ok()
        val candidate = history().pendingAck().ok()
        val cp = snapshot().checkpoint()
        for (boundary in listOf("INSERT ON history_seen","INSERT ON record_heads","UPDATE OF pending ON history_state",
            "UPDATE OF tail_cursor ON stream_state","UPDATE OF caught_up ON history_state")) {
            sql("CREATE TRIGGER fail BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertEquals(EditResult.Storage, pull(first))
            sql("DROP TRIGGER fail")
            assertEquals(cp, snapshot().checkpoint())
            assertEquals(candidate, history().pendingAck().ok())
            assertTrue(snapshot().listArticle("42").isEmpty())
        }
        assertEquals(EditResult.Invalid, pull(first, event("two", 3)))
        assertEquals(cp, snapshot().checkpoint())
        assertTrue(history().workState().ok().blocked)
        assertTrue(snapshot().listArticle("42").isEmpty())
        assertNull(history().pendingAck().ok())
    }

    @Test fun exact_attribution_recovers_lost_reply_and_does_not_reverse_later_successor() {
        baseline()
        scan().ok()
        val box = store()
        val o = box.observeNew("42").ok()
        box.saveEdit(o, sample).ok()
        val a = checkNotNull(box.nextSend().ok())
        box.saveEdit(box.observe("42", o.entity).ok(), sample.copy(note = "b")).ok()
        val applied = HighlightRecordEvent(HighlightRecord(o.entity, 1, 1, 1, false, sample), profile.deviceId, a.operation)
        sql("CREATE TRIGGER fail BEFORE INSERT ON history_matches BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertEquals(EditResult.Storage, pull(applied))
        sql("DROP TRIGGER fail")
        assertNull(box.observe("42", o.entity).ok().installed)
        pull(applied).ok()
        assertEquals(applied, box.observe("42", o.entity).ok().installed)
        val b = checkNotNull(box.nextSend().ok())
        val mb = HighlightProtocol.decodePush(b.bytes).mutation
        assertEquals(1L, mb.baseRevision)
        box.applyReceipt(b, HighlightReceipt(HighlightReceiptStatus.APPLIED, 2, 1, 2, false)).ok()
        box.applyReceipt(a, HighlightReceipt(HighlightReceiptStatus.APPLIED, 1, 1, 1, true)).ok()
        val seen = box.observe("42", o.entity).ok()
        assertEquals("b", seen.visible?.note)
        assertEquals(b.operation, seen.accepted?.operation)
        box.saveEdit(seen, sample.copy(note = "c")).ok()
        assertEquals(2L, HighlightProtocol.decodePush(checkNotNull(box.nextSend().ok()).bytes).mutation.baseRevision)
    }

    @Test fun a_remote_only_issue_makes_one_version_scoped_choice_and_a_new_race_is_visible() {
        val initial = event("base", 1)
        baseline(initial, watermark = 1)
        scan().ok()
        val pair = conflict("base", 2, current = initial.record)
        pull(pair).ok()
        val h = history()
        val seen = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        h.resolve(seen, HistoryChoice.USE_EDITED).ok()
        assertEquals(EditResult.Stale, h.resolve(seen, HistoryChoice.USE_EDITED))
        val t = checkNotNull(store().nextSend().ok())
        val m = HighlightProtocol.decodePush(t.bytes).mutation
        assertEquals(1L, m.baseRevision)
        assertEquals(pair.conflict.submitted.value, m.value)
        val desktop = event("base", 3, rev = 2, value = sample.copy(note = "changed"))
        val next = HighlightConflictEvent(4, 1, profile.deviceId, t.operation,"base",
            HighlightConflictValue(m, desktop.record, HighlightConflictReason.REVISION))
        pull(desktop, next, cursor = "four").ok()
        val later = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(next, later.evidence)
        assertEquals(desktop, later.observation.installed)
        h.resolve(later, HistoryChoice.KEEP_CURRENT).ok()
        val box = store()
        val o = box.observe("42","base").ok()
        assertEquals(desktop.record.value, o.visible)
        box.saveEdit(o, sample.copy(note = "after")).ok()
        assertEquals(2L, HighlightProtocol.decodePush(checkNotNull(box.nextSend().ok()).bytes).mutation.baseRevision)
    }
    @Test fun eligibility_flip_and_failed_renewal_cannot_leave_half_a_candidate() {
        baseline()
        val h = history()
        val before = h.workState().ok()
        for (boundary in listOf("UPDATE OF continuation ON history_state","UPDATE OF pending ON history_state")) {
            sql("CREATE TRIGGER fail BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertEquals(EditResult.Storage, scan())
            sql("DROP TRIGGER fail")
            assertEquals(before, history().workState().ok())
            assertNull(history().pendingAck().ok())
        }
        scan().ok()
        val zero = checkNotNull(history().pendingAck().ok())
        assertEquals(0L, zero.sequence)
        pull(cursor = "renew-zero").ok()
        val renewed = checkNotNull(history().pendingAck().ok())
        assertNotEquals(zero, renewed)
        assertEquals(EditResult.Stale, h.ackSent(zero, ackResponse(200)))
        assertEquals(EditResult.Stale, h.requireResnapshot(before, HighlightFailure(HighlightFailureKind.RESNAPSHOT_REQUIRED, 409), zero))
        h.ackSent(renewed, ackResponse(200)).ok()
        assertNull(history().pendingAck().ok())
    }

    @Test fun fork_and_same_namespace_repair_fence_identical_sequence_and_dialogs() {
        val h = history()
        val initial = event("one", 1)
        baseline(initial, watermark = 1)
        scan().ok()
        val original = conflict("one", 2, current = initial.record)
        pull(original).ok()
        val a = checkNotNull(h.pendingAck().ok())
        val details = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        h.resolve(details, HistoryChoice.KEEP_CURRENT).ok()
        h.requireResnapshot(h.workState().ok(), HighlightFailure(HighlightFailureKind.RESNAPSHOT_REQUIRED, 409), a).ok()
        assertNull(h.pendingAck().ok())
        val db = snapshot()
        val staging = db.startSnapshot(db.checkpoint(),"restart")
        assertEquals(initial, db.listArticle("42").single())
        val other = event("one", 1, value = sample.copy(note = "fork"))
        db.applySnapshotPage(staging, HighlightSnapshotPage(listOf(other), mapOf(HIGHLIGHT_DOMAIN to 1L), 1, true,"branch"))
        val forked = conflict("one", 2, current = other.record).copy(operation = original.operation)
        scan(forked).ok()
        pull(forked, cursor = "branch2").ok()
        assertEquals(EditResult.Stale, h.ackSent(a, ackResponse(200)))
        val new = checkNotNull(h.pendingAck().ok())
        assertNotEquals(a.epoch, new.epoch)
        assertEquals(forked, h.readIssue(h.listHistoryIssues().ok().single().id).ok()?.evidence)
        credentials().save(profile)
        assertEquals(EditResult.Stale, h.pendingAck())
        assertEquals(EditResult.Stale, history().ackSent(new, ackResponse(2)))
        assertEquals(new.cursor, history().pendingAck().ok()?.cursor)
    }

    @Test fun reset_reconciliation_is_bounded_across_reopened_store_instances() {
        baseline()
        scan().ok()
        val box = store()
        repeat(35) { box.saveEdit(box.observeNew("42").ok(), sample.copy(note = "pending-$it")).ok() }
        val released = checkNotNull(box.nextSend().ok())
        pull(HighlightResetEvent(1, 2,"desktop", op())).ok()
        val progress = mutableListOf<Int>()
        while (true) {
            val h = history()
            val work = h.workState().ok()
            if (work.reconcileAfter == work.reconcileEnd) break
            progress+=h.continueReconciliation(work).ok()
        }
        assertEquals(listOf(16, 16, 3), progress)
        val issues = mutableListOf<HistoryIssueKey>()
        while (true) {
            val page = history().listHistoryIssues(issues.lastOrNull()?.id ?: 0L).ok()
            if (page.isEmpty()) break
            assertTrue(page.size <= 8)
            issues+=page
        }
        assertEquals(35, issues.size)
        assertNull(box.nextSend().ok())
        assertEquals(1L, snapshot().transaction { db, _ -> db.historyLong("SELECT attempt FROM outbox WHERE intent=?", released.order.toString()) })
    }
    /** Reconstructs the accepted v2 layout while retaining its actual immutable outbox, receipt and dispatch rows. */
    private fun v2Fixture() = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
        db.beginTransaction()
        try {
            for ((name, ddl) in HighlightHistorySchema.ddl.entries.reversed()) {
                val type = when { ddl.startsWith("CREATE TRIGGER") -> "TRIGGER"
                    ddl.startsWith("CREATE INDEX") || ddl.startsWith("CREATE UNIQUE INDEX") -> "INDEX"
                    else -> "TABLE" }
                db.execSQL("DROP $type $name")
            }
            db.version = 2
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Test fun populated_v2_migration_retains_frozen_bytes_and_uses_no_prior_ack_proof() {
        val installed = event("saved", 1)
        baseline(installed, watermark = 1)
        val box = store()
        box.saveEdit(box.observe("42","saved").ok(), sample.copy(note = "local")).ok()
        val a = checkNotNull(box.nextSend().ok())
        box.saveEdit(box.observe("42","saved").ok(), sample.copy(note = "successor")).ok()
        box.applyReceipt(a, HighlightReceipt(HighlightReceiptStatus.APPLIED, 2, 1, 2, false)).ok()
        val b = checkNotNull(box.nextSend().ok())
        v2Fixture()
        fun version() = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
        assertEquals(2, version())
        val expected = box.observe("42","saved").ok()
        assertEquals(3, version())
        assertEquals(installed, expected.installed)
        assertEquals("local", expected.accepted?.record?.value?.note)
        assertNull(history().pendingAck().ok())
        val replay = checkNotNull(store().nextSend().ok())
        assertArrayEquals(b.bytes, replay.bytes)
        assertEquals(2L, replay.attempt)
        assertEquals(3, version())
        scan().ok()
        assertEquals(1L, history().pendingAck().ok()?.sequence)
    }

    @Test fun failed_v2_migration_keeps_original_files_and_staging_until_retry() {
        baseline(event("kept", 1), watermark = 1)
        val db = snapshot()
        val staging = db.startSnapshot(db.checkpoint(),"stage")
        val part = db.applySnapshotPage(staging, HighlightSnapshotPage(listOf(event("partial", 2)),
            mapOf(HIGHLIGHT_DOMAIN to 1L), 2, false,"more"))
        v2Fixture()
        sql("CREATE TRIGGER fail BEFORE UPDATE ON stream_state BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertThrows(IllegalStateException::class.java) { db.startSnapshot(part,"new") }
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use {
            assertEquals(2, it.version)
            assertNull(it.historyLong("SELECT 1 FROM sqlite_master WHERE name='history_state'"))
        }
        sql("DROP TRIGGER fail")
        assertEquals(part, snapshot().checkpoint())
        db.applySnapshotPage(part, HighlightSnapshotPage(emptyList(), mapOf(HIGHLIGHT_DOMAIN to 1L), 2, true,"tail2"))
        assertEquals("partial", db.listArticle("42").single().record.entityId)
    }

    @Test fun empty_v2_ownership_is_read_only_and_conflict_only_v3_blocks_adoption() {
        baseline(watermark = 1)
        v2Fixture()
        credentials().checkPairing(profile.namespace, true)
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { assertEquals(2, it.version) }
        scan(conflict("missing", 1)).ok()
        assertTrue(snapshot().listArticle("42").isEmpty())
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
    }
    @Test fun historical_conflict_for_released_work_preserves_independent_successor_and_decision_rollback() {
        val seed = event("local", 1)
        baseline(seed, watermark = 1)
        val box = store()
        box.saveEdit(box.observe("42","local").ok(), sample.copy(note = "offered")).ok()
        val first = checkNotNull(box.nextSend().ok())
        box.saveEdit(box.observe("42","local").ok(), sample.copy(note = "newer")).ok()
        val desktop = event("local", 2, rev = 2, value = sample.copy(note = "desktop"))
        val pair = HighlightConflictEvent(3, 1, profile.deviceId, first.operation,"local",
            HighlightConflictValue(HighlightProtocol.decodePush(first.bytes).mutation, desktop.record, HighlightConflictReason.REVISION))
        baseline(desktop, watermark = 3)
        scan(pair).ok()
        pull().ok()
        val h = history()
        val seen = checkNotNull(h.readIssue(h.listHistoryIssues().ok().first().id).ok())
        assertEquals(first.order, seen.selectedIntent)
        assertEquals("newer", seen.observation.visible?.note)
        assertEquals(EditResult.Blocked, h.resolve(seen, HistoryChoice.USE_EDITED))
        sql("CREATE TRIGGER fail BEFORE UPDATE OF closed ON history_issues BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertEquals(EditResult.Storage, h.resolve(seen, HistoryChoice.KEEP_CURRENT))
        sql("DROP TRIGGER fail")
        assertEquals(seen, h.readIssue(seen.key.id).ok())
        h.resolve(seen, HistoryChoice.KEEP_CURRENT).ok()
        assertEquals("newer", box.observe("42","local").ok().visible?.note)
        assertNull(box.nextSend().ok())
    }

    @Test fun never_released_current_base_may_be_reauthorized_but_old_uncertain_operation_cannot_return() {
        baseline()
        val s = store()
        val a = s.observeNew("42").ok()
        s.saveEdit(a, sample).ok()
        val uncertain = checkNotNull(s.nextSend().ok())
        val b = s.observeNew("42").ok()
        s.saveEdit(b, sample.copy(note = "never")).ok()
        credentials().save(profile.copy(deviceId = "9".repeat(32)))
        credentials().save(profile)
        baseline()
        val h = history()
        assertNull(store().nextSend().ok())
        scan().ok()
        pull().ok()
        while (true) {
            val work = h.workState().ok()
            if (work.reconcileAfter == work.reconcileEnd) break
            h.continueReconciliation(work).ok()
        }
        val retry = checkNotNull(store().nextSend().ok())
        assertNotEquals(uncertain.operation, retry.operation)
        assertEquals(b.entity, HighlightProtocol.decodePush(retry.bytes).mutation.entityId)
        val issue = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(a.entity, issue.key.entity)
        h.resolve(issue, HistoryChoice.SAVE_AS_NEW).ok()
        val another = checkNotNull(store().nextSend(retry.order).ok())
        val fresh = HighlightProtocol.decodePush(another.bytes)
        assertNotEquals(a.entity, fresh.mutation.entityId)
        assertEquals(0L, fresh.mutation.baseRevision)
        assertEquals(sample, fresh.mutation.value)
        assertEquals(EditResult.Stale, s.applyReceipt(uncertain, HighlightReceipt(HighlightReceiptStatus.APPLIED, 1, 1, 1, false)))
    }

    @Test fun dispatch_budget_returns_item_seventeen_then_yields_at_four_turns() {
        val ids = (1..21).map { "item-%02d".format(java.util.Locale.ROOT, it) }
        val rows = ids.mapIndexed { i, id -> event(id, i+1L) }
        baseline(*rows.toTypedArray(), watermark = 21)
        scan().ok()
        val s = store()
        for (id in ids) s.saveEdit(s.observe("42", id).ok(), sample.copy(note = "mine")).ok()
        val others = ids.take(16).mapIndexed { i, id -> event(id, 22L+i, rev = 2, value = sample.copy(note = "other")) }
        pull(*others.toTypedArray()).ok()
        val seen = mutableListOf<Long>()
        val first = s.dispatchPass(0, false) { seen+=it.order; true }.ok()
        assertEquals(listOf(17L, 18L, 19L), seen)
        assertEquals(SendPass(19, false), first)
        val end = s.dispatchPass(first.after, false) { seen+=it.order; true }.ok()
        assertEquals(SendPass(21, true), end)
        assertEquals(listOf(17L, 18L, 19L, 20L, 21L), seen)
    }
    @Test fun large_sparse_pages_reopen_and_indexed_seeks_preserve_nested_unicode() {
        val large = sample.copy(exact = "😀".repeat(10000), end = 20000, note = "Ж".repeat(20000))
        val seed = event("item", 1, value = large)
        baseline(seed, watermark = 30)
        val prior = conflict("item", 5, current = seed.record)
        val pair = prior.copy(conflict = prior.conflict.copy(submitted = prior.conflict.submitted.copy(value = large.copy(style = HighlightStyle.UNDERLINE))))
        val first = historyWire(listOf(pair), false,"history-a", true)
        assertTrue(first.size>65536)
        val h = history()
        h.applyConflictsPage(h.workState().ok(), first).ok()
        scan(conflict("item", 21, current = seed.record), cursor = "history-b").ok()
        val issue = checkNotNull(h.readIssue(h.listHistoryIssues().ok().first().id).ok())
        assertEquals(pair, issue.evidence)
        assertEquals(30L, h.pendingAck().ok()?.sequence)
        snapshot().transaction { db, cp ->
            val plans = listOf(
                "SELECT entity FROM record_heads WHERE epoch=? AND generation=1 AND article='42' AND entity>'k' ORDER BY entity LIMIT 8" to arrayOf(cp.activeEpoch!!),
                "SELECT fact FROM history_seen WHERE epoch=? AND origin='other' AND operation='probe'" to arrayOf(cp.activeEpoch),
                "SELECT id FROM history_issues WHERE closed=0 AND id>? ORDER BY id LIMIT 8" to arrayOf("0"),
                "SELECT id FROM intents WHERE id>? AND id<=100 ORDER BY id LIMIT 16" to arrayOf("0"))
            for ((query, args) in plans) db.rawQuery("EXPLAIN QUERY PLAN $query", args).use { rows ->
                assertTrue(rows.moveToFirst())
                assertTrue(rows.getString(3).contains("SEARCH", ignoreCase = true))
            }
        }
    }

    @Test fun conflicting_overlap_keeps_first_pair_and_holds_the_cursor() {
        val original = event("base", 1)
        baseline(original, watermark = 1)
        val pair = conflict("base", 2, current = original.record)
        scan(pair).ok()
        val expected = snapshot().checkpoint()
        val different = pair.copy(conflict = pair.conflict.copy(submitted = pair.conflict.submitted.copy(value = sample.copy(note = "different"))))
        assertEquals(EditResult.Invalid, pull(different))
        assertEquals(expected, snapshot().checkpoint())
        val h = history()
        assertTrue(h.workState().ok().blocked)
        assertEquals(pair, h.readIssue(h.listHistoryIssues().ok().single().id).ok()?.evidence)
        assertNull(h.pendingAck().ok())
    }

    @Test fun confirmed_delete_and_save_as_new_use_fresh_authority_and_preserve_original_id() {
        val seed = event("old", 1)
        baseline(seed, watermark = 1)
        scan().ok()
        val pair = conflict("old", 2, current = seed.record)
        pull(pair).ok()
        val h = history()
        val first = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        h.resolve(first, HistoryChoice.CONFIRMED_DELETE).ok()
        val t = checkNotNull(store().nextSend().ok())
        val m = HighlightProtocol.decodePush(t.bytes).mutation
        assertTrue(m.deleted)
        assertEquals(1L, m.baseRevision)
        val tomb = HighlightRecord("old", 1, 2, 3, true, null)
        val raced = conflict("old", 4, current = tomb)
        pull(HighlightRecordEvent(tomb, profile.deviceId, t.operation), raced).ok()
        val later = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(EditResult.Invalid, h.resolve(later, HistoryChoice.USE_EDITED))
        h.resolve(later, HistoryChoice.SAVE_AS_NEW).ok()
        val fresh = HighlightProtocol.decodePush(checkNotNull(store().nextSend().ok()).bytes)
        assertNotEquals(m.entityId, fresh.mutation.entityId)
        assertEquals(0L, fresh.mutation.baseRevision)
        assertEquals(tomb, store().observe("42","old").ok().installed?.record)
    }
    @Test fun network_snapshot_callbacks_obey_existing_exchange_pauses_under_the_commit_guard() {
        baseline()
        val box = store()
        val fresh = box.observeNew("42").ok()
        box.saveEdit(fresh, sample).ok()
        val sent = checkNotNull(box.nextSend().ok())
        val h = history()
        val captured = h.workState().ok()
        box.recordFailure(sent, EditReason.TLS).ok()
        assertEquals(EditResult.Blocked, h.startSnapshot(captured, """{"cursor":"start"}""".toByteArray()))
        val db = snapshot()
        assertEquals(captured.checkpoint, db.checkpoint())
        // A staged local replica can also have an independent permission or trust pause.
        val staged = db.startSnapshot(db.checkpoint(), "already-staged")
        val next = h.workState().ok()
        val empty = """{"items":[],"generations":{},"watermark":0,"done":true,"cursor":"tail-next"}""".toByteArray()
        assertEquals(EditResult.Blocked, h.applySnapshotPage(next, empty))
        assertEquals(staged, db.checkpoint())
    }

    @Test fun advancing_tail_cannot_acknowledge_an_unchanged_or_known_conflict_cursor() {
        for (wrong in listOf("tail", "history-token")) {
            baseline()
            scan(cursor = "history-token").ok()
            val h = history()
            val cp = snapshot().checkpoint()
            val seed = event("one", 1)
            assertEquals(EditResult.Invalid, pull(seed, cursor = wrong))
            assertEquals(cp, snapshot().checkpoint())
            assertTrue(snapshot().listArticle("42").isEmpty())
            assertNull(h.pendingAck().ok())
            assertTrue(h.workState().ok().blocked)
        }
    }

    @Test fun sparse_nonfinal_progress_cannot_reuse_its_own_continuation() {
        baseline()
        val h = history()
        scan(conflict("one", 1), done = false, cursor = "conflicts-page").ok()
        val first = h.workState().ok()
        assertEquals(EditResult.Invalid, scan(conflict("two", 2), done = false, cursor = "conflicts-page"))
        val after = h.workState().ok()
        assertEquals(first.conflictCursor, after.conflictCursor)
        assertEquals(first.lastConflict, after.lastConflict)
        assertEquals(1, h.listHistoryIssues().ok().size)
        assertNull(h.pendingAck().ok())
    }
    @Test fun colliding_operation_keeps_the_remote_subject_and_local_delete_as_separate_issues() {
        val initial = event("local", 1)
        baseline(initial, watermark = 1)
        val box = store()
        box.saveEdit(box.observe("42", "local").ok(), null).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        scan().ok()
        val remote = event("other", 2)
        val collision = conflict("other", 3, current = remote.record).copy(origin = profile.deviceId, operation = ticket.operation)
        pull(remote, collision).ok()
        val h = history()
        val issues = h.listHistoryIssues().ok().associateBy { it.entity }
        assertEquals(setOf("local", "other"), issues.keys)
        val local = checkNotNull(h.readIssue(issues.getValue("local").id).ok())
        assertEquals(ticket.order, local.selectedIntent)
        assertTrue(local.hasProposal)
        assertNull(local.proposed)
        assertEquals(initial, local.observation.installed)
        val other = checkNotNull(h.readIssue(issues.getValue("other").id).ok())
        assertNull(other.selectedIntent)
        assertEquals(collision.conflict.submitted.value, other.proposed)
        h.resolve(local, HistoryChoice.KEEP_CURRENT).ok()
        assertEquals("other", h.listHistoryIssues().ok().single().entity)
        assertEquals(initial.record.value, box.observe("42", "local").ok().visible)
    }

    @Test fun delayed_failure_after_reset_cannot_relabel_work_on_the_new_generation() {
        baseline()
        val box = store()
        val new = box.observeNew("42").ok()
        box.saveEdit(new, sample).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        scan().ok()
        pull(HighlightResetEvent(1, 2, "desktop", op())).ok()
        assertEquals(EditResult.Stale, box.recordFailure(ticket, EditReason.CORRECTION))
        assertEquals(EditReason.HISTORY, box.observe("42", new.entity).ok().reason)
    }
    @Test fun reset_and_new_generation_in_one_page_rollback_and_commit_together() {
        val old = event("old", 1)
        baseline(old, watermark = 1)
        scan().ok()
        val before = snapshot().checkpoint()
        val pending = history().pendingAck().ok()
        val edited = event("old", 2, rev = 2)
        val reset = HighlightResetEvent(3, 2, "desktop", op())
        val fresh = event("new", 4, gen = 2)
        sql("CREATE TRIGGER fail BEFORE INSERT ON record_heads WHEN NEW.generation=2 BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertEquals(EditResult.Storage, pull(edited, reset, fresh))
        sql("DROP TRIGGER fail")
        assertEquals(before, snapshot().checkpoint())
        assertEquals(pending, history().pendingAck().ok())
        assertEquals(old, snapshot().listArticle("42").single())
        pull(edited, reset, fresh).ok()
        assertEquals(fresh, snapshot().listArticle("42").single())
        assertNull(store().observe("42", "old").ok().installed)
        assertEquals(4L, history().pendingAck().ok()?.sequence)
    }

    @Test fun resnapshot_from_each_read_endpoint_and_push_restarts_coverage_without_a_sticky_pause() {
        val expiry = HighlightFailure(HighlightFailureKind.RESNAPSHOT_REQUIRED, 409)
        for (endpoint in listOf(HighlightControl.SNAPSHOT_START, HighlightControl.SNAPSHOT_PAGE, HighlightControl.CONFLICTS,
            HighlightControl.PULL, HighlightControl.ACK)) {
            baseline(watermark = 1)
            val h = history()
            if (endpoint == HighlightControl.SNAPSHOT_PAGE) h.startSnapshot(h.workState().ok(),
                """{"cursor":"next-snapshot"}""".toByteArray()).ok()
            if (endpoint == HighlightControl.PULL || endpoint == HighlightControl.ACK) scan().ok()
            val expected = h.workState().ok()
            val ack = if (endpoint == HighlightControl.ACK) checkNotNull(h.pendingAck().ok()) else null
            h.requireResnapshot(expected, expiry, ack).ok()
            val reopened = history().workState().ok()
            assertNull(reopened.checkpoint.tailCursor)
            assertNull(reopened.checkpoint.snapshotCursor)
            assertNull(reopened.conflictCursor)
            assertFalse(reopened.scanDone)
            assertEquals(EditResult.Stale, h.requireResnapshot(expected, expiry, ack))
        }
        baseline()
        scan().ok()
        pull().ok()
        val box = store()
        box.saveEdit(box.observeNew("42").ok(), sample).ok()
        val old = checkNotNull(box.nextSend().ok())
        box.recordFailure(old, expiry).ok()
        val h = history()
        val start = h.startSnapshot(h.workState().ok(), """{"cursor":"fresh-snapshot"}""".toByteArray()).ok()
        assertNotNull(start.stagingEpoch)
        val empty = """{"items":[],"generations":{},"watermark":0,"done":true,"cursor":"fresh-tail"}""".toByteArray()
        h.applySnapshotPage(h.workState().ok(), empty).ok()
        assertNull(box.exchangePause().ok())
        scan().ok()
        pull().ok()
        h.continueReconciliation(h.workState().ok()).ok()
        box.saveEdit(box.observeNew("42").ok(), sample.copy(note = "independent")).ok()
        assertNotEquals(old.operation, checkNotNull(box.nextSend().ok()).operation)
    }
    private fun receiptFork(receiptFirst: Boolean) {
        val old = event("a", 1)
        baseline(old, watermark = 1)
        scan().ok()
        val box = store()
        val mine = sample.copy(note = "phone")
        box.saveEdit(box.observe("42", "a").ok(), mine).ok()
        val send = checkNotNull(box.nextSend().ok())
        val receipt = HighlightReceipt(HighlightReceiptStatus.APPLIED, 2, 1, 2, false)
        if (receiptFirst) {
            box.applyReceipt(send, receipt).ok()
            assertEquals(mine, box.observe("42","a").ok().accepted?.record?.value)
            box.saveEdit(box.observe("42","a").ok(), sample.copy(note = "successor")).ok()
        }
        val other = event("b", 2)
        pull(other).ok()
        if (!receiptFirst) box.applyReceipt(send, receipt).ok()
        val reopened = store()
        val observed = reopened.observe("42","a").ok()
        assertNull(observed.accepted)
        assertEquals(old, observed.installed)
        assertNull(reopened.listEffective("42").ok().single { it.entity=="a" }.accepted)
        if (!receiptFirst) reopened.saveEdit(observed, sample.copy(note = "later")).ok()
        assertNull(reopened.nextSend().ok())
        val details = history().listHistoryIssues().ok().map { checkNotNull(history().readIssue(it.id).ok()) }
        val issue = details.single { it.selectedIntent == send.order }
        assertEquals(receipt, issue.submission?.receipt)
        assertEquals(other, issue.evidence)
        assertEquals(2L, history().pendingAck().ok()?.sequence)
    }

    @Test fun receipt_before_divergent_covered_tail_cannot_authorize_successor() = receiptFork(true)
    @Test fun receipt_after_divergent_covered_tail_cannot_authorize_successor() = receiptFork(false)

    private fun localReview(released: Boolean, lost: Boolean = false) {
        val original = event("review",1)
        baseline(original,watermark=1)
        scan().ok()
        pull().ok()
        val box = store()
        val proposed = sample.copy(note="phone")
        box.saveEdit(box.observe("42","review").ok(),proposed).ok()
        val old = if (released) checkNotNull(box.nextSend().ok()) else null
        val later = event("review",2,rev=2,value=sample.copy(note="desktop"))
        if (old != null && !lost) box.recordFailure(old,EditReason.UNKNOWN_REPLY).ok()
        if (old != null && lost) repeat(2) { assertEquals(old.operation,checkNotNull(box.nextSend().ok()).operation) }
        pull(later).ok()
        if (lost) assertEquals(1,history().listHistoryIssues().ok().size)
        assertNull(box.nextSend(manual=true).ok())
        val h = history()
        val issue = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(original,issue.submission?.original)
        assertEquals(proposed,issue.proposed)
        assertEquals(later,issue.observation.installed)
        assertEquals(if (lost) 3L else if (released) 1L else 0L,issue.submission?.attempt)
        h.resolve(issue,HistoryChoice.USE_EDITED).ok()
        val fresh = checkNotNull(store().nextSend().ok())
        assertNotEquals(old?.operation,fresh.operation)
        assertEquals(2L,HighlightProtocol.decodePush(fresh.bytes).mutation.baseRevision)
        assertEquals(proposed,HighlightProtocol.decodePush(fresh.bytes).mutation.value)
    }
    @Test fun changed_local_base_is_reopened_and_resolved_against_new_revision() = localReview(false)
    @Test fun missing_reply_without_an_attributed_conflict_is_actionable() = localReview(true)

    @Test fun completely_lost_reply_on_a_displaced_base_becomes_actionable_at_catch_up() = localReview(true,lost=true)

    private fun cursorMisuse(which: String) {
        val old = event("old",3)
        baseline(old,watermark=3)
        scan(conflict("one",1),done=false,cursor="first-sparse").ok()
        scan(conflict("two",2),cursor="last-sparse").ok()
        pull(event("new",4),cursor="earlier-tail").ok()
        pull(event("new",5,rev=2),cursor="later-tail").ok()
        val before = snapshot().checkpoint()
        assertEquals(EditResult.Invalid,pull(event("next",6),cursor=which))
        assertEquals(before,snapshot().checkpoint())
        assertNull(history().pendingAck().ok())
        assertNull(store().observe("42","next").ok().installed)
    }
    @Test fun earlier_sparse_cursor_cannot_become_a_tail_ticket() = cursorMisuse("first-sparse")
    @Test fun earlier_tail_cursor_cannot_move_to_another_position() = cursorMisuse("earlier-tail")
    @Test fun staging_cursor_cannot_become_a_tail_ticket() = cursorMisuse("start")

    private fun filteredIssues(matched: Int) {
        baseline()
        scan().ok()
        val box = store()
        val tickets = (1..matched+1).map {
            box.saveEdit(box.observeNew("42").ok(),sample).ok()
            val after = it.toLong()-1
            checkNotNull(box.nextSend(after).ok())
        }
        baseline()
        scan().ok()
        val records = tickets.take(matched).mapIndexed { i,ticket ->
            val m = HighlightProtocol.decodePush(ticket.bytes).mutation
            HighlightRecordEvent(HighlightRecord(m.entityId,1,1,i+1L,false,sample),profile.deviceId,ticket.operation)
        }
        pull(*records.toTypedArray()).ok()
        val first = store().listIssues(0,8)
        val issues = if (matched == 16) {
            assertTrue(first is EditResult.ContinueIssueScan)
            val after = (first as EditResult.ContinueIssueScan).after
            assertEquals(tickets[15].order,after)
            store().listIssues(after,8).ok()
        } else first.ok()
        assertEquals(listOf(tickets.last().order),issues.map { it.order })
    }

    @Test fun eight_matched_old_intents_do_not_hide_the_ninth_unmatched_issue() = filteredIssues(8)
    @Test fun bounded_issue_scan_returns_a_resumable_key_after_sixteen_filtered_rows() = filteredIssues(16)

    @Test fun pre_guard_schema_three_preserves_personal_evidence_and_requires_a_fresh_frontier() {
        val old = event("old",1)
        baseline(old,watermark=1)
        scan().ok()
        val retained = conflict("old",2,current=old.record)
        pull(retained).ok()
        val originalKey = history().listHistoryIssues().ok().single()
        sql("DROP INDEX issue_by_intent")
        sql("DROP INDEX released_by_entity")
        sql("DROP TABLE receipt_positions")
        sql("DROP TABLE cursor_roles")
        assertTrue(CompanionStore.hasOwnedState(base,profile.namespace))
        val h = history()
        val refreshed = h.workState().ok()
        assertNull(refreshed.checkpoint.tailCursor)
        assertNull(h.pendingAck().ok())
        assertEquals(old,snapshot().listArticle("42").single())
        assertEquals(retained,h.readIssue(originalKey.id).ok()?.evidence)
        assertEquals(refreshed,h.workState().ok())
    }

    @Test fun late_wrong_generation_receipt_keeps_exact_historical_evidence_and_fences_successors() {
        baseline()
        scan().ok()
        val box = store()
        val entity = box.observeNew("42").ok()
        box.saveEdit(entity,sample).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        val applied = HighlightRecordEvent(HighlightRecord(entity.entity,1,1,1,false,sample),profile.deviceId,ticket.operation)
        pull(applied).ok()
        box.saveEdit(box.observe("42",entity.entity).ok(),sample.copy(note="successor")).ok()
        val contradictory = HighlightReceipt(HighlightReceiptStatus.APPLIED,2,2,1,false)
        box.applyReceipt(ticket,contradictory).ok()
        assertNull(store().nextSend().ok())
        val h = history()
        val issue = h.listHistoryIssues().ok().map { checkNotNull(h.readIssue(it.id).ok()) }.single { it.selectedIntent == ticket.order }
        assertEquals(EditReason.CONTRADICTION,issue.observation.reason)
        assertEquals(applied,issue.evidence)
        assertEquals(applied,issue.observation.installed)
        assertNull(issue.submission?.receipt)
        assertEquals(HistoryResponse(contradictory.status,2,2,1),issue.submission?.contradiction)
    }

    private fun conflictBeforeTail(choice: HistoryChoice) {
        val initial = event("changed", 1)
        baseline(initial, watermark = 1)
        scan().ok()
        pull().ok()
        val box = store()
        val mine = sample.copy(note = "mine")
        box.saveEdit(box.observe("42", "changed").ok(), mine).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        val desktop = event("changed", 2, rev = 2, value = sample.copy(note = "desktop"))
        val submitted = HighlightProtocol.decodePush(ticket.bytes).mutation
        val conflict = HighlightConflictEvent(3, 1, profile.deviceId, ticket.operation, "changed",
            HighlightConflictValue(submitted, desktop.record, HighlightConflictReason.REVISION))
        val receipt = HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 2, false)
        box.applyReceipt(ticket, receipt).ok()

        val h = history()
        val provisional = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(initial, provisional.observation.installed)
        assertEquals(receipt, provisional.submission?.receipt)
        assertEquals(EditResult.Blocked, h.resolve(provisional, choice))
        assertNull(store().nextSend(manual = true).ok())
        pull(desktop, done = true).ok()
        val partial = checkNotNull(history().readIssue(provisional.key.id).ok())
        assertEquals(desktop, partial.observation.installed)
        assertEquals(EditResult.Blocked, history().resolve(partial, choice))

        pull(conflict).ok()
        assertEquals(EditResult.Stale, h.resolve(provisional, choice))
        val current = checkNotNull(history().readIssue(history().listHistoryIssues().ok().single().id).ok())
        assertEquals(conflict, current.evidence)
        assertEquals(desktop, current.observation.installed)
        assertEquals(mine, current.proposed)
        history().resolve(current, choice).ok()
        box.applyReceipt(ticket, receipt.copy(duplicate = true)).ok()
        assertTrue(history().listHistoryIssues().ok().isEmpty())
        val replacement = store().nextSend(manual = true).ok()
        if (choice == HistoryChoice.KEEP_CURRENT) {
            assertNull(replacement)
            assertEquals(desktop.record.value, store().observe("42", "changed").ok().visible)
        } else {
            val fresh = checkNotNull(replacement)
            assertNotEquals(ticket.operation, fresh.operation)
            val mutation = HighlightProtocol.decodePush(fresh.bytes).mutation
            assertEquals(2L, mutation.baseRevision)
            assertEquals(mine, mutation.value)
        }
    }

    @Test fun known_conflict_prohibits_keep_current_until_its_position_is_covered() =
        conflictBeforeTail(HistoryChoice.KEEP_CURRENT)

    @Test fun known_conflict_prohibits_use_edited_until_its_position_is_covered() =
        conflictBeforeTail(HistoryChoice.USE_EDITED)

    @Test fun automatically_closed_unknown_reply_reopens_on_a_late_contradiction() {
        baseline()
        scan().ok()
        pull().ok()
        val box = store()
        val initial = box.observeNew("42").ok()
        box.saveEdit(initial, sample).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        box.recordFailure(ticket, EditReason.UNKNOWN_REPLY).ok()
        val provisional = history().listHistoryIssues().ok().single()
        val exact = HighlightRecordEvent(HighlightRecord(initial.entity, 1, 1, 1, false, sample),
            profile.deviceId, ticket.operation)
        pull(exact).ok()
        assertTrue(history().listHistoryIssues().ok().isEmpty())
        assertTrue(checkNotNull(history().readIssue(provisional.id).ok()).key.closed)
        val contrary = HighlightReceipt(HighlightReceiptStatus.APPLIED, 2, 2, 1, false)
        box.applyReceipt(ticket, contrary).ok()
        val h = history()
        val reopened = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(ticket.order, reopened.selectedIntent)
        assertEquals(exact, reopened.observation.installed)
        assertEquals(exact, reopened.evidence)
        assertEquals(HistoryResponse(contrary.status, 2, 2, 1), reopened.submission?.contradiction)
        assertEquals(EditReason.CONTRADICTION, reopened.observation.reason)
        assertNull(store().nextSend(manual = true).ok())
        h.resolve(reopened, HistoryChoice.KEEP_CURRENT).ok()
        box.applyReceipt(ticket, contrary.copy(duplicate = true)).ok()
        assertTrue(history().listHistoryIssues().ok().isEmpty())
        assertTrue(checkNotNull(history().readIssue(reopened.key.id).ok()).key.closed)
    }

    @Test fun exact_conflict_arriving_after_an_explicit_dismissal_does_not_duplicate_the_choice() {
        val original = event("settled", 1)
        baseline(original, watermark = 1)
        scan().ok()
        pull().ok()
        val box = store()
        box.saveEdit(box.observe("42", "settled").ok(), sample.copy(note = "local")).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        box.recordFailure(ticket, EditReason.UNKNOWN_REPLY).ok()
        val h = history()
        val decided = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        h.resolve(decided, HistoryChoice.KEEP_CURRENT).ok()
        val remote = event("settled", 2, rev = 2, value = sample.copy(note = "remote"))
        val conflict = HighlightConflictEvent(3, 1, profile.deviceId, ticket.operation, "settled",
            HighlightConflictValue(HighlightProtocol.decodePush(ticket.bytes).mutation, remote.record, HighlightConflictReason.REVISION))
        pull(remote, conflict).ok()
        assertTrue(history().listHistoryIssues().ok().isEmpty())
        assertTrue(checkNotNull(history().readIssue(decided.key.id).ok()).key.closed)
        assertNull(store().nextSend(manual = true).ok())
        assertEquals(remote, store().observe("42", "settled").ok().installed)
    }

    @Test fun old_conflict_receipt_does_not_set_a_decision_floor_on_an_independently_scanned_branch() {
        val initial = event("branch", 1)
        baseline(initial, watermark = 1)
        scan().ok()
        pull().ok()
        val box = store()
        val desired = sample.copy(note = "phone")
        box.saveEdit(box.observe("42", "branch").ok(), desired).ok()
        val issued = checkNotNull(box.nextSend().ok())
        box.applyReceipt(issued, HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 2, false)).ok()
        val key = history().listHistoryIssues().ok().single()
        val forked = event("branch", 1, value = sample.copy(note = "other-branch"))
        baseline(forked, watermark = 1)
        scan().ok()
        pull().ok()
        val h = history()
        val observed = checkNotNull(h.readIssue(key.id).ok())
        assertEquals(forked, observed.observation.installed)
        h.resolve(observed, HistoryChoice.USE_EDITED).ok()
        val fresh = checkNotNull(store().nextSend().ok())
        assertNotEquals(issued.operation, fresh.operation)
        val mutation = HighlightProtocol.decodePush(fresh.bytes).mutation
        assertEquals(1L, mutation.baseRevision)
        assertEquals(desired, mutation.value)
    }

    @Test fun sparse_conflict_above_the_ordered_frontier_is_provisional_without_a_local_receipt() {
        val initial = event("sparse", 1)
        baseline(initial, watermark = 1)
        val remote = event("sparse", 2, rev = 2)
        val pair = conflict("sparse", 3, current = remote.record)
        scan(pair).ok()
        pull().ok()
        val h = history()
        val key = h.listHistoryIssues().ok().single()
        val stale = checkNotNull(h.readIssue(key.id).ok())
        assertEquals(EditResult.Blocked, h.resolve(stale, HistoryChoice.USE_EDITED))
        pull(remote, pair).ok()
        assertEquals(EditResult.Stale, h.resolve(stale, HistoryChoice.USE_EDITED))
        val actual = checkNotNull(history().readIssue(key.id).ok())
        history().resolve(actual, HistoryChoice.USE_EDITED).ok()
        assertEquals(2L, HighlightProtocol.decodePush(checkNotNull(store().nextSend().ok()).bytes).mutation.baseRevision)
    }

    private fun displacedReceiptOnSharedPrefix(choice: HistoryChoice, legacyDuplicate: Boolean = false) {
        val original = event("branch-edit", 1)
        baseline(original, watermark = 1)
        scan().ok()
        pull(cursor = "common-prefix").ok()
        val epoch = checkNotNull(snapshot().checkpoint().activeEpoch)
        val box = store()
        val mine = sample.copy(note = "phone edit")
        box.saveEdit(box.observe("42", "branch-edit").ok(), mine).ok()
        val first = checkNotNull(box.nextSend().ok())
        val retry = checkNotNull(box.nextSend(manual = true).ok())
        assertEquals(first.operation, retry.operation)
        assertArrayEquals(first.bytes, retry.bytes)
        val old = HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 2, false)
        box.applyReceipt(first, old).ok()
        val h = history()
        val provisional = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(EditResult.Blocked, h.resolve(provisional, choice))
        val current = event("branch-edit", 2, rev = 2, value = mine).copy(origin = profile.deviceId, operation = retry.operation)
        assertEquals("common-prefix", snapshot().checkpoint().tailCursor)
        pull(current).ok()
        pull(cursor = "renew-at-two").ok()
        val cp = snapshot().checkpoint()
        assertEquals(epoch, cp.activeEpoch)
        assertEquals(2L, cp.tailSequence)
        val reopened = history()
        val ack = checkNotNull(reopened.pendingAck().ok())
        assertEquals(2L, ack.sequence)
        reopened.ackSent(ack,ackResponse(2)).ok()
        if (legacyDuplicate) sql("UPDATE history_issues SET closed=0 WHERE fact IS NULL AND intent=${first.order}")
        val issues = reopened.listHistoryIssues().ok().map { checkNotNull(reopened.readIssue(it.id).ok()) }
        assertEquals(if (legacyDuplicate) 2 else 1, issues.size)
        val disputed = if (legacyDuplicate) issues.single { it.key.id == provisional.key.id } else issues.single()
        assertEquals(current, disputed.evidence)
        assertEquals(old, disputed.submission?.receipt)
        assertEquals(retry.operation, disputed.submission?.operation)
        assertEquals(current, disputed.observation.installed)
        assertEquals(EditReason.CONTRADICTION, disputed.observation.reason)
        assertEquals(EditResult.Stale, reopened.resolve(provisional, choice))
        assertNull(store().nextSend(manual = true).ok())
        reopened.resolve(disputed, choice).ok()
        assertTrue(history().listHistoryIssues().ok().isEmpty())
        val retained = checkNotNull(history().readIssue(disputed.key.id).ok())
        assertTrue(retained.key.closed)
        assertEquals(old, retained.submission?.receipt)
        assertEquals(current, retained.evidence)
        val fresh = store().nextSend(manual = true).ok()
        if (choice == HistoryChoice.KEEP_CURRENT) {
            assertNull(fresh)
            assertEquals(current.record.value, store().observe("42", "branch-edit").ok().visible)
        } else {
            val replacement = checkNotNull(fresh)
            val wire = HighlightProtocol.decodePush(replacement.bytes)
            assertNotEquals(retry.operation, wire.operation)
            assertEquals(2L, wire.mutation.baseRevision)
            assertEquals(mine, wire.mutation.value)
        }
    }

    @Test fun keep_current_accepts_positive_ordered_proof_displacing_an_old_conflict_receipt() =
        displacedReceiptOnSharedPrefix(HistoryChoice.KEEP_CURRENT)

    @Test fun use_edited_accepts_positive_ordered_proof_displacing_an_old_conflict_receipt() =
        displacedReceiptOnSharedPrefix(HistoryChoice.USE_EDITED)

    @Test fun same_payload_and_uuid_from_another_origin_cannot_displace_a_known_conflict_receipt() {
        val original = event("origin", 1)
        baseline(original, watermark = 1)
        scan().ok()
        pull().ok()
        val box = store()
        val mine = sample.copy(note = "same bytes")
        box.saveEdit(box.observe("42", "origin").ok(), mine).ok()
        val issued = checkNotNull(box.nextSend().ok())
        box.applyReceipt(issued, HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 2, false)).ok()
        pull(event("origin", 2, rev = 2, value = mine).copy(operation = issued.operation)).ok()
        val h = history()
        val issue = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(EditResult.Blocked, h.resolve(issue, HistoryChoice.USE_EDITED))
        assertNull(store().nextSend(manual = true).ok())
    }

    @Test fun separately_persisted_legacy_receipt_and_fact_keys_close_as_one_disputed_operation() =
        displacedReceiptOnSharedPrefix(HistoryChoice.KEEP_CURRENT, legacyDuplicate = true)

    @Test fun exact_uuid_from_the_sparse_scan_cannot_displace_a_receipt_before_the_ordered_tail() {
        val original = event("sparse-proof", 1)
        baseline(original, watermark = 1)
        val box = store()
        box.saveEdit(box.observe("42", "sparse-proof").ok(), sample.copy(note = "local")).ok()
        val ticket = checkNotNull(box.nextSend().ok())
        val old = HighlightReceipt(HighlightReceiptStatus.CONFLICT, 3, 1, 2, false)
        box.applyReceipt(ticket, old).ok()
        val mutation = HighlightProtocol.decodePush(ticket.bytes).mutation
        val sparse = HighlightConflictEvent(2, 1, profile.deviceId, ticket.operation, "sparse-proof",
            HighlightConflictValue(mutation, null, HighlightConflictReason.REVISION))
        scan(sparse).ok()
        pull().ok()
        val h = history()
        val seen = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        assertEquals(sparse, seen.evidence)
        assertEquals(old, seen.submission?.receipt)
        assertEquals(1L, snapshot().checkpoint().tailSequence)
        assertEquals(EditResult.Blocked, h.resolve(seen, HistoryChoice.KEEP_CURRENT))
        assertEquals(EditResult.Blocked, h.resolve(seen, HistoryChoice.USE_EDITED))
        assertNull(box.nextSend(manual = true).ok())
    }

    @Test fun corrupt_replacement_link_cannot_authorize_decision_bytes() {
        val seed = event("base", 1)
        baseline(seed, watermark = 1)
        scan().ok()
        pull(conflict("base", 2, current = seed.record)).ok()
        val h = history()
        val issue = checkNotNull(h.readIssue(h.listHistoryIssues().ok().single().id).ok())
        h.resolve(issue, HistoryChoice.USE_EDITED).ok()
        sql("UPDATE history_choices SET replacement=NULL")
        assertEquals(EditResult.Storage, store().nextSend())
        assertEquals(0L, snapshot().transaction { db, _ -> db.historyLong("SELECT attempt FROM outbox") })
    }
}

internal fun ackResponse(n: Long) = """{"acknowledged_sequence":$n}""".toByteArray()

internal fun historyWire(events: List<HighlightEvent>, done: Boolean, cursor: String, listing: Boolean): ByteArray {
    val items = events.joinToString(",") { e ->
        val bytes = HighlightProtocol.encodeStoredEvent(e)
        if (!listing) bytes.decodeToString() else {
            val wire = HighlightJson.decode(bytes, HighlightProtocol.MAX_PUSH_BYTES) as Map<*, *>
            val fields = wire.filterKeys { it in setOf("sequence","origin","operation","domain","entity_id","generation") } +
                (wire["value"] as Map<*, *>)
            HighlightJson.encode(fields, HighlightProtocol.MAX_PUSH_BYTES).decodeToString()
        }
    }
    return """{"items":[$items],"done":$done,"cursor":"$cursor"}""".toByteArray()
}
