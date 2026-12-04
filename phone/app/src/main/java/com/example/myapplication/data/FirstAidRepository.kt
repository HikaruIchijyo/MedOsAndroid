package com.example.myapplication.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.myapplication.data.AppLog as Log
import java.io.File
import java.net.URLDecoder
import java.util.Locale

data class PdfRegionPoints(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
)

data class FirstAidHit(
    val headingId: String,
    val edition: String,
    val bookId: String,
    val verifiedPdfPath: String,
    val page: Int,
    val pageEnd: Int,
    val coordinates: PdfRegionPoints?,
    val title: String,
    val hierarchy: String,
    val snippet: String,
    val rankScore: Double,
) {
    val bookLabel: String
        get() = File(bookId).nameWithoutExtension.ifBlank { "First Aid" }
}

enum class FirstAidAvailability {
    READY,
    INDEX_MISSING,
    SCHEMA_UNSUPPORTED,
    PDF_MISSING,
    INDEX_INVALID,
    QUERY_FAILED,
}

data class FirstAidDiagnostics(
    val availability: FirstAidAvailability = FirstAidAvailability.READY,
    val message: String? = null,
    val skippedMissingPdf: Int = 0,
    val skippedInvalidRegion: Int = 0,
)

data class FirstAidSearchResponse(
    val hits: List<FirstAidHit>,
    val diagnostics: FirstAidDiagnostics = FirstAidDiagnostics(),
    val broadenedMatch: Boolean = false,
)

data class FirstAidLookupResponse(
    val hit: FirstAidHit?,
    val diagnostics: FirstAidDiagnostics = FirstAidDiagnostics(),
)

internal data class FirstAidIndexRow(
    val headingId: String,
    val edition: String,
    val bookId: String,
    val page: Int,
    val pageEnd: Int,
    val coordinates: PdfRegionPoints?,
    val title: String,
    val hierarchy: String,
    val bodyText: String,
    val keywords: String,
    val bm25: Double = 0.0,
    val coordinatesMalformed: Boolean = false,
)

internal data class FirstAidIndexRead(
    val rows: List<FirstAidIndexRow>,
    val availability: FirstAidAvailability = FirstAidAvailability.READY,
    val message: String? = null,
)

internal interface FirstAidIndexDataSource {
    fun activeEdition(): String?
    fun searchRows(
        query: NormalizedQuery,
        candidateLimit: Int,
        requireAllTokens: Boolean = true,
    ): FirstAidIndexRead
    fun rowByHeadingId(headingId: String, edition: String?): FirstAidIndexRead
}

internal data class InstalledFirstAidPdf(
    val canonicalPath: String,
    val pageCount: Int?,
)

internal fun interface FirstAidPdfResolver {
    fun resolve(bookId: String): InstalledFirstAidPdf?
}

/** Exact, traversal-safe lookup of an indexed book under MedOS' allowed data roots. */
internal class FirstAidArtifactResolver(
    roots: List<File>,
    private val requireReadablePdf: Boolean = false,
    private val pageCountProbe: (File) -> Int? = { null },
) : FirstAidPdfResolver {
    private val roots = roots.mapNotNull { root -> runCatching { root.canonicalFile }.getOrNull() }
        .distinctBy(File::getAbsolutePath)
    private val pageCounts = mutableMapOf<String, CachedPageCount>()

    override fun resolve(bookId: String): InstalledFirstAidPdf? {
        val safe = safeRelativeBookId(bookId) ?: return null
        for (root in roots) {
            val candidates = listOf(
                File(root, safe),
                File(root, "library/books/$safe"),
                File(root, "books/$safe"),
                File(root, "library/$safe"),
            )
            for (candidate in candidates) {
                val canonical = runCatching(candidate::getCanonicalFile).getOrNull() ?: continue
                if (!canonical.isDescendantOf(root) || !canonical.isFile ||
                    !canonical.extension.equals("pdf", ignoreCase = true)
                ) continue
                val key = canonical.absolutePath
                val stamp = "${canonical.length()}:${canonical.lastModified()}"
                val cached = synchronized(pageCounts) { pageCounts[key] }
                val count = if (cached?.stamp == stamp) cached.pageCount else {
                    pageCountProbe(canonical)?.takeIf { it > 0 }.also { loaded ->
                        synchronized(pageCounts) { pageCounts[key] = CachedPageCount(stamp, loaded) }
                    }
                }
                if (requireReadablePdf && count == null) continue
                return InstalledFirstAidPdf(key, count)
            }
        }
        return null
    }

    private fun safeRelativeBookId(raw: String): String? {
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            .replace('\\', '/')
            .trim()
        if (decoded.isBlank() || decoded.startsWith('/') || File(decoded).isAbsolute ||
            WINDOWS_DRIVE.containsMatchIn(decoded)
        ) return null
        val segments = decoded.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." || '\u0000' in it }) return null
        return segments.joinToString(File.separator)
    }

    private fun File.isDescendantOf(root: File): Boolean =
        path == root.path || path.startsWith(root.path.trimEnd(File.separatorChar) + File.separator)

    private data class CachedPageCount(val stamp: String, val pageCount: Int?)

    private companion object {
        val WINDOWS_DRIVE = Regex("^[A-Za-z]:")
    }
}

/** One authoritative ranked path for global and dedicated First Aid search. */
class FirstAidRepository internal constructor(
    private val index: FirstAidIndexDataSource,
    private val pdfs: FirstAidPdfResolver,
) {
    internal fun searchCandidates(
        query: String,
        limit: Int,
        requireAllTokens: Boolean = true,
    ): List<SearchCandidate> {
        val response = search(query, limit, requireAllTokens)
        if (response.hits.isEmpty() && response.diagnostics.availability != FirstAidAvailability.READY) {
            error(response.diagnostics.message ?: "First Aid content is unavailable.")
        }
        return response.hits.mapIndexed { sourceOrder, hit ->
            SearchCandidate(
                result = SearchResult(
                    id = hit.headingId,
                    title = hit.title,
                    previewText = hit.snippet.ifBlank { hit.hierarchy },
                    source = SearchSource.FIRSTAID,
                    extra = "${hit.bookLabel} · p. ${hit.page}",
                    kind = "region",
                    href = "firstaid://${hit.headingId}",
                ),
                body = listOf(hit.hierarchy, hit.snippet).filter(String::isNotBlank).joinToString(" "),
                metadata = "${hit.hierarchy} ${hit.bookLabel} page ${hit.page}",
                curatedWeight = hit.rankScore,
                authoritativeSourceOrder = sourceOrder,
            )
        }
    }

    fun search(
        query: String,
        limit: Int = 40,
        requireAllTokens: Boolean = true,
    ): FirstAidSearchResponse {
        val boundedLimit = limit.coerceIn(0, MAX_RESULTS)
        if (boundedLimit == 0) return FirstAidSearchResponse(emptyList())
        val normalized = MedicalQueryNormalizer().normalized(query)
        val activeEdition = index.activeEdition()
        val read = index.searchRows(normalized, FIXED_CANDIDATE_POOL, requireAllTokens)
        if (read.availability != FirstAidAvailability.READY) {
            return FirstAidSearchResponse(
                emptyList(),
                FirstAidDiagnostics(read.availability, read.message),
            )
        }
        return rankAndValidate(read.rows, normalized, activeEdition, boundedLimit)
    }

    /** Dedicated reader search: preserve exact/all-token ranking, then make one bounded broader pass. */
    fun searchWithFallback(query: String, limit: Int = 40): FirstAidSearchResponse {
        val strict = search(query, limit, requireAllTokens = true)
        val tokens = MedicalQueryNormalizer().normalized(query).tokens
        if (strict.hits.isNotEmpty() || strict.diagnostics.availability != FirstAidAvailability.READY ||
            tokens.size < 2
        ) return strict

        val relaxed = search(query, limit, requireAllTokens = false)
        return if (relaxed.hits.isNotEmpty() && relaxed.diagnostics.availability == FirstAidAvailability.READY) {
            relaxed.copy(broadenedMatch = true)
        } else {
            relaxed
        }
    }

    fun findByHeadingId(headingId: String): FirstAidLookupResponse {
        val cleanId = headingId.trim().take(MAX_HEADING_ID_CHARS)
        if (cleanId.isBlank()) return FirstAidLookupResponse(null)
        val edition = index.activeEdition()
        val read = index.rowByHeadingId(cleanId, edition)
        if (read.availability != FirstAidAvailability.READY) {
            return FirstAidLookupResponse(
                null,
                FirstAidDiagnostics(read.availability, read.message),
            )
        }
        val response = rankAndValidate(
            rows = read.rows.filter { it.headingId == cleanId },
            query = MedicalQueryNormalizer().normalized(""),
            activeEdition = edition,
            limit = 1,
        )
        return FirstAidLookupResponse(response.hits.firstOrNull(), response.diagnostics)
    }

    private fun rankAndValidate(
        rows: List<FirstAidIndexRow>,
        query: NormalizedQuery,
        activeEdition: String?,
        limit: Int,
    ): FirstAidSearchResponse {
        var missingPdf = 0
        var invalidRegion = 0
        val resolvedPdfs = mutableMapOf<String, InstalledFirstAidPdf?>()
        val validated = rows.asSequence()
            .filter { activeEdition.isNullOrBlank() || it.edition == activeEdition }
            .distinctBy { it.headingId to it.edition }
            .mapNotNull { row ->
                val pdf = if (resolvedPdfs.containsKey(row.bookId)) {
                    resolvedPdfs[row.bookId]
                } else {
                    pdfs.resolve(row.bookId).also { resolvedPdfs[row.bookId] = it }
                }
                if (pdf == null) {
                    missingPdf += 1
                    return@mapNotNull null
                }
                val pageIndex = pdf.pageCount?.let { validatedPdfPageIndex(row.page, it) }
                if (row.page < 1 || (pdf.pageCount != null && pageIndex == null) || row.coordinatesMalformed ||
                    row.headingId.isBlank() || row.title.isBlank()
                ) {
                    invalidRegion += 1
                    return@mapNotNull null
                }
                val coordinates = validatedRegion(row.coordinates)
                if (row.coordinates != null && coordinates == null) {
                    invalidRegion += 1
                    return@mapNotNull null
                }
                val pageEnd = row.pageEnd.takeIf { it >= row.page }
                    ?.let { end -> pdf.pageCount?.let { minOf(end, it) } ?: end }
                    ?: row.page
                val rank = rank(row, query)
                RankedHit(
                    FirstAidHit(
                        headingId = row.headingId,
                        edition = row.edition.ifBlank { activeEdition.orEmpty() },
                        bookId = row.bookId,
                        verifiedPdfPath = pdf.canonicalPath,
                        page = row.page,
                        pageEnd = pageEnd,
                        coordinates = coordinates,
                        title = cleanText(row.title, MAX_TITLE_CHARS),
                        hierarchy = cleanText(row.hierarchy, MAX_HIERARCHY_CHARS),
                        snippet = snippet(row, query),
                        rankScore = rank.displayScore,
                    ),
                    rank,
                )
            }
            .sortedWith(
                compareBy<RankedHit>({ it.rank.bucket }, { it.rank.bm25 })
                    .thenBy { it.hit.page }
                    .thenBy { MedicalQueryNormalizer.normalize(it.hit.title) }
                    .thenBy { it.hit.headingId },
            )
            .take(limit)
            .map(RankedHit::hit)
            .toList()
        val availability = when {
            validated.isEmpty() && missingPdf > 0 -> FirstAidAvailability.PDF_MISSING
            validated.isEmpty() && invalidRegion > 0 -> FirstAidAvailability.INDEX_INVALID
            else -> FirstAidAvailability.READY
        }
        val message = when {
            availability == FirstAidAvailability.PDF_MISSING -> buildString {
                append("The indexed First Aid PDF for these headings is not installed.")
                if (invalidRegion > 0) append(" $invalidRegion invalid index region(s) were also skipped.")
            }
            availability == FirstAidAvailability.INDEX_INVALID ->
                "The First Aid index returned $invalidRegion invalid heading region(s)."
            validated.isNotEmpty() && (missingPdf > 0 || invalidRegion > 0) -> buildString {
                append("Some First Aid headings were skipped:")
                if (missingPdf > 0) append(" $missingPdf missing PDF reference(s).")
                if (invalidRegion > 0) append(" $invalidRegion invalid region(s).")
            }
            else -> null
        }
        return FirstAidSearchResponse(
            validated,
            FirstAidDiagnostics(availability, message, missingPdf, invalidRegion),
        )
    }

    private fun rank(row: FirstAidIndexRow, query: NormalizedQuery): FirstAidRank {
        if (query.tokens.isEmpty()) return FirstAidRank(7, row.bm25, 0.0)
        val bucket = firstAidClinicalRankBucket(row, query)
        return FirstAidRank(bucket, row.bm25, 1_000.0 - bucket * 120.0 - row.bm25.coerceIn(-25.0, 25.0))
    }

    private fun snippet(row: FirstAidIndexRow, query: NormalizedQuery): String {
        val sources = listOf(row.bodyText, row.hierarchy, row.keywords).map {
            cleanText(it, MAX_SNIPPET_SOURCE_CHARS)
        }
        val source = sources.firstOrNull { text ->
            query.tokens.isNotEmpty() && query.tokens.all { token -> token in MedicalQueryNormalizer.normalize(text) }
        } ?: sources.firstOrNull(String::isNotBlank).orEmpty()
        if (source.length <= MAX_SNIPPET_CHARS) return source
        val normalizedSource = source.lowercase(Locale.ROOT)
        val start = query.tokens.firstNotNullOfOrNull { token ->
            normalizedSource.indexOf(token).takeIf { it >= 0 }
        }?.let { (it - 70).coerceAtLeast(0) } ?: 0
        val end = (start + MAX_SNIPPET_CHARS).coerceAtMost(source.length)
        return buildString {
            if (start > 0) append('…')
            append(source.substring(start, end).trim())
            if (end < source.length) append('…')
        }
    }

    private fun validatedRegion(region: PdfRegionPoints?): PdfRegionPoints? {
        if (region == null) return null
        return region.takeIf {
            it.x0.isFinite() && it.y0.isFinite() && it.x1.isFinite() && it.y1.isFinite() &&
                it.x0 >= 0f && it.y0 >= 0f && it.x1 > it.x0 && it.y1 > it.y0
        }
    }

    private fun cleanText(value: String, limit: Int): String = value
        .replace(Regex("<[^>]{1,80}>"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .let { takeCodePoints(it, limit) }

    private data class FirstAidRank(val bucket: Int, val bm25: Double, val displayScore: Double)
    private data class RankedHit(val hit: FirstAidHit, val rank: FirstAidRank)

    companion object {
        private const val FIXED_CANDIDATE_POOL = 240
        private const val MAX_RESULTS = 80
        private const val MAX_HEADING_ID_CHARS = 160
        private const val MAX_TITLE_CHARS = 240
        private const val MAX_HIERARCHY_CHARS = 480
        private const val MAX_SNIPPET_SOURCE_CHARS = 2_000
        private const val MAX_SNIPPET_CHARS = 320

        @Volatile private var shared: FirstAidRepository? = null

        fun from(context: Context): FirstAidRepository {
            shared?.let { return it }
            return synchronized(this) {
                shared ?: FirstAidRepository(
                    AndroidFirstAidIndexDataSource(context.applicationContext),
                    FirstAidArtifactResolver(
                        roots = DatabaseManager.dataDirectories(context.applicationContext),
                        requireReadablePdf = true,
                        pageCountProbe = { file ->
                            PdfBookEngine.open(context.applicationContext, file)?.use { engine -> engine.pageCount }
                        },
                    ),
                ).also { shared = it }
            }
        }
    }
}

internal fun validatedPdfPageIndex(oneBasedPage: Int, pageCount: Int): Int? =
    oneBasedPage.takeIf { pageCount > 0 && it in 1..pageCount }?.minus(1)

internal fun mergeFirstAidCandidateRows(
    ftsRows: List<FirstAidIndexRow>,
    likeRows: List<FirstAidIndexRow>,
    query: NormalizedQuery,
    limit: Int,
): List<FirstAidIndexRow> {
    if (limit <= 0) return emptyList()
    val unique = linkedMapOf<Pair<String, String>, FirstAidIndexRow>()
    (ftsRows + likeRows).forEach { row -> unique.putIfAbsent(row.headingId to row.edition, row) }
    return unique.values.sortedWith(
        compareBy<FirstAidIndexRow>({ firstAidClinicalRankBucket(it, query) }, { it.bm25 }, { it.page })
            .thenBy { MedicalQueryNormalizer.normalize(it.title) }
            .thenBy { it.headingId },
    ).take(limit)
}

private fun firstAidClinicalRankBucket(row: FirstAidIndexRow, query: NormalizedQuery): Int {
    if (query.tokens.isEmpty()) return 7
    val normalizedTitle = MedicalQueryNormalizer.normalize(row.title)
    fun tokens(value: String): Set<String> = MedicalQueryNormalizer.normalize(value)
        .split(' ')
        .filterTo(linkedSetOf(), String::isNotBlank)
    val all = query.tokens::all
    return when {
        normalizedTitle == query.normalized -> 0
        normalizedTitle.startsWith("${query.normalized} ") -> 1
        all(tokens(row.title)::contains) -> 2
        all(tokens(row.keywords)::contains) -> 3
        all(tokens(row.hierarchy)::contains) -> 4
        all(tokens(row.bodyText)::contains) -> 5
        else -> 6
    }
}

internal class AndroidFirstAidIndexDataSource(
    private val databaseProvider: () -> SQLiteDatabase?,
) : FirstAidIndexDataSource {
    constructor(context: Context) : this({ DatabaseManager.getFirstAidDb(context) })

    override fun activeEdition(): String? {
        val db = databaseProvider() ?: return null
        return runCatching {
            if (hasTable(db, "meta")) {
                db.rawQuery("SELECT value FROM meta WHERE key='edition' LIMIT 1", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0)?.trim()?.takeIf(String::isNotBlank) else null
                }
            } else null
        }.getOrNull() ?: newestEdition(db)
    }

    override fun searchRows(
        query: NormalizedQuery,
        candidateLimit: Int,
        requireAllTokens: Boolean,
    ): FirstAidIndexRead {
        val db = databaseProvider()
            ?: return FirstAidIndexRead(emptyList(), FirstAidAvailability.INDEX_MISSING, "First Aid index is not installed.")
        val schema = detectSchema(db)
            ?: return FirstAidIndexRead(emptyList(), FirstAidAvailability.SCHEMA_UNSUPPORTED, "No supported First Aid heading table was found.")
        return runCatching {
            val edition = activeEdition()
            val ftsVersion = if (schema.canonical && query.tokens.isNotEmpty()) ftsVersion(db) else null
            val ftsRows = if (ftsVersion != null) {
                runCatching {
                    queryFts(db, schema, query, edition, candidateLimit, requireAllTokens, ftsVersion)
                }
                    .onFailure { Log.w(TAG, "First Aid FTS unavailable; using ranked fallback", it) }
                    .getOrDefault(emptyList())
            } else emptyList()
            // The phone FTS4 artifact indexes the exact region fields and orders by
            // clinical relevance before truncation. Re-scanning every region with
            // LIKE after a successful match defeats the installed accelerator.
            if (ftsVersion == 4 && ftsRows.isNotEmpty()) {
                return@runCatching FirstAidIndexRead(
                    mergeFirstAidCandidateRows(ftsRows, emptyList(), query, candidateLimit),
                )
            }
            val likeRows = queryLike(
                db,
                schema,
                query,
                edition,
                candidateLimit,
                requireAllTokens,
            )
            FirstAidIndexRead(mergeFirstAidCandidateRows(ftsRows, likeRows, query, candidateLimit))
        }.getOrElse { error ->
            Log.e(TAG, "First Aid index query failed", error)
            FirstAidIndexRead(emptyList(), FirstAidAvailability.QUERY_FAILED, error.message?.take(180))
        }
    }

    override fun rowByHeadingId(headingId: String, edition: String?): FirstAidIndexRead {
        val db = databaseProvider()
            ?: return FirstAidIndexRead(emptyList(), FirstAidAvailability.INDEX_MISSING, "First Aid index is not installed.")
        val schema = detectSchema(db)
            ?: return FirstAidIndexRead(emptyList(), FirstAidAvailability.SCHEMA_UNSUPPORTED, "No supported First Aid heading table was found.")
        return runCatching {
            val idColumn = if (schema.canonical) "heading_id" else "id"
            val editionClause = if (schema.canonical && "edition" in schema.columns && !edition.isNullOrBlank()) {
                " AND edition=?"
            } else ""
            val args = buildList {
                add(headingId)
                if (editionClause.isNotEmpty()) add(edition.orEmpty())
            }.toTypedArray()
            val sql = "SELECT ${projection(schema)} FROM ${schema.table} " +
                "WHERE CAST($idColumn AS TEXT)=?$editionClause ORDER BY ${stableOrder(schema)} LIMIT 2"
            val fallbackBook = metaValue(db, "book_id").orEmpty()
            db.rawQuery(sql, args).use { cursor ->
                FirstAidIndexRead(readRows(cursor, fallbackBook))
            }
        }.getOrElse { error ->
            Log.e(TAG, "First Aid heading lookup failed", error)
            FirstAidIndexRead(emptyList(), FirstAidAvailability.QUERY_FAILED, error.message?.take(180))
        }
    }

    private fun queryFts(
        db: SQLiteDatabase,
        schema: FirstAidSchema,
        query: NormalizedQuery,
        edition: String?,
        limit: Int,
        requireAllTokens: Boolean,
        ftsVersion: Int,
    ): List<FirstAidIndexRow> {
        val match = SearchRanking.ftsExpression(query.tokens, requireAllTokens, useImplicitAnd = ftsVersion == 4)
        if (match.isBlank()) return emptyList()
        val editionClause = if ("edition" in schema.columns && !edition.isNullOrBlank()) "AND r.edition=?" else ""
        val relevance = if (ftsVersion == 4) likeRelevanceOrder(schema, query, "r") else null
        val score = if (ftsVersion == 4) "0.0" else "bm25(firstaid_fts, 8.0, 2.5, 1.0, 7.0)"
        val order = relevance?.let { "${it.first}, ${stableOrder(schema, "r")}" }
            ?: "fa_bm25, r.page, r.title"
        val args = buildList {
            add(match)
            if (editionClause.isNotEmpty()) add(edition.orEmpty())
            relevance?.let { addAll(it.second) }
            add(limit.toString())
        }.toTypedArray()
        val fallbackBook = metaValue(db, "book_id").orEmpty()
        return db.rawQuery(
            "SELECT ${projection(schema, "r")}, $score AS fa_bm25 " +
                "FROM firstaid_fts JOIN ${schema.table} r ON r.id=firstaid_fts.rowid " +
                "WHERE firstaid_fts MATCH ? $editionClause ORDER BY $order LIMIT ?",
            args,
        ).use { readRows(it, fallbackBook) }
    }

    private fun queryLike(
        db: SQLiteDatabase,
        schema: FirstAidSchema,
        query: NormalizedQuery,
        edition: String?,
        limit: Int,
        requireAllTokens: Boolean,
    ): List<FirstAidIndexRow> {
        val searchable = listOf("title", "hierarchy", "keywords", "body_text").filter(schema.columns::contains)
        val tokenClauses = query.tokens.map {
            searchable.joinToString(prefix = "(", postfix = ")", separator = " OR ") { column ->
                "$column LIKE ? ESCAPE '\\'"
            }
        }
        val whereParts = mutableListOf<String>()
        if (tokenClauses.isNotEmpty() && searchable.isNotEmpty()) {
            val joiner = if (requireAllTokens) " AND " else " OR "
            whereParts += tokenClauses.joinToString(joiner, prefix = "(", postfix = ")")
        }
        if (schema.canonical && "edition" in schema.columns && !edition.isNullOrBlank()) whereParts += "edition=?"
        val relevance = likeRelevanceOrder(schema, query)
        val args = buildList {
            query.tokens.forEach { token ->
                repeat(searchable.size) { add("%${escapeLike(token)}%") }
            }
            if (schema.canonical && "edition" in schema.columns && !edition.isNullOrBlank()) add(edition.orEmpty())
            addAll(relevance.second)
            add(limit.toString())
        }.toTypedArray()
        val where = whereParts.takeIf(List<String>::isNotEmpty)?.joinToString(" AND ", prefix = "WHERE ").orEmpty()
        val fallbackBook = metaValue(db, "book_id").orEmpty()
        return db.rawQuery(
            "SELECT ${projection(schema)}, 0.0 AS fa_bm25 FROM ${schema.table} $where " +
                "ORDER BY ${relevance.first}, ${stableOrder(schema)} LIMIT ?",
            args,
        ).use { readRows(it, fallbackBook) }
    }

    private fun likeRelevanceOrder(
        schema: FirstAidSchema,
        query: NormalizedQuery,
        alias: String? = null,
    ): Pair<String, List<String>> {
        if (query.tokens.isEmpty()) return "6" to emptyList()
        val fields = listOf("title", "keywords", "hierarchy", "body_text")
        val available = fields.filter(schema.columns::contains)
        val prefix = alias?.let { "$it." }.orEmpty()
        fun allTokens(column: String): String = query.tokens.joinToString(" AND ", "(", ")") {
            "lower($prefix$column) LIKE ? ESCAPE '\\'"
        }
        val clauses = buildList {
            if ("title" in available) {
                add("WHEN lower(${prefix}title)=? THEN 0")
                add("WHEN lower(${prefix}title) LIKE ? ESCAPE '\\' THEN 1")
            }
            available.forEachIndexed { index, column ->
                add("WHEN ${allTokens(column)} THEN ${index + 2}")
            }
        }
        val args = buildList {
            if ("title" in available) {
                add(query.normalized)
                add("${escapeLike(query.normalized)}%")
            }
            available.forEach { _ ->
                query.tokens.forEach { token -> add("%${escapeLike(token)}%") }
            }
        }
        return "CASE ${clauses.joinToString(" ")} ELSE 6 END" to args
    }

    private fun readRows(cursor: Cursor, fallbackBookId: String): List<FirstAidIndexRow> = buildList {
        while (cursor.moveToNext()) {
            val coords = listOf("x0", "y0", "x1", "y1").map { cursor.floatOrNull(it) }
            add(
                FirstAidIndexRow(
                    headingId = cursor.stringOrNull("fa_heading_id").orEmpty(),
                    edition = cursor.stringOrNull("fa_edition").orEmpty(),
                    bookId = cursor.stringOrNull("fa_book_id")?.takeIf(String::isNotBlank) ?: fallbackBookId,
                    page = cursor.intOrNull("fa_page") ?: 0,
                    pageEnd = cursor.intOrNull("fa_page_end") ?: cursor.intOrNull("fa_page") ?: 0,
                    coordinates = if (coords.all { it != null }) {
                        PdfRegionPoints(coords[0]!!, coords[1]!!, coords[2]!!, coords[3]!!)
                    } else null,
                    title = cursor.stringOrNull("fa_title").orEmpty(),
                    hierarchy = cursor.stringOrNull("fa_hierarchy").orEmpty(),
                    bodyText = cursor.stringOrNull("fa_body").orEmpty(),
                    keywords = cursor.stringOrNull("fa_keywords").orEmpty(),
                    bm25 = cursor.doubleOrNull("fa_bm25") ?: 0.0,
                    coordinatesMalformed = coords.any { it != null } && coords.any { it == null },
                ),
            )
        }
    }

    private fun projection(schema: FirstAidSchema, alias: String? = null): String {
        fun column(name: String, output: String, fallback: String = "NULL"): String {
            val prefix = alias?.let { "$it." }.orEmpty()
            return if (name in schema.columns) "$prefix$name AS $output" else "$fallback AS $output"
        }
        val idColumn = if (schema.canonical) "heading_id" else "id"
        return listOf(
            column(idColumn, "fa_heading_id", "''"),
            column("edition", "fa_edition", "'legacy'"),
            column("book_id", "fa_book_id", "''"),
            column("page", "fa_page", "0"),
            column("page_end", "fa_page_end", if ("page" in schema.columns) "${alias?.let { "$it." }.orEmpty()}page" else "0"),
            column("x0", "x0"),
            column("y0", "y0"),
            column("x1", "x1"),
            column("y1", "y1"),
            column("title", "fa_title", "''"),
            column("hierarchy", "fa_hierarchy", "''"),
            column("body_text", "fa_body", "''"),
            column("keywords", "fa_keywords", "''"),
        ).joinToString(", ")
    }

    private fun stableOrder(schema: FirstAidSchema, alias: String? = null): String = buildList {
        val prefix = alias?.let { "$it." }.orEmpty()
        if ("page" in schema.columns) add("${prefix}page")
        add("length(${prefix}title)")
        add(prefix + if (schema.canonical) "heading_id" else "id")
    }.joinToString(", ")

    private fun ftsVersion(db: SQLiteDatabase): Int? = db.rawQuery(
        "SELECT sql FROM sqlite_master WHERE type='table' AND name='firstaid_fts' LIMIT 1",
        null,
    ).use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        Regex("\\bUSING\\s+fts([45])\\b", RegexOption.IGNORE_CASE)
            .find(cursor.getString(0).orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun detectSchema(db: SQLiteDatabase): FirstAidSchema? {
        val canonical = tableColumns(db, "firstaid_regions")
        if (canonical.containsAll(CANONICAL_REQUIRED_COLUMNS)) {
            return FirstAidSchema("firstaid_regions", canonical, canonical = true)
        }
        for (table in listOf("headings", "firstaid_headings", "sections")) {
            val columns = tableColumns(db, table)
            if (columns.containsAll(LEGACY_REQUIRED_COLUMNS)) {
                return FirstAidSchema(table, columns, canonical = false)
            }
        }
        return null
    }

    private fun newestEdition(db: SQLiteDatabase): String? {
        val columns = tableColumns(db, "firstaid_regions")
        if ("edition" !in columns) return null
        val order = if ("updated_at" in columns) "MAX(updated_at) DESC," else ""
        return runCatching {
            db.rawQuery(
                "SELECT edition FROM firstaid_regions WHERE edition!='' GROUP BY edition ORDER BY $order edition DESC LIMIT 1",
                null,
            ).use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun metaValue(db: SQLiteDatabase, key: String): String? = if (hasTable(db, "meta")) runCatching {
        db.rawQuery("SELECT value FROM meta WHERE key=? LIMIT 1", arrayOf(key)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() else null

    private fun tableColumns(db: SQLiteDatabase, table: String): Set<String> = runCatching {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            buildSet {
                val name = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) if (name >= 0) add(cursor.getString(name).lowercase(Locale.ROOT))
            }
        }
    }.getOrDefault(emptySet())

    private fun hasTable(db: SQLiteDatabase, table: String): Boolean = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
        arrayOf(table),
    ).use(Cursor::moveToFirst)

    private fun escapeLike(value: String): String = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun Cursor.stringOrNull(column: String): String? = getColumnIndex(column).let { index ->
        if (index >= 0 && !isNull(index)) getString(index) else null
    }
    private fun Cursor.intOrNull(column: String): Int? = getColumnIndex(column).let { index ->
        if (index >= 0 && !isNull(index)) getInt(index) else null
    }
    private fun Cursor.floatOrNull(column: String): Float? = getColumnIndex(column).let { index ->
        if (index >= 0 && !isNull(index)) getFloat(index) else null
    }
    private fun Cursor.doubleOrNull(column: String): Double? = getColumnIndex(column).let { index ->
        if (index >= 0 && !isNull(index)) getDouble(index) else null
    }

    private data class FirstAidSchema(val table: String, val columns: Set<String>, val canonical: Boolean)

    private companion object {
        const val TAG = "FirstAidRepository"
        val CANONICAL_REQUIRED_COLUMNS = setOf(
            "id", "heading_id", "book_id", "page", "edition", "title", "x0", "y0", "x1", "y1",
        )
        val LEGACY_REQUIRED_COLUMNS = setOf("id", "title", "page")
    }
}
