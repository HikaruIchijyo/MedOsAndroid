package com.example.myapplication.data

internal enum class SearchIndexMode { FTS4, FTS5, TITLE_INDEX, UNUSABLE }

/** Pure schema inspection so Android never discovers an unsupported FTS module in every source query. */
internal object SearchIndexCapabilities {
    private val requiredEntryColumns = setOf(
        "id",
        "source",
        "kind",
        "external_id",
        "title",
        "title_norm",
        "subtitle",
        "href",
        "search_text",
        "weight",
    )
    private val requiredFtsColumns = setOf("title", "subtitle", "search_text")

    fun inspect(
        tableSql: Map<String, String>,
        columns: Map<String, Set<String>>,
    ): SearchIndexMode {
        val normalizedColumns = columns.mapKeys { it.key.lowercase() }
            .mapValues { (_, values) -> values.mapTo(linkedSetOf()) { it.lowercase() } }
        if (!normalizedColumns.getValueOrEmpty("entries").containsAll(requiredEntryColumns)) {
            return SearchIndexMode.UNUSABLE
        }
        val ftsColumns = normalizedColumns.getValueOrEmpty("entries_fts")
        if (!ftsColumns.containsAll(requiredFtsColumns)) return SearchIndexMode.TITLE_INDEX
        val declaration = tableSql.entries.firstOrNull {
            it.key.equals("entries_fts", ignoreCase = true)
        }?.value.orEmpty().lowercase()
        return when {
            Regex("\\busing\\s+fts4\\b").containsMatchIn(declaration) -> SearchIndexMode.FTS4
            Regex("\\busing\\s+fts5\\b").containsMatchIn(declaration) -> SearchIndexMode.FTS5
            else -> SearchIndexMode.TITLE_INDEX
        }
    }

    private fun Map<String, Set<String>>.getValueOrEmpty(key: String): Set<String> =
        this[key].orEmpty()
}
