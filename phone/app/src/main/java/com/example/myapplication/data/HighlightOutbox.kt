package com.example.myapplication.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest
import java.util.UUID

/** All reads and writes share the credential guard and transaction of the snapshot replica. */
internal class HighlightOutbox(private val store: CompanionStore, private val admission: HighlightAdmission?) {
    private val scope = HighlightAdmission.verified(store.session)
    private val articleId = Regex("[1-9][0-9]{0,9}")
    private fun articleValid(value: String) = articleId.matches(value) && value.toLong() <= Int.MAX_VALUE

    private fun <T> access(block: (SQLiteDatabase, HighlightCheckpoint) -> EditResult<T>): EditResult<T> =
        try { store.transaction(block) }
        catch (_: ReplicaUnavailable) { EditResult.Storage }
        catch (_: IllegalStateException) { EditResult.Stale }

    private class Intent(val id: Long, val entity: String, val version: Long, val article: String, val epoch: String?,
                         val generation: Long?, val original: HighlightRecordEvent?, val desired: StudyHighlight?,
                         val state: EditState, val reason: EditReason?)

    private val intentColumns = "id,entity,version,article,epoch,generation,revision,sequence,prior_value,prior_origin," +
        "prior_operation,desired,state,reason,predecessor,head"

    private fun intent(row: Cursor): Intent {
        val id = highlightNumber(row.replicaLong(0), 1)
        val entity = HighlightIds.entity(row.replicaText(1))
        val version = highlightNumber(row.replicaLong(2), 1)
        val article = row.replicaText(3).also { check(articleValid(it)) }
        val epoch = row.replicaOptionalText(4)?.let(HighlightIds::operation)
        val generation = row.replicaOptionalLong(5)?.let { highlightNumber(it, 1) }
        val revision = row.replicaOptionalLong(6)?.let { highlightNumber(it) }
        val sequence = row.replicaOptionalLong(7)?.let { highlightNumber(it, 1) }
        val originalValue = row.value(8)
        val origin = row.replicaOptionalText(9)
        val operation = row.replicaOptionalText(10)
        check((epoch == null) == (generation == null) && (epoch == null) == (revision == null))
        val original = if (sequence == null) {
            check((revision ?: 0) == 0L && originalValue == null && origin == null && operation == null)
            null
        } else {
            check(origin != null && origin.matches(Regex("[A-Za-z0-9._:-]{1,80}")))
            HighlightRecordEvent(HighlightRecord(entity, checkNotNull(generation), checkNotNull(revision), sequence,
                originalValue == null, originalValue), origin, HighlightIds.operation(checkNotNull(operation)))
        }
        val desired = row.value(11)
        check((desired == null || desired.documentId == article) && (originalValue == null || originalValue.documentId == article))
        val state = EditState.valueOf(row.replicaText(12))
        val reason = row.replicaOptionalText(13)?.let(EditReason::valueOf)
        check(row.replicaOptionalLong(14) == (version - 1).takeIf { it > 0 } && row.replicaLong(15) in 0L..1L)
        check(state !in listOf(EditState.DRAFT, EditState.REVIEW) || reason != null)
        return Intent(id, entity, version, article, epoch, generation, original, desired, state, reason)
    }

    private fun load(db: SQLiteDatabase, where: String, vararg args: String): Intent? =
        db.rawQuery("SELECT $intentColumns FROM intents WHERE $where", args).use {
            if (it.moveToFirst()) intent(it) else null
        }

    private fun installed(db: SQLiteDatabase, cp: HighlightCheckpoint, entity: String) = HighlightInstalled.get(db,cp,entity)
    private fun generation(db: SQLiteDatabase, cp: HighlightCheckpoint) = HighlightInstalled.generation(db,cp)

    internal fun validateImport(db: SQLiteDatabase) {
        db.rawQuery("SELECT $intentColumns FROM intents ORDER BY id",null).use { rows ->
            while (rows.moveToNext()) {
                val edit=intent(rows)
                check(checkNotNull(currentHead(db,edit.entity)).version >= edit.version)
                evidence(db,edit)
            }
        }
    }

    private fun historical(db: SQLiteDatabase, epoch: String?, intent: Long): HighlightEvent? {
        if (epoch==null || db.version<3) return null
        val fact=db.historyLong("SELECT fact FROM history_matches WHERE epoch=? AND intent=?",epoch,intent.toString()) ?: return null
        return HighlightInstalled.readFact(db,fact)
    }

    private fun explicitTenure(db: SQLiteDatabase, edit: Intent): String? {
        if (db.version < 3) return null
        return db.rawQuery("""SELECT b.epoch,b.tenure,b.entity,b.version,b.issue,c.epoch,c.replacement,c.choice
            FROM explicit_bases b LEFT JOIN history_choices c ON c.issue=b.issue WHERE b.intent=?""",
            arrayOf(edit.id.toString())).use { row ->
            if (!row.moveToFirst()) return null
            check(row.replicaText(0) == edit.epoch && row.replicaText(2) == edit.entity && row.replicaLong(3) == edit.version)
            if (row.isNull(4)) {
                val previous = checkNotNull(load(db,"entity=? AND version=?",edit.entity,(edit.version-1).toString()))
                check(retired(db,previous.id))
            } else {
                check(row.replicaText(5) == edit.epoch && row.replicaLong(6) == edit.id)
                check(HistoryChoice.valueOf(row.replicaText(7)) != HistoryChoice.KEEP_CURRENT)
            }
            HighlightIds.operation(row.replicaText(1))
        }
    }

    private fun retired(db: SQLiteDatabase,id: Long) =
        db.historyLong("SELECT 1 FROM retired_intents WHERE intent=?",id.toString())!=null

    private class Frozen(val origin: String, val push: HighlightPush, val bytes: ByteArray, val attempt: Long, val runnable: Boolean)
    private fun frozen(db: SQLiteDatabase, edit: Intent): Frozen? =
        db.rawQuery("SELECT origin,operation,generation,base,bytes,attempt,runnable,digest FROM outbox WHERE intent=?",
            arrayOf(edit.id.toString())).use {
            if (!it.moveToFirst()) return null
            val origin = it.replicaText(0).also { s -> check(s.matches(Regex("[0-9a-f]{32}"))) }
            val bytes = it.replicaBlob(4)
            check(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(bytes), it.replicaBlob(7)))
            val push = HighlightProtocol.decodePush(bytes)
            val mutation = push.mutation
            check(push.operation == it.replicaText(1) && mutation.entityId == edit.entity && mutation.value == edit.desired)
            check(mutation.generation == it.replicaLong(2) && mutation.baseRevision == it.replicaLong(3) && edit.epoch != null)
            check(mutation.generation == edit.generation)
            val explicit = explicitTenure(db,edit)
            val provenBase = if (edit.version == 1L || explicit != null) edit.original?.record?.revision ?: 0L else {
                // The immutable predecessor's first receipt is independent of this request's CAS columns.
                db.rawQuery("""SELECT r.generation,r.revision FROM receipts r JOIN intents p ON p.id=r.intent
                    WHERE p.entity=? AND p.version=? AND r.status='APPLIED'""", arrayOf(edit.entity, (edit.version - 1).toString())).use { prior ->
                    if (prior.moveToFirst()) {
                        check(prior.replicaLong(0) == mutation.generation)
                        highlightNumber(prior.replicaLong(1),1)
                    } else {
                        val previous = checkNotNull(load(db,"entity=? AND version=?",edit.entity,(edit.version-1).toString()))
                        val proof = historical(db,edit.epoch,previous.id) as HighlightRecordEvent
                        check(proof.generation==mutation.generation)
                        proof.record.revision
                    }
                }
            }
            check(mutation.baseRevision == provenBase)
            val attempt = highlightNumber(it.replicaLong(5))
            db.rawQuery("SELECT attempt FROM dispatches WHERE intent=? ORDER BY attempt DESC LIMIT 1",
                arrayOf(edit.id.toString())).use { history -> check((if (history.moveToFirst()) history.replicaLong(0) else 0L) == attempt) }
            val runnable = it.replicaLong(6).also { bit -> check(bit in 0L..1L) } == 1L
            check(runnable == (edit.state in listOf(EditState.PREPARED, EditState.RELEASED)))
            check(edit.state != EditState.PREPARED || attempt == 0L)
            check(edit.state != EditState.RELEASED || attempt > 0L)
            Frozen(origin, push, bytes, attempt, runnable)
        }

    private fun receipt(db: SQLiteDatabase, edit: Intent, request: Frozen?): HighlightReceipt? =
        db.rawQuery("SELECT status,sequence,generation,revision,duplicate FROM receipts WHERE intent=?",
            arrayOf(edit.id.toString())).use {
            if (!it.moveToFirst()) return null
            val r = HighlightReceipt(HighlightReceiptStatus.valueOf(it.replicaText(0)), it.replicaLong(1), it.replicaLong(2), it.replicaLong(3),
                it.replicaLong(4).also { n -> check(n in 0L..1L) } == 1L)
            check(request != null && request.attempt > 0 && r.matchesSubmission(request.push.mutation))
            r
        }

    private class Evidence(val request: Frozen?, val receipt: HighlightReceipt?, val applied: HighlightRecordEvent?)
    private fun evidence(db: SQLiteDatabase, edit: Intent): Evidence {
        val request = frozen(db, edit)
        val result = receipt(db, edit, request)
        check(edit.state !in listOf(EditState.DRAFT, EditState.WAITING) || request == null)
        check(edit.state !in listOf(EditState.PREPARED, EditState.RELEASED, EditState.ACCEPTED) || request != null)
        val observed = historical(db,edit.epoch,edit.id) as? HighlightRecordEvent
        check(edit.state != EditState.ACCEPTED || result?.status == HighlightReceiptStatus.APPLIED || observed != null ||
            db.version==3 && db.historyLong("SELECT 1 FROM history_matches WHERE intent=? LIMIT 1",edit.id.toString())!=null)
        check(result == null || edit.state in listOf(EditState.ACCEPTED, EditState.REVIEW))
        val applied = if (result?.status == HighlightReceiptStatus.APPLIED) {
            val source = checkNotNull(request)
            val m = source.push.mutation
            HighlightRecordEvent(HighlightRecord(m.entityId, result.generation, result.revision, result.sequence,
                m.deleted, m.value), source.origin, source.push.operation)
        } else observed
        return Evidence(request, result, applied)
    }

    private fun accepted(db: SQLiteDatabase, cp: HighlightCheckpoint, entity: String, remote: HighlightRecordEvent?): HighlightRecordEvent? {
        val edit = load(db, "entity=? AND state='ACCEPTED' ORDER BY version DESC LIMIT 1", entity) ?: return null
        val facts = evidence(db, edit)
        val applied = historical(db,cp.activeEpoch,edit.id) as? HighlightRecordEvent ?: facts.applied ?: return null
        return applied.takeIf { supportsApplied(db, cp, edit, checkNotNull(facts.request), remote, applied, 0) }
    }

    private fun currentHead(db: SQLiteDatabase, entity: String): Intent? =
        db.rawQuery("SELECT $intentColumns FROM intents WHERE entity=? ORDER BY version DESC LIMIT 1",
            arrayOf(entity)).use { row ->
            if (row.moveToFirst()) intent(row).also { check(row.replicaLong(15) == 1L) } else null
        }
    private fun observe(db: SQLiteDatabase, cp: HighlightCheckpoint, article: String, entity: String, creating: Boolean): EditObservation {
        val remote = installed(db, cp, entity)
        val head = currentHead(db, entity)
        val accepted = accepted(db, cp, entity, remote)
        val history = head?.let { evidence(db, it) }
        val dismissed = head!=null && retired(db,head.id)
        val fence = head?.let { fenceReason(db,cp,it) }
        val visible = when {
            head == null || dismissed -> remote?.record?.value
            history?.applied != null -> (accepted ?: remote)?.record?.value
            else -> head.desired
        }
        return EditObservation(scope, cp, entity, head?.article ?: remote?.record?.value?.documentId ?: article,
            generation(db, cp), head?.version ?: 0, if (dismissed) null else if (fence!=null) EditState.REVIEW else head?.state, if (dismissed) null else fence ?: head?.reason, remote, if (dismissed) null else accepted, if (dismissed) null else head?.desired, visible, creating)
    }

    fun observeNew(article: String): EditResult<EditObservation> {
        if (!articleValid(article)) return EditResult.Invalid
        val entity = UUID.randomUUID().toString().replace("-", "")
        return access { db, cp ->
            val o = observe(db, cp, article, entity, true)
            if (o.version != 0L || o.installed != null) EditResult.Stale else EditResult.Ok(o)
        }
    }
    fun observe(article: String, entity: String): EditResult<EditObservation> {
        if (!articleValid(article) || runCatching { HighlightIds.entity(entity) }.isFailure) return EditResult.Invalid
        return access { db, cp ->
            val o = observe(db, cp, article, entity, false)
            if (o.article == article) EditResult.Ok(o) else EditResult.Invalid
        }
    }

    private fun freeze(db: SQLiteDatabase, edit: Intent, generation: Long, base: Long) {
        val operation = UUID.randomUUID().toString()
        val push = HighlightPush(operation, HighlightMutation(edit.entity, generation, base, edit.desired == null, edit.desired))
        val bytes = HighlightProtocol.encodePush(push)
        db.execSQL("INSERT INTO outbox(intent,origin,operation,generation,base,bytes,attempt,runnable,digest) VALUES(?,?,?,?,?,?,0,1,?)",
            arrayOf(edit.id, scope.origin, operation, generation, base, bytes, MessageDigest.getInstance("SHA-256").digest(bytes)))
        db.execSQL("UPDATE intents SET state='PREPARED',reason=NULL WHERE id=?", arrayOf(edit.id))
    }

    fun saveEdit(observation: EditObservation, desired: StudyHighlight?): EditResult<Long> = access { db, cp ->
        if (admission != scope) return@access EditResult.Denied
        if (observation.scope != scope) return@access EditResult.Stale
        val o = observe(db, cp, observation.article, observation.entity, observation.creating)
        if (o != observation) return@access EditResult.Stale
        if ((desired != null && desired.documentId != o.article) ||
            (o.creating && (o.version != 0L || o.installed != null || desired == null ||
                runCatching { HighlightIds.entity(o.entity, true) }.isFailure)) ||
            (!o.creating && o.visible == null) || o.installed?.record?.deleted == true) return@access EditResult.Invalid
        val previous = currentHead(db, o.entity)
        val reason = when {
            cp.activeEpoch == null -> EditReason.BASELINE
            cp.stagingEpoch != null || cp.tailCursor == null -> EditReason.HISTORY
            o.state in listOf(EditState.DRAFT, EditState.REVIEW) -> o.reason
            else -> activeGate(db)
        }
        val state = when (reason) {
            EditReason.BASELINE -> EditState.DRAFT
            null -> EditState.WAITING
            else -> EditState.REVIEW
        }
        val v = highlightNumber(o.version + 1, 1)
        val original = o.installed
        val gen = o.observedGeneration
        db.execSQL("UPDATE intents SET head=0 WHERE entity=? AND head=1", arrayOf(o.entity))
        db.execSQL("""INSERT INTO intents(entity,version,article,predecessor,head,epoch,generation,revision,sequence,
            prior_origin,prior_operation,prior_value,desired,state,reason) VALUES(?,?,?,?,1,?,?,?,?,?,?,?,?,?,?)""",
            arrayOf(o.entity, v, o.article, previous?.version, cp.activeEpoch, gen, gen?.let { original?.record?.revision ?: 0L },
                original?.sequence, original?.origin, original?.operation, original?.record?.value?.let(HighlightProtocol::encodeStoredValue),
                desired?.let(HighlightProtocol::encodeStoredValue), state.name, reason?.name))
        val edit = checkNotNull(load(db, "entity=? AND head=1", o.entity))
        if (state == EditState.WAITING && (previous == null || retired(db,previous.id))) {
            if (previous!=null) authorize(db,edit,null)
            freeze(db, edit, checkNotNull(gen), original?.record?.revision ?: 0)
        } else if (state == EditState.WAITING && previous?.state == EditState.ACCEPTED) {
            releaseSuccessor(db, cp, previous, edit)
        }
        EditResult.Ok(v)
    }

    /** Keyset pages return at most eight entities, including hidden deletes for status/detail. */
    fun listEffective(article: String, after: String = "", limit: Int = 8): EditResult<List<EditObservation>> {
        if (!articleValid(article) || limit !in 1..8 ||
            (after.isNotEmpty() && runCatching { HighlightIds.entity(after) }.isFailure)) return EditResult.Invalid
        return access { db, cp ->
            // Two index seeks per entity also find a damaged chain whose head flag disappeared.
            val sql = """SELECT entity FROM (SELECT entity FROM record_heads WHERE epoch=? AND generation=? AND article=? AND entity>?
                ORDER BY entity LIMIT 1) UNION ALL SELECT entity FROM (SELECT entity FROM intents WHERE article=?
                AND entity>? ORDER BY entity LIMIT 1) ORDER BY entity LIMIT 1"""
            val page = mutableListOf<EditObservation>()
            var key = after
            while (page.size < limit) {
                key = db.rawQuery(sql, arrayOf(cp.activeEpoch ?: "",(generation(db,cp) ?: 1L).toString(), article, key, article, key)).use { rows ->
                    if (rows.moveToFirst()) rows.replicaText(0) else null
                } ?: break
                page.add(observe(db, cp, article, key, false))
            }
            EditResult.Ok(page)
        }
    }

    /** Resume after the last returned issue or ContinueIssueScan.after. Only an empty Ok page ends the scan. */
    fun listIssues(after: Long = 0, limit: Int = 8): EditResult<List<HighlightIssue>> {
        if (after < 0 || limit !in 1..8) return EditResult.Invalid
        return access { db, cp ->
            db.rawQuery("""SELECT $intentColumns FROM intents WHERE id IN (
                SELECT intent FROM (SELECT intent FROM local_issues WHERE intent>? ORDER BY intent LIMIT ?)
                UNION SELECT intent FROM (SELECT intent FROM active_intents WHERE intent>max(CAST(? AS INTEGER),(SELECT reconciled FROM history_state))
                    AND intent<=(SELECT work_end FROM history_state) ORDER BY intent LIMIT ?))
                ORDER BY id LIMIT ?""",arrayOf(after.toString(),"16",after.toString(),"16","16")).use { rows ->
                var inspected = 0
                var last = after
                val items = buildList { while (size < limit && rows.moveToNext()) {
                    inspected++
                    last = rows.replicaLong(0)
                    val edit = intent(rows)
                    if (retired(db,edit.id)) continue
                    val reason = fenceReason(db,cp,edit) ?: edit.reason ?: continue
                    val facts = evidence(db, edit)
                    add(HighlightIssue(edit.id, observe(db, cp, edit.article, edit.entity, false), edit.version,
                        reason, edit.desired, facts.receipt, edit.epoch, edit.generation, edit.original,
                        facts.request?.origin, facts.request?.push?.operation, facts.request?.push?.mutation?.baseRevision,
                        facts.request?.attempt))
                } }
                if (items.isEmpty() && inspected == 16) EditResult.ContinueIssueScan(last) else EditResult.Ok(items)
            }
        }
    }


    private fun block(db: SQLiteDatabase, edit: Intent, reason: EditReason, publishIssue: Boolean = true) {
        val head=checkNotNull(currentHead(db,edit.entity))
        val end=db.historyLong("""SELECT version FROM explicit_bases WHERE entity=? AND version>? ORDER BY version LIMIT 1""",edit.entity,edit.version.toString())?.minus(1) ?: head.version
        db.execSQL("INSERT OR REPLACE INTO chain_fences VALUES(?,?,?,?)",arrayOf<Any>(edit.entity,edit.version,end,reason.name))
        // Publish the logical range immediately. Materialize the selected row, next and head in bounded writes.
        for (version in setOf(edit.version,edit.version+1,end).filter { it<=end }) {
            val row=load(db,"entity=? AND version=?",edit.entity,version.toString()) ?: continue
            db.execSQL("UPDATE outbox SET runnable=0 WHERE intent=?",arrayOf(row.id))
            db.execSQL("UPDATE intents SET state='REVIEW',reason=? WHERE id=?",arrayOf<Any>(reason.name,row.id))
        }
        if (publishIssue && !retired(db,edit.id)) {
            val epoch = db.rawQuery("SELECT active_epoch FROM replica_meta WHERE id=1",null).use { row ->
                check(row.moveToFirst())
                row.replicaOptionalText(0)
            }
            ensureLocalIssue(db,epoch,edit)
        }
    }

    private fun chainReason(db: SQLiteDatabase,edit: Intent): EditReason? =
        db.rawQuery("""SELECT last_version,reason FROM chain_fences WHERE entity=? AND first_version<=?
            ORDER BY first_version DESC LIMIT 1""",arrayOf(edit.entity,edit.version.toString())).use {
            if (it.moveToFirst() && it.replicaLong(0)>=edit.version) EditReason.valueOf(it.replicaText(1)) else null
        }

    internal fun activeGate(db: SQLiteDatabase, allowResnapshot: Boolean = false): EditReason? =
        db.rawQuery("""SELECT reason FROM exchange_gates WHERE origin=? AND tenure=? AND
            (reason!='AUTHORIZATION' OR session_revision>=?) AND (?='0' OR reason!='RESNAPSHOT')
            ORDER BY reason,intent LIMIT 1""",
            arrayOf(scope.origin, scope.tenure, scope.revision.toString(), if (allowResnapshot) "1" else "0")).use {
                if (it.moveToFirst()) EditReason.valueOf(it.replicaText(0)).also { reason -> check(reason.stream) } else null
            }

    fun exchangePause(): EditResult<EditReason?> = access { db, _ -> EditResult.Ok(activeGate(db)) }

    /** A predecessor's accepted projection is usable only on the same installed history. */
    private fun wireBase(db: SQLiteDatabase, cp: HighlightCheckpoint, edit: Intent,
                         remote: HighlightRecordEvent? = installed(db, cp, edit.entity)): Pair<Long, Long>? {
        if (cp.activeEpoch == null || cp.activeEpoch != edit.epoch || cp.stagingEpoch != null || cp.tailCursor == null) return null
        val gen = generation(db, cp) ?: return null
        if (edit.generation != gen || remote?.record?.deleted == true) return null
        val explicit = explicitTenure(db,edit)
        if (edit.version == 1L || explicit != null) {
            if (explicit != null && explicit != scope.tenure) return null
            if (remote != edit.original) return null
            return gen to (remote?.record?.revision ?: 0L)
        }
        val previous = checkNotNull(load(db, "entity=? AND version=?", edit.entity, (edit.version - 1).toString()))
        if (previous.state != EditState.ACCEPTED || previous.epoch != cp.activeEpoch || previous.article != edit.article) return null
        val proof = evidence(db, previous).applied ?: return null
        if (!positionSupports(db,cp,previous,proof,remote)) return null
        if (proof.generation != gen || proof.record.deleted || proof.record.value?.documentId != edit.article) return null
        if (remote == previous.original && remote == edit.original) return gen to proof.record.revision
        if (remote == null || !followsObserved(remote, previous.original) || !followsObserved(remote, edit.original)) return null
        if (remote != proof) {
            // The installed row can lag several accepted local revisions. Identify it by the
            // exact attributed receipt in this chain, without walking through the intervening edits.
            if (remote.record.revision >= proof.record.revision || remote.sequence >= proof.sequence) return null
            val ancestor = load(db, """id=(SELECT intent FROM outbox WHERE origin=? AND operation=?) AND
                entity=? AND epoch=? AND version<? AND state='ACCEPTED'""", remote.origin, remote.operation,
                edit.entity, cp.activeEpoch, previous.version.toString()) ?: return null
            if (evidence(db, ancestor).applied != remote) return null
        }
        return gen to proof.record.revision
    }

    private fun followsObserved(installed: HighlightRecordEvent, observed: HighlightRecordEvent?) =
        observed == null || installed == observed || (installed.generation == observed.generation &&
            installed.record.revision > observed.record.revision && installed.sequence > observed.sequence)

    private fun positionSupports(db: SQLiteDatabase, cp: HighlightCheckpoint, edit: Intent,
                                 applied: HighlightRecordEvent, remote: HighlightRecordEvent?): Boolean =
        applied.sequence > (cp.tailSequence ?: -1L) || remote == applied || historical(db,cp.activeEpoch,edit.id) == applied

    private fun supportsApplied(db: SQLiteDatabase, cp: HighlightCheckpoint, edit: Intent, frozen: Frozen,
                                remote: HighlightRecordEvent?, applied: HighlightRecordEvent, floor: Long): Boolean {
        if (cp.activeEpoch == null || cp.stagingEpoch != null || cp.tailCursor == null || generation(db,cp)!=applied.generation) return false
        if (cp.activeEpoch!=edit.epoch) return historical(db,cp.activeEpoch,edit.id)==applied && remote==applied
        if (!positionSupports(db,cp,edit,applied,remote)) return false
        if (remote == applied) return true
        val mutation = frozen.push.mutation
        return applied.sequence > maxOf(floor, remote?.sequence ?: 0) &&
            wireBase(db, cp, edit, remote) == (mutation.generation to mutation.baseRevision)
    }

    private fun releaseSuccessor(db: SQLiteDatabase, cp: HighlightCheckpoint, previous: Intent, edit: Intent) {
        check(previous.entity == edit.entity && previous.version + 1 == edit.version && edit.state == EditState.WAITING)
        val base = wireBase(db, cp, edit)
        if (base == null) block(db, edit, EditReason.HISTORY)
        else freeze(db, edit, base.first, base.second)
    }

    /** Continue the same pass after the returned ticket's order or ContinueSendScan.after. */
    fun nextSend(after: Long = 0, manual: Boolean = false): EditResult<SendTicket?> = access { db, cp ->
        if (admission != scope) return@access EditResult.Denied
        if (after < 0) return@access EditResult.Invalid
        if (integrityBlocked(db) || activeGate(db) != null || cp.stagingEpoch != null || cp.tailCursor == null) return@access EditResult.Ok(null)
        val recovering=db.historyLong("SELECT 1 FROM history_state WHERE recovering=1 AND (scan_done=0 OR caught_up=0)")!=null
        var inspected = after
        repeat(16) {
            val budget = if (manual) "" else "AND attempt<3"
            val id = db.rawQuery("SELECT intent FROM outbox WHERE origin=? AND runnable=1 $budget AND intent>? ORDER BY intent LIMIT 1",
                arrayOf(scope.origin, inspected.toString())).use { if (it.moveToFirst()) it.replicaLong(0) else null }
                ?: return@access EditResult.Ok(null)
            inspected = id
            val edit = checkNotNull(load(db, "id=?", id.toString()))
            check(checkNotNull(currentHead(db, edit.entity)).version >= edit.version)
            val f = checkNotNull(evidence(db, edit).request)
            check(f.runnable && f.origin == scope.origin)
            if (edit.epoch != cp.activeEpoch || edit.generation!=generation(db,cp)) {
                block(db, edit, fenceReason(db,cp,edit) ?: EditReason.HISTORY)
                return@repeat
            }
            val inherited=chainReason(db,edit)
            if (inherited!=null) { block(db,edit,inherited); return@repeat }
            if (recovering) return@repeat
            if (f.attempt == 0L) {
                val base = wireBase(db, cp, edit)
                if (base == null) {
                    block(db, edit, EditReason.HISTORY)
                    return@repeat
                }
                check(base.first == f.push.mutation.generation && base.second == f.push.mutation.baseRevision)
            }
            val attempt = highlightNumber(f.attempt + 1, 1)
            db.execSQL("UPDATE outbox SET attempt=? WHERE intent=?", arrayOf(attempt, edit.id))
            db.execSQL("""INSERT INTO dispatches(intent,attempt,session_revision,epoch,checkpoint_version,tail_cursor,tail_sequence)
                VALUES(?,?,?,?,?,?,?)""", arrayOf<Any>(edit.id, attempt, scope.revision, checkNotNull(cp.activeEpoch),
                    cp.version, checkNotNull(cp.tailCursor), checkNotNull(cp.tailSequence)))
            db.execSQL("UPDATE intents SET state='RELEASED',reason=NULL WHERE id=?", arrayOf(edit.id))
            return@access EditResult.Ok(SendTicket(scope, cp, f.push.operation, edit.version, edit.id, attempt, f.bytes))
        }
        EditResult.ContinueSendScan(inspected)
    }

    private fun submitted(db: SQLiteDatabase, ticket: SendTicket): Pair<Intent, Frozen>? {
        if (ticket.scope != scope || ticket.checkpoint.origin != scope.origin) return null
        val edit = load(db, "id=?", ticket.order.toString()) ?: return null
        check(checkNotNull(currentHead(db, edit.entity)).version >= edit.version)
        val f = frozen(db, edit) ?: return null
        if (edit.version != ticket.version || f.origin != scope.origin || ticket.attempt !in 1..f.attempt ||
            f.push.operation != ticket.operation || !f.bytes.contentEquals(ticket.bytes)) return null
        val match = db.rawQuery("SELECT session_revision,epoch,checkpoint_version,tail_cursor,tail_sequence FROM dispatches WHERE intent=? AND attempt=?",
            arrayOf(edit.id.toString(), ticket.attempt.toString())).use {
            it.moveToFirst() && it.replicaLong(0) == scope.revision && it.replicaText(1) == ticket.checkpoint.activeEpoch &&
                it.replicaLong(2) == ticket.checkpoint.version && it.replicaText(3) == ticket.checkpoint.tailCursor &&
                it.replicaLong(4) == ticket.checkpoint.tailSequence && ticket.checkpoint.stagingEpoch == null && ticket.checkpoint.snapshotCursor == null
        }
        return if (match) edit to f else null
    }

    private fun integrityBlocked(db: SQLiteDatabase) =
        db.historyLong("SELECT 1 FROM history_state WHERE fence='CONTRADICTION'") != null

    private fun fenceReason(db: SQLiteDatabase, cp: HighlightCheckpoint, edit: Intent): EditReason? {
        if (edit.epoch == null) return EditReason.BASELINE
        chainReason(db, edit)?.let { return it }
        if (cp.stagingEpoch == null && cp.tailCursor != null && edit.generation == generation(db, cp) &&
            (edit.epoch == cp.activeEpoch || historical(db, cp.activeEpoch, edit.id) != null)) return null
        return db.rawQuery("SELECT fence FROM history_state", null).use {
            check(it.moveToFirst())
            if (it.replicaOptionalText(0) == "OLD_ORIGIN") EditReason.OLD_ORIGIN else EditReason.HISTORY
        }
    }

    private fun authorize(db: SQLiteDatabase, edit: Intent, issue: Long?) {
        db.execSQL("INSERT INTO explicit_bases VALUES(?,?,?,?,?,?)", arrayOf<Any?>(edit.id, edit.epoch, scope.tenure, issue, edit.entity, edit.version))
    }

    private fun localIssue(db: SQLiteDatabase, cp: HighlightCheckpoint, edit: Intent) =
        ensureLocalIssue(db,cp.activeEpoch,edit)

    private fun ensureLocalIssue(db: SQLiteDatabase, epoch: String?, edit: Intent) {
        // The local key survives automatic closure. Only a committed user choice makes closure final.
        db.execSQL("""UPDATE history_issues SET closed=0 WHERE fact IS NULL AND intent=? AND epoch IS ? AND closed=1
            AND NOT EXISTS (SELECT 1 FROM history_choices WHERE issue=history_issues.id)
            AND NOT EXISTS (SELECT 1 FROM history_issues open WHERE open.intent=? AND open.epoch IS ? AND open.closed=0)""",
            arrayOf<Any?>(edit.id,epoch,edit.id,epoch))
        db.execSQL("""INSERT OR IGNORE INTO history_issues(intent,entity,epoch) SELECT ?,?,? WHERE NOT EXISTS
            (SELECT 1 FROM history_issues WHERE intent=? AND epoch IS ? AND closed=0)""",
            arrayOf<Any?>(edit.id,edit.entity,epoch,edit.id,epoch))
    }

    /** At most one optimistic request owns this position. All other claims already have a review decision. */
    internal fun checkReceiptPosition(db: SQLiteDatabase, cp: HighlightCheckpoint, sequence: Long, fact: Long) {
        val epoch = checkNotNull(cp.activeEpoch)
        val id = db.historyLong("SELECT intent FROM receipt_positions WHERE epoch=? AND sequence=?",epoch,sequence.toString()) ?: return
        if (db.historyLong("SELECT fact FROM history_matches WHERE epoch=? AND intent=?",epoch,id.toString()) == fact) return
        val edit = checkNotNull(load(db,"id=?",id.toString()))
        if (!retired(db,id)) block(db,edit,EditReason.CONTRADICTION)
    }

    internal fun reviewDisplacedRelease(db: SQLiteDatabase, cp: HighlightCheckpoint, record: HighlightRecordEvent) {
        // Causal dispatch permits one released head per entity. Even an exhausted retry must become actionable.
        val edit = load(db,"entity=? AND state='RELEASED' ORDER BY id DESC LIMIT 1",record.record.entityId) ?: return
        if (edit.epoch == cp.activeEpoch && wireBase(db,cp,edit,record) == null) block(db,edit,EditReason.HISTORY)
    }

    private fun reserveReceiptPosition(db: SQLiteDatabase, epoch: String, sequence: Long, id: Long): Boolean {
        db.execSQL("INSERT OR IGNORE INTO receipt_positions VALUES(?,?,?)", arrayOf<Any>(epoch,sequence,id))
        return db.historyLong("SELECT intent FROM receipt_positions WHERE epoch=? AND sequence=?",epoch,sequence.toString()) == id
    }

    internal fun matchEvent(db: SQLiteDatabase, cp: HighlightCheckpoint, event: HighlightEvent, fact: Long) {
        val edit = load(db,"id=(SELECT intent FROM outbox WHERE origin=? AND operation=?)", event.origin, event.operation) ?: return
        val f = checkNotNull(frozen(db, edit))
        val received = receipt(db, edit, f)
        val floor = db.historyLong("SELECT tail_sequence FROM dispatches WHERE intent=? AND attempt=1 AND epoch=?",
            edit.id.toString(), checkNotNull(cp.activeEpoch))
        val valid = HistoryRules.matches(event, f.origin, f.push, f.attempt, received) && (floor == null || event.sequence>floor)
        if (!valid) {
            block(db, edit, EditReason.CONTRADICTION, publishIssue=false)
            db.execSQL("INSERT OR IGNORE INTO history_issues(fact,intent,entity,epoch) VALUES(?,?,?,?)",
                arrayOf<Any?>(fact, edit.id, edit.entity, cp.activeEpoch))
            db.execSQL("UPDATE history_issues SET intent=? WHERE fact=? AND entity=?", arrayOf<Any>(edit.id, fact, edit.entity))
            if (received?.status == HighlightReceiptStatus.CONFLICT) closeProvisional(db,cp,edit.id)
            return
        }
        db.execSQL("INSERT OR IGNORE INTO history_matches VALUES(?,?,?)", arrayOf(cp.activeEpoch, edit.id, fact))
        check(historical(db, cp.activeEpoch, edit.id) == event)
        if (event is HighlightConflictEvent) {
            db.execSQL("UPDATE history_issues SET closed=1 WHERE intent=? AND epoch=? AND fact IS NULL AND closed=0",
                arrayOf<Any?>(edit.id,cp.activeEpoch))
            val dismissed = retired(db,edit.id)
            // A late exact match supplies the missing historical pair for the already decided proposal.
            val decidedHere = dismissed && db.historyLong("""SELECT 1 FROM history_issues i
                JOIN history_choices c ON c.issue=i.id WHERE i.intent=? AND i.fact IS NULL AND i.closed=1
                AND i.epoch IN (?,?) AND c.epoch=? LIMIT 1""",
                edit.id.toString(),checkNotNull(edit.epoch),checkNotNull(cp.activeEpoch),cp.activeEpoch) != null
            db.execSQL("""UPDATE history_issues SET intent=?,closed=CASE WHEN ?=1 THEN 1 ELSE closed END
                WHERE fact=? AND entity=?""", arrayOf<Any>(edit.id,if (decidedHere) 1 else 0,fact,edit.entity))
            if (!dismissed) block(db, edit, EditReason.CONFLICT, publishIssue=false)
            return
        }
        if (retired(db, edit.id) || edit.reason == EditReason.CONTRADICTION) return
        db.execSQL("UPDATE history_issues SET closed=1 WHERE intent=? AND epoch=? AND fact IS NULL AND closed=0",
            arrayOf<Any?>(edit.id,cp.activeEpoch))
        db.execSQL("DELETE FROM chain_fences WHERE entity=? AND first_version=? AND reason IN ('OLD_ORIGIN','HISTORY','UNKNOWN_REPLY')", arrayOf<Any>(edit.entity, edit.version))
        db.execSQL("UPDATE outbox SET runnable=0 WHERE intent=?", arrayOf(edit.id))
        db.execSQL("UPDATE intents SET state='ACCEPTED',reason=NULL WHERE id=?", arrayOf(edit.id))
        val next = load(db,"entity=? AND predecessor=?", edit.entity, edit.version.toString())
        if (next?.state == EditState.WAITING && next.epoch == cp.activeEpoch) {
            releaseSuccessor(db, cp, checkNotNull(load(db,"id=?", edit.id.toString())), next)
        }
    }

    internal fun reconcile(db: SQLiteDatabase, cp: HighlightCheckpoint, id: Long) {
        val edit = checkNotNull(load(db,"id=?", id.toString()))
        if (retired(db, id)) return
        val f = frozen(db, edit)
        val remote = installed(db, cp, edit.entity)
        if (f != null && remote != null && remote.origin == f.origin && remote.operation == f.push.operation) {
            val fact = HighlightHistory.storeFact(db, remote)
            matchEvent(db, cp, remote, fact)
            return
        }
        if (historical(db, cp.activeEpoch, id) != null) return
        val reason = fenceReason(db, cp, edit) ?: edit.reason ?: return
        val prior = if (edit.version>1 && explicitTenure(db, edit) == null) load(db,"entity=? AND version=?", edit.entity, (edit.version-1).toString()) else null
        val proven = if (prior == null) edit.original == remote else remote != null &&
            historical(db, cp.activeEpoch, prior.id) == remote && prior.state == EditState.ACCEPTED
        if ((f?.attempt == 0L || f == null && prior != null && edit.epoch != null) &&
            currentHead(db, edit.entity)?.id == id && edit.generation == generation(db, cp) &&
            proven && remote?.record?.deleted != true &&
            activeGate(db) == null && edit.reason in listOf(null, EditReason.HISTORY, EditReason.OLD_ORIGIN)) {
            db.execSQL("UPDATE history_issues SET closed=1 WHERE intent=? AND epoch=? AND fact IS NULL AND closed=0",
                arrayOf<Any?>(edit.id,cp.activeEpoch))
            retire(db, edit)
            replacement(db, cp, edit.entity, edit.article, edit.desired, null)
            return
        }
        block(db, edit, reason)
    }

    private fun retire(db: SQLiteDatabase, edit: Intent) {
        db.execSQL("INSERT OR IGNORE INTO retired_intents VALUES(?)", arrayOf(edit.id))
        db.execSQL("UPDATE outbox SET runnable=0 WHERE intent=?", arrayOf(edit.id))
        // v2 preserves original bytes and states. A separate durable link records the user decision.
        db.execSQL("UPDATE intents SET state='REVIEW',reason='HISTORY' WHERE id=?", arrayOf(edit.id))
    }

    private fun replacement(db: SQLiteDatabase, cp: HighlightCheckpoint, entity: String, article: String,
                            value: StudyHighlight?, issue: Long?): Long {
        val original = installed(db, cp, entity)
        val gen = checkNotNull(generation(db, cp))
        check(original?.record?.deleted != true && (original?.record?.value?.documentId ?: article) == article)
        val previous = currentHead(db, entity)
        val version = highlightNumber((previous?.version ?: 0L)+1, 1)
        db.execSQL("UPDATE intents SET head=0 WHERE entity=? AND head=1", arrayOf(entity))
        db.execSQL("""INSERT INTO intents(entity,version,article,predecessor,head,epoch,generation,revision,sequence,
            prior_origin,prior_operation,prior_value,desired,state,reason) VALUES(?,?,?,?,1,?,?,?,?,?,?,?,?,'WAITING',NULL)""",
            arrayOf(entity, version, article, previous?.version, cp.activeEpoch, gen, original?.record?.revision ?: 0L, original?.sequence,
                original?.origin, original?.operation, original?.record?.value?.let(HighlightProtocol::encodeStoredValue),
                value?.let(HighlightProtocol::encodeStoredValue)))
        val edit = checkNotNull(currentHead(db, entity))
        authorize(db, edit, issue)
        freeze(db, edit, gen, original?.record?.revision ?: 0L)
        return edit.id
    }

    fun historyIssues(after: Long, limit: Int): EditResult<List<HistoryIssueKey>>  = access { db, _ ->
        if (admission != scope) return@access EditResult.Denied
        if (after<0 || limit !in 1..8) return@access EditResult.Invalid
        db.rawQuery("SELECT id,entity,epoch FROM history_issues WHERE closed=0 AND id>? ORDER BY id LIMIT ?",
            arrayOf(after.toString(), limit.toString())).use { rows ->
            EditResult.Ok(buildList { while (rows.moveToNext()) add(HistoryIssueKey(rows.replicaLong(0),
                rows.replicaText(1), rows.replicaOptionalText(2), false)) })
        }
    }

    private fun closeProvisional(db: SQLiteDatabase, cp: HighlightCheckpoint, intent: Long) {
        db.execSQL("UPDATE history_issues SET closed=1 WHERE intent=? AND epoch=? AND fact IS NULL AND closed=0",
            arrayOf<Any?>(intent,cp.activeEpoch))
    }

    /** The interval after the snapshot watermark and through T was checked contiguously by applyTailPage. */
    private fun orderedDispatchFact(db: SQLiteDatabase, cp: HighlightCheckpoint, intent: Long): Long? {
        val epoch = cp.activeEpoch ?: return null
        val frontier = cp.tailSequence ?: return null
        return db.historyLong("""SELECT s.fact FROM dispatches d JOIN outbox o ON o.intent=d.intent
            JOIN history_seen s ON s.epoch=d.epoch AND s.origin=o.origin AND s.operation=o.operation
            JOIN epochs e ON e.epoch=s.epoch WHERE d.intent=? AND d.attempt=1 AND d.epoch=?
            AND s.sequence>d.tail_sequence AND s.sequence>e.watermark AND s.sequence<=?""",
            intent.toString(),epoch,frontier.toString())
    }

    private fun detail(db: SQLiteDatabase, cp: HighlightCheckpoint, id: Long): HistoryIssueDetail? =
        db.rawQuery("SELECT entity,epoch,closed,fact,intent FROM history_issues WHERE id=?", arrayOf(id.toString())).use { row ->
            if (!row.moveToFirst()) return null
            val entity = row.replicaText(0)
            val epoch = row.replicaOptionalText(1)
            val selected = row.replicaOptionalLong(4)?.let { checkNotNull(load(db,"id=?", it.toString())) }
            val proof = selected?.let { evidence(db,it) }
            val covered = proof?.receipt?.let { receipt ->
                epoch?.let { db.historyLong("SELECT fact FROM history_seen WHERE epoch=? AND sequence=?",it,receipt.sequence.toString()) }
            }
            val fact = row.replicaOptionalLong(3)?.let { HighlightInstalled.readFact(db,it) }
                ?: selected?.let { historical(db,epoch,it.id) }
                ?: selected?.takeIf { epoch == cp.activeEpoch && proof?.receipt?.status == HighlightReceiptStatus.CONFLICT }
                    ?.let { orderedDispatchFact(db,cp,it.id) }?.let { HighlightInstalled.readFact(db,it) }
                ?: covered?.let { HighlightInstalled.readFact(db,it) }
            val pair = (fact as? HighlightConflictEvent)?.conflict
            val proposed = if (selected != null) selected.desired else pair?.submitted?.value
            val article = selected?.article ?: proposed?.documentId ?: pair?.current?.value?.documentId ?:
                installed(db, cp, entity)?.record?.value?.documentId ?: ""
            HistoryIssueDetail(HistoryIssueKey(id, entity, row.replicaOptionalText(1), row.replicaLong(2) == 1L),
                checkNotNull(db.historyLong("SELECT version FROM history_state")), observe(db, cp, article, entity, false),
                fact, selected?.id, proposed, selected != null || pair != null, selected?.let { edit ->
                    checkNotNull(proof)
                    val contrary = db.rawQuery("""SELECT status,sequence,generation,revision FROM history_responses
                        WHERE intent=? ORDER BY status,sequence,generation,revision LIMIT 1""", arrayOf(edit.id.toString())).use {
                        if (!it.moveToFirst()) null else HistoryResponse(HighlightReceiptStatus.valueOf(it.replicaText(0)),
                            it.replicaLong(1),it.replicaLong(2),it.replicaLong(3))
                    }
                    HistorySubmission(edit.version, edit.epoch, edit.generation, edit.original, proof.request?.origin,
                        proof.request?.push?.operation, proof.request?.push?.mutation?.baseRevision, proof.request?.attempt, proof.receipt, contrary)
                })
        }

    fun readIssue(id: Long): EditResult<HistoryIssueDetail?>  = access { db, cp ->
        if (admission != scope) EditResult.Denied else EditResult.Ok(detail(db, cp, id))
    }

    private fun conflictCovered(db: SQLiteDatabase, cp: HighlightCheckpoint, seen: HistoryIssueDetail): Boolean {
        val epoch = checkNotNull(cp.activeEpoch)
        val frontier = checkNotNull(cp.tailSequence)
        val submission = seen.submission
        val receipt = submission?.receipt
        if (receipt?.status == HighlightReceiptStatus.CONFLICT) {
            val appliesHere = submission.epoch == epoch || seen.selectedIntent?.let {
                db.historyLong("SELECT 1 FROM history_matches WHERE epoch=? AND intent=?",epoch,it.toString())
            } != null
            if (appliesHere) {
                val covered = frontier >= receipt.sequence && db.historyLong(
                    "SELECT 1 FROM history_seen WHERE epoch=? AND sequence=?",epoch,receipt.sequence.toString()) != null
                // A sealed position for this exact dispatched origin and UUID excludes its unsighted position
                // on the discarded fork. The old receipt remains evidence for an explicit decision.
                if (!covered && orderedDispatchFact(db,cp,checkNotNull(seen.selectedIntent)) == null) return false
            }
        }
        // Sparse history may already know a conflict beyond the ordered projection, including after a fresh snapshot.
        val pair = seen.evidence as? HighlightConflictEvent ?: return true
        return pair.sequence <= frontier || db.historyLong(
            "SELECT 1 FROM history_seen WHERE epoch=? AND sequence=? AND origin=? AND operation=?",
            epoch,pair.sequence.toString(),pair.origin,pair.operation) == null
    }

    fun resolve(seen: HistoryIssueDetail, choice: HistoryChoice): EditResult<Unit>  = access { db, cp ->
        if (admission != scope) return@access EditResult.Denied
        if (seen.key.closed || detail(db, cp, seen.key.id) != seen) return@access EditResult.Stale
        if (cp.tailCursor == null || cp.stagingEpoch != null || activeGate(db) != null || integrityBlocked(db) ||
            db.historyLong("SELECT caught_up FROM history_state WHERE scan_done=1") != 1L ||
            !conflictCovered(db,cp,seen)) return@access EditResult.Blocked
        val remote = seen.observation.installed?.record
        val head = currentHead(db, seen.key.entity)
        val selected = seen.selectedIntent?.let { checkNotNull(load(db,"id=?", it.toString())) }
        if (choice != HistoryChoice.KEEP_CURRENT && choice != HistoryChoice.SAVE_AS_NEW && head != null && head.id != selected?.id &&
            !retired(db, head.id) && head.state != EditState.ACCEPTED) return@access EditResult.Blocked
        if (choice == HistoryChoice.USE_EDITED && (remote?.value == null || seen.proposed == null ||
            remote.value.documentId != seen.proposed.documentId) ||
            choice == HistoryChoice.CONFIRMED_DELETE && remote?.value == null ||
            choice == HistoryChoice.SAVE_AS_NEW && (seen.proposed == null || remote?.value != null)) return@access EditResult.Invalid
        db.execSQL("INSERT INTO history_choices VALUES(?,?,?,?,NULL)", arrayOf(seen.key.id, cp.activeEpoch, cp.version, choice.name))
        if (selected != null) {
            retire(db, selected)
            if (seen.submission?.receipt?.status == HighlightReceiptStatus.CONFLICT) {
                orderedDispatchFact(db,cp,selected.id)?.let { fact ->
                    // Older databases may have separate open keys for the receipt and this same journal outcome.
                    closeProvisional(db,cp,selected.id)
                    db.execSQL("UPDATE history_issues SET closed=1 WHERE fact=? AND entity=? AND intent=?",
                        arrayOf<Any>(fact,selected.entity,selected.id))
                }
            }
            if (head != null && head.id != selected.id && !retired(db, head.id) && head.state != EditState.ACCEPTED) localIssue(db, cp, head)
        }
        if (choice != HistoryChoice.KEEP_CURRENT) {
            val entity = if (choice == HistoryChoice.SAVE_AS_NEW) UUID.randomUUID().toString().replace("-","") else seen.key.entity
            val value = if (choice == HistoryChoice.CONFIRMED_DELETE) null else seen.proposed
            val article = value?.documentId ?: checkNotNull(remote?.value?.documentId)
            val newId = replacement(db, cp, entity, article, value, seen.key.id)
            db.execSQL("UPDATE history_choices SET replacement=? WHERE issue=?", arrayOf(newId, seen.key.id))
        }
        db.execSQL("UPDATE history_issues SET closed=1 WHERE id=?", arrayOf(seen.key.id))
        EditResult.Ok(Unit)
    }

    private fun rememberResponse(db: SQLiteDatabase, id: Long, result: HighlightReceipt) {
        db.execSQL("INSERT OR IGNORE INTO history_responses VALUES(?,?,?,?,?)",
            arrayOf<Any>(id,result.status.name,result.sequence,result.generation,result.revision))
    }

    private fun persistReceipt(db: SQLiteDatabase, table: String, id: Long, receipt: HighlightReceipt) {
        val insert = if (table == "contradictions") "INSERT OR IGNORE" else "INSERT"
        db.execSQL("$insert INTO $table(intent,status,sequence,generation,revision,duplicate) VALUES(?,?,?,?,?,?)",
            arrayOf<Any>(id, receipt.status.name, receipt.sequence, receipt.generation, receipt.revision, if (receipt.duplicate) 1 else 0))
    }

    fun applyReceipt(ticket: SendTicket, result: HighlightReceipt): EditResult<Unit> = access { db, cp ->
        if (ticket.scope != scope) return@access EditResult.Stale
        val (edit, f) = submitted(db, ticket) ?: return@access EditResult.Invalid
        val prior = receipt(db, edit, f)
        val validShape = result.sequence in 1..HIGHLIGHT_SAFE_INTEGER && result.generation in 1..HIGHLIGHT_SAFE_INTEGER &&
            when (result.status) {
                HighlightReceiptStatus.APPLIED -> result.revision in 1..result.sequence
                HighlightReceiptStatus.CONFLICT -> result.revision in 0 until result.sequence
            }
        if (!validShape) {
            if (prior == null && ticket.attempt == f.attempt && edit.state == EditState.RELEASED)
                block(db, edit, EditReason.UNKNOWN_REPLY)
            return@access EditResult.Invalid
        }
        if (prior != null) {
            if (prior.copy(duplicate = result.duplicate) != result) {
                persistReceipt(db, "contradictions", edit.id, result)
                rememberResponse(db,edit.id,result)
                block(db, edit, EditReason.CONTRADICTION)
            }
            return@access EditResult.Ok(Unit)
        }
        val observed = historical(db,ticket.checkpoint.activeEpoch,edit.id)
        if (observed!=null) {
            if (HistoryRules.matches(observed,f.origin,f.push,f.attempt,result)) {
                persistReceipt(db,"receipts",edit.id,result)
            } else {
                rememberResponse(db,edit.id,result)
                block(db,edit,EditReason.CONTRADICTION)
            }
            return@access EditResult.Ok(Unit)
        }
        if (!result.matchesSubmission(f.push.mutation)) {
            if (ticket.attempt == f.attempt && edit.state == EditState.RELEASED) block(db,edit,EditReason.UNKNOWN_REPLY)
            return@access EditResult.Invalid
        }
        val remote = installed(db, cp, edit.entity)
        val accepted = if (result.status == HighlightReceiptStatus.APPLIED) {
            HighlightRecordEvent(HighlightRecord(edit.entity, result.generation, result.revision, result.sequence,
                f.push.mutation.deleted, f.push.mutation.value), f.origin, f.push.operation)
        } else null
        // Within one epoch, a new result must follow the frozen read boundary and its accepted predecessor.
        val predecessor = if (edit.version == 1L) null else load(db, "entity=? AND version=?", edit.entity, (edit.version - 1).toString())
        val predecessorSequence = predecessor?.let { evidence(db, it).applied?.sequence } ?: 0
        val safe = accepted != null && edit.state == EditState.RELEASED && activeGate(db) == null &&
            supportsApplied(db, cp, edit, f, remote, accepted, maxOf(ticket.checkpoint.tailSequence ?: 0, predecessorSequence)) &&
            reserveReceiptPosition(db,checkNotNull(cp.activeEpoch),result.sequence,edit.id)
        persistReceipt(db, "receipts", edit.id, result)
        db.execSQL("UPDATE outbox SET runnable=0 WHERE intent=?", arrayOf(edit.id))
        if (result.status == HighlightReceiptStatus.CONFLICT || !safe) {
            block(db, edit, if (result.status == HighlightReceiptStatus.CONFLICT) EditReason.CONFLICT else edit.reason ?: EditReason.HISTORY)
        } else {
            db.execSQL("UPDATE intents SET state='ACCEPTED',reason=NULL WHERE id=?", arrayOf(edit.id))
            val next = load(db, "entity=? AND predecessor=?", edit.entity, edit.version.toString())
            if (next?.state == EditState.WAITING) releaseSuccessor(db, cp, edit, next)
        }
        EditResult.Ok(Unit)
    }

    fun recordFailure(ticket: SendTicket, cause: HighlightFailure) = recordFailure(ticket, when (cause.kind) {
        HighlightFailureKind.AUTHORIZATION_CHANGED -> EditReason.AUTHORIZATION
        HighlightFailureKind.PERMISSION_DENIED -> EditReason.PERMISSION
        HighlightFailureKind.UNAVAILABLE -> EditReason.UNAVAILABLE
        HighlightFailureKind.RETRY_LATER -> EditReason.NETWORK
        HighlightFailureKind.RESNAPSHOT_REQUIRED -> EditReason.RESNAPSHOT
        HighlightFailureKind.OPERATION_REUSED -> EditReason.OPERATION_REUSED
        HighlightFailureKind.UNSUPPORTED_DOMAIN -> EditReason.UNSUPPORTED_DOMAIN
        HighlightFailureKind.REPAIR_REQUEST -> EditReason.CORRECTION
        HighlightFailureKind.UNKNOWN_RESPONSE -> EditReason.UNKNOWN_REPLY
    })

    fun recordFailure(ticket: SendTicket, cause: EditReason): EditResult<Unit> = access { db, cp ->
        if (ticket.scope != scope) return@access EditResult.Stale
        val (edit, f) = submitted(db, ticket) ?: return@access EditResult.Invalid
        if (cp.activeEpoch != ticket.checkpoint.activeEpoch || cp.stagingEpoch != null || cp.tailCursor == null ||
            generation(db,cp) != f.push.mutation.generation) return@access EditResult.Stale
        if (receipt(db, edit, f) != null || f.attempt != ticket.attempt || edit.state != EditState.RELEASED)
            return@access EditResult.Stale
        if (edit.reason != null && edit.reason != EditReason.NETWORK) return@access EditResult.Stale
        if (cause.stream && cp!=ticket.checkpoint) return@access EditResult.Stale
        when {
            cause.stream -> {
                db.execSQL("INSERT OR IGNORE INTO exchange_gates(intent,origin,tenure,session_revision,reason) VALUES(?,?,?,?,?)",
                    arrayOf<Any>(edit.id, scope.origin, store.session.originTenure, scope.revision, cause.name))
                db.execSQL("UPDATE intents SET reason=? WHERE id=?", arrayOf<Any>(cause.name, edit.id))
                if (cause==EditReason.RESNAPSHOT) HighlightHistory.invalidateStream(db,cp,EditReason.HISTORY)
            }
            cause == EditReason.NETWORK -> db.execSQL("UPDATE intents SET reason=? WHERE id=?", arrayOf<Any>(cause.name, edit.id))
            cause in listOf(EditReason.OPERATION_REUSED, EditReason.CORRECTION, EditReason.UNKNOWN_REPLY) -> block(db, edit, cause)
            else -> return@access EditResult.Invalid
        }
        EditResult.Ok(Unit)
    }
}
private fun Cursor.value(index: Int) = if (isNull(index)) null else HighlightProtocol.decodeStoredValue(replicaBlob(index))
