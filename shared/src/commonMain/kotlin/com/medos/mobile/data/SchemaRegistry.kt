package com.medos.mobile.data

import com.medos.mobile.data.packs.ModuleGroupKind

/**
 * One ordered, pure vocabulary for the database shapes the app can recognise. Import-time role
 * detection, the runtime "reader available" check and main-module grouping all read this table, so
 * a DB cannot be `lexidocs.v1` at import yet unknown or mis-grouped after install.
 *
 * Rows are ordered specific before generic; [detectSchema] resolves by table evidence first, then
 * import role/hint, then path token. Evidence is only table names, the pack-relative path and a type
 * hint — metadata already in memory. No disk I/O, no filename whitelist, no state writes, no bundled
 * or fabricated data. An unrecognised but valid database simply returns null and keeps its honest
 * metadata-only screen.
 */
data class SchemaSignature(
    val role: String,
    val version: String,
    /** The section that owns this shape's reader; null for an unknown/generic shape. */
    val section: ModuleGroupKind?,
    val requiredTables: Set<String> = emptySet(),
    val anyTables: Set<String> = emptySet(),
    val pathTokens: Set<String> = emptySet(),
    val hintTokens: Set<String> = emptySet(),
    /** True for a concept graph: 2+ of its identified graph tables, with no reader screen. */
    val conceptGraph: Boolean = false,
    /**
     * Rare override for a shape that has an owning section but no reader yet (e.g. Docs-only
     * compat content without a TOC): keep it routed correctly and non-badged until a reader lands.
     */
    val readerOverride: Boolean? = null,
) {
    /** Table evidence (optionally refined by a path token for rows with required tables). */
    fun matchesTables(names: Set<String>, path: String): Boolean {
        if (conceptGraph) return CONCEPT_GRAPH_TABLES.count { it in names } >= 2
        if (requiredTables.isEmpty() && anyTables.isEmpty()) return false
        if (!requiredTables.all { it in names }) return false
        if (anyTables.isEmpty() && pathTokens.isEmpty()) return true
        return anyTables.any { it in names } || pathTokens.any { it in path }
    }

    /** Exact import role or one of its type-hint aliases. */
    fun matchesHint(hint: String): Boolean =
        hint.isNotBlank() && (hint == role || hintTokens.any { hint == it })

    /** Search feeds and internal aux are hidden from tiles and are never badged as a reader. */
    val isReader: Boolean get() = readerOverride ?: (section != null && section != ModuleGroupKind.SEARCH_FEEDS)
}

private val CONCEPT_GRAPH_TABLES = setOf(
    "concept_links", "content_concepts", "entities",
    "paragraph_concepts", "reference_entities", "reference_lookup",
)

/**
 * Specific shapes first: hidden search feeds are listed before the generic drug/reader rows so an
 * `idx-rxnorm` graph cannot be claimed by the `drugs` row's path token, and a Lexicomp document
 * store wins over a generic drug row. Newly discovered shapes are added as rows only — no UI or
 * classifier structure changes. Roles/versions match the existing import vocabulary byte-for-byte.
 */
val SCHEMA_SIGNATURES: List<SchemaSignature> = listOf(
    // ── Question banks & flashcards ────────────────────────────────────────────────────────────
    SchemaSignature(
        "flashcard", "flashcard.v1", ModuleGroupKind.QUIZ_BANKS,
        anyTables = setOf("cards", "flashcards"),
        hintTokens = setOf("flashcard", "flashcards"),
    ),
    SchemaSignature(
        "qbank", "qbank.v1", ModuleGroupKind.QUIZ_BANKS,
        requiredTables = setOf("questions", "answers"),
        hintTokens = setOf("qbank"),
    ),
    // A question-shaped deck with no separate Answers table is a flashcard set; it must follow
    // qbank so a real Q-Bank is never demoted.
    SchemaSignature(
        "flashcard", "flashcard.v1", ModuleGroupKind.QUIZ_BANKS,
        anyTables = setOf("questions"),
    ),

    // ── Readers (docs+toc and docs-only compat) ────────────────────────────────────────────────
    SchemaSignature(
        "uptodate", "uptodate.v1", ModuleGroupKind.LIBRARIES,
        requiredTables = setOf("docs", "toc"), anyTables = setOf("graphics"),
        pathTokens = setOf("utd", "uptodate"),
        hintTokens = setOf("uptodate"),
    ),
    SchemaSignature(
        "article", "article.v1", ModuleGroupKind.LIBRARIES,
        requiredTables = setOf("docs", "toc"),
        hintTokens = setOf("article"),
    ),
    // MKSAP19-style compat store: Docs(docName,title,content) with NO toc and NO questions. This is
    // real, readable article-like content; accept the `docs` table alone rather than drop it to
    // generic-only. No TOC is fabricated — the article reader renders a flat document list.
    SchemaSignature(
        "article-compat", "article.compat.v1", ModuleGroupKind.LIBRARIES,
        requiredTables = setOf("docs"),
        hintTokens = setOf("article-compat"),
        readerOverride = false,
    ),

    // ── Hidden search feeds (before generic drug/reader rows) ──────────────────────────────────
    // idx-rxnorm: rxn_concepts/brand_map/ndc/atc/synonyms_fts — a search graph, NOT drug content.
    SchemaSignature(
        "rxn-index", "rxn-index.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf("rxn_concepts", "brand_map", "ndc", "atc", "synonyms_fts"),
        pathTokens = setOf("idx-rxnorm"),
    ),
    // idx-umls-lite / large / idx-umls: concept/term/graph tables — hidden.
    SchemaSignature(
        "umls-index", "umls-index.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf(
            "umls_concepts", "umls_terms", "umls_codes", "umls_definitions",
            "umls_relations", "semantic_types", "hpo_terms",
        ),
        pathTokens = setOf("idx-umls", "umls"),
    ),
    // idx-book-chapters: books/headings/heading_fts — hidden.
    SchemaSignature(
        "book-index", "book-index.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf("books", "headings", "heading_fts"),
        pathTokens = setOf("idx-book"),
    ),
    // idx-firstaid: firstaid_regions/firstaid_fts — hidden.
    SchemaSignature(
        "firstaid-index", "firstaid-index.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf("firstaid_regions", "firstaid_fts"),
        pathTokens = setOf("idx-firstaid"),
    ),
    // ref-concepts: concept_links/content_concepts/paragraph_concepts/reference_* — hidden.
    SchemaSignature(
        "concept-graph", "concept-graph.v1", ModuleGroupKind.SEARCH_FEEDS,
        conceptGraph = true,
    ),
    // UpToDate internal aux/graph DBs (query/topic/v, pathway_graph/pathways/specialties): no
    // reader screen, so keep them hidden and non-reader rather than claiming Libraries.
    SchemaSignature(
        "uptodate-aux", "uptodate-aux.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf(
            "query", "query_topic", "replac", "pathway_graph", "pathways", "specialties",
        ),
        pathTokens = setOf("pathway"),
    ),
    // Generic search index (idx-* / entries) — after the specific feeds above.
    SchemaSignature(
        "search-index", "search-index.v1", ModuleGroupKind.SEARCH_FEEDS,
        anyTables = setOf("entries", "entries_fts", "global_search", "searchindex"),
        pathTokens = setOf("idx-", "searchindex", "global_search"),
        hintTokens = setOf("search", "search-index", "searchindex", "index"),
    ),

    // ── Drug references ────────────────────────────────────────────────────────────────────────
    SchemaSignature(
        "lexi-drugs", "lexidocs.v1", ModuleGroupKind.DRUGS,
        requiredTables = setOf("document", "field"),
        pathTokens = setOf("lexi", "lexidocs"),
        hintTokens = setOf("lexi-drugs", "lexidocs", "lexidocs.v1"),
    ),
    SchemaSignature(
        "drugs", "drugs.v1", ModuleGroupKind.DRUGS,
        anyTables = setOf(
            "drugs", "drug_dosing_rules", "openfda_labels", "rxnorm_labels", "sanford_topics",
        ),
        pathTokens = setOf(
            "drug", "sanford", "openfda", "formulary", "martindale", "trissel",
        ),
        hintTokens = setOf("drugs", "drug", "drugs.v1"),
    ),

    // ── Other readers ──────────────────────────────────────────────────────────────────────────
    SchemaSignature(
        "ddx", "ddx.v1", ModuleGroupKind.LIBRARIES,
        anyTables = setOf("ddx", "ddx_topics", "ddx_differentials", "diagnoses"),
        pathTokens = setOf("ddx"),
        hintTokens = setOf("ddx"),
    ),
    SchemaSignature(
        "glossary", "glossary.v1", ModuleGroupKind.GLOSSARY,
        anyTables = setOf("glossary", "glossary_fts"),
        pathTokens = setOf("glossary"),
        hintTokens = setOf("glossary"),
    ),
    SchemaSignature(
        "disease", "disease.v1", ModuleGroupKind.REFERENCE,
        anyTables = setOf("diseases", "disease_algorithms"),
        hintTokens = setOf("disease", "diseases"),
    ),
    SchemaSignature(
        "visualdx", "visualdx.v1", ModuleGroupKind.LIBRARIES,
        requiredTables = setOf("conditions"), anyTables = setOf("images", "image"),
        pathTokens = setOf("visualdx"), hintTokens = setOf("visualdx"),
    ),
    SchemaSignature(
        "topics", "topics.v1", ModuleGroupKind.LIBRARIES,
        anyTables = setOf("topics", "topic_asset"),
        hintTokens = setOf("topics"),
    ),
    SchemaSignature(
        "tools", "tools.v1", ModuleGroupKind.TOOLS,
        anyTables = setOf("assets", "models"),
        pathTokens = setOf("tool", "model", "anatomy", "3d", "assets"),
        hintTokens = setOf("tool", "model", "anatomy"),
    ),
)

/**
 * First matching signature by table evidence, then import role/hint, then path; null for an
 * unknown-but-valid database. Callers pass lowercase-ready values; normalization happens here.
 */
fun detectSchema(tables: Collection<String>, path: String, hint: String = ""): SchemaSignature? {
    val names = tables.map { it.lowercase() }.toSet()
    val lowerPath = path.lowercase()
    val lowerHint = hint.trim().lowercase()
    return SCHEMA_SIGNATURES.firstOrNull { it.matchesTables(names, lowerPath) }
        ?: SCHEMA_SIGNATURES.firstOrNull { it.matchesHint(lowerHint) }
}

/** Import writes role strings into capabilities; read their section back from the same registry. */
fun schemaSectionForHint(hint: String): ModuleGroupKind? =
    detectSchema(emptySet(), "", hint)?.section
