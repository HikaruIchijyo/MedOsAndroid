package com.medos.mobile.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * Disk format for the identities half of the cache: the small set of display identities every tile
 * needs on first paint. Kept separate from the (heavier) clinical identities so a restart can read
 * and paint the shell without deserialising article/drug lists first.
 */
@Serializable
private data class RepoIdentitiesFile(
    val version: Int = RepoSnapshot.VERSION,
    val documents: List<SnapshotDocument> = emptyList(),
    val banks: List<SnapshotBank> = emptyList(),
    val glossaryCount: Int = 0,
    val genericDbs: List<SnapshotGenericDb> = emptyList(),
    val complete: Boolean = false,
    val packFingerprint: String = "",
)

/** Disk format for the clinical half: article/drug display identities, never bodies or rules. */
@Serializable
private data class RepoClinicalFile(
    val version: Int = RepoSnapshot.VERSION,
    val articles: List<SnapshotArticle> = emptyList(),
    val drugs: List<SnapshotDrug> = emptyList(),
    val packFingerprint: String = "",
)

/**
 * Cache files in the packs folder: `<root>/.cache/repo-identities.json` and
 * `<root>/.cache/repo-clinical.json`. They live with the packs so they are dropped with the content
 * they describe, and each is written through a temp file so a kill mid-write leaves the previous
 * file intact. A torn pair (identities without clinical, or a mismatched fingerprint) is treated as
 * a stale cache: identities still paint, but a live refresh is forced. Every failure means "no
 * cache", never an error on screen. A legacy single-file `repo-snapshot.json` is migrated on read.
 */
actual fun repoSnapshotCache(root: String): RepoSnapshotCache = FileRepoSnapshotCache(root)

private class FileRepoSnapshotCache(root: String) : RepoSnapshotCache {

    private val dir = File(root, ".cache")
    private val legacy = File(dir, "repo-snapshot.json")
    private val identitiesFile = File(dir, "repo-identities.json")
    private val clinicalFile = File(dir, "repo-clinical.json")

    override fun read(): RepoSnapshot? {
        val identities = readJson<RepoIdentitiesFile>(identitiesFile)
        if (identities != null) {
            val clinical = readJson<RepoClinicalFile>(clinicalFile)
            val torn = clinical == null || clinical.version != identities.version ||
                clinical.packFingerprint != identities.packFingerprint
            return RepoSnapshot(
                version = identities.version,
                documents = identities.documents,
                banks = identities.banks,
                glossaryCount = identities.glossaryCount,
                genericDbs = identities.genericDbs,
                articles = if (torn) emptyList() else clinical.articles,
                drugs = if (torn) emptyList() else clinical.drugs,
                // A torn pair may paint identities but must never skip the live refresh.
                complete = identities.complete && !torn,
                packFingerprint = identities.packFingerprint,
            )
        }
        // Migration: an older single-file v3 cache is still readable. Its identities paint, but it
        // is marked incomplete so a live refresh replaces it with the split pair on this start.
        val old = readJson<RepoSnapshot>(legacy) ?: return null
        return old.copy(complete = false)
    }

    override fun write(snapshot: RepoSnapshot) {
        if (!dir.isDirectory && !dir.mkdirs()) return
        val identities = RepoIdentitiesFile(
            version = snapshot.version,
            documents = snapshot.documents,
            banks = snapshot.banks,
            glossaryCount = snapshot.glossaryCount,
            genericDbs = snapshot.genericDbs,
            complete = snapshot.complete,
            packFingerprint = snapshot.packFingerprint,
        )
        val clinical = RepoClinicalFile(
            version = snapshot.version,
            articles = snapshot.articles,
            drugs = snapshot.drugs,
            packFingerprint = snapshot.packFingerprint,
        )
        writeAtomic(identitiesFile, RepoSnapshot.json.encodeToString(identities))
        writeAtomic(clinicalFile, RepoSnapshot.json.encodeToString(clinical))
    }

    private inline fun <reified T> readJson(file: File): T? = runCatching {
        if (!file.isFile) return null
        RepoSnapshot.json.decodeFromString<T>(file.readText())
    }.getOrNull()

    private fun writeAtomic(file: File, text: String) {
        runCatching {
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
