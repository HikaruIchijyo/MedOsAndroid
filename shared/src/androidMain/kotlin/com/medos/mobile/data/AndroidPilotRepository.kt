package com.medos.mobile.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Android implementation of the Phase 2 pilot repository.
 *
 * The bundled `pilot.db` is copied to the app's private files directory on first launch and
 * opened read-only. FTS5 is the primary search path; a single LIKE query is the only fallback.
 */
class AndroidPilotRepository(context: Context) : PilotRepository {
    private val db: SQLiteDatabase

    init {
        val target = File(context.filesDir, "pilot.db")
        if (!target.exists()) {
            context.assets.open("pilot.db").use { input -> target.outputStream().use { out -> input.copyTo(out) } }
        }
        db = SQLiteDatabase.openDatabase(target.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    }

    override fun glossaryCount(): Int = db.rawQuery("SELECT count(*) FROM glossary", null).use { c ->
        if (c.moveToFirst()) c.getInt(0) else 0
    }

    override fun searchGlossary(query: String): List<GlossaryEntry> {
        val q = query.trim()
        if (q.isEmpty()) return allGlossary()

        val out = mutableListOf<GlossaryEntry>()
        // Only letters/digits reach FTS5; prefix matching makes partial typing useful.
        val ftsQuery = q.split(Regex("\\s+"))
            .map { token -> token.filter { it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
            .joinToString(" ") { "$it*" }
        if (ftsQuery.isNotEmpty()) {
            runCatching {
                db.rawQuery(
                    "SELECT g.term, g.definition FROM glossary_fts f " +
                        "JOIN glossary g ON g.rowid = f.rowid " +
                        "WHERE glossary_fts MATCH ? ORDER BY g.term",
                    arrayOf(ftsQuery),
                ).use { c ->
                    while (c.moveToNext()) out += GlossaryEntry(c.getString(0), c.getString(1))
                }
            }
        }
        if (out.isEmpty()) {
            val like = "%$q%"
            db.rawQuery(
                "SELECT term, definition FROM glossary " +
                    "WHERE term LIKE ? OR definition LIKE ? ORDER BY term",
                arrayOf(like, like),
            ).use { c ->
                while (c.moveToNext()) out += GlossaryEntry(c.getString(0), c.getString(1))
            }
        }
        return out
    }

    override fun document(id: String): ReaderDocument? {
        db.rawQuery("SELECT id, title, subtitle FROM documents WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            val docId = c.getString(0)
            val title = c.getString(1)
            val subtitle = c.getString(2)
            val sections = mutableListOf<ReaderSection>()
            db.rawQuery(
                "SELECT heading, body FROM document_sections WHERE doc_id = ? ORDER BY ord",
                arrayOf(docId),
            ).use { s ->
                while (s.moveToNext()) sections += ReaderSection(s.getString(0), s.getString(1))
            }
            return ReaderDocument(docId, title, subtitle, sections)
        }
    }

    private fun allGlossary(): List<GlossaryEntry> = db.rawQuery(
        "SELECT term, definition FROM glossary ORDER BY term", null,
    ).use { c ->
        val out = mutableListOf<GlossaryEntry>()
        while (c.moveToNext()) out += GlossaryEntry(c.getString(0), c.getString(1))
        out
    }
}
