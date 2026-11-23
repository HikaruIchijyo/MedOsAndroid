package com.medos.mobile.data.packs

import com.medos.mobile.data.GenericDbRef

/**
 * Coarse, user-facing grouping of the content already installed on this device. A raw PC archive
 * ships dozens of loose SQLite files; [classify] folds them into a handful of containers the user
 * thinks in, and separates the internal search feeds from the modules that are meant to be opened.
 *
 * This file is deliberately pure: it reads only the two snapshots handed to [classify], has no
 * Compose imports, does no disk I/O and never writes app/settings/import state. It is shared by the
 * phone and desktop UIs so both report the same module count.
 */
enum class ModuleGroupKind(val title: String) {
    QUIZ_BANKS("Question Banks"),
    LIBRARIES("Libraries & Reading"),
    TOOLS("Tools"),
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
// Reader/tool capabilities win over a search token so a searchable bank stays a visible module.
// The four generic-DB-only user-facing references (tool-ao, ref-uptodate-ddx, ref-sanford,
// ref-openfda) carry no search token at all, so dbIsSearchOnly() below keeps them visible too.
private val READER_TOKENS = setOf(
    "qbank", "article", "uptodate", "drugs", "glossary", "disease",
    "tool", "anatomy", "visualdx", "ddx", "lexi-drugs",
)
private val QUIZ_TOKENS = setOf("qbank", "flashcard", "flashcards")
private val LIBRARY_TOKENS = setOf("article", "uptodate", "lexi-drugs", "drugs")
private val TOOL_TOKENS = setOf("tool", "model", "anatomy", "3d")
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

/** Capabilities plus type, split on separators so compound values like `search-index.v1` still match. */
private fun tokens(m: PackManifest): Set<String> {
    val out = LinkedHashSet<String>()
    (m.capabilities + m.type).forEach { raw ->
        val v = raw.trim().lowercase()
        if (v.isBlank()) return@forEach
        out += v
        v.split('.', '-', '_').filter { it.isNotBlank() }.forEach { out += it }
    }
    return out
}

private fun hasAny(hay: Set<String>, vocabulary: Set<String>) = hay.any { it in vocabulary }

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

private fun hasSearchPath(m: PackManifest): Boolean =
    m.entries.any { e -> SEARCH_PATH_TOKENS.any { it in e.path.lowercase() } }

/** First match wins; reader capabilities beat the search tokens so a searchable bank stays visible. */
private fun kindOf(pack: InstalledPack): ModuleGroupKind {
    val m = pack.manifest
    val tok = tokens(m)
    val tables = tableNames(m)
    val family = ModuleFamily.ofPack(pack.id, pack.title, m.source)

    // 1. Search-only feeds are hidden from tiles, unless the pack is also a reader module.
    val searchCandidate = hasAny(tok, SEARCH_TOKENS) || isSearchOnlyTables(tables) || hasSearchPath(m)
    if (searchCandidate && !hasAny(tok, READER_TOKENS)) return ModuleGroupKind.SEARCH_FEEDS

    // 2. Question banks.
    if (family == ModuleFamily.QBANK || hasAny(tok, QUIZ_TOKENS) || hasTables(tables, "questions", "answers"))
        return ModuleGroupKind.QUIZ_BANKS

    // 3. Libraries, readers and drug references.
    if (family == ModuleFamily.UPTODATE || family == ModuleFamily.LIBRARY || family == ModuleFamily.DRUGS ||
        hasAny(tok, LIBRARY_TOKENS) || hasTables(tables, "toc", "docs")
    ) return ModuleGroupKind.LIBRARIES

    // 4. Vendor/content-type tools and no-database media/model packs.
    val mediaOnly = m.entries.isNotEmpty() && m.databasePaths.isEmpty() &&
        m.entries.all { it.path.substringAfterLast('.', "").lowercase() in MEDIA_MODEL_EXT }
    if (hasAny(tok, TOOL_TOKENS) || mediaOnly) return ModuleGroupKind.TOOLS

    // 5. Everything with a database is reference data; the rest is genuinely unclassified.
    return if (m.databasePaths.isNotEmpty() || tables.isNotEmpty())
        ModuleGroupKind.REFERENCE else ModuleGroupKind.OTHER
}

private fun dbIsSearchOnly(db: GenericDbRef): Boolean {
    val names = db.tables.map { it.name.lowercase() }.toSet()
    val path = db.relPath.lowercase()
    return isSearchOnlyTables(names) || SEARCH_PATH_TOKENS.any { it in path }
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
    genericDbs.forEach { dbs(if (dbIsSearchOnly(it)) ModuleGroupKind.SEARCH_FEEDS else ModuleGroupKind.REFERENCE).add(it) }

    val visibleKinds = listOf(
        ModuleGroupKind.QUIZ_BANKS,
        ModuleGroupKind.LIBRARIES,
        ModuleGroupKind.TOOLS,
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
