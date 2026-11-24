package com.medos.mobile.ui

import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.ReaderDocument

/**
 * Checks the "unified search" part that lives in memory rather than in the cross-source index:
 * installed conditions and library articles must be reachable, while UpToDate (already indexed)
 * is not duplicated. Run with `--search-ui-selftest` on the desktop target.
 */
object SearchUiSelfTest {
    fun run(): String {
        val documents = listOf(
            ReaderDocument("disease:592603", "Acetaminophen Poisoning", "Toxicology", emptyList()),
            ReaderDocument("lib:amboss:12", "Sepsis", "AMBOSS library", emptyList()),
            ReaderDocument("utd:1", "Sepsis in adults", "UpToDate", emptyList()),
        )
        val failures = mutableListOf<String>()
        fun check(ok: Boolean, message: String) { if (!ok) failures += message }

        // Diagnostics never carry the query text: length and hit count survive, the term is redacted.
        val queryLength = "acetaminophen".length
        val safeKv = Diagnostics.sanitizeKv("qlen" to queryLength, "query" to "acetaminophen")
        val noQueryText = "qlen=$queryLength" in safeKv && "query=REDACTED" in safeKv && "acetaminophen" !in safeKv
        val disease = documentSearchHits(documents, "acetaminophen")
        check(disease.size == 1 && disease[0].route == "reader:disease:592603" &&
            disease[0].kind.contains("Condition") && noQueryText) { "disease hit missing or wrong: $disease · kv=$safeKv" }

        val library = documentSearchHits(documents, "sepsis")
        check(library.size == 1 && library[0].route == "reader:lib:amboss:12" &&
            library[0].kind.contains("Library")) { "library hit missing or wrongly duplicated: $library" }

        val multiTerm = documentSearchHits(documents, "acetaminophen toxicology")
        check(multiTerm.size == 1) { "multi-term match failed: $multiTerm" }

        check(documentSearchHits(documents, "   ").isEmpty()) { "blank query returned hits" }
        check(documentSearchHits(documents, "nothingmatches").isEmpty()) { "unmatched query returned hits" }

        if (failures.isNotEmpty()) return "SEARCH UI SELFTEST FAILED (${failures.size}):\n - ${failures.joinToString("\n - ")}"
        return "search UI self-test OK · ${disease.size} condition, ${library.size} library, ${multiTerm.size} multi-term hit"
    }
}
