package com.medos.mobile.ui

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * Snapshot file in the packs folder: `<root>/.cache/repo-snapshot.json`.
 *
 * It lives with the packs rather than in app-private storage so it is dropped together with the
 * content it describes, and it is written through a temp file so a kill during the write leaves
 * the previous snapshot intact. Every failure (read-only storage, no permission, corrupt JSON)
 * simply means "no cache", never an error on screen.
 */
actual fun repoSnapshotCache(root: String): RepoSnapshotCache = FileRepoSnapshotCache(root)

private class FileRepoSnapshotCache(root: String) : RepoSnapshotCache {

    private val dir = File(root, ".cache")
    private val file = File(dir, "repo-snapshot.json")

    override fun read(): RepoSnapshot? = runCatching {
        if (!file.isFile) return null
        RepoSnapshot.json.decodeFromString<RepoSnapshot>(file.readText())
    }.getOrNull()

    override fun write(snapshot: RepoSnapshot) {
        runCatching {
            if (!dir.isDirectory && !dir.mkdirs()) return
            val tmp = File(dir, "repo-snapshot.json.tmp")
            tmp.writeText(RepoSnapshot.json.encodeToString(snapshot))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
