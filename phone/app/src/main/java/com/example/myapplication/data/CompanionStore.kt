package com.example.myapplication.data

import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Resume tokens are opaque. toString must not include them. */
internal data class HighlightCheckpoint(
    val origin: String, val version: Long,
    val activeEpoch: String?, val stagingEpoch: String?, val snapshotCursor: String?,
    val tailCursor: String?, val tailSequence: Long?,
) {
    override fun toString() = "HighlightCheckpoint(version=$version)"
}

internal class PausedHighlightExchange : IllegalStateException("Highlight exchange is paused")
private class StaleCheckpoint : IllegalStateException("The highlight checkpoint changed. Reload the current page.")
internal class ReplicaUnavailable : IllegalStateException("Private highlight storage could not be opened or updated.")

/** The credentials lock is acquired before opening SQLite. No connection escapes its transaction. */
internal class CompanionStore(internal val session: CompanionCredentials.Session) {
    private val profile get() = session.profile

    companion object {
        private const val SCHEMA = 3
        private val namespacePattern = Regex("[0-9a-f]{64}")
        private val devicePattern = Regex("[0-9a-f]{32}")
        private val originPattern = Regex("[A-Za-z0-9._:-]{1,80}")
        private val preserveFile = DatabaseErrorHandler {
            // The platform default deletes corrupt database files and retries the open.
            throw SQLiteDatabaseCorruptException("Private highlight storage is damaged")
        }
        private val schemaV1 = linkedMapOf(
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

        private val schemaV2 = schemaV1 + HighlightEditSchema.ddl
        private val schema = schemaV2 + HighlightHistorySchema.ddl

        private fun path(context: Context, namespace: String): File {
            require(namespacePattern.matches(namespace))
            return CompanionAccounts.raw(context).getDatabasePath("companion_highlights_$namespace.sqlite")
        }

        private fun exists(file: File): Boolean = try {
            check(Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).isRegularFile)
            true
        } catch (_: NoSuchFileException) { false }

        internal fun replicaDefinitelyAbsent(context: Context, namespace: String): Boolean =
            try { !existing(path(context, namespace)) } catch (_: Exception) { false }

        private fun existing(file: File): Boolean {
            if (exists(file)) {
                check(file.length() > 0)
                return true
            }
            check(listOf("-wal", "-shm", "-journal").none { exists(File(file.path + it)) })
            return false
        }

        private fun open(file: File, flags: Int): SQLiteDatabase =
            SQLiteDatabase.openDatabase(file.path, null, flags or SQLiteDatabase.NO_LOCALIZED_COLLATORS, preserveFile)

        private inline fun <T> storage(block: () -> T): T = try { block() }
            catch (e: HistoryMismatch) { throw e }
            catch (e: PausedHighlightExchange) { throw e }
            catch (e: StaleCheckpoint) { throw e }
            catch (_: Exception) { throw ReplicaUnavailable() }

        /** Missing is the only non-inspectable path treated as empty. A damaged replica blocks a claim. */
        internal fun hasOwnedState(context: Context, namespace: String): Boolean = synchronized(CompanionAccounts) {
            storage {
                val file = path(context, namespace)
                if (!existing(file)) return@storage false
                open(file, SQLiteDatabase.OPEN_READONLY).use { db ->
                    verify(db, namespace, null)
                    val cp=readCheckpoint(db)
                    if (db.version==3) HighlightHistorySchema.verify(db,cp)
                    integrity(db)
                    val tables = listOf("records") + (if (db.version >= 2) HighlightEditSchema.ownership else emptyList()) +
                        (if (db.version == 3) HighlightHistorySchema.ownership else emptyList())
                    tables.any { table -> db.rawQuery("SELECT 1 FROM $table LIMIT 1", null).use { it.moveToFirst() } }
                }
            }
        }

        private data class Epoch(val watermark: Long?, val generation: Long?, val lastEntity: String?)

        private fun epoch(db: SQLiteDatabase, id: String): Epoch {
            HighlightIds.operation(id)
            return db.rawQuery("""SELECT watermark,generation,last_entity,
                (SELECT entity FROM records WHERE records.epoch=epochs.epoch ORDER BY entity DESC LIMIT 1)
                FROM epochs WHERE epoch=?""", arrayOf(id)).use {
                check(it.moveToFirst())
                check(it.replicaOptionalText(2) == it.replicaOptionalText(3))
                Epoch(it.replicaOptionalLong(0)?.let { n -> highlightNumber(n) },
                    it.replicaOptionalLong(1)?.let { n -> highlightNumber(n, 1) }, it.replicaOptionalText(2)?.let { key -> HighlightIds.entity(key) })
                    .also { e ->
                        check(e.watermark != null || (e.generation == null && e.lastEntity == null))
                        check(e.lastEntity == null || e.generation != null)
                    }
            }
        }

        private fun readCheckpoint(db: SQLiteDatabase): HighlightCheckpoint =
            db.rawQuery("""SELECT s.origin,s.version,m.active_epoch,s.staging_epoch,s.snapshot_cursor,s.tail_cursor,s.tail_sequence
                FROM stream_state s CROSS JOIN replica_meta m WHERE s.id=1 AND m.id=1""", null).use {
                check(it.moveToFirst())
                val current = HighlightCheckpoint(it.replicaText(0), highlightNumber(it.replicaLong(1)), it.replicaOptionalText(2), it.replicaOptionalText(3),
                    it.replicaOptionalText(4)?.let { c -> highlightText(c, 2048, true) },
                    it.replicaOptionalText(5)?.let { c -> highlightText(c, 2048, true) }, it.replicaOptionalLong(6)?.let { n -> highlightNumber(n) })
                check(devicePattern.matches(current.origin))
                check((current.stagingEpoch == null) == (current.snapshotCursor == null))
                check((current.tailCursor == null) == (current.tailSequence == null))
                check(current.tailCursor == null || current.activeEpoch != null)
                current.activeEpoch?.let { id ->
                    val watermark = checkNotNull(epoch(db, id).watermark)
                    check(current.stagingEpoch != id && (current.tailSequence == null || current.tailSequence >= watermark))
                }
                current.stagingEpoch?.let { id -> epoch(db, id) }
                current
            }

        private fun integrity(db: SQLiteDatabase) {
            db.rawQuery("PRAGMA quick_check(1)", null).use { check(it.moveToFirst() && it.getString(0) == "ok") }
            db.rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
            val retired = if (db.version == 3) "UNION SELECT epoch FROM epoch_view WHERE retired=1" else ""
            db.rawQuery("""SELECT 1 FROM epochs WHERE epoch NOT IN
                (SELECT active_epoch FROM replica_meta WHERE active_epoch IS NOT NULL
                 UNION SELECT staging_epoch FROM stream_state WHERE staging_epoch IS NOT NULL $retired) LIMIT 1""", null).use { check(!it.moveToFirst()) }
        }

        private fun originTenure(db: SQLiteDatabase): String =
            db.rawQuery("SELECT id,tenure FROM origin_binding", null).use {
                check(it.moveToFirst() && it.replicaLong(0) == 1L)
                HighlightIds.operation(it.replicaText(1)).also { _ -> check(!it.moveToNext()) }
            }

        private fun verify(db: SQLiteDatabase, namespace: String, profile: CompanionProfile?): Boolean {
            val expected = when (db.version) {
                1 -> schemaV1
                2 -> schemaV2
                SCHEMA -> schema
                else -> throw ReplicaUnavailable()
            }
            val actual = mutableMapOf<String, String>()
            db.rawQuery("SELECT name,sql FROM sqlite_master WHERE (type IN ('table','index') OR (type='trigger' AND name GLOB 'b3b3_*')) AND sql IS NOT NULL", null).use {
                while (it.moveToNext()) actual[it.getString(0)] = it.getString(1)
            }
            val previousV3 = db.version == SCHEMA && HighlightHistorySchema.guardObjects.keys.none { it in actual }
            val checked = if (previousV3) expected - HighlightHistorySchema.guardObjects.keys else expected
            check(actual.keys - "android_metadata" == checked.keys && checked.all { (name, ddl) -> actual[name] == ddl })
            if (db.version >= 2) originTenure(db)
            db.rawQuery("SELECT id,namespace,server,account FROM replica_meta", null).use {
                check(it.moveToFirst() && it.replicaLong(0) == 1L)
                val server = it.replicaText(2)
                val account = it.replicaText(3)
                check(devicePattern.matches(server) && namespacePattern.matches(account))
                check(it.replicaText(1) == namespace && companionNamespace(server, account) == namespace)
                check(profile == null || (server == profile.serverId && account == profile.accountId))
                check(!it.moveToNext())
            }
            return previousV3
        }
    }

    private fun initialize(db: SQLiteDatabase) {
        schema.values.forEach(db::execSQL)
        HighlightHistorySchema.initialize(db)
        db.execSQL("INSERT INTO origin_binding VALUES(1,?)", arrayOf(session.originTenure))
        db.execSQL("INSERT INTO replica_meta(id,namespace,server,account) VALUES(1,?,?,?)",
            arrayOf(profile.namespace, profile.serverId, profile.accountId))
        db.execSQL("INSERT INTO stream_state(id,origin,version) VALUES(1,?,0)", arrayOf(profile.deviceId))
        db.version = SCHEMA
    }

    /** The canonical name is published only after the empty schema and identity are durable.
     * This private preparation file never contains rows from a caller's transaction.
     */
    private fun publishEmptyReplica(file: File) {
        val parent = checkNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val temporary = File(parent, file.name + ".initializing")
        // A process killed during initialization may have left only this unpublished file
        // and its journal. Never clean or repair the canonical file or its sidecars here.
        for (suffix in listOf("-wal", "-shm", "-journal", "")) {
            val entry = File(temporary.path + suffix)
            if (exists(entry)) Files.delete(entry.toPath())
        }
        val params = SQLiteDatabase.OpenParams.Builder()
            .addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            .setErrorHandler(preserveFile).setJournalMode("DELETE").setSynchronousMode("FULL").build()
        SQLiteDatabase.openDatabase(temporary, params).use { db ->
            db.beginTransaction()
            try {
                initialize(db)
                verify(db, profile.namespace, profile)
                readCheckpoint(db)
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        check(!existing(file))
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        val directory = Os.open(parent.path, OsConstants.O_RDONLY, 0)
        try { Os.fsync(directory) } finally { Os.close(directory) }
    }

    fun outbox(admission: HighlightAdmission? = null) = HighlightOutbox(this, admission)

    fun history(admission: HighlightAdmission? = null) = HighlightHistory(this, admission)

    internal fun <T> transaction(action: (SQLiteDatabase, HighlightCheckpoint) -> T): T =
        session.withCurrentReplica { context -> storage {
            val file = path(context, profile.namespace)
            if (!existing(file)) publishEmptyReplica(file)
            open(file, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.setForeignKeyConstraintsEnabled(true)
                db.beginTransaction()
                try {
                    val needsGuards = verify(db, profile.namespace, profile)
                    var checkpoint = readCheckpoint(db)
                    val importingLegacy = db.version == 1
                    if (importingLegacy) {
                        integrity(db)
                        // Validate imported row types, payloads, lineage and attribution before extending a v1 file.
                        db.rawQuery("""SELECT r.entity,r.generation,r.revision,r.sequence,r.deleted,r.document_id,
                            r.value,r.origin,r.operation,e.generation,e.watermark FROM records r JOIN epochs e ON e.epoch=r.epoch""",
                            null).use { rows -> while (rows.moveToNext()) readInstalled(rows, rows.replicaLong(9), rows.replicaLong(10)) }
                        HighlightEditSchema.ddl.values.forEach(db::execSQL)
                        db.execSQL("INSERT INTO origin_binding VALUES(1,?)", arrayOf(session.originTenure))
                        db.version = 2
                        verify(db, profile.namespace, profile)
                        integrity(db)
                        check(readCheckpoint(db) == checkpoint)
                    }
                    if (db.version == 2) {
                        integrity(db)
                        if (!importingLegacy) {
                            db.rawQuery("""SELECT r.entity,r.generation,r.revision,r.sequence,r.deleted,r.document_id,
                                r.value,r.origin,r.operation,e.generation,e.watermark FROM records r JOIN epochs e ON e.epoch=r.epoch""",
                                null).use { rows -> while (rows.moveToNext()) readInstalled(rows,rows.replicaLong(9),rows.replicaLong(10)) }
                            outbox().validateImport(db)
                        }
                        HighlightHistorySchema.importV2(db)
                        db.version = SCHEMA
                        verify(db,profile.namespace,profile)
                        checkpoint = readCheckpoint(db)
                        HighlightHistorySchema.importGuards(db,checkpoint)
                    }
                    if (needsGuards) {
                        integrity(db)
                        HighlightHistorySchema.guardObjects.values.forEach(db::execSQL)
                        HighlightHistorySchema.importGuards(db,checkpoint)
                        db.rawQuery("SELECT continuation,last_conflict FROM history_state WHERE continuation IS NOT NULL",null).use {
                            if (it.moveToFirst()) HighlightHistorySchema.bindCursor(db,it.replicaText(0),"CONFLICT",it.replicaLong(1).toString())
                        }
                        // Earlier v3 checkpoints cannot prove all token roles or covered receipts. Preserve the branch and rescan.
                        HighlightHistory.invalidateStream(db,checkpoint,EditReason.HISTORY)
                        checkpoint = readCheckpoint(db)
                    }
                    if (checkpoint.origin != profile.deviceId || originTenure(db) != session.originTenure ||
                        (importingLegacy && !session.canResumeLegacy())) {
                        db.execSQL("UPDATE origin_binding SET tenure=? WHERE id=1", arrayOf(session.originTenure))
                        HighlightHistorySchema.invalidate(db, EditReason.OLD_ORIGIN)
                        db.execSQL("""UPDATE stream_state SET origin=?, version=version+1,
                            staging_epoch=NULL, snapshot_cursor=NULL, tail_cursor=NULL, tail_sequence=NULL WHERE id=1""",
                            arrayOf(profile.deviceId))
                        checkpoint.stagingEpoch?.let { discardEpoch(db, it) }
                        checkpoint = readCheckpoint(db)
                    }
                    HighlightHistorySchema.verify(db,checkpoint)
                    val result = action(db, checkpoint)
                    HighlightHistorySchema.verify(db,readCheckpoint(db))
                    db.setTransactionSuccessful()
                    result
                } finally { db.endTransaction() }
            }
        } }

    private fun discardEpoch(db: SQLiteDatabase, epoch: String) {
        // Logical retirement keeps freeze-time provenance and bounds the activation transaction.
        db.execSQL("UPDATE epoch_view SET retired=1 WHERE epoch=?", arrayOf(epoch))
    }

    fun checkpoint(): HighlightCheckpoint = transaction { _, current -> current }

    /** Existing local staging calls can seed a replica. Network callbacks also carry a history revision. */
    private fun guardSnapshot(db: SQLiteDatabase, current: HighlightCheckpoint, expected: HighlightCheckpoint, revision: Long?) {
        if (expected != current || revision != null && revision != db.historyLong("SELECT version FROM history_state")) {
            throw StaleCheckpoint()
        }
        if (revision != null && outbox().activeGate(db, allowResnapshot = true) != null) throw PausedHighlightExchange()
    }

    fun startSnapshot(expected: HighlightCheckpoint, cursor: String, historyVersion: Long? = null): HighlightCheckpoint {
        highlightText(cursor, 2048, true)
        return transaction { db, current ->
            guardSnapshot(db, current, expected, historyVersion)
            HighlightHistorySchema.invalidate(db, EditReason.HISTORY)
            HighlightHistorySchema.bindCursor(db,cursor,"SNAPSHOT","")
            val id = UUID.randomUUID().toString()
            db.execSQL("INSERT INTO epochs(epoch) VALUES(?)", arrayOf(id))
            db.execSQL("INSERT INTO epoch_view VALUES(?,1,0,0)", arrayOf(id))
            db.execSQL("""UPDATE stream_state SET version=version+1, staging_epoch=?, snapshot_cursor=?,
                tail_cursor=NULL, tail_sequence=NULL WHERE id=1""", arrayOf(id, cursor))
            current.stagingEpoch?.let { discardEpoch(db, it) }
            readCheckpoint(db)
        }
    }

    fun applySnapshotPage(expected: HighlightCheckpoint, page: HighlightSnapshotPage, historyVersion: Long? = null): HighlightCheckpoint {
        require(page.items.size<=HighlightProtocol.MAX_PAGE_ITEMS)
        val entries = page.items.toList()
        val generations = page.generations.toMap()
        require(entries.size<=HighlightProtocol.MAX_PAGE_ITEMS && (page.done || entries.isNotEmpty()))
        require(generations.keys.all { it==HIGHLIGHT_DOMAIN })
        generations.values.forEach { highlightNumber(it,1) }
        highlightNumber(page.watermark)
        highlightText(page.cursor,2048,true)
        var bytes = HighlightJson.encode(mapOf("generations" to generations,"watermark" to page.watermark,
            "cursor" to page.cursor,"done" to page.done),HighlightProtocol.MAX_PAGE_BYTES).size + 11 + maxOf(entries.size-1,0)
        for (e in entries) {
            bytes += HighlightProtocol.encodeStoredEvent(e).size
            require(bytes<=HighlightProtocol.MAX_PAGE_BYTES)
        }
        return transaction { db, current ->
            guardSnapshot(db, current, expected, historyVersion)
            if (current.stagingEpoch == null) throw StaleCheckpoint()
            if (historyVersion != null && page.cursor == current.snapshotCursor) throw HistoryMismatch()
            val id = current.stagingEpoch
            val staged = epoch(db, id)
            val generation = generations[HIGHLIGHT_DOMAIN]
            check(staged.watermark == null || (staged.watermark == page.watermark && staged.generation == generation))
            var previous = staged.lastEntity
            for (event in entries) {
                val row = event.record
                check(row.generation == generation && row.sequence <= page.watermark)
                previous?.let { check(HighlightProtocol.scalarOrder(it, row.entityId) < 0) }
                insertRecord(db, id, event)
                db.execSQL("INSERT INTO record_heads VALUES(?,?,?,?,NULL)",arrayOf(id,row.generation,row.entityId,row.value?.documentId))
                previous = row.entityId
            }
            if (page.done) HighlightHistorySchema.bindCursor(db,page.cursor,"TAIL",page.watermark.toString())
            else HighlightHistorySchema.bindCursor(db,page.cursor,"SNAPSHOT",previous.orEmpty())
            db.execSQL("UPDATE epochs SET watermark=?,generation=?,last_entity=? WHERE epoch=?",
                arrayOf<Any?>(page.watermark, generation, previous, id))
            if (page.done) {
                db.execSQL("UPDATE epoch_view SET generation=?,sequence=? WHERE epoch=?",arrayOf(generation ?: 1L,page.watermark,id))
                HighlightHistorySchema.invalidate(db, EditReason.HISTORY)
                db.execSQL("DELETE FROM exchange_gates WHERE origin=? AND tenure=? AND reason='RESNAPSHOT'",arrayOf(profile.deviceId,session.originTenure))
                db.execSQL("UPDATE replica_meta SET active_epoch=? WHERE id=1", arrayOf(id))
                db.execSQL("""UPDATE stream_state SET version=version+1, staging_epoch=NULL, snapshot_cursor=NULL,
                    tail_cursor=?, tail_sequence=? WHERE id=1""", arrayOf<Any>(page.cursor, page.watermark))
                current.activeEpoch?.let { discardEpoch(db, it) }
            } else {
                db.execSQL("UPDATE stream_state SET version=version+1,snapshot_cursor=? WHERE id=1", arrayOf(page.cursor))
            }
            readCheckpoint(db)
        }
    }

    private fun insertRecord(db: SQLiteDatabase, id: String, event: HighlightRecordEvent) {
        val r = event.record
        check(originPattern.matches(event.origin))
        HighlightIds.operation(event.operation)
        db.execSQL("""INSERT INTO records(epoch,entity,generation,revision,sequence,deleted,document_id,value,origin,operation)
            VALUES(?,?,?,?,?,?,?,?,?,?)""", arrayOf(id, r.entityId, r.generation, r.revision, r.sequence,
            if (r.deleted) 1 else 0, r.value?.documentId, r.value?.let(HighlightProtocol::encodeStoredValue), event.origin, event.operation))
    }

    fun listArticle(documentId: String, after: String = "", limit: Int = 8): List<HighlightRecordEvent> {
        require(documentId.matches(Regex("[1-9][0-9]{0,9}")) && documentId.toLong() <= Int.MAX_VALUE)
        require(limit in 1..8)
        if (after.isNotEmpty()) HighlightIds.entity(after)
        return transaction { db, current ->
            val epoch = current.activeEpoch ?: return@transaction emptyList()
            val gen = checkNotNull(HighlightInstalled.generation(db,current))
            db.rawQuery("""SELECT entity FROM record_heads WHERE epoch=? AND generation=? AND article=? AND entity>?
                ORDER BY entity LIMIT ?""",arrayOf(epoch,gen.toString(),documentId,after,limit.toString())).use { rows ->
                buildList { while (rows.moveToNext()) {
                    val event = checkNotNull(HighlightInstalled.get(db,current,rows.replicaText(0)))
                    check(event.record.value?.documentId == documentId)
                    add(event)
                } }
            }
        }
    }
}

internal fun Cursor.replicaText(index: Int): String {
    check(getType(index) == Cursor.FIELD_TYPE_STRING)
    return getString(index)
}
internal fun Cursor.replicaOptionalText(index: Int) = if (isNull(index)) null else replicaText(index)
internal fun Cursor.replicaLong(index: Int): Long {
    check(getType(index) == Cursor.FIELD_TYPE_INTEGER)
    return getLong(index)
}
internal fun Cursor.replicaOptionalLong(index: Int) = if (isNull(index)) null else replicaLong(index)

internal fun Cursor.replicaBlob(index: Int): ByteArray {
    check(getType(index) == Cursor.FIELD_TYPE_BLOB)
    return getBlob(index).also { check(it.size in 1..HighlightProtocol.MAX_PUSH_BYTES) }
}

internal fun readInstalled(rows: Cursor, generation: Long, watermark: Long): HighlightRecordEvent {
    val value = if (rows.isNull(6)) null else HighlightProtocol.decodeStoredValue(rows.replicaBlob(6))
    val deleted = rows.replicaLong(4).also { check(it in 0L..1L) } == 1L
    check(rows.replicaOptionalText(5) == value?.documentId)
    val record = HighlightRecord(rows.replicaText(0), rows.replicaLong(1), rows.replicaLong(2), rows.replicaLong(3), deleted, value)
    check(record.generation == generation && record.sequence <= watermark)
    val origin = rows.replicaText(7).also { check(it.matches(Regex("[A-Za-z0-9._:-]{1,80}"))) }
    return HighlightRecordEvent(record, origin, HighlightIds.operation(rows.replicaText(8)))
}
