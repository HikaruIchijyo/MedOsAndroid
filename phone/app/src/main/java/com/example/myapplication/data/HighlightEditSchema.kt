package com.example.myapplication.data

import android.database.sqlite.SQLiteDatabase

internal object HighlightEditSchema {
    private const val safe = HIGHLIGHT_SAFE_INTEGER
    private val states = EditState.entries.joinToString(",") { "'${it.name}'" }
    private val reasons = EditReason.entries.joinToString(",") { "'${it.name}'" }
    private fun positive(column: String) = "$column INTEGER NOT NULL CHECK(typeof($column)='integer' AND $column BETWEEN 1 AND $safe)"
    private fun number(column: String) = "$column INTEGER NOT NULL CHECK(typeof($column)='integer' AND $column BETWEEN 0 AND $safe)"
    private fun optional(column: String, min: Int) =
        "$column INTEGER CHECK($column IS NULL OR (typeof($column)='integer' AND $column BETWEEN $min AND $safe))"
    private fun blob(column: String) =
        "$column BLOB CHECK($column IS NULL OR (typeof($column)='blob' AND length($column) BETWEEN 1 AND ${HighlightProtocol.MAX_PUSH_BYTES}))"
    private val receiptFields = """status TEXT NOT NULL CHECK(status IN ('APPLIED','CONFLICT')),
        ${positive("sequence")}, ${positive("generation")}, ${number("revision")},
        duplicate INTEGER NOT NULL CHECK(duplicate IN (0,1)),
        CHECK((status='APPLIED' AND revision BETWEEN 1 AND sequence) OR (status='CONFLICT' AND revision<sequence))"""
    val ddl = linkedMapOf(
        "origin_binding" to "CREATE TABLE origin_binding (id INTEGER PRIMARY KEY CHECK(id=1), tenure TEXT NOT NULL)",
        "intents" to """CREATE TABLE intents (
            id INTEGER PRIMARY KEY, entity TEXT NOT NULL, ${positive("version")}, article TEXT NOT NULL,
            ${optional("predecessor",1)}, head INTEGER NOT NULL CHECK(head IN (0,1)),
            epoch TEXT, ${optional("generation",1)}, ${optional("revision",0)}, ${optional("sequence",1)},
            prior_origin TEXT, prior_operation TEXT, ${blob("prior_value")}, ${blob("desired")},
            state TEXT NOT NULL CHECK(state IN ($states)), reason TEXT CHECK(reason IN ($reasons)),
            UNIQUE(entity,version), FOREIGN KEY(entity,predecessor) REFERENCES intents(entity,version),
            CHECK((version=1 AND predecessor IS NULL) OR (predecessor IS NOT NULL AND predecessor=version-1)),
            CHECK((epoch IS NULL)=(generation IS NULL) AND (epoch IS NULL)=(revision IS NULL)),
            CHECK((sequence IS NULL)=(prior_origin IS NULL) AND (sequence IS NULL)=(prior_operation IS NULL)),
            CHECK((coalesce(revision,0)=0)=(sequence IS NULL) AND (sequence IS NOT NULL OR prior_value IS NULL)))""",
        "intent_head" to "CREATE UNIQUE INDEX intent_head ON intents(entity) WHERE head=1",
        "intent_article" to "CREATE INDEX intent_article ON intents(article,entity)",
        "intent_accepted" to "CREATE INDEX intent_accepted ON intents(entity,version DESC) WHERE state='ACCEPTED'",
        "intent_successor" to "CREATE INDEX intent_successor ON intents(entity,predecessor)",
        "intent_issues" to "CREATE INDEX intent_issues ON intents(id) WHERE reason IS NOT NULL",
        "outbox" to """CREATE TABLE outbox (
            intent INTEGER PRIMARY KEY REFERENCES intents(id), origin TEXT NOT NULL, operation TEXT NOT NULL,
            ${positive("generation")}, ${number("base")}, ${blob("bytes")} NOT NULL,
            ${number("attempt")}, runnable INTEGER NOT NULL CHECK(runnable IN (0,1)),
            digest BLOB NOT NULL CHECK(typeof(digest)='blob' AND length(digest)=32), UNIQUE(origin,operation))""",
        "outbox_eligible" to "CREATE INDEX outbox_eligible ON outbox(origin,intent) WHERE runnable=1",
        "outbox_automatic" to "CREATE INDEX outbox_automatic ON outbox(origin,intent) WHERE runnable=1 AND attempt<3",
        "dispatches" to """CREATE TABLE dispatches (intent INTEGER NOT NULL REFERENCES outbox(intent),
            ${positive("attempt")}, ${number("session_revision")}, epoch TEXT NOT NULL, ${number("checkpoint_version")},
            tail_cursor TEXT NOT NULL, ${number("tail_sequence")},
            PRIMARY KEY(intent,attempt))""",
        "receipts" to "CREATE TABLE receipts (intent INTEGER PRIMARY KEY REFERENCES outbox(intent), $receiptFields)",
        "contradictions" to """CREATE TABLE contradictions (intent INTEGER NOT NULL REFERENCES receipts(intent), $receiptFields,
            PRIMARY KEY(intent,status,sequence,generation,revision))""",
        "exchange_gates" to """CREATE TABLE exchange_gates (intent INTEGER NOT NULL REFERENCES outbox(intent),
            origin TEXT NOT NULL, tenure TEXT NOT NULL, ${number("session_revision")}, reason TEXT NOT NULL CHECK(reason IN ($reasons)),
            PRIMARY KEY(origin,tenure,reason,intent,session_revision))""",
    )
    val ownership = listOf("intents", "outbox", "dispatches", "receipts", "contradictions", "exchange_gates")

    fun suspend(db: SQLiteDatabase, reason: EditReason) {
        db.execSQL("""UPDATE intents SET state='REVIEW', reason=?
            WHERE state IN ('PREPARED','RELEASED','WAITING','ACCEPTED')""", arrayOf(reason.name))
        db.execSQL("UPDATE outbox SET runnable=0 WHERE runnable=1")
    }
}
