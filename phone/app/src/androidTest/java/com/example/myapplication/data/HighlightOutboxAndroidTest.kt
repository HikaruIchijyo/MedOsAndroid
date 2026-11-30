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

class HighlightOutboxAndroidTest {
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
            if (events.isEmpty()) emptyMap() else mapOf(HIGHLIGHT_DOMAIN to 1L), watermark, true, "tail-$watermark"))
    }
    private fun <T> EditResult<T>.ok() = (this as EditResult.Ok).value
    private fun sql(statement: String) = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(statement) }

    @Before fun pair() { credentials().save(profile) }
    @After fun cleanup() {
        prefs.forEach(app::deleteSharedPreferences)
        root.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }


    private val legacySchema = linkedMapOf(
            "replica_meta" to """CREATE TABLE replica_meta (
                id INTEGER PRIMARY KEY CHECK(id=1), namespace TEXT NOT NULL,
                server TEXT NOT NULL, account TEXT NOT NULL, active_epoch TEXT REFERENCES epochs(epoch))""",
            "epochs" to """CREATE TABLE epochs (
                epoch TEXT PRIMARY KEY NOT NULL, watermark INTEGER, generation INTEGER, last_entity TEXT)""",
            "stream_state" to """CREATE TABLE stream_state (
                id INTEGER PRIMARY KEY CHECK(id=1), origin TEXT NOT NULL, version INTEGER NOT NULL,
                staging_epoch TEXT REFERENCES epochs(epoch), snapshot_cursor TEXT, tail_cursor TEXT, tail_sequence INTEGER)""",
            "records" to """CREATE TABLE records (
                epoch TEXT NOT NULL REFERENCES epochs(epoch) ON DELETE CASCADE, entity TEXT NOT NULL,
                generation INTEGER NOT NULL, revision INTEGER NOT NULL, sequence INTEGER NOT NULL,
                deleted INTEGER NOT NULL CHECK(deleted IN (0,1)), document_id TEXT, value BLOB,
                origin TEXT NOT NULL, operation TEXT NOT NULL,
                PRIMARY KEY(epoch,entity), UNIQUE(epoch,sequence), UNIQUE(epoch,origin,operation),
                CHECK((deleted=1 AND value IS NULL AND document_id IS NULL) OR
                      (deleted=0 AND value IS NOT NULL AND document_id IS NOT NULL)))""",
            "records_article" to "CREATE INDEX records_article ON records(epoch,document_id,entity)",
        )
    private fun legacy() {
        database.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
            legacySchema.values.forEach(db::execSQL)
            db.execSQL("INSERT INTO replica_meta VALUES(1,?,?,?,NULL)", arrayOf(profile.namespace, profile.serverId, profile.accountId))
            db.execSQL("INSERT INTO stream_state VALUES(1,?,0,NULL,NULL,NULL,NULL)", arrayOf(profile.deviceId))
            db.version = 1
        }
    }
    private fun version() = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }

    @Test fun exact_v1_probe_and_transactional_upgrade() {
        legacy()
        credentials().checkPairing(profile.namespace, true)
        assertEquals(1, version())
        val (active, staging) = legacyEpochs()
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
        assertEquals(1, version())
        val cp = snapshot().checkpoint()
        assertEquals(3, version())
        assertEquals(HighlightCheckpoint(profile.deviceId, 11, active, staging, "more", null, null), cp)
        val installed = snapshot().listArticle("42").single()
        assertEquals(sample.copy(note = active), installed.record.value)
        assertEquals(UUID.nameUUIDFromBytes(active.toByteArray()).toString(), installed.operation)
        snapshot().applySnapshotPage(cp, HighlightSnapshotPage(emptyList(), mapOf(HIGHLIGHT_DOMAIN to 1L), 7, true, "tail"))
        val check = snapshot().checkpoint()
        assertEquals(check, snapshot().checkpoint())
        assertEquals(sample.copy(note = staging), snapshot().listArticle("42").single().record.value)
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
    }

    private fun legacyEpochs(): Pair<String, String> {
        val active = UUID.randomUUID().toString()
        val staging = UUID.randomUUID().toString()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            for (epoch in listOf(active, staging)) {
                it.execSQL("INSERT INTO epochs VALUES(?,7,1,'historical')", arrayOf(epoch))
                it.execSQL("INSERT INTO records VALUES(?,'historical',1,3,7,1,NULL,NULL,'laptop',?)", arrayOf(epoch, UUID.randomUUID().toString()))
                it.execSQL("INSERT INTO records VALUES(?,'a',1,2,3,0,'42',?,'laptop',?)", arrayOf(epoch,
                    HighlightProtocol.encodeStoredValue(sample.copy(note = epoch)), UUID.nameUUIDFromBytes(epoch.toByteArray()).toString()))
            }
            it.execSQL("UPDATE replica_meta SET active_epoch=?", arrayOf(active))
            it.execSQL("UPDATE stream_state SET version=11, staging_epoch=?,snapshot_cursor='more'", arrayOf(staging))
        }
        return active to staging
    }

    @Test fun v1_origin_round_trip_quarantines_both_continuations_before_new_work() {
        legacy()
        val (active, _) = legacyEpochs()
        sql("UPDATE stream_state SET tail_cursor='old-tail',tail_sequence=7")
        credentials().save(profile.copy(deviceId = "9".repeat(32)))
        credentials().save(profile)
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
        assertEquals(1, version())
        val cp = snapshot().checkpoint()
        assertEquals(HighlightCheckpoint(profile.deviceId, 12, active, null, null, null, null), cp)
        assertEquals(cp, snapshot().checkpoint())
        assertEquals(sample.copy(note = active), snapshot().listArticle("42").single().record.value)
        assertEquals(1L, count("SELECT count(*) FROM records WHERE deleted=1 AND entity='historical' AND epoch IN (SELECT epoch FROM epoch_view WHERE retired=0)"))
        assertEquals(1L, count("SELECT count(*) FROM epoch_view WHERE retired=0"))
        val box = store()
        box.saveEdit(box.observeNew("42").ok(), sample).ok()
        assertNull(box.nextSend().ok())
    }

    @Test fun v1_failed_replacement_preserves_the_original_checkpoint() {
        legacy()
        val (active, staging) = legacyEpochs()
        failReplacement()
        assertEquals(1, version())
        assertEquals(HighlightCheckpoint(profile.deviceId, 11, active, staging, "more", null, null), snapshot().checkpoint())
    }

    @Test fun restored_v1_without_secure_history_cannot_adopt_old_cursors_on_same_device_id() {
        legacy()
        val (active, _) = legacyEpochs()
        check(base.getSharedPreferences("medos_companion_secure", 0).edit().clear().commit())
        credentials().save(profile)
        val cp = snapshot().checkpoint()
        assertEquals(HighlightCheckpoint(profile.deviceId, 12, active, null, null, null, null), cp)
        assertEquals(sample.copy(note = active), snapshot().listArticle("42").single().record.value)
    }

    @Test fun continuously_authenticated_pre_marker_v1_credentials_can_resume_after_upgrade() {
        legacy()
        val (active, staging) = legacyEpochs()
        val prefs = base.getSharedPreferences("medos_companion_secure", 0)
        check(prefs.edit().remove("highlight_v1_origin_${profile.namespace}").remove("highlight_origin_${profile.namespace}").commit())
        assertEquals(HighlightCheckpoint(profile.deviceId, 11, active, staging, "more", null, null), snapshot().checkpoint())
    }

    @Test fun v1_with_only_prior_format_current_marker_has_no_proven_initial_tenure() {
        legacy()
        val (active, _) = legacyEpochs()
        val prefs = base.getSharedPreferences("medos_companion_secure", 0)
        check(prefs.edit().remove("highlight_v1_origin_${profile.namespace}").commit())
        credentials().save(profile)
        assertEquals(HighlightCheckpoint(profile.deviceId, 12, active, null, null, null, null), snapshot().checkpoint())
    }

    @Test fun authenticated_same_origin_repair_can_preserve_v1_before_legacy_locator_upgrade() {
        legacy()
        val (active, staging) = legacyEpochs()
        val prefs = base.getSharedPreferences("medos_companion_secure", 0)
        check(prefs.edit().remove("namespace").remove("highlight_v1_origin_${profile.namespace}")
            .remove("highlight_origin_${profile.namespace}").commit())
        credentials().save(profile)
        assertEquals(HighlightCheckpoint(profile.deviceId, 11, active, staging, "more", null, null), snapshot().checkpoint())
    }

    @Test fun completed_empty_v1_baseline_allows_both_claim_checks_before_migration() {
        legacy()
        val epoch = UUID.randomUUID().toString()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("INSERT INTO epochs VALUES(?,0,NULL,NULL)", arrayOf(epoch))
            it.execSQL("UPDATE replica_meta SET active_epoch=?", arrayOf(epoch))
            it.execSQL("UPDATE stream_state SET tail_cursor='empty',tail_sequence=0")
        }
        credentials().checkPairing(profile.namespace, true)
        credentials().save(profile, true)
        assertEquals(1, version())
        assertEquals(HighlightCheckpoint(profile.deviceId, 0, epoch, null, null, "empty", 0), snapshot().checkpoint())
    }

    @Test fun chained_receipts_leave_head_visible_and_stream_unchanged() {
        baseline()
        val cp = snapshot().checkpoint()
        val s = store()
        val first = s.observeNew("42").ok()
        s.saveEdit(first, sample).ok()
        assertEquals(EditResult.Stale, s.saveEdit(first, sample))
        val t = s.nextSend().ok()!!
        val original = t.bytes
        t.bytes.fill(0)
        val entity = first.entity
        val b = sample.copy(note = "B")
        val c = sample.copy(note = "C")
        s.saveEdit(s.observe("42", entity).ok(), b).ok()
        s.saveEdit(s.observe("42", entity).ok(), c).ok()
        assertNull(s.nextSend(t.order).ok())
        val replay = store().nextSend().ok()!!
        assertArrayEquals(original, replay.bytes)
        assertEquals(2L, replay.attempt)
        val applied = HighlightReceipt(HighlightReceiptStatus.APPLIED, 1, 1, 1, true)
        s.applyReceipt(t, applied).ok()
        s.applyReceipt(replay, applied.copy(duplicate = false)).ok()
        assertEquals(c, s.listEffective("42").ok().single().visible)
        val second = s.nextSend().ok()!!
        val push = HighlightProtocol.decodePush(second.bytes)
        assertNotEquals(t.operation, push.operation)
        assertEquals(1L, push.mutation.baseRevision)
        assertEquals(b, push.mutation.value)
        s.applyReceipt(second, applied.copy(sequence = 2, revision = 2)).ok()
        val third = store().nextSend().ok()!!
        assertEquals(2L, HighlightProtocol.decodePush(third.bytes).mutation.baseRevision)
        assertEquals(cp, snapshot().checkpoint())
        assertTrue(snapshot().listArticle("42").isEmpty())
    }

    @Test fun unbased_edits_and_missing_admission_never_dispatch() {
        val s = store()
        assertEquals(EditResult.Denied, store(false).saveEdit(s.observeNew("42").ok(), sample))
        s.saveEdit(s.observeNew("42").ok(), sample).ok()
        assertEquals(sample, store(false).listEffective("42").ok().single().visible)
        assertEquals(EditResult.Denied, store(false).nextSend())
        assertNull(s.nextSend().ok())
        baseline()
        assertNull(store().nextSend().ok())
        assertTrue(store().listIssues().ok().isNotEmpty())
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
    }

    private fun count(sql: String): Long = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery(sql, null).use { check(it.moveToFirst()); it.getLong(0) }
    }
    private fun first(s: HighlightOutbox): SendTicket {
        s.saveEdit(s.observeNew("42").ok(), sample).ok()
        return s.nextSend().ok()!!
    }
    private fun applied(sequence: Long = 1, revision: Long = 1) =
        HighlightReceipt(HighlightReceiptStatus.APPLIED, sequence, 1, revision, false)

    @Test fun migration_rolls_back_after_ddl_and_refuses_wrong_v1_source() {
        legacy()
        // A real failure in the caller's transaction must undo all migration DDL and the version field.
        sql("CREATE TRIGGER fail BEFORE INSERT ON epochs BEGIN SELECT RAISE(ABORT,'fixture'); END")
        val cp = HighlightCheckpoint(profile.deviceId, 0, null, null, null, null, null)
        assertThrows(IllegalStateException::class.java) { snapshot().startSnapshot(cp, "start") }
        assertEquals(1, version())
        assertEquals(0L, count("SELECT count(*) FROM sqlite_master WHERE name='intents'"))
        sql("DROP TRIGGER fail")
        assertEquals(cp, snapshot().checkpoint())
        assertEquals(3, version())
        sql("PRAGMA user_version=4")
        assertThrows(IllegalStateException::class.java) { snapshot().checkpoint() }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
        assertEquals(4, version())
    }

    @Test fun save_dispatch_and_receipt_faults_publish_all_or_none() {
        baseline()
        val s = store()
        val o = s.observeNew("42").ok()
        for (boundary in listOf("INSERT ON intents", "INSERT ON outbox", "UPDATE OF state ON intents")) {
            sql("CREATE TRIGGER fail BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertEquals(EditResult.Storage, s.saveEdit(o, sample))
            sql("DROP TRIGGER fail")
            assertTrue(store().listEffective("42").ok().isEmpty())
        }
        s.saveEdit(o, sample).ok()
        for (boundary in listOf("UPDATE OF attempt ON outbox", "INSERT ON dispatches", "UPDATE OF state ON intents")) {
            sql("CREATE TRIGGER fail BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertEquals(EditResult.Storage, store().nextSend())
            sql("DROP TRIGGER fail")
            assertEquals(0L, count("SELECT attempt FROM outbox"))
        }
        val a = s.nextSend().ok()!!
        val nextValue = sample.copy(note = "B")
        s.saveEdit(s.observe("42", o.entity).ok(), nextValue).ok()
        for (boundary in listOf("INSERT ON receipts", "UPDATE OF runnable ON outbox",
            "UPDATE OF state ON intents WHEN NEW.state='ACCEPTED'", "INSERT ON outbox",
            "UPDATE OF state ON intents WHEN NEW.state='PREPARED'")) {
            sql("CREATE TRIGGER fail BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertEquals(EditResult.Storage, s.applyReceipt(a, applied()))
            sql("DROP TRIGGER fail")
            assertEquals(0L, count("SELECT count(*) FROM receipts"))
            assertEquals(1L, count("SELECT count(*) FROM outbox"))
            assertEquals(nextValue, store().listEffective("42").ok().single().visible)
        }
        s.applyReceipt(a, applied()).ok()
        assertEquals(2L, count("SELECT count(*) FROM outbox"))
        assertEquals(1L, count("SELECT count(*) FROM receipts"))
    }

    @Test fun conflict_and_contradiction_retain_first_evidence_and_block_only_the_entity() {
        baseline()
        val s = store()
        val a = first(s)
        val id = HighlightProtocol.decodePush(a.bytes).mutation.entityId
        s.saveEdit(s.observe("42", id).ok(), null).ok()
        s.saveEdit(s.observeNew("42").ok(), sample.copy(note = "other")).ok()
        val conflict = HighlightReceipt(HighlightReceiptStatus.CONFLICT, 9, 2, 0, true)
        s.applyReceipt(a, conflict).ok()
        s.applyReceipt(a, conflict.copy(duplicate = false)).ok()
        assertNull(s.observe("42", id).ok().visible)
        assertEquals(listOf(EditReason.CONFLICT, EditReason.CONFLICT), s.listIssues().ok().map { it.reason })
        assertEquals(conflict, s.listIssues().ok().first().receipt)
        s.applyReceipt(a, applied()).ok()
        assertEquals(1L, count("SELECT count(*) FROM contradictions"))
        assertEquals(conflict, s.listIssues().ok().first().receipt)
        assertEquals(EditReason.CONTRADICTION, s.observe("42", id).ok().reason)
        assertNotEquals(id, HighlightProtocol.decodePush(s.nextSend().ok()!!.bytes).mutation.entityId)
        assertTrue(CompanionStore.hasOwnedState(base, profile.namespace))
    }

    @Test fun same_origin_repair_and_origin_rotation_preserve_evidence_without_reviving_old_work() {
        baseline()
        val s = store()
        val a = first(s)
        val id = HighlightProtocol.decodePush(a.bytes).mutation.entityId
        s.saveEdit(s.observe("42", id).ok(), sample.copy(note = "B")).ok()
        credentials().save(profile)
        assertEquals(EditResult.Stale, s.applyReceipt(a, applied()))
        val otherSession = store()
        assertEquals(EditResult.Stale, otherSession.recordFailure(a, EditReason.PERMISSION))
        val retry = otherSession.nextSend().ok()!!
        assertArrayEquals(a.bytes, retry.bytes)
        val prepared = otherSession.observeNew("42").ok()
        otherSession.saveEdit(prepared, sample).ok()
        credentials().save(profile.copy(deviceId = "9".repeat(32)))
        assertEquals(EditResult.Stale, otherSession.nextSend())
        assertNull(store().nextSend().ok())
        baseline()
        assertNull(store().nextSend().ok())
        credentials().save(profile)
        baseline()
        assertNull(store().nextSend().ok())
        assertEquals(EditReason.OLD_ORIGIN, store().observe("42", id).ok().reason)
        assertEquals(1L, count("SELECT count(*) FROM outbox WHERE attempt=0 AND runnable=0"))
        assertEquals(1L, count("SELECT count(*) FROM outbox WHERE attempt=2 AND runnable=0"))
        credentials().save(profile.copy(accountId = "7".repeat(64)))
        assertTrue(store().listEffective("42").ok().isEmpty())
    }

    @Test fun malformed_bytes_do_not_escape_and_stale_attempt_failures_do_not_gate() {
        baseline()
        val s = store()
        val a = first(s)
        val b = s.nextSend().ok()!!
        assertEquals(EditResult.Stale, s.recordFailure(a, EditReason.TLS))
        s.recordFailure(b, EditReason.NETWORK).ok()
        val retry = store().nextSend().ok()!!
        assertArrayEquals(a.bytes, retry.bytes)
        s.applyReceipt(a, applied()).ok()
        assertEquals(EditResult.Stale, s.recordFailure(retry, EditReason.PERMISSION))
        val second = first(s)
        sql("UPDATE outbox SET bytes=x'0001' WHERE intent=${second.order}")
        assertEquals(EditResult.Storage, store().nextSend())
        assertEquals(EditResult.Storage, store().listEffective("42"))
        assertEquals(EditResult.Storage, s.applyReceipt(second, applied()))
    }

    @Test fun historical_delete_keeps_article_and_prevents_revival_or_cross_article_edit() {
        val old = HighlightRecordEvent(HighlightRecord("Old id:42", 1, 1, 5, false, sample), "desktop", UUID.randomUUID().toString())
        baseline(old, watermark = 5)
        val s = store()
        val edit = s.observe("42", old.record.entityId).ok()
        assertEquals(EditResult.Invalid, s.saveEdit(edit, sample.copy(documentId = "7")))
        assertEquals(EditResult.Invalid, s.saveEdit(s.observe("42", "missing").ok(), null))
        s.saveEdit(edit, null).ok()
        val pending = s.listEffective("42").ok().single()
        assertNull(pending.visible)
        assertEquals(old, pending.installed)
        val del = s.nextSend().ok()!!
        val push = HighlightProtocol.decodePush(del.bytes)
        assertEquals(old.record.entityId, push.mutation.entityId)
        assertTrue(push.mutation.deleted)
        s.applyReceipt(del, applied(6, 2)).ok()
        val settled = s.listEffective("42").ok().single()
        assertTrue(settled.accepted!!.record.deleted)
        assertEquals(EditResult.Invalid, s.saveEdit(settled, sample))
        assertEquals(old, snapshot().listArticle("42").single())
    }

    @Test fun a_late_receipt_on_a_lower_snapshot_cannot_replace_newer_remote_data_or_freeze_successor() {
        baseline(watermark = 30)
        val s = store()
        val a = first(s)
        val id = HighlightProtocol.decodePush(a.bytes).mutation.entityId
        s.saveEdit(s.observe("42", id).ok(), sample.copy(note = "B")).ok()
        val restored = HighlightRecordEvent(HighlightRecord(id, 1, 2, 4, false, sample.copy(note = "restored")),
            "desktop", UUID.randomUUID().toString())
        baseline(restored, watermark = 4)
        val cp = snapshot().checkpoint()
        s.applyReceipt(a, applied(31)).ok()
        val head = s.observe("42", id).ok()
        assertEquals(sample.copy(note = "B"), head.visible)
        assertEquals(restored, head.installed)
        assertNull(head.accepted)
        assertEquals(applied(31), s.listIssues().ok().first().receipt)
        assertNull(s.nextSend().ok())
        assertEquals(cp, snapshot().checkpoint())
    }


    @Test fun exchange_gates_survive_reopen_and_only_verified_repair_clears_an_auth_pause() {
        baseline()
        val s = store()
        val a = first(s)
        s.recordFailure(a, EditReason.AUTHORIZATION).ok()
        assertNull(store().nextSend().ok())
        credentials().save(profile)
        assertEquals(EditResult.Denied, store(false).nextSend())
        val repaired = store()
        val retry = repaired.nextSend().ok()!!
        assertArrayEquals(a.bytes, retry.bytes)
        assertEquals(EditResult.Stale, repaired.recordFailure(a, EditReason.AUTHORIZATION))
        repaired.recordFailure(retry, EditReason.RESNAPSHOT).ok()
        baseline()
        assertNull(store().nextSend().ok())
        val other = store().observeNew("42").ok()
        store().saveEdit(other, sample).ok()
        assertNull(store().nextSend().ok())
    }

    @Test fun terminal_exchange_and_entity_failures_have_their_own_scopes() {
        for (cause in listOf(EditReason.PERMISSION, EditReason.UNAVAILABLE, EditReason.TLS, EditReason.UNSUPPORTED_DOMAIN,
            EditReason.OPERATION_REUSED, EditReason.CORRECTION, EditReason.UNKNOWN_REPLY)) {
            // A unique synthetic immutable account for each independent terminal scenario.
            val account = UUID.randomUUID().toString().replace("-", "").repeat(2)
            credentials().save(profile.copy(accountId = account))
            baseline()
            val s = store()
            val a = first(s)
            s.saveEdit(s.observeNew("42").ok(), sample).ok()
            s.recordFailure(a, cause).ok()
            assertEquals(cause, store().listIssues().ok().single().reason)
            val other = store().nextSend().ok()
            if (cause.stream) assertNull(other) else assertNotEquals(a.operation, other?.operation)
        }
    }

    @Test fun valid_but_changed_cas_bytes_and_columns_are_not_a_retry_of_the_observed_base() {
        baseline()
        val s = store()
        val ticket = first(s)
        val push = HighlightProtocol.decodePush(ticket.bytes)
        val wrong = push.copy(mutation = push.mutation.copy(baseRevision = 9))
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            val bytes = HighlightProtocol.encodePush(wrong)
            it.execSQL("UPDATE outbox SET bytes=?,base=9,digest=? WHERE intent=?", arrayOf(bytes,
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes), ticket.order))
        }
        assertEquals(EditResult.Storage, store().nextSend())
        assertEquals(EditResult.Storage, store().listEffective("42"))
    }

    @Test fun changed_digest_cannot_release_intact_bytes() {
        baseline()
        val s = store()
        val t = first(s)
        sql("UPDATE outbox SET digest=zeroblob(32) WHERE intent=${t.order}")
        assertEquals(EditResult.Storage, s.nextSend())
        assertEquals(EditResult.Storage, s.listEffective("42"))
    }

    @Test fun frozen_successor_requires_the_actual_predecessor_receipt_revision() {
        baseline()
        val s = store()
        val t = first(s)
        val entity = HighlightProtocol.decodePush(t.bytes).mutation.entityId
        s.saveEdit(s.observe("42", entity).ok(), sample.copy(note = "B")).ok()
        s.applyReceipt(t, applied()).ok()
        val b = s.nextSend().ok()!!
        val push = HighlightProtocol.decodePush(b.bytes)
        val bytes = HighlightProtocol.encodePush(push.copy(mutation = push.mutation.copy(baseRevision = 9)))
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE outbox SET bytes=?,base=9,digest=? WHERE intent=?", arrayOf(bytes,
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes), b.order))
        }
        assertEquals(EditResult.Storage, s.nextSend())
        assertEquals(EditResult.Storage, s.listEffective("42"))
    }

    @Test fun installed_attributed_predecessor_supports_settled_successor_and_next_editor() {
        val old = HighlightRecordEvent(HighlightRecord("legacy", 1, 1, 1, false, sample.copy(note = "O")),
            "desktop", UUID.randomUUID().toString())
        baseline(old, watermark = 1)
        val s = store()
        s.saveEdit(s.observe("42", "legacy").ok(), sample).ok()
        val a = s.nextSend().ok()!!
        val bValue = sample.copy(note = "B")
        s.saveEdit(s.observe("42", "legacy").ok(), bValue).ok()
        s.applyReceipt(a, applied(2, 2)).ok()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.beginTransaction()
            try {
                it.execSQL("UPDATE records SET revision=2,sequence=2,value=?,origin=?,operation=?", arrayOf(
                    HighlightProtocol.encodeStoredValue(sample), profile.deviceId, a.operation))
                it.execSQL("UPDATE epochs SET watermark=2")
                it.execSQL("UPDATE stream_state SET version=version+1,tail_cursor='tail-2',tail_sequence=2")
                it.setTransactionSuccessful()
            } finally { it.endTransaction() }
        }
        val cp = snapshot().checkpoint()
        val b = s.nextSend().ok()!!
        assertEquals(2L, HighlightProtocol.decodePush(b.bytes).mutation.baseRevision)
        s.applyReceipt(b, applied(3, 3)).ok()
        val reopened = store()
        val view = reopened.listEffective("42").ok().single()
        assertEquals(EditState.ACCEPTED, view.state)
        assertEquals(a.operation, view.installed?.operation)
        assertEquals(sample, view.installed?.record?.value)
        assertEquals(b.operation, view.accepted?.operation)
        assertEquals(bValue, view.visible)
        assertEquals(cp, snapshot().checkpoint())
        val editor = reopened.observe("42", "legacy").ok()
        assertEquals(bValue, editor.visible)
        reopened.saveEdit(editor, sample.copy(note = "C")).ok()
        val c = reopened.nextSend().ok()!!
        assertEquals(3L, HighlightProtocol.decodePush(c.bytes).mutation.baseRevision)
        reopened.applyReceipt(c, applied(4, 4)).ok()
        assertEquals("C", store().observe("42", "legacy").ok().visible?.note)
        // A different operation at the same position/value cannot prove A.
        sql("UPDATE records SET operation='${UUID.randomUUID()}'")
        val unrelated = store().observe("42", "legacy").ok()
        assertNull(unrelated.accepted)
        assertEquals(unrelated.installed?.record?.value, unrelated.visible)
        sql("UPDATE epochs SET watermark=5")
        sql("UPDATE stream_state SET version=version+1,tail_cursor='tail-5',tail_sequence=5")
        sql("UPDATE records SET revision=5,sequence=5")
        assertNull(store().observe("42", "legacy").ok().accepted)
    }

    @Test fun bounded_scan_reaches_the_ready_entity_after_sixteen_failed_rechecks() {
        val ids = (1..17).map { "item-%02d".format(java.util.Locale.ROOT, it) }
        val rows = ids.mapIndexed { i, entity -> HighlightRecordEvent(
            HighlightRecord(entity, 1, 1, (i+1).toLong(), false, sample), "desktop", UUID.randomUUID().toString()) }
        baseline(*rows.toTypedArray(), watermark = 17)
        val s = store()
        ids.forEach { s.saveEdit(s.observe("42", it).ok(), sample.copy(note = "new")).ok() }
        sql("UPDATE epochs SET watermark=34")
        sql("UPDATE stream_state SET version=version+1,tail_cursor='advanced',tail_sequence=34")
        sql("UPDATE records SET revision=2,sequence=sequence+17 WHERE entity!='item-17'")
        val continuation = s.nextSend() as EditResult.ContinueSendScan
        assertEquals(16L, continuation.after)
        val ticket = checkNotNull(s.nextSend(continuation.after).ok())
        assertEquals("item-17", HighlightProtocol.decodePush(ticket.bytes).mutation.entityId)
        assertNull(s.nextSend(ticket.order).ok())
        assertEquals(16L, count("SELECT count(*) FROM intents WHERE state='REVIEW' AND reason='HISTORY'"))
        assertEquals(0L, count("SELECT count(*) FROM outbox WHERE runnable=0 AND attempt!=0"))
    }

    @Test fun two_editors_from_one_observation_cannot_rebase_or_hide_aba() {
        baseline()
        val s = store()
        val initial = s.observeNew("42").ok()
        s.saveEdit(initial, sample).ok()
        val before = s.observe("42", initial.entity).ok()
        val ready = java.util.concurrent.CyclicBarrier(2)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map { n -> pool.submit<EditResult<Long>> {
                ready.await(10, java.util.concurrent.TimeUnit.SECONDS)
                s.saveEdit(before, sample.copy(note = "writer-$n"))
            } }.map { it.get(20, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, results.count { it is EditResult.Ok })
            assertEquals(1, results.count { it == EditResult.Stale })
        } finally { pool.shutdownNow() }
        val winner = s.observe("42", initial.entity).ok()
        s.saveEdit(winner, sample).ok()
        assertEquals(sample, s.observe("42", initial.entity).ok().visible)
        assertEquals(EditResult.Stale, s.saveEdit(before, sample.copy(note = "stale")))
        assertEquals(3L, count("SELECT count(*) FROM intents"))
    }

    @Test fun many_independent_entities_are_pageable_and_a_retry_cannot_starve_the_pass() {
        baseline()
        val s = store()
        val large = sample.copy(note = "é".repeat(20000))
        repeat(32) { n -> s.saveEdit(s.observeNew("42").ok(), if (n < 3) large else sample).ok() }
        var after = ""
        val all = mutableSetOf<String>()
        repeat(4) {
            val page = s.listEffective("42", after).ok()
            assertEquals(8, page.size)
            page.forEach { assertTrue(all.add(it.entity)) }
            after = page.last().entity
        }
        assertTrue(s.listEffective("42", after).ok().isEmpty())
        val oldest = s.nextSend().ok()!!
        s.recordFailure(oldest, EditReason.CORRECTION).ok()
        val retry = s.nextSend().ok()!!
        s.recordFailure(retry, EditReason.NETWORK).ok()
        val operations = mutableSetOf(retry.operation)
        var order = retry.order
        repeat(30) {
            val t = s.nextSend(order).ok()!!
            assertTrue(operations.add(t.operation))
            order = t.order
        }
        assertNull(s.nextSend(order).ok())
        assertArrayEquals(retry.bytes, s.nextSend().ok()!!.bytes)
    }


    @Test fun origin_round_trip_without_intermediate_store_open_cannot_revive_possibly_sent_bytes() {
        baseline()
        val old = store()
        val a = first(old)
        credentials().save(profile.copy(deviceId = "9".repeat(32)))
        credentials().save(profile)
        assertEquals(EditResult.Stale, old.applyReceipt(a, applied()))
        val current = store()
        assertNull(current.nextSend().ok())
        assertNull(snapshot().checkpoint().tailCursor)
        assertEquals(EditReason.OLD_ORIGIN, current.listIssues().ok().single().reason)
        assertEquals(1L, count("SELECT attempt FROM outbox"))
    }

    @Test fun failed_credential_publication_rolls_back_the_origin_tenure_with_the_profile() {
        baseline()
        val a = first(store())
        failReplacement()
        assertArrayEquals(a.bytes, store().nextSend().ok()!!.bytes)
    }

    private fun failReplacement() {
        var fail = true
        val failing = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                val prefs = base.getSharedPreferences(name, mode)
                if (name != "medos_companion_secure") return prefs
                return object : android.content.SharedPreferences by prefs {
                    override fun edit(): android.content.SharedPreferences.Editor {
                        val e = prefs.edit()
                        return object : android.content.SharedPreferences.Editor by e {
                            override fun putString(key: String?, value: String?) = apply { e.putString(key, value) }
                            override fun putLong(key: String?, value: Long) = apply { e.putLong(key, value) }
                            override fun commit(): Boolean {
                                val persisted = e.commit()
                                if (!fail) return persisted
                                fail = false
                                return false
                            }
                        }
                    }
                }
            }
        }
        assertThrows(IllegalStateException::class.java) {
            CompanionCredentials(failing, keyAlias = alias).save(profile.copy(deviceId = "9".repeat(32)))
        }
        assertEquals(profile, credentials().load())
    }


    @Test fun released_ticket_requires_its_original_scope_bytes_and_dispatch_evidence() {
        baseline()
        val s = store()
        val a = first(s)
        fun changed(order: Long = a.order, version: Long = a.version, attempt: Long = a.attempt, bytes: ByteArray = a.bytes) =
            SendTicket(a.scope, a.checkpoint, a.operation, version, order, attempt, bytes)
        for (forged in listOf(changed(order = a.order + 1), changed(version = a.version + 1),
            changed(attempt = 2), changed(bytes = byteArrayOf(0)))) {
            assertEquals(EditResult.Invalid, s.applyReceipt(forged, applied()))
        }
        assertEquals(0L, count("SELECT count(*) FROM receipts"))
        credentials().clear()
        assertEquals(EditResult.Stale, s.applyReceipt(a, applied()))
        credentials().save(profile)
        val retry = store().nextSend().ok()!!
        assertArrayEquals(a.bytes, retry.bytes)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        assertEquals(EditResult.Stale, s.recordFailure(a, EditReason.TLS))
        assertThrows(IllegalStateException::class.java) { credentials().capture() }
        assertEquals(0L, count("SELECT count(*) FROM receipts"))
    }

    @Test fun receipt_attribution_rechecks_current_installed_value_even_on_the_same_epoch() {
        val old = HighlightRecordEvent(HighlightRecord("legacy", 1, 1, 1, false, sample),
            "desktop", UUID.randomUUID().toString())
        baseline(old, watermark = 5)
        val s = store()
        val before = s.observe("42", "legacy").ok()
        s.saveEdit(before, sample.copy(note = "phone")).ok()
        val t = s.nextSend().ok()!!
        s.saveEdit(s.observe("42", "legacy").ok(), sample.copy(note = "queued")).ok()
        val op = UUID.randomUUID().toString()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("UPDATE records SET revision=3,sequence=5,operation=?,value=?", arrayOf(op,
                HighlightProtocol.encodeStoredValue(sample.copy(note = "desktop"))))
        }
        assertArrayEquals(t.bytes, store().nextSend().ok()!!.bytes)
        val cp = snapshot().checkpoint()
        s.applyReceipt(t, applied(2, 2)).ok()
        assertEquals(cp, snapshot().checkpoint())
        val now = s.observe("42", "legacy").ok()
        assertEquals("queued", now.visible!!.note)
        assertEquals(op, now.installed!!.operation)
        assertEquals("desktop", now.installed.record.value!!.note)
        assertNull(now.accepted)
        assertEquals(EditReason.HISTORY, now.reason)
        assertNull(s.nextSend().ok())
    }

    @Test fun settled_local_tombstone_and_receipts_are_owned_even_with_no_snapshot_records() {
        baseline()
        val s = store()
        val a = first(s)
        s.applyReceipt(a, applied()).ok()
        val id = HighlightProtocol.decodePush(a.bytes).mutation.entityId
        s.saveEdit(s.observe("42", id).ok(), null).ok()
        val del = s.nextSend().ok()!!
        s.applyReceipt(del, applied(2, 2)).ok()
        assertTrue(snapshot().listArticle("42").isEmpty())
        assertNull(s.listEffective("42").ok().single().visible)
        assertTrue(s.listIssues().ok().isEmpty())
        assertEquals(2L, count("SELECT count(*) FROM receipts"))
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
    }

    @Test fun missing_old_secure_tenure_with_existing_evidence_starts_a_conservative_lineage() {
        baseline()
        val a = first(store())
        val prefs = base.getSharedPreferences("medos_companion_secure", 0)
        check(prefs.edit().remove("highlight_origin_${profile.namespace}").commit())
        val s = store()
        assertNull(s.nextSend().ok())
        assertEquals(EditReason.OLD_ORIGIN, s.listIssues().ok().single().reason)
        assertEquals(EditResult.Stale, s.applyReceipt(a, applied()))
        assertEquals(1L, count("SELECT attempt FROM outbox"))
        assertNotNull(prefs.getString("highlight_origin_${profile.namespace}", null))
    }


    @Test fun exhausted_automatic_attempts_allow_independent_dispatch_and_exact_manual_retry() {
        baseline()
        val s = store()
        val first = first(s)
        s.saveEdit(s.observeNew("42").ok(), sample).ok()
        repeat(2) { assertArrayEquals(first.bytes, s.nextSend().ok()!!.bytes) }
        val independent = s.nextSend().ok()!!
        assertNotEquals(first.operation, independent.operation)
        assertEquals(3L, count("SELECT attempt FROM outbox WHERE intent=${first.order}"))
        assertArrayEquals(first.bytes, s.nextSend(manual = true).ok()!!.bytes)
    }

    @Test fun stale_or_conflicting_head_rows_cannot_be_projected_as_absence() {
        baseline()
        val s = store()
        val a = first(s)
        val entity = HighlightProtocol.decodePush(a.bytes).mutation.entityId
        sql("UPDATE intents SET head=0")
        assertEquals(EditResult.Storage, s.nextSend())
        assertEquals(EditResult.Storage, s.observe("42", entity))
        assertEquals(EditResult.Storage, s.listEffective("42"))
    }


    @Test fun second_401_after_verified_repair_still_blocks_the_same_immutable_request() {
        baseline()
        val s = store()
        val a = first(s)
        s.recordFailure(a, EditReason.AUTHORIZATION).ok()
        credentials().save(profile)
        val repaired = store()
        val retry = repaired.nextSend().ok()!!
        repaired.recordFailure(retry, EditReason.AUTHORIZATION).ok()
        assertNull(store().nextSend().ok())
        assertEquals(2L, count("SELECT count(*) FROM exchange_gates"))
    }


    @Test fun malformed_current_reply_pauses_unknown_delivery_but_old_malformed_attempt_cannot_regress() {
        baseline()
        val s = store()
        val a = first(s)
        val retry = s.nextSend().ok()!!
        val bad = HighlightReceipt(HighlightReceiptStatus.CONFLICT, 1, 1, 7, false)
        assertEquals(EditResult.Invalid, s.applyReceipt(a, bad))
        assertTrue(s.listIssues().ok().isEmpty())
        assertEquals(EditResult.Invalid, s.applyReceipt(retry, bad))
        assertEquals(EditReason.UNKNOWN_REPLY, s.listIssues().ok().single().reason)
        assertNull(s.nextSend().ok())
        s.applyReceipt(a, applied()).ok()
        assertEquals(applied(), s.listIssues().ok().single().receipt)
    }


    @Test fun contradictory_v1_snapshot_watermark_and_tail_block_both_claims_without_migration() {
        legacy()
        val epoch = UUID.randomUUID().toString()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("INSERT INTO epochs VALUES(?,8,NULL,NULL)", arrayOf(epoch))
            it.execSQL("UPDATE replica_meta SET active_epoch=?", arrayOf(epoch))
            it.execSQL("UPDATE stream_state SET tail_cursor='installed',tail_sequence=7")
        }
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
        assertThrows(IllegalStateException::class.java) { snapshot().checkpoint() }
        assertEquals(1, version())
        assertEquals(7L, count("SELECT tail_sequence FROM stream_state"))
    }

}
