package com.example.myapplication.data

import android.database.sqlite.SQLiteDatabase

/** The v1/v2 objects stay byte-for-byte valid. All new tables are additive. */
internal object HighlightHistorySchema {
    private fun number(c: String, min: Int = 0) =
        "$c INTEGER NOT NULL CHECK(typeof($c)='integer' AND $c BETWEEN $min AND $HIGHLIGHT_SAFE_INTEGER)"
    private fun optional(c: String) =
        "$c INTEGER CHECK($c IS NULL OR (typeof($c)='integer' AND $c BETWEEN 0 AND $HIGHLIGHT_SAFE_INTEGER))"
    private fun token(c: String) = "$c TEXT CHECK($c IS NULL OR (typeof($c)='text' AND length($c) BETWEEN 1 AND 2048))"
    val guardObjects = linkedMapOf(
        "cursor_roles" to """CREATE TABLE cursor_roles(token TEXT PRIMARY KEY NOT NULL, role TEXT NOT NULL,
            position TEXT NOT NULL, CHECK(role IN ('SNAPSHOT','CONFLICT','TAIL')))""",
        "receipt_positions" to """CREATE TABLE receipt_positions(epoch TEXT NOT NULL REFERENCES epochs(epoch),
            sequence INTEGER NOT NULL, intent INTEGER NOT NULL REFERENCES intents(id), PRIMARY KEY(epoch,sequence))""",
        "released_by_entity" to "CREATE INDEX released_by_entity ON intents(entity,id) WHERE state='RELEASED'",
        "issue_by_intent" to "CREATE INDEX issue_by_intent ON history_issues(intent,epoch,closed)",
    )
    val ddl = linkedMapOf(
        "epoch_view" to """CREATE TABLE epoch_view(epoch TEXT PRIMARY KEY REFERENCES epochs(epoch),
            ${number("generation",1)}, ${number("sequence")}, retired INTEGER NOT NULL CHECK(retired IN (0,1)))""",
        "history_state" to """CREATE TABLE history_state(id INTEGER PRIMARY KEY CHECK(id=1), ${number("version")},
            scan_done INTEGER NOT NULL CHECK(scan_done IN (0,1)), ${token("continuation")}, ${number("last_conflict")},
            ${number("ack_version")}, ${token("pending")}, ${optional("target")}, ${optional("confirmed")},
            ${number("reconciled")}, ${number("work_end")}, caught_up INTEGER NOT NULL CHECK(caught_up IN (0,1)), recovering INTEGER NOT NULL CHECK(recovering IN (0,1)),
            fence TEXT CHECK(fence IN ('HISTORY','OLD_ORIGIN','CONTRADICTION')),
            CHECK((pending IS NULL)=(target IS NULL)), CHECK(scan_done=1 OR pending IS NULL))""",
        "history_facts" to """CREATE TABLE history_facts(id INTEGER PRIMARY KEY,
            digest BLOB NOT NULL UNIQUE CHECK(typeof(digest)='blob' AND length(digest)=32),
            payload BLOB NOT NULL CHECK(typeof(payload)='blob' AND length(payload) BETWEEN 1 AND ${HighlightProtocol.MAX_PUSH_BYTES}))""",
        "history_seen" to """CREATE TABLE history_seen(epoch TEXT NOT NULL REFERENCES epochs(epoch),
            ${number("sequence",1)}, origin TEXT NOT NULL, operation TEXT NOT NULL,
            fact INTEGER NOT NULL REFERENCES history_facts(id), PRIMARY KEY(epoch,sequence), UNIQUE(epoch,origin,operation))""",
        "record_heads" to """CREATE TABLE record_heads(epoch TEXT NOT NULL REFERENCES epochs(epoch), ${number("generation",1)},
            entity TEXT NOT NULL, article TEXT, fact INTEGER REFERENCES history_facts(id), PRIMARY KEY(epoch,generation,entity))""",
        "head_article" to "CREATE INDEX head_article ON record_heads(epoch,generation,article,entity)",
        "history_matches" to """CREATE TABLE history_matches(epoch TEXT NOT NULL REFERENCES epochs(epoch), intent INTEGER NOT NULL REFERENCES outbox(intent),
            fact INTEGER NOT NULL REFERENCES history_facts(id), PRIMARY KEY(epoch,intent))""",
        "history_issues" to """CREATE TABLE history_issues(id INTEGER PRIMARY KEY, fact INTEGER REFERENCES history_facts(id),
            intent INTEGER REFERENCES intents(id), entity TEXT NOT NULL, epoch TEXT REFERENCES epochs(epoch),
            closed INTEGER NOT NULL DEFAULT 0 CHECK(closed IN (0,1)), CHECK(fact IS NOT NULL OR intent IS NOT NULL), UNIQUE(fact,entity))""",
        "open_history" to "CREATE INDEX open_history ON history_issues(id) WHERE closed=0",
        "intent_issue" to "CREATE UNIQUE INDEX intent_issue ON history_issues(intent,epoch) WHERE fact IS NULL",
        "match_intent" to "CREATE INDEX match_intent ON history_matches(intent,epoch)",
        "history_responses" to """CREATE TABLE history_responses(intent INTEGER NOT NULL REFERENCES intents(id),
            status TEXT NOT NULL, ${number("sequence",1)}, ${number("generation",1)}, ${number("revision")},
            PRIMARY KEY(intent,status,sequence,generation,revision))""",
        "history_choices" to """CREATE TABLE history_choices(issue INTEGER PRIMARY KEY REFERENCES history_issues(id),
            epoch TEXT NOT NULL REFERENCES epochs(epoch), ${number("checkpoint")}, choice TEXT NOT NULL,
            replacement INTEGER REFERENCES intents(id))""",
        "explicit_bases" to """CREATE TABLE explicit_bases(intent INTEGER PRIMARY KEY REFERENCES intents(id),
            epoch TEXT NOT NULL REFERENCES epochs(epoch), tenure TEXT NOT NULL, issue INTEGER REFERENCES history_choices(issue),
            entity TEXT NOT NULL, ${number("version",1)}, UNIQUE(entity,version), FOREIGN KEY(entity,version) REFERENCES intents(entity,version))""",
        "chain_fences" to """CREATE TABLE chain_fences(entity TEXT NOT NULL, ${number("first_version",1)},
            ${number("last_version",1)}, reason TEXT NOT NULL, PRIMARY KEY(entity,first_version))""",
        "retired_intents" to "CREATE TABLE retired_intents(intent INTEGER PRIMARY KEY REFERENCES intents(id))",
        "local_issues" to "CREATE TABLE local_issues(intent INTEGER PRIMARY KEY REFERENCES intents(id))",
        "active_intents" to "CREATE TABLE active_intents(intent INTEGER PRIMARY KEY REFERENCES intents(id))",
        "b3b3_insert_edit" to """CREATE TRIGGER b3b3_insert_edit AFTER INSERT ON intents BEGIN
            INSERT INTO active_intents VALUES(NEW.id);
            INSERT INTO local_issues SELECT NEW.id WHERE NEW.reason IS NOT NULL; END""",
        "b3b3_issue_reason" to """CREATE TRIGGER b3b3_issue_reason AFTER UPDATE OF reason ON intents BEGIN
            DELETE FROM local_issues WHERE intent=NEW.id;
            INSERT INTO local_issues SELECT NEW.id WHERE NEW.reason IS NOT NULL AND
                EXISTS(SELECT 1 FROM active_intents WHERE intent=NEW.id); END""",
        "b3b3_retire_edit" to """CREATE TRIGGER b3b3_retire_edit AFTER INSERT ON retired_intents BEGIN
            DELETE FROM active_intents WHERE intent=NEW.intent; DELETE FROM local_issues WHERE intent=NEW.intent; END""",
    ) + guardObjects
    fun bindCursor(db: SQLiteDatabase, token: String, role: String, position: String) {
        db.execSQL("INSERT OR IGNORE INTO cursor_roles VALUES(?,?,?)", arrayOf(token,role,position))
        if (db.historyLong("SELECT 1 FROM cursor_roles WHERE token=? AND role=? AND position=?",token,role,position)==null)
            throw HistoryMismatch()
    }

    fun importGuards(db: SQLiteDatabase, cp: HighlightCheckpoint) {
        cp.snapshotCursor?.let {
            val last = db.rawQuery("SELECT last_entity FROM epochs WHERE epoch=?", arrayOf(cp.stagingEpoch)).use { row ->
                check(row.moveToFirst())
                row.replicaOptionalText(0)
            }
            bindCursor(db,it,"SNAPSHOT",last.orEmpty())
        }
        cp.tailCursor?.let { bindCursor(db,it,"TAIL",checkNotNull(cp.tailSequence).toString()) }
        db.execSQL("""INSERT OR IGNORE INTO receipt_positions SELECT i.epoch,r.sequence,i.id FROM receipts r
            JOIN intents i ON i.id=r.intent WHERE i.state='ACCEPTED' AND r.status='APPLIED' AND i.epoch IS NOT NULL ORDER BY i.id""")
    }
    val ownership = listOf("history_facts","history_issues","history_choices")
    fun verify(db: SQLiteDatabase, cp: HighlightCheckpoint) {
        db.rawQuery("""SELECT version,scan_done,continuation,last_conflict,ack_version,pending,target,confirmed,
            reconciled,work_end,caught_up,recovering,fence FROM history_state WHERE id=1""", null).use { row ->
            check(row.moveToFirst())
            for (i in listOf(0, 3, 4, 8, 9)) highlightNumber(row.replicaLong(i))
            for (i in listOf(1, 10, 11)) check(row.replicaLong(i) in 0L..1L)
            val complete = row.replicaLong(1) == 1L
            val scan = row.replicaOptionalText(2)?.let { highlightText(it, 2048, true) }
            val pending = row.replicaOptionalText(5)?.let { highlightText(it, 2048, true) }
            val target = row.replicaOptionalLong(6)
            val confirmed = row.replicaOptionalLong(7)
            check(!complete || scan != null)
            check(scan != null || row.replicaLong(3) == 0L)
            check(row.replicaLong(8) <= row.replicaLong(9))
            check((pending == null) == (target == null))
            if (cp.tailCursor == null || cp.stagingEpoch != null) check(!complete && scan == null && pending == null && confirmed == null)
            if (pending != null) check(complete && cp.tailCursor == pending && target == cp.tailSequence)
            if (confirmed != null) check(complete && confirmed in 0..checkNotNull(cp.tailSequence) && (target == null || target>confirmed))
            val fence = row.replicaOptionalText(12)
            check(fence == null || fence in listOf("OLD_ORIGIN","HISTORY","CONTRADICTION"))
        }
        for (epoch in listOfNotNull(cp.activeEpoch, cp.stagingEpoch)) {
            check(db.historyLong("SELECT 1 FROM epoch_view WHERE epoch=? AND retired=0", epoch) == 1L)
        }
    }

    fun initialize(db: SQLiteDatabase) {
        db.execSQL("INSERT INTO history_state VALUES(1,0,0,NULL,0,0,NULL,NULL,NULL,0,0,0,0,NULL)")
    }
    fun importV2(db: SQLiteDatabase) {
        ddl.values.forEach(db::execSQL)
        initialize(db)
        db.execSQL("INSERT INTO active_intents SELECT id FROM intents")
        db.execSQL("INSERT INTO local_issues SELECT id FROM intents WHERE reason IS NOT NULL")
        db.execSQL("INSERT INTO epoch_view SELECT epoch,coalesce(generation,1),coalesce(watermark,0),0 FROM epochs")
        db.execSQL("INSERT INTO record_heads SELECT epoch,generation,entity,document_id,NULL FROM records")
        // v2 has no tail event ledger to establish a frontier beyond the frozen snapshot.
        db.execSQL("""UPDATE stream_state SET version=version+1,tail_cursor=NULL,tail_sequence=NULL
            WHERE tail_sequence>(SELECT e.watermark FROM epochs e JOIN replica_meta m ON e.epoch=m.active_epoch)""")
    }
    fun invalidate(db: SQLiteDatabase, reason: EditReason) {
        db.execSQL("""UPDATE history_state SET version=version+1,scan_done=0,continuation=NULL,last_conflict=0,
            ack_version=ack_version+1,pending=NULL,target=NULL,confirmed=NULL,reconciled=0,
            work_end=coalesce((SELECT max(id) FROM intents),0),caught_up=0,
            recovering=CASE WHEN (SELECT active_epoch FROM replica_meta) IS NOT NULL THEN 1 ELSE recovering END,
            fence=CASE WHEN fence='OLD_ORIGIN' AND ?='HISTORY' THEN fence ELSE ? END WHERE id=1""",
            arrayOf(reason.name, reason.name))
    }
}

internal fun SQLiteDatabase.historyLong(sql: String, vararg args: String): Long? =
    rawQuery(sql, args).use { if (it.moveToFirst()) it.replicaOptionalLong(0) else null }

internal object HighlightInstalled {
    fun generation(db: SQLiteDatabase, cp: HighlightCheckpoint) = cp.activeEpoch?.let {
        checkNotNull(db.historyLong("SELECT generation FROM epoch_view WHERE epoch=?", it))
    }
    fun get(db: SQLiteDatabase, cp: HighlightCheckpoint, entity: String): HighlightRecordEvent? {
        val epoch = cp.activeEpoch ?: return null
        val gen = checkNotNull(generation(db, cp))
        val fact = db.rawQuery("""SELECT h.fact,v.sequence FROM record_heads h JOIN epoch_view v ON h.epoch=v.epoch
            WHERE h.epoch=? AND h.generation=? AND h.entity=?""", arrayOf(epoch, gen.toString(), entity)).use {
            if (!it.moveToFirst()) return null
            it.replicaOptionalLong(0) to it.replicaLong(1)
        }
        if (fact.first != null) {
            val event = readFact(db, checkNotNull(fact.first)) as HighlightRecordEvent
            check(event.generation == gen && event.sequence <= fact.second && event.record.entityId == entity)
            return event
        }
        return db.rawQuery("""SELECT r.entity,r.generation,r.revision,r.sequence,r.deleted,r.document_id,r.value,
            r.origin,r.operation,e.generation,e.watermark FROM records r JOIN epochs e ON r.epoch=e.epoch
            WHERE r.epoch=? AND r.entity=?""", arrayOf(epoch, entity)).use {
            check(it.moveToFirst())
            readInstalled(it, it.replicaLong(9), it.replicaLong(10)).also { row -> check(row.generation == gen) }
        }
    }

    fun readFact(db: SQLiteDatabase, id: Long): HighlightEvent =
        db.rawQuery("SELECT digest,payload FROM history_facts WHERE id=?", arrayOf(id.toString())).use {
            check(it.moveToFirst())
            val bytes = it.replicaBlob(1)
            check(it.replicaBlob(0).contentEquals(digest(bytes)))
            HighlightProtocol.decodeStoredEvent(bytes)
        }

    fun digest(bytes: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
}
