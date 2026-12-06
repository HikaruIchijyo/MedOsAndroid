package com.example.myapplication.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.myapplication.data.AppLog as Log
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

data class TopicIdentity(
    val title: String,
    val cui: String? = null,
    val aliases: List<String> = emptyList(),
    val context: String? = null,
)

data class TopicCandidate(
    val source: ReaderSource,
    val id: String,
    val title: String,
    val cui: String? = null,
    val aliases: List<String> = emptyList(),
    val context: String? = null,
    val score: Double = 0.0,
)

sealed interface TopicResolution {
    data class Exact(val candidate: TopicCandidate) : TopicResolution
    data class Candidates(val items: List<TopicCandidate>) : TopicResolution
    data class NotFound(val targetSource: ReaderSource, val query: String) : TopicResolution
}

fun interface TopicRepository {
    fun candidates(targetSource: ReaderSource, identity: TopicIdentity): List<TopicCandidate>
}

/**
 * Deterministic offline source resolver. Resolution order is intentionally strict:
 * unique CUI, unique normalized title/alias, then bounded token similarity. A fuzzy
 * match opens directly only above [HIGH_CONFIDENCE] with a clear [MINIMUM_LEAD];
 * otherwise the user chooses from at most [MAX_CANDIDATES] local results.
 */
class TopicResolver(
    private val repository: TopicRepository,
    private val installedSources: Set<ReaderSource>,
) {
    fun resolve(identity: TopicIdentity, targetSource: ReaderSource): TopicResolution {
        val title = identity.title.trim()
        if (targetSource !in installedSources || title.isEmpty()) {
            return TopicResolution.NotFound(targetSource, title)
        }

        val candidates = repository.candidates(targetSource, identity)
            .asSequence()
            .filter { it.source == targetSource && it.id.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { it.id }
            .toList()
        if (candidates.isEmpty()) return TopicResolution.NotFound(targetSource, title)

        identity.cui?.trim()?.takeIf { it.isNotEmpty() }?.let { cui ->
            val conceptMatches = candidates.filter { it.cui.equals(cui, ignoreCase = true) }
            if (conceptMatches.size == 1) return TopicResolution.Exact(conceptMatches.single())
            if (conceptMatches.size > 1) {
                return TopicResolution.Candidates(rank(identity, conceptMatches).take(MAX_CANDIDATES))
            }
        }

        val identityNames = (listOf(identity.title) + identity.aliases)
            .map(::normalizeTopicTitle)
            .filter { it.isNotEmpty() }
            .toSet()
        val exactTitleMatches = candidates.filter { candidate ->
            (listOf(candidate.title) + candidate.aliases)
                .map(::normalizeTopicTitle)
                .any(identityNames::contains)
        }
        if (exactTitleMatches.size == 1) return TopicResolution.Exact(exactTitleMatches.single())
        if (exactTitleMatches.size > 1) {
            return TopicResolution.Candidates(rank(identity, exactTitleMatches).take(MAX_CANDIDATES))
        }

        val ranked = rank(identity, candidates)
            .filter { it.score >= MINIMUM_CANDIDATE }
            .take(MAX_CANDIDATES)
        if (ranked.isEmpty()) return TopicResolution.NotFound(targetSource, title)

        val top = ranked.first()
        val runnerUp = ranked.getOrNull(1)?.score ?: 0.0
        return if (top.score >= HIGH_CONFIDENCE && top.score - runnerUp >= MINIMUM_LEAD) {
            TopicResolution.Exact(top)
        } else {
            TopicResolution.Candidates(ranked)
        }
    }

    private fun rank(identity: TopicIdentity, candidates: List<TopicCandidate>): List<TopicCandidate> {
        val identityNames = listOf(identity.title) + identity.aliases
        return candidates.map { candidate ->
            val candidateNames = listOf(candidate.title) + candidate.aliases
            val score = identityNames.maxOfOrNull { left ->
                candidateNames.maxOfOrNull { right -> topicSimilarity(left, right) } ?: 0.0
            } ?: 0.0
            candidate.copy(score = score)
        }.sortedWith(
            compareByDescending<TopicCandidate> { it.score }
                .thenBy { normalizeTopicTitle(it.title) }
                .thenBy { it.id },
        )
    }

    companion object {
        const val HIGH_CONFIDENCE = 0.84
        const val MINIMUM_LEAD = 0.15
        const val MINIMUM_CANDIDATE = 0.34
        const val MAX_CANDIDATES = 5
    }
}

fun normalizeTopicTitle(value: String): String {
    val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
    return decomposed
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)
        .replace('&', ' ')
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
}

private fun topicSimilarity(left: String, right: String): Double {
    val leftNormalized = normalizeTopicTitle(left)
    val rightNormalized = normalizeTopicTitle(right)
    if (leftNormalized.isEmpty() || rightNormalized.isEmpty()) return 0.0
    if (leftNormalized == rightNormalized) return 1.0

    val leftTokens = leftNormalized.split(' ').filterTo(linkedSetOf()) { it !in STOP_WORDS }
    val rightTokens = rightNormalized.split(' ').filterTo(linkedSetOf()) { it !in STOP_WORDS }
    if (leftTokens.isEmpty() || rightTokens.isEmpty()) return 0.0
    val overlap = leftTokens.intersect(rightTokens).size.toDouble()
    val tokenF1 = if (overlap == 0.0) 0.0 else (2.0 * overlap) / (leftTokens.size + rightTokens.size)
    val abbreviationMatch = abbreviation(leftTokens) == rightNormalized || abbreviation(rightTokens) == leftNormalized
    return max(tokenF1, if (abbreviationMatch) 0.90 else 0.0)
}

private fun abbreviation(tokens: Set<String>): String = tokens.joinToString("") { token ->
    if (token.length <= 2) token else token.take(1)
}

private val STOP_WORDS = setOf("a", "an", "and", "for", "in", "of", "on", "the", "to", "with")

private val CLINICAL_ABBREVIATIONS = mapOf(
    "aki" to "acute kidney injury",
    "ards" to "acute respiratory distress syndrome",
    "cad" to "coronary artery disease",
    "chf" to "congestive heart failure",
    "ckd" to "chronic kidney disease",
    "copd" to "chronic obstructive pulmonary disease",
    "dka" to "diabetic ketoacidosis",
    "hhs" to "hyperosmolar hyperglycemic state",
    "nstemi" to "non st elevation myocardial infarction",
    "pe" to "pulmonary embolism",
    "stemi" to "st elevation myocardial infarction",
    "tia" to "transient ischemic attack",
)

/**
 * Produces at most six index-friendly LIKE fragments. Known clinical acronyms are
 * expanded before token selection, so a short query such as STEMI can retrieve a
 * full source title without an unbounded table scan.
 */
fun topicQueryPatterns(identity: TopicIdentity, maxPatterns: Int = 6): List<String> {
    val boundedLimit = maxPatterns.coerceIn(0, 6)
    if (boundedLimit == 0) return emptyList()
    val normalizedNames = (listOf(identity.title) + identity.aliases)
        .map(::normalizeTopicTitle)
        .filter(String::isNotBlank)
    val expandedNames = normalizedNames.flatMap { name ->
        listOfNotNull(name, CLINICAL_ABBREVIATIONS[name])
    }
    val patterns = LinkedHashSet<String>()
    expandedNames.forEach { name ->
        if (name.length >= 3) patterns += name
        name.split(' ')
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .sortedByDescending(String::length)
            .forEach(patterns::add)
    }
    return patterns.take(boundedLimit)
}

/** SQLite-backed candidate source used only for installed local readers. */
class LocalTopicRepository(private val context: Context) : TopicRepository {
    override fun candidates(targetSource: ReaderSource, identity: TopicIdentity): List<TopicCandidate> {
        val candidates = LinkedHashMap<String, TopicCandidate>()
        addConceptCandidates(candidates, targetSource, identity)
        addTitleCandidates(candidates, targetSource, identity)
        return candidates.values.toList()
    }

    fun identity(source: ReaderSource, id: String, fallbackTitle: String = ""): TopicIdentity {
        var title = fallbackTitle.trim()
        var cui: String? = null
        val db = DatabaseManager.getContentConceptsDb(context)
        if (db != null) {
            runCatching {
                val names = source.databaseNames()
                val placeholders = names.joinToString(",") { "?" }
                db.rawQuery(
                    "SELECT title, cui FROM content_concepts " +
                        "WHERE source IN ($placeholders) AND source_id=? " +
                        "ORDER BY confidence DESC LIMIT 1",
                    (names + id).toTypedArray(),
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        title = cursor.string("title").orEmpty().ifBlank { title }
                        cui = cursor.string("cui")?.takeIf { it.isNotBlank() }
                    }
                }
            }.onFailure { Log.w(TAG, "Unable to read current topic identity", it) }
        }
        if (title.isBlank()) title = titleForId(source, id).orEmpty()
        return TopicIdentity(title = title, cui = cui)
    }

    private fun addConceptCandidates(
        out: LinkedHashMap<String, TopicCandidate>,
        source: ReaderSource,
        identity: TopicIdentity,
    ) {
        val db = DatabaseManager.getContentConceptsDb(context) ?: return
        val names = source.databaseNames()
        val sourcePlaceholders = names.joinToString(",") { "?" }
        val normalized = normalizeTopicTitle(identity.title)
        val term = normalized.split(' ').firstOrNull { it.length >= 3 } ?: normalized
        val predicates = mutableListOf<String>()
        val args = names.toMutableList()
        identity.cui?.takeIf { it.isNotBlank() }?.let {
            predicates += "cui=?"
            args += it
        }
        if (term.isNotBlank()) {
            predicates += "title LIKE ? ESCAPE '\\'"
            args += "%${escapeLike(term)}%"
        }
        if (predicates.isEmpty()) return
        runCatching {
            db.rawQuery(
                "SELECT source_id, title, cui, MAX(confidence) AS confidence " +
                    "FROM content_concepts WHERE source IN ($sourcePlaceholders) " +
                    "AND (${predicates.joinToString(" OR ")}) " +
                    "GROUP BY source_id, title, cui ORDER BY confidence DESC LIMIT $QUERY_LIMIT",
                args.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.string("source_id") ?: continue
                    val title = cursor.string("title")?.takeIf { it.isNotBlank() } ?: continue
                    val candidate = TopicCandidate(source, id, title, cursor.string("cui"))
                    val existing = out[id]
                    if (existing == null || candidate.cui.equals(identity.cui, ignoreCase = true)) {
                        out[id] = candidate
                    }
                }
            }
        }.onFailure { Log.w(TAG, "Concept candidate query failed for $source", it) }
    }

    private fun addTitleCandidates(
        out: LinkedHashMap<String, TopicCandidate>,
        source: ReaderSource,
        identity: TopicIdentity,
    ) {
        topicQueryPatterns(identity).forEach { pattern ->
            queryTitles(source, "%${escapeLike(pattern)}%").forEach { candidate ->
                val existing = out[candidate.id]
                out[candidate.id] = if (existing == null) candidate else existing.copy(
                    aliases = (existing.aliases + candidate.aliases).distinct(),
                    context = existing.context ?: candidate.context,
                )
            }
        }
    }

    private fun queryTitles(source: ReaderSource, pattern: String): List<TopicCandidate> {
        val rows = ArrayList<TopicCandidate>()
        val db = source.database(context) ?: return rows
        val sql = when (source) {
            ReaderSource.UTD ->
                "SELECT topic_id AS id, title, NULL AS aliases, NULL AS context FROM topic " +
                    "WHERE title LIKE ? ESCAPE '\\' ORDER BY length(title), title LIMIT $QUERY_LIMIT"
            ReaderSource.AMBOSS, ReaderSource.UWORLD_LIBRARY ->
                "SELECT MIN(id) AS id, title, NULL AS aliases, NULL AS context FROM Docs " +
                    "WHERE title LIKE ? ESCAPE '\\' GROUP BY title ORDER BY length(title), title LIMIT $QUERY_LIMIT"
            ReaderSource.DRUGS ->
                "SELECT drug_id AS id, generic_name AS title, brand_names AS aliases, drug_class AS context " +
                    "FROM drug_quick_info WHERE generic_name LIKE ? ESCAPE '\\' " +
                    "OR brand_names LIKE ? ESCAPE '\\' ORDER BY length(generic_name), generic_name LIMIT $QUERY_LIMIT"
            // Local-first readers have no title index; they only scope reader notes.
            ReaderSource.LIBRARY_PDF, ReaderSource.FIRST_AID -> return rows
        }
        val args = if (source == ReaderSource.DRUGS) arrayOf(pattern, pattern) else arrayOf(pattern)
        runCatching {
            db.rawQuery(sql, args).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.string("id") ?: continue
                    val title = cursor.string("title")?.takeIf { it.isNotBlank() } ?: continue
                    rows += TopicCandidate(
                        source = source,
                        id = id,
                        title = title,
                        aliases = cursor.string("aliases")
                            ?.split(',', ';')
                            ?.map(String::trim)
                            ?.filter(String::isNotEmpty)
                            .orEmpty(),
                        context = cursor.string("context")?.takeIf { it.isNotBlank() },
                    )
                }
            }
        }.onFailure { Log.w(TAG, "Title candidate query failed for $source", it) }
        return rows
    }

    private fun titleForId(source: ReaderSource, id: String): String? {
        val db = source.database(context) ?: return null
        val sql = when (source) {
            ReaderSource.UTD -> "SELECT title FROM topic WHERE topic_id=? LIMIT 1"
            ReaderSource.AMBOSS, ReaderSource.UWORLD_LIBRARY -> "SELECT title FROM Docs WHERE id=? LIMIT 1"
            ReaderSource.DRUGS -> "SELECT generic_name FROM drug_quick_info WHERE drug_id=? LIMIT 1"
            ReaderSource.LIBRARY_PDF, ReaderSource.FIRST_AID -> return null
        }
        return runCatching {
            db.rawQuery(sql, arrayOf(id)).use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun Cursor.string(column: String): String? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun ReaderSource.database(context: Context): SQLiteDatabase? = when (this) {
        ReaderSource.UTD -> DatabaseManager.getUtdIndexDb(context)
        ReaderSource.AMBOSS -> DatabaseManager.getAmbossDb(context)
        ReaderSource.UWORLD_LIBRARY -> DatabaseManager.getUworldLibraryDb(context)
        ReaderSource.DRUGS -> DatabaseManager.getDrugsDb(context)
        ReaderSource.LIBRARY_PDF, ReaderSource.FIRST_AID -> null
    }

    companion object {
        private const val TAG = "TopicResolver"
        private const val QUERY_LIMIT = 80
    }
}

data class ReaderSourceCapability(
    val source: ReaderSource,
    val hasTitleIndex: Boolean,
    val hasContent: Boolean,
)

fun installedReaderSources(capabilities: Iterable<ReaderSourceCapability>): Set<ReaderSource> =
    capabilities.asSequence()
        .filter { it.hasTitleIndex && it.hasContent }
        .mapTo(linkedSetOf(), ReaderSourceCapability::source)

fun installedReaderSources(context: Context): Set<ReaderSource> {
    val utdTitleIndex = DatabaseManager.getUtdIndexDb(context) != null
    val utdContent = DatabaseManager.getUtdDb(context) != null || DatabaseManager.getUtdAssetDb(context) != null
    val amboss = DatabaseManager.getAmbossDb(context) != null
    val uworld = DatabaseManager.getUworldLibraryDb(context) != null
    val drugs = DatabaseManager.getDrugsDb(context) != null
    return installedReaderSources(
        listOf(
            ReaderSourceCapability(ReaderSource.UTD, utdTitleIndex, utdContent),
            ReaderSourceCapability(ReaderSource.AMBOSS, amboss, amboss),
            ReaderSourceCapability(ReaderSource.UWORLD_LIBRARY, uworld, uworld),
            ReaderSourceCapability(ReaderSource.DRUGS, drugs, drugs),
        ),
    )
}

fun ReaderSource.databaseNames(): List<String> = when (this) {
    ReaderSource.UTD -> listOf("utd", "uptodate", "up_to_date")
    ReaderSource.AMBOSS -> listOf("amboss")
    ReaderSource.UWORLD_LIBRARY -> listOf("uworld")
    ReaderSource.DRUGS -> listOf("drugs", "drug", "lexi")
    ReaderSource.LIBRARY_PDF, ReaderSource.FIRST_AID -> emptyList()
}

fun ReaderSource.readerLabel(): String = when (this) {
    ReaderSource.UTD -> "UpToDate"
    ReaderSource.AMBOSS -> "AMBOSS"
    ReaderSource.UWORLD_LIBRARY -> "UWorld"
    ReaderSource.DRUGS -> "Drugs"
    ReaderSource.LIBRARY_PDF -> "PDF"
    ReaderSource.FIRST_AID -> "First Aid"
}

fun ReaderSource.readerUrl(id: String): String = when (this) {
    ReaderSource.UTD -> "uptodate://$id"
    ReaderSource.AMBOSS -> "amboss://$id"
    ReaderSource.UWORLD_LIBRARY -> "uworld://$id"
    ReaderSource.DRUGS -> "drugs://$id"
    ReaderSource.LIBRARY_PDF -> "pdf://$id"
    ReaderSource.FIRST_AID -> "firstaid://$id"
}

fun readerSourceFromDatabaseName(value: String): ReaderSource? = when (value.lowercase(Locale.ROOT)) {
    "utd", "uptodate", "up_to_date" -> ReaderSource.UTD
    "amboss" -> ReaderSource.AMBOSS
    "uworld", "uworld_library" -> ReaderSource.UWORLD_LIBRARY
    "drugs", "drug", "lexi" -> ReaderSource.DRUGS
    else -> null
}

private fun escapeLike(value: String): String = value
    .replace("\\", "\\\\")
    .replace("%", "\\%")
    .replace("_", "\\_")
