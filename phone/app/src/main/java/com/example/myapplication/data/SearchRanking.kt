package com.example.myapplication.data

import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One bounded retrieval request issued to an installed source. */
internal data class BackendSearchRequest(
    val source: SearchSource,
    val tokens: List<String>,
    val matchExpression: String,
    val candidateLimit: Int,
    val requireAllTokens: Boolean,
)

/** Injectable disk boundary; Android SQLite and deterministic unit fixtures implement this. */
internal fun interface SearchBackend {
    fun query(request: BackendSearchRequest): List<SearchCandidate>
}

/**
 * Uses the generated cross-source index when it has a usable row, otherwise asks the installed
 * source itself. A healthy empty layer is still useful evidence: diagnostics are emitted only
 * when both retrieval layers fail for the same source request.
 */
internal class LayeredSearchBackend(
    private val primary: SearchBackend,
    private val local: SearchBackend,
) : SearchBackend {
    override fun query(request: BackendSearchRequest): List<SearchCandidate> {
        val primaryRead = runCatching { primary.query(request) }
        primaryRead.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }

        val localRead = runCatching { local.query(request) }
        localRead.getOrNull()?.let { return it }

        // A primary query that executed successfully (including a genuine no-hit result) means
        // this source did not wholly fail, even if its optional local fallback is malformed.
        primaryRead.getOrNull()?.let { return it }
        error("Primary and local search are unavailable for ${request.source.displayName()}.")
    }
}

/** Drops generated-index rows whose concrete reader target no longer exists. */
internal fun interface SearchCandidateArtifactValidator {
    fun isAvailable(candidate: SearchCandidate): Boolean
}

internal class ArtifactValidatingSearchBackend(
    private val delegate: SearchBackend,
    private val validator: SearchCandidateArtifactValidator,
) : SearchBackend {
    override fun query(request: BackendSearchRequest): List<SearchCandidate> =
        delegate.query(request).asSequence()
            .filter(validator::isAvailable)
            .take(request.candidateLimit.coerceAtLeast(1))
            .toList()
}

/** Raw evidence needed to rank a routed result without retaining a database cursor. */
internal data class SearchCandidate(
    val result: SearchResult,
    val body: String = "",
    val metadata: String = "",
    val bm25: Double = 0.0,
    val curatedWeight: Double = 0.0,
    val variantPenalty: Double = 0.0,
    /** Retrieval text used for a trusted abbreviation expansion; the typed query stays unchanged. */
    val matchedQuery: String? = null,
    /** Optional repository-owned order within this source; global source slots stay unchanged. */
    val authoritativeSourceOrder: Int? = null,
)

internal data class RankedSearchCandidate(
    val candidate: SearchCandidate,
    val score: Double,
)

/**
 * Collects accepted rows across bounded database pages. Filtering happens after retrieval, so a
 * page filled with stale index rows cannot hide the next installed result, while the inspected-row
 * ceiling keeps work predictable on a phone.
 */
internal object SearchCandidatePager {
    fun <Raw, Accepted> collect(
        targetCount: Int,
        pageSize: Int,
        maxInspectedRows: Int,
        fetchPage: (offset: Int, limit: Int) -> List<Raw>,
        transform: (Raw) -> Accepted?,
    ): List<Accepted> {
        if (targetCount <= 0 || pageSize <= 0 || maxInspectedRows <= 0) return emptyList()
        val accepted = ArrayList<Accepted>(targetCount)
        var inspected = 0
        var offset = 0
        while (accepted.size < targetCount && inspected < maxInspectedRows) {
            val fetchLimit = minOf(pageSize, maxInspectedRows - inspected)
            val page = fetchPage(offset, fetchLimit).take(fetchLimit)
            if (page.isEmpty()) break
            page.forEach { row ->
                if (accepted.size < targetCount) transform(row)?.let(accepted::add)
            }
            inspected += page.size
            offset += page.size
            if (page.size < fetchLimit) break
        }
        return accepted
    }
}

/** Pure deterministic global ranking with bounded source and content-kind relevance priors. */
internal object SearchRanking {
    fun rank(query: String, candidates: List<SearchCandidate>): List<RankedSearchCandidate> {
        val tokens = tokens(query)
        val normalizedQuery = tokens.joinToString(" ")
        if (normalizedQuery.isBlank() || tokens.isEmpty()) return emptyList()

        val scored = candidates
            .groupBy(::dedupeKey)
            .mapNotNull { (_, duplicates) ->
                duplicates.maxWithOrNull(
                    compareBy<SearchCandidate> { score(normalizedQuery, tokens, it) }
                        .thenBy { it.result.title },
                )
            }
            .map { RankedSearchCandidate(it, score(normalizedQuery, tokens, it)) }
        return applyAuthoritativeSourceOrder(scored)
            .sortedWith(
                compareByDescending<RankedSearchCandidate> { it.score }
                    .thenByDescending { sourcePriority(it.candidate.result.source) }
                    .thenBy { it.candidate.authoritativeSourceOrder ?: Int.MAX_VALUE }
                    .thenBy { normalize(it.candidate.result.title) }
                    .thenBy { it.candidate.result.source.ordinal }
                    .thenBy { it.candidate.result.id },
            )
    }

    private fun applyAuthoritativeSourceOrder(
        ranked: List<RankedSearchCandidate>,
    ): List<RankedSearchCandidate> = ranked.groupBy { it.candidate.result.source }.values.flatMap { sourceRows ->
        val authoritative = sourceRows.filter { it.candidate.authoritativeSourceOrder != null }
        if (authoritative.size < 2) return@flatMap sourceRows
        val sourceScores = authoritative.map(RankedSearchCandidate::score).sortedDescending()
        val reassigned = authoritative.sortedWith(
            compareBy<RankedSearchCandidate> { it.candidate.authoritativeSourceOrder }
                .thenBy { it.candidate.result.id },
        ).mapIndexed { index, row -> row.candidate to sourceScores[index] }.toMap()
        sourceRows.map { row ->
            reassigned[row.candidate]?.let { score -> row.copy(score = score) } ?: row
        }
    }

    fun normalize(value: String): String = MedicalQueryNormalizer.normalize(value)

    fun tokens(query: String): List<String> = MedicalQueryNormalizer().normalized(query).tokens

    fun ftsExpression(
        tokens: List<String>,
        requireAllTokens: Boolean,
        useImplicitAnd: Boolean = false,
    ): String {
        // Basic FTS3/4 builds treat explicit AND as a search term. Whitespace
        // conjunction works in both basic and enhanced FTS4 query grammars.
        val operator = when {
            !requireAllTokens -> " OR "
            useImplicitAnd -> " "
            else -> " AND "
        }
        return tokens.asSequence()
            .take(MAX_EFFECTIVE_TOKENS)
            .map { takeCodePoints(it, MAX_TOKEN_CHARS) }
            .filter { it.isNotBlank() }
            .joinToString(operator) { token ->
                val escaped = token.replace("\"", "\"\"")
                if (escaped.all(Char::isLetterOrDigit)) "$escaped*" else "\"$escaped\"*"
            }
    }

    private fun score(
        normalizedQuery: String,
        queryTokens: List<String>,
        candidate: SearchCandidate,
    ): Double {
        val matched = candidate.matchedQuery?.let { MedicalQueryNormalizer().normalized(it) }
        val effectiveQuery = matched?.normalized?.takeIf(String::isNotBlank) ?: normalizedQuery
        val effectiveTokens = matched?.tokens?.takeIf(List<String>::isNotEmpty) ?: queryTokens
        val title = normalize(candidate.result.title)
        val body = normalize(candidate.body)
        val metadata = normalize(candidate.metadata)
        val titleTokens = title.splitToTokenSet()
        val bodyTokens = body.splitToTokenSet()
        val metadataTokens = metadata.splitToTokenSet()

        var score = when {
            title == effectiveQuery -> 1_000.0
            title.startsWith("$effectiveQuery ") -> 720.0
            effectiveQuery in title -> 560.0
            else -> 0.0
        }
        val titleCoverage = effectiveTokens.coverageIn(titleTokens)
        val bodyCoverage = effectiveTokens.coverageIn(bodyTokens)
        val metadataCoverage = effectiveTokens.coverageIn(metadataTokens)
        score += titleCoverage * 260.0
        if (titleCoverage == 1.0) score += 120.0
        score += bodyCoverage * 90.0
        score += metadataCoverage * 120.0
        score += (-candidate.bm25).coerceIn(-25.0, 25.0) * 2.0
        score += candidate.curatedWeight.coerceIn(-1_000.0, 1_000.0) / 100.0
        score -= candidate.variantPenalty.coerceAtLeast(0.0)

        val kind = candidate.result.kind.orEmpty().lowercase(Locale.ROOT)
        score += sourceRelevancePrior(candidate.result.source)
        score += contentKindPrior(kind)
        val calculatorIntent = queryTokens.any { it in CALCULATOR_INTENT }
        val medicationIntent = queryTokens.any { it in MEDICATION_INTENT }
        val questionIntent = queryTokens.any { it in QUESTION_INTENT }
        if (calculatorIntent && (candidate.result.source == SearchSource.CALC || "calc" in kind)) {
            score += EXPLICIT_INTENT_SOURCE_BOOST
        }
        if (medicationIntent && candidate.result.source == SearchSource.DRUGS) {
            score += EXPLICIT_INTENT_SOURCE_BOOST
        }
        if (questionIntent && candidate.result.source == SearchSource.QBANK) {
            score += EXPLICIT_INTENT_SOURCE_BOOST
        }
        if (!questionIntent && kind == "question") score -= RAW_QUESTION_WITHOUT_INTENT_PENALTY
        return score
    }

    private fun dedupeKey(candidate: SearchCandidate): String = buildString {
        append(candidate.result.source.name)
        append('\u0000')
        append(candidate.result.kind.orEmpty().lowercase(Locale.ROOT))
        append('\u0000')
        append(candidate.result.id)
    }

    private fun String.splitToTokenSet(): Set<String> = split(' ').filterTo(linkedSetOf()) { it.isNotBlank() }

    private fun List<String>.coverageIn(haystack: Set<String>): Double =
        if (isEmpty()) 0.0 else count { it in haystack }.toDouble() / size

    private fun sourcePriority(source: SearchSource): Int = when (source) {
        SearchSource.FIRSTAID -> 7
        SearchSource.AMBOSS, SearchSource.UTD, SearchSource.UWORLD_LIB, SearchSource.DISEASES -> 6
        SearchSource.DRUGS -> 5
        SearchSource.CALC -> 4
        SearchSource.QBANK -> 3
        SearchSource.BOOKS -> 2
    }

    private fun sourceRelevancePrior(source: SearchSource): Double = when (source) {
        SearchSource.FIRSTAID -> 14.0
        SearchSource.AMBOSS, SearchSource.UTD, SearchSource.UWORLD_LIB, SearchSource.DISEASES -> 12.0
        SearchSource.DRUGS -> 9.0
        SearchSource.CALC -> 7.0
        SearchSource.QBANK -> 3.0
        SearchSource.BOOKS -> 2.0
    }

    private fun contentKindPrior(kind: String): Double = when (kind) {
        "article", "topic", "chapter", "monograph", "disease" -> 10.0
        "calculator", "table", "uworld_table", "clinic_image" -> 5.0
        "question" -> -8.0
        else -> 0.0
    }

    private val CALCULATOR_INTENT = setOf("calculate", "calculator", "score", "scoring", "index", "criteria", "tool")
    private val MEDICATION_INTENT = setOf("dose", "dosing", "drug", "medication", "tablet", "infusion", "mg")
    private val QUESTION_INTENT = setOf("question", "questions", "practice", "qbank", "quiz")
    private const val MAX_TOKEN_CHARS = MedicalQueryNormalizer.MAX_TOKEN_CHARS
    private const val MAX_EFFECTIVE_TOKENS = MedicalQueryNormalizer.MAX_EFFECTIVE_TOKENS
    private const val RAW_QUESTION_WITHOUT_INTENT_PENALTY = 320.0
    private const val EXPLICIT_INTENT_SOURCE_BOOST = 1_300.0
}

internal fun interface SearchAvailabilityProvider {
    fun availableSources(): Set<SearchSource>
}

internal data class SearchSourceRunOutcome(
    val source: SearchSource,
    val candidates: List<SearchCandidate>,
    val failure: Throwable? = null,
)

internal fun interface SearchSourceRunner {
    fun run(
        sources: List<SearchSource>,
        operation: (SearchSource) -> List<SearchCandidate>,
    ): List<SearchSourceRunOutcome>
}

internal object SequentialSearchSourceRunner : SearchSourceRunner {
    override fun run(
        sources: List<SearchSource>,
        operation: (SearchSource) -> List<SearchCandidate>,
    ): List<SearchSourceRunOutcome> = sources.map { source -> runSource(source, operation) }
}

/** Bounded disk-query overlap; results are collected in source order for deterministic ranking. */
internal class BoundedConcurrentSearchSourceRunner(
    private val maxConcurrency: Int = 4,
) : SearchSourceRunner {
    override fun run(
        sources: List<SearchSource>,
        operation: (SearchSource) -> List<SearchCandidate>,
    ): List<SearchSourceRunOutcome> {
        if (sources.size < 2 || maxConcurrency < 2) return SequentialSearchSourceRunner.run(sources, operation)
        val executor = Executors.newFixedThreadPool(minOf(maxConcurrency, sources.size)) { runnable ->
            Thread(runnable, "medos-search-source").apply { isDaemon = true }
        }
        return try {
            val tasks = sources.map { source -> Callable { runSource(source, operation) } }
            executor.invokeAll(tasks).map { future -> future.get() }
        } finally {
            executor.shutdownNow()
            runCatching { executor.awaitTermination(250, TimeUnit.MILLISECONDS) }
        }
    }
}

private fun runSource(
    source: SearchSource,
    operation: (SearchSource) -> List<SearchCandidate>,
): SearchSourceRunOutcome = try {
    SearchSourceRunOutcome(source, operation(source))
} catch (error: Throwable) {
    SearchSourceRunOutcome(source, emptyList(), error)
}

internal data class SearchExecutionLimits(
    val allPerSource: Int = 6,
    val maxCandidatesPerSource: Int = 72,
    val maxFallbackCandidatesPerSource: Int = 18,
)

/** Coordinates installed-source retrieval, partial failure isolation, ranking, and diversity. */
internal class SearchCoordinator(
    private val backend: SearchBackend,
    private val availability: SearchAvailabilityProvider,
    private val limits: SearchExecutionLimits = SearchExecutionLimits(),
    private val sourceRunner: SearchSourceRunner = SequentialSearchSourceRunner,
) {
    fun search(
        request: SearchRequest,
        variants: List<QueryVariant> = emptyList(),
    ): SearchResponse {
        val requestedLimit = request.limit.coerceIn(0, MAX_RESULT_LIMIT)
        val tokens = SearchRanking.tokens(request.query)
        if (requestedLimit == 0 || tokens.isEmpty() || request.sources.isEmpty()) {
            return SearchResponse(emptyList(), emptyList(), emptyMap())
        }

        val available = availability.availableSources()
        val selectedSources = request.sources.intersect(available).sortedBy { it.ordinal }
        val unavailable = request.sources - available
        val failures = linkedMapOf<SearchSource, String>()
        val primary = retrieveBySource(
            sources = selectedSources,
            tokens = tokens,
            requireAllTokens = true,
            candidateLimit = limits.maxCandidatesPerSource.coerceAtLeast(1),
            failures = failures,
        )
        val retrySources = if (tokens.size > 1) {
            selectedSources.filter { source ->
                source !in failures && primary[source].orEmpty().isEmpty()
            }
        } else {
            emptyList()
        }
        val relaxed = retrieveBySource(
            sources = retrySources,
            tokens = tokens,
            requireAllTokens = false,
            candidateLimit = limits.maxFallbackCandidatesPerSource.coerceAtLeast(1),
            failures = failures,
        ).mapValues { (_, rows) ->
            rows.map { it.copy(variantPenalty = it.variantPenalty + FALLBACK_PENALTY) }
        }
        val variantCandidates = variants.asSequence()
            .filter { it.kind == QueryVariantKind.ABBREVIATION }
            .take(MAX_QUERY_VARIANTS)
            .flatMap { variant ->
                val variantTokens = SearchRanking.tokens(variant.text)
                if (variantTokens.isEmpty()) return@flatMap emptySequence()
                val sources = selectedSources.filter { source ->
                    source !in failures && primary[source].orEmpty().isEmpty()
                }
                val ignoredFailures = linkedMapOf<SearchSource, String>()
                retrieveBySource(
                    sources = sources,
                    tokens = variantTokens,
                    requireAllTokens = true,
                    candidateLimit = limits.maxFallbackCandidatesPerSource.coerceAtLeast(1),
                    failures = ignoredFailures,
                ).values.asSequence().flatten().map { candidate ->
                    candidate.copy(
                        variantPenalty = candidate.variantPenalty + variant.penalty,
                        matchedQuery = variant.text,
                    )
                }
            }
            .toList()
        val candidates = selectedSources.flatMap { source ->
            primary[source].orEmpty() + relaxed[source].orEmpty()
        } + variantCandidates

        val ranked = SearchRanking.rank(request.query, candidates)
        val totals = ranked.groupingBy { it.candidate.result.source }.eachCount()
        val flat = when (request.mode) {
            SearchMode.SOURCE -> ranked.take(requestedLimit)
            SearchMode.ALL -> diversify(ranked, requestedLimit)
        }.map { it.candidate.result }
        val resultOrder = flat.mapIndexed { index, result -> result.source to index }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, positions) -> positions.minOrNull() ?: Int.MAX_VALUE }
        val groups = flat.groupBy { it.source }
            .entries
            .sortedBy { resultOrder[it.key] ?: Int.MAX_VALUE }
            .map { SearchGroup(it.key, it.value) }

        return SearchResponse(
            flat = flat,
            groups = groups,
            totals = totals,
            diagnostics = SearchDiagnostics(unavailableSources = unavailable, failedSources = failures),
        )
    }

    private fun retrieveBySource(
        sources: List<SearchSource>,
        tokens: List<String>,
        requireAllTokens: Boolean,
        candidateLimit: Int,
        failures: MutableMap<SearchSource, String>,
    ): Map<SearchSource, List<SearchCandidate>> {
        val expression = SearchRanking.ftsExpression(tokens, requireAllTokens)
        val outcomes = sourceRunner.run(sources) { source ->
            backend.query(
                BackendSearchRequest(
                    source = source,
                    tokens = tokens,
                    matchExpression = expression,
                    candidateLimit = candidateLimit,
                    requireAllTokens = requireAllTokens,
                ),
            ).take(candidateLimit)
        }
        return buildMap {
            outcomes.forEach { outcome ->
                outcome.failure?.let { error ->
                    failures[outcome.source] = error.message?.take(160) ?: error::class.java.simpleName
                }
                put(outcome.source, outcome.candidates)
            }
        }
    }

    private fun diversify(
        ranked: List<RankedSearchCandidate>,
        limit: Int,
    ): List<RankedSearchCandidate> {
        val counts = mutableMapOf<SearchSource, Int>()
        return ranked.filter { rankedCandidate ->
            val source = rankedCandidate.candidate.result.source
            val count = counts[source] ?: 0
            if (count >= limits.allPerSource.coerceAtLeast(1)) false
            else {
                counts[source] = count + 1
                true
            }
        }.take(limit)
    }

    private companion object {
        const val MAX_RESULT_LIMIT = 200
        const val FALLBACK_PENALTY = 180.0
        const val MAX_QUERY_VARIANTS = 2
    }
}
