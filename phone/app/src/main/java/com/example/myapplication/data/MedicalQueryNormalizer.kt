package com.example.myapplication.data

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

data class NormalizedQuery(
    val original: String,
    val normalized: String,
    val tokens: List<String>,
)

enum class QueryVariantKind { ABBREVIATION, SPELLING }

data class QueryVariant(
    val text: String,
    val kind: QueryVariantKind,
    val penalty: Double,
)

/**
 * Pure, bounded medical-query normalization and visible variant generation.
 *
 * Corrections are suggestions only. Search callers must keep the original query and results until
 * the user explicitly selects a returned [SearchCorrection].
 */
class MedicalQueryNormalizer(
    abbreviations: Map<String, List<String>> = emptyMap(),
    lexicon: Collection<String> = emptyList(),
) {
    private val abbreviationIndex: Map<String, List<String>> = abbreviations.entries
        .mapNotNull { (abbreviation, expansions) ->
            normalize(abbreviation).takeIf(String::isNotBlank)?.let { key ->
                key to expansions.asSequence()
                    .map(String::trim)
                    .filter(String::isNotBlank)
                    .distinctBy(::normalize)
                    .sortedWith(compareBy<String>({ normalize(it) }, { it }))
                    .toList()
            }
        }
        .toMap()

    internal val loadedLexiconTokens: List<String> = lexicon.asSequence()
        .take(MAX_LEXICON_INPUT_TERMS)
        .flatMap { rawTerm ->
            normalize(takeCodePoints(rawTerm, MAX_LEXICON_RAW_TERM_CODE_POINTS))
                .split(' ')
                .asSequence()
        }
        .map { takeCodePoints(it, MAX_TOKEN_CHARS) }
        .filter { it.codePointLength() >= MIN_CORRECTABLE_TOKEN_CHARS }
        .distinct()
        .take(MAX_LEXICON_TOKENS)
        .toList()

    fun normalized(query: String): NormalizedQuery {
        val original = takeCodePoints(query, MAX_QUERY_CHARS).trim()
        val tokens = normalize(original)
            .split(' ')
            .asSequence()
            .filter(String::isNotBlank)
            .map { takeCodePoints(it, MAX_TOKEN_CHARS) }
            .filter(String::isNotBlank)
            .distinct()
            .take(MAX_EFFECTIVE_TOKENS)
            .toList()
        return NormalizedQuery(original, tokens.joinToString(" "), tokens)
    }

    fun variants(query: String, limit: Int = MAX_VARIANTS): List<QueryVariant> {
        if (limit <= 0) return emptyList()
        val boundedLimit = minOf(limit, MAX_VARIANTS)
        val normalized = normalized(query)
        if (normalized.normalized.isBlank()) return emptyList()

        val abbreviationVariants = abbreviationIndex[normalized.normalized].orEmpty().map {
            QueryVariant(it, QueryVariantKind.ABBREVIATION, ABBREVIATION_PENALTY)
        }
        val spellingVariants = spellingCandidates(normalized).map { candidate ->
            QueryVariant(
                text = candidate.text,
                kind = QueryVariantKind.SPELLING,
                penalty = SPELLING_PENALTY + candidate.distance * EDIT_PENALTY,
            )
        }
        return (abbreviationVariants + spellingVariants)
            .distinctBy { normalize(it.text) }
            .take(boundedLimit)
    }

    fun correction(query: String): SearchCorrection? {
        val normalized = normalized(query)
        val candidate = spellingCandidates(normalized).firstOrNull() ?: return null
        return SearchCorrection(original = normalized.original, text = candidate.text)
    }

    private fun spellingCandidates(query: NormalizedQuery): List<SpellingCandidate> {
        if (query.tokens.isEmpty() || loadedLexiconTokens.isEmpty()) return emptyList()
        val candidates = mutableListOf<SpellingCandidate>()
        query.tokens.forEachIndexed { tokenIndex, token ->
            if (!isCorrectable(token)) return@forEachIndexed
            val tokenLength = token.codePointLength()
            val maxDistance = if (tokenLength >= LONG_TOKEN_CHARS) 2 else 1
            loadedLexiconTokens.asSequence()
                .filter { candidate ->
                    candidate != token && abs(candidate.codePointLength() - tokenLength) <= maxDistance
                }
                .mapNotNull { candidate ->
                    val distance = editDistanceAtMost(token, candidate, maxDistance) ?: return@mapNotNull null
                    val corrected = query.tokens.toMutableList().also { it[tokenIndex] = candidate }
                    SpellingCandidate(corrected.joinToString(" "), distance, tokenIndex, candidate)
                }
                .sortedWith(
                    compareBy<SpellingCandidate>(
                        { it.distance },
                        { it.replacement.codePointLength() },
                        { it.replacement },
                    ),
                )
                .take(MAX_VARIANTS)
                .forEach(candidates::add)
        }
        return candidates.sortedWith(
            compareBy<SpellingCandidate>({ it.distance }, { it.tokenIndex }, { it.replacement }, { it.text }),
        ).distinctBy { it.text }.take(MAX_VARIANTS)
    }

    private fun isCorrectable(token: String): Boolean =
        token.codePointLength() >= MIN_CORRECTABLE_TOKEN_CHARS &&
            !token.containsUnicodeDigit() &&
            token !in abbreviationIndex &&
            token !in loadedLexiconTokens

    private fun editDistanceAtMost(left: String, right: String, maximum: Int): Int? {
        val leftCodePoints = left.toCodePointArray()
        val rightCodePoints = right.toCodePointArray()
        if (abs(leftCodePoints.size - rightCodePoints.size) > maximum) return null
        var previous = IntArray(rightCodePoints.size + 1) { it }
        for (leftIndex in leftCodePoints.indices) {
            val current = IntArray(rightCodePoints.size + 1)
            current[0] = leftIndex + 1
            var rowMinimum = current[0]
            for (rightIndex in rightCodePoints.indices) {
                val substitution = previous[rightIndex] +
                    if (leftCodePoints[leftIndex] == rightCodePoints[rightIndex]) 0 else 1
                current[rightIndex + 1] = minOf(
                    current[rightIndex] + 1,
                    previous[rightIndex + 1] + 1,
                    substitution,
                )
                rowMinimum = minOf(rowMinimum, current[rightIndex + 1])
            }
            if (rowMinimum > maximum) return null
            previous = current
        }
        return previous[rightCodePoints.size].takeIf { it <= maximum }
    }

    private fun String.codePointLength(): Int = codePointCount(0, length)

    private fun String.containsUnicodeDigit(): Boolean {
        var charIndex = 0
        while (charIndex < length) {
            val point = Character.codePointAt(this, charIndex)
            if (Character.isDigit(point)) return true
            charIndex += Character.charCount(point)
        }
        return false
    }

    private fun String.toCodePointArray(): IntArray {
        val points = IntArray(codePointLength())
        var charIndex = 0
        points.indices.forEach { pointIndex ->
            val point = Character.codePointAt(this, charIndex)
            points[pointIndex] = point
            charIndex += Character.charCount(point)
        }
        return points
    }

    private data class SpellingCandidate(
        val text: String,
        val distance: Int,
        val tokenIndex: Int,
        val replacement: String,
    )

    companion object {
        private val DOTTED_ACRONYM = Regex("(?<![\\p{L}\\p{N}])(?:[\\p{L}\\p{N}]\\.){2,}[\\p{L}\\p{N}]?")

        fun normalize(value: String): String {
            val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
                .lowercase(Locale.ROOT)
                .replace(Regex("\\p{M}+"), "")
            val compacted = DOTTED_ACRONYM.replace(decomposed) { match -> match.value.replace(".", "") }
            return compacted
                .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                .trim()
                .replace(Regex("\\s+"), " ")
        }

        const val MAX_QUERY_CHARS = 512
        const val MAX_TOKEN_CHARS = 48
        const val MAX_EFFECTIVE_TOKENS = 12
        const val MAX_VARIANTS = 5
        const val MAX_LEXICON_TOKENS = 4_096
        const val MAX_LEXICON_INPUT_TERMS = 4_096
        private const val MAX_LEXICON_RAW_TERM_CODE_POINTS = 512
        private const val MIN_CORRECTABLE_TOKEN_CHARS = 4
        private const val LONG_TOKEN_CHARS = 8
        private const val ABBREVIATION_PENALTY = 45.0
        private const val SPELLING_PENALTY = 120.0
        private const val EDIT_PENALTY = 20.0
    }
}

internal data class BoundedCodePointPrefix(
    val value: String,
    val codePoints: Int,
    val consumedCodeUnits: Int,
)

internal fun boundedCodePointPrefix(value: String, maximum: Int): BoundedCodePointPrefix {
    if (maximum <= 0 || value.isEmpty()) return BoundedCodePointPrefix("", 0, 0)
    var index = 0
    var codePoints = 0
    while (index < value.length && codePoints < maximum) {
        val first = value[index]
        index += if (
            first.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate()
        ) 2 else 1
        codePoints += 1
    }
    return BoundedCodePointPrefix(
        value = if (index == value.length) value else value.substring(0, index),
        codePoints = codePoints,
        consumedCodeUnits = index,
    )
}

internal fun takeCodePoints(value: String, maximum: Int): String =
    boundedCodePointPrefix(value, maximum).value
