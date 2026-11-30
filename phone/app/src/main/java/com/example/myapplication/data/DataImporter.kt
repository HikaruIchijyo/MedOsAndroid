package com.example.myapplication.data

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Extracts `medos-phone-data.zip` (entries rooted at `data/…`) straight into the app's own
 * external files dir, so a non-technical user never needs adb/developer-mode. They copy the zip
 * to the phone (USB drag into Downloads, or a download), then pick it from the in-app importer.
 *
 * The app writes to its OWN storage (`getExternalFilesDir(null)`), which needs no permission and
 * — unlike adb-pushed files under scoped storage — is always readable by the app afterwards.
 */
object DataImporter {
    private const val TAG = "DataImporter"

    data class Progress(val files: Int, val bytes: Long, val current: String)

    /** Estimated free bytes needed (the bundle is ~9–10 GB once extracted). */
    const val REQUIRED_BYTES = 10L * 1024 * 1024 * 1024

    fun targetRoot(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    /** Top-level `data/<group>` names contained in the zip (first, cheap pass). */
    private fun zipGroups(context: Context, uri: Uri): Set<String> {
        val groups = mutableSetOf<String>()
        val input = context.contentResolver.openInputStream(uri) ?: return groups
        ZipInputStream(BufferedInputStream(input, 1 shl 16)).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                val parts = entry.name.replace('\\', '/').split('/')
                if (parts.size >= 2 && parts[0] == "data" && parts[1].isNotBlank()) {
                    groups += parts[1]
                }
                zin.closeEntry(); entry = zin.nextEntry
            }
        }
        return groups
    }

    suspend fun importZip(
        context: Context,
        uri: Uri,
        onProgress: (Progress) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        var artifactsMayHaveChanged = false
        val outcome = runCatching {
            val root = targetRoot(context)
            root.mkdirs()
            val rootCanon = root.canonicalPath + File.separator
            // Replace ONLY the groups this zip carries. A full bundle replaces
            // everything as before; a partial update zip (e.g. just
            // data/drugs/) must not wipe the other ~10 GB of content.
            val groups = zipGroups(context, uri)
            if (groups.isEmpty()) {
                error("That zip doesn't look like a MedOS data bundle (no 'data' folder inside).")
            }
            // SQLite keeps a file descriptor to the old inode after replacement. Release every
            // reader and data-derived search cache before deleting even one carried group.
            DatabaseManager.invalidateArtifactState()
            artifactsMayHaveChanged = true
            val dataDir = File(root, "data")
            groups.forEach { g ->
                File(dataDir, g).takeIf { it.exists() }?.deleteRecursively()
            }

            val input = context.contentResolver.openInputStream(uri)
                ?: error("Could not open the selected file.")
            var files = 0
            var bytes = 0L
            val buf = ByteArray(1 shl 16)
            ZipInputStream(BufferedInputStream(input, 1 shl 16)).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    val outFile = File(root, entry.name)
                    // zip-slip guard: never write outside the target root.
                    if (!(outFile.canonicalPath + File.separator).startsWith(rootCanon) &&
                        outFile.canonicalPath != root.canonicalPath
                    ) {
                        Log.w(TAG, "skip unsafe entry: ${entry.name}")
                        zin.closeEntry(); entry = zin.nextEntry; continue
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            var n = zin.read(buf)
                            while (n >= 0) {
                                out.write(buf, 0, n)
                                bytes += n
                                n = zin.read(buf)
                            }
                        }
                        files++
                        if (files % 20 == 0) onProgress(Progress(files, bytes, entry.name))
                    }
                    zin.closeEntry()
                    entry = zin.nextEntry
                }
            }
            // Surface zips that were not the MedOS bundle (no data/ root).
            if (!File(root, "data").exists()) {
                error("That zip doesn't look like the MedOS data bundle (no 'data' folder inside).")
            }
            onProgress(Progress(files, bytes, "done"))
            files
        }
        if (artifactsMayHaveChanged) {
            // Also run on partial extraction failure: the next reader must discover what is
            // actually on disk now, never a pre-import database handle or calculator catalog.
            DatabaseManager.invalidateArtifactState()
        }
        outcome.onFailure { Log.e(TAG, "import failed", it) }
    }
}
