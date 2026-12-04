package com.example.myapplication.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.myapplication.data.AppLog as Log
import java.io.File
import java.net.URLDecoder

internal fun mergeTitleAndBodyIndexCandidates(
    queryTokens: List<String>,
    titleCandidates: List<SearchCandidate>,
    bodyCandidates: List<SearchCandidate>,
    limit: Int,
): List<SearchCandidate> {
    val query = queryTokens.joinToString(" ")
    if (query.isBlank() || limit <= 0) return emptyList()
    return SearchRanking.rank(query, titleCandidates + bodyCandidates)
        .asSequence()
        .map(RankedSearchCandidate::candidate)
        .take(limit)
        .toList()
}

object SearchService {
    private const val TAG = "SearchService"
    private const val MAX_VISIBLE_SUGGESTIONS = 20
    private const val SUGGESTION_OVERFETCH = 4
    private const val MAX_CORRECTION_LEXICON_TERMS = 4_096
    private const val MAX_SUGGESTION_PAGE_SIZE = 96
    private const val MAX_SUGGESTION_INSPECTED_ROWS = 4_096
    private val correctionLexiconCache = CorrectionLexiconCache()
    private val installedSnapshotCache = InstalledSearchSnapshotCache()
    private val candidateAvailabilityCache = SearchCandidateAvailabilityCache()
    @Volatile private var preparedGeneration = -1L

    private data class RankedResult(
        val result: SearchResult,
        val score: Double
    )

    /**
     * Recognizes only local UpToDate reader URLs. External URLs deliberately remain untouched
     * so neither a network page nor a scraped calculator can be substituted for local content.
     */
    fun localContentLocator(url: String): LocalContentLocator? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("file://", ignoreCase = true)) return null
        val lower = trimmed.lowercase()
        if (!(lower.contains("uptodate") || lower.contains("topic") || lower.contains("article"))) return null
        val topicId = (Regex("""(?:[?&](?:topicId|topic_id|topic|t)=|/topic/|topicRef)(\d+)""", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.getOrNull(1)
            ?: if (Regex("""/topic\.html?(?:[?#]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                Regex("""[?&]id=(\d+)""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)
            } else null) ?: return null
        val anchor = trimmed.substringAfter('#', "").trim().takeIf { it.isNotBlank() }
        return LocalContentLocator.UtdTopic(topicId, anchor)
    }

    fun calculatorCatalogId(rawId: String): String = CalculatorCatalogIds.normalize(rawId)

    private fun sanitizeFtsQuery(query: String): String {
        val tokens = Regex("""[\p{L}\p{N}][\p{L}\p{N}-]*""")
            .findAll(query)
            .map { it.value.trim('-').replace("\"", "") }
            .filter { it.isNotBlank() }
            .map { token ->
                when {
                    token.contains("-") -> "\"$token\""
                    token.all { it.isDigit() } -> token
                    else -> "$token*"
                }
            }
            .toList()
        // OR keeps multi-word clinical searches useful when an indexed title/body uses
        // only part of the phrase (for example "acute ischemic stroke"). Exact and
        // prefix title boosts below still rank the closest full-phrase match first.
        return tokens.joinToString(" OR ")
    }

    private fun escapeLikeQuery(query: String): String {
        return query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }

    private fun cleanPreview(text: String, maxLength: Int = 150): String {
        val cleaned = text
            .replace(Regex("<[^>]*>"), " ")
            .replace(Regex("&nbsp;|&#160;"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength).trimEnd() + "..."
    }

    private fun Cursor.stringOrNull(column: String): String? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun Cursor.doubleOrNull(column: String): Double? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getDouble(index) else null
    }

    private fun sourceFromString(source: String): SearchSource? =
        SearchSourceRegistry.sourceForRouteKey(source)

    private fun refIdFromGlobal(source: String, externalId: String, href: String): String {
        val lowerSource = source.lowercase()
        return when (lowerSource) {
            "amboss" -> {
                Regex("""(?:doc=|/amboss/|amboss://)(\d+)""").find(href)?.groupValues?.getOrNull(1)
                    ?: externalId.removePrefix("toc:").takeIf { it.all(Char::isDigit) }
                    ?: externalId
            }
            "utd", "uptodate", "up_to_date" -> {
                Regex("""(?:t=|topic=|/topic/|uptodate://)(\d+)""").find(href)?.groupValues?.getOrNull(1)
                    ?: externalId.takeIf { it.all(Char::isDigit) }
                    ?: externalId
            }
            "drugs", "drug" -> {
                Regex("""(?:id=|drug://|/drug/)(\d+)""").find(href)?.groupValues?.getOrNull(1) ?: externalId
            }
            "qbank" -> {
                // uworld_table entries are encoded "uworld-table:<bank>:<exhibitId>". These are NOT
                // questions — opening them as a question id fails ("not found"). Re-tag them as
                // "exhibit:<bank>:<exhibitId>" so QbankScreen opens the standalone table viewer.
                // Normal questions keep their "<bank>:<qid>" prefix so the deep-link opens the
                // RIGHT bank (e.g. step1:100) instead of falling back to the default bank.
                if (externalId.startsWith("uworld-table:"))
                    "exhibit:" + externalId.removePrefix("uworld-table:")
                else externalId
            }
            "uworld" -> {
                // UWorld LIBRARY article: href is /library/uworld?doc=<id>; external_id is the
                // doc id or "toc:<tocId>". Resolve to the doc id the library reader expects.
                // (This branch was previously unreachable — "uworld" was shadowed by the qbank
                // case above, so chapter results dead-ended.)
                if (externalId.startsWith("uworld-table:"))
                    "exhibit:" + externalId.removePrefix("uworld-table:")
                else
                    Regex("""doc=(\d+)""").find(href)?.groupValues?.getOrNull(1)
                        ?: externalId.removePrefix("toc:").takeIf { it.all(Char::isDigit) }
                        ?: externalId
            }
            "firstaid", "first_aid", "fa" -> externalId
            "books", "book", "library", "pdf" -> {
                val rawPath = Regex("""(?:path=)([^&]+)""").find(href)?.groupValues?.getOrNull(1)
                    ?: externalId.removePrefix("chapter:")
                val decoded = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
                val page = Regex("""(?:page=)(\d+)""").find(href)?.groupValues?.getOrNull(1)
                if (page != null) "$decoded?page=$page" else decoded
            }
            "calc", "calculator", "calculators" -> calculatorCatalogId(externalId)
            "diseases" -> {
                // clinic_image entries → "image:<file>.jpg"; disease cards → "disease:<name>".
                // The DiseaseScreen routes on this prefix.
                if (externalId.startsWith("clinic-image:"))
                    "image:" + externalId.removePrefix("clinic-image:")
                else
                    "disease:" + externalId
            }
            else -> externalId
        }
    }

    private fun titleScore(query: String, title: String, base: Double): Double {
        val q = query.lowercase()
        val t = title.lowercase()
        return when {
            t == q -> base - 0.8
            t.startsWith(q) -> base - 0.35
            t.contains(q) -> base
            else -> base + 0.7
        }
    }

    /**
     * Source buckets in clinical-study priority order, each mapped to its UI source.
     * This is the phone twin of the desktop `unified_search` group order: a USMLE
     * learner wants First Aid / AMBOSS / UWorld high-yield content first, the deep
     * UpToDate corpus next, then drugs / qbank / calculators / library.
     */
    private val GROUP_ORDER: List<Pair<String, SearchSource>> = listOf(
        "firstaid" to SearchSource.FIRSTAID,
        "amboss"   to SearchSource.AMBOSS,
        "uworld"   to SearchSource.UWORLD_LIB,
        "utd"      to SearchSource.UTD,
        "drugs"    to SearchSource.DRUGS,
        "qbank"    to SearchSource.QBANK,
        "diseases" to SearchSource.DISEASES,
        "calc"     to SearchSource.CALC,
        "books"    to SearchSource.BOOKS,
    )

    /**
     * Per-source result cap. Without this the flat bm25 query lets UpToDate (21,550
     * indexed topics) take 30–34 of the top 40 slots, starving AMBOSS/UWorld/Drugs/
     * QBank to 0–2 — which is exactly the "search only shows First Aid/UTD/Drugs"
     * symptom. Capping per source guarantees every source a visible section.
     */
    private val SOURCE_CAP: Map<String, Int> = mapOf(
        "firstaid" to 5, "amboss" to 6, "uworld" to 6, "utd" to 6,
        "drugs" to 6, "qbank" to 6, "diseases" to 6, "calc" to 5, "books" to 6,
    )

    private val SOURCE_ALIASES: Map<String, List<String>> = mapOf(
        "utd" to listOf("utd", "uptodate", "up_to_date"),
        "drugs" to listOf("drugs", "drug", "lexi"),
        "books" to listOf("books", "book", "library", "pdf"),
        "calc" to listOf("calc", "calculator", "calculators"),
        "firstaid" to listOf("firstaid", "first_aid", "fa")
    )

    /** Match the desktop `_normalize`: lowercase, non-alphanumerics → space, collapse. */
    private fun normalizeTerm(text: String): String = MedicalQueryNormalizer.normalize(text)

    /** Flat globally-ranked results for the installed sources on this device. */
    fun search(context: Context, query: String, limit: Int = 40): List<SearchResult> {
        return search(
            context,
            SearchRequest(query, SearchSource.values().toSet(), limit, SearchMode.ALL),
        ).flat
    }

    /** Explicit request API used by source-scoped search and future query correction. */
    fun search(context: Context, request: SearchRequest): SearchResponse =
        searchInternal(context, request, installedSnapshot = null)

    internal fun search(
        context: Context,
        request: SearchRequest,
        installedSources: Set<SearchSource>,
    ): SearchResponse = searchInternal(context, request, installedSources)

    private fun searchInternal(
        context: Context,
        request: SearchRequest,
        installedSnapshot: Set<SearchSource>?,
    ): SearchResponse {
        val artifactProbe = DeviceArtifactProbe(context)
        val registry = SearchSourceRegistry(artifactProbe)
        val sourceSnapshot = installedSourceSnapshot(context)
        val availableSources = installedSnapshot?.toCollection(linkedSetOf()) ?: sourceSnapshot.sources
        val artifactValidator = AndroidSearchCandidateArtifactValidator(
            context = context,
            generation = sourceSnapshot.generation,
            cache = candidateAvailabilityCache,
        )
        val queryVariants = MedicalSearchQueryPlanner.variants(
            query = request.query,
            suggestions = if (MedicalSearchQueryPlanner.isAbbreviationCandidate(request.query)) {
                suggestAbbreviationsInternal(context, request.query, 4, availableSources)
            } else {
                emptyList()
            },
        )
        val response = SearchCoordinator(
            backend = LayeredSearchBackend(
                primary = GlobalIndexSearchBackend(context, registry, artifactValidator),
                local = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context)),
            ),
            availability = SearchAvailabilityProvider { availableSources },
            sourceRunner = BoundedConcurrentSearchSourceRunner(),
        ).search(request, queryVariants)
        if (!SearchCorrectionPolicy.isWeak(request.query, response)) return response
        val installed = request.sources.intersect(availableSources)
        val db = DatabaseManager.getGlobalSearchDb(context) ?: return response
        val lexicon = loadInstalledCorrectionLexicon(
            db,
            registry,
            installed,
            artifactProbe.searchPackGeneration(installed),
        )
        if (lexicon.isEmpty()) return response
        return SearchCorrectionPolicy.attach(
            request = request,
            response = response,
            normalizer = MedicalQueryNormalizer(lexicon = lexicon),
        )
    }

    /** Warms the immutable installed snapshot and the two cold indexes while the search UI is idle. */
    @Synchronized
    fun prepare(context: Context) {
        val snapshot = installedSourceSnapshot(context)
        if (preparedGeneration == snapshot.generation) return
        DatabaseManager.getGlobalSearchDb(context)?.let(::warmCompatibleGlobalIndex)
        if (SearchSource.FIRSTAID in snapshot.sources) {
            runCatching { FirstAidRepository.from(context).search(query = "", limit = 1) }
                .onFailure { error -> Log.w(TAG, "First Aid search warm-up unavailable", error) }
        }
        preparedGeneration = snapshot.generation
    }

    private fun warmCompatibleGlobalIndex(db: SQLiteDatabase) {
        runCatching {
            val declaration = db.rawQuery(
                "SELECT sql FROM sqlite_master WHERE name='entries_fts' LIMIT 1",
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }
            if (!declaration.contains("fts4", ignoreCase = true)) return@runCatching
            db.rawQuery(
                "SELECT docid FROM entries_fts WHERE entries_fts MATCH 'medical*' LIMIT 1",
                null,
            ).use(Cursor::moveToFirst)
        }.onFailure { error -> Log.w(TAG, "Phone search index warm-up unavailable", error) }
    }

    /** Clears data-derived search state after a pack is replaced without restarting the process. */
    internal fun invalidateCaches() {
        correctionLexiconCache.clear()
        installedSnapshotCache.clear()
        candidateAvailabilityCache.clear()
        preparedGeneration = -1L
        AndroidLocalArtifactGateway.invalidateCaches()
    }

    private fun installedSourceSnapshot(context: Context): InstalledSearchSnapshot =
        installedSnapshotCache.getOrLoad {
            runCatching { SearchSourceRegistry.availableSources(context) }
                .getOrElse { error ->
                    Log.w(TAG, "Installed search-source probe failed", error)
                    emptySet()
                }
        }

    /**
     * Map a content_concepts (source, source_id, href) triple to a phone nav target,
     * reusing the same source + id resolution as search results — so the concept card
     * routes qbank (`step1:100`), books (path+page from href), diseases (`disease:<name>`),
     * uworld, etc. exactly like a tapped search result.
     */
    fun navTargetFor(source: String, sourceId: String, href: String): Pair<SearchSource, String>? {
        val routedSource = SearchSourceRegistry.sourceForRouteKey(source) ?: return null
        return routedSource to refIdFromGlobal(source, sourceId, href)
    }

    /** Compatibility adapter for the current UI; Task 4 consumes [SearchResponse] directly. */
    fun searchGrouped(context: Context, query: String, limit: Int = 40): GroupedSearch {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return GroupedSearch(null, emptyList(), emptyList())
        val definition = runCatching { getDefinition(context, cleanQuery) }.getOrNull()
        val response = search(
            context,
            SearchRequest(cleanQuery, SearchSource.values().toSet(), limit, SearchMode.ALL),
        )
        return GroupedSearch(definition, response.groups, response.flat)
    }

    /**
     * Android implementation of the injectable retrieval boundary. Each call is already filtered
     * to an installed source by [SearchCoordinator], and each row is checked against its precise
     * local artifact before it can become a result.
     */
    private class GlobalIndexSearchBackend(
        private val context: Context,
        private val registry: SearchSourceRegistry,
        private val artifactValidator: SearchCandidateArtifactValidator,
    ) : SearchBackend {
        private data class IndexedSearchRow(
            val source: String,
            val kind: String?,
            val externalId: String,
            val title: String,
            val subtitle: String,
            val href: String,
            val searchText: String,
            val preview: String,
            val bm25: Double,
            val curatedWeight: Double,
        )

        override fun query(request: BackendSearchRequest): List<SearchCandidate> {
            if (request.source == SearchSource.FIRSTAID) {
                error("First Aid is retrieved only from its PDF-validating local index.")
            }
            val db = DatabaseManager.getGlobalSearchDb(context)
                ?: error("The global search index is not installed.")
            val mode = indexMode(db)
            if (mode == SearchIndexMode.UNUSABLE) {
                error("The global search index schema is unavailable.")
            }
            val sourceNames = SearchSourceRegistry.indexKeysFor(request.source).sorted()
            if (sourceNames.isEmpty()) error("The requested source has no routable index key.")
            val targetCount = request.candidateLimit.coerceIn(1, MAX_BACKEND_CANDIDATES)
            val pageSize = targetCount
            val maxInspectedRows = minOf(targetCount * MAX_INSPECTION_MULTIPLIER, MAX_INSPECTED_ROWS)

            fun collect(queryMode: SearchIndexMode): List<SearchCandidate> = SearchCandidatePager.collect(
                    targetCount = targetCount,
                    pageSize = pageSize,
                    maxInspectedRows = maxInspectedRows,
                    fetchPage = { offset, limit ->
                        queryPage(db, request, sourceNames, offset, limit, queryMode)
                    },
                    transform = { row -> row.toCandidateOrNull(request.source) },
                )
            return if (mode == SearchIndexMode.FTS4) {
                val titleCandidates = collect(SearchIndexMode.TITLE_INDEX)
                val bodyCandidates = runCatching { collect(mode) }.getOrElse { ftsFailure ->
                    Log.w(TAG, "FTS4 body lookup unavailable; keeping validated title matches", ftsFailure)
                    // Preserve an independently valid title/alias even when the optional
                    // body accelerator is corrupt. With no title hit, retain the failure
                    // so the local layer can recover or report the unavailable source.
                    if (titleCandidates.isEmpty()) throw ftsFailure
                    emptyList()
                }
                mergeTitleAndBodyIndexCandidates(
                    queryTokens = request.tokens,
                    titleCandidates = titleCandidates,
                    bodyCandidates = bodyCandidates,
                    limit = targetCount,
                )
            } else if (mode == SearchIndexMode.FTS5) {
                runCatching { collect(mode) }.getOrElse { ftsFailure ->
                    Log.w(TAG, "Desktop FTS5 is unavailable on Android; using indexed titles", ftsFailure)
                    collect(SearchIndexMode.TITLE_INDEX)
                }
            } else {
                collect(mode)
            }
        }

        private fun queryPage(
            db: SQLiteDatabase,
            request: BackendSearchRequest,
            sourceNames: List<String>,
            offset: Int,
            limit: Int,
            mode: SearchIndexMode,
        ): List<IndexedSearchRow> = when (mode) {
            SearchIndexMode.FTS4 -> queryFts4Page(
                db,
                request.matchExpression,
                sourceNames,
                offset,
                limit,
            )
            SearchIndexMode.FTS5 -> queryFts5Page(
                db,
                request.matchExpression,
                sourceNames,
                offset,
                limit,
            )
            SearchIndexMode.TITLE_INDEX -> queryTitlePage(
                db,
                request.tokens.joinToString(" "),
                sourceNames,
                offset,
                limit,
            )
            SearchIndexMode.UNUSABLE -> emptyList()
        }

        private fun queryFts5Page(
            db: SQLiteDatabase,
            matchExpression: String,
            sourceNames: List<String>,
            offset: Int,
            limit: Int,
        ): List<IndexedSearchRow> {
            val placeholders = sourceNames.joinToString(",") { "?" }
            val rows = mutableListOf<IndexedSearchRow>()
            db.rawQuery(
                """
                SELECT e.source, e.kind, e.external_id, e.title, e.subtitle, e.href,
                       e.search_text, e.weight,
                       snippet(entries_fts, 2, '<b>', '</b>', '...', 24) AS preview,
                       bm25(entries_fts, 8.0, 2.5, 1.0) AS fts_rank
                FROM entries_fts
                JOIN entries e ON e.id = entries_fts.rowid
                WHERE entries_fts MATCH ? AND e.source IN ($placeholders)
                ORDER BY fts_rank ASC, e.weight DESC, e.id ASC
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf(
                    matchExpression,
                    *sourceNames.toTypedArray(),
                    limit.toString(),
                    offset.toString(),
                ),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val indexedSource = cursor.stringOrNull("source") ?: continue
                    val externalId = cursor.stringOrNull("external_id") ?: continue
                    val kind = cursor.stringOrNull("kind")
                    val href = cursor.stringOrNull("href") ?: ""
                    val title = cursor.stringOrNull("title")?.takeIf(String::isNotBlank) ?: continue
                    val subtitle = cursor.stringOrNull("subtitle") ?: kind.orEmpty()
                    val body = cursor.stringOrNull("search_text").orEmpty()
                    rows += IndexedSearchRow(
                        source = indexedSource,
                        kind = kind,
                        externalId = externalId,
                        title = title,
                        subtitle = subtitle,
                        href = href,
                        searchText = body,
                        preview = cursor.stringOrNull("preview") ?: body,
                        bm25 = cursor.doubleOrNull("fts_rank") ?: 0.0,
                        curatedWeight = cursor.doubleOrNull("weight") ?: 0.0,
                    )
                }
            }
            return rows
        }

        private fun queryFts4Page(
            db: SQLiteDatabase,
            matchExpression: String,
            sourceNames: List<String>,
            offset: Int,
            limit: Int,
        ): List<IndexedSearchRow> {
            if (matchExpression.isBlank()) return emptyList()
            val placeholders = sourceNames.joinToString(",") { "?" }
            val rows = mutableListOf<IndexedSearchRow>()
            db.rawQuery(
                """
                SELECT e.source, e.kind, e.external_id, e.title, e.subtitle, e.href,
                       e.search_text, e.weight, e.search_text AS preview, 0.0 AS fts_rank
                FROM entries_fts f
                JOIN entries e ON e.id = f.docid
                WHERE entries_fts MATCH ? AND e.source IN ($placeholders)
                ORDER BY e.weight DESC, length(e.title_norm), e.title_norm, e.id
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf(
                    matchExpression,
                    *sourceNames.toTypedArray(),
                    limit.toString(),
                    offset.toString(),
                ),
            ).use { cursor -> readIndexedRows(cursor, rows) }
            return rows
        }

        private fun queryTitlePage(
            db: SQLiteDatabase,
            normalizedQuery: String,
            sourceNames: List<String>,
            offset: Int,
            limit: Int,
        ): List<IndexedSearchRow> {
            val prefix = MedicalQueryNormalizer.normalize(normalizedQuery)
            if (prefix.isBlank()) return emptyList()
            val placeholders = sourceNames.joinToString(",") { "?" }
            val rows = mutableListOf<IndexedSearchRow>()
            db.rawQuery(
                """
                SELECT e.source, e.kind, e.external_id, e.title, e.subtitle, e.href,
                       e.search_text, e.weight, e.search_text AS preview, 0.0 AS fts_rank
                FROM entries e
                WHERE e.source IN ($placeholders)
                  AND e.title_norm >= ? AND e.title_norm < ?
                ORDER BY e.weight DESC, length(e.title_norm), e.title_norm, e.id
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf(
                    *sourceNames.toTypedArray(),
                    prefix,
                    "$prefix\uffff",
                    limit.toString(),
                    offset.toString(),
                ),
            ).use { cursor -> readIndexedRows(cursor, rows) }
            return rows
        }

        private fun readIndexedRows(
            cursor: Cursor,
            rows: MutableList<IndexedSearchRow>,
        ) {
            while (cursor.moveToNext()) {
                val indexedSource = cursor.stringOrNull("source") ?: continue
                val externalId = cursor.stringOrNull("external_id") ?: continue
                val kind = cursor.stringOrNull("kind")
                val href = cursor.stringOrNull("href") ?: ""
                val title = cursor.stringOrNull("title")?.takeIf(String::isNotBlank) ?: continue
                val subtitle = cursor.stringOrNull("subtitle") ?: kind.orEmpty()
                val body = cursor.stringOrNull("search_text").orEmpty()
                rows += IndexedSearchRow(
                    source = indexedSource,
                    kind = kind,
                    externalId = externalId,
                    title = title,
                    subtitle = subtitle,
                    href = href,
                    searchText = body,
                    preview = cursor.stringOrNull("preview") ?: body,
                    bm25 = cursor.doubleOrNull("fts_rank") ?: 0.0,
                    curatedWeight = cursor.doubleOrNull("weight") ?: 0.0,
                )
            }
        }

        private fun indexMode(db: SQLiteDatabase): SearchIndexMode {
            val declarations = mutableMapOf<String, String>()
            db.rawQuery(
                "SELECT name, sql FROM sqlite_master WHERE name IN ('entries', 'entries_fts')",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: continue
                    declarations[name] = if (cursor.isNull(1)) "" else cursor.getString(1)
                }
            }
            return SearchIndexCapabilities.inspect(
                tableSql = declarations,
                columns = mapOf(
                    "entries" to SearchService.tableColumns(db, "entries"),
                    "entries_fts" to SearchService.tableColumns(db, "entries_fts"),
                ),
            )
        }

        private fun IndexedSearchRow.toCandidateOrNull(requestedSource: SearchSource): SearchCandidate? {
            if (!SearchSourceRegistry.rowMapsTo(source, requestedSource)) return null
            if (suggestionRequiresEntryEvidence(requestedSource) &&
                !registry.resultCapability(source, externalId, kind, href).available
            ) return null
            val candidate = SearchCandidate(
                result = SearchResult(
                    id = SearchService.refIdFromGlobal(source, externalId, href),
                    title = title,
                    previewText = SearchService.cleanPreview(preview),
                    source = requestedSource,
                    extra = subtitle.ifBlank { null },
                    kind = kind,
                    href = href,
                ),
                body = searchText,
                metadata = subtitle,
                bm25 = bm25,
                curatedWeight = curatedWeight,
            )
            return candidate.takeIf(artifactValidator::isAvailable)
        }

        private fun Cursor.stringOrNull(column: String): String? {
            val index = getColumnIndex(column)
            return if (index >= 0 && !isNull(index)) getString(index) else null
        }

        private fun Cursor.doubleOrNull(column: String): Double? {
            val index = getColumnIndex(column)
            return if (index >= 0 && !isNull(index)) getDouble(index) else null
        }

        private companion object {
            const val MAX_BACKEND_CANDIDATES = 96
            const val MAX_INSPECTION_MULTIPLIER = 4
            const val MAX_INSPECTED_ROWS = 288
        }
    }

    /** One capped, bm25-ranked FTS query against the global index, restricted to a source. */
    private fun queryEntriesBucket(
        db: SQLiteDatabase,
        query: String,
        ftsQuery: String,
        source: String,
        cap: Int
    ): List<SearchResult> {
        if (ftsQuery.isBlank()) return emptyList()
        val results = mutableListOf<SearchResult>()
        val seenTitles = HashSet<String>()
        val sourceNames = SOURCE_ALIASES[source] ?: listOf(source)
        val sourcePlaceholders = sourceNames.joinToString(",") { "?" }
        try {
            db.rawQuery(
                """
                SELECT e.source, e.kind, e.external_id, e.title, e.subtitle, e.href,
                       snippet(entries_fts, 2, '<b>', '</b>', '...', 24) AS preview,
                       bm25(entries_fts, 8.0, 2.5, 1.0)
                       -- Within qbank, float UWorld tables/exhibits above raw questions.
                       + (CASE WHEN e.kind = 'question' THEN 2.0 ELSE 0.0 END)
                       -- Demote consumer "Patient education" UTD topics below clinician articles.
                       + (CASE WHEN e.source = 'utd' AND lower(e.title) LIKE 'patient education%' THEN 5.0 ELSE 0.0 END)
                       - (CASE WHEN lower(e.title) = lower(?) THEN 3.2 ELSE 0.0 END)
                       - (CASE WHEN lower(e.title) LIKE lower(?) THEN 1.8 ELSE 0.0 END)
                       - (e.weight / 1000.0) AS rank
                FROM entries_fts
                JOIN entries e ON e.id = entries_fts.rowid
                WHERE entries_fts MATCH ? AND e.source IN ($sourcePlaceholders)
                ORDER BY rank ASC
                LIMIT ?
                """.trimIndent(),
                // Over-fetch so we can drop same-title dupes (e.g. AMBOSS article + chapter
                // share a title) and still fill the cap.
                arrayOf(
                    query,
                    "${escapeLikeQuery(query)}%",
                    ftsQuery,
                    *sourceNames.toTypedArray(),
                    (cap * 3).toString()
                )
            ).use { cursor ->
                while (cursor.moveToNext() && results.size < cap) {
                    val src = cursor.stringOrNull("source") ?: continue
                    val routedSource = sourceFromString(src) ?: continue
                    val title = cursor.stringOrNull("title") ?: "Untitled"
                    val titleKey = normalizeTerm(title).ifBlank { title.lowercase() }
                    if (!seenTitles.add(titleKey)) continue
                    val externalId = cursor.stringOrNull("external_id") ?: ""
                    val href = cursor.stringOrNull("href") ?: ""
                    val kind = cursor.stringOrNull("kind")
                    val subtitle = cursor.stringOrNull("subtitle") ?: kind
                    results.add(
                        SearchResult(
                            id = refIdFromGlobal(src, externalId, href),
                            title = title,
                            previewText = cleanPreview(cursor.stringOrNull("preview") ?: subtitle ?: ""),
                            source = routedSource,
                            extra = subtitle,
                            kind = kind,
                            href = href
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Bucket FTS failed for source=$source", e)
        }
        return results
    }

    /**
     * Weighted round-robin merge of the capped buckets so the flat "All" list
     * interleaves sources instead of front-loading one. Mirrors the intent of the
     * desktop `_diversify_flat_results`. Buckets are already individually ranked, so
     * stepping one item from each (in GROUP_ORDER priority) is enough.
     */
    private fun diversify(groups: List<SearchGroup>, limit: Int): List<SearchResult> {
        if (groups.isEmpty() || limit <= 0) return emptyList()
        val queues = groups.map { ArrayDeque(it.items) }
        val out = mutableListOf<SearchResult>()
        val seen = HashSet<String>()
        var progressed = true
        while (out.size < limit && progressed) {
            progressed = false
            for (q in queues) {
                val item = q.removeFirstOrNull() ?: continue
                progressed = true
                if (seen.add("${item.source}:${item.id}")) {
                    out.add(item)
                    if (out.size >= limit) break
                }
            }
        }
        return out
    }

    /**
     * Definition chip for the query — UMLS concept first (covers abbreviations like
     * "MI" → Myocardial infarction and ships a one-line definition), glossary second.
     */
    fun getDefinition(context: Context, query: String): SearchDefinition? {
        val q = query.trim()
        if (q.length < 2 || q.length > 64) return null
        val qn = normalizeTerm(q)
        if (qn.isEmpty()) return null
        try {
            DatabaseManager.getUmlsDb(context)?.let { db ->
                db.rawQuery(
                    """
                    SELECT c.cui, c.preferred_name, c.semantic_group,
                           COALESCE(
                             c.definition,
                             (SELECT d.definition FROM umls_definitions d WHERE d.cui = c.cui ORDER BY d.source_rank LIMIT 1)
                           ) AS def
                    FROM umls_terms t
                    JOIN umls_concepts c ON c.cui = t.cui
                    WHERE t.term_norm = ?
                    ORDER BY c.term_count DESC
                    LIMIT 1
                    """.trimIndent(),
                    arrayOf(qn)
                ).use { c ->
                    if (c.moveToFirst()) {
                        val cui = c.stringOrNull("cui")
                        val name = c.stringOrNull("preferred_name")
                        val grp = c.stringOrNull("semantic_group")
                        val def = c.stringOrNull("def")
                        val expansion = if (!name.isNullOrBlank() && normalizeTerm(name) != qn) name else null
                        if (!def.isNullOrBlank() || expansion != null) {
                            return SearchDefinition(
                                term = name?.takeIf { it.isNotBlank() } ?: q,
                                expansion = expansion,
                                definition = def?.takeIf { it.isNotBlank() },
                                source = "UMLS" + (grp?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                cui = cui?.takeIf { it.isNotBlank() }
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "UMLS definition lookup failed", e)
        }
        val gloss = getGlossaryDefinition(context, q)
        if (gloss != null && (!gloss.definition.isNullOrBlank() || !gloss.expansion.isNullOrBlank())) {
            return SearchDefinition(gloss.term, gloss.expansion, gloss.definition, gloss.source ?: "Glossary")
        }
        return null
    }

    /** Installed-only type-ahead: abbreviation expansions plus source-owned term completions. */
    fun suggest(context: Context, prefix: String, limit: Int = 8): List<SearchSuggestion> =
        suggestInternal(context, prefix, limit, installedSnapshot = null)

    internal fun suggest(
        context: Context,
        prefix: String,
        installedSources: Set<SearchSource>,
        limit: Int = 8,
    ): List<SearchSuggestion> = suggestInternal(context, prefix, limit, installedSources)

    private fun suggestInternal(
        context: Context,
        prefix: String,
        limit: Int,
        installedSnapshot: Set<SearchSource>?,
    ): List<SearchSuggestion> {
        val boundedLimit = boundedSuggestionLimit(limit) ?: return emptyList()
        val query = MedicalQueryNormalizer().normalized(prefix)
        if (query.normalized.length < 2) return emptyList()
        val db = DatabaseManager.getGlobalSearchDb(context) ?: return emptyList()
        val registry = SearchSourceRegistry(DeviceArtifactProbe(context))
        val installed = installedSnapshot?.toCollection(linkedSetOf())
            ?: installedSourceSnapshot(context).sources
        if (installed.isEmpty()) return emptyList()
        val fetchLimit = boundedLimit * SUGGESTION_OVERFETCH
        val rows = mutableListOf<OwnedSuggestionRow>()
        rows += loadInstalledAbbreviationRows(db, query, registry, installed, fetchLimit)
        rows += loadInstalledTermRows(db, query, registry, installed, fetchLimit)
        return SearchSuggestionRanking.select(rows, installed, boundedLimit)
    }

    /** Exact abbreviation planning avoids the much broader term-completion path during search. */
    private fun suggestAbbreviationsInternal(
        context: Context,
        queryText: String,
        limit: Int,
        installed: Set<SearchSource>,
    ): List<SearchSuggestion> {
        val boundedLimit = boundedSuggestionLimit(limit) ?: return emptyList()
        val query = MedicalQueryNormalizer().normalized(queryText)
        if (query.tokens.size != 1 || query.normalized.length !in 2..12 || installed.isEmpty()) {
            return emptyList()
        }
        val db = DatabaseManager.getGlobalSearchDb(context) ?: return emptyList()
        val registry = SearchSourceRegistry(DeviceArtifactProbe(context))
        val rows = loadInstalledAbbreviationRows(
            db = db,
            query = query,
            registry = registry,
            installed = installed,
            limit = boundedLimit * SUGGESTION_OVERFETCH,
        )
        return SearchSuggestionRanking.select(rows, installed, boundedLimit)
            .filter(SearchSuggestion::isAbbreviation)
    }

    /** Safe public boundary used by the search UI after its debounce has elapsed. */
    fun installedSources(context: Context): Set<SearchSource> = installedSourceSnapshot(context).sources

    /** Definition lookup failures are optional context and must never hide ranked results. */
    fun definition(context: Context, query: String): SearchDefinition? = runCatching {
        getDefinition(context, query)
    }.getOrElse { error ->
        Log.w(TAG, "Search definition lookup failed", error)
        null
    }

    private fun loadInstalledAbbreviationRows(
        db: SQLiteDatabase,
        query: NormalizedQuery,
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        if (query.tokens.size != 1 || query.normalized.length !in 2..12 ||
            !hasTable(db, "abbr_suggestions")
        ) return emptyList()
        val rows = mutableListOf<OwnedSuggestionRow>()
        val columns = tableColumns(db, "abbr_suggestions")
        if ("source" in columns) {
            val directSources = installed.filterTo(linkedSetOf()) { !suggestionRequiresEntryEvidence(it) }
            val directKeys = installedIndexKeys(directSources)
            if (directKeys.isNotEmpty()) {
                rows += loadOwnedAbbreviationRows(db, query.normalized, directKeys, limit)
            }
        }
        rows += loadEntryBackedAbbreviationRows(db, query.normalized, registry, installed, limit)
        return rows
    }

    private fun loadOwnedAbbreviationRows(
        db: SQLiteDatabase,
        normalizedQuery: String,
        sourceKeys: List<String>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        val placeholders = sourceKeys.joinToString(",") { "?" }
        return runCatching {
            val rows = mutableListOf<OwnedSuggestionRow>()
            db.rawQuery(
                """
                SELECT expansion, expansion_norm, weight, source
                FROM abbr_suggestions
                WHERE abbr_norm = ? AND source IN ($placeholders)
                ORDER BY weight DESC, length(expansion_norm), expansion_norm, source
                LIMIT ?
                """.trimIndent(),
                arrayOf(normalizedQuery, *sourceKeys.toTypedArray(), limit.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val display = cursor.getString(0)?.trim().orEmpty()
                    if (display.isBlank()) continue
                    rows += OwnedSuggestionRow(
                        display = display,
                        normalized = MedicalQueryNormalizer.normalize(display),
                        sourceKey = cursor.getString(3)?.trim(),
                        weight = if (cursor.isNull(2)) 0.0 else cursor.getDouble(2),
                        abbreviation = true,
                    )
                }
            }
            rows
        }.getOrElse { error ->
            Log.w(TAG, "Owned abbreviation suggestions unavailable", error)
            emptyList()
        }
    }

    private fun loadEntryBackedAbbreviationRows(
        db: SQLiteDatabase,
        normalizedQuery: String,
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        if (!hasTable(db, "entries") ||
            "expansion_norm" !in tableColumns(db, "abbr_suggestions")
        ) return emptyList()
        val sourceKeys = installedIndexKeys(installed)
        if (sourceKeys.isEmpty()) return emptyList()
        val placeholders = sourceKeys.joinToString(",") { "?" }
        val deduper = LegacySuggestionDeduper()
        return runCatching {
            SearchCandidatePager.collect(
                targetCount = limit,
                pageSize = minOf(limit, MAX_SUGGESTION_PAGE_SIZE),
                maxInspectedRows = minOf(limit * SUGGESTION_OVERFETCH, MAX_SUGGESTION_INSPECTED_ROWS),
                fetchPage = { offset, fetchLimit ->
                    val fetched = mutableListOf<LegacySuggestionEvidence>()
                    db.rawQuery(
                        """
                        SELECT e.source, e.kind, e.external_id, a.expansion, a.expansion_norm,
                               e.href, a.weight
                        FROM abbr_suggestions a
                        JOIN entries e ON e.title_norm = a.expansion_norm
                        WHERE a.abbr_norm = ? AND e.source IN ($placeholders)
                        ORDER BY a.weight DESC, length(a.expansion_norm), a.expansion_norm,
                                 e.source, e.external_id
                        LIMIT ? OFFSET ?
                        """.trimIndent(),
                        arrayOf(
                            normalizedQuery,
                            *sourceKeys.toTypedArray(),
                            fetchLimit.toString(),
                            offset.toString(),
                        ),
                    ).use { cursor -> readLegacySuggestionEvidence(cursor, fetched) }
                    fetched
                },
                transform = { evidence ->
                    evidence.toValidatedSuggestion(registry, installed, deduper, abbreviation = true)
                },
            )
        }.getOrElse { error ->
            Log.w(TAG, "Entry-backed abbreviation suggestions unavailable", error)
            emptyList()
        }
    }

    private fun loadInstalledTermRows(
        db: SQLiteDatabase,
        query: NormalizedQuery,
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        if (!hasTable(db, "suggestions")) {
            return loadLegacyEntrySuggestionRows(
                db,
                legacyPrefixVariants(query.original, query.normalized),
                registry,
                installed,
                limit,
            )
        }
        return when (suggestionSchemaMode(tableColumns(db, "suggestions"))) {
            SuggestionSchemaMode.SOURCE_OWNED -> {
                val rows = mutableListOf<OwnedSuggestionRow>()
                val represented = representedOwnedSources(db, "suggestions", installed)
                val directOwned = represented.filterTo(linkedSetOf()) {
                    !suggestionRequiresEntryEvidence(it)
                }
                rows += loadOwnedTermRows(db, query.normalized, directOwned, limit)
                val fallback = fallbackSuggestionSources(installed, represented)
                rows += loadLegacyEntrySuggestionRows(
                    db,
                    legacyPrefixVariants(query.original, query.normalized),
                    registry,
                    fallback,
                    limit,
                )
                rows
            }
            SuggestionSchemaMode.LEGACY_ENTRY_FALLBACK ->
                loadLegacyEntrySuggestionRows(
                    db,
                    legacyPrefixVariants(query.original, query.normalized),
                    registry,
                    installed,
                    limit,
                )
        }
    }

    private fun loadOwnedTermRows(
        db: SQLiteDatabase,
        normalizedPrefix: String?,
        sources: Set<SearchSource>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        val sourceKeys = installedIndexKeys(sources)
        if (sourceKeys.isEmpty()) return emptyList()
        val placeholders = sourceKeys.joinToString(",") { "?" }
        val prefixClause = if (normalizedPrefix == null) "" else "AND term_norm LIKE ? ESCAPE '\\'"
        val args = buildList {
            addAll(sourceKeys)
            if (normalizedPrefix != null) add("${escapeLikeQuery(normalizedPrefix)}%")
            add(limit.toString())
        }.toTypedArray()
        return runCatching {
            val rows = mutableListOf<OwnedSuggestionRow>()
            db.rawQuery(
                """
                SELECT term, term_norm, weight, source
                FROM suggestions
                WHERE source IN ($placeholders) $prefixClause
                ORDER BY weight DESC, length(term_norm), term_norm, source
                LIMIT ?
                """.trimIndent(),
                args,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val display = cursor.getString(0)?.trim().orEmpty()
                    if (display.isBlank()) continue
                    rows += OwnedSuggestionRow(
                        display = display,
                        normalized = MedicalQueryNormalizer.normalize(display),
                        sourceKey = cursor.getString(3)?.trim(),
                        weight = if (cursor.isNull(2)) 0.0 else cursor.getDouble(2),
                    )
                }
            }
            rows
        }.getOrElse { error ->
            Log.w(TAG, "Owned term suggestions unavailable", error)
            emptyList()
        }
    }

    /**
     * Old indexes have no suggestion ownership. Titles are therefore read from installed-source
     * entries and each multiplexed row is capability-checked before it can become a completion.
     */
    private fun loadLegacyEntrySuggestionRows(
        db: SQLiteDatabase,
        normalizedPrefixes: Set<String>,
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        limit: Int,
    ): List<OwnedSuggestionRow> {
        if (!hasTable(db, "entries")) return emptyList()
        val sourceKeys = installedIndexKeys(installed)
        if (sourceKeys.isEmpty()) return emptyList()
        val placeholders = sourceKeys.joinToString(",") { "?" }
        val prefixes = normalizedPrefixes.ifEmpty { setOf("") }.sorted()
        val prefixPredicate = prefixes.joinToString(" OR ") { "title_norm LIKE ? ESCAPE '\\'" }
        val deduper = LegacySuggestionDeduper()
        return runCatching {
            val targetCount = limit.coerceIn(1, MAX_CORRECTION_LEXICON_TERMS)
            val pageSize = minOf(targetCount, MAX_SUGGESTION_PAGE_SIZE)
            val maxInspected = minOf(
                targetCount * SUGGESTION_OVERFETCH,
                MAX_SUGGESTION_INSPECTED_ROWS,
            )
            SearchCandidatePager.collect(
                targetCount = targetCount,
                pageSize = pageSize,
                maxInspectedRows = maxInspected,
                fetchPage = { offset, fetchLimit ->
                    val fetched = mutableListOf<LegacySuggestionEvidence>()
                    db.rawQuery(
                        """
                        SELECT source, kind, external_id, title, title_norm, href, weight
                        FROM entries
                        WHERE source IN ($placeholders) AND ($prefixPredicate)
                        ORDER BY length(title_norm), weight DESC, title_norm, source, external_id
                        LIMIT ? OFFSET ?
                        """.trimIndent(),
                        arrayOf(
                            *sourceKeys.toTypedArray(),
                            *prefixes.map { "${escapeLikeQuery(it)}%" }.toTypedArray(),
                            fetchLimit.toString(),
                            offset.toString(),
                        ),
                    ).use { cursor ->
                        readLegacySuggestionEvidence(cursor, fetched)
                    }
                    fetched
                },
                transform = { evidence ->
                    evidence.toValidatedSuggestion(registry, installed, deduper, abbreviation = false)
                },
            )
        }.getOrElse { error ->
            Log.w(TAG, "Legacy installed-entry suggestions unavailable", error)
            emptyList()
        }
    }

    private fun loadInstalledCorrectionLexicon(
        db: SQLiteDatabase,
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        artifactGeneration: ArtifactGeneration,
    ): List<String> {
        if (installed.isEmpty()) return emptyList()
        val freshLoad: () -> List<String> = {
            val rows = mutableListOf<OwnedSuggestionRow>()
            if (hasTable(db, "suggestions") &&
                suggestionSchemaMode(tableColumns(db, "suggestions")) == SuggestionSchemaMode.SOURCE_OWNED
            ) {
                val represented = representedOwnedSources(db, "suggestions", installed)
                val directOwned = represented.filterTo(linkedSetOf()) {
                    !suggestionRequiresEntryEvidence(it)
                }
                rows += loadOwnedTermRows(db, null, directOwned, MAX_CORRECTION_LEXICON_TERMS)
                rows += loadLegacyEntrySuggestionRows(
                    db,
                    setOf(""),
                    registry,
                    fallbackSuggestionSources(installed, represented),
                    MAX_CORRECTION_LEXICON_TERMS,
                )
            } else {
                rows += loadLegacyEntrySuggestionRows(
                    db,
                    setOf(""),
                    registry,
                    installed,
                    MAX_CORRECTION_LEXICON_TERMS,
                )
            }
            SearchSuggestionRanking.select(rows, installed, MAX_CORRECTION_LEXICON_TERMS)
                .map(SearchSuggestion::display)
        }
        return loadForArtifactGeneration(
            generation = artifactGeneration,
            cachedLoad = {
                correctionLexiconCache.getOrLoad(
                    suggestionIndexFingerprint(db, installed, artifactGeneration.value),
                    freshLoad,
                )
            },
            freshLoad = freshLoad,
        )
    }

    private fun representedOwnedSources(
        db: SQLiteDatabase,
        table: String,
        installed: Set<SearchSource>,
    ): Set<SearchSource> = runCatching {
        db.rawQuery(
            "SELECT DISTINCT source FROM $table WHERE source IS NOT NULL AND trim(source) != '' LIMIT 64",
            null,
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val source = cursor.getString(0)?.let(SearchSourceRegistry::sourceFromIndexKey)
                    if (source != null && source in installed) add(source)
                }
            }
        }
    }.getOrElse { emptySet() }

    private fun suggestionIndexFingerprint(
        db: SQLiteDatabase,
        installed: Set<SearchSource>,
        artifactGeneration: String,
    ): SuggestionIndexFingerprint {
        val indexFile = runCatching { File(db.path) }.getOrNull()
        val dataVersion = pragmaValue(db, "data_version")
        val schemaVersion = pragmaValue(db, "schema_version")
        val meta = if (hasTable(db, "meta")) runCatching {
            db.rawQuery(
                """
                SELECT key, value FROM meta
                WHERE key IN ('built_at', 'row_count', 'sources_refreshed_at', 'books_refreshed_at')
                ORDER BY key
                """.trimIndent(),
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add("${cursor.getString(0).orEmpty().take(48)}=${cursor.getString(1).orEmpty().take(64)}")
                    }
                }.joinToString(";")
            }
        }.getOrDefault("") else ""
        val identity = listOf(
            indexFile?.absolutePath.orEmpty(),
            indexFile?.length()?.toString().orEmpty(),
            indexFile?.lastModified()?.toString().orEmpty(),
            dataVersion,
            schemaVersion,
            tableColumns(db, "suggestions").sorted().joinToString(","),
            meta,
        ).joinToString("|")
        return SuggestionIndexFingerprint(identity, installed.toSet(), artifactGeneration)
    }

    private fun pragmaValue(db: SQLiteDatabase, name: String): String = runCatching {
        db.rawQuery("PRAGMA $name", null).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else ""
        }
    }.getOrDefault("")

    private fun installedIndexKeys(installed: Set<SearchSource>): List<String> = installed.asSequence()
        .flatMap { SearchSourceRegistry.indexKeysFor(it).asSequence() }
        .sorted()
        .toList()

    private fun readLegacySuggestionEvidence(
        cursor: Cursor,
        destination: MutableList<LegacySuggestionEvidence>,
    ) {
        while (cursor.moveToNext()) {
            destination += LegacySuggestionEvidence(
                sourceKey = cursor.getString(0)?.trim().orEmpty(),
                kind = cursor.getString(1),
                externalId = cursor.getString(2).orEmpty(),
                display = cursor.getString(3)?.trim().orEmpty(),
                normalized = cursor.getString(4)?.trim().orEmpty(),
                href = cursor.getString(5),
                weight = if (cursor.isNull(6)) 0.0 else cursor.getDouble(6),
            )
        }
    }

    private fun LegacySuggestionEvidence.toValidatedSuggestion(
        registry: SearchSourceRegistry,
        installed: Set<SearchSource>,
        deduper: LegacySuggestionDeduper,
        abbreviation: Boolean,
    ): OwnedSuggestionRow? {
        val source = SearchSourceRegistry.sourceFromIndexKey(sourceKey) ?: return null
        if (source !in installed || externalId.isBlank() || display.isBlank()) return null
        if (suggestionRequiresEntryEvidence(source)) {
            val capability = registry.resultCapability(sourceKey, externalId, kind, href)
            if (!capability.available) return null
        }
        val canonical = MedicalQueryNormalizer.normalize(display)
        if (canonical.isBlank() || !deduper.accept(sourceKey, canonical)) return null
        return OwnedSuggestionRow(
            display = display,
            normalized = canonical,
            sourceKey = sourceKey,
            weight = weight,
            abbreviation = abbreviation,
            artifactAvailable = true,
        )
    }

    private data class LegacySuggestionEvidence(
        val sourceKey: String,
        val kind: String?,
        val externalId: String,
        val display: String,
        val normalized: String,
        val href: String?,
        val weight: Double,
    )

    private fun searchGlobal(context: Context, query: String, ftsQuery: String, limit: Int): List<SearchResult> {
        val results = mutableListOf<SearchResult>()
        try {
            val db = DatabaseManager.getGlobalSearchDb(context) ?: return emptyList()
            if (hasTable(db, "entries_fts") && hasTable(db, "entries")) {
                try {
                    db.rawQuery(
                        """
                        SELECT e.source, e.kind, e.external_id, e.title, e.subtitle, e.href,
                               snippet(entries_fts, 2, '<b>', '</b>', '...', 24) AS preview,
                               bm25(entries_fts, 8.0, 2.5, 1.0)
                               - (CASE e.source
                                    WHEN 'firstaid' THEN 4.3
                                    WHEN 'drugs' THEN 0.5
                                    WHEN 'utd' THEN 0.2
                                    WHEN 'amboss' THEN 0.0
                                    WHEN 'books' THEN -0.3
                                    WHEN 'qbank' THEN -0.6
                                    ELSE 0.0
                                  END)
                               -- Demote consumer "Patient education" UTD topics below clinician articles.
                               + (CASE WHEN e.source = 'utd' AND lower(e.title) LIKE 'patient education%' THEN 5.0 ELSE 0.0 END)
                               - (CASE WHEN lower(e.title) = lower(?) THEN 3.2 ELSE 0.0 END)
                               - (CASE WHEN lower(e.title) LIKE lower(?) THEN 1.8 ELSE 0.0 END)
                               - (e.weight / 1000.0) AS rank
                        FROM entries_fts
                        JOIN entries e ON e.id = entries_fts.rowid
                        WHERE entries_fts MATCH ?
                        ORDER BY rank ASC
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(query, "${escapeLikeQuery(query)}%", ftsQuery, limit.toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val source = cursor.stringOrNull("source") ?: continue
                            val routedSource = sourceFromString(source) ?: continue
                            val externalId = cursor.stringOrNull("external_id") ?: ""
                            val href = cursor.stringOrNull("href") ?: ""
                            val kind = cursor.stringOrNull("kind")
                            val subtitle = cursor.stringOrNull("subtitle") ?: kind
                            results.add(
                                SearchResult(
                                    id = refIdFromGlobal(source, externalId, href),
                                    title = cursor.stringOrNull("title") ?: "Untitled",
                                    previewText = cleanPreview(cursor.stringOrNull("preview") ?: subtitle ?: ""),
                                    source = routedSource,
                                    extra = subtitle,
                                    kind = kind,
                                    href = href
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Global FTS search unavailable, using entries fallback", e)
                }
                return if (results.isNotEmpty()) results else searchGlobalEntriesFallback(db, query, limit)
            }
            if (hasTable(db, "global_search")) {
                try {
                    db.rawQuery(
                        """
                        SELECT source, ref_id, title,
                               snippet(global_search, 3, '<b>', '</b>', '...', 24) AS preview,
                               bm25(global_search, 6.0, 1.0)
                               + CASE source
                                   WHEN 'firstaid' THEN -0.4
                                   WHEN 'book' THEN 0.3
                                   WHEN 'drugs' THEN 0.2
                                   WHEN 'qbank' THEN 0.6
                                   ELSE 0.0
                                 END AS rank
                        FROM global_search
                        WHERE global_search MATCH ?
                        ORDER BY rank
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, limit.toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val source = cursor.stringOrNull("source") ?: continue
                            val routedSource = sourceFromString(source) ?: continue
                            results.add(
                                SearchResult(
                                    id = cursor.stringOrNull("ref_id") ?: "",
                                    title = cursor.stringOrNull("title") ?: "Untitled",
                                    previewText = cleanPreview(cursor.stringOrNull("preview") ?: ""),
                                    source = routedSource,
                                    extra = source
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Legacy global FTS search unavailable", e)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Global search unavailable, using local fallbacks", e)
        }
        return results
    }

    private fun searchGlobalEntriesFallback(
        db: SQLiteDatabase,
        query: String,
        limit: Int
    ): List<SearchResult> {
        val escaped = escapeLikeQuery(query)
        val like = "%$escaped%"
        val prefix = "$escaped%"
        val results = mutableListOf<SearchResult>()
        db.rawQuery(
            """
            SELECT source, kind, external_id, title, subtitle, href, search_text, weight,
                   CASE source
                       WHEN 'firstaid' THEN 0
                       WHEN 'drugs' THEN 1
                       WHEN 'utd' THEN 2
                       WHEN 'amboss' THEN 3
                       WHEN 'books' THEN 4
                       WHEN 'diseases' THEN 5
                       WHEN 'calc' THEN 6
                       WHEN 'qbank' THEN 8
                       ELSE 7
                   END AS source_priority
            FROM entries
            WHERE title LIKE ? ESCAPE '\'
               OR subtitle LIKE ? ESCAPE '\'
               OR search_text LIKE ? ESCAPE '\'
            ORDER BY source_priority,
                     CASE
                       WHEN lower(title) = lower(?) THEN 0
                       WHEN lower(title) LIKE lower(?) ESCAPE '\' THEN 1
                       ELSE 2
                     END,
                     -weight,
                     length(title)
            LIMIT ?
            """.trimIndent(),
            arrayOf(like, like, like, query, prefix, limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val source = cursor.stringOrNull("source") ?: continue
                val routedSource = sourceFromString(source) ?: continue
                val externalId = cursor.stringOrNull("external_id") ?: ""
                val href = cursor.stringOrNull("href") ?: ""
                val kind = cursor.stringOrNull("kind")
                val subtitle = cursor.stringOrNull("subtitle") ?: kind
                val searchText = cursor.stringOrNull("search_text") ?: ""
                results.add(
                    SearchResult(
                        id = refIdFromGlobal(source, externalId, href),
                        title = cursor.stringOrNull("title") ?: "Untitled",
                        previewText = cleanPreview(subtitle?.takeIf { it.isNotBlank() } ?: searchText),
                        source = routedSource,
                        extra = subtitle,
                        kind = kind,
                        href = href
                    )
                )
            }
        }
        return results
    }

    private fun hasTable(db: SQLiteDatabase, tableName: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE name = ? LIMIT 1",
            arrayOf(tableName)
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun tableColumns(db: SQLiteDatabase, tableName: String): Set<String> {
        if (!tableName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) return emptySet()
        return runCatching {
            db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
                val nameColumn = cursor.getColumnIndex("name")
                buildSet {
                    while (cursor.moveToNext()) {
                        if (nameColumn >= 0 && !cursor.isNull(nameColumn)) {
                            add(cursor.getString(nameColumn).lowercase())
                        }
                    }
                }
            }
        }.getOrElse { emptySet() }
    }

    private fun searchAmbossFallback(
        context: Context,
        query: String,
        ftsQuery: String,
        limit: Int
    ): List<RankedResult> {
        val results = mutableListOf<RankedResult>()
        val escaped = escapeLikeQuery(query)
        try {
            val db = DatabaseManager.getAmbossDb(context) ?: return results

            db.rawQuery(
                "SELECT id, title FROM Docs WHERE title LIKE ? ESCAPE '\\' LIMIT ?",
                arrayOf("%$escaped%", limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getInt(0).toString()
                    val title = cursor.getString(1) ?: "AMBOSS article"
                    results.add(
                        RankedResult(
                            SearchResult(id, title, "AMBOSS article", SearchSource.AMBOSS),
                            titleScore(query, title, 0.5)
                        )
                    )
                }
            }

            db.rawQuery(
                "SELECT docId, name FROM TOC WHERE docId > 0 AND name LIKE ? ESCAPE '\\' LIMIT ?",
                arrayOf("%$escaped%", limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getInt(0).toString()
                    val title = cursor.getString(1) ?: "AMBOSS chapter"
                    results.add(
                        RankedResult(
                            SearchResult(id, title, "AMBOSS chapter", SearchSource.AMBOSS),
                            titleScore(query, title, 0.8)
                        )
                    )
                }
            }

            if (ftsQuery.isNotEmpty()) {
                try {
                    db.rawQuery(
                        """
                        SELECT contentId, text, content, typeText
                        FROM Search
                        WHERE Search MATCH ? AND (typeText = 'Title' OR type = 1)
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, (limit * 2).toString())
                    ).use { cursor ->
                        var order = 0
                        while (cursor.moveToNext()) {
                            val id = cursor.getInt(0).toString()
                            val title = cursor.getString(1) ?: "AMBOSS search result"
                            val preview = cursor.getString(3) ?: "AMBOSS article"
                            results.add(
                                RankedResult(
                                    SearchResult(id, title, cleanPreview(preview), SearchSource.AMBOSS),
                                    titleScore(query, title, 1.1) + (order++ * 0.02)
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "AMBOSS FTS fallback failed", e)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching AMBOSS fallback", e)
        }
        return results
    }

    private fun searchUtdFallback(context: Context, query: String, limit: Int): List<RankedResult> {
        val results = mutableListOf<RankedResult>()
        val escaped = escapeLikeQuery(query)
        try {
            // Try unidex.en.sqlite first, then utd_index.sqlite
            val db = DatabaseManager.getUtdIndexDb(context) ?: return results
            val table = if (hasTable(db, "topic")) "topic" else if (hasTable(db, "topics")) "topics" else null
            
            if (table != null) {
                db.rawQuery(
                    "SELECT topic_id, title FROM $table WHERE title LIKE ? ESCAPE '\\' ORDER BY title LIMIT ?",
                    arrayOf("%$escaped%", limit.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val title = cursor.getString(1) ?: "UpToDate topic"
                        results.add(
                            RankedResult(
                                SearchResult(
                                    id = cursor.getInt(0).toString(),
                                    title = title,
                                    previewText = "UpToDate topic",
                                    source = SearchSource.UTD
                                ),
                                titleScore(query, title, 0.6)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching UpToDate fallback", e)
        }
        return results
    }

    private fun searchDrugsFallback(
        context: Context,
        query: String,
        ftsQuery: String,
        limit: Int
    ): List<RankedResult> {
        val results = mutableListOf<RankedResult>()
        val escaped = escapeLikeQuery(query)
        try {
            val db = DatabaseManager.getDrugsDb(context) ?: return results
            if (ftsQuery.isNotEmpty()) {
                try {
                    db.rawQuery(
                        """
                        SELECT qi.drug_id, qi.generic_name, qi.brand_names, qi.drug_class, qi.dose_snippet,
                               bm25(drug_fts, 8.0, 4.0, 1.0, 1.0) AS rank
                        FROM drug_fts
                        JOIN drug_quick_info qi ON qi.drug_id = drug_fts.drug_id
                        WHERE drug_fts MATCH ?
                        ORDER BY rank
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, limit.toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val title = cursor.stringOrNull("generic_name") ?: "Drug"
                            val brandNames = cursor.stringOrNull("brand_names") ?: ""
                            val drugClass = cursor.stringOrNull("drug_class") ?: ""
                            val doseSnippet = cursor.stringOrNull("dose_snippet") ?: ""
                            results.add(
                                RankedResult(
                                    SearchResult(
                                        id = cursor.stringOrNull("drug_id") ?: "",
                                        title = title,
                                        previewText = doseSnippet.ifBlank { "Brand: $brandNames" },
                                        source = SearchSource.DRUGS,
                                        extra = drugClass
                                    ),
                                    (cursor.doubleOrNull("rank") ?: 1.2) + titleScore(query, title, 0.0)
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Drug FTS fallback failed", e)
                }
            }

            db.rawQuery(
                """
                SELECT drug_id, generic_name, brand_names, drug_class, dose_snippet
                FROM drug_quick_info
                WHERE generic_name LIKE ? ESCAPE '\'
                   OR brand_names LIKE ? ESCAPE '\'
                   OR drug_class LIKE ? ESCAPE '\'
                LIMIT ?
                """.trimIndent(),
                arrayOf("%$escaped%", "%$escaped%", "%$escaped%", limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val title = cursor.getString(1) ?: "Drug"
                    val brandNames = cursor.getString(2) ?: ""
                    val drugClass = cursor.getString(3) ?: ""
                    val doseSnippet = cursor.getString(4) ?: ""
                    results.add(
                        RankedResult(
                            SearchResult(
                                id = cursor.getInt(0).toString(),
                                title = title,
                                previewText = doseSnippet.ifBlank { "Brand: $brandNames" },
                                source = SearchSource.DRUGS,
                                extra = drugClass
                            ),
                            titleScore(query, title, 0.7)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching Drugs fallback", e)
        }
        return results
    }

    private fun searchQbankFallback(
        context: Context,
        query: String,
        ftsQuery: String,
        limit: Int
    ): List<RankedResult> {
        val results = mutableListOf<RankedResult>()
        try {
            val db = DatabaseManager.getQbankDb(context) ?: return results
            val ids = linkedMapOf<Int, Pair<String, Double>>()
            if (ftsQuery.isNotEmpty()) {
                try {
                    db.rawQuery(
                        "SELECT contentId, content FROM Search WHERE Search MATCH ? LIMIT ?",
                        arrayOf(ftsQuery, (limit * 2).toString())
                    ).use { cursor ->
                        var order = 0
                        while (cursor.moveToNext()) {
                            val id = cursor.getInt(0)
                            if (id > 0 && !ids.containsKey(id)) {
                                ids[id] = cleanPreview(cursor.getString(1) ?: "") to (1.4 + (order++ * 0.03))
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "QBank FTS fallback failed", e)
                }
            }

            if (ids.isEmpty()) {
                val escaped = escapeLikeQuery(query)
                db.rawQuery(
                    """
                    SELECT id, title
                    FROM Questions
                    WHERE title LIKE ? ESCAPE '\'
                       OR question LIKE ? ESCAPE '\'
                       OR question_html LIKE ? ESCAPE '\'
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf("%$escaped%", "%$escaped%", "%$escaped%", limit.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        ids[cursor.getInt(0)] = "UWorld question" to titleScore(query, cursor.getString(1) ?: "", 1.6)
                    }
                }
            }

            if (ids.isNotEmpty()) {
                val limitedIds = ids.keys.take(limit)
                val placeholders = limitedIds.joinToString(",") { "?" }
                db.rawQuery(
                    """
                    SELECT q.id, q.title, subj.name AS subject_name, sys.name AS system_name
                    FROM Questions q
                    LEFT JOIN Subjects subj ON subj.id = q.subId
                    LEFT JOIN Systems sys ON sys.id = q.sysId
                    WHERE q.id IN ($placeholders)
                    """.trimIndent(),
                    limitedIds.map { it.toString() }.toTypedArray()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(0)
                        val title = cursor.getString(1) ?: "Question $id"
                        val subject = cursor.getString(2) ?: ""
                        val system = cursor.getString(3) ?: ""
                        val (preview, score) = ids[id] ?: ("UWorld question" to 1.8)
                        results.add(
                            RankedResult(
                                SearchResult(
                                    id = id.toString(),
                                    title = title.ifBlank { "Question $id" },
                                    previewText = preview,
                                    source = SearchSource.QBANK,
                                    extra = listOf(subject, system).filter { it.isNotBlank() }.joinToString(" / ")
                                ),
                                score
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching QBank fallback", e)
        }
        return results
    }

    private fun searchBooksFallback(context: Context, query: String): List<RankedResult> {
        val booksDir = DatabaseManager.getLibraryBooksDir(context)
        if (!booksDir.exists()) return emptyList()
        val normalized = query.lowercase()
        return booksDir
            .walkTopDown()
            .maxDepth(2)
            .filter { it.isFile && it.extension.lowercase() == "pdf" }
            .mapNotNull { file ->
                val title = file.nameWithoutExtension.replace('_', ' ')
                if (title.lowercase().contains(normalized)) {
                    RankedResult(
                        SearchResult(
                            id = file.absolutePath,
                            title = title,
                            previewText = "PDF book",
                            source = SearchSource.BOOKS,
                            extra = File(file.parent ?: "").name
                        ),
                        titleScore(query, title, 1.0)
                    )
                } else {
                    null
                }
            }
            .take(20)
            .toList()
    }

    fun getGlossaryCandidates(term: String): List<String> {
        val clean = term.trim().trim { it.isWhitespace() || it in ".,;:!?()[]{}'\"“”*\\/" }
        if (clean.isEmpty()) return emptyList()
        val candidates = mutableListOf<String>()
        candidates.add(clean)
        
        val lower = clean.lowercase()
        if (lower.endsWith("ies")) {
            candidates.add(clean.dropLast(3) + "y")
        }
        if (lower.endsWith("es")) {
            candidates.add(clean.dropLast(2))
        }
        if (lower.endsWith("s")) {
            candidates.add(clean.dropLast(1))
        }
        
        return candidates.distinct()
    }

    fun getGlossaryDefinition(context: Context, term: String): GlossaryTerm? {
        val candidates = getGlossaryCandidates(term)
        if (candidates.isEmpty()) return null
        
        try {
            val db = DatabaseManager.getGlossaryDb(context) ?: return null
            for (cand in candidates) {
                db.rawQuery(
                    """
                    SELECT term, expansion, definition, source, source_id
                    FROM glossary
                    WHERE lower(term) = lower(?)
                    ORDER BY source_rank ASC, CASE lower(source) WHEN 'seslhdpr' THEN 0 ELSE 1 END
                    LIMIT 1
                    """.trimIndent(),
                    arrayOf(cand)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val termCol = cursor.getColumnIndex("term")
                        val expansionCol = cursor.getColumnIndex("expansion")
                        val definitionCol = cursor.getColumnIndex("definition")
                        val sourceCol = cursor.getColumnIndex("source")
                        val sourceIdCol = cursor.getColumnIndex("source_id")
                        return GlossaryTerm(
                            term = cursor.getString(termCol) ?: "",
                            expansion = cursor.getString(expansionCol),
                            definition = cursor.getString(definitionCol),
                            source = cursor.getString(sourceCol),
                            sourceId = cursor.getString(sourceIdCol)
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting glossary term", e)
        }
        return null
    }

    fun getConceptLinks(context: Context, sourceId: String, source: String): List<ConceptLink> {
        val links = mutableListOf<ConceptLink>()
        try {
            val db = DatabaseManager.getConceptLinksDb(context) ?: return links
            db.rawQuery(
                """
                SELECT source_a, id_a, title_a, source_b, id_b, title_b, similarity
                FROM concept_links
                WHERE (source_a = ? AND id_a = ?) OR (source_b = ? AND id_b = ?)
                ORDER BY similarity DESC
                LIMIT 15
                """.trimIndent(),
                arrayOf(source, sourceId, source, sourceId)
            ).use { cursor ->
                val sourceACol = cursor.getColumnIndex("source_a")
                val idACol = cursor.getColumnIndex("id_a")
                val titleACol = cursor.getColumnIndex("title_a")
                val sourceBCol = cursor.getColumnIndex("source_b")
                val idBCol = cursor.getColumnIndex("id_b")
                val titleBCol = cursor.getColumnIndex("title_b")
                val similarityCol = cursor.getColumnIndex("similarity")
                while (cursor.moveToNext()) {
                    links.add(
                        ConceptLink(
                            sourceA = cursor.getString(sourceACol) ?: "",
                            idA = cursor.getString(idACol) ?: "",
                            titleA = cursor.getString(titleACol) ?: "",
                            sourceB = cursor.getString(sourceBCol) ?: "",
                            idB = cursor.getString(idBCol) ?: "",
                            titleB = cursor.getString(titleBCol) ?: "",
                            similarity = cursor.getDouble(similarityCol)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying concept links", e)
        }
        return links
    }

    fun getReferenceLookupLinks(context: Context, term: String): List<ConceptLink> {
        val links = mutableListOf<ConceptLink>()
        val candidates = getGlossaryCandidates(term)
        if (candidates.isEmpty()) return links
        try {
            val db = DatabaseManager.getReferenceLookupDb(context) ?: return links
            for (candidate in candidates) {
                db.rawQuery(
                    """
                    SELECT term, title, primary_source, primary_id, primary_def
                    FROM lookup
                    WHERE lower(term_key) = lower(?)
                       OR lower(term) = lower(?)
                    LIMIT 12
                    """.trimIndent(),
                    arrayOf(candidate.lowercase(), candidate)
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val title = cursor.getString(1).orEmpty()
                        val source = cursor.getString(2).orEmpty()
                        val id = cursor.getString(3).orEmpty()
                        if (title.isBlank() || source.isBlank() || id.isBlank()) continue
                        links += ConceptLink(
                            sourceA = "reference",
                            idA = term,
                            titleA = term,
                            sourceB = source,
                            idB = id,
                            titleB = title,
                            similarity = 1.0
                        )
                    }
                }
                if (links.isNotEmpty()) break
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying reference lookup", e)
        }
        return links.distinctBy { "${it.sourceB}:${it.idB}" }
    }
}
