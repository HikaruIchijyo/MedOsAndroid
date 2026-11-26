package com.medos.mobile.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The compact copy of the content lists that the app paints with on the next start.
 *
 * Reading the packs takes seconds on a large library (manifests, tens of thousands of titles), so
 * the last successful snapshot is written next to them and read first. A v3 snapshot also carries
 * the installed-pack fingerprint: only a **complete, matching** one may skip the live reads and
 * paint Clinical/Drugs too. It holds display identities only — never article bodies, dosing rules,
 * interactions or any fabricated content.
 */
@Serializable
data class SnapshotDocument(val id: String, val title: String, val subtitle: String)

@Serializable
data class SnapshotSubject(
    val id: Int, val name: String, val sourceCount: Int, val questionCount: Int, val bankId: Int = 0,
)

@Serializable
data class SnapshotSystem(val id: Int, val name: String, val questionCount: Int)

@Serializable
data class SnapshotBank(
    val id: Int,
    val name: String,
    val packId: String,
    val questionCount: Int,
    val subjects: List<SnapshotSubject> = emptyList(),
    val systems: List<SnapshotSystem> = emptyList(),
    val family: String = "",
    val iconPath: String? = null,
    /** Pack-relative database path and path-derived token keep recents resolvable after a cache paint. */
    val rel: String = "",
    val subjectToken: String = "",
    /** Pack origin: `first_party` or `imported`; old cache files migrate it on paint. */
    val origin: String = "",
    /** Legacy cache flag, kept so older snapshots still decode; lanes read [origin]. */
    val external: Boolean = false,
    /** Source database identity/title; old cache files leave them blank until a live read paints them. */
    val sourceId: String = "",
    val sourceTitle: String = "",
)

/** Display identity of one Clinical row. The reader still fetches its body from the live repository. */
@Serializable
data class SnapshotArticle(
    val id: String = "",
    val sourceKey: String = "",
    val sourceLabel: String = "",
    val sourceShortLabel: String = "",
    val sourceVisibleTab: Boolean = true,
    val system: String = "",
    val title: String = "",
    val subtitle: String = "",
    val route: String = "",
)

/** Display identity of one drug. Rules/renal/interactions are deliberately NOT cached. */
@Serializable
data class SnapshotDrug(
    val drugId: Int = 0,
    val name: String = "",
    val drugClass: String = "",
    val source: String = "",
)

/**
 * Display evidence for one installed SQLite file, cached so DDx/Pathways/Tools/Sanford tiles can be
 * derived on first paint without reopening any database. Table row counts are display estimates
 * only and never feed dosing.
 */
@Serializable
data class SnapshotGenericDb(
    val packId: String = "",
    val packTitle: String = "",
    val relPath: String = "",
    val bytes: Long = 0L,
    val tables: List<String> = emptyList(),
    val knownSchema: Boolean = false,
    val schemaKind: String = "",
)

/**
 * The full set of display identities the tiles need before any clinical load: documents, banks,
 * article/drug identities, the glossary count and generic-database evidence. This is the in-memory
 * contract the UI paints from; the disk layer may split it into separate files (see the JVM cache).
 */
typealias RepoIdentities = RepoSnapshot

@Serializable
data class RepoSnapshot(
    val version: Int = VERSION,
    val documents: List<SnapshotDocument> = emptyList(),
    val banks: List<SnapshotBank> = emptyList(),
    val glossaryCount: Int = 0,
    val articles: List<SnapshotArticle> = emptyList(),
    val drugs: List<SnapshotDrug> = emptyList(),
    /** Generic-database display evidence, so DB-gated tiles paint before the index phase lands. */
    val genericDbs: List<SnapshotGenericDb> = emptyList(),
    /** false on every older file and on a partial write: such a cache may paint, but never skip live. */
    val complete: Boolean = false,
    /** Sorted id + version + zipSha256 of the installed packs this snapshot was read from. */
    val packFingerprint: String = "",
    /**
     * Fingerprint of just the packs that feed each display section. On a pack change, only the
     * sections whose fingerprint actually moved are re-read; the rest are reused from this cache.
     * Additive and display-only: it never carries a dose, a body or a fabricated value.
     */
    val sectionFingerprints: Map<String, String> = emptyMap(),
) {
    companion object {
        /**
         * Bump when the shape or its meaning changes, so an old file is ignored instead of misread.
         * v3 adds display-only article/drug identities, the completeness flag and the installed-pack
         * fingerprint: a cached paint never stands in for live dosing data unless all three match.
         * v3.1 adds cached generic-database evidence and v3.2 per-section fingerprints; both are
         * additive, so an older file still decodes and simply forces a full refresh once.
         */
        const val VERSION = 3

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

/** Reads and writes [RepoSnapshot] in the packs folder (`<root>/.cache/`); failures are ignored. */
interface RepoSnapshotCache {
    fun read(): RepoSnapshot?
    fun write(snapshot: RepoSnapshot)
}

/** One cache per packs root; both Android and the desktop JVM use the file implementation. */
expect fun repoSnapshotCache(root: String): RepoSnapshotCache
