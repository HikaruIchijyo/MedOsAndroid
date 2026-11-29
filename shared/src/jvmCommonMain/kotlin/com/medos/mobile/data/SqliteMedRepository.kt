package com.medos.mobile.data

import androidx.sqlite.SQLiteConnection

import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.familyTitle
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.data.packs.PackContentMeta
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackLabels
import com.medos.mobile.data.packs.PackStore
import com.medos.mobile.data.packs.PackTableInfo
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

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

    /**
     * AndroidX SQLite connections are not thread-safe: two overlapping queries on the SAME file can
     * crash inside native SQLite. Serialise statements on the connection they belong to — never on
     * one global lock — so searches against different databases run in parallel. Lock order is
     * always table-index → connections → connection, and no path takes them in reverse.
     */
    private val tableIndexLock = Any()
    private var tableIndex: Map<String, List<Pair<String, String>>>? = null

    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes

    /** Optional, defaulted diagnostic sink. Never receives SQL, paths, query text or row bodies. */
    private var diagnosticSink: ((RepoDiagnostic) -> Unit)? = null
    override fun setDiagnosticSink(sink: ((RepoDiagnostic) -> Unit)?) { diagnosticSink = sink }
    override fun diagnostic(event: RepoDiagnostic) { diagnosticSink?.invoke(event) }

    // ───────────── connections ─────────────

    private fun db(pack: String, relPath: String): SQLiteConnection? = synchronized(connections) {
        val path = store.file(pack, relPath) ?: return null
        connections[path]?.let { return it }
        val connection = runCatching { driver.open(path) }.getOrNull()
        if (connection == null) {
            diagnostic(
                RepoDiagnostic(
                    "db_open", target = Diagnostics.sanitizeRelPath(relPath),
                    kv = Diagnostics.sanitizeKv("pack" to pack),
                    out = Diagnostics.Out.FAIL, reason = Diagnostics.Reason.LOAD_ERROR,
                ),
            )
            return null
        }
        connections[path] = connection
        connection
    }

    /**
     * Find a database by the tables it actually contains, not by a hard-coded pack id. A raw
     * PC-data ZIP installs each SQLite file under its own name (`drug_reference.sqlite` becomes a
     * `drug-reference-sqlite` pack), while a built pack uses `drug-core` and a different path. Both
     * expose the same tables, so both are found here. The old exact id/path is kept as a fast path.
     */
    /**
     * Table-name → (pack id, relative path) index, built once per installed set under its own lock.
     * [dbLocationWithTables] reads this index, then opens the connection: index-lock is released
     * before the connections-lock is taken, so the two are never held at once (fixed lock order).
     */
    private fun tableIndex(): Map<String, List<Pair<String, String>>> = synchronized(tableIndexLock) {
        tableIndex?.let { return it }
        val map = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (pack in store.installed()) {
            for ((rel, tables) in pack.manifest.tables) {
                for (t in tables) {
                    map.getOrPut(t.name.lowercase()) { ArrayList() } += pack.id to rel
                }
            }
        }
        val built = map.mapValues { it.value.toList() }
        tableIndex = built
        built
    }

    private fun dbLocationWithTables(vararg required: String, hint: String? = null): Pair<String, String>? {
        val wanted = required.map { it.lowercase() }
        if (wanted.isEmpty()) return null
        val index = tableIndex()
        var candidates: List<Pair<String, String>>? = null
        for (name in wanted) {
            val locations = index[name].orEmpty()
            if (locations.isEmpty()) return null
            candidates = if (candidates == null) locations else candidates.filter { it in locations }
            if (candidates.isEmpty()) return null
        }
        val list = candidates ?: return null
        if (hint != null) list.firstOrNull { hint in it.second.lowercase() }?.let { return it }
        return list.firstOrNull()
    }

    private fun dbWithTables(vararg required: String, hint: String? = null): SQLiteConnection? {
        val loc = dbLocationWithTables(*required, hint = hint) ?: return null
        return db(loc.first, loc.second)
    }

    private fun dbPathWithTables(vararg required: String, hint: String? = null): String? =
        dbLocationWithTables(*required, hint = hint)?.let { store.file(it.first, it.second) }

    private fun utd() = dbWithTables("topics", hint = "utd") ?: dbWithTables("topics")
    /** The encrypted UpToDate article bundle: `utdasset.sqlite` with a `topic_asset` table. */
    private fun utdAsset() = dbWithTables("topic_asset", hint = "utdasset") ?: dbWithTables("topic_asset")
    private fun utdDbPath(): String? = dbPathWithTables("topics", hint = "utd") ?: dbPathWithTables("topics")
    private fun utdToc() = dbWithTables("toc", "tocmap", hint = "utdtoc")
    private fun indexes() = dbWithTables("entries", "entries_fts", hint = "global_search")
        ?: dbWithTables("entries", hint = "global_search")
    private fun glossaryDb() = dbWithTables("glossary", hint = "glossary")
    private fun drugsDb() = dbWithTables("drugs", "drug_dosing_rules", hint = "drug")
    /** The PC disease reference, not the generic reader/library documents. */
    private fun diseaseDb() = dbWithTables("diseases", "aliases", "disease_algorithms", hint = "cliniccons")
        ?: dbWithTables("diseases", "aliases", hint = "disease")

    /** A pack database with the vendor's `TOC` + `Docs` pair: readable library text, not a qbank. */
    private data class LibraryDb(
        val key: String, val pack: String, val rel: String,
        val source: ClinicalSource, val title: String,
    )

    private var libraryDbs: List<LibraryDb>? = null

    /**
     * Library databases are discovered from the installed packs' own manifests. A qbank also has
     * `Questions`; a library does not, so AMBOSS/UWorld reading text can never be confused with
     * their question banks. The source label comes from the pack's own title, so an unknown vendor
     * gets its own shelf instead of being silently dropped.
     */
    private fun discoverLibraryDbs(): List<LibraryDb> {
        libraryDbs?.let { return it }
        val used = HashSet<String>()
        val out = ArrayList<LibraryDb>()
        for (pack in store.installed()) {
            for ((rel, tables) in pack.manifest.tables) {
                val names = tables.map { it.name }.toSet()
                if ("TOC" !in names || "Docs" !in names || "Questions" in names) continue
                val text = "${pack.title} ${pack.manifest.source} $rel".lowercase()
                val rawLabel = pack.title.ifBlank { pack.manifest.source }.ifBlank { pack.id }
                val source = when {
                    "amboss" in text -> ClinicalSource.Amboss
                    "uworld" in text -> ClinicalSource.UWorld
                    else -> {
                        // Display-only label rules: R13 maps Lexicomp/P variants to the user's
                        // spelling "Lexicom"; the stored title stays byte-for-byte intact.
                        ClinicalSource("pack-${pack.id}", PackLabels.displayLabel(rawLabel))
                    }
                }
                // Hide derived duplicates and anything outside the five clinical shelves from the
                // tab strip. Articles, search hits and deep links for those sources stay in [all].
                val tabVisible = PackLabels.isClinicalShelf(source.key, source.label) &&
                    !PackLabels.isDuplicateClinicalTabLabel(rawLabel)
                val shelf = if (tabVisible) source else source.copy(visibleTab = false)
                var key = pack.id.lowercase().map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }.joinToString("")
                if (key.isBlank()) key = source.key
                while (!used.add(key)) key += "-2"
                out += LibraryDb(key, pack.id, rel, shelf, pack.title)
            }
        }
        val sorted = out.sortedWith(compareBy({ it.source.label.lowercase() }, { it.title }))
        libraryDbs = sorted
        return sorted
    }

    private fun libraryDb(key: String): LibraryDb? = discoverLibraryDbs().firstOrNull { it.key == key }

    private inline fun <T> SQLiteConnection.rows(sql: String, args: List<Any?> = emptyList(), block: (SQLiteStatement) -> T): T? =
        synchronized(this) {
            val statement = runCatching { prepare(sql) }.getOrNull() ?: return@synchronized null
            try {
                args.forEachIndexed { i, a -> statement.bindValue(i + 1, a) }
                block(statement)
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
    private var clinicalCache: List<ClinicalArticle>? = null

    override fun allDocuments(): List<ReaderDocument> {
        docsCache?.let { return it }
        val out = ArrayList<ReaderDocument>()
        utd()?.rows("SELECT id, title FROM topics ORDER BY title COLLATE NOCASE") { st ->
            while (st.step()) {
                out += ReaderDocument("utd:${st.getLong(0)}", st.getText(1), "UpToDate", emptyList())
            }
        }
        for (lib in discoverLibraryDbs()) {
            db(lib.pack, lib.rel)?.rows("SELECT id, title FROM Docs ORDER BY title COLLATE NOCASE") { st ->
                while (st.step()) {
                    val docId = st.getLong(0)
                    out += ReaderDocument(
                        "lib:${lib.key}:$docId", st.getText(1),
                        "${lib.source.label} library", emptyList(),
                    )
                }
            }
        }
        // Conditions from the real disease reference ship as reader documents too, so the reader's
        // document picker and the Diseases screen both see them. Bodies are loaded on demand.
        out += diseaseDocuments()
        docsCache = out
        return out
    }

    /** Clinical articles, filed by the source's own top-level TOC folder. */
    override fun clinicalArticles(): List<ClinicalArticle> {
        clinicalCache?.let { return it }
        val out = ArrayList<ClinicalArticle>()
        out += utdClinicalArticles()
        out += libraryClinicalArticles()
        out += drugClinicalArticles()
        out.sortWith(compareBy({ it.source.label.lowercase() }, { it.system.lowercase() }, { it.title.lowercase() }))
        clinicalCache = out
        return out
    }

    override fun document(id: String): ReaderDocument? {
        val parts = id.split(':')
        return when {
            parts.size == 2 && parts[0] == "utd" -> utdTopic(parts[1].toLongOrNull() ?: return null)
            parts.size == 2 && parts[0] == "disease" -> diseaseTopic(parts[1].toLongOrNull() ?: return null)
            parts.size == 2 && parts[0] == "ddx" -> ddxTopic(parts[1])
            parts.size == 2 && parts[0] == "pathway" -> pathwayTopic(parts[1])
            parts.size == 2 && parts[0] == "sanford" -> sanfordTopic(parts[1])
            parts.size == 3 && parts[0] == "lib" -> {
                val lib = libraryDb(parts[1]) ?: return null
                libraryDocument(lib, parts[2].toLongOrNull() ?: return null)
            }
            else -> null
        }
    }

    // ───────────── DDx / Pathways / Sanford topic readers ─────────────

    /** Quote a schema-derived identifier; the name itself is never used as SQL text. */
    private fun String.quoted(): String = "\"${replace("\"", "\"\"")}\""

    /** Column names come from the database's own PRAGMA, never from a hard-coded projection. */
    private fun SQLiteConnection.columnNames(table: String): List<String> {
        val out = ArrayList<String>()
        rows("PRAGMA table_info(${table.quoted()})") { st ->
            while (st.step()) out += st.getText(1)
        }
        return out
    }

    private fun List<String>.pick(vararg candidates: String): String? =
        firstOrNull { name -> candidates.any { it.equals(name, ignoreCase = true) } }

    private fun SQLiteStatement.cell(i: Int, limit: Int = 8000): String =
        textOrNull(i)?.trim()?.take(limit).orEmpty()

    private fun ddxDb(): SQLiteConnection? = dbWithTables("ddx", hint = "ddx")
        ?: dbWithTables("ddx_topics", hint = "ddx")
        ?: dbWithTables("ddx_differentials", hint = "ddx")
        ?: dbWithTables("diagnoses", hint = "ddx")

    private fun ddxDbPath(): String? = dbPathWithTables("ddx", hint = "ddx")
        ?: dbPathWithTables("ddx_topics", hint = "ddx")
        ?: dbPathWithTables("ddx_differentials", hint = "ddx")
        ?: dbPathWithTables("diagnoses", hint = "ddx")

    private fun pathwayDb(): SQLiteConnection? = dbWithTables("pathways", hint = "pathway")
        ?: dbWithTables("pathway_graph", hint = "pathway")

    private fun pathwayDbPath(): String? = dbPathWithTables("pathways", hint = "pathway")
        ?: dbPathWithTables("pathway_graph", hint = "pathway")

    /**
     * DDx/pathway cells are raw vendor HTML or graph JSON. Run them through HtmlText so headings
     * and entities are readable, and resolve ONLY image refs actually named in the markup against
     * sibling files in the installed pack — never invent an image or fetch one from the network.
     * Plain/JSON text passes through as one section under the field's own name.
     */
    private fun fieldSections(name: String, raw: String, dbPath: String?): List<ReaderSection> {
        val parsed = htmlToSections(raw, leadHeading = name)
        val sections = if (parsed.isEmpty()) listOf(ReaderSection(name, htmlToText(raw))) else parsed
        return resolveSectionImages(sections, dbPath)
    }

    private fun sanfordDb(): SQLiteConnection? = dbWithTables("sanford_topics", hint = "sanford")
        ?: dbWithTables("sanford_topics")

    override fun ddxTopics(query: String): List<ReaderDocument> {
        val conn = ddxDb() ?: return emptyList()
        val q = query.trim()
        val out = ArrayList<ReaderDocument>()
        val cols = conn.columnNames("diagnoses")
        if (cols.isNotEmpty()) {
            val idCol = cols.pick("id", "diagnosis_id", "diagnosisid", "document_id") ?: cols.first()
            val titleCol = cols.pick("diagnosisname", "diagnosis_name", "name", "title") ?: cols.getOrNull(1) ?: idCol
            val where = if (q.isEmpty()) "" else " WHERE ${titleCol.quoted()} LIKE ?"
            val sql = "SELECT ${idCol.quoted()}, ${titleCol.quoted()} FROM \"diagnoses\"$where" +
                " ORDER BY ${titleCol.quoted()} COLLATE NOCASE LIMIT 500"
            conn.rows(sql, if (q.isEmpty()) emptyList() else listOf("%$q%")) { st ->
                while (st.step()) {
                    val id = st.cell(0, 200)
                    if (id.isNotBlank()) {
                        val title = st.cell(1).ifBlank { "Diagnosis $id" }
                        out += ReaderDocument("ddx:$id", title, "DDx", emptyList())
                    }
                }
            }
        }
        if (out.isEmpty()) {
            // Older DDx packs ship only the pair table; its own name columns are still real content.
            val pairCols = conn.columnNames("ddx")
            val idCol = pairCols.pick("id", "id1", "rowid")
            val aCol = pairCols.pick("id1diagnosis", "diagnosis1", "diagnosis_name")
            val bCol = pairCols.pick("id2diagnosis", "diagnosis2", "differential")
            if (idCol != null && (aCol != null || bCol != null)) {
                val projection = listOfNotNull(idCol, aCol, bCol).joinToString { it.quoted() }
                conn.rows("SELECT $projection FROM \"ddx\" LIMIT 500") { st ->
                    while (st.step()) {
                        val id = st.cell(0, 200)
                        val names = listOfNotNull(aCol, bCol).mapIndexedNotNull { i, _ -> st.cell(i + 1).takeIf { it.isNotBlank() } }
                        if (id.isNotBlank() && names.isNotEmpty()) {
                            out += ReaderDocument("ddx:$id", names.joinToString(" vs "), "DDx", emptyList())
                        }
                    }
                }
            }
        }
        return out.distinctBy { it.id }
    }

    private fun ddxTopic(id: String): ReaderDocument? {
        val conn = ddxDb() ?: return null
        val dbPath = ddxDbPath()
        val cols = conn.columnNames("diagnoses")
        val idCol = cols.pick("id", "diagnosis_id", "diagnosisid", "document_id") ?: return null
        val base = conn.rows(
            "SELECT * FROM \"diagnoses\" WHERE CAST(${idCol.quoted()} AS TEXT) = ? LIMIT 1", listOf(id),
        ) { st ->
            if (!st.step()) return@rows null
            cols.mapIndexedNotNull { i, name -> st.cell(i).takeIf { it.isNotBlank() }?.let { name to it } }
        } ?: return null
        val titleCol = cols.pick("diagnosisname", "diagnosis_name", "name", "title") ?: idCol
        val title = base.firstOrNull { it.first == titleCol }?.second ?: "DDx $id"
        val sections = ArrayList<ReaderSection>()
        base.forEach { (name, value) -> sections += fieldSections(name, value, dbPath) }
        val pairCols = conn.columnNames("ddx")
        if (pairCols.isNotEmpty()) {
            val id1 = pairCols.pick("id1", "diagnosis_id_1", "diagnosisid1")
            val id2 = pairCols.pick("id2", "diagnosis_id_2", "diagnosisid2")
            val where = when {
                id1 != null && id2 != null -> " WHERE CAST(${id1.quoted()} AS TEXT) = ? OR CAST(${id2.quoted()} AS TEXT) = ?"
                id1 != null -> " WHERE CAST(${id1.quoted()} AS TEXT) = ?"
                else -> ""
            }
            val args = when {
                id1 != null && id2 != null -> listOf(id, id)
                id1 != null -> listOf(id)
                else -> emptyList()
            }
            conn.rows("SELECT * FROM \"ddx\"$where LIMIT 50", args) { st ->
                while (st.step()) {
                    val values = pairCols.mapIndexedNotNull { i, name -> st.cell(i).takeIf { it.isNotBlank() }?.let { name to it } }
                    if (values.isNotEmpty()) {
                        val heading = listOfNotNull(
                            pairCols.pick("id1diagnosis", "diagnosis1")?.let { name -> values.firstOrNull { it.first == name }?.second },
                            pairCols.pick("id2diagnosis", "diagnosis2")?.let { name -> values.firstOrNull { it.first == name }?.second },
                        ).joinToString(" vs ").ifBlank { "DDx pair" }
                        sections += fieldSections(heading, values.joinToString("\n") { "${it.first}: ${it.second}" }, dbPath)
                    }
                }
            }
        }
        return ReaderDocument("ddx:$id", title, "DDx", sections)
    }

    override fun pathwayTopics(query: String): List<ReaderDocument> {
        val conn = pathwayDb() ?: return emptyList()
        val cols = conn.columnNames("pathways")
        if (cols.isEmpty()) return emptyList()
        val idCol = cols.pick("id", "pathway_id", "pathwayid", "document_id") ?: cols.first()
        val titleCol = cols.pick("title", "name", "pathway_name", "label") ?: cols.getOrNull(1) ?: idCol
        val subCol = cols.pick("specialty", "specialty_name", "source", "category")
        val q = query.trim()
        val where = if (q.isEmpty()) "" else " WHERE ${titleCol.quoted()} LIKE ?"
        val projection = listOfNotNull(idCol, titleCol, subCol).joinToString { it.quoted() }
        val out = ArrayList<ReaderDocument>()
        conn.rows("SELECT $projection FROM \"pathways\"$where ORDER BY ${titleCol.quoted()} COLLATE NOCASE LIMIT 500",
            if (q.isEmpty()) emptyList() else listOf("%$q%")) { st ->
            while (st.step()) {
                val id = st.cell(0, 200)
                if (id.isNotBlank()) {
                    val subtitle = listOfNotNull("Pathways", subCol?.let { st.cell(2) }.takeUnless { it.isNullOrBlank() })
                        .joinToString(" · ")
                    out += ReaderDocument("pathway:$id", st.cell(1).ifBlank { "Pathway $id" }, subtitle, emptyList())
                }
            }
        }
        return out.distinctBy { it.id }
    }

    private fun pathwayTopic(id: String): ReaderDocument? {
        val conn = pathwayDb() ?: return null
        val dbPath = pathwayDbPath()
        val cols = conn.columnNames("pathways")
        val idCol = cols.pick("id", "pathway_id", "pathwayid", "document_id") ?: return null
        val values = conn.rows("SELECT * FROM \"pathways\" WHERE CAST(${idCol.quoted()} AS TEXT) = ? LIMIT 1", listOf(id)) { st ->
            if (!st.step()) return@rows null
            cols.mapIndexedNotNull { i, name -> st.cell(i).takeIf { it.isNotBlank() }?.let { name to it } }
        } ?: return null
        val titleCol = cols.pick("title", "name", "pathway_name", "label") ?: idCol
        val title = values.firstOrNull { it.first == titleCol }?.second ?: "Pathway $id"
        val sections = ArrayList<ReaderSection>()
        values.forEach { (name, value) -> sections += fieldSections(name, value, dbPath) }
        val graphCols = conn.columnNames("pathway_graph")
        if (graphCols.isNotEmpty()) {
            val graphId = graphCols.pick("pathway_id", "pathwayid", "id")
            val graphJson = graphCols.pick("graph_json", "graph", "json", "payload", "data")
            if (graphId != null && graphJson != null) {
                conn.rows(
                    "SELECT ${graphJson.quoted()} FROM \"pathway_graph\" WHERE CAST(${graphId.quoted()} AS TEXT) = ? LIMIT 1",
                    listOf(id),
                ) { st ->
                    if (st.step()) st.cell(0, 20_000).takeIf { it.isNotBlank() }?.let { json ->
                        sections += fieldSections(graphJson, json, dbPath)
                    }
                }
            }
        }
        return ReaderDocument("pathway:$id", title, "Pathways", sections)
    }

    override fun sanfordTopics(query: String): List<ReaderDocument> {
        val conn = sanfordDb() ?: return emptyList()
        val cols = conn.columnNames("sanford_topics")
        if (cols.isEmpty()) return emptyList()
        val idCol = cols.pick("id", "topic_id", "topicid", "document_id") ?: cols.first()
        val titleCol = cols.pick("title", "name", "topic", "topic_name") ?: cols.getOrNull(1) ?: idCol
        val subCol = cols.pick("source", "category", "section", "drug")
        val q = query.trim()
        val where = if (q.isEmpty()) "" else " WHERE ${titleCol.quoted()} LIKE ?"
        val projection = listOfNotNull(idCol, titleCol, subCol).joinToString { it.quoted() }
        val out = ArrayList<ReaderDocument>()
        conn.rows("SELECT $projection FROM \"sanford_topics\"$where ORDER BY ${titleCol.quoted()} COLLATE NOCASE LIMIT 500",
            if (q.isEmpty()) emptyList() else listOf("%$q%")) { st ->
            while (st.step()) {
                val id = st.cell(0, 200)
                if (id.isNotBlank()) {
                    out += ReaderDocument(
                        "sanford:$id", st.cell(1).ifBlank { "Sanford topic $id" },
                        subCol?.let { st.cell(2) }.takeUnless { it.isNullOrBlank() }?.let { "Sanford · $it" } ?: "Sanford",
                        emptyList(),
                    )
                }
            }
        }
        return out.distinctBy { it.id }
    }

    private fun sanfordTopic(id: String): ReaderDocument? {
        val conn = sanfordDb() ?: return null
        val cols = conn.columnNames("sanford_topics")
        val idCol = cols.pick("id", "topic_id", "topicid", "document_id") ?: return null
        val values = conn.rows("SELECT * FROM \"sanford_topics\" WHERE CAST(${idCol.quoted()} AS TEXT) = ? LIMIT 1", listOf(id)) { st ->
            if (!st.step()) return@rows null
            cols.mapIndexedNotNull { i, name -> st.cell(i, 20_000).takeIf { it.isNotBlank() }?.let { name to it } }
        } ?: return null
        val titleCol = cols.pick("title", "name", "topic", "topic_name") ?: idCol
        val title = values.firstOrNull { it.first == titleCol }?.second ?: "Sanford topic $id"
        return ReaderDocument("sanford:$id", title, "Sanford", values.map { (name, value) -> ReaderSection(name, value) })
    }

    // ───────────── disease reference (plan B2) ─────────────

    private fun diseaseSubtitle(source: String, system: String): String =
        listOf(source, system).filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { "Disease reference" }

    /** JSON arrays of strings inside the disease DB; a bad cell just contributes no text. */
    private fun jsonStrings(raw: String?): List<String> = runCatching {
        if (raw.isNullOrBlank()) emptyList()
        else PackJson.format.decodeFromString<List<String>>(raw).map { it.trim() }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    override fun diseaseDocuments(query: String): List<ReaderDocument> {
        val conn = diseaseDb() ?: return emptyList()
        val q = query.trim()
        val out = ArrayList<ReaderDocument>()
        if (q.isEmpty()) {
            conn.rows(
                "SELECT document_id, disease_name, source, primary_system FROM diseases ORDER BY disease_name COLLATE NOCASE LIMIT 2000",
            ) { st ->
                while (st.step()) {
                    out += ReaderDocument(
                        "disease:${st.getLong(0)}", st.getText(1),
                        diseaseSubtitle(st.getText(2), st.getText(3)), emptyList(),
                    )
                }
            }
        } else {
            // Aliases are the whole point of a disease index: "paracetamol poisoning" must find
            // "Acetaminophen Poisoning" without the app inventing a synonym of its own.
            val like = "%$q%"
            conn.rows(
                """
                SELECT DISTINCT d.document_id, d.disease_name, d.source, d.primary_system
                  FROM diseases d LEFT JOIN aliases a ON a.document_id = d.document_id
                 WHERE d.disease_name LIKE ? OR a.alias LIKE ?
                 ORDER BY d.disease_name COLLATE NOCASE LIMIT 300
                """.trimIndent(), listOf(like, like),
            ) { st ->
                while (st.step()) {
                    out += ReaderDocument(
                        "disease:${st.getLong(0)}", st.getText(1),
                        diseaseSubtitle(st.getText(2), st.getText(3)), emptyList(),
                    )
                }
            }
        }
        return out
    }

    /** Full condition detail, verbatim from the reference: overview, synthesis, pearls, algorithms. */
    private fun diseaseTopic(id: Long): ReaderDocument? {
        val conn = diseaseDb() ?: return null
        val base = conn.rows(
            """
            SELECT disease_name, source, primary_system, content_preview,
                   clinical_synthesis_json, treatment_pearls_json
              FROM diseases WHERE document_id = ?
            """.trimIndent(), listOf(id),
        ) { st ->
            if (!st.step()) return@rows null
            object {
                val title = st.getText(0)
                val subtitle = diseaseSubtitle(st.getText(1), st.getText(2))
                val preview = st.textOrNull(3).orEmpty()
                val synthesis = jsonStrings(st.textOrNull(4))
                val pearls = jsonStrings(st.textOrNull(5))
            }
        } ?: return null
        val sections = ArrayList<ReaderSection>()
        if (base.preview.isNotBlank()) sections += ReaderSection("Overview", base.preview.trim())
        if (base.synthesis.isNotEmpty()) sections += ReaderSection("Clinical synthesis", base.synthesis.joinToString("\n\n"))
        if (base.pearls.isNotEmpty()) sections += ReaderSection("Treatment pearls", base.pearls.joinToString("\n\n"))
        val algorithms = ArrayList<String>()
        conn.rows(
            """
            SELECT DISTINCT title FROM disease_algorithms
             WHERE disease_document_id = ? ORDER BY match_score DESC LIMIT 16
            """.trimIndent(), listOf(id),
        ) { st ->
            while (st.step()) {
                val title = st.textOrNull(0)?.trim().orEmpty()
                if (title.isNotBlank()) algorithms += "• $title"
            }
        }
        if (algorithms.isNotEmpty()) sections += ReaderSection("Algorithms", algorithms.joinToString("\n"))
        return ReaderDocument("disease:$id", base.title, base.subtitle, sections)
    }

    private fun libraryDocument(lib: LibraryDb, docId: Long): ReaderDocument? =
        db(lib.pack, lib.rel)?.rows("SELECT title, doc FROM Docs WHERE id = ?", listOf(docId)) { st ->
            if (!st.step()) return@rows null
            val title = st.textOrNull(0)?.takeIf { it.isNotBlank() } ?: "Document $docId"
            // The cell is the vendor's own encrypted HTML. QBankCrypto is only a decoder: every
            // word shown in the reader comes from that cell, never from a generated summary.
            val decoded = QBankCrypto.decrypt(docId.toInt(), st.textOrNull(1))
            val sections = ArrayList<ReaderSection>()
            if (decoded.scheme != QBankCrypto.Scheme.Failed) {
                htmlToSections(decoded.text).forEach { sections += it }
            }
            ReaderDocument("lib:${lib.key}:$docId", title, "${lib.source.label} library", resolveSectionImages(sections, store.file(lib.pack, lib.rel)))
        }

    /**
     * Decrypt one UpToDate `topic_asset.payload` with the shipped content key and pull out its
     * `bodyHtml`. The phone archive's `utdasset.sqlite` can be dangling; when a good bundle is
     * installed this is how its encrypted articles become readable (plan B3). QBankCrypto's legacy
     * scheme is byte-for-byte the same PBKDF2/AES-CBC/gzip scheme the UpToDate app uses.
     */
    private fun utdPayloadHtml(topicId: Long, payload: String?): String {
        if (payload.isNullOrBlank()) return ""
        val decoded = QBankCrypto.decrypt(topicId.toInt(), payload)
        if (decoded.scheme == QBankCrypto.Scheme.Failed) return ""
        return runCatching {
            PackJson.format.parseToJsonElement(decoded.text).jsonObject["bodyHtml"]?.jsonPrimitive?.content.orEmpty()
        }.getOrDefault("")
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
        // Many bundles ship only the encrypted article in utdasset.sqlite, leaving topics.html
        // empty. Fall back to that payload rather than showing a blank topic.
        val html = st.getText(2).takeIf { it.isNotBlank() } ?: run {
            utdAsset()?.rows("SELECT payload FROM topic_asset WHERE id = ?", listOf(topicId)) { a ->
                if (a.step()) utdPayloadHtml(topicId, a.textOrNull(0)) else ""
            }.orEmpty()
        }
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
        ReaderDocument("utd:$topicId", title, "UpToDate", resolveSectionImages(sections, utdDbPath()))
    }

    /**
     * UpToDate ships its hierarchy in `utdtoc.db`: TOC rows form a tree and TOCMap links a leaf to
     * the real topic id. Walking the tree to its root gives the source's own system (Cardiology,
     * Endocrinology and Diabetes, …) without guessing a subject from the title.
     */
    private fun utdClinicalArticles(): List<ClinicalArticle> {
        val conn = utdToc() ?: return emptyList()
        val topics = HashMap<Long, String>()
        utd()?.rows("SELECT id, title FROM topics") { st ->
            while (st.step()) topics[st.getLong(0)] = st.getText(1)
        }
        val out = ArrayList<ClinicalArticle>()
        val seen = HashSet<Pair<String, Long>>()
        conn.rows(
            """
            WITH RECURSIVE ancestors(id, rootId) AS (
              SELECT id, id FROM TOC WHERE parentId = 0
              UNION ALL
              SELECT t.id, a.rootId FROM TOC t JOIN ancestors a ON t.parentId = a.id
            )
            SELECT r.title, m.topicId
              FROM TOC t
              JOIN ancestors a ON a.id = t.id
              JOIN TOC r ON r.id = a.rootId
              JOIN TOCMap m ON m.tocId = t.id
             WHERE t.leaf = 1
             ORDER BY r.title COLLATE NOCASE
            """.trimIndent(),
        ) { st ->
            while (st.step()) {
                val system = st.getText(0)
                val topicId = st.getLong(1)
                if (system.isBlank()) continue
                val title = topics[topicId] ?: continue
                if (!seen.add(system to topicId)) continue
                val id = "utd:$topicId"
                out += ClinicalArticle(
                    id = id, source = ClinicalSource.UpToDate, system = system,
                    title = title, subtitle = "UpToDate topic", route = "reader:$id",
                )
            }
        }
        return out
    }

    /**
     * UWorld and AMBOSS library databases carry their own TOC tree. A TOC row whose parent is a
     * folder (`parent.docId = 0`) is the article entry; deeper rows are its sections and would
     * duplicate the same document. The parent's name is the source's own system/discipline.
     */
    private fun libraryClinicalArticles(): List<ClinicalArticle> {
        val out = ArrayList<ClinicalArticle>()
        for (lib in discoverLibraryDbs()) {
            val conn = db(lib.pack, lib.rel) ?: continue
            val seen = HashSet<Pair<String, Long>>()
            conn.rows(
                """
                WITH RECURSIVE ancestors(id, rootId) AS (
                  SELECT id, id FROM TOC WHERE parentId = 0
                  UNION ALL
                  SELECT t.id, a.rootId FROM TOC t JOIN ancestors a ON t.parentId = a.id
                )
                SELECT p.name, r.name, d.id, d.title, t.name
                  FROM TOC t
                  JOIN ancestors a ON a.id = t.id
                  JOIN TOC r ON r.id = a.rootId
                  JOIN TOC p ON p.id = t.parentId
                  JOIN Docs d ON d.id = t.docId
                 WHERE t.docId > 0 AND p.docId = 0
                 ORDER BY p.name COLLATE NOCASE, d.title COLLATE NOCASE
                """.trimIndent(),
            ) { st ->
                while (st.step()) {
                    val system = st.getText(0)
                    val root = st.getText(1)
                    val docId = st.getLong(2)
                    if (system.isBlank()) continue
                    val title = st.textOrNull(3)?.takeIf { it.isNotBlank() } ?: st.getText(4)
                    if (!seen.add(system to docId)) continue
                    val id = "lib:${lib.key}:$docId"
                    val subtitle = if (root.equals(system, true) || root.isBlank()) "${lib.source.label} library"
                    else "${lib.source.label} · $root"
                    out += ClinicalArticle(
                        id = id, source = lib.source, system = system,
                        title = title, subtitle = subtitle, route = "reader:$id",
                    )
                }
            }
        }
        return out
    }

    /** Drug Reference has no TOC; the source's own class column is its folder. */
    private fun drugClinicalArticles(): List<ClinicalArticle> = drugIdentities().map { drug ->
        val system = drug.drugClass.ifBlank { "Other" }
        val id = "drug:${drug.drugId}"
        ClinicalArticle(
            id = id, source = ClinicalSource.Drugs, system = system,
            title = drug.name, subtitle = system, route = "drug:${drug.drugId}",
        )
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
             ORDER BY g.rowid LIMIT 200 -- stable order; FTS5 rank crashes the bundled driver
            """.trimIndent(), listOf(match),
        ) { st -> buildList { while (st.step()) add(GlossaryEntry(st.getText(0), st.getText(1))) } }
        if (!hits.isNullOrEmpty()) return hits
        return db.rows(
            "SELECT term, definition FROM glossary WHERE lower(term) LIKE ? ORDER BY lower(term) LIMIT 200",
            listOf("%" + q.lowercase() + "%"),
        ) { st -> buildList { while (st.step()) add(GlossaryEntry(st.getText(0), st.getText(1))) } } ?: emptyList()
    }

    /** The first line of a verbatim glossary definition, for the Q-Bank's peek action. */
    override fun glossaryDefinition(term: String): String? {
        val q = term.trim()
        if (q.isEmpty()) return null
        val db = glossaryDb() ?: return null
        val exact = db.rows(
            "SELECT definition FROM glossary WHERE lower(term) = lower(?) LIMIT 1", listOf(q),
        ) { st -> if (st.step()) st.textOrNull(0) else null }
        shortDefinition(exact)?.let { return it }
        val match = ftsQuery(q) ?: return null
        val hit = db.rows(
            """
            SELECT g.definition
              FROM glossary_fts f JOIN glossary g ON g.rowid = f.rowid
             WHERE glossary_fts MATCH ?
             ORDER BY g.rowid LIMIT 1
            """.trimIndent(), listOf(match),
        ) { st -> if (st.step()) st.textOrNull(0) else null }
        return shortDefinition(hit)
    }

    private fun shortDefinition(raw: String?): String? = raw.orEmpty().lineSequence()
        .map { it.trim() }.firstOrNull { it.isNotBlank() }?.take(260)

    // ───────────── cross-content search ─────────────

    /**
     * The only cross-content search sources the app can actually open, in one explicit table. A
     * source appears here only when both its reader route and its label are real, so
     * [readableSearchSources], [routeFor], [sourceFor] and [kindLabel] cannot drift into dead or
     * fabricated branches. Hidden `idx-*` feeds and search-only packs are deliberately absent —
     * a hit that opens an empty reader is worse than no hit (the ghost-hit guard below).
     */
    private class OpenSearchSource(
        val label: Source,
        val kind: String,
        val route: (externalId: String) -> String,
    )

    private val openSearchSources: Map<String, OpenSearchSource> = mapOf(
        "utd" to OpenSearchSource(Source.UpToDate, "UpToDate topic") { id -> "reader:utd:$id" },
        "drugs" to OpenSearchSource(Source.Drugs, "Drug") { id -> "drug:$id" },
    )

    /**
     * Sources whose content is actually installed *and readable*. The global index is a separate
     * pack: it can hold thousands of UpToDate/drug entries while those content packs are missing.
     * Without this gate a search shows confident hits that open an empty reader — the "ghost hit"
     * the clinical screens already avoid by hiding empty shelves. Only sources with a real route in
     * [openSearchSources] can qualify; broadening search needs a verified reader route first.
     */
    private fun readableSearchSources(): Set<String> {
        val out = HashSet<String>()
        if (utd() != null && "utd" in openSearchSources) out += "utd"
        if (drugsDb() != null && "drugs" in openSearchSources) out += "drugs"
        return out
    }

    override fun searchSourceHealth(): List<Pair<String, Boolean>> = listOf(
        "Global index" to (indexes() != null),
        "UpToDate" to (utd() != null),
        "Drug Reference" to (drugsDb() != null),
        "Sanford" to (sanfordDb() != null),
        "Glossary" to (glossaryDb() != null),
    )

    override fun search(query: String): List<SearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val match = ftsQuery(q) ?: return emptyList()
        val out = ArrayList<SearchHit>()

        // Cross-source index, restricted to sources the app can actually open. A result that leads
        // nowhere is worse than none; filtering before the query also stops unopenable hits from
        // filling the LIMIT and hiding the good ones.
        val sources = readableSearchSources()
        if (sources.isNotEmpty()) {
            val placeholders = sources.joinToString(",") { "?" }
            val sql = """
                SELECT e.source, e.kind, e.external_id, e.title, e.subtitle
                  FROM entries_fts f JOIN entries e ON e.id = f.rowid
                 WHERE entries_fts MATCH ? AND e.source IN ($placeholders)
                 -- No FTS5 rank/bm25 ordering: the bundled SQLite driver can crash natively on it.
                 ORDER BY e.id LIMIT 120
            """.trimIndent()
            indexes()?.rows(sql, listOf(match) + sources.sorted()) { st ->
                while (st.step()) {
                    val source = st.getText(0)
                    val rowSource = source.lowercase()
                    if (source !in sources && rowSource !in sources) continue
                    val route = routeFor(rowSource, st.getText(1), st.getText(2))
                    if (route.isNotBlank()) {
                        out += SearchHit(st.getText(3), kindLabel(rowSource, st.getText(1)), st.getText(4), sourceFor(rowSource), route)
                    }
                }
            }
        }

        // Sanford topics used to be a tab inside Drugs. They are Search-only now: read the verbatim
        // titles from the installed Sanford DB itself (no global-index entry needed) and open each
        // topic in the reader with its own `reader:sanford:<id>` route.
        sanfordTopics(q).take(40).forEach { topic ->
            out += SearchHit(
                title = topic.title,
                kind = "Sanford topic",
                summary = topic.subtitle,
                source = Source.Drugs,
                route = "reader:" + topic.id,
            )
        }

        // The glossary has its own index and its own screen; one hit per term, opening that term.
        glossaryDb()?.rows(
            """
            SELECT g.term, g.definition
              FROM glossary_fts f JOIN glossary g ON g.rowid = f.rowid
             WHERE glossary_fts MATCH ?
             ORDER BY g.rowid LIMIT 40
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

    // All four helpers read the same explicit table. routeFor() refuses a source with no real
    // route (empty string), which the search loop treats as "drop this hit" — no fabricated route.
    private fun routeFor(source: String, kind: String, externalId: String): String =
        openSearchSources[source.lowercase()]?.route?.invoke(externalId).orEmpty()

    private fun sourceFor(source: String): Source =
        openSearchSources[source.lowercase()]?.label ?: Source.QBank

    private fun kindLabel(source: String, kind: String): String =
        openSearchSources[source.lowercase()]?.kind
            ?: kind.replace('_', ' ').replaceFirstChar { it.uppercase() }

    // ───────────── drugs ─────────────

    private var drugsCache: List<RealDrug>? = null
    private var drugIdentitiesCache: List<RealDrug>? = null

    /**
     * Cheap startup list: id/name/class/source only. Deliberately does NOT read dosing rules, renal
     * adjustments or interactions — those are read by [realDrugs] at dose time against live rules.
     */
    override fun drugIdentities(): List<RealDrug> {
        drugIdentitiesCache?.let { return it }
        val db = drugsDb() ?: return emptyList()
        val out = ArrayList<RealDrug>()
        db.rows(
            "SELECT drug_id, generic_name, COALESCE(drug_class, '') FROM drugs ORDER BY generic_name COLLATE NOCASE",
        ) { st ->
            while (st.step()) {
                out += RealDrug(
                    drugId = st.getLong(0).toInt(), name = st.getText(1), drugClass = st.getText(2),
                    rules = emptyList(), renal = emptyList(), interactions = emptyList(),
                    source = "Drug reference",
                )
            }
        }
        drugIdentitiesCache = out
        return out
    }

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

    /**
     * Read exactly one monograph by id. Detail screens call this so opening a drug never loads the
     * ~2,663 identities plus every rule. Each child query is filtered by drug_id; the rule mapping
     * is identical to [realDrugs] so a dose shown here is byte-for-byte the same source rule.
     */
    override fun drugDetail(id: Int): RealDrug? {
        val db = drugsDb() ?: return null
        var base: RealDrug? = null
        db.rows(
            "SELECT drug_id, generic_name, COALESCE(drug_class, '') FROM drugs WHERE drug_id = ?",
            listOf(id),
        ) { st ->
            if (st.step()) {
                base = RealDrug(
                    drugId = st.getLong(0).toInt(), name = st.getText(1), drugClass = st.getText(2),
                    rules = emptyList(), renal = emptyList(), interactions = emptyList(),
                    source = "Drug reference",
                )
            }
        }
        val drug = base ?: return null
        val rules = ArrayList<RealDoseRule>()
        db.rows(
            """
             SELECT COALESCE(i.indication_text, ''), r.fixed_dose_low, r.fixed_dose_high,
                    r.mg_per_kg_low, r.mg_per_kg_high, COALESCE(r.dose_unit, ''), r.dose_basis,
                    r.divisions_per_day, r.frequency_code, r.max_mg_per_day, r.max_mg_per_dose,
                    r.max_mg_per_kg_day, r.max_mg_per_kg_dose, r.min_age_years, r.max_age_years,
                    r.max_weight_kg, r.route, COALESCE(r.population, ''), COALESCE(r.review_status, ''),
                    COALESCE(r.rx_ready, 0), r.source_name, r.notes
               FROM drug_dosing_rules r
               LEFT JOIN drug_indications i ON i.id = r.indication_id
              WHERE r.drug_id = ?
              ORDER BY r.source_priority DESC, r.id
            """.trimIndent(),
            listOf(id),
        ) { st ->
            while (st.step()) {
                val notes = st.textOrNull(21)
                rules += RealDoseRule(
                    indication = st.getText(0).ifBlank { "Dosing instruction" },
                    fixedMg = st.doubleOrNull(1) ?: st.doubleOrNull(2),
                    perKgLowMg = st.doubleOrNull(3),
                    perKgHighMg = st.doubleOrNull(4),
                    doseUnit = st.getText(5).ifBlank { "mg" },
                    doseBasis = st.textOrNull(6),
                    divisionsPerDay = st.doubleOrNull(7),
                    frequencyCode = st.textOrNull(8),
                    maxPerDayMg = st.doubleOrNull(9),
                    maxPerDoseMg = st.doubleOrNull(10),
                    maxPerKgDayMg = st.doubleOrNull(11),
                    maxPerKgDoseMg = st.doubleOrNull(12),
                    minAgeYears = st.doubleOrNull(13),
                    maxAgeYears = st.doubleOrNull(14),
                    maxWeightKg = st.doubleOrNull(15),
                    route = st.textOrNull(16),
                    population = st.getText(17),
                    reviewStatus = st.getText(18),
                    rxReady = st.getLong(19) != 0L,
                    sourceName = st.textOrNull(20),
                    fixedHighMg = st.doubleOrNull(2),
                    notes = notes,
                )
            }
        }
        val renal = ArrayList<RealRenalAdjust>()
        db.rows(
            """
             SELECT crcl_min, crcl_max, adjustment_factor, adjustment_text
               FROM drug_renal_adjust
              WHERE drug_id = ? AND adjustment_text IS NOT NULL AND adjustment_text <> ''
              ORDER BY id
            """.trimIndent(),
            listOf(id),
        ) { st ->
            while (st.step()) {
                renal += RealRenalAdjust(
                    crclMin = st.doubleOrNull(0), crclMax = st.doubleOrNull(1),
                    factor = st.doubleOrNull(2), text = st.getText(3),
                )
            }
        }
        val interactions = ArrayList<String>()
        db.rows(
            """
             SELECT interacting_name, COALESCE(severity, ''), mechanism
               FROM drug_interactions_quick
              WHERE drug_id = ?
              ORDER BY severity, id
            """.trimIndent(),
            listOf(id),
        ) { st ->
            while (st.step()) {
                val severity = st.getText(1)
                val mechanism = st.textOrNull(2)
                interactions += buildString {
                    append(st.getText(0))
                    if (severity.isNotBlank()) append(" · ").append(severity)
                    if (!mechanism.isNullOrBlank()) append(" — ").append(mechanism)
                }
            }
        }
        return drug.copy(rules = rules, renal = renal, interactions = interactions)
    }

    // ───────────── quiz ─────────────

    private data class QuizDb(
        val pack: String, val rel: String, val name: String, val id: Int,
        val family: String, val iconPath: String?, val subject: String = "",
        val origin: String = "",
        val sourceId: String = "", val sourceTitle: String = "",
    )

    /**
     * Identity of the source database a bank was read from. Install folders and pack ids are only
     * containers: several `medos-data` folders can hold banks from one source. The recorded source
     * artifact identity wins, then its own name/path, then the pack's own title — never the folder.
     * Values come verbatim from the pack manifest; the display title only loses a file extension.
     */
    private fun sourceIdentity(pack: InstalledPack, rel: String): Pair<String, String> {
        val m = pack.manifest
        val meta = m.dbMeta[rel]
        // The DB artifact is the identity: a shared source DB in several packs is one source.
        val id = meta?.sourceSha.orEmpty().trim().ifBlank {
            m.entries.firstOrNull { it.path == rel }?.sha256.orEmpty().trim()
        }
        fun clean(raw: String): String {
            val name = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            val stem = listOf(".sqlite3", ".sqlite", ".db", ".zip")
                .firstOrNull { name.endsWith(it, true) }
                ?.let { name.dropLast(it.length) } ?: name
            val unprefixed = when {
                stem.startsWith("medos-", true) -> stem.drop(6)
                stem.startsWith("incoming-", true) -> stem.drop(9)
                else -> stem
            }
            return unprefixed.trim()
        }
        val title = clean(meta?.sourceTitle.orEmpty())
            .ifBlank { clean(m.vendor) }
            .ifBlank { clean(m.title) }
            .ifBlank { clean(rel.substringAfterLast('/').substringAfterLast('\\')) }
            .ifBlank { clean(pack.title) }
            .ifBlank { "Medical Database" }
        return id to title
    }

    private var quizDbs: List<QuizDb>? = null
    private var quizBanksCache: List<QuizBank>? = null

    /**
     * A bank's name is the source string verbatim: no pack-id or vendor prefix removal, no path or
     * extension stripping, no case change, no token appended. The database's own file name (as
     * recorded in the manifest) is the bank; the pack title is only a fallback when no DB path is
     * available. Step detection lives in QBankFamily.stepOf and never rewrites a name.
     */
    private fun bankName(packTitle: String, rel: String): String {
        val raw = rel.substringAfterLast('/').substringAfterLast('\\')
        return raw.ifBlank { packTitle }.ifBlank { "Medical Database" }
    }

    /**
     * Bank family from the pack's own title, not a hard-coded list: the first word groups the four
     * UWorld packs under "UWorld", the NBME forms under "NBME", and so on. Falls back to the source
     * field, then to a neutral label, so a pack with an unusual title is still reachable.
     */
    private fun bankFamily(title: String, source: String): String {
        val fromTitle = title.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        if (fromTitle.isNotBlank()) return fromTitle
        return source.trim().split(Regex("\\s+")).firstOrNull().orEmpty().ifBlank { "Question banks" }
    }

    /**
     * A bank's own icon, as recorded in the pack manifest beside its database (NBME ships nbme.jpg,
     * UWorld uworld.png, AMBOSS amboss.png, Mehlman mehlman.png, …). Only a small, already-present
     * image in the same directory qualifies — question media folders and lazy ZIP entries are
     * excluded — so nothing is invented here and a first composition cannot materialise an entry.
     */
    private fun bankIcon(pack: InstalledPack, rel: String): String? {
        val dir = rel.substringBeforeLast('/')
        val images = pack.manifest.entries.filter { e ->
            !e.isLazy && e.path.substringBeforeLast('/') == dir && e.bytes in 1..256_000 &&
                (e.path.endsWith(".png", true) || e.path.endsWith(".jpg", true) ||
                    e.path.endsWith(".jpeg", true) || e.path.endsWith(".webp", true))
        }
        if (images.isEmpty()) return null
        val known = listOf("uworld.png", "amboss.png", "mehlman.png", "nbme.jpg", "mksap19.png", "icon.png", "logo.png")
        return known.firstNotNullOfOrNull { k -> images.firstOrNull { it.path.endsWith("/$k", true) } }?.path
            ?: images.minByOrNull { it.bytes }?.path
    }

    /**
     * A pack the user imported, as recorded by the converter at install time. The converter groups
     * imports by family, so an imported NBME archive can carry the same `medos-qbanks` id as our
     * shipped PC-data pack. The manifest's own origin fields — never the vendor/family name — decide
     * which lane the bank belongs to.
     */
    private fun packOrigin(pack: InstalledPack): String {
        val declared = pack.manifest.origin.trim().lowercase()
        if (declared == "first_party" || declared == "imported") return declared
        // Migration for manifests written before the field existed: a catalog id or an official
        // qbank id names our own data; anything else was brought in by the user.
        val id = pack.id.trim()
        val catalog = ModuleFamily.entries.any { it != ModuleFamily.OTHER && it.id.equals(id, true) } ||
            id.startsWith("qbank-", true) || id.contains("-qbank", true)
        return if (catalog) "first_party" else "imported"
    }

    /** Every installed pack's database that has the Q-Bank `Questions`/`Answers` pair. */
    private fun discoverQuizDbs(): List<QuizDb> {
        quizDbs?.let { return it }
        val out = ArrayList<QuizDb>()
        val used = HashSet<Int>()
        for (pack in store.installed()) {
            val rels = pack.manifest.tables.keys.filter { rel ->
                val names = pack.manifest.tables[rel].orEmpty().map { it.name }.toSet()
                "Questions" in names && "Answers" in names
            }
            if (rels.isEmpty()) continue
            // A grouped family module already carries the label the user expects ("AMBOSS",
            // "Question Banks", …); only loose/official packs need the first-word fallback.
            val packFamilyEnum = ModuleFamily.ofPack(pack.id, pack.title, pack.manifest.source)
            val packFamily = packFamilyEnum?.title ?: bankFamily(pack.title, pack.manifest.source)
            val genericPack = packFamilyEnum == null || packFamilyEnum == ModuleFamily.OTHER
            val origin = packOrigin(pack)
            for (rel in rels) {
                val iconPath = bankIcon(pack, rel)
                // Path-derived naming metadata (stored at compat import). For generic packs built
                // before the field existed, parse the path live so an existing install benefits too.
                // Bank names are verbatim; these tokens only feed families/subjects and step headers.
                val meta = pack.manifest.dbMeta[rel]?.takeIf { it.family.isNotBlank() || it.subject.isNotBlank() }
                    ?: if (genericPack) ModuleFamily.subjectTokens(rel)?.let { PackContentMeta(it.first, it.second) }
                    else null
                val subjectToken = meta?.subject.orEmpty()
                val (sourceId, sourceTitle) = sourceIdentity(pack, rel)
                // Data-first: manifest/path metadata decides new families; the legacy alias list
                // inside familyTitle keeps shipped vendor labels byte-for-byte unchanged.
                val family = familyTitle(
                    familyMeta = packFamily,
                    dbMetaFamily = meta?.family.orEmpty(),
                    path = rel,
                    packId = pack.id,
                )
                val name = bankName(pack.title, rel)
                var id = (pack.id + "/" + rel).hashCode() and 0x7fffffff
                if (id == 0) id = 1
                while (!used.add(id)) id = if (id == Int.MAX_VALUE) 1 else id + 1
                out += QuizDb(pack.id, rel, name, id, family, iconPath, subjectToken, origin, sourceId, sourceTitle)
            }
        }
        val sorted = out.sortedBy { it.name.lowercase() }
        quizDbs = sorted
        return sorted
    }

    /**
     * Counts per subject/system id. The source stores `subId`/`sysId` as a single id in some banks
     * and as a comma-separated list in others (AMBOSS, Mehlman), so each token is counted.
     */
    private fun tokenCounts(conn: SQLiteConnection, column: String): Map<Int, Int> {
        val out = HashMap<Int, Int>()
        conn.rows("SELECT CAST($column AS TEXT), count(*) FROM Questions GROUP BY $column") { st ->
            while (st.step()) {
                val raw = st.textOrNull(0) ?: continue
                val n = st.getLong(1).toInt()
                for (part in raw.split(',')) {
                    val id = part.trim().toIntOrNull() ?: continue
                    out[id] = (out[id] ?: 0) + n
                }
            }
        }
        return out
    }

    override fun quizBanks(): List<QuizBank> {
        quizBanksCache?.let { return it }
        val banks = discoverQuizDbs().mapNotNull { qdb ->
            val conn = db(qdb.pack, qdb.rel) ?: return@mapNotNull null
            val total = conn.rows("SELECT count(*) FROM Questions") { st ->
                if (st.step()) st.getLong(0).toInt() else 0
            } ?: 0
            val subCounts = tokenCounts(conn, "subId")
            val sysCounts = tokenCounts(conn, "sysId")
            val subjects = ArrayList<QuizSubject>()
            conn.rows("SELECT id, name, count FROM Subjects ORDER BY id") { st ->
                while (st.step()) {
                    val id = st.getLong(0).toInt()
                    val name = st.textOrNull(1)?.trim().orEmpty().ifBlank { "Subject $id" }
                    val source = st.longOrNull(2)?.toInt() ?: 0
                    subjects += QuizSubject(id, name, source, subCounts[id] ?: 0, qdb.id)
                }
            }
            val systems = ArrayList<QuizSystem>()
            conn.rows("SELECT id, name, count FROM Systems ORDER BY id") { st ->
                while (st.step()) {
                    val id = st.getLong(0).toInt()
                    val name = st.textOrNull(1)?.trim().orEmpty().ifBlank { "System $id" }
                    systems += QuizSystem(id, name, sysCounts[id] ?: 0)
                }
            }
            // A bank with no usable Subjects table (or with ids the source never linked to a
            // question) still has to be answerable: offer the whole bank as one subject.
            if (subjects.none { it.questionCount > 0 } && total > 0) {
                subjects.clear()
                subjects += QuizSubject(-1, "All questions", total, total, qdb.id)
            }
            QuizBank(
                qdb.id, qdb.name, qdb.pack, total, subjects, systems, qdb.family,
                rel = qdb.rel, subjectToken = qdb.subject, iconPath = qdb.iconPath,
                origin = qdb.origin, external = qdb.origin == "imported",
                sourceId = qdb.sourceId, sourceTitle = qdb.sourceTitle,
            )
        }
        quizBanksCache = banks
        return banks
    }

    /** Decrypting a whole bank is CPU-bound; keep the last few blocks so navigation back is instant. */
    private val quizQuestionsCache = LinkedHashMap<String, List<QuizQuestion>>(16, 0.75f, true)

    private fun cacheQuizQuestions(key: String, value: List<QuizQuestion>) {
        if (quizQuestionsCache.size >= 8) quizQuestionsCache.remove(quizQuestionsCache.keys.first())
        quizQuestionsCache[key] = value
    }

    private val MEDIA_SRC_RE = Regex(
        """<(?:img|video|audio|source)\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    /** Resolved image paths plus how many refs could not be found in the installed pack. */
    private data class ImageRefs(val paths: List<String>, val missing: Int)

    /** Aggregated, bounded counters for one question load — no paths or HTML reach diagnostics. */
    private data class MediaStats(
        var refs: Int = 0, var found: Int = 0, var missing: Int = 0,
        var decryptFailed: Int = 0, var elapsedMs: Long = 0,
    )

    /**
     * Plaintext media for the display path only: vendor files are never written to. Entries are
     * keyed by source path + length + mtime, written through a tmp file and atomic rename, and
     * evicted LRU at 24 files / 48 MB. One in-flight set coalesces duplicate work per source.
     */
    private class DecryptedMediaCache(private val root: File) {
        private class Entry(val path: String, val bytes: Long, val owned: Boolean)

        private val lock = Any()
        private val entries = LinkedHashMap<String, Entry>(32, 0.75f, true)
        private val inFlight = HashSet<String>()
        private var totalBytes = 0L

        fun resolve(source: File): String? {
            val key = source.absolutePath + '\u0000' + source.length() + '\u0000' + source.lastModified()
            var waited = 0L
            var acquired = false
            while (!acquired) {
                synchronized(lock) {
                    entries[key]?.let { return it.path }
                    acquired = inFlight.add(key)
                }
                if (acquired) break
                // Another caller is already decrypting this exact source; wait for its result.
                synchronized(lock) {
                    while (inFlight.contains(key) && waited < 2_000L) {
                        (lock as java.lang.Object).wait(50L)
                        waited += 50L
                    }
                    if (inFlight.contains(key)) return null
                }
            }
            return try {
                val sourceLength = source.length()
                if (sourceLength <= 0L || sourceLength > QBankCrypto.MAX_MEDIA_BYTES) return null
                val cipher = runCatching { source.readBytes() }.getOrNull() ?: return null
                val plain = QBankCrypto.decryptMedia(cipher, source.name)
                if (plain == null) {
                    // Already plain media (unencrypted pack asset) — use the source as-is.
                    if (QBankCrypto.looksLikeMedia(cipher)) {
                        return synchronized(lock) {
                            entries[key]?.let { return@synchronized it.path }
                            val entry = Entry(source.absolutePath, sourceLength, owned = false)
                            entries[key] = entry
                            entry.path
                        }
                    }
                    return null
                }
                if (plain.isEmpty() || plain.size > CACHE_BYTES) return null
                val out = File(root, shortHash(key) + extension(source.name))
                if (!out.isFile) {
                    val writeOk = runCatching {
                        root.mkdirs()
                        val tmp = File(root, ".tmp-${shortHash(key)}-${System.nanoTime()}")
                        try {
                            tmp.writeBytes(plain)
                            val moved = runCatching {
                                Files.move(
                                    tmp.toPath(), out.toPath(),
                                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
                                )
                            }.getOrElse {
                                runCatching {
                                    Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
                                }.getOrNull()
                            }
                            moved != null
                        } finally {
                            if (tmp.isFile) runCatching { tmp.delete() }
                        }
                    }.getOrDefault(false)
                    if (!writeOk) return null
                }
                synchronized(lock) {
                    entries[key]?.let { return it.path }
                    val entry = Entry(out.absolutePath, plain.size.toLong(), owned = true)
                    entries[key] = entry
                    totalBytes += entry.bytes
                    while (entries.size > CACHE_FILES || totalBytes > CACHE_BYTES) {
                        val oldest = entries.entries.first()
                        entries.remove(oldest.key)
                        if (oldest.value.owned) {
                            totalBytes -= oldest.value.bytes
                            runCatching { File(oldest.value.path).delete() }
                        }
                    }
                    entry.path
                }
            } finally {
                synchronized(lock) { inFlight.remove(key); (lock as java.lang.Object).notifyAll() }
            }
        }

        private fun shortHash(key: String): String =
            MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8))
                .take(8).joinToString("") { "%02x".format(it) }

        private fun extension(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot in 0 until name.length - 1 && name.length - dot <= 8) name.substring(dot) else ""
        }

        private companion object {
            const val CACHE_FILES = 24
            const val CACHE_BYTES = 48L * 1024 * 1024
        }
    }

    private val decryptedMediaCache by lazy { DecryptedMediaCache(File(store.root, ".cache/qbank-media")) }

    /**
     * One filename index per database directory, built once. The old code walked the pack tree for
     * every image ref in every question; with hundreds of questions that meant thousands of stat
     * calls before the first figure appeared. Direct files win, then immediate subdirectories, then
     * the bounded tree walk — the same priority the old per-ref lookup used.
     */
    private val mediaIndex = LinkedHashMap<String, Map<String, String>>(8, 0.75f, true)

    private fun mediaIndexFor(dir: java.io.File): Map<String, String> {
        val key = dir.normalize().absolutePath
        synchronized(mediaIndex) { mediaIndex[key]?.let { return it } }
        val found = LinkedHashMap<String, String>()
        runCatching {
            dir.listFiles()?.forEach { f -> if (f.isFile) found.putIfAbsent(f.name.lowercase(), f.absolutePath) }
            dir.listFiles()?.filter { it.isDirectory }?.forEach { sub ->
                runCatching {
                    sub.listFiles()?.forEach { f ->
                        if (f.isFile) found.putIfAbsent(f.name.lowercase(), f.absolutePath)
                    }
                }
            }
            dir.walkTopDown().maxDepth(3).filter { it.isFile }.forEach { f ->
                found.putIfAbsent(f.name.lowercase(), f.absolutePath)
            }
        }
        val built = found.toMap()
        synchronized(mediaIndex) {
            if (mediaIndex.size >= 8) mediaIndex.remove(mediaIndex.keys.first())
            mediaIndex[key] = built
        }
        return built
    }

    /**
     * Resolve media refs from HTML against the installed DB's sibling files, never the network.
     * Decryption is opt-in for `<img src>` refs only; a failure keeps the original path and is
     * counted separately — it is never reported as a missing file.
     */
    private fun resolveImagePaths(
        refs: List<String>, dbPath: String?, stats: MediaStats? = null, decrypt: Boolean = false,
    ): ImageRefs {
        if (refs.isEmpty()) return ImageRefs(emptyList(), 0)
        if (dbPath.isNullOrBlank()) return ImageRefs(emptyList(), refs.size)
        val dir = File(dbPath).parentFile ?: return ImageRefs(emptyList(), refs.size)
        val mark = Diagnostics.mark()
        val index = mediaIndexFor(dir)
        val out = ArrayList<String>(refs.size)
        var missing = 0
        for (src in refs) {
            val clean = src.substringBefore('?').substringBefore('#')
            if (clean.isBlank()) continue
            val f = File(dir, clean)
            val hit = if (f.isFile) f.absolutePath
            else clean.substringAfterLast('/').takeIf { it.isNotBlank() }?.let { index[it.lowercase()] }
            if (hit == null) {
                missing++
                continue
            }
            val path = if (decrypt) {
                decryptedMediaCache.resolve(File(hit)) ?: run {
                    stats?.let { it.decryptFailed++ }
                    hit
                }
            } else hit
            out += path
        }
        val resolved = out.distinct()
        if (stats != null) {
            stats.found += resolved.size
            stats.missing += missing
            stats.refs += resolved.size + missing
            stats.elapsedMs += Diagnostics.elapsedMs(mark)
        }
        return ImageRefs(resolved, missing)
    }

    private fun quizImagePaths(raw: String?, dbPath: String?, stats: MediaStats? = null): ImageRefs {
        if (raw.isNullOrBlank()) return ImageRefs(emptyList(), 0)
        val markup = if (raw.startsWith("medos-plain:")) raw.removePrefix("medos-plain:") else raw
        val refs = MEDIA_SRC_RE.findAll(markup)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() && !it.startsWith("data:", true) && !it.startsWith("http://", true) && !it.startsWith("https://", true) }
            .distinct()
            .toList()
        return resolveImagePaths(refs, dbPath, stats, decrypt = true)
    }

    private fun resolveSectionImages(sections: List<ReaderSection>, dbPath: String?): List<ReaderSection> =
        sections.map { s ->
            if (s.images.isEmpty()) s
            else s.copy(images = resolveImagePaths(s.images, dbPath, decrypt = true).paths)
        }

    override fun quizQuestions(
        bankId: Int, subjectId: Int?, systemId: Int?, limit: Int, subjectIds: Set<Int>?,
        offset: Int, questionIds: Set<Int>?,
    ): List<QuizQuestion> {
        val mark = Diagnostics.mark()
        val stats = MediaStats()
        val result = quizQuestionsBlock(
            bankId, subjectId, systemId, limit, subjectIds, offset, questionIds, stats,
        )
        diagnostic(
            RepoDiagnostic(
                "qbank_block_load", target = "qbank",
                kv = Diagnostics.sanitizeKv(
                    "bank" to bankId, "limit" to limit, "offset" to offset,
                    "ids" to (questionIds?.size ?: 0), "questions" to result.size,
                ),
                durMs = Diagnostics.elapsedMs(mark),
                out = if (result.isEmpty() && questionIds != null) Diagnostics.Out.WARN else Diagnostics.Out.OK,
            ),
        )
        if (stats.refs > 0) {
            diagnostic(
                RepoDiagnostic(
                    "media_resolve", target = "qbank",
                    kv = Diagnostics.sanitizeKv(
                        "refs" to stats.refs, "found" to stats.found, "missing" to stats.missing,
                        "decrypt-failed" to stats.decryptFailed,
                    ),
                    durMs = stats.elapsedMs,
                    out = if (stats.missing > 0) Diagnostics.Out.WARN else Diagnostics.Out.OK,
                ),
            )
        }
        return result
    }

    private fun quizQuestionsBlock(
        bankId: Int, subjectId: Int?, systemId: Int?, limit: Int, subjectIds: Set<Int>?,
        offset: Int, questionIds: Set<Int>?, stats: MediaStats,
    ): List<QuizQuestion> {
        val mixed = subjectIds?.takeIf { it.isNotEmpty() }?.sorted()?.toSet()
        // Canonical explicit ids are part of the key: a redo of {7,9} must never reuse {8,9}.
        val wanted = questionIds?.map { it.toLong() }?.filter { it > 0 }?.distinct()?.sorted()
        if (questionIds != null && wanted.isNullOrEmpty()) return emptyList()
        val idSignature = wanted?.joinToString(",").orEmpty()
        val cacheKey = "$bankId|$subjectId|$systemId|$limit|$offset|" +
            "${mixed?.joinToString(",").orEmpty()}|$idSignature"
        synchronized(quizQuestionsCache) { quizQuestionsCache[cacheKey]?.let { return it } }
        if (limit <= 0 || offset < 0) return emptyList()
        val bank = discoverQuizDbs().firstOrNull { it.id == bankId } ?: return emptyList()
        val conn = db(bank.pack, bank.rel) ?: return emptyList()
        val dbPath = store.file(bank.pack, bank.rel)

        // subId/sysId are single ids in some banks and comma-separated lists in others, so match
        // the id as a whole token instead of comparing the column directly.
        val where = ArrayList<String>()
        val args = ArrayList<Any?>()
        if (mixed != null) {
            // Mixed blocks OR the chosen subjects; the subId column holds one id or a comma list.
            val marks = mixed.joinToString(" OR ") { "(',' || CAST(q.subId AS TEXT) || ',') LIKE ?" }
            where += "($marks)"
            mixed.forEach { args += "%,$it,%" }
        } else if (subjectId != null && subjectId >= 0) {
            where += "(',' || CAST(q.subId AS TEXT) || ',') LIKE ?"
            args += "%,$subjectId,%"
        }
        if (systemId != null) {
            where += "(',' || CAST(q.sysId AS TEXT) || ',') LIKE ?"
            args += "%,$systemId,%"
        }
        val filter = if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")

        // A hint may live in the pack's own `hint` column, or be derived from the real title and
        // answer statistics the vendor DB already has. Never invent one: with no data, no hint.
        val columns = conn.rows("PRAGMA table_info(Questions)") { st ->
            buildSet { while (st.step()) add(st.textOrNull(1) ?: "") }
        }.orEmpty()
        val hintExpr = if ("hint" in columns) "q.hint" else "NULL"
        val pplExpr = if ("pplTaken" in columns) "q.pplTaken" else "NULL"
        val corrExpr = if ("corrTaken" in columns) "q.corrTaken" else "NULL"

        data class RawQuestion(
            val id: Long, val question: String?, val explanation: String?,
            val corrAns: Long?, val title: String?, val subId: String?,
            val hint: String?, val ppl: Double?, val corr: Double?,
        )
        val select = "SELECT q.id, q.question, q.explanation, q.corrAns, q.title, q.subId, " +
            "$hintExpr, $pplExpr, $corrExpr FROM Questions q"
        fun readRows(sql: String, sqlArgs: List<Any?>) = conn.rows(sql, sqlArgs) { st ->
            buildList {
                while (st.step()) add(RawQuestion(
                    st.getLong(0), st.textOrNull(1), st.textOrNull(2),
                    st.longOrNull(3), st.textOrNull(4), st.textOrNull(5),
                    st.textOrNull(6), st.doubleOrNull(7), st.doubleOrNull(8),
                ))
            }
        }.orEmpty()

        // Read only the rows the block needs. A 40-question block touches 40 rows, not all 3,659 in
        // the bank, so the first prompt is on screen in milliseconds instead of after a full decrypt.
        // Explicit-id callers read only their own ids, in bounded chunks under SQLite's variable cap.
        val selected = if (wanted != null) {
            val all = ArrayList<RawQuestion>()
            for (chunk in wanted.chunked(900)) {
                val marks = chunk.joinToString(",") { "?" }
                val chunkWhere = if (where.isEmpty()) " WHERE q.id IN ($marks)"
                else "$filter AND q.id IN ($marks)"
                all += readRows(
                    "$select$chunkWhere ORDER BY q.id",
                    args + chunk.map { it as Any? },
                )
            }
            all.sortedBy { it.id }.drop(offset).take(limit)
        } else {
            readRows("$select$filter ORDER BY q.id LIMIT ? OFFSET ?", args + limit + offset)
        }
        if (selected.isEmpty()) {
            synchronized(quizQuestionsCache) { cacheQuizQuestions(cacheKey, emptyList()) }
            return emptyList()
        }

        // rows() holds queryLock while its block runs. Read raw strings inside it, then decrypt
        // outside it: PBKDF2 + AES + gzip over thousands of cells would block Search for seconds.
        // Answers/refs are fetched in id chunks too: no join over the whole subject, and no query
        // with more than 900 bind variables even for a full-bank export.
        val ids = selected.map { it.id }
        data class RawAnswer(val qid: Long, val answerId: Long, val text: String?, val pct: Long?)
        val rawAnswers = ArrayList<RawAnswer>()
        data class RawRef(val qid: Long, val title: String, val link: String?)
        val rawRefs = ArrayList<RawRef>()
        for (chunk in ids.chunked(900)) {
            val marks = chunk.joinToString(",") { "?" }
            val idArgs = chunk.map { it as Any? }
            conn.rows(
                "SELECT a.qId, a.answerId, a.answerText, a.correctPercentage FROM Answers a " +
                    "WHERE a.qId IN ($marks) ORDER BY a.qId, a.answerId",
                idArgs,
            ) { st ->
                while (st.step()) rawAnswers += RawAnswer(
                    st.getLong(0), st.getLong(1), st.textOrNull(2), st.longOrNull(3),
                )
            }
            conn.rows(
                "SELECT r.qId, r.refTitle, r.refLink FROM Refs r " +
                    "WHERE r.qId IN ($marks) ORDER BY r.qId, r.id",
                idArgs,
            ) { st ->
                while (st.step()) {
                    val title = st.textOrNull(1) ?: continue
                    if (title.isNotBlank()) rawRefs += RawRef(st.getLong(0), title, st.textOrNull(2))
                }
            }
        }

        val schemes = HashSet<QBankCrypto.Scheme>()
        val answers = HashMap<Long, MutableList<QuizAnswer>>()
        for (a in rawAnswers) {
            val d = QBankCrypto.decrypt(a.qid.toInt(), a.text)
            schemes += d.scheme
            answers.getOrPut(a.qid) { ArrayList() } += QuizAnswer(
                answerId = a.answerId.toInt(),
                text = quizDisplayText(d.text),
                correctPercentage = a.pct?.toInt(),
            )
        }
        val refs = HashMap<Long, MutableList<QuizRef>>()
        for (r in rawRefs) refs.getOrPut(r.qid) { ArrayList() } += QuizRef(r.title, r.link)

        val result = selected.map { r ->
            val q = QBankCrypto.decrypt(r.id.toInt(), r.question)
            val e = QBankCrypto.decrypt(r.id.toInt(), r.explanation)
            schemes += q.scheme
            schemes += e.scheme
            val sub = r.subId?.substringBefore(',')?.trim()?.toIntOrNull()
            val promptImgs = quizImagePaths(q.text, dbPath, stats)
            val explImgs = quizImagePaths(e.text, dbPath, stats)
            QuizQuestion(
                id = r.id.toInt(),
                subjectId = sub ?: subjectId ?: 0,
                sourceId = r.title,
                sourceKind = bank.name,
                prompt = quizDisplayText(q.text),
                explanation = quizDisplayText(e.text),
                correctAnswerId = r.corrAns?.toInt() ?: -1,
                answers = answers[r.id].orEmpty(),
                refs = refs[r.id].orEmpty(),
                hint = hintFrom(r.hint, r.title, r.ppl, r.corr),
                scheme = when {
                    QBankCrypto.Scheme.Failed in schemes -> "failed"
                    QBankCrypto.Scheme.V2 in schemes -> "v2"
                    QBankCrypto.Scheme.Legacy in schemes -> "legacy"
                    else -> "plain"
                },
                promptImages = promptImgs.paths,
                explanationImages = explImgs.paths,
                missingMedia = promptImgs.missing + explImgs.missing,
            )
        }
        synchronized(quizQuestionsCache) { cacheQuizQuestions(cacheKey, result) }
        return result
    }

    override fun invalidate() {
        val mark = Diagnostics.mark()
        var closed = 0
        quizDbs = null
        quizBanksCache = null
        synchronized(quizQuestionsCache) { quizQuestionsCache.clear() }
        synchronized(mediaIndex) { mediaIndex.clear() }
        drugsCache = null
        docsCache = null
        clinicalCache = null
        libraryDbs = null
        genericDbIndexCache = null
        statusCache = null
        synchronized(tableIndexLock) { tableIndex = null }
        // Snapshot under the map lock, then close each connection under its own statement lock,
        // OUTSIDE the map lock. No global lock and never write(map) → read(connection) nesting.
        val toClose = synchronized(connections) {
            val copy = connections.values.toList()
            connections.clear()
            copy
        }
        toClose.forEach { conn ->
            synchronized(conn) { if (runCatching { conn.close() }.isSuccess) closed++ }
        }
        // Tells the UI its snapshot is stale; the reload happens off the main thread.
        _changes.value = _changes.value + 1
        diagnostic(
            RepoDiagnostic(
                "cache_invalidate", target = "repo",
                kv = Diagnostics.sanitizeKv("closed" to closed),
                durMs = Diagnostics.elapsedMs(mark),
            ),
        )
    }

    /**
     * Refresh just one freshly installed pack so a report can sample it immediately. This closes
     * that pack's connections and media index and forgets its bank caches, but never publishes a
     * global [changes] tick: the import flow does that once the installed list is really different.
     */
    override fun invalidatePack(packId: String) {
        val mark = Diagnostics.mark()
        val dir = store.find(packId)?.directory?.let { raw ->
            runCatching { java.io.File(raw).canonicalPath }.getOrNull()
        }
        val prefix = dir?.let { it + java.io.File.separator }
        fun underPack(path: String): Boolean {
            val canonical = runCatching { java.io.File(path).canonicalPath }.getOrNull() ?: return false
            return canonical == dir || (prefix != null && canonical.startsWith(prefix))
        }

        // discoverQuizDbs reads manifests only, so this stays cheap and opens nothing.
        val bankIds = discoverQuizDbs().filter { it.pack == packId }.map { it.id }.toSet()
        quizDbs = null
        quizBanksCache = null
        synchronized(quizQuestionsCache) {
            for (key in quizQuestionsCache.keys.toList()) {
                val id = key.substringBefore('|').toIntOrNull()
                if (bankIds.isEmpty() || (id != null && id in bankIds)) quizQuestionsCache.remove(key)
            }
        }
        if (dir != null) {
            synchronized(mediaIndex) {
                for (key in mediaIndex.keys.toList()) {
                    if (key == dir || (prefix != null && key.startsWith(prefix))) mediaIndex.remove(key)
                }
            }
        }
        synchronized(tableIndexLock) { tableIndex = null }

        // Snapshot under the map lock, then close each matching connection under its own lock.
        val toClose = synchronized(connections) {
            val copy = connections.filterKeys(::underPack)
            copy.keys.forEach { connections.remove(it) }
            copy.values.toList()
        }
        var closed = 0
        toClose.forEach { conn ->
            synchronized(conn) { if (runCatching { conn.close() }.isSuccess) closed++ }
        }
        diagnostic(
            RepoDiagnostic(
                "cache_invalidate_pack", target = "repo",
                kv = Diagnostics.sanitizeKv("banks" to bankIds.size, "closed" to closed),
                durMs = Diagnostics.elapsedMs(mark),
            ),
        )
    }

    // ───────────── status ─────────────

    /** Status is derived from manifest counts only and keyed by the one published fingerprint. */
    private var statusCache: Pair<String, DataStatus>? = null

    override fun dataStatus(fingerprint: String): DataStatus {
        val mark = Diagnostics.mark()
        statusCache?.let { (fp, cached) ->
            if (fp == fingerprint && fingerprint.isNotEmpty()) return cached
        }
        val packs = store.installedSnapshot()
        if (packs.isEmpty()) {
            diagnostic(
                RepoDiagnostic(
                    "data_status", target = "repo", kv = Diagnostics.sanitizeKv("installed" to 0),
                    durMs = Diagnostics.elapsedMs(mark), out = Diagnostics.Out.WARN,
                    reason = Diagnostics.Reason.NO_PACK,
                ),
            )
            return DataStatus()
        }
        val counts = LinkedHashMap<String, Int>()
        val tableRows = HashMap<String, Int>()
        for (pack in packs) {
            for (tables in pack.manifest.tables.values) {
                for (t in tables) {
                    val rows = t.rows ?: continue
                    counts["${pack.id} · ${t.name}"] = rows.toInt()
                    tableRows.merge(t.name.lowercase(), rows.toInt(), Int::plus)
                }
            }
        }
        val tests = ArrayList<DataSelfTest>()
        // Manifest row counts are display estimates only; they never gate a dose decision.
        fun manifestTest(label: String, table: String, detail: (Int) -> String) {
            val n = tableRows[table.lowercase()] ?: return
            tests += DataSelfTest(label, n > 0, detail(n))
        }
        manifestTest("UpToDate topics", "topics") { "$it topics readable" }
        manifestTest("Glossary", "glossary") { "$it terms readable" }
        manifestTest("Drug reference", "drugs") { "$it drugs readable" }
        if (tableRows.containsKey("entries") || tableRows.containsKey("entries_fts")) {
            tests += DataSelfTest("Global search", true, "Cross-source index readable")
        }
        for (pack in packs) {
            tests += DataSelfTest(pack.title, pack.bytesOnDisk > 0, "${pack.manifest.entries.size} files, ${gb(pack.bytesOnDisk)}")
        }
        val status = DataStatus(
            installed = true,
            fingerprint = fingerprint,
            counts = counts,
            tests = tests,
            sizeBytes = packs.sumOf { it.bytesOnDisk },
        )
        if (fingerprint.isNotEmpty()) statusCache = fingerprint to status
        diagnostic(
            RepoDiagnostic(
                "data_status", target = "repo",
                kv = Diagnostics.sanitizeKv("installed" to packs.size, "tests" to tests.size, "rows" to counts.values.sum()),
                durMs = Diagnostics.elapsedMs(mark),
            ),
        )
        return status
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

    private var genericDbIndexCache: List<GenericDbRef>? = null

    /**
     * Metadata for every SQLite file in installed packs, including nested/unknown-schema ones that
     * no reader handles. Table names come from a bounded read of the file's own `sqlite_master`;
     * row counts reuse the manifest's known values when present, otherwise a bounded count(*).
     * Nothing is invented, and an unreadable file is skipped with a warning. This is the only path
     * by which an unknown DB becomes visible in the UI; it opens
     * no row browser and exposes no `data:`/`table:`/`file:` route (Phase 9 invariant).
     */
    override fun genericDbIndex(): List<GenericDbRef> {
        val mark = Diagnostics.mark()
        genericDbIndexCache?.let {
            diagnostic(
                RepoDiagnostic(
                    "db_index", target = "repo",
                    kv = Diagnostics.sanitizeKv("dbs" to it.size, "cached" to true),
                    durMs = Diagnostics.elapsedMs(mark),
                ),
            )
            return it
        }
        val out = ArrayList<GenericDbRef>()
        var seen = 0
        var skipped = 0
        for (pack in store.installed()) {
            if (seen >= MAX_GENERIC_DBS) break
            for ((rel, declared) in pack.manifest.tables) {
                if (seen >= MAX_GENERIC_DBS) break
                // Skip non-SQLite payloads by file signature BEFORE opening a connection. Indexes
                // such as umls.sqlite / book_chapter_index.sqlite are not SQLite databases; opening
                // them threw at step() time and cost a full exception path on every cold start.
                if (!isSqliteFile(pack, rel)) {
                    warnGenericDb("${pack.id}:$rel", null)
                    skipped++
                    continue
                }
                // A corrupt/encrypted/unknown DB can still throw from sqlite_master or count(*) at
                // step() time — rows() only guards prepare(), so the exception used to escape reload()
                // and crash the app. Guard the whole per-file read and skip just that file: one bad DB
                // must never stop the other packs from being indexed (BUGFIX).
                val ref = runCatching { genericDbRef(pack, rel, declared) }
                    .onFailure { warnGenericDb("${pack.id}:$rel", it); skipped++ }
                    .getOrNull() ?: continue
                out += ref
                seen++
            }
        }
        // Unknown-schema databases first: those are the ones with no other way to be discovered.
        val sorted = out.sortedWith(compareBy<GenericDbRef> { it.knownSchema }
            .thenBy { it.packTitle.lowercase() }.thenBy { it.fileName.lowercase() })
        genericDbIndexCache = sorted
        diagnostic(
            RepoDiagnostic(
                "db_index", target = "repo",
                kv = Diagnostics.sanitizeKv("dbs" to sorted.size, "skipped" to skipped, "cached" to false),
                durMs = Diagnostics.elapsedMs(mark),
                out = if (skipped > 0) Diagnostics.Out.WARN else Diagnostics.Out.OK,
                reason = if (skipped > 0) Diagnostics.Reason.LOAD_ERROR else Diagnostics.Reason.NONE,
            ),
        )
        return sorted
    }

    /** Read one DB's own metadata. Any failure is caught by [genericDbIndex] so only this file is skipped. */
    private fun genericDbRef(pack: InstalledPack, rel: String, declared: List<PackTableInfo>): GenericDbRef? {
        val conn = db(pack.id, rel)
        val names: List<String> = if (conn == null) emptyList() else conn.rows(
            "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name COLLATE NOCASE"
        ) { st ->
            val found = ArrayList<String>()
            while (st.step()) {
                val name = st.textOrNull(0) ?: continue
                if (!isInternalTable(name)) found += name
                if (found.size >= MAX_GENERIC_TABLES) break
            }
            found
        } ?: throw IllegalStateException("sqlite_master unreadable")
        val tables = if (names.isNotEmpty()) names.map { name ->
            // Reuse the manifest's already-known count when present; only count files that don't
            // carry one. This avoids a full count(*) per table on every reload.
            val known = declared.firstOrNull { it.name.equals(name, true) }?.rows
            val n = known ?: conn?.rows("SELECT count(*) FROM \"${name.replace("\"", "\"\"")}\"") { st ->
                if (st.step()) st.getLong(0) else null
            }
            PackTableInfo(name, n)
        } else declared.filterNot { isInternalTable(it.name) }.take(MAX_GENERIC_TABLES)
        if (tables.isEmpty()) return null
        val bytes = pack.manifest.entries.firstOrNull { it.path == rel }?.bytes
            ?: runCatching { store.file(pack.id, rel)?.let { java.io.File(it).length() } }.getOrNull()
            ?: 0L
        val sig = detectSchema(tables.map { it.name }, rel)
        return GenericDbRef(
            packId = pack.id, packTitle = pack.title, relPath = rel, bytes = bytes,
            tables = tables, knownSchema = sig?.isReader == true,
            schemaKind = sig?.role ?: "sqlite",
        )
    }

    /**
     * True only when the file begins with SQLite's on-disk magic. This is cheap path evidence that
     * keeps index-only payloads out of the DB scanner; the absolute path is never logged.
     */
    private fun isSqliteFile(pack: InstalledPack, rel: String): Boolean {
        val path = store.file(pack.id, rel) ?: return false
        return runCatching {
            java.io.RandomAccessFile(path, "r").use { f ->
                val magic = ByteArray(16)
                if (f.read(magic) != magic.size) false
                else magic.contentEquals(SQLITE_MAGIC)
            }
        }.getOrDefault(false)
    }

    /**
     * Report a skipped database through sanitized diagnostics only. Never print to stdout/logcat and
     * never include [Throwable.message], which can carry absolute paths or query text. [error] is
     * null when the file failed the signature check rather than throwing.
     */
    private fun warnGenericDb(where: String, error: Throwable?) {
        diagnostic(
            RepoDiagnostic(
                "db_index_skip",
                target = Diagnostics.sanitizeRelPath(where.substringAfter(':', where)),
                kv = Diagnostics.sanitizeKv("class" to (error?.let(Diagnostics::exceptionClass) ?: "NOT_SQLITE")),
                out = if (error == null) Diagnostics.Out.SKIP else Diagnostics.Out.FAIL,
                reason = if (error == null) Diagnostics.Reason.NOT_SQLITE else Diagnostics.Reason.LOAD_ERROR,
            ),
        )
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
        /** Bounds for the metadata-only DB index: no corrupt/encrypted file can stall the UI. */
        private const val MAX_GENERIC_DBS = 120
        private const val MAX_GENERIC_TABLES = 60

        /** SQLite's 16-byte on-disk signature, used to skip index-only payloads before opening. */
        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray()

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

/**
 * A hint is a nudge, never the answer. Prefer the pack's own hint cell; otherwise use only fields
 * the pack really has — the topic title and how many people got it right. With neither, there is
 * no hint rather than a made-up one. Shared with [QBankCryptoSelfTest] so the derivation is tested.
 */
internal fun hintFrom(rawHint: String?, title: String?, ppl: Double?, corr: Double?): String? {
    val stored = rawHint?.let { quizDisplayText(it) }?.trim()?.takeIf { it.isNotBlank() }
    if (stored != null) return stored
    val parts = ArrayList<String>()
    val topic = title?.let { quizDisplayText(it) }?.trim()?.takeIf { it.isNotBlank() }
    if (topic != null) parts += "Topic: $topic"
    if (ppl != null && corr != null && ppl > 0) {
        val pct = (corr / ppl * 100).roundToInt().coerceIn(0, 100)
        parts += "In this bank, $pct% of people answer this question correctly."
    }
    return parts.joinToString(" ").takeIf { it.isNotBlank() }
}
