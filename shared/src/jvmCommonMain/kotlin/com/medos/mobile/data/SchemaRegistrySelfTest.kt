package com.medos.mobile.data

import com.medos.mobile.data.packs.ModuleGroupKind

/**
 * Pure, in-memory checks of the single schema registry. Every database shape from the Data
 * Integrity inventory is represented by a synthetic case; no device, network, real medical data,
 * fixtures or disk access are used. Each case asserts the matched role, owning section, reader flag
 * and a non-blank version, so adding a new schema really is "one row + one case".
 */
object SchemaRegistrySelfTest {

    private data class Case(
        val label: String,
        val tables: List<String>,
        val path: String = "data/$label/db.sqlite",
        val hint: String = "",
        val role: String,
        val section: ModuleGroupKind,
        val reader: Boolean,
    )

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val cases = listOf(
            // Core readers.
            Case("qbank", listOf("Questions", "Answers", "Subjects"), role = "qbank", section = ModuleGroupKind.QUIZ_BANKS, reader = true),
            Case("flashcards", listOf("Cards"), role = "flashcard", section = ModuleGroupKind.QUIZ_BANKS, reader = true),
            Case("question-deck", listOf("Questions"), role = "flashcard", section = ModuleGroupKind.QUIZ_BANKS, reader = true),
            Case("uptodate", listOf("TOC", "Docs", "graphics"), path = "data/utd/main.sqlite", role = "uptodate", section = ModuleGroupKind.LIBRARIES, reader = true),
            Case("article", listOf("TOC", "Docs"), path = "data/library/a.sqlite", role = "article", section = ModuleGroupKind.LIBRARIES, reader = true),
            // Inventory: ref-lexi lexidocs with a chapter table (document + field + view).
            Case("ref-lexi-chapter", listOf("chapter", "document", "field", "view"), path = "data/ref-lexi/lexi.sqlite", role = "lexi-drugs", section = ModuleGroupKind.DRUGS, reader = true),
            // Inventory: MKSAP19 Docs-only compat store (no TOC, no Questions). Recognised and routed
            // to Libraries, but honestly NOT reader-badged until a flat-document reader exists.
            Case("mksap-docs-only", listOf("Docs"), path = "data/ref-mksap/mksap.sqlite", role = "article-compat", section = ModuleGroupKind.LIBRARIES, reader = false),
            // Inventory: drug references.
            Case("ref-sanford", listOf("sanford_topics", "sanford_fts", "search_base", "spell"), path = "data/ref-sanford/s.sqlite", role = "drugs", section = ModuleGroupKind.DRUGS, reader = true),
            Case("ref-openfda", listOf("openfda_labels"), path = "data/ref-openfda/fda.sqlite", role = "drugs", section = ModuleGroupKind.DRUGS, reader = true),
            Case("ref-drugs", listOf("drugs", "drug_dosing_rules") + (1..39).map { "extra_table_$it" }, path = "data/ref-drugs/drugs.sqlite", role = "drugs", section = ModuleGroupKind.DRUGS, reader = true),
            // Inventory: clinical DDx and readers.
            Case("ref-uptodate-ddx", listOf("ddx", "diagnoses", "ddx_topics", "ddx_differentials", "ddx_fts"), path = "data/ref-uptodate-ddx/d.sqlite", role = "ddx", section = ModuleGroupKind.LIBRARIES, reader = true),
            Case("visualdx", listOf("conditions", "images"), path = "data/visualdx/v.sqlite", role = "visualdx", section = ModuleGroupKind.LIBRARIES, reader = true),
            Case("topics", listOf("topics", "topic_asset"), path = "data/topics/t.sqlite", role = "topics", section = ModuleGroupKind.LIBRARIES, reader = true),
            Case("glossary", listOf("glossary", "glossary_fts"), path = "data/glossary/g.sqlite", role = "glossary", section = ModuleGroupKind.GLOSSARY, reader = true),
            Case("diseases", listOf("diseases", "aliases", "disease_algorithms"), path = "data/cliniccons/d.sqlite", role = "disease", section = ModuleGroupKind.REFERENCE, reader = true),
            // Inventory: hidden search feeds (all non-reader).
            Case("idx-rxnorm", listOf("rxn_concepts", "brand_map", "ndc", "atc", "synonyms_fts"), path = "data/idx-rxnorm/r.sqlite", role = "rxn-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("idx-umls", listOf("umls_concepts", "umls_terms", "umls_codes", "umls_definitions", "umls_relations", "hpo_terms", "semantic_types", "sources"), path = "data/idx-umls/u.sqlite", role = "umls-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("idx-umls-lite", listOf("umls_concepts", "umls_terms"), path = "data/idx-umls-lite/u.sqlite", role = "umls-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("idx-book-chapters", listOf("books", "headings", "heading_fts"), path = "data/idx-book-chapters/b.sqlite", role = "book-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("idx-firstaid", listOf("firstaid_regions", "firstaid_fts"), path = "data/idx-firstaid/f.sqlite", role = "firstaid-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("ref-concepts", listOf("concept_links", "content_concepts", "paragraph_concepts", "reference_entities", "reference_lookup"), path = "data/ref-concepts/c.sqlite", role = "concept-graph", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("utd-aux-query", listOf("query", "query_topic", "replac", "topic", "v"), path = "data/ref-uptodate/aux.sqlite", role = "uptodate-aux", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("utd-aux-pathway", listOf("pathway_graph", "pathways", "specialties"), path = "data/ref-uptodate/pathways.sqlite", role = "uptodate-aux", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            Case("global-search-index", listOf("entries", "entries_fts"), path = "data/idx-global/g.sqlite", role = "search-index", section = ModuleGroupKind.SEARCH_FEEDS, reader = false),
            // Tool/media assets DB shape (tool packs themselves are media-only, zero DBs).
            Case("tool-assets", listOf("assets", "models"), path = "data/tool-anatomy/a.sqlite", role = "tools", section = ModuleGroupKind.TOOLS, reader = true),
        )

        cases.forEach { c ->
            val sig = detectSchema(c.tables, c.path, c.hint)
            check("${c.label} role", sig?.role == c.role, "got ${sig?.role ?: "none"}")
            check("${c.label} section ${c.section.title}", sig?.section == c.section, "got ${sig?.section?.title ?: "none"}")
            check("${c.label} reader=${c.reader}", sig?.isReader == c.reader, "got ${sig?.isReader}")
            check("${c.label} version non-blank", sig?.version?.isNotBlank() == true, "got ${sig?.version}")
        }

        // Ordering: an idx-rxnorm search graph must never be claimed by the generic drug row.
        val rxn = detectSchema(listOf("rxn_concepts", "synonyms_fts"), "data/idx-rxnorm/r.sqlite")
        check("idx-rxnorm is hidden feed, not Drugs", rxn?.section == ModuleGroupKind.SEARCH_FEEDS && !rxn.isReader)

        // Unknown-but-valid structures stay unrecognised (metadata-only, never a reader).
        check("unknown structure returns null", detectSchema(listOf("Facts", "Notes"), "data/misc/x.sqlite") == null)

        // Every reader role round-trips from import capabilities back to its section.
        SCHEMA_SIGNATURES.filter { it.isReader }.distinctBy { it.role }.forEach { sig ->
            check("import role '${sig.role}' → ${sig.section?.title}", schemaSectionForHint(sig.role) == sig.section)
        }
        // Import type-hint aliases resolve to the same section.
        listOf("lexidocs.v1" to ModuleGroupKind.DRUGS, "search-index" to ModuleGroupKind.SEARCH_FEEDS,
            "flashcards" to ModuleGroupKind.QUIZ_BANKS, "article" to ModuleGroupKind.LIBRARIES,
            "uptodate" to ModuleGroupKind.LIBRARIES, "tool" to ModuleGroupKind.TOOLS,
        ).forEach { (hint, section) ->
            check("type hint '$hint' → ${section.title}", schemaSectionForHint(hint) == section)
        }

        val header = if (failures == 0) "SchemaRegistry OK · $checks checks"
        else "SchemaRegistry FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
