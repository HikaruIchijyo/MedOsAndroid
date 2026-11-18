package com.medos.mobile.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest

/** Fingerprint the bundled DB so an upgraded install replaces an old-schema copy in filesDir. */
private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

/**
 * Android implementation of the Phase 2 pilot repository.
 *
 * The bundled `pilot.db` is copied to the app's private files directory and opened read-only.
 * The copy is refreshed whenever the bundled bytes change, so an upgrade cannot leave an
 * old-schema DB behind. Glossary search uses FTS5 with a single LIKE fallback; cross-content
 * search queries the real drug and glossary tables.
 */
class AndroidPilotRepository(context: Context) : PilotRepository {
    private val db: SQLiteDatabase
    private var fingerprint: String = ""
    private var sizeBytes: Long = 0L

    init {
        val target = File(context.filesDir, "pilot.db")
        val bundled = context.assets.open("pilot.db").use { it.readBytes() }
        fingerprint = sha256(bundled)
        sizeBytes = bundled.size.toLong()
        // The pilot schema changes between releases (e.g. drug tables were added in Phase 5).
        // A copy-once check would leave an old DB behind and crash the dose screen with
        // "no such table: drugs". Recopy whenever the bundled bytes differ from the on-device copy.
        val fresh = target.exists() && runCatching { sha256(target.readBytes()) == sha256(bundled) }.getOrDefault(false)
        if (!fresh) {
            // Remove any journal sidecars so SQLite cannot replay state from the old DB.
            File(target.absolutePath + "-wal").delete()
            File(target.absolutePath + "-shm").delete()
            target.writeBytes(bundled)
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

    /** Map the bundled real drug subset (built by tools/build_pilot_db.py) into dose models. */
    override fun realDrugs(): List<RealDrug> = runCatching { loadDrugs() }.getOrElse { emptyList() }

    private fun loadDrugs(): List<RealDrug> {
        val out = mutableListOf<RealDrug>()
        db.rawQuery(
            "SELECT drug_id, generic_name, COALESCE(drug_class,'') FROM drugs ORDER BY generic_name", null,
        ).use { cd ->
            while (cd.moveToNext()) {
                val id = cd.getInt(0)
                val name = cd.getString(1)
                val drugClass = cd.getString(2)

                val rules = mutableListOf<RealDoseRule>()
                db.rawQuery(
                    "SELECT i.indication_text, r.fixed_dose_low, r.mg_per_kg_low, r.mg_per_kg_high, " +
                        "COALESCE(r.dose_unit,'mg'), r.dose_basis, r.divisions_per_day, r.frequency_code, " +
                        "r.max_mg_per_day, r.max_mg_per_dose, r.max_mg_per_kg_day, r.max_mg_per_kg_dose, " +
                        "r.min_age_years, r.max_age_years, r.max_weight_kg, r.route, r.population, " +
                        "COALESCE(r.review_status,'unreviewed'), COALESCE(r.rx_ready,0), r.source_name " +
                        "FROM drug_dosing_rules r LEFT JOIN drug_indications i ON i.id = r.indication_id " +
                        "WHERE r.drug_id = ? ORDER BY (COALESCE(r.rx_ready,0)=1) DESC, r.id",
                    arrayOf(id.toString()),
                ).use { c ->
                    while (c.moveToNext()) rules += RealDoseRule(
                        indication = c.getString(0) ?: "General",
                        fixedMg = if (c.isNull(1)) null else c.getDouble(1),
                        perKgLowMg = if (c.isNull(2)) null else c.getDouble(2),
                        perKgHighMg = if (c.isNull(3)) null else c.getDouble(3),
                        doseUnit = c.getString(4) ?: "mg",
                        doseBasis = c.getString(5),
                        divisionsPerDay = if (c.isNull(6)) null else c.getDouble(6),
                        frequencyCode = c.getString(7),
                        maxPerDayMg = if (c.isNull(8)) null else c.getDouble(8),
                        maxPerDoseMg = if (c.isNull(9)) null else c.getDouble(9),
                        maxPerKgDayMg = if (c.isNull(10)) null else c.getDouble(10),
                        maxPerKgDoseMg = if (c.isNull(11)) null else c.getDouble(11),
                        minAgeYears = if (c.isNull(12)) null else c.getDouble(12),
                        maxAgeYears = if (c.isNull(13)) null else c.getDouble(13),
                        maxWeightKg = if (c.isNull(14)) null else c.getDouble(14),
                        route = c.getString(15),
                        population = c.getString(16) ?: "adult",
                        reviewStatus = c.getString(17) ?: "unreviewed",
                        rxReady = c.getInt(18) == 1,
                        sourceName = c.getString(19),
                    )
                }

                val renal = mutableListOf<RealRenalAdjust>()
                db.rawQuery(
                    "SELECT crcl_min, crcl_max, adjustment_factor, COALESCE(adjustment_text,'') " +
                        "FROM drug_renal_adjust WHERE drug_id = ? ORDER BY id", arrayOf(id.toString()),
                ).use { c ->
                    while (c.moveToNext()) renal += RealRenalAdjust(
                        crclMin = if (c.isNull(0)) null else c.getDouble(0),
                        crclMax = if (c.isNull(1)) null else c.getDouble(1),
                        factor = if (c.isNull(2)) null else c.getDouble(2),
                        text = c.getString(3),
                    )
                }

                val interactions = mutableListOf<String>()
                db.rawQuery(
                    "SELECT COALESCE(interacting_name,''), COALESCE(severity,''), COALESCE(mechanism,'') " +
                        "FROM drug_interactions_quick WHERE drug_id = ? ORDER BY id", arrayOf(id.toString()),
                ).use { c ->
                    while (c.moveToNext()) {
                        val who = c.getString(0)
                        val sev = c.getString(1)
                        val mech = c.getString(2)
                        interactions += if (mech.isNotBlank()) "$who ($sev): $mech" else "$who ($sev)"
                    }
                }

                out += RealDrug(id, name, drugClass, rules, renal, interactions, "drug_reference.sqlite")
            }
        }
        return out
    }

    /** Real search across the bundled drug and glossary tables (Phase 5). */
    override fun search(query: String): List<PilotSearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val like = "%$q%"
        return runCatching {
            val out = mutableListOf<PilotSearchHit>()
            db.rawQuery(
                "SELECT generic_name, COALESCE(drug_class,'') FROM drugs " +
                    "WHERE generic_name LIKE ? OR COALESCE(drug_class,'') LIKE ? " +
                    "ORDER BY generic_name LIMIT 100",
                arrayOf(like, like),
            ).use { c ->
                while (c.moveToNext()) out += PilotSearchHit(
                    c.getString(0), "Drug", c.getString(1), Source.Drugs, "drug",
                )
            }
            db.rawQuery(
                "SELECT term, definition FROM glossary WHERE term LIKE ? OR definition LIKE ? " +
                    "ORDER BY term LIMIT 100",
                arrayOf(like, like),
            ).use { c ->
                while (c.moveToNext()) out += PilotSearchHit(
                    c.getString(0), "Glossary", c.getString(1), Source.Glossary, "glossary",
                )
            }
            db.rawQuery(
                "SELECT q.id, q.subId, s.name, m.sourceId, q.question FROM quiz_questions q " +
                    "JOIN quiz_subjects s ON s.id = q.subId " +
                    "LEFT JOIN quiz_source_meta m ON m.qId = q.id " +
                    "WHERE q.question LIKE ? OR q.explanation LIKE ? ORDER BY q.id LIMIT 50",
                arrayOf(like, like),
            ).use { c ->
                while (c.moveToNext()) {
                    val snippet = quizDisplayText(c.getString(4)).take(150)
                    out += PilotSearchHit(
                        c.getString(3) ?: "Question ${c.getInt(0)}",
                        "Question · ${c.getString(2)}",
                        if (snippet.length == 150) "$snippet…" else snippet,
                        Source.QBank,
                        "question:${c.getInt(1)}:${c.getInt(0)}",
                    )
                }
            }
            out
        }.getOrElse { emptyList() }
    }

    /** Verbatim MKSAP subjects with the bundled-vs-whole-bank counts. */
    override fun quizSubjects(): List<QuizSubject> = runCatching {
        db.rawQuery(
            "SELECT s.id, s.name, s.count, " +
                "(SELECT count(*) FROM quiz_questions q WHERE q.subId = s.id) " +
                "FROM quiz_subjects s ORDER BY s.id", null,
        ).use { c ->
            val out = mutableListOf<QuizSubject>()
            while (c.moveToNext()) out += QuizSubject(c.getInt(0), c.getString(1), c.getInt(2), c.getInt(3))
            out
        }
    }.getOrElse { emptyList() }

    /** Complete verbatim questions for a subject, including answers, explanation and refs. */
    override fun quizQuestions(subjectId: Int): List<QuizQuestion> = runCatching {
        db.rawQuery(
            "SELECT q.id, q.subId, q.corrAns, q.question, q.explanation, " +
                "m.sourceId, m.sourceKind FROM quiz_questions q " +
                "LEFT JOIN quiz_source_meta m ON m.qId = q.id " +
                "WHERE q.subId = ? ORDER BY q.id", arrayOf(subjectId.toString()),
        ).use { c ->
            val out = mutableListOf<QuizQuestion>()
            while (c.moveToNext()) {
                val qid = c.getInt(0)
                val answers = db.rawQuery(
                    "SELECT answerId, answerText, correctPercentage FROM quiz_answers " +
                        "WHERE qId = ? ORDER BY answerId", arrayOf(qid.toString()),
                ).use { ac ->
                    val list = mutableListOf<QuizAnswer>()
                    while (ac.moveToNext()) list += QuizAnswer(
                        ac.getInt(0), quizDisplayText(ac.getString(1)),
                        if (ac.isNull(2)) null else ac.getInt(2),
                    )
                    list
                }
                val refs = db.rawQuery(
                    "SELECT refTitle, refLink FROM quiz_refs WHERE qId = ? ORDER BY id",
                    arrayOf(qid.toString()),
                ).use { rc ->
                    val list = mutableListOf<QuizRef>()
                    while (rc.moveToNext()) list += QuizRef(rc.getString(0), rc.getString(1))
                    list
                }
                out += QuizQuestion(
                    id = qid,
                    subjectId = c.getInt(1),
                    sourceId = c.getString(5),
                    sourceKind = c.getString(6),
                    prompt = quizDisplayText(c.getString(3)),
                    explanation = quizDisplayText(c.getString(4)),
                    correctAnswerId = c.getInt(2),
                    answers = answers,
                    refs = refs,
                )
            }
            out
        }
    }.getOrElse { emptyList() }

    /** All bundled reader documents (First Aid regions) with their verbatim sections. */
    override fun allDocuments(): List<ReaderDocument> = runCatching {
        db.rawQuery("SELECT id, title, subtitle FROM documents ORDER BY id", null).use { c ->
            val out = mutableListOf<ReaderDocument>()
            while (c.moveToNext()) {
                val docId = c.getString(0)
                val sections = mutableListOf<ReaderSection>()
                db.rawQuery(
                    "SELECT heading, body FROM document_sections WHERE doc_id = ? ORDER BY ord",
                    arrayOf(docId),
                ).use { s ->
                    while (s.moveToNext()) sections += ReaderSection(s.getString(0), s.getString(1))
                }
                out += ReaderDocument(docId, c.getString(1), c.getString(2), sections)
            }
            out
        }
    }.getOrElse { emptyList() }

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

    /** Live counts for the tables the self-tests and status view care about. */
    private fun tableCounts(): Map<String, Int> {
        val tables = listOf(
            "glossary", "glossary_fts", "documents", "document_sections", "drugs",
            "drug_dosing_rules", "quiz_subjects", "quiz_questions", "quiz_answers", "quiz_source_meta",
        )
        return tables.associateWith { t ->
            runCatching {
                db.rawQuery("SELECT count(*) FROM $t", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            }.getOrDefault(0)
        }
    }

    override fun dataStatus(): DataStatus = runCatching {
        val ledger = mutableListOf<ProvenanceRow>()
        db.rawQuery(
            "SELECT dataset, source_file, selector, rows, built_at FROM pilot_provenance ORDER BY dataset", null,
        ).use { c ->
            while (c.moveToNext()) ledger += ProvenanceRow(
                c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getString(4),
            )
        }
        val counts = tableCounts()
        DataStatus(fingerprint, ledger, counts, buildSelfTests(ledger, counts), sizeBytes)
    }.getOrElse { DataStatus(fingerprint, emptyList(), emptyMap(), emptyList()) }
}
