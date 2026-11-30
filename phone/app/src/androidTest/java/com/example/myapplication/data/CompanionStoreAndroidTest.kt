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

class CompanionStoreAndroidTest {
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
    private fun store() = CompanionStore(requireNotNull(credentials().capture()))

    @Before fun pair() { credentials().save(profile) }
    @After fun cleanup() {
        prefs.forEach(app::deleteSharedPreferences)
        root.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    @Test fun unreadable_existing_replica_blocks_both_claim_checks_and_keeps_evidence() {
        database.parentFile!!.mkdirs()
        val damaged = ByteArray(4096) { 0x55 }
        database.writeBytes(damaged)
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, claimExisting = true) }
        assertArrayEquals(damaged, database.readBytes())
    }

    @Test fun orphan_sidecar_and_uninspectable_empty_checkpoint_block_claims() {
        database.parentFile!!.mkdirs()
        val orphan = File(database.path + "-wal")
        orphan.writeBytes(byteArrayOf(1, 2, 3))
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertFalse(database.exists())
        assertTrue(orphan.delete())
        store().checkpoint()
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DELETE FROM stream_state")
        }
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
    }

    private fun record(id: String, sequence: Long, deleted: Boolean = false, note: String = ""): HighlightRecordEvent {
        val value = if (deleted) null else StudyHighlight("uworld", "42", "article", "x", "", "", 0, 1,
            HighlightColor.BLUE, HighlightStyle.HIGHLIGHT, note)
        return HighlightRecordEvent(HighlightRecord(id, 1, 1, sequence, deleted, value), "desktop",
            UUID.nameUUIDFromBytes("$id-$sequence".toByteArray()).toString())
    }

    private fun page(records: List<HighlightRecordEvent>, cursor: String, done: Boolean, watermark: Long = 3000) =
        HighlightSnapshotPage(records, mapOf(HIGHLIGHT_DOMAIN to 1L), watermark, done, cursor)

    @Test fun empty_probe_does_not_create_file_but_staged_tombstone_is_owned() {
        credentials().checkPairing(profile.namespace, true)
        assertFalse(database.exists())
        val db = store()
        val initial = db.checkpoint()
        assertTrue(database.isFile)
        credentials().checkPairing(profile.namespace, true)
        db.startSnapshot(initial, "start")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("a", 8, deleted = true)), "next", false))
        assertTrue(db.listArticle("42").isEmpty())
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertEquals("next", store().checkpoint().snapshotCursor)
    }

    @Test fun staged_rows_and_pointer_rollback_together_on_a_real_sqlite_failure() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "seed")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("old", 2)), "tail1", true))
        db.startSnapshot(db.checkpoint(), "start")
        val expected = db.checkpoint()
        val items = page(listOf(record("new1", 9), record("new2", 4)), "tail2", true)
        for (boundary in listOf("INSERT ON records WHEN NEW.entity='new2'", "UPDATE ON epochs",
            "UPDATE ON replica_meta", "UPDATE ON stream_state", "UPDATE OF retired ON epoch_view WHEN NEW.retired=1")) {
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("CREATE TRIGGER inject BEFORE $boundary BEGIN SELECT RAISE(ABORT,'fixture'); END")
            }
            assertThrows(IllegalStateException::class.java) { db.applySnapshotPage(expected, items) }
            assertEquals(expected, store().checkpoint())
            assertEquals(listOf("old"), store().listArticle("42").map { it.record.entityId })
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TRIGGER inject") }
        }
        db.applySnapshotPage(expected, items)
        assertEquals(listOf("new1", "new2"), store().listArticle("42").map { it.record.entityId })
        assertEquals("tail2", store().checkpoint().tailCursor)
        assertThrows(IllegalStateException::class.java) { db.applySnapshotPage(expected, items) }
    }

    @Test fun stale_first_operation_leaves_a_recoverable_namespace() {
        assertFalse(database.exists())
        val stale = HighlightCheckpoint(profile.deviceId, 9, null, null, null, null, null)
        assertThrows(IllegalStateException::class.java) { store().startSnapshot(stale, "late") }
        val restarted = store()
        val current = restarted.checkpoint()
        assertNull(current.stagingEpoch)
        restarted.startSnapshot(current, "fresh")
        restarted.applySnapshotPage(restarted.checkpoint(), page(listOf(record("saved", 1)), "tail", true))
        assertEquals(listOf("saved"), store().listArticle("42").map { it.record.entityId })
    }

    private fun detectMissingLastRow(done: Boolean) {
        val store = store()
        store.startSnapshot(store.checkpoint(), "start")
        val checkpoint = store.applySnapshotPage(store.checkpoint(), page(listOf(record("a", 1)), "next", done))
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DELETE FROM records")
        }
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
        assertThrows(IllegalStateException::class.java) { credentials().save(profile, true) }
        assertThrows(IllegalStateException::class.java) { store.checkpoint() }
        if (done) assertThrows(IllegalStateException::class.java) { store.listArticle("42") }
        else assertThrows(IllegalStateException::class.java) {
            store.applySnapshotPage(checkpoint, page(listOf(record("b", 2)), "end", true))
        }
    }

    @Test fun missing_staged_final_record_blocks_claim_and_continuation() = detectMissingLastRow(false)
    @Test fun missing_installed_final_record_blocks_claim_and_display() = detectMissingLastRow(true)

    @Test fun genuinely_empty_installed_epoch_still_permits_a_first_claim() {
        val store = store()
        store.startSnapshot(store.checkpoint(), "empty")
        store.applySnapshotPage(store.checkpoint(), HighlightSnapshotPage(emptyList(), emptyMap(), 0, true, "tail"))
        credentials().checkPairing(profile.namespace, true)
        credentials().save(profile, true)
        assertTrue(CompanionAccounts.ownsLegacy(base, profile.namespace))
    }

    @Test fun pages_compare_epoch_watermark_generation_and_scalar_order_across_reopen() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "first")
        val one = db.checkpoint()
        db.applySnapshotPage(one, page(listOf(record("\uE000", 8)), "second", false))
        val two = store().checkpoint()
        val last = record("😀", 2)
        for (bad in listOf(page(listOf(last), "bad", true, 3001),
            page(listOf(record("A", 7)), "bad", true), page(listOf(record("😀", 8)), "bad", true),
            page(listOf(last.copy(operation = record("\uE000", 8).operation)), "bad", true),
            HighlightSnapshotPage(emptyList(), emptyMap(), 3000, true, "bad"))) {
            assertThrows(IllegalStateException::class.java) { store().applySnapshotPage(two, bad) }
            assertEquals(two, store().checkpoint())
        }
        store().applySnapshotPage(two, page(listOf(last), "tail", true))
        assertEquals(listOf("\uE000", "😀"), store().listArticle("42").map { it.record.entityId })
    }

    @Test fun same_namespace_repair_disconnect_key_loss_and_origin_change_fence_disk_reads_and_commits() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "s")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("kept", 2)), "tail", true))
        val before = db.checkpoint()
        credentials().save(profile)
        assertThrows(IllegalStateException::class.java) { db.startSnapshot(before, "late") }
        val second = store()
        assertEquals(before, second.checkpoint())
        credentials().clear()
        assertThrows(IllegalStateException::class.java) { second.listArticle("42") }
        assertNull(credentials().capture())
        credentials().save(profile.copy(accountId = "f".repeat(64)))
        assertTrue(store().listArticle("42").isEmpty())
        credentials().save(profile.copy(deviceId = "0".repeat(32)))
        val replacement = store()
        assertEquals(listOf("kept"), replacement.listArticle("42").map { it.record.entityId })
        assertNull(replacement.checkpoint().tailCursor)
        assertNull(replacement.checkpoint().snapshotCursor)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        assertThrows(IllegalStateException::class.java) { replacement.listArticle("42") }
    }

    @Test fun wrong_metadata_and_malformed_persisted_value_do_not_leak_a_partial_projection() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "start")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("a", 2), record("b", 1)), "tail", true))
        fun damage(sql: String) = SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql) }
        damage("UPDATE records SET value=X'FF' WHERE entity='b'")
        assertThrows(IllegalStateException::class.java) { db.listArticle("42") }
        damage("UPDATE replica_meta SET server='wrong'")
        assertThrows(IllegalStateException::class.java) { db.checkpoint() }
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
    }

    @Test fun restored_fork_replaces_staging_and_installs_a_lower_watermark_with_a_tombstone() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "old")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("original", 8)), "old-tail", true))
        db.startSnapshot(db.checkpoint(), "abandoned")
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("partial", 9)), "more", false))
        val abandoned = db.checkpoint()
        db.startSnapshot(abandoned, "fork")
        assertEquals(listOf("original"), store().listArticle("42").map { it.record.entityId })
        assertThrows(IllegalStateException::class.java) {
            db.applySnapshotPage(abandoned, page(listOf(record("stale", 10)), "stale-tail", true))
        }
        db.applySnapshotPage(db.checkpoint(), page(listOf(record("original", 1, deleted = true)), "fork-tail", true, 1))
        assertTrue(store().listArticle("42").isEmpty())
        assertEquals(1L, store().checkpoint().tailSequence)
        assertThrows(IllegalStateException::class.java) { credentials().checkPairing(profile.namespace, true) }
    }

    @Test fun capture_upgrades_legacy_locator_and_stale_instance_cannot_capture_or_commit() {
        base.getSharedPreferences("medos_companion_secure", 0).edit().remove("namespace").commit()
        val prior = credentials()
        val session = requireNotNull(prior.capture())
        assertEquals(profile.namespace, base.getSharedPreferences("medos_companion_secure", 0).getString("namespace", null))
        assertFalse(session.toString().contains(profile.credential))
        // A live session cannot repair damaged ownership while committing a delayed callback.
        base.getSharedPreferences("medos_companion_secure", 0).edit().remove("namespace").commit()
        assertThrows(IllegalStateException::class.java) { CompanionStore(session).checkpoint() }
        assertFalse(database.exists())
        assertNotNull(credentials().capture())
        credentials().save(profile)
        assertThrows(IllegalStateException::class.java) { prior.capture() }
        assertThrows(IllegalStateException::class.java) { CompanionStore(session).checkpoint() }
        assertFalse(database.exists())
    }

    @Test fun thousands_of_records_install_once_and_large_payloads_reopen() {
        val db = store()
        db.startSnapshot(db.checkpoint(), "first")
        val largeNote = "é".repeat(20000)
        for (part in 0 until 21) {
            val items = (1..100).map { n ->
                val k = part * 100 + n
                record(k.toString().padStart(4, '0'), (2101 - k).toLong(), deleted = k == 2100,
                    note = if (k <= 3) largeNote else "")
            }
            val snapshot = if (part == 0) {
                val wire = items.map { event ->
                    val row = event.record
                    mapOf("kind" to "record", "domain" to HIGHLIGHT_DOMAIN, "entity_id" to row.entityId,
                        "generation" to row.generation, "revision" to row.revision, "sequence" to row.sequence,
                        "deleted" to row.deleted, "origin" to event.origin, "operation" to event.operation,
                        "value" to row.value?.let { v -> HighlightJson.decode(HighlightProtocol.encodeStoredValue(v),
                            HighlightProtocol.MAX_PUSH_BYTES) })
                }
                val itemsJson = wire.joinToString(",") { HighlightJson.encode(it, HighlightProtocol.MAX_PUSH_BYTES).decodeToString() }
                val encoded = """{"items":[$itemsJson],"generations":{"$HIGHLIGHT_DOMAIN":1},"watermark":3000,"done":false,"cursor":"next-0"}""".toByteArray()
                assertTrue(encoded.size > 64 * 1024)
                HighlightProtocol.decodeSnapshot(encoded)
            } else page(items, "next-$part", part == 20)
            db.applySnapshotPage(db.checkpoint(), snapshot)
            if (part != 20) assertTrue(db.listArticle("42").isEmpty())
        }
        val rows = mutableListOf<HighlightRecordEvent>()
        while (true) {
            val page = store().listArticle("42",rows.lastOrNull()?.record?.entityId ?: "")
            if (page.isEmpty()) break
            assertTrue(page.size <= 8)
            rows.addAll(page)
        }
        assertEquals(2099, rows.size)
        assertEquals(largeNote, rows.first().record.value!!.note)
        assertEquals("next-20", store().checkpoint().tailCursor)
    }
}
