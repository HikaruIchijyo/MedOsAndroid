package com.example.myapplication.data

import android.content.Context
import android.net.Uri
import com.example.myapplication.data.AppLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Extracts `medos-phone-data.zip` (entries rooted at `data/…`), a MingMing pack tree, or a single
 * pack at the zip root straight into the app's own external files dir, so a non-technical user
 * never needs adb/developer-mode. They copy the zip to the phone (USB drag into Downloads, or a
 * download), then pick it from the in-app importer.
 *
 * The app writes to its OWN storage (`getExternalFilesDir(null)`), which needs no permission and
 * — unlike adb-pushed files under scoped storage — is always readable by the app afterwards.
 */
object DataImporter {
    private const val TAG = "DataImporter"
    private const val MAX_MANIFEST_JSON_BYTES = 512 * 1024
    private const val MAX_MANIFEST_FILES = 16
    private const val MAX_TOTAL_MANIFEST_BYTES = 2 * 1024 * 1024
    private const val STAGING_PREFIX = ".medos-import-"

    data class Progress(val files: Int, val bytes: Long, val current: String)

    /** Estimated free bytes needed (the bundle is ~9–10 GB once extracted). */
    const val REQUIRED_BYTES = 10L * 1024 * 1024 * 1024

    fun targetRoot(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    private data class ZipScan(val entryNames: List<String>, val manifestFiles: Map<String, String>)

    /**
     * First, cheap pass: collect file names and every small manifest without writing anything.
     * A zip is opened twice on purpose so an unsupported layout changes no bytes on disk.
     */
    private fun scanZip(context: Context, uri: Uri): ZipScan {
        val entryNames = mutableListOf<String>()
        val manifestFiles = LinkedHashMap<String, String>()
        var manifestBudget = MAX_TOTAL_MANIFEST_BYTES
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Could not open the selected file.")
        ZipInputStream(BufferedInputStream(input, 1 shl 16)).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && !entry.name.endsWith("/") && !entry.name.endsWith("\\")) {
                    entryNames += entry.name
                    // A Windows-written zip has `pack\manifest.json` as one entry name, so the
                    // separator is normalised before the manifest is read and keyed.
                    val manifestKey = ZipImportLayouts.manifestKey(entry.name)
                    if (manifestKey != null &&
                        manifestFiles.size < MAX_MANIFEST_FILES &&
                        manifestBudget > 0
                    ) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(1 shl 13)
                        val limit = minOf(MAX_MANIFEST_JSON_BYTES, manifestBudget)
                        var total = 0
                        var n = zin.read(buf)
                        while (n >= 0 && total < limit) {
                            val take = minOf(n, limit - total)
                            out.write(buf, 0, take)
                            total += take
                            n = zin.read(buf)
                        }
                        manifestFiles[manifestKey] =
                            out.toString(Charsets.UTF_8.name())
                        manifestBudget -= total
                    }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        return ZipScan(entryNames, manifestFiles)
    }

    /** Directories that may be replaced. A partial zip never wipes unrelated content. */
    private fun replacementDirs(root: File, plan: ZipImportClassification): List<File> = when (plan.kind) {
        ZipImportLayoutKind.MEDOS_GROUPS -> {
            // A MedOS bundle may also carry local-databases/<id> packs. Those are part of the
            // same plan, so both their group folders and their pack folders must be replaced.
            val dataDir = File(root, "data")
            (plan.groups.map { File(dataDir, it) } +
                plan.packIds.map { File(File(dataDir, "local-databases"), it) }).distinct()
        }
        ZipImportLayoutKind.MINGMING_PACKS,
        ZipImportLayoutKind.MINGMING_ROOT_PACK -> {
            val packsDir = File(File(root, "data"), "local-databases")
            plan.packIds.map { File(packsDir, it) }
        }
        null -> emptyList()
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
            val rootPath = root.canonicalPath
            val rootCanon = rootPath + File.separator

            currentCoroutineContext().ensureActive()
            val scan = scanZip(context, uri)
            val plan = ZipImportLayouts.classify(scan.entryNames, scan.manifestFiles)
            if (plan.error != null) error(plan.error)
            if (plan.mappings.isEmpty()) error("That zip has no files to import.")
            currentCoroutineContext().ensureActive()

            val stagingId = "${java.lang.System.nanoTime()}-${uri.toString().hashCode() and 0x7fffffff}"
            val staging = File(root, "$STAGING_PREFIX$stagingId").apply {
                if (!mkdirs() && !exists()) error("Could not create a staging folder for the import.")
            }
            val stagingPath = staging.canonicalPath
            val stagingCanon = stagingPath + File.separator
            val backupRoot = File(staging, "backup")
            val targets = replacementDirs(root, plan)
            val backedUp = LinkedHashMap<File, File>()
            val committed = mutableListOf<File>()

            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open the selected file.")
                var files = 0
                var bytes = 0L
                val buf = ByteArray(1 shl 16)
                ZipInputStream(BufferedInputStream(input, 1 shl 16)).use { zin ->
                    var entry = zin.nextEntry
                    while (entry != null) {
                        currentCoroutineContext().ensureActive()
                        val relative = plan.mappings[entry.name]
                        if (relative != null && !entry.isDirectory && !entry.name.endsWith("/")) {
                            val stagedFile = File(staging, relative)
                            val stagedPath = stagedFile.canonicalPath
                            // zip-slip guard: never write outside staging, and check the final
                            // destination too in case a future classifier changes its rules.
                            val stagedSafe = stagedPath == stagingPath ||
                                (stagedPath + File.separator).startsWith(stagingCanon)
                            val finalPath = File(root, relative).canonicalPath
                            val finalSafe = finalPath == rootPath ||
                                (finalPath + File.separator).startsWith(rootCanon)
                            if (stagedSafe && finalSafe) {
                                stagedFile.parentFile?.mkdirs()
                                FileOutputStream(stagedFile).use { out ->
                                    var n = zin.read(buf)
                                    while (n >= 0) {
                                        out.write(buf, 0, n)
                                        bytes += n
                                        n = zin.read(buf)
                                    }
                                }
                                files++
                                if (files == 1 || files % 20 == 0) {
                                    onProgress(Progress(files, bytes, relative))
                                }
                            } else {
                                Log.w(TAG, "skip unsafe entry: ${entry.name}")
                            }
                        }
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }

                // No target is touched until every mapped byte is staged and the caller is still
                // active. SQLite keeps file descriptors to old inodes, so every reader and cache
                // is released before the first rename.
                currentCoroutineContext().ensureActive()
                DatabaseManager.invalidateArtifactState()
                artifactsMayHaveChanged = true

                targets.forEach { dir ->
                    if (dir.exists()) {
                        val relative = dir.toRelativeString(root)
                        val backup = File(backupRoot, relative)
                        backup.parentFile?.mkdirs()
                        if (dir.exists() && !dir.renameTo(backup)) {
                            error("Could not back up $relative before replacing it.")
                        }
                        backedUp[dir] = backup
                    }
                }
                targets.forEach { dir ->
                    val relative = dir.toRelativeString(root)
                    val stagedDir = File(staging, relative)
                    if (stagedDir.exists()) {
                        dir.parentFile?.mkdirs()
                        if (!stagedDir.renameTo(dir)) error("Could not install $relative.")
                        committed += dir
                    }
                }
                currentCoroutineContext().ensureActive()
                onProgress(Progress(files, bytes, "done"))
                files
            } catch (t: Throwable) {
                // A cancelled or failed commit must look like it never happened.
                committed.forEach { dir -> if (dir.exists()) dir.deleteRecursively() }
                backedUp.forEach { (dir, backup) ->
                    if (dir.exists()) dir.deleteRecursively()
                    backup.parentFile?.mkdirs()
                    if (backup.exists() && !backup.renameTo(dir)) {
                        Log.e(TAG, "Could not restore ${dir.relativeTo(root)} from import backup.")
                    }
                }
                throw t
            } finally {
                staging.deleteRecursively()
            }
        }
        if (artifactsMayHaveChanged) {
            // Also run on partial extraction failure: the next reader must discover what is
            // actually on disk now, never a pre-import database handle or calculator catalog.
            DatabaseManager.invalidateArtifactState()
        }
        outcome.onFailure { Log.e(TAG, "import failed", it) }
    }
}
