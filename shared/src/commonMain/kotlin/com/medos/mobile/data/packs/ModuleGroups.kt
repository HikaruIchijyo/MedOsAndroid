package com.medos.mobile.data.packs

import com.medos.mobile.data.GenericDbRef
import com.medos.mobile.data.detectSchema
import com.medos.mobile.data.schemaSectionForHint

/**
 * Coarse, user-facing grouping of the content already installed on this device. A raw PC archive
 * ships dozens of loose SQLite files; [classify] folds them into a handful of containers the user
 * thinks in, and separates the internal search feeds from the modules that are meant to be opened.
 *
 * This file is deliberately pure: it reads only the two snapshots handed to [classify], has no
 * Compose imports, does no disk I/O and never writes app/settings/import state. It is shared by the
 * phone and desktop UIs so both report the same module count. Installed packs are grouped by their
 * manifest evidence; each generic DB is routed separately by its own table/path evidence (qbank,
 * drug, library, glossary, tool), so DBs are not all lumped into Reference & Data.
 */
enum class ModuleGroupKind(val title: String) {
    QUIZ_BANKS("Question Banks"),
    LIBRARIES("Libraries & Reading"),
    DRUGS("Drugs"),
    TOOLS("Tools"),
    GLOSSARY("Glossary"),
    REFERENCE("Reference & Data"),
    OTHER("Other modules"),
    SEARCH_FEEDS("Search data"),
}

/** One visible container (or the single hidden search-feed container). */
data class ModuleGroup(
    val kind: ModuleGroupKind,
    val packs: List<InstalledPack> = emptyList(),
    val dbs: List<GenericDbRef> = emptyList(),
) {
    val count: Int get() = packs.size + dbs.size
    val bytes: Long get() = packs.sumOf { it.bytesOnDisk } + dbs.sumOf { it.bytes }
}

/**
 * [groups] are the visible main modules (5–8 expected); [hidden] holds search-only feeds.
 *
 * Search feeds are hidden from tiles ONLY. `indexes()`, `search()`, `searchSourceHealth()` and
 * `RepoData.localSearchHits()` keep reading the same databases, and import/integrity counts
 * (`ImportController.found`, `JvmPacks.pending()`, `DataStatus`) are unchanged. Nothing is deleted,
 * moved or re-split, and no `data:`/`table:`/`file:` route is introduced.
 */
data class ModuleIndex(
    val groups: List<ModuleGroup>,
    val hidden: List<ModuleGroup>,
) {
    val mainModuleCount: Int get() = groups.size
}

// Token vocabulary comes from JvmPacks.detectSchemaKind() and ResourceManifestV3.type/capabilities,
// plus the entry-path tokens used there. It may be extended from the Data Integrity report —
// never from hardcoded zip names. Vendor/family/subject strings are only read, never rewritten.
private val SEARCH_TOKENS = setOf("search-index", "searchindex", "search", "index")
// Broad search/index hints are a last-resort fallback only; definitive table/path evidence decides
// hiding, and real reader evidence in the rules below always wins over a generic hint.
private val QUIZ_TOKENS = setOf("qbank", "flashcard", "flashcards")
// lexicomp/drug tokens are drug references, not reading material; they now route to DRUGS.
private val LIBRARY_TOKENS = setOf(
    "article", "uptodate", "library", "book", "books", "reference",
)
private val TOOL_TOKENS = setOf("tool", "model", "anatomy", "3d")
// A generic DB has only table/path evidence: route each one to the section it actually backs.
private val DRUG_TOKENS = setOf(
    "lexi", "lexidocs", "drug", "drugs", "sanford", "openfda",
    "rxnorm", "formulary", "martindale", "trissel",
)
private val DRUG_TABLES = setOf(
    "document", "field", "drugs", "drug_dosing_rules", "openfda_labels", "rxnorm_labels",
)
private val LIBRARY_DB_TOKENS = setOf(
    "library", "book", "article", "uptodate", "utd", "clinical", "firstaid", "ddx",
)
private val LIBRARY_TABLES = setOf("ddx", "topics", "topic_asset")
private val GLOSSARY_TOKENS = setOf("glossary", "abbreviation", "definition")
private val GLOSSARY_TABLES = setOf("glossary", "glossary_fts")
private val DISEASE_TABLES = setOf("diseases", "aliases", "disease_algorithms")
private val TOOL_DB_TOKENS = setOf("tool", "model", "anatomy", "3d", "assets")
// Data Integrity report: every confirmed internal feed path carries `idx-` (idx-global-search,
// idx-book-chapters, idx-firstaid, idx-rxnorm, idx-umls-lite, idx-umls) or a search token;
// ref-concepts is identified by its concept-graph tables instead.
private val SEARCH_PATH_TOKENS = listOf(
    "idx-", "idx/", "global_search", "searchindex", "content_concepts", "concept_links",
)
private val SEARCH_TABLES = setOf(
    "entries", "entries_fts", "global_search", "searchindex", "idx_global",
    "concept_links", "content_concepts", "entities",
)
private val CONCEPT_GRAPH_TABLES = setOf("concept_links", "content_concepts", "entities")
private val MEDIA_MODEL_EXT = setOf(
    "glb", "gltf", "obj", "stl", "fbx",
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg",
    "mp3", "m4a", "aac", "ogg", "wav", "opus", "mp4", "mkv", "webm", "mov",
)
// Mirrors SqliteMedRepository.isInternalTable(): SQLite bookkeeping and FTS shadow tables.
private val FTS_SHADOW_SUFFIXES = listOf("_data", "_idx", "_content", "_docsize", "_config", "_segments", "_segdir", "_stat")

/** Split capability/type/path strings into lowercase tokens so compound values still match. */
private fun tokenize(vararg values: String?): Set<String> {
    val out = LinkedHashSet<String>()
    values.forEach { raw ->
        val v = raw?.trim()?.lowercase() ?: return@forEach
        if (v.isBlank()) return@forEach
        out += v
        v.split(Regex("[./_\\-\\s]+")).filter { it.isNotBlank() }.forEach { out += it }
    }
    return out
}

/** Pack capabilities plus type; compound values like `search-index.v1` still match. */
private fun tokens(m: PackManifest): Set<String> = tokenize(*(m.capabilities + m.type).toTypedArray())

/** A generic DB is identified only by its own metadata, never by a filename whitelist. */
private fun dbTokens(db: GenericDbRef): Set<String> = tokenize(db.packId, db.packTitle, db.relPath)

private fun hasAny(hay: Set<String>, vocabulary: Set<String>) = hay.any { it in vocabulary }

private fun hasAnyTable(names: Set<String>, vocabulary: Set<String>) = names.any { it in vocabulary }

private fun tableNames(m: PackManifest): Set<String> =
    m.tables.values.flatten().map { it.name.lowercase() }.toSet()

private fun isInternalTable(name: String): Boolean {
    val n = name.lowercase()
    return n.startsWith("sqlite_") || FTS_SHADOW_SUFFIXES.any { n.endsWith(it) }
}

/** True only when every table is a search index / concept graph (or FTS shadow), never a reader. */
private fun isSearchOnlyTables(names: Set<String>): Boolean =
    names.isNotEmpty() && (names.all { it in SEARCH_TABLES || isInternalTable(it) } || isConceptGraph(names))

/** ref-concepts: a concept graph with no reader screen, evidenced by 2+ of its graph tables. */
private fun isConceptGraph(names: Set<String>): Boolean = names.count { it in CONCEPT_GRAPH_TABLES } >= 2

private fun hasTables(names: Set<String>, vararg wanted: String) = wanted.all { it in names }

/** Strong feed-path evidence only: bare `search`/`index` hints are deliberately excluded. */
private fun hasStrongSearchPath(value: String): Boolean =
    SEARCH_PATH_TOKENS.any { it in value.lowercase() }

/** Definitive feed evidence: search/concept tables or a strong path, never a generic hint. */
private fun isDefinitelySearchOnly(tableNames: Set<String>, paths: List<String>): Boolean =
    isSearchOnlyTables(tableNames) || paths.any(::hasStrongSearchPath)

private fun hasSearchPath(m: PackManifest): Boolean =
    m.entries.any { hasStrongSearchPath(it.path) } ||
        m.databasePaths.any(::hasStrongSearchPath) ||
        m.tables.keys.any(::hasStrongSearchPath)

/** First match wins: definitive feed evidence hides; broad hints are only a last resort. */
private fun kindOf(pack: InstalledPack): ModuleGroupKind {
    val m = pack.manifest
    val tok = tokens(m)
    val tables = tableNames(m)
    val family = ModuleFamily.ofPack(pack.id, pack.title, m.source)

    // 1. Hide only on definitive table/path evidence — a broad hint alone never hides a module.
    if (isSearchOnlyTables(tables) || hasSearchPath(m)) return ModuleGroupKind.SEARCH_FEEDS

    // Import-time roles are read back from the same registry. A hint-only search section is ignored
    // here; only the definitive evidence above may hide a pack from the visible tiles.
    val registrySection = (m.capabilities + m.type)
        .firstNotNullOfOrNull { schemaSectionForHint(it) }
        ?.takeUnless { it == ModuleGroupKind.SEARCH_FEEDS }
    if (registrySection != null) return registrySection

    // 2. Question banks.
    if (family == ModuleFamily.QBANK || hasAny(tok, QUIZ_TOKENS) || hasTables(tables, "questions", "answers"))
        return ModuleGroupKind.QUIZ_BANKS

    // 3. Drug references co-locate with their DBs under Drugs, not Libraries.
    if (family == ModuleFamily.DRUGS || hasAny(tok, DRUG_TOKENS) ||
        hasAnyTable(tables, DRUG_TABLES) || tables.any { it.startsWith("sanford_") }
    ) return ModuleGroupKind.DRUGS

    // 4. Libraries, readers and clinical DDx.
    if (family == ModuleFamily.UPTODATE || family == ModuleFamily.LIBRARY ||
        hasAny(tok, LIBRARY_TOKENS) || hasTables(tables, "toc", "docs")
    ) return ModuleGroupKind.LIBRARIES

    // 5. Vendor/content-type tools and no-database media/model packs.
    val mediaOnly = m.entries.isNotEmpty() && m.databasePaths.isEmpty() &&
        m.entries.all { it.path.substringAfterLast('.', "").lowercase() in MEDIA_MODEL_EXT }
    if (hasAny(tok, TOOL_TOKENS) || mediaOnly) return ModuleGroupKind.TOOLS

    // 6. A DB-backed pack with no more specific evidence is reference data, not a hidden feed.
    if (m.databasePaths.isNotEmpty() || tables.isNotEmpty()) return ModuleGroupKind.REFERENCE

    // 7. Last resort: broad search/index hints with no reader or database evidence are feeds.
    if (hasAny(tok, SEARCH_TOKENS)) return ModuleGroupKind.SEARCH_FEEDS

    // 8. Genuinely unclassified.
    return ModuleGroupKind.OTHER
}

private fun dbIsSearchOnly(db: GenericDbRef): Boolean {
    val names = db.tables.map { it.name.lowercase() }.toSet()
    return isDefinitelySearchOnly(names, listOf(db.relPath))
}

/**
 * Route one generic DB by its own table/path evidence, first match wins. Reads only metadata that
 * is already in memory — no disk I/O, no filename whitelist, no state writes. Search feeds are
 * still gated out first, so `search()` and `indexes()` remain their only consumer.
 */
private fun kindOfDb(db: GenericDbRef): ModuleGroupKind {
    if (dbIsSearchOnly(db)) return ModuleGroupKind.SEARCH_FEEDS

    val names = db.tables.map { it.name.lowercase() }.toSet()
    val tok = dbTokens(db)
    val family = ModuleFamily.ofPath(db.relPath)
    // The registry is the single source of truth. Table/path evidence wins first; a section found
    // only from the import hint (e.g. schemaKind="search-index") never hides a normal DB.
    val evidence = db.relPath + " " + db.packId + " " + db.packTitle
    detectSchema(names, db.relPath)?.section?.let { return it }
    detectSchema(names, evidence, db.schemaKind)?.section
        ?.takeUnless { it == ModuleGroupKind.SEARCH_FEEDS }
        ?.let { return it }

    // Question banks.
    if (hasTables(names, "questions", "answers") || hasAny(tok, QUIZ_TOKENS) ||
        family == ModuleFamily.QBANK
    ) return ModuleGroupKind.QUIZ_BANKS

    // Drug references: Lexicomp documents, dosing rules, Sanford, openFDA, RxNorm.
    if (hasAnyTable(names, DRUG_TABLES) || names.any { it.startsWith("sanford_") } ||
        hasAny(tok, DRUG_TOKENS) || family == ModuleFamily.DRUGS
    ) return ModuleGroupKind.DRUGS

    // Glossary is more specific than the LIBRARY family fallback (ModuleFamilies maps glossary
    // paths to LIBRARY), so it is checked first.
    if (hasAnyTable(names, GLOSSARY_TABLES) || hasAny(tok, GLOSSARY_TOKENS))
        return ModuleGroupKind.GLOSSARY

    // Diseases live in the shared clinical snapshot, not a separate store. Check them ahead of the
    // family fallback (ModuleFamilies maps cliniccons to LIBRARY) so they stay in Reference.
    if (hasAnyTable(names, DISEASE_TABLES)) return ModuleGroupKind.REFERENCE

    // Readers and reading/clinical content.
    if (hasTables(names, "toc", "docs") || hasAnyTable(names, LIBRARY_TABLES) ||
        names.any { it.startsWith("ddx_") } || hasAny(tok, LIBRARY_DB_TOKENS) ||
        family == ModuleFamily.LIBRARY || family == ModuleFamily.UPTODATE
    ) return ModuleGroupKind.LIBRARIES

    // Vendor/model/asset tooling.
    if (hasAny(tok, TOOL_DB_TOKENS) || "tool" in tok || "anatomy" in tok)
        return ModuleGroupKind.TOOLS

    // Unrecognized DBs stay reference data, with their own titles untouched.
    return ModuleGroupKind.REFERENCE
}

/**
 * Build the module index from two in-memory snapshots. Every input lands in exactly one bucket, so
 * `groups + hidden` always covers all packs and DBs; order within a bucket follows the input order.
 * With no inputs it returns empty lists — no placeholder or fabricated module is ever created.
 */
fun classify(installed: List<InstalledPack>, genericDbs: List<GenericDbRef>): ModuleIndex {
    val packBuckets = LinkedHashMap<ModuleGroupKind, MutableList<InstalledPack>>()
    val dbBuckets = LinkedHashMap<ModuleGroupKind, MutableList<GenericDbRef>>()
    fun packs(kind: ModuleGroupKind) = packBuckets.getOrPut(kind) { ArrayList() }
    fun dbs(kind: ModuleGroupKind) = dbBuckets.getOrPut(kind) { ArrayList() }

    installed.forEach { packs(kindOf(it)).add(it) }
    genericDbs.forEach { dbs(kindOfDb(it)).add(it) }

    val visibleKinds = listOf(
        ModuleGroupKind.QUIZ_BANKS,
        ModuleGroupKind.LIBRARIES,
        ModuleGroupKind.DRUGS,
        ModuleGroupKind.TOOLS,
        ModuleGroupKind.GLOSSARY,
        ModuleGroupKind.REFERENCE,
        ModuleGroupKind.OTHER,
    )
    val groups = visibleKinds.mapNotNull { kind ->
        val p = packBuckets[kind].orEmpty()
        val d = dbBuckets[kind].orEmpty()
        if (p.isEmpty() && d.isEmpty()) null else ModuleGroup(kind, p, d)
    }

    val hiddenPacks = packBuckets[ModuleGroupKind.SEARCH_FEEDS].orEmpty()
    val hiddenDbs = dbBuckets[ModuleGroupKind.SEARCH_FEEDS].orEmpty()
    val hidden = if (hiddenPacks.isEmpty() && hiddenDbs.isEmpty()) emptyList()
    else listOf(ModuleGroup(ModuleGroupKind.SEARCH_FEEDS, hiddenPacks, hiddenDbs))

    return ModuleIndex(groups, hidden)
}
