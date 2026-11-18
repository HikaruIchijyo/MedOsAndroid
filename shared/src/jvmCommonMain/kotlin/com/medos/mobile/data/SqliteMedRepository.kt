package com.medos.mobile.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.PackStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * The real repository: reads the packs the user installed, one SQLite file at a time.
 *
 * Every query below is a plain read of a pack's own tables. Nothing is generated, merged or
 * rewritten: a topic, a drug or a glossary entry is shown exactly as the source stored it, and a
 * screen whose pack is missing simply finds nothing.
 */
class SqliteMedRepository(private val store: PackStore) : MedRepository {

    private val driver = BundledSQLiteDriver()
    private val connections = mutableMapOf<String, SQLiteConnection>()

    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes

    // ───────────── connections ─────────────

    private fun db(pack: String, relPath: String): SQLiteConnection? = synchronized(connections) {
        val path = store.file(pack, relPath) ?: return null
        connections[path]?.let { return it }
        val connection = runCatching { driver.open(path) }.getOrNull() ?: return null
        connections[path] = connection
        connection
    }

    private fun utd() = db("uptodate", "data/uptodate/topics.sqlite")
    private fun indexes() = db("indexes", "data/global_search.sqlite")
    private fun glossaryDb() = db("indexes", "data/glossary.db")
    private fun drugsDb() = db("drug-core", "data/drug_reference.sqlite")

    private inline fun <T> SQLiteConnection.rows(sql: String, args: List<Any?> = emptyList(), block: (SQLiteStatement) -> T): T? {
        val statement = runCatching { prepare(sql) }.getOrNull() ?: return null
        try {
            args.forEachIndexed { i, a -> statement.bindValue(i + 1, a) }
            return block(statement)
        } finally {
            statement.close()
        }
    }

    private fun SQLiteStatement.bindValue(index: Int, value: Any?) {
        when (value) {
            null -> bindNull(index)
            is Int -> bindInt(index, value)
            is Long -> bindLong(index, value)
            is Double -> bindDouble(index, value)
            is Boolean -> bindInt(index, if (value) 1 else 0)
            else -> bindText(index, value.toString())
        }
    }

    private fun SQLiteStatement.textOrNull(i: Int): String? = if (isNull(i)) null else getText(i)
    private fun SQLiteStatement.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)
    private fun SQLiteStatement.doubleOrNull(i: Int): Double? = if (isNull(i)) null else getDouble(i)

    // ───────────── reader documents ─────────────

    private var docsCache: List<ReaderDocument>? = null

    override fun allDocuments(): List<ReaderDocument> {
        docsCache?.let { return it }
        val out = ArrayList<ReaderDocument>()
        utd()?.rows("SELECT id, title FROM topics ORDER BY title COLLATE NOCASE") { st ->
            while (st.step()) {
                out += ReaderDocument("utd:${st.getLong(0)}", st.getText(1), "UpToDate", emptyList())
            }
        }
        docsCache = out
        return out
    }

    override fun document(id: String): ReaderDocument? {
        val parts = id.split(':', limit = 2)
        if (parts.size != 2) return null
        return when (parts[0]) {
            "utd" -> utdTopic(parts[1].toLongOrNull() ?: return null)
            else -> null
        }
    }

    private fun utdTopic(topicId: Long): ReaderDocument? = utd()?.rows(
        """
        SELECT t.id, t.title, t.html, t.outline_html, d.html
          FROM topics t LEFT JOIN disclosures d ON d.id = t.disclosure_id
         WHERE t.id = ?
        """.trimIndent(), listOf(topicId),
    ) { st ->
        if (!st.step()) return@rows null
        val title = st.getText(1)
        val html = st.getText(2)
        val outline = st.textOrNull(3)
        val disclosure = st.textOrNull(4)
        val sections = ArrayList<ReaderSection>(8)
        htmlToSections(html).forEach { sections += it }
        if (!outline.isNullOrBlank()) {
            htmlToSections(outline, "Outline").forEach { sections += it }
        }
        if (!disclosure.isNullOrBlank()) {
            val text = htmlToText(disclosure)
            if (text.isNotBlank()) sections += ReaderSection("Disclosure", text)
        }
        ReaderDocument("utd:$topicId", title, "UpToDate", sections)
    }

    // ───────────── glossary ─────────────

    override fun glossaryCount(): Int =
        glossaryDb()?.rows("SELECT count(*) FROM glossary") { st -> if (st.step()) st.getLong(0).toInt() else 0 } ?: 0

    override fun searchGlossary(query: String): List<GlossaryEntry> {
        val db = glossaryDb() ?: return emptyList()
        val q = query.trim()
        if (q.isEmpty()) {
            return db.rows("SELECT term, definition FROM glossary ORDER BY lower(term) LIMIT 300") { st ->
                buildList { while (st.step()) add(GlossaryEntry(st.getText(0), st.getText(1))) }
            } ?: emptyList()
        }
        val match = ftsQuery(q) ?: return emptyList()
        val hits = db.rows(
            """
            SELECT g.term, g.definition
              FROM glossary_fts f JOIN glossary g ON g.rowid = f.rowid
             WHERE glossary_fts MATCH ?
             ORDER BY rank LIMIT 200
            """.trimIndent(), listOf(match),
        ) { st -> buildList { while (st.step()) add(GlossaryEntry(st.getText(0), st.getText(1))) } }
        if (!hits.isNullOrEmpty()) return hits
        return db.rows(
            "SELECT term, definition FROM glossary WHERE lower(term) LIKE ? ORDER BY lower(term) LIMIT 200",
            listOf("%" + q.lowercase() + "%"),
        ) { st -> buildList { while (st.step()) add(GlossaryEntry(st.getText(0), st.getText(1))) } } ?: emptyList()
    }

    // ───────────── cross-content search ─────────────

    override fun search(query: String): List<SearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val match = ftsQuery(q) ?: return emptyList()
        val out = ArrayList<SearchHit>()

        // Cross-source index, restricted to sources the app can open: a result that leads nowhere
        // is worse than none, and filtering afterwards would let unopenable hits hide the rest.
        indexes()?.rows(
            """
            SELECT e.source, e.kind, e.external_id, e.title, e.subtitle
              FROM entries_fts f JOIN entries e ON e.id = f.rowid
             WHERE entries_fts MATCH ? AND e.source IN ('utd', 'drugs')
             ORDER BY rank LIMIT 120
            """.trimIndent(), listOf(match),
        ) { st ->
            while (st.step()) {
                val source = st.getText(0)
                val route = routeFor(source, st.getText(1), st.getText(2))
                if (route.isNotBlank()) {
                    out += SearchHit(st.getText(3), kindLabel(source, st.getText(1)), st.getText(4), sourceFor(source), route)
                }
            }
        }

        // The glossary has its own index and its own screen; one hit per term, opening that term.
        glossaryDb()?.rows(
            """
            SELECT g.term, g.definition
              FROM glossary_fts f JOIN glossary g ON g.rowid = f.rowid
             WHERE glossary_fts MATCH ?
             ORDER BY rank LIMIT 40
            """.trimIndent(), listOf(match),
        ) { st ->
            while (st.step()) {
                val term = st.getText(0)
                out += SearchHit(
                    title = term,
                    kind = "Glossary term",
                    summary = st.getText(1).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(180),
                    source = Source.Glossary,
                    route = "glossary:$term",
                )
            }
        }
        return out
    }

    private fun routeFor(source: String, kind: String, externalId: String): String = when (source) {
        "utd" -> "reader:utd:$externalId"
        "drugs" -> "drug:$externalId"
        else -> ""
    }

    private fun sourceFor(source: String): Source = when (source) {
        "utd", "utdddx" -> Source.UpToDate
        "drugs" -> Source.Drugs
        "glossary" -> Source.Glossary
        "calc" -> Source.Calculators
        else -> Source.QBank
    }

    private fun kindLabel(source: String, kind: String): String = when (source) {
        "utd" -> "UpToDate topic"
        "drugs" -> "Drug"
        else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    // ───────────── drugs ─────────────

    private var drugsCache: List<RealDrug>? = null

    override fun realDrugs(): List<RealDrug> {
        drugsCache?.let { return it }
        val db = drugsDb() ?: return emptyList()

        val rules = HashMap<Int, MutableList<RealDoseRule>>()
        db.rows(
            """
            SELECT r.drug_id, COALESCE(i.indication_text, ''), r.fixed_dose_low, r.fixed_dose_high,
                   r.mg_per_kg_low, r.mg_per_kg_high, COALESCE(r.dose_unit, ''), r.dose_basis,
                   r.divisions_per_day, r.frequency_code, r.max_mg_per_day, r.max_mg_per_dose,
                   r.max_mg_per_kg_day, r.max_mg_per_kg_dose, r.min_age_years, r.max_age_years,
                   r.max_weight_kg, r.route, COALESCE(r.population, ''), COALESCE(r.review_status, ''),
                   COALESCE(r.rx_ready, 0), r.source_name, r.notes
              FROM drug_dosing_rules r
              LEFT JOIN drug_indications i ON i.id = r.indication_id
             ORDER BY r.drug_id, r.source_priority DESC, r.id
            """.trimIndent(),
        ) { st ->
            while (st.step()) {
                val drugId = st.getLong(0).toInt()
                val notes = st.textOrNull(22)
                val rule = RealDoseRule(
                    indication = st.getText(1).ifBlank { "Dosing instruction" },
                    fixedMg = st.doubleOrNull(2) ?: st.doubleOrNull(3),
                    perKgLowMg = st.doubleOrNull(4),
                    perKgHighMg = st.doubleOrNull(5),
                    doseUnit = st.getText(6).ifBlank { "mg" },
                    doseBasis = st.textOrNull(7),
                    divisionsPerDay = st.doubleOrNull(8),
                    frequencyCode = st.textOrNull(9),
                    maxPerDayMg = st.doubleOrNull(10),
                    maxPerDoseMg = st.doubleOrNull(11),
                    maxPerKgDayMg = st.doubleOrNull(12),
                    maxPerKgDoseMg = st.doubleOrNull(13),
                    minAgeYears = st.doubleOrNull(14),
                    maxAgeYears = st.doubleOrNull(15),
                    maxWeightKg = st.doubleOrNull(16),
                    route = st.textOrNull(17),
                    population = st.getText(18),
                    reviewStatus = st.getText(19),
                    rxReady = st.getLong(20) != 0L,
                    sourceName = st.textOrNull(21),
                    fixedHighMg = st.doubleOrNull(3),
                    notes = notes,
                )
                rules.getOrPut(drugId) { ArrayList() } += rule
            }
        }

        val renal = HashMap<Int, MutableList<RealRenalAdjust>>()
        db.rows(
            """
            SELECT drug_id, crcl_min, crcl_max, adjustment_factor, adjustment_text
              FROM drug_renal_adjust
             WHERE adjustment_text IS NOT NULL AND adjustment_text <> ''
             ORDER BY drug_id, id
            """.trimIndent(),
        ) { st ->
            while (st.step()) {
                val drugId = st.getLong(0).toInt()
                renal.getOrPut(drugId) { ArrayList() } += RealRenalAdjust(
                    crclMin = st.doubleOrNull(1),
                    crclMax = st.doubleOrNull(2),
                    factor = st.doubleOrNull(3),
                    text = st.getText(4),
                )
            }
        }

        val interactions = HashMap<Int, MutableList<String>>()
        db.rows(
            """
            SELECT drug_id, interacting_name, COALESCE(severity, ''), mechanism
              FROM drug_interactions_quick
             ORDER BY drug_id, severity, id
            """.trimIndent(),
        ) { st ->
            while (st.step()) {
                val drugId = st.getLong(0).toInt()
                val severity = st.getText(2)
                val mechanism = st.textOrNull(3)
                val line = buildString {
                    append(st.getText(1))
                    if (severity.isNotBlank()) append(" · ").append(severity)
                    if (!mechanism.isNullOrBlank()) append(" — ").append(mechanism)
                }
                interactions.getOrPut(drugId) { ArrayList() } += line
            }
        }

        val out = ArrayList<RealDrug>(2663)
        db.rows(
            "SELECT drug_id, generic_name, COALESCE(drug_class, '') FROM drugs ORDER BY generic_name COLLATE NOCASE",
        ) { st ->
            while (st.step()) {
                val id = st.getLong(0).toInt()
                out += RealDrug(
                    drugId = id,
                    name = st.getText(1),
                    drugClass = st.getText(2),
                    rules = rules[id].orEmpty(),
                    renal = renal[id].orEmpty(),
                    interactions = interactions[id].orEmpty(),
                    source = "Drug reference",
                )
            }
        }
        drugsCache = out
        return out
    }

    // ───────────── quiz ─────────────

    private data class QuizDb(val pack: String, val rel: String, val name: String, val id: Int)

    private var quizDbs: List<QuizDb>? = null
    private var quizSubjects: List<QuizSubject>? = null

    /** Every installed pack's database that has the Q-Bank `Questions`/`Answers` pair. */
    private fun discoverQuizDbs(): List<QuizDb> {
        quizDbs?.let { return it }
        val out = ArrayList<QuizDb>()
        val used = HashSet<Int>()
        for (pack in store.installed()) {
            for ((rel, tables) in pack.manifest.tables) {
                val names = tables.map { it.name }.toSet()
                if ("Questions" !in names || "Answers" !in names) continue
                val file = rel.substringAfterLast('/').substringBeforeLast('.')
                    .removePrefix("medos-")
                val name = if (file.isBlank() || file.equals(pack.id, true)) pack.title else "${pack.title} · $file"
                var id = (pack.id + "/" + rel).hashCode() and 0x7fffffff
                if (id == 0) id = 1
                while (!used.add(id)) id = if (id == Int.MAX_VALUE) 1 else id + 1
                out += QuizDb(pack.id, rel, name, id)
            }
        }
        val sorted = out.sortedBy { it.name.lowercase() }
        quizDbs = sorted
        return sorted
    }

    override fun quizSubjects(): List<QuizSubject> {
        quizSubjects?.let { return it }
        val subjects = discoverQuizDbs().mapNotNull { qdb ->
            val count = db(qdb.pack, qdb.rel)?.rows("SELECT count(*) FROM Questions") { st ->
                if (st.step()) st.getLong(0).toInt() else 0
            } ?: return@mapNotNull null
            QuizSubject(qdb.id, qdb.name, count, count)
        }
        quizSubjects = subjects
        return subjects
    }

    override fun quizQuestions(subjectId: Int): List<QuizQuestion> {
        val subject = discoverQuizDbs().firstOrNull { it.id == subjectId } ?: return emptyList()
        val conn = db(subject.pack, subject.rel) ?: return emptyList()

        val answers = HashMap<Long, MutableList<QuizAnswer>>()
        conn.rows("SELECT qId, answerId, answerText, correctPercentage FROM Answers ORDER BY qId, answerId") { st ->
            while (st.step()) {
                answers.getOrPut(st.getLong(0)) { ArrayList() } += QuizAnswer(
                    answerId = st.getLong(1).toInt(),
                    text = quizDisplayText(st.textOrNull(2)),
                    correctPercentage = st.longOrNull(3)?.toInt(),
                )
            }
        }

        val refs = HashMap<Long, MutableList<QuizRef>>()
        conn.rows("SELECT qId, refTitle, refLink FROM Refs ORDER BY qId, id") { st ->
            while (st.step()) {
                val title = st.textOrNull(1) ?: continue
                if (title.isBlank()) continue
                refs.getOrPut(st.getLong(0)) { ArrayList() } += QuizRef(title, st.textOrNull(2))
            }
        }

        return conn.rows(
            "SELECT id, question, explanation, corrAns, title FROM Questions ORDER BY id",
        ) { st ->
            buildList {
                while (st.step()) {
                    val qid = st.getLong(0)
                    add(
                        QuizQuestion(
                            id = qid.toInt(),
                            subjectId = subjectId,
                            sourceId = st.textOrNull(4),
                            sourceKind = subject.name,
                            prompt = quizDisplayText(st.textOrNull(1)),
                            explanation = quizDisplayText(st.textOrNull(2)),
                            correctAnswerId = st.longOrNull(3)?.toInt() ?: -1,
                            answers = answers[qid].orEmpty(),
                            refs = refs[qid].orEmpty(),
                        ),
                    )
                }
            }
        } ?: emptyList()
    }

    override fun invalidate() {
        quizDbs = null
        quizSubjects = null
        drugsCache = null
        docsCache = null
        synchronized(connections) {
            connections.values.forEach { runCatching { it.close() } }
            connections.clear()
        }
        // Tells the UI its snapshot is stale; the reload happens off the main thread.
        _changes.value = _changes.value + 1
    }

    // ───────────── status ─────────────

    override fun dataStatus(): DataStatus {
        val packs = store.installed()
        if (packs.isEmpty()) return DataStatus()
        val counts = LinkedHashMap<String, Int>()
        for (pack in packs) {
            for ((rel, tables) in pack.manifest.tables) {
                for (t in tables) {
                    val rows = t.rows ?: continue
                    val key = "${pack.id} · ${t.name}"
                    counts[key] = rows.toInt()
                }
            }
        }
        val tests = ArrayList<DataSelfTest>()
        val topics = utdTopicsCount()
        if (packs.any { it.id == "uptodate" }) {
            tests += DataSelfTest("UpToDate topics", topics > 0, "$topics topics readable")
        }
        val glossary = glossaryCount()
        if (packs.any { it.id == "indexes" }) {
            tests += DataSelfTest("Glossary", glossary > 0, "$glossary terms readable")
        }
        for (pack in packs) {
            tests += DataSelfTest(pack.title, pack.bytesOnDisk > 0, "${pack.manifest.entries.size} files, ${gb(pack.bytesOnDisk)}")
        }
        return DataStatus(
            installed = true,
            fingerprint = fingerprint(packs),
            counts = counts,
            tests = tests,
            sizeBytes = packs.sumOf { it.bytesOnDisk },
        )
    }

    private fun utdTopicsCount(): Int = utd()?.rows("SELECT count(*) FROM topics") { st ->
        if (st.step()) st.getLong(0).toInt() else 0
    } ?: 0

    private fun fingerprint(packs: List<InstalledPack>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        packs.sortedBy { it.id }.forEach { digest.update("${it.id}:${it.manifest.version}\n".toByteArray()) }
        return digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    // ───────────── generic table browser ─────────────

    /**
     * The tables the pack itself declares in its manifest, minus SQLite's own bookkeeping and the
     * shadow tables of an FTS5 index (they are search internals, not content).
     */
    override fun packTables(packId: String): List<PackTableRef> {
        val pack = store.find(packId) ?: return emptyList()
        val out = ArrayList<PackTableRef>()
        for ((rel, tables) in pack.manifest.tables) {
            for (t in tables) {
                if (isInternalTable(t.name)) continue
                out += PackTableRef(packId, pack.title, rel, t.name, t.rows?.toInt())
            }
        }
        return out.sortedWith(compareBy({ it.relPath }, { it.table.lowercase() }))
    }

    private fun isInternalTable(name: String): Boolean {
        val n = name.lowercase()
        if (n.startsWith("sqlite_")) return true
        // FTS5 shadow tables: <index>_data, _idx, _content, _docsize, _config, _segments, _segdir, _stat
        return listOf("_data", "_idx", "_content", "_docsize", "_config", "_segments", "_segdir", "_stat")
            .any { n.endsWith(it) }
    }

    override fun tablePage(packId: String, relPath: String, table: String, offset: Int, limit: Int): TablePage? {
        val conn = db(packId, relPath) ?: return null
        val safeTable = table.replace("\"", "\"\"")
        val total = conn.rows("SELECT count(*) FROM \"$safeTable\"") { st ->
            if (st.step()) st.getLong(0).toInt() else null
        }
        val columns = ArrayList<String>()
        val rows = ArrayList<List<String?>>()
        conn.rows("SELECT * FROM \"$safeTable\" LIMIT ? OFFSET ?", listOf(limit, offset)) { st ->
            for (i in 0 until st.getColumnCount()) columns += st.getColumnName(i)
            while (st.step()) {
                rows += (0 until st.getColumnCount()).map { i -> cellText(st, i) }
            }
        }
        if (columns.isEmpty()) return null
        return TablePage(columns, rows, offset, total)
    }

    /** A cell as text: numbers and text as stored, blobs as their size (never dumped into the UI). */
    private fun cellText(st: SQLiteStatement, i: Int): String? {
        if (st.isNull(i)) return null
        return runCatching { st.getText(i) }.getOrElse {
            runCatching { "<blob ${st.getBlob(i).size} bytes>" }.getOrDefault(null)
        }
    }

    // ───────────── files inside a pack ─────────────

    override fun packFiles(packId: String): List<PackFileRef> {
        val pack = store.find(packId) ?: return emptyList()
        return pack.manifest.entries
            .map { PackFileRef(packId, pack.title, it.path, it.bytes, packEntryKind(it.path)) }
            .sortedWith(compareBy({ it.path.substringBeforeLast('/', "") }, { it.name.lowercase() }))
    }

    override fun packText(packId: String, relPath: String, limit: Int): String? {
        val path = store.file(packId, relPath) ?: return null
        val file = java.io.File(path)
        if (!file.isFile) return null
        // A NUL byte in the first block means binary: showing it would only produce noise.
        val head = ByteArray(minOf(4096L, file.length()).toInt())
        java.io.FileInputStream(file).use { input ->
            var read = 0
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n <= 0) break
                read += n
            }
            if (head.take(read).any { it == 0.toByte() }) return null
        }
        val take = minOf(limit.toLong(), file.length()).toInt()
        val bytes = ByteArray(take)
        java.io.FileInputStream(file).use { input ->
            var read = 0
            while (read < take) {
                val n = input.read(bytes, read, take - read)
                if (n <= 0) break
                read += n
            }
        }
        return bytes.decodeToString()
    }

    private fun gb(n: Long) = "%.1f GB".format(n / 1e9)

    companion object {
        /**
         * FTS5 input from a person, not SQL: every token is quoted so a stray `-`, `*` or `"` is a
         * character to search for, and the last token is a prefix match while typing.
         */
        fun ftsQuery(input: String): String? {
            val tokens = input.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }.take(12)
            if (tokens.isEmpty()) return null
            return tokens.mapIndexed { i, t ->
                val quoted = "\"" + t.replace("\"", "\"\"") + "\""
                if (i == tokens.size - 1) "$quoted*" else quoted
            }.joinToString(" AND ")
        }
    }
}
