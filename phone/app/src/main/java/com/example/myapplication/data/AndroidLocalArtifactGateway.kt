package com.example.myapplication.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File
import java.util.Locale

/** Exact, bounded route checks for generated-index rows after a data pack is replaced. */
internal class AndroidSearchCandidateArtifactValidator(
    context: Context,
    private val generation: Long = 0L,
    private val cache: SearchCandidateAvailabilityCache = SearchCandidateAvailabilityCache(),
) : SearchCandidateArtifactValidator {
    private val context = context

    override fun isAvailable(candidate: SearchCandidate): Boolean {
        val result = candidate.result
        val key = listOf(result.source.name, result.kind.orEmpty(), result.id, result.href.orEmpty())
            .joinToString("\u001f")
        return cache.getOrLoad(generation, key) {
            runCatching {
                when (result.source) {
                    SearchSource.AMBOSS -> DatabaseManager.getAmbossDb(context)
                        ?.documentReaderRowExists(result.id) == true
                    SearchSource.UTD -> utdReaderContentExists(context, result.id)
                    SearchSource.DRUGS -> DatabaseManager.getDrugsDb(context)
                        ?.let { db -> drugReaderSchemaAvailable(db) && db.rowExists("drug_quick_info", "drug_id", result.id) } == true
                    SearchSource.QBANK -> qbankQuestionExists(result)
                    SearchSource.UWORLD_LIB -> DatabaseManager.getUworldLibraryDb(context)
                        ?.documentReaderRowExists(result.id) == true
                    SearchSource.BOOKS -> installedBookExists(result.id)
                    SearchSource.FIRSTAID -> false // First Aid is always read through its PDF-validating repository.
                    SearchSource.CALC -> AndroidLocalArtifactGateway.calculatorArtifactAvailable(context, result.id)
                    SearchSource.DISEASES -> diseaseExists(result)
                }
            }.getOrDefault(false)
        }
    }

    private fun qbankQuestionExists(result: SearchResult): Boolean {
        if (!result.kind.equals("question", ignoreCase = true)) return false
        val bank = result.id.substringBefore(':').takeIf { ':' in result.id } ?: return false
        val questionId = result.id.substringAfterLast(':').takeIf(String::isNotBlank) ?: return false
        return DatabaseManager.getQbankDb(context, bank)?.rowExists("Questions", "id", questionId) == true
    }

    private fun installedBookExists(rawId: String): Boolean {
        val rawPath = rawId.substringBefore('?').replace('\\', '/')
        val direct = File(rawPath)
        if (direct.isAbsolute && direct.isFile) return true
        val safe = rawPath.trimStart('/').takeIf {
            it.isNotBlank() && it.split('/').none { segment -> segment == "." || segment == ".." }
        } ?: return false
        return DatabaseManager.dataDirectories(context).any { root ->
            listOf("library/books", "books", "library").any { bookRoot ->
                File(File(root, bookRoot), safe).isFile
            }
        }
    }

    private fun diseaseExists(result: SearchResult): Boolean {
        if (result.kind.equals("clinic_image", ignoreCase = true)) {
            val name = result.id.removePrefix("image:")
            return DatabaseManager.getCliniconsImageFile(context, name)?.isFile == true
        }
        val name = result.id.removePrefix("disease:").takeIf(String::isNotBlank) ?: return false
        return DatabaseManager.getDiseaseRefDb(context)?.let { db ->
            diseaseReaderSchemaAvailable(db) &&
                db.rowExists("diseases", "disease_name", name, ignoreCase = true)
        } == true
    }
}

/** Bounded readers for installed source artifacts; no generated global index is required. */
internal class AndroidLocalArtifactGateway(
    context: Context,
) : LocalArtifactGateway {
    private val context = context

    override fun query(request: BackendSearchRequest): List<LocalArtifactRow> = when (request.source) {
        SearchSource.AMBOSS -> searchDocumentLibrary(
            db = DatabaseManager.getAmbossDb(context) ?: missing("AMBOSS article database"),
            source = SearchSource.AMBOSS,
            label = "AMBOSS",
            request = request,
        )
        SearchSource.UTD -> searchUtd(request)
        SearchSource.DRUGS -> searchDrugs(request)
        SearchSource.QBANK -> searchQbanks(request)
        SearchSource.BOOKS -> searchBooks(request)
        SearchSource.FIRSTAID -> searchFirstAid(request)
        SearchSource.UWORLD_LIB -> searchDocumentLibrary(
            db = DatabaseManager.getUworldLibraryDb(context) ?: missing("UWorld Library database"),
            source = SearchSource.UWORLD_LIB,
            label = "UWorld Library",
            request = request,
        )
        SearchSource.CALC -> searchCalculators(request)
        SearchSource.DISEASES -> searchDiseases(request)
    }

    private fun searchDocumentLibrary(
        db: SQLiteDatabase,
        source: SearchSource,
        label: String,
        request: BackendSearchRequest,
    ): List<LocalArtifactRow> {
        if (!db.hasColumns("Docs", "id", "title", "doc")) {
            error("$label document schema is unavailable.")
        }
        val rows = mutableListOf<LocalArtifactRow>()
        val (where, args) = likeWhere(listOf("title"), request)
        db.rawQuery(
            "SELECT id, title FROM Docs WHERE doc IS NOT NULL AND length(doc) > 0 " +
                "AND ($where) ORDER BY title LIMIT ?",
            (args + request.localReadLimit().toString()).toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext() && rows.size < request.localReadLimit()) {
                val id = cursor.text(0) ?: continue
                val title = cursor.text(1)?.takeIf(String::isNotBlank) ?: continue
                rows += LocalArtifactRow(
                    source = source,
                    id = id,
                    title = title,
                    preview = "$label article",
                    metadata = label,
                    kind = "article",
                )
            }
        }
        val remaining = request.localReadLimit() - rows.size
        if (remaining > 0 && db.hasColumns("TOC", "docId", "name")) {
            val (tocWhere, tocArgs) = likeWhere(
                listOf("t.name", "t.section"),
                request,
                db.columns("TOC"),
                qualified = true,
            )
            db.rawQuery(
                "SELECT t.docId, t.name, ${db.optionalColumn("TOC", "section", "t")} AS section " +
                    "FROM TOC t JOIN Docs d ON d.id = t.docId " +
                    "WHERE t.docId >= 0 AND d.doc IS NOT NULL AND length(d.doc) > 0 " +
                    "AND ($tocWhere) ORDER BY t.name LIMIT ?",
                (tocArgs + remaining.toString()).toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext() && rows.size < request.localReadLimit()) {
                    val id = cursor.text(0) ?: continue
                    val title = cursor.text(1)?.takeIf(String::isNotBlank) ?: continue
                    val section = cursor.text(2).orEmpty()
                    rows += LocalArtifactRow(
                        source = source,
                        id = id,
                        title = title,
                        preview = section.ifBlank { "$label chapter" },
                        metadata = listOf(label, section).filter(String::isNotBlank).joinToString(" · "),
                        kind = "article",
                    )
                }
            }
        }
        return rows
    }

    private fun searchUtd(request: BackendSearchRequest): List<LocalArtifactRow> {
        val db = DatabaseManager.getUtdIndexDb(context) ?: missing("UpToDate topic index")
        val table = when {
            db.hasColumns("topic", "topic_id", "title") -> "topic"
            db.hasColumns("topics", "topic_id", "title") -> "topics"
            else -> error("UpToDate title schema is unavailable.")
        }
        val (where, args) = likeWhere(listOf("title"), request)
        return db.rawQuery(
            "SELECT topic_id, title FROM $table WHERE $where ORDER BY title LIMIT ?",
            (args + request.localReadLimit().toString()).toTypedArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.text(0) ?: continue
                    val title = cursor.text(1)?.takeIf(String::isNotBlank) ?: continue
                    val row = LocalArtifactRow(
                            source = SearchSource.UTD,
                            id = id,
                            title = title,
                            preview = "UpToDate topic",
                            metadata = "UpToDate",
                            kind = "topic",
                        )
                    if (utdReaderContentExists(context, id)) add(row)
                }
            }
        }
    }

    private fun searchDrugs(request: BackendSearchRequest): List<LocalArtifactRow> {
        val db = DatabaseManager.getDrugsDb(context) ?: missing("drug reference database")
        if (!drugReaderSchemaAvailable(db)) {
            error("Drug reader schema is unavailable.")
        }
        val qiColumns = db.columns("drug_quick_info")
        val searchable = listOf("generic_name", "brand_names", "drug_class", "search_text")
            .filter(qiColumns::contains)
        val aliasesAvailable = db.hasColumns("drug_aliases", "drug_id", "alias")
        val clauses = request.tokens.map { token ->
            val columnClauses = searchable.map { column -> "qi.$column LIKE ? ESCAPE '\\'" }
            val aliasClause = if (aliasesAvailable) {
                "EXISTS (SELECT 1 FROM drug_aliases da WHERE da.drug_id = qi.drug_id " +
                    "AND da.alias LIKE ? ESCAPE '\\')"
            } else null
            (columnClauses + listOfNotNull(aliasClause)).joinToString(" OR ", "(", ")")
        }
        if (clauses.isEmpty() || searchable.isEmpty()) return emptyList()
        val args = buildList {
            request.tokens.forEach { token ->
                repeat(searchable.size + if (aliasesAvailable) 1 else 0) { add(token.likePattern()) }
            }
            add(request.localReadLimit().toString())
        }
        val joiner = if (request.requireAllTokens) " AND " else " OR "
        val aliasesExpression = if (aliasesAvailable) {
            "substr((SELECT group_concat(da.alias, ' ') FROM drug_aliases da " +
                "WHERE da.drug_id = qi.drug_id), 1, 1200)"
        } else "''"
        return db.rawQuery(
            """
            SELECT qi.drug_id, qi.generic_name,
                   ${db.optionalColumn("drug_quick_info", "brand_names", "qi")},
                   ${db.optionalColumn("drug_quick_info", "drug_class", "qi")},
                   ${db.optionalColumn("drug_quick_info", "dose_snippet", "qi")},
                   ${db.optionalColumn("drug_quick_info", "search_text", "qi")},
                   $aliasesExpression AS aliases
            FROM drug_quick_info qi
            WHERE ${clauses.joinToString(joiner)}
            ORDER BY qi.generic_name
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.text(0) ?: continue
                    val title = cursor.text(1)?.takeIf(String::isNotBlank) ?: continue
                    val brands = cursor.text(2).orEmpty()
                    val drugClass = cursor.text(3).orEmpty()
                    val dose = cursor.text(4).orEmpty()
                    val searchText = cursor.text(5).orEmpty()
                    val aliases = cursor.text(6).orEmpty()
                    add(
                        LocalArtifactRow(
                            source = SearchSource.DRUGS,
                            id = id,
                            title = title,
                            preview = dose.ifBlank { brands },
                            body = listOf(searchText, aliases, brands, dose).joinToString(" "),
                            metadata = drugClass,
                            kind = "monograph",
                        ),
                    )
                }
            }
        }
    }

    private fun searchQbanks(request: BackendSearchRequest): List<LocalArtifactRow> {
        val discovered = linkedSetOf<String>().apply {
            addAll(DatabaseManager.discoverQbankKeys(context))
            listOf("step1", "step2", "step3").forEach { bank ->
                if (DatabaseManager.getQbankFile(context, bank) != null) add(bank)
            }
        }.toList()
        if (discovered.isEmpty()) missing("question bank database")
        val sharedBudget = maxOf(request.localReadLimit(), discovered.size)
            .coerceAtMost(MAX_LOCAL_READ_ROWS)
        val perBank = ((sharedBudget + discovered.size - 1) / discovered.size).coerceAtLeast(1)
        val rows = mutableListOf<LocalArtifactRow>()
        var readableBanks = 0
        var firstFailure: Throwable? = null
        discovered.forEach { bank ->
            runCatching { searchQbank(bank, request, perBank) }
                .onSuccess { bankRows ->
                    readableBanks += 1
                    rows += bankRows
                }
                .onFailure { error ->
                    if (firstFailure == null) firstFailure = error
                    Log.w(TAG, "Skipping unreadable local QBank bank=$bank", error)
                }
        }
        if (readableBanks == 0) {
            error(firstFailure?.message ?: "No installed question bank could be read.")
        }
        return rows.take(sharedBudget)
    }

    private fun searchQbank(
        bank: String,
        request: BackendSearchRequest,
        limit: Int,
    ): List<LocalArtifactRow> {
        val db = DatabaseManager.getQbankDb(context, bank) ?: missing("QBank $bank database")
        if (!db.hasColumns("Questions", "id", "title")) {
            error("QBank $bank question schema is unavailable.")
        }
        val rows = mutableListOf<LocalArtifactRow>()
        if (db.hasColumns("Search", "contentId", "content")) {
            runCatching {
                db.rawQuery(
                    """
                    SELECT q.id, q.title,
                           ${db.joinedOptionalColumn("Subjects", "name", "subj")},
                           ${db.joinedOptionalColumn("Systems", "name", "sys")},
                           s.content
                    FROM Search s
                    JOIN Questions q ON q.id = s.contentId
                    ${db.optionalQuestionJoin("Subjects", "subId", "subj")}
                    ${db.optionalQuestionJoin("Systems", "sysId", "sys")}
                    WHERE Search MATCH ?
                    GROUP BY q.id
                    ORDER BY q.id
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf(request.matchExpression, limit.toString()),
                ).use { cursor -> addQbankRows(rows, cursor, bank) }
            }.onFailure { Log.w(TAG, "QBank FTS unavailable for bank=$bank", it) }
        }
        if (rows.isNotEmpty()) return rows.take(limit)

        val questionColumns = db.columns("Questions")
        val searchable = listOf("title", "question", "question_html").filter(questionColumns::contains)
        val (where, args) = likeWhere(searchable, request)
        db.rawQuery(
            """
            SELECT q.id, q.title,
                   ${db.joinedOptionalColumn("Subjects", "name", "subj")},
                   ${db.joinedOptionalColumn("Systems", "name", "sys")},
                   ${db.optionalColumn("Questions", "question", "q")}
            FROM Questions q
            ${db.optionalQuestionJoin("Subjects", "subId", "subj")}
            ${db.optionalQuestionJoin("Systems", "sysId", "sys")}
            WHERE $where
            ORDER BY q.id
            LIMIT ?
            """.trimIndent(),
            (args + limit.toString()).toTypedArray(),
        ).use { cursor -> addQbankRows(rows, cursor, bank) }
        return rows.take(limit)
    }

    private fun addQbankRows(
        rows: MutableList<LocalArtifactRow>,
        cursor: Cursor,
        bank: String,
    ) {
        while (cursor.moveToNext()) {
            val localId = cursor.text(0) ?: continue
            val title = cursor.text(1)?.takeIf(String::isNotBlank) ?: "Question $localId"
            val subject = cursor.text(2).orEmpty()
            val system = cursor.text(3).orEmpty()
            val content = cursor.text(4).orEmpty()
            rows += LocalArtifactRow(
                source = SearchSource.QBANK,
                id = "$bank:$localId",
                title = title,
                preview = cleanLocalPreview(content),
                body = content,
                metadata = listOf(subject, system, bank).filter(String::isNotBlank).joinToString(" · "),
                kind = "question",
            )
        }
    }

    private fun searchBooks(request: BackendSearchRequest): List<LocalArtifactRow> {
        val installed = installedBooks()
        if (installed.files.isEmpty()) missing("local PDF library")
        val rows = mutableListOf<LocalArtifactRow>()
        installed.files.forEach { file ->
            val title = file.nameWithoutExtension.replace('_', ' ')
            val row = LocalArtifactRow(
                source = SearchSource.BOOKS,
                id = file.absolutePath,
                title = title,
                preview = "PDF book",
                metadata = file.parentFile?.name.orEmpty(),
                kind = "book",
            )
            if (LocalArtifactMatcher.matches(row, request)) rows += row
        }
        val remaining = request.localReadLimit() - rows.size
        if (remaining <= 0) return rows.take(request.localReadLimit())
        val db = DatabaseManager.getBookChapterDb(context) ?: return rows
        if (!db.hasColumns("headings", "book_id", "title", "page", "depth", "position") ||
            !db.hasColumns("books", "id", "title")) return rows
        val searchable = listOf("h.title", "h.search_text", "h.hierarchy")
            .filter { qualified -> db.columns("headings").contains(qualified.substringAfter('.')) }
        val (where, args) = likeWhere(searchable, request, qualified = true)
        runCatching {
            db.rawQuery(
                """
                SELECT b.id, b.title, h.title, h.page,
                       ${db.optionalColumn("headings", "hierarchy", "h")},
                       ${db.optionalColumn("headings", "search_text", "h")}
                FROM headings h
                JOIN books b ON b.id = h.book_id
                WHERE $where
                ORDER BY h.depth, h.position
                LIMIT ?
                """.trimIndent(),
                (args + (remaining * 2).coerceAtMost(MAX_LOCAL_READ_ROWS).toString()).toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext() && rows.size < request.localReadLimit()) {
                    val indexedId = normalizedRelativeBookId(cursor.text(0)) ?: continue
                    val file = installed.byRelativeId[indexedId] ?: continue
                    val chapter = cursor.text(2)?.takeIf(String::isNotBlank) ?: continue
                    val page = cursor.text(3)?.toIntOrNull()?.takeIf { it > 0 } ?: continue
                    val hierarchy = cursor.text(4).orEmpty()
                    val searchText = cursor.text(5).orEmpty()
                    rows += LocalArtifactRow(
                        source = SearchSource.BOOKS,
                        id = "${file.absolutePath}?page=$page",
                        title = chapter,
                        preview = hierarchy.ifBlank { cursor.text(1).orEmpty() },
                        body = searchText,
                        metadata = cursor.text(1).orEmpty(),
                        kind = "chapter",
                    )
                }
            }
        }.onFailure { error -> Log.w(TAG, "Book chapter enrichment unavailable", error) }
        return rows
    }

    private data class InstalledBooks(
        val files: List<File>,
        val byRelativeId: Map<String, File>,
    )

    private fun installedBooks(): InstalledBooks {
        val files = linkedMapOf<String, File>()
        val byRelativeId = linkedMapOf<String, File>()
        DatabaseManager.dataDirectories(context).forEach { dataRoot ->
            listOf(File(dataRoot, "library/books"), File(dataRoot, "books"), File(dataRoot, "library"))
                .filter(File::isDirectory)
                .forEach { root ->
                    root.walkTopDown().maxDepth(MAX_BOOK_DEPTH)
                        .filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
                        .take(MAX_BOOK_FILES)
                        .forEach { file ->
                            val canonical = runCatching(file::getCanonicalFile).getOrNull() ?: return@forEach
                            files.putIfAbsent(canonical.absolutePath.lowercase(Locale.ROOT), canonical)
                            val relative = runCatching { canonical.relativeTo(root.canonicalFile).invariantSeparatorsPath }
                                .getOrNull()
                            normalizedRelativeBookId(relative)?.let { id ->
                                byRelativeId.putIfAbsent(id, canonical)
                                if (id.startsWith("books/")) {
                                    byRelativeId.putIfAbsent(id.removePrefix("books/"), canonical)
                                }
                            }
                        }
                }
        }
        return InstalledBooks(
            files = files.values.take(MAX_BOOK_FILES),
            byRelativeId = byRelativeId,
        )
    }

    private fun searchFirstAid(request: BackendSearchRequest): List<LocalArtifactRow> {
        return FirstAidRepository.from(context)
            .searchCandidates(
                query = request.tokens.joinToString(" "),
                limit = request.candidateLimit,
                requireAllTokens = request.requireAllTokens,
            )
            .map { candidate ->
                LocalArtifactRow(
                    source = SearchSource.FIRSTAID,
                    id = candidate.result.id,
                    title = candidate.result.title,
                    preview = candidate.result.previewText,
                    body = candidate.body,
                    metadata = candidate.metadata,
                    kind = candidate.result.kind,
                    href = candidate.result.href,
                    curatedWeight = candidate.curatedWeight,
                    authoritativeSourceOrder = candidate.authoritativeSourceOrder,
                )
            }
    }

    private fun searchCalculators(request: BackendSearchRequest): List<LocalArtifactRow> {
        val native = CalculatorRegistry.allCalculators.asSequence().map { calculator ->
            LocalArtifactRow(
                source = SearchSource.CALC,
                id = calculator.id,
                title = calculator.name,
                preview = calculator.description,
                body = listOfNotNull(calculator.explanation, calculator.references.joinToString(" "))
                    .joinToString(" "),
                metadata = calculator.category,
                kind = "calculator",
            )
        }
        val imported = CalculatorSearchCatalogCache.load(context).asSequence().map { entry ->
            LocalArtifactRow(
                source = SearchSource.CALC,
                id = entry.id,
                title = entry.title,
                preview = entry.description,
                body = entry.searchText,
                metadata = "${entry.category} · ${entry.source}",
                kind = if (entry.source.equals("MDCalc", true)) "mdcalc" else "calculator",
            )
        }
        return (native + imported)
            .filter { LocalArtifactMatcher.matches(it, request) }
            .take(request.localReadLimit())
            .toList()
    }

    private fun searchDiseases(request: BackendSearchRequest): List<LocalArtifactRow> {
        val db = DatabaseManager.getDiseaseRefDb(context) ?: missing("disease reference database")
        if (!diseaseReaderSchemaAvailable(db)) {
            error("Disease reader schema is unavailable.")
        }
        val diseaseColumns = db.columns("diseases")
        val searchable = listOf("disease_name", "content_preview", "primary_organ", "primary_system")
            .filter(diseaseColumns::contains)
        val aliasesAvailable = db.hasColumns("aliases", "document_id", "alias")
        val clauses = request.tokens.map { token ->
            val base = searchable.map { column -> "d.$column LIKE ? ESCAPE '\\'" }
            val alias = if (aliasesAvailable) {
                "EXISTS (SELECT 1 FROM aliases a WHERE a.document_id = d.document_id " +
                    "AND a.alias LIKE ? ESCAPE '\\')"
            } else null
            (base + listOfNotNull(alias)).joinToString(" OR ", "(", ")")
        }
        val args = buildList {
            request.tokens.forEach { token ->
                repeat(searchable.size + if (aliasesAvailable) 1 else 0) { add(token.likePattern()) }
            }
            add(request.localReadLimit().toString())
        }
        val aliasesExpression = if (aliasesAvailable) {
            "substr((SELECT group_concat(a.alias, ' ') FROM aliases a " +
                "WHERE a.document_id = d.document_id), 1, 1200)"
        } else "''"
        val joiner = if (request.requireAllTokens) " AND " else " OR "
        return db.rawQuery(
            """
            SELECT d.disease_name,
                   ${db.optionalColumn("diseases", "content_preview", "d")},
                   ${db.optionalColumn("diseases", "primary_organ", "d")},
                   ${db.optionalColumn("diseases", "primary_system", "d")},
                   $aliasesExpression AS aliases
            FROM diseases d
            WHERE ${clauses.joinToString(joiner)}
            ORDER BY d.disease_name
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val title = cursor.text(0)?.takeIf(String::isNotBlank) ?: continue
                    val preview = cursor.text(1).orEmpty()
                    val organ = cursor.text(2).orEmpty()
                    val system = cursor.text(3).orEmpty()
                    val aliases = cursor.text(4).orEmpty()
                    add(
                        LocalArtifactRow(
                            source = SearchSource.DISEASES,
                            id = "disease:$title",
                            title = title,
                            preview = preview,
                            body = "$preview $aliases",
                            metadata = listOf(organ, system).filter(String::isNotBlank).joinToString(" · "),
                            kind = "disease",
                        ),
                    )
                }
            }
        }
    }

    private fun missing(label: String): Nothing = error("The installed $label is unavailable.")

    companion object {
        private const val TAG = "LocalArtifactSearch"
        private const val MAX_LOCAL_READ_ROWS = 192
        private const val MAX_BOOK_FILES = 512
        private const val MAX_BOOK_DEPTH = 4

        fun invalidateCaches() {
            CalculatorSearchCatalogCache.clear()
        }

        fun calculatorArtifactAvailable(context: Context, rawId: String): Boolean {
            val id = CalculatorCatalogIds.normalize(rawId)
            return CalculatorRegistry.calculatorForId(id) != null ||
                CalculatorSearchCatalogCache.load(context).any { entry ->
                    CalculatorCatalogIds.normalize(entry.id) == id
                }
        }
    }
}

private object CalculatorSearchCatalogCache {
    private var signature: String? = null
    private var entries: List<CalculatorCatalogEntry> = emptyList()

    @Synchronized
    fun load(context: Context): List<CalculatorCatalogEntry> {
        val current = signature(context)
        if (signature == current) return entries
        return CalculatorCatalogRepository.load(context).also { loaded ->
            signature = current
            entries = loaded.toList()
        }
    }

    @Synchronized
    fun clear() {
        signature = null
        entries = emptyList()
    }

    private fun signature(context: Context): String {
        val files = buildList {
            DatabaseManager.getMdCalcCatalogFile(context)?.let(::add)
            DatabaseManager.dataDirectories(context).forEach { root ->
                listOf(File(root, "lexi/calc/calc.sqlite"), File(root, "Lexi/calc/calc.sqlite"))
                    .filterTo(this, File::isFile)
            }
        }
        return files.sortedBy(File::getAbsolutePath).joinToString("|") { file ->
            "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        }
    }
}

private fun BackendSearchRequest.localReadLimit(): Int =
    (candidateLimit * 2).coerceIn(1, 192)

private fun likeWhere(
    columns: List<String>,
    request: BackendSearchRequest,
    availableColumns: Set<String>? = null,
    qualified: Boolean = false,
): Pair<String, List<String>> {
    val usable = columns.filter { column ->
        availableColumns == null || column.substringAfter('.').lowercase(Locale.ROOT) in availableColumns
    }
    if (usable.isEmpty() || request.tokens.isEmpty()) return "0" to emptyList()
    val tokenClauses = request.tokens.map {
        usable.joinToString(" OR ", "(", ")") { column ->
            val identifier = if (qualified || '.' in column) column else column
            "$identifier LIKE ? ESCAPE '\\'"
        }
    }
    val joiner = if (request.requireAllTokens) " AND " else " OR "
    val args = request.tokens.flatMap { token -> List(usable.size) { token.likePattern() } }
    return tokenClauses.joinToString(joiner) to args
}

private fun String.likePattern(): String = "%" +
    replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

private fun SQLiteDatabase.hasTable(table: String): Boolean = runCatching {
    rawQuery("SELECT 1 FROM sqlite_master WHERE type IN ('table','view') AND name = ? LIMIT 1", arrayOf(table))
        .use(Cursor::moveToFirst)
}.getOrDefault(false)

private fun SQLiteDatabase.columns(table: String): Set<String> {
    if (!table.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) return emptySet()
    return runCatching {
        rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val name = cursor.getColumnIndex("name")
            buildSet {
                while (cursor.moveToNext()) {
                    if (name >= 0 && !cursor.isNull(name)) add(cursor.getString(name).lowercase(Locale.ROOT))
                }
            }
        }
    }.getOrDefault(emptySet())
}

private fun SQLiteDatabase.hasColumns(table: String, vararg required: String): Boolean {
    val columns = columns(table)
    return columns.isNotEmpty() && required.all { it.lowercase(Locale.ROOT) in columns }
}

private fun SQLiteDatabase.rowExists(
    table: String,
    column: String,
    value: String,
    ignoreCase: Boolean = false,
): Boolean {
    if (!table.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) ||
        !column.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) ||
        !hasColumns(table, column)) return false
    val predicate = if (ignoreCase) "lower($column) = lower(?)" else "$column = ?"
    return rawQuery("SELECT 1 FROM $table WHERE $predicate LIMIT 1", arrayOf(value))
        .use(Cursor::moveToFirst)
}

private fun SQLiteDatabase.documentReaderRowExists(id: String): Boolean {
    if (!hasColumns("Docs", "id", "title", "doc")) return false
    return rawQuery(
        "SELECT 1 FROM Docs WHERE id = ? AND doc IS NOT NULL AND length(doc) > 0 LIMIT 1",
        arrayOf(id),
    ).use(Cursor::moveToFirst)
}

private fun drugReaderSchemaAvailable(db: SQLiteDatabase): Boolean =
    db.hasColumns(
        "drug_quick_info",
        "drug_id",
        "generic_name",
        "brand_names",
        "drug_class",
        "bbw_snippet",
    ) && db.hasColumns(
        "drug_sections",
        "drug_id",
        "section_key",
        "content_html",
        "content_text",
    )

private fun diseaseReaderSchemaAvailable(db: SQLiteDatabase): Boolean =
    db.hasColumns(
        "diseases",
        "document_id",
        "disease_name",
        "content_preview",
        "clinical_synthesis_json",
        "treatment_pearls_json",
    ) && db.hasColumns(
        "disease_algorithms",
        "disease_document_id",
        "images_json",
        "match_score",
    )

private fun normalizedRelativeBookId(raw: String?): String? {
    val normalized = raw?.replace('\\', '/')?.trim() ?: return null
    if (normalized.isBlank() || normalized.startsWith('/') ||
        Regex("^[A-Za-z]:").containsMatchIn(normalized)
    ) return null
    val segments = normalized.split('/')
    if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
    return segments.joinToString("/").lowercase(Locale.ROOT)
}

private fun utdReaderContentExists(context: Context, topicId: String): Boolean {
    val decrypted = DatabaseManager.getUtdDb(context)
    if (decrypted?.rowExists("topic_content", "id", topicId) == true) return true
    val encrypted = DatabaseManager.getUtdAssetDb(context)
    return encrypted?.rowExists("topic_asset", "id", topicId) == true
}

private fun SQLiteDatabase.optionalColumn(table: String, column: String, alias: String? = null): String {
    return if (column.lowercase(Locale.ROOT) in columns(table)) {
        alias?.let { "$it.$column" } ?: column
    } else "''"
}

private fun SQLiteDatabase.joinedOptionalColumn(table: String, column: String, alias: String): String =
    if (hasColumns(table, "id", column)) "$alias.$column" else "''"

private fun SQLiteDatabase.optionalQuestionJoin(table: String, questionKey: String, alias: String): String =
    if (hasColumns(table, "id", "name") && questionKey.lowercase(Locale.ROOT) in columns("Questions")) {
        "LEFT JOIN $table $alias ON $alias.id = q.$questionKey"
    } else ""

private fun Cursor.text(index: Int): String? =
    if (index in 0 until columnCount && !isNull(index)) getString(index) else null

private fun cleanLocalPreview(value: String): String {
    val cleaned = value.replace(Regex("<[^>]*>"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    return if (cleaned.length <= 240) cleaned else cleaned.take(237).trimEnd() + "…"
}
