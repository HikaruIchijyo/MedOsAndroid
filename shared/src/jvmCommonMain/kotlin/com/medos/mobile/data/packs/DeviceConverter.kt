package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File

/**
 * The on-device converter (plan 7.1–7.5).
 *
 * It turns a database the user already has on the device into an installed MedOS pack: the source
 * is compacted with `VACUUM INTO` (which also folds in any WAL), given a `DELETE` journal, hashed and
 * listed in a manifest built from the file itself, then installed atomically. Nothing is invented:
 * every row in the installed pack came from the source file, and the manifest records its SHA-256.
 *
 * The app ships no archive/download keys, so a source database must be readable already (produced
 * by the desktop CLI, or an ordinary SQLite file the user owns). The small, public qbank content
 * constants used by the reader are unrelated: they only decode question cells after a pack is
 * installed. A raw archive database still carrying FTS3/FTS4 or spellfix1 virtual tables cannot
 * be read by the bundled SQLite (it has FTS5 only), so those are reported honestly as needing the
 * desktop converter rather than silently producing a broken pack.
 */
class DeviceConverter(private val store: JvmPackStore) {

    private val installer = JvmPackInstaller(store)

    /** One file the converter found in the source folder, with a truthful estimate of its output. */
    data class Candidate(
        val path: String,
        val name: String,
        val size: Long,
        val packId: String,
        val title: String,
        val kind: PackFileKind,
    )

    /** Live progress for the foreground-service notification and the Convert screen. */
    data class Progress(
        val file: String,
        val stage: String,
        val index: Int,
        val count: Int,
        val bytes: Long,
        val totalBytes: Long,
    )

    data class Outcome(
        val path: String,
        val ok: Boolean,
        val message: String,
    )

    /** Thrown when the user cancels; the caller cleans up its temp tree and stops the service. */
    class Cancelled : Exception("Conversion cancelled")

    private fun kindOf(name: String): PackFileKind? = when {
        name.endsWith(".db", true) || name.endsWith(".sqlite", true) || name.endsWith(".sqlite3", true) -> PackFileKind.Database
        name.endsWith(".zip", true) -> PackFileKind.Zip
        else -> null
    }

    /**
     * List the source files in [folder]. Only the file name, size and header are read here: a large
     * database is not opened unless the user actually converts it, so scanning a folder is fast.
     */
    fun discover(folder: String): List<Candidate> {
        val dir = File(folder)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && kindOf(f.name) != null }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { f ->
                val kind = kindOf(f.name)!!
                val id = when (kind) {
                    PackFileKind.Database -> installer.databaseId(f.name)
                    PackFileKind.Zip -> installer.readManifest(f.path)?.id?.takeIf { JvmPackStore.validId(it) }
                        ?: installer.databaseId(f.name.substringBeforeLast('.'))
                }
                Candidate(f.absolutePath, f.name, f.length(), id, installer.titleFor(id), kind)
            }
    }

    /** True when a `CREATE VIRTUAL TABLE` statement uses a module the bundled SQLite cannot read. */
    fun needsDesktopConversion(sql: String): Boolean {
        val low = sql.lowercase()
        return "using fts3" in low || "using fts4" in low || "using spellfix1" in low
    }

    /**
     * Convert one source file and install the result. [isCancelled] is checked between every step;
     * a cancelled run throws [Cancelled] after deleting its temp tree, leaving no half-built pack.
     */
    fun convert(sourcePath: String, onProgress: (Progress) -> Unit, isCancelled: () -> Boolean): Outcome {
        val source = File(sourcePath)
        if (!source.isFile) return Outcome(sourcePath, false, "File not found: ${source.name}")
        val total = source.length()
        fun check() { if (isCancelled()) throw Cancelled() }
        fun step(stage: String, bytes: Long) = onProgress(Progress(source.name, stage, 0, 1, bytes, total))

        return when (kindOf(source.name)) {
            PackFileKind.Zip -> convertZip(source, total, onProgress, ::check)
            PackFileKind.Database -> convertDatabase(source, total, onProgress, ::check, ::step)
            null -> Outcome(sourcePath, false, "${source.name} is not a database or a pack zip")
        }
    }

    /** A pack zip is already converted and verified by the installer; just install it. */
    private fun convertZip(
        source: File, total: Long, onProgress: (Progress) -> Unit, check: () -> Unit,
    ): Outcome {
        check()
        onProgress(Progress(source.name, "verifying zip", 0, 1, 0, total))
        val result = installer.importFile(source.absolutePath) { p ->
            onProgress(Progress(source.name, p.stage, p.doneFiles, p.totalFiles, p.doneBytes, p.totalBytes))
        }
        return Outcome(source.absolutePath, result.ok, result.message)
    }

    private fun convertDatabase(
        source: File, total: Long, onProgress: (Progress) -> Unit,
        check: () -> Unit, step: (String, Long) -> Unit,
    ): Outcome {
        val root = File(store.root).apply { mkdirs() }
        val id = installer.databaseId(source.name)
        val tmp = File(root, ".convert-$id-${System.nanoTime()}")
        try {
            step("reading schema", 0)
            check()
            // Read sqlite_master before any write: a virtual table we cannot open must be reported,
            // not copied half-converted. This is a plain table read and works on any SQLite build.
            val schema = readSchema(source)
            if (schema.any(::needsDesktopConversion)) {
                return Outcome(
                    source.absolutePath, false,
                    "${source.name} still uses FTS3/FTS4 or spellfix1. Convert it with the desktop CLI first; the bundled on-device SQLite can only read FTS5.",
                )
            }

            step("compacting", source.length() / 2)
            check()
            val converted = File(tmp, "data/${source.name}")
            converted.parentFile?.mkdirs()
            vacuumInto(source, converted)
            check()

            // journal_mode=DELETE leaves no -wal/-shm sidecars to trip over on the next open.
            setDeleteJournal(converted)
            check()

            step("hashing", source.length())
            val sha = installer.sha256(converted)
            val bytes = converted.length()
            val rel = "data/${source.name}"
            check()

            step("reading tables", source.length())
            val tables = installer.tableCounts(converted)
            if (tables.isEmpty()) {
                return Outcome(source.absolutePath, false, "${source.name} has no tables; it is not a SQLite database")
            }

            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id,
                title = installer.titleFor(source.name.substringBeforeLast('.')),
                summary = "Compacted on device from ${source.name}",
                source = source.name,
                licence = "imported by the user",
                version = installer.databaseVersion(source),
                generated = java.time.LocalDate.now().toString(),
                installBytes = bytes,
                entries = listOf(PackEntryInfo(rel, bytes, sha, "stored")),
                tables = mapOf(rel to tables),
                provenance = listOf(PackProvenance(source.name, 1, bytes)),
            )
            File(tmp, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )
            check()

            step("installing", source.length())
            val result = installer.commitPack(tmp, id, bytes, 1, manifest.title)
            return Outcome(source.absolutePath, result.ok, result.message)
        } catch (e: Cancelled) {
            tmp.deleteRecursively()
            throw e
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /** The CREATE SQL of every table, enough to decide whether the file needs desktop conversion. */
    private fun readSchema(db: File): List<String> {
        val connection = BundledSQLiteDriver().open(db.absolutePath)
        try {
            val out = ArrayList<String>()
            connection.prepare(
                "SELECT sql FROM sqlite_master WHERE type='table' AND sql IS NOT NULL",
            ).use { st ->
                while (st.step()) out += st.getText(0)
            }
            return out
        } finally {
            runCatching { connection.close() }
        }
    }

    /** A compact copy in [out], with any WAL already folded in. The source is never modified. */
    private fun vacuumInto(source: File, out: File) {
        val connection = BundledSQLiteDriver().open(source.absolutePath)
        try {
            val target = out.absolutePath.replace("'", "''")
            connection.prepare("VACUUM INTO '$target'").use { it.step() }
        } finally {
            runCatching { connection.close() }
        }
    }

    private fun setDeleteJournal(db: File) {
        val connection = BundledSQLiteDriver().open(db.absolutePath)
        try {
            connection.prepare("PRAGMA journal_mode=DELETE").use { it.step() }
        } finally {
            runCatching { connection.close() }
        }
    }
}
