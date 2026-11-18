package com.medos.mobile.data

/** One row of the pilot DB's build-time provenance ledger. */
data class ProvenanceRow(
    val dataset: String, val sourceFile: String, val selector: String, val rows: Int, val builtAt: String,
)

data class DataSelfTest(val name: String, val passed: Boolean, val detail: String)

/** A snapshot of the bundled data: its fingerprint, build ledger, live counts and self-tests. */
data class DataStatus(
    val fingerprint: String,
    val provenance: List<ProvenanceRow>,
    val counts: Map<String, Int>,
    val tests: List<DataSelfTest>,
    /** Exact size of the bundled database file in bytes (0 when nothing is bundled). */
    val sizeBytes: Long = 0L,
)

/** Which live table proves each provenance ledger row. */
private val ledgerTable = mapOf(
    "glossary" to "glossary",
    "documents" to "documents",
    "drug_subset" to "drugs",
    "qbank_subset" to "quiz_questions",
)

/**
 * Compare the build-time ledger against the data actually in the DB. These are cheap,
 * on-device checks that the bundled pack is complete and internally consistent.
 */
fun buildSelfTests(provenance: List<ProvenanceRow>, counts: Map<String, Int>): List<DataSelfTest> {
    val tests = mutableListOf<DataSelfTest>()
    for (row in provenance) {
        val table = ledgerTable[row.dataset]
        val actual = table?.let { counts[it] }
        tests += when {
            table == null -> DataSelfTest("${row.dataset} ledger", false, "No live table mapped to this dataset")
            actual == null -> DataSelfTest("${row.dataset} rows", false, "Live count missing for $table")
            else -> DataSelfTest("${row.dataset} rows", actual == row.rows, "ledger ${row.rows} · live $actual in $table")
        }
    }
    val indexed = counts["glossary_fts"] ?: 0
    tests += DataSelfTest("Search index", indexed > 0, "FTS5 index holds $indexed terms")
    val q = counts["quiz_questions"] ?: 0
    val a = counts["quiz_answers"] ?: 0
    val m = counts["quiz_source_meta"] ?: 0
    tests += DataSelfTest("Question answers", q == 0 || a >= q, "$a answers for $q questions")
    tests += DataSelfTest("Question provenance", q == 0 || m >= q, "$m metadata rows for $q questions")
    return tests
}
