package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchIndexCapabilitiesTest {
    @Test
    fun android_fts4_is_selected_without_requiring_desktop_bm25() {
        assertEquals(
            SearchIndexMode.FTS4,
            SearchIndexCapabilities.inspect(
                tableSql = mapOf("entries_fts" to "CREATE VIRTUAL TABLE entries_fts USING fts4(title, subtitle, search_text)"),
                columns = canonicalColumns(),
            ),
        )
    }

    @Test
    fun desktop_fts5_is_distinguished_from_the_android_compatible_table() {
        assertEquals(
            SearchIndexMode.FTS5,
            SearchIndexCapabilities.inspect(
                tableSql = mapOf("entries_fts" to "CREATE VIRTUAL TABLE entries_fts USING fts5(title, subtitle, search_text)"),
                columns = canonicalColumns(),
            ),
        )
    }

    @Test
    fun canonical_entries_without_usable_fts_use_the_indexed_title_path() {
        assertEquals(
            SearchIndexMode.TITLE_INDEX,
            SearchIndexCapabilities.inspect(
                tableSql = mapOf("entries" to "CREATE TABLE entries(...)"),
                columns = canonicalColumns(),
            ),
        )
    }

    @Test
    fun incomplete_entries_schema_is_not_treated_as_an_accelerator() {
        assertEquals(
            SearchIndexMode.UNUSABLE,
            SearchIndexCapabilities.inspect(
                tableSql = emptyMap(),
                columns = mapOf("entries" to setOf("id", "source", "title")),
            ),
        )
    }

    @Test
    fun fts_declaration_never_overrides_a_missing_route_column() {
        assertEquals(
            SearchIndexMode.UNUSABLE,
            SearchIndexCapabilities.inspect(
                tableSql = mapOf("entries_fts" to "CREATE VIRTUAL TABLE entries_fts USING fts4(title)"),
                columns = mapOf("entries" to canonicalColumns().getValue("entries") - "href"),
            ),
        )
    }

    private fun canonicalColumns(): Map<String, Set<String>> = mapOf(
        "entries" to setOf(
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
        ),
        "entries_fts" to setOf("title", "subtitle", "search_text"),
    )
}
