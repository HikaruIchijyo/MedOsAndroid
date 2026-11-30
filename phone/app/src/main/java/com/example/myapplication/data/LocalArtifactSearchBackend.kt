package com.example.myapplication.data

/** A source-owned local row whose reader artifact was checked by its gateway. */
internal data class LocalArtifactRow(
    val source: SearchSource,
    val id: String,
    val title: String,
    val preview: String = "",
    val body: String = "",
    val metadata: String = "",
    val kind: String? = null,
    val href: String? = null,
    val curatedWeight: Double = 0.0,
    val authoritativeSourceOrder: Int? = null,
    val artifactAvailable: Boolean = true,
)

/** Injectable source-reader boundary used by deterministic JVM tests and Android SQLite readers. */
internal fun interface LocalArtifactGateway {
    fun query(request: BackendSearchRequest): List<LocalArtifactRow>
}

/**
 * Converts bounded, installed source rows into the same evidence model used by the generated
 * global index. Central ranking therefore decides order regardless of which layer supplied a hit.
 */
internal class LocalArtifactSearchBackend(
    private val gateway: LocalArtifactGateway,
) : SearchBackend {
    override fun query(request: BackendSearchRequest): List<SearchCandidate> {
        val limit = request.candidateLimit.coerceIn(1, MAX_LOCAL_CANDIDATES)
        val boundedRequest = request.copy(candidateLimit = limit)
        return gateway.query(boundedRequest).asSequence()
            .filter { row -> row.source == request.source }
            .filter(LocalArtifactRow::artifactAvailable)
            .filter(::hasRoutableIdentity)
            .filter { row -> LocalArtifactMatcher.matches(row, request) }
            .take(limit)
            .map { row ->
                SearchCandidate(
                    result = SearchResult(
                        id = row.id.trim(),
                        title = row.title.trim(),
                        previewText = row.preview.ifBlank { row.metadata }.trim(),
                        source = row.source,
                        extra = row.metadata.trim().ifBlank { null },
                        kind = row.kind,
                        href = row.href,
                    ),
                    body = row.body,
                    metadata = row.metadata,
                    curatedWeight = row.curatedWeight,
                    authoritativeSourceOrder = row.authoritativeSourceOrder,
                )
            }
            .toList()
    }

    private fun hasRoutableIdentity(row: LocalArtifactRow): Boolean {
        val id = row.id.trim()
        if (id.isBlank() || row.title.isBlank() || '\u0000' in id) return false
        return when (row.source) {
            SearchSource.QBANK -> {
                val bank = id.substringBefore(':')
                val localId = id.substringAfter(':', "")
                ':' in id && bank.matches(ROUTE_SEGMENT) && localId.isNotBlank()
            }
            SearchSource.DISEASES -> id.startsWith("disease:") && id.removePrefix("disease:").isNotBlank()
            SearchSource.CALC -> {
                val normalized = CalculatorCatalogIds.normalize(id)
                normalized.startsWith("lexi_") || normalized.startsWith("mdcalc_") ||
                    CalculatorRegistry.calculatorForId(normalized) != null
            }
            else -> true
        }
    }

    private companion object {
        const val MAX_LOCAL_CANDIDATES = 96
        val ROUTE_SEGMENT = Regex("[a-z0-9][a-z0-9_-]{0,63}")
    }
}

internal object LocalArtifactMatcher {
    fun matches(row: LocalArtifactRow, request: BackendSearchRequest): Boolean {
        if (request.tokens.isEmpty()) return false
        val evidence = SearchRanking.normalize(
            listOf(row.title, row.preview, row.body, row.metadata).joinToString(" "),
        ).split(' ').filterTo(linkedSetOf(), String::isNotBlank)
        fun tokenMatches(token: String): Boolean = evidence.any { word -> word.startsWith(token) }
        return if (request.requireAllTokens) request.tokens.all(::tokenMatches)
        else request.tokens.any(::tokenMatches)
    }
}
