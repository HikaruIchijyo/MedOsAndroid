package com.example.myapplication.data

import android.database.sqlite.SQLiteDatabase

internal class HistoryMismatch : IllegalStateException("Highlight stream evidence disagrees")
internal data class HistoryWork(val scope: HighlightAdmission, val checkpoint: HighlightCheckpoint, val revision: Long,
    val conflictCursor: String?, val lastConflict: Long, val scanDone: Boolean, val caughtUp: Boolean,
    val reconcileAfter: Long, val reconcileEnd: Long, val blocked: Boolean) {
    override fun toString() = "HistoryWork(revision=$revision,scanDone=$scanDone)"
}
internal data class HighlightAck(val scope: HighlightAdmission, val epoch: String, val version: Long, val cursor: String, val sequence: Long) {
    override fun toString() = "HighlightAck(version=$version,sequence=$sequence)"
}

internal class HighlightHistory(internal val store: CompanionStore, private val admission: HighlightAdmission?) {
    internal val scope = HighlightAdmission.verified(store.session)
    internal val edits = store.outbox(admission)
    internal fun <T> access(block: (SQLiteDatabase, HighlightCheckpoint) -> EditResult<T>): EditResult<T> {
        if (scope != admission) return EditResult.Denied
        return try { store.transaction(block) } catch (_: HistoryMismatch) { EditResult.Invalid }
        catch (_: ReplicaUnavailable) { EditResult.Storage } catch (_: IllegalStateException) { EditResult.Stale }
    }
    private fun work(db: SQLiteDatabase, cp: HighlightCheckpoint): HistoryWork =
        db.rawQuery("""SELECT version,continuation,last_conflict,scan_done,caught_up,reconciled,work_end,fence
            FROM history_state WHERE id=1""", null).use {
            check(it.moveToFirst())
            HistoryWork(scope, cp, it.replicaLong(0), it.replicaOptionalText(1), it.replicaLong(2), it.replicaLong(3) == 1L,
                it.replicaLong(4) == 1L, it.replicaLong(5), it.replicaLong(6), it.replicaOptionalText(7) == "CONTRADICTION" ||
                    edits.activeGate(db, allowResnapshot = true) != null)
        }

    fun workState() = access { db, cp -> EditResult.Ok(work(db, cp)) }

    fun startSnapshot(expected: HistoryWork, encoded: ByteArray): EditResult<HighlightCheckpoint> {
        if (admission != scope) return EditResult.Denied
        if (expected.scope != scope) return EditResult.Stale
        val cursor = try { HighlightProtocol.decodeStart(encoded) } catch (_: IllegalArgumentException) { return EditResult.Invalid }
        return try { EditResult.Ok(store.startSnapshot(expected.checkpoint, cursor, expected.revision)) }
        catch (_: PausedHighlightExchange) { EditResult.Blocked } catch (_: HistoryMismatch) { EditResult.Invalid }
        catch (_: ReplicaUnavailable) { EditResult.Storage } catch (_: IllegalStateException) { EditResult.Stale }
    }

    fun applySnapshotPage(expected: HistoryWork, encoded: ByteArray): EditResult<HighlightCheckpoint> {
        if (admission != scope) return EditResult.Denied
        if (expected.scope != scope) return EditResult.Stale
        val entries = try { HighlightProtocol.decodeSnapshot(encoded) } catch (_: IllegalArgumentException) { return EditResult.Invalid }
        return try { EditResult.Ok(store.applySnapshotPage(expected.checkpoint, entries, expected.revision)) }
        catch (_: PausedHighlightExchange) { EditResult.Blocked } catch (_: HistoryMismatch) { EditResult.Invalid }
        catch (_: ReplicaUnavailable) { EditResult.Storage } catch (_: IllegalStateException) { EditResult.Stale }
    }

    private fun <T> page(expected: HistoryWork, action: (SQLiteDatabase, HighlightCheckpoint, String) -> T): EditResult<T> {
        if (admission != scope) return EditResult.Denied
        return try {
            store.transaction { db, cp ->
                if (work(db, cp) != expected) return@transaction EditResult.Stale
                val epoch = cp.activeEpoch
                if (epoch == null || cp.tailCursor == null || cp.stagingEpoch != null || expected.blocked ||
                    edits.activeGate(db) != null) return@transaction EditResult.Blocked
                EditResult.Ok(action(db, cp, epoch))
            }
        } catch (_: HistoryMismatch) {
            access { db, cp ->
                if (work(db, cp) != expected) return@access EditResult.Stale
                db.execSQL("""UPDATE history_state SET version=version+1,fence='CONTRADICTION',
                    pending=NULL,target=NULL,ack_version=ack_version+1 WHERE id=1""")
                EditResult.Invalid
            }
        } catch (_: ReplicaUnavailable) { EditResult.Storage } catch (_: IllegalStateException) { EditResult.Stale }
    }

    private fun checkStream(ok: Boolean) { if (!ok) throw HistoryMismatch() }

    private fun remember(db: SQLiteDatabase, epoch: String, e: HighlightEvent): Long {
        val id = storeFact(db, e)
        val bySequence = db.historyLong("SELECT fact FROM history_seen WHERE epoch=? AND sequence=?", epoch, e.sequence.toString())
        val byOperation = db.historyLong("SELECT fact FROM history_seen WHERE epoch=? AND origin=? AND operation=?", epoch, e.origin, e.operation)
        if (bySequence != null || byOperation != null) {
            checkStream(bySequence == id && byOperation == id)
        } else {
            // Snapshot record sequences and operation identifiers share the same sealed journal.
            checkStream(db.historyLong("SELECT 1 FROM records WHERE epoch=? AND sequence=?", epoch, e.sequence.toString()) == null)
            checkStream(db.historyLong("SELECT 1 FROM records WHERE epoch=? AND origin=? AND operation=?", epoch, e.origin, e.operation) == null)
            db.execSQL("INSERT INTO history_seen VALUES(?,?,?,?,?)", arrayOf(epoch, e.sequence, e.origin, e.operation, id))
        }
        if (e is HighlightConflictEvent) db.execSQL(
            "INSERT OR IGNORE INTO history_issues(fact,entity,epoch) VALUES(?,?,?)", arrayOf(id, e.entityId, epoch))
        return id
    }

    fun applyConflictsPage(expected: HistoryWork, encoded: ByteArray): EditResult<Unit> {
        val p = try { HighlightProtocol.decodeConflicts(encoded) } catch (_: IllegalArgumentException) { return EditResult.Invalid }
        if (expected.scanDone) return EditResult.Stale
        return page(expected) { db, cp, epoch ->
            checkStream(p.cursor != cp.tailCursor && (p.items.isEmpty() || p.cursor != expected.conflictCursor))
            var last = expected.lastConflict
            for (e in p.items) {
                checkStream(e.sequence > last)
                val id = remember(db, epoch, e)
                edits.matchEvent(db, cp, e, id)
                last = e.sequence
            }
            HighlightHistorySchema.bindCursor(db,p.cursor,"CONFLICT",last.toString())
            db.execSQL("""UPDATE history_state SET version=version+1,scan_done=?,continuation=?,last_conflict=? WHERE id=1""",
                arrayOf(if (p.done) 1 else 0, p.cursor, last))
            if (p.done) candidate(db, checkNotNull(cp.tailCursor), checkNotNull(cp.tailSequence))
        }
    }

    fun applyTailPage(expected: HistoryWork, encoded: ByteArray): EditResult<Unit> {
        val p = try { HighlightProtocol.decodeTail(encoded) } catch (_: IllegalArgumentException) { return EditResult.Invalid }
        if (!expected.scanDone) return EditResult.Blocked
        return page(expected) { db, cp, epoch ->
            checkStream(p.cursor != expected.conflictCursor && (p.items.isEmpty() || p.cursor != cp.tailCursor))
            var sequence = checkNotNull(cp.tailSequence)
            var generation = checkNotNull(HighlightInstalled.generation(db, cp))
            for (e in p.items) {
                val entity = when (e) {
                    is HighlightRecordEvent -> e.record.entityId
                    is HighlightConflictEvent -> e.entityId
                    is HighlightResetEvent -> null
                }
                val before = entity?.let { HighlightInstalled.get(db, cp, it) }
                checkStream(HistoryRules.validNext(e, sequence, generation, before?.record))
                val id = remember(db, epoch, e)
                if (e is HighlightResetEvent) {
                    generation = e.generation
                    db.execSQL("""UPDATE history_state SET reconciled=0,work_end=coalesce((SELECT max(id) FROM intents),0),
                        caught_up=0,fence='HISTORY' WHERE id=1""")
                }
                db.execSQL("UPDATE epoch_view SET generation=?,sequence=? WHERE epoch=?", arrayOf(generation, e.sequence, epoch))
                if (e is HighlightRecordEvent) db.execSQL(
                    "INSERT OR REPLACE INTO record_heads VALUES(?,?,?,?,?)", arrayOf(epoch, generation, entity, e.record.value?.documentId, id))
                edits.matchEvent(db, cp, e, id)
                edits.checkReceiptPosition(db,cp,e.sequence,id)
                if (e is HighlightRecordEvent) edits.reviewDisplacedRelease(db,cp,e)
                sequence = e.sequence
            }
            HighlightHistorySchema.bindCursor(db,p.cursor,"TAIL",sequence.toString())
            db.execSQL("""UPDATE stream_state SET version=version+1,tail_cursor=?,tail_sequence=? WHERE id=1""",
                arrayOf(p.cursor, sequence))
            db.execSQL("UPDATE history_state SET version=version+1,caught_up=? WHERE id=1", arrayOf(if (p.done) 1 else 0))
            candidate(db, p.cursor, sequence)
        }
    }

    private fun candidate(db: SQLiteDatabase, cursor: String, sequence: Long) {
        val confirmed = db.historyLong("SELECT confirmed FROM history_state WHERE id=1")
        if (HistoryRules.needsAck(true, sequence, confirmed)) db.execSQL("""UPDATE history_state SET ack_version=ack_version+1,
            pending=?,target=? WHERE id=1 AND (pending IS NOT ? OR target IS NOT ?)""", arrayOf(cursor, sequence, cursor, sequence))
    }

    private fun ack(db: SQLiteDatabase, cp: HighlightCheckpoint): HighlightAck? {
        if (cp.activeEpoch == null || cp.tailCursor == null || cp.stagingEpoch != null || edits.activeGate(db) != null) return null
        return db.rawQuery("""SELECT pending,target,ack_version FROM history_state WHERE id=1 AND pending IS NOT NULL
            AND scan_done=1 AND fence IS NOT 'CONTRADICTION'""", null).use {
            if (!it.moveToFirst()) null else {
                check(it.replicaText(0) == cp.tailCursor && it.replicaLong(1) == cp.tailSequence)
                HighlightAck(scope, cp.activeEpoch, it.replicaLong(2), it.replicaText(0), it.replicaLong(1))
            }
        }
    }
    fun pendingAck() = access { db, cp -> EditResult.Ok(ack(db, cp)) }
    fun ackSent(ticket: HighlightAck, encoded: ByteArray): EditResult<Unit> {
        val maximum = try { HighlightProtocol.decodeAck(encoded) } catch (_: IllegalArgumentException) { return EditResult.Invalid }
        return access { db, cp ->
            if (ticket != ack(db, cp)) return@access EditResult.Stale
            if (maximum<ticket.sequence) return@access EditResult.Invalid
            db.execSQL("UPDATE history_state SET confirmed=target,pending=NULL,target=NULL,version=version+1 WHERE id=1")
            EditResult.Ok(Unit)
        }
    }

    fun requireResnapshot(expected: HistoryWork, cause: HighlightFailure, ticket: HighlightAck? = null) = access { db, cp ->
        if (cause.kind != HighlightFailureKind.RESNAPSHOT_REQUIRED) return@access EditResult.Invalid
        if (expected != work(db, cp) || ticket != null && ticket != ack(db, cp)) return@access EditResult.Stale
        invalidateStream(db, cp, EditReason.HISTORY)
        EditResult.Ok(Unit)
    }

    fun continueReconciliation(expected: HistoryWork): EditResult<Int> {
        if (!expected.scanDone || !expected.caughtUp) return EditResult.Blocked
        return page(expected) { db, cp, _ ->
            var last = expected.reconcileAfter
            val ids = db.rawQuery("SELECT id FROM intents WHERE id>? AND id<=? ORDER BY id LIMIT 16",
                arrayOf(last.toString(), expected.reconcileEnd.toString())).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.replicaLong(0)) }
            }
            for (id in ids) { edits.reconcile(db, cp, id); last = id }
            if (ids.size<16) last = expected.reconcileEnd
            db.execSQL("UPDATE history_state SET reconciled=?,version=version+1 WHERE id=1", arrayOf(last))
            ids.size
        }
    }

    fun listHistoryIssues(after: Long = 0, limit: Int = 8) = edits.historyIssues(after, limit)
    fun readIssue(id: Long) = edits.readIssue(id)
    fun resolve(observation: HistoryIssueDetail, choice: HistoryChoice) = edits.resolve(observation, choice)

    companion object {
        internal fun storeFact(db: SQLiteDatabase, e: HighlightEvent): Long {
            val bytes = HighlightProtocol.encodeStoredEvent(e)
            val hash = HighlightInstalled.digest(bytes)
            // SQLite's blob binding is preserved for both the lookup and the unique constraint.
            db.execSQL("INSERT OR IGNORE INTO history_facts(digest,payload) VALUES(?,?)", arrayOf(hash, bytes))
            val id = db.compileStatement("SELECT id FROM history_facts WHERE digest=?").use {
                it.bindBlob(1, hash)
                it.simpleQueryForLong()
            }
            check(HighlightInstalled.readFact(db, id) == e)
            return id
        }

        fun invalidateStream(db: SQLiteDatabase, cp: HighlightCheckpoint, reason: EditReason) {
            cp.stagingEpoch?.let { db.execSQL("UPDATE epoch_view SET retired=1 WHERE epoch=?", arrayOf(it)) }
            db.execSQL("""UPDATE stream_state SET version=version+1,staging_epoch=NULL,snapshot_cursor=NULL,
                tail_cursor=NULL,tail_sequence=NULL WHERE id=1""")
            HighlightHistorySchema.invalidate(db, reason)
        }
    }
}
