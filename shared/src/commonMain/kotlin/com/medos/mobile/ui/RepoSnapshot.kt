package com.medos.mobile.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The compact copy of the content lists that the app paints with on the next start.
 *
 * Reading the packs takes seconds on a large library (manifests, tens of thousands of titles), so
 * the last successful snapshot is written next to them and read first: the first screen shows the
 * real titles at once, then the live reads replace it. It only ever holds what the lists need —
 * document titles, question-bank names, subject counts — never article bodies or dosing rules.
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
)

@Serializable
data class RepoSnapshot(
    val version: Int = VERSION,
    val documents: List<SnapshotDocument> = emptyList(),
    val banks: List<SnapshotBank> = emptyList(),
    val glossaryCount: Int = 0,
) {
    companion object {
        /** Bump when the shape below changes, so an old file is ignored instead of misread. */
        const val VERSION = 2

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
