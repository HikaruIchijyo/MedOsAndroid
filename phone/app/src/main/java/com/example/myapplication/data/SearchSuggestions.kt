package com.example.myapplication.data

import java.util.Locale

internal data class OwnedSuggestionRow(
    val display: String,
    val normalized: String,
    val sourceKey: String?,
    val weight: Double,
    val abbreviation: Boolean = false,
    val artifactAvailable: Boolean = true,
)

internal enum class SuggestionSchemaMode { SOURCE_OWNED, LEGACY_ENTRY_FALLBACK }

internal fun boundedSuggestionLimit(requested: Int): Int? =
    requested.takeIf { it > 0 }?.coerceAtMost(20)

internal fun suggestionRequiresEntryEvidence(source: SearchSource): Boolean = source in setOf(
    SearchSource.BOOKS,
    SearchSource.QBANK,
    SearchSource.CALC,
    SearchSource.DISEASES,
)

internal fun fallbackSuggestionSources(
    installed: Set<SearchSource>,
    representedByOwnedRows: Set<SearchSource>,
): Set<SearchSource> = installed.filterTo(linkedSetOf()) { source ->
    suggestionRequiresEntryEvidence(source) || source !in representedByOwnedRows
}

internal fun suggestionSchemaMode(columns: Set<String>): SuggestionSchemaMode =
    if (columns.any { it.equals("source", ignoreCase = true) }) SuggestionSchemaMode.SOURCE_OWNED
    else SuggestionSchemaMode.LEGACY_ENTRY_FALLBACK

internal data class SuggestionIndexFingerprint(
    val indexIdentity: String,
    val installedSources: Set<SearchSource>,
    val artifactGeneration: String = "",
)

internal data class ArtifactGeneration(
    val value: String,
    val cacheable: Boolean,
)

internal fun <T> loadForArtifactGeneration(
    generation: ArtifactGeneration,
    cachedLoad: () -> T,
    freshLoad: () -> T,
): T = if (generation.cacheable) cachedLoad() else freshLoad()

internal class CorrectionLexiconCache {
    private var fingerprint: SuggestionIndexFingerprint? = null
    private var terms: List<String> = emptyList()

    @Synchronized
    fun getOrLoad(
        current: SuggestionIndexFingerprint,
        loader: () -> List<String>,
    ): List<String> {
        if (fingerprint == current) return terms
        return loader().toList().also { loaded ->
            fingerprint = current.copy(installedSources = current.installedSources.toSet())
            terms = loaded
        }
    }

    @Synchronized
    fun clear() {
        fingerprint = null
        terms = emptyList()
    }
}

internal fun legacyPrefixVariants(raw: String, canonical: String): Set<String> {
    val legacy = raw.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
    return linkedSetOf(canonical, legacy).filterTo(linkedSetOf(), String::isNotBlank)
}

internal class LegacySuggestionDeduper {
    private val accepted = mutableSetOf<Pair<String, String>>()

    fun accept(sourceKey: String, normalized: String): Boolean = accepted.add(
        sourceKey.trim().lowercase(Locale.ROOT) to MedicalQueryNormalizer.normalize(normalized),
    )
}

/** Pure installed-source filtering, deterministic ordering, and normalized de-duplication. */
internal object SearchSuggestionRanking {
    fun select(
        rows: List<OwnedSuggestionRow>,
        installed: Set<SearchSource>,
        limit: Int,
    ): List<SearchSuggestion> {
        if (limit <= 0 || installed.isEmpty()) return emptyList()
        return rows.asSequence()
            .filter { it.artifactAvailable && it.display.isNotBlank() && it.normalized.isNotBlank() }
            .mapNotNull { row ->
                val source = row.sourceKey?.let(SearchSourceRegistry::sourceFromIndexKey) ?: return@mapNotNull null
                if (source !in installed) return@mapNotNull null
                SearchSuggestion(
                    source = source,
                    display = row.display.trim(),
                    normalized = row.normalized,
                    isAbbreviation = row.abbreviation,
                ) to row.weight
            }
            .sortedWith(
                compareByDescending<Pair<SearchSuggestion, Double>> { it.first.isAbbreviation }
                    .thenByDescending { it.second }
                    .thenBy { it.first.display.length }
                    .thenBy { it.first.normalized }
                    .thenBy { it.first.source.ordinal },
            )
            .distinctBy { it.first.normalized }
            .take(limit)
            .map { it.first }
            .toList()
    }
}

/** Adds a visible correction only when the original response lacks a strong title match. */
internal object SearchCorrectionPolicy {
    fun attach(
        request: SearchRequest,
        response: SearchResponse,
        normalizer: MedicalQueryNormalizer,
    ): SearchResponse {
        if (!isWeak(request.query, response)) return response.copy(correction = null)
        return response.copy(correction = normalizer.correction(request.query))
    }

    fun isWeak(query: String, response: SearchResponse): Boolean {
        val queryTokens = MedicalQueryNormalizer().normalized(query).tokens
        if (queryTokens.isEmpty()) return false
        return response.flat.none { result ->
            val titleTokens = MedicalQueryNormalizer().normalized(result.title).tokens
            queryTokens.all { queryToken ->
                titleTokens.any { titleToken -> titleToken == queryToken || titleToken.startsWith(queryToken) }
            }
        }
    }
}
