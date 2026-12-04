package com.example.myapplication.data

import android.content.Context
import com.example.myapplication.data.AppLog as Log

/**
 * Cross-source "Related content" via shared UMLS CUIs — the visible payoff of the
 * UMLS hub. Ports `app/backend/routers/search.py::_related_for_cui`:
 *   doc -> its CUIs (content_concepts, else paragraph_concepts) -> other docs that
 *   share those CUIs, ranked by tagging confidence.
 *
 * Emits a `url` per item that [MainActivity.handleLinkClicked] already routes, so no
 * new navigation plumbing is needed.
 *
 * First cut targets the sources with clean integer ids (utd/amboss/drugs/firstaid).
 * qbank (`step1:100`) and books (`chapter:10`) use composite ids — added later.
 */
object RelatedContentRepository {
    private const val TAG = "RelatedContent"

    data class RelatedItem(
        val source: String,
        val id: String,
        val title: String,
        val url: String,        // scheme url (amboss://…) for the reader Related button
        val href: String = ""   // raw /route?… href — used to route composite-id sources
    )

    fun relatedFor(context: Context, source: String, docId: String, limit: Int = 14): RelatedContentResult {
        val cuis = when (val result = docCuis(context, source, docId)) {
            is CuiQueryResult.Success -> result.items
            is CuiQueryResult.Failure -> return RelatedContentResult.Failure(result.message)
        }
        if (cuis.isEmpty()) return RelatedContentResult.Empty
        val installedReaders = installedReaderSources(context)
        return queryRelatedForCuis(
            context = context,
            cuis = cuis,
            limit = limit,
            excludeKey = "$source|$docId",
            allowedSourceNames = readerRelatedSourceNames(installedReaders),
            transform = { items ->
                relatedItemsForInstalledReaders(items, installedReaders, "$source|$docId", limit)
            },
        )
    }

    /**
     * Global concept exploration used by the search definition card. Unlike a reader's
     * Related panel, this intentionally retains routable study sources such as First Aid,
     * QBank, books, and diseases.
     */
    fun relatedForCuis(
        context: Context,
        cuis: List<String>,
        limit: Int = 14,
        excludeKey: String? = null,
    ): RelatedContentResult {
        val allowed = globalConceptSourceNames(installedReaderSources(context))
        return queryRelatedForCuis(
            context = context,
            cuis = cuis,
            limit = limit,
            excludeKey = excludeKey,
            allowedSourceNames = allowed,
            transform = { items -> relatedItemsForGlobalConcepts(items, allowed, excludeKey, limit) },
        )
    }

    private fun queryRelatedForCuis(
        context: Context,
        cuis: List<String>,
        limit: Int,
        excludeKey: String?,
        allowedSourceNames: Set<String>,
        transform: (List<RelatedItem>) -> List<RelatedItem>,
    ): RelatedContentResult {
        if (cuis.isEmpty() || allowedSourceNames.isEmpty()) return RelatedContentResult.Empty
        val content = DatabaseManager.getContentConceptsDb(context)
            ?: return RelatedContentResult.Failure("Related-content index is not installed.")
        val cuiPlaceholders = cuis.joinToString(",") { "?" }
        val sourceQuery = relatedSourceQuery(allowedSourceNames)
        return relatedContentResult {
            val out = LinkedHashMap<String, RelatedItem>()
            content.rawQuery(
                "SELECT source, source_id, title, href, MAX(confidence) AS conf " +
                    "FROM content_concepts WHERE ${sourceQuery.predicate} " +
                    "AND cui IN ($cuiPlaceholders) " +
                    "GROUP BY source, source_id ORDER BY conf DESC LIMIT 400",
                (sourceQuery.args + cuis).toTypedArray(),
            ).use { c ->
                val si = c.getColumnIndex("source")
                val ii = c.getColumnIndex("source_id")
                val ti = c.getColumnIndex("title")
                val hi = c.getColumnIndex("href")
                while (c.moveToNext()) {
                    val s = c.getString(si) ?: continue
                    val id = c.getString(ii) ?: continue
                    val key = "$s|$id"
                    if (key == excludeKey || out.containsKey(key)) continue
                    val title = c.getString(ti)?.takeIf { it.isNotBlank() } ?: continue
                    val href = if (hi >= 0) c.getString(hi) ?: "" else ""
                    out[key] = RelatedItem(s, id, title, urlFor(s, id) ?: "", href)
                }
            }
            transform(out.values.toList())
        }
    }

    /** The CUIs tagged to one doc — content_concepts first, paragraph_concepts fallback. */
    private fun docCuis(context: Context, source: String, docId: String): CuiQueryResult {
        val cuis = ArrayList<String>()
        val content = DatabaseManager.getContentConceptsDb(context)
            ?: return CuiQueryResult.Failure("Related-content index is not installed.")
        try {
            content.rawQuery(
                "SELECT cui FROM content_concepts WHERE source=? AND source_id=? ORDER BY confidence DESC LIMIT 8",
                arrayOf(source, docId)
            ).use { c -> while (c.moveToNext()) c.getString(0)?.let { cuis.add(it) } }
        } catch (e: Exception) {
            Log.e(TAG, "content cui failed", e)
            return CuiQueryResult.Failure("Related-content index could not be read.")
        }
        if (cuis.isEmpty()) {
            try {
                DatabaseManager.getParagraphConceptsDb(context)?.rawQuery(
                    "SELECT cui FROM paragraph_concepts WHERE source=? AND source_id=? " +
                        "AND semantic_group IN ('disease','finding','pathology','drug','procedure') " +
                        "ORDER BY hit_count DESC, confidence DESC LIMIT 6",
                    arrayOf(source, docId)
                )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { cuis.add(it) } }
            } catch (e: Exception) {
                Log.e(TAG, "paragraph cui failed", e)
                return CuiQueryResult.Failure("Related-content index could not be read.")
            }
        }
        return CuiQueryResult.Success(cuis)
    }

    private sealed interface CuiQueryResult {
        data class Success(val items: List<String>) : CuiQueryResult
        data class Failure(val message: String) : CuiQueryResult
    }

    private fun urlFor(source: String, id: String): String? =
        readerSourceFromDatabaseName(source)?.readerUrl(id)
            ?: if (source.equals("firstaid", ignoreCase = true) || source.equals("first_aid", ignoreCase = true)) {
                "firstaid://$id"
            } else null
}

data class RelatedSourceQuery(val predicate: String, val args: List<String>)

/** Stable SQL allowlist fragment applied before the related-content LIMIT. */
fun relatedSourceQuery(allowedSourceNames: Set<String>): RelatedSourceQuery {
    val args = allowedSourceNames.map { it.lowercase() }.distinct().sorted()
    return if (args.isEmpty()) {
        RelatedSourceQuery("1=0", emptyList())
    } else {
        RelatedSourceQuery("source IN (${args.joinToString(",") { "?" }})", args)
    }
}

fun readerRelatedSourceNames(installedReaders: Set<ReaderSource>): Set<String> =
    installedReaders.flatMapTo(sortedSetOf()) { it.databaseNames() }

private val GLOBAL_NON_READER_CONCEPT_SOURCES = setOf(
    "firstaid",
    "first_aid",
    "qbank",
    "books",
    "book",
    "library",
    "pdf",
    "diseases",
)

fun globalConceptSourceNames(installedReaders: Set<ReaderSource>): Set<String> =
    (readerRelatedSourceNames(installedReaders) + GLOBAL_NON_READER_CONCEPT_SOURCES).toSortedSet()

/** Global concept-card filter; keeps routable non-reader study sources by design. */
fun relatedItemsForGlobalConcepts(
    items: List<RelatedContentRepository.RelatedItem>,
    allowedSourceNames: Set<String>,
    excludeKey: String?,
    limit: Int,
): List<RelatedContentRepository.RelatedItem> {
    val normalizedAllowed = allowedSourceNames.mapTo(hashSetOf()) { it.lowercase() }
    val excludedSource = excludeKey?.substringBefore('|')?.lowercase()
    val excludedId = excludeKey?.substringAfter('|', missingDelimiterValue = "")
    return items.asSequence()
        .filter { item -> item.source.lowercase() in normalizedAllowed }
        .filterNot { item -> item.source.lowercase() == excludedSource && item.id == excludedId }
        .distinctBy { it.source.lowercase() to it.id }
        .take(limit.coerceAtLeast(0))
        .toList()
}

/** Removes concept-index ghosts for packs that cannot actually open on this device. */
fun relatedItemsForInstalledReaders(
    items: List<RelatedContentRepository.RelatedItem>,
    installedSources: Set<ReaderSource>,
    excludeKey: String?,
    limit: Int,
): List<RelatedContentRepository.RelatedItem> {
    val excludedSource = excludeKey?.substringBefore('|')?.let(::readerSourceFromDatabaseName)
    val excludedId = excludeKey?.substringAfter('|', missingDelimiterValue = "")
    return items.asSequence()
        .mapNotNull { item ->
            val source = readerSourceFromDatabaseName(item.source) ?: return@mapNotNull null
            if (source !in installedSources) return@mapNotNull null
            if (source == excludedSource && item.id == excludedId) return@mapNotNull null
            item.copy(url = source.readerUrl(item.id))
        }
        .distinctBy { readerSourceFromDatabaseName(it.source) to it.id }
        .take(limit.coerceAtLeast(0))
        .toList()
}

sealed interface RelatedContentResult {
    data class Success(val items: List<RelatedContentRepository.RelatedItem>) : RelatedContentResult
    data object Empty : RelatedContentResult
    data class Failure(val message: String) : RelatedContentResult
}

/** Converts one database operation into an explicit success/empty/failure state. */
fun relatedContentResult(
    query: () -> List<RelatedContentRepository.RelatedItem>,
): RelatedContentResult = try {
    query().takeIf { it.isNotEmpty() }
        ?.let(RelatedContentResult::Success)
        ?: RelatedContentResult.Empty
} catch (error: Exception) {
    runCatching { Log.e("RelatedContent", "related query failed", error) }
    RelatedContentResult.Failure("Related content is unavailable.")
}
