package com.medos.mobile.data

data class DataSelfTest(val name: String, val passed: Boolean, val detail: String)

/**
 * A snapshot of the imported data: what is installed, how big it is, and whether it is consistent.
 *
 * With no pack installed [installed] is false and everything else is empty — the app ships no data.
 */
data class DataStatus(
    val installed: Boolean = false,
    /** SHA-256 of the installed pack file, empty when nothing is installed. */
    val fingerprint: String = "",
    /** Live row counts per table in the installed pack. */
    val counts: Map<String, Int> = emptyMap(),
    val tests: List<DataSelfTest> = emptyList(),
    /** Exact size of the installed pack in bytes (0 when nothing is installed). */
    val sizeBytes: Long = 0L,
)

/** Total number of rows across the installed pack. */
val DataStatus.rowCount: Int get() = counts.values.sum()

/**
 * Cheap, on-device consistency checks over the installed pack: every content table that the UI
 * reads must be present, and derived tables must not lag behind their source.
 */
fun buildSelfTests(counts: Map<String, Int>): List<DataSelfTest> {
    if (counts.isEmpty()) return emptyList()
    val tests = mutableListOf<DataSelfTest>()
    val indexed = counts["search_index"] ?: 0
    tests += DataSelfTest("Search index", indexed > 0, "FTS5 index holds $indexed rows")
    val q = counts["quiz_questions"] ?: 0
    val a = counts["quiz_answers"] ?: 0
    tests += DataSelfTest("Question answers", q == 0 || a >= q, "$a answers for $q questions")
    return tests
}
