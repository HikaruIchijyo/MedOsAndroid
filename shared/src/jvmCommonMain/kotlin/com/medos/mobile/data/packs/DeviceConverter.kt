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
 * installed. The bundled SQLite understands FTS3, FTS4 and FTS5 (verified by the FTS probe), so old
 * PC-data databases that use FTS3/FTS4 import directly with no re-download or desktop step. The one
 * missing module, spellfix1, is only a spelling index; its virtual table is stripped on device
 * while every real row (and the search index) is kept. No desktop converter is needed.
 */
class DeviceConverter(private val store: JvmPackStore) {

    private val installer = JvmPackInstaller(store)

    /**
     * Above this size a `VACUUM INTO` (and a `count(*)` on every FTS table) can allocate more native
     * memory than the phone's allocator will give a single app — Android aborts the process instead
     * of throwing, which no try/catch can catch. Large databases are copied byte-for-byte and listed
     * without row counts instead; the pack is still complete and readable.
     */
    companion object {
        private const val LARGE_DB = 1024L * 1024 * 1024
    }

    /** One file the converter found in the source folder, with a truthful estimate of its output. */
    data class Candidate(
        val path: String,
        val name: String,
        val size: Long,
        val packId: String,
        val title: String,
        val kind: PackFileKind,
        /** A zip with no MedOS manifest is a raw PC-data archive, not a finished pack. */
        val isRawData: Boolean = false,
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
        val failure: PackImportFailure = PackImportFailure.None,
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
                val manifest = if (kind == PackFileKind.Zip) installer.readManifest(f.path) else null
                val id = when (kind) {
                    PackFileKind.Database -> installer.databaseId(f.name)
                    PackFileKind.Zip -> manifest?.id?.takeIf { JvmPackStore.validId(it) }
                        ?: installer.databaseId(f.name.substringBeforeLast('.'))
                }
                Candidate(f.absolutePath, f.name, f.length(), id, installer.titleFor(id), kind,
                    isRawData = kind == PackFileKind.Zip && manifest == null)
            }
    }

    /**
     * True when a `CREATE VIRTUAL TABLE` uses spellfix1, the one virtual-table module the bundled
     * SQLite does not ship. Such a table is only a spelling index: it is stripped automatically
     * during conversion (see [stripSpellfix]), while FTS3/FTS4/FTS5 and every real row survive.
     */
    fun needsDesktopConversion(sql: String): Boolean = "using spellfix1" in sql.lowercase()

    /**
     * Convert one source file and install the result. [isCancelled] is checked between every step;
     * a cancelled run throws [Cancelled] after deleting its temp tree, leaving no half-built pack.
     */
    fun convert(
        sourcePath: String, onProgress: (Progress) -> Unit, isCancelled: () -> Boolean,
        secret: String? = null,
    ): Outcome {
        val source = File(sourcePath)
        if (!source.isFile) return Outcome(sourcePath, false, "File not found: ${source.name}")
        val total = source.length()
        fun check() { if (isCancelled()) throw Cancelled() }
        fun step(stage: String, bytes: Long) = onProgress(Progress(source.name, stage, 0, 1, bytes, total))

        return when (kindOf(source.name)) {
            PackFileKind.Zip -> convertZip(source, total, secret, onProgress, ::check)
            PackFileKind.Database -> convertDatabase(source, total, onProgress, ::check, ::step)
            null -> Outcome(sourcePath, false, "${source.name} is not a database or a pack zip")
        }
    }

    /** A pack zip is already converted and verified; a zip without a manifest is a raw PC-data archive. */
    private fun convertZip(
        source: File, total: Long, secret: String?, onProgress: (Progress) -> Unit, check: () -> Unit,
    ): Outcome {
        check()
        if (installer.readManifest(source.absolutePath) == null) {
            return convertRawZip(source, total, secret, onProgress, check)
        }
        onProgress(Progress(source.name, "verifying zip", 0, 1, 0, total))
        val result = installer.importFile(source.absolutePath, { p ->
            onProgress(Progress(source.name, p.stage, p.doneFiles, p.totalFiles, p.doneBytes, p.totalBytes))
        }, secret = null)
        return Outcome(source.absolutePath, result.ok, result.message)
    }

    /**
     * Import a PC-data zip directly: each SQLite database inside becomes a verified pack, one at a
     * time, so a 40 GB archive never needs to be extracted all at once and a cancelled run leaves
     * no half-built pack. A nested `.zip` (a pack archive inside the big PC archive) is extracted
     * one at a time and imported the same way. FTS3/FTS4 databases import directly; only the rare
     * spellfix1 file is reported honestly, and unrelated files are ignored rather than copied.
     */
    private fun convertRawZip(
        source: File, total: Long, secret: String?, onProgress: (Progress) -> Unit, check: () -> Unit,
    ): Outcome {
        val root = File(store.root).apply { mkdirs() }
        val work = File(root, ".convert-zip-${System.nanoTime()}").apply { mkdirs() }
        val zip = runCatching { openRawZip(source, secret) }.getOrElse { e ->
            return Outcome(
                source.absolutePath, false,
                if (e is IllegalArgumentException) "The password or archive key format is not valid"
                else "Could not read ${source.name}: ${e.message ?: "invalid zip"}",
                PackImportFailure.BadSecret,
            )
        }
        try {
            val entries = zip.entries
            if (entries.isEmpty()) {
                return Outcome(source.absolutePath, false,
                    "No SQLite databases or pack zips found in ${source.name}. A PC-data zip should contain .db, .sqlite or .zip files.")
            }

            var installed = 0
            var upToDate = 0
            val skipped = ArrayList<String>()
            val failed = ArrayList<String>()
            entries.forEachIndexed { index, entry ->
                check()
                val short = File(entry.name).name
                // A database we already converted from this same file stays installed. Re-importing
                // it would only rewrite a byte-identical pack, and on a large archive that repeated
                // VACUUM is what exhausts native memory. Match on source name + exact byte size.
                if (isDatabaseName(entry.name) && alreadyInstalled(short, entry.size)) {
                    upToDate++
                    return@forEachIndexed
                }
                onProgress(Progress(source.name, "extracting $short", index, entries.size, 0, total))
                try {
                    if (isNestedPackZip(entry.name)) {
                        val nested = File(work, "nested-$index-${short}")
                        copyZipEntry(entry, nested)
                        check()
                        val nestedOutcome = convertZip(nested, nested.length(), null, onProgress, check)
                        if (nestedOutcome.ok) installed++ else skipped += "$short: ${nestedOutcome.message}"
                        nested.delete()
                        return@forEachIndexed
                    }
                    val extracted = File(work, "data-${index}-${short}")
                    copyZipEntry(entry, extracted)
                    check()
                    val id = installer.databaseId(short)
                    val outcome = convertDatabaseFile(extracted, id, total, onProgress, check,
                        { stage, bytes -> onProgress(Progress(source.name, stage, index, entries.size, bytes, total)) },
                        displayName = short)
                    if (outcome.ok) installed++ else skipped += "$short: ${outcome.message}"
                    extracted.delete()
                } catch (e: Cancelled) {
                    throw e
                } catch (e: BadArchiveSecret) {
                    throw e
                } catch (e: Exception) {
                    failed += "$short: ${e.message ?: "could not read this entry"}"
                }
            }

            val parts = mutableListOf("$installed pack${if (installed == 1) "" else "s"} installed from ${source.name}")
            if (upToDate > 0) parts += "$upToDate already installed"
            if (skipped.isNotEmpty()) parts += "${skipped.size} database${if (skipped.size == 1) "" else "s"} skipped (${skipped.take(3).joinToString("; ")})"
            if (failed.isNotEmpty()) parts += "${failed.size} unreadable (${failed.take(3).joinToString("; ")})"
            val ok = installed > 0 || upToDate > 0
            return Outcome(source.absolutePath, ok, parts.joinToString(". "))
        } catch (e: Cancelled) {
            throw e
        } catch (e: BadArchiveSecret) {
            return Outcome(
                source.absolutePath, false,
                "The password or archive keys did not unlock ${source.name}. Check them and try again.",
                PackImportFailure.BadSecret,
            )
        } catch (e: Exception) {
            return Outcome(source.absolutePath, false, "Could not read ${source.name}: ${e.message ?: "invalid zip"}")
        } finally {
            zip.close()
            work.deleteRecursively()
        }
    }

    /** One database/nested-pack entry, with an opener that decrypts it on demand. */
    private class RawEntry(val name: String, val size: Long, val open: () -> java.io.InputStream)

    private class RawZip(val entries: List<RawEntry>, close: () -> Unit) : java.io.Closeable {
        private val action = close
        override fun close() = action()
    }

    /**
     * Plain zips keep using Java's ZipFile. An encrypted archive is read through [ZipCrypto]: the
     * central directory supplies the offsets, and each entry is decrypted, inflated and CRC-checked
     * while it is copied — no 40 GB extraction and no password on disk.
     */
    private fun openRawZip(source: File, secret: String?): RawZip {
        val encrypted = !secret.isNullOrBlank() &&
            runCatching { ZipCrypto.hasEncryptedEntry(source.absolutePath) }.getOrDefault(false)
        if (encrypted) {
            val keys = ZipCrypto.parseSecret(secret!!)
            val list = ZipCrypto.entries(source.absolutePath) { name ->
                (isDatabaseName(name) || isNestedPackZip(name)) && !name.endsWith("/")
            }
            return RawZip(list.map { e ->
                RawEntry(e.name, e.uncompressedSize) { ZipCrypto.open(source.absolutePath, e, keys) }
            }) {}
        }
        val zip = java.util.zip.ZipFile(source)
        val list = zip.entries().toList().filter { e ->
            !e.isDirectory && (isDatabaseName(e.name) || isNestedPackZip(e.name))
        }
        return RawZip(list.map { e -> RawEntry(e.name, e.size) { zip.getInputStream(e) } }) { zip.close() }
    }

    private fun copyZipEntry(entry: RawEntry, out: File) {
        out.parentFile?.mkdirs()
        entry.open().use { input ->
            java.io.BufferedOutputStream(out.outputStream()).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            }
        }
    }

    private fun isNestedPackZip(name: String) = name.endsWith(".zip", true)

    private fun isDatabaseName(name: String) =
        name.endsWith(".db", true) || name.endsWith(".sqlite", true) || name.endsWith(".sqlite3", true)

    /**
     * A pack already installed from a database with this exact name and raw byte size. The converter
     * records the source length as the version prefix, so name + size identify the same input without
     * hashing (and without touching a multi-GB file). Used to skip work that has already been done.
     */
    private fun alreadyInstalled(name: String, rawSize: Long): Boolean {
        if (rawSize <= 0) return false
        return store.installed().any { pack ->
            val m = pack.manifest
            m.source.equals(name, ignoreCase = true) &&
                m.version.substringBefore('-').toLongOrNull() == rawSize &&
                m.entries.any { it.path.substringAfterLast('/').equals(name, ignoreCase = true) }
        }
    }

    private fun convertDatabase(
        source: File, total: Long, onProgress: (Progress) -> Unit,
        check: () -> Unit, step: (String, Long) -> Unit,
    ): Outcome = convertDatabaseFile(source, installer.databaseId(source.name), total, onProgress, check, step)

    private fun convertDatabaseFile(
        source: File, id: String, total: Long, onProgress: (Progress) -> Unit,
        check: () -> Unit, step: (String, Long) -> Unit, displayName: String = source.name,
    ): Outcome {
        val root = File(store.root).apply { mkdirs() }
        val tmp = File(root, ".convert-$id-${System.nanoTime()}")
        try {
            step("reading schema", 0)
            check()
            // Read sqlite_master before any write: a virtual table we cannot open must be reported,
            // not copied half-converted. This is a plain table read and works on any SQLite build.
            val schema = readSchema(source)
            val hasSpellfix = schema.any(::needsDesktopConversion)

            // A spellfix1 schema can stop SQLite from opening the file at all, so strip it from a
            // byte-for-byte staging copy first. The source is never modified; VACUUM INTO then
            // compacts the cleaned copy into the pack file.
            val staging = if (hasSpellfix) {
                step("removing spellfix1 index", 0)
                val copy = File(tmp, "staging/$displayName")
                copy.parentFile?.mkdirs()
                copyFile(source, copy)
                // Keep the WAL with its database so VACUUM INTO still folds in uncommitted rows.
                for (suffix in listOf("-wal", "-shm")) {
                    val side = File(source.parentFile, source.name + suffix)
                    if (side.isFile) copyFile(side, File(copy.parentFile, copy.name + suffix))
                }
                check()
                val removed = stripSpellfix(copy)
                if (removed == 0) {
                    return Outcome(
                        source.absolutePath, false,
                        "$displayName declares a spellfix1 table but its schema could not be updated on device; nothing was installed.",
                    )
                }
                copy
            } else source

            step("compacting", source.length() / 2)
            check()
            // The pack file keeps the database's real name, not the temp name used while extracting
            // it from a raw archive — otherwise the manifest points at a file no user recognises.
            val converted = File(tmp, "data/$displayName")
            converted.parentFile?.mkdirs()
            if (source.length() > LARGE_DB) {
                // A multi-GB FTS database needs more native memory to VACUUM than Android grants one
                // app; the allocator aborts the whole process (no catchable exception). [staging] is
                // already a complete SQLite database (a verbatim copy, or spellfix1 removed in place
                // via writable_schema), so copy it byte-for-byte. Every real row is preserved.
                copyFile(staging, converted)
            } else {
                vacuumInto(staging, converted)
            }
            check()

            // journal_mode=DELETE leaves no -wal/-shm sidecars to trip over on the next open.
            setDeleteJournal(converted)
            check()

            step("hashing", source.length())
            val sha = installer.sha256(converted)
            val bytes = converted.length()
            val rel = "data/$displayName"
            check()

            step("reading tables", source.length())
            // count(*) on a huge FTS table is itself an unbounded native allocation. For a large
            // database report the table names without row counts rather than risk an abort.
            val tables = if (converted.length() > LARGE_DB) installer.tableNames(converted)
                         else installer.tableCounts(converted)
            if (tables.isEmpty()) {
                return Outcome(source.absolutePath, false, "$displayName has no tables; it is not a SQLite database")
            }

            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id,
                title = installer.titleFor(displayName.substringBeforeLast('.')),
                summary = if (hasSpellfix) "Compacted on device from $displayName · spellfix1 index removed"
                          else "Compacted on device from $displayName",
                source = displayName,
                licence = "imported by the user",
                version = installer.databaseVersion(source),
                generated = java.time.LocalDate.now().toString(),
                installBytes = bytes,
                entries = listOf(PackEntryInfo(rel, bytes, sha, "stored")),
                tables = mapOf(rel to tables),
                provenance = listOf(PackProvenance(displayName, 1, bytes)),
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

    /**
     * Remove spellfix1 virtual tables from an already-copied database. spellfix1 is only a spelling
     * helper around an FTS table; the bundled SQLite cannot load the module, so the virtual table
     * would make every read of sqlite_master fail. Deleting its schema rows with `writable_schema`
     * (instead of `DROP TABLE`, which needs the module) keeps the real content and the FTS index,
     * and a final VACUUM reclaims the spelling tables' pages. Returns the number of rows removed.
     */
    private fun stripSpellfix(db: File): Int {
        val connection = openDb(db.absolutePath)
        try {
            // Triple(type, name, sql)
            val rows = ArrayList<Triple<String, String, String?>>()
            connection.prepare("SELECT type, name, sql FROM sqlite_master").use { st ->
                while (st.step()) {
                    rows += Triple(st.getText(0), st.getText(1), if (st.isNull(2)) null else st.getText(2))
                }
            }
            val spell = rows.filter { it.first == "table" && it.third?.let(::needsDesktopConversion) == true }
            if (spell.isEmpty()) return 0
            val names = LinkedHashSet<String>()
            spell.forEach { vtab ->
                names += vtab.second
                // spellfix1's own shadow tables. Exact suffixes avoid touching unrelated user tables.
                listOf("_data", "_idx", "_dict", "_doc", "_config", "_terms").forEach { names += vtab.second + it }
            }
            val doomed = rows.filter { row ->
                (row.first == "table" && row.second in names) ||
                    (row.first in setOf("index", "trigger") && row.third?.let { sql ->
                        names.any { n -> sql.contains(n, true) }
                    } == true)
            }
            if (doomed.isEmpty()) return 0

            var version = 0L
            connection.prepare("PRAGMA schema_version").use { st -> if (st.step()) version = st.getLong(0) }
            connection.prepare("PRAGMA writable_schema=ON").use { it.step() }
            try {
                doomed.forEach { row ->
                    connection.prepare("DELETE FROM sqlite_master WHERE type=? AND name=?").use { st ->
                        st.bindText(1, row.first)
                        st.bindText(2, row.second)
                        st.step()
                    }
                }
                connection.prepare("PRAGMA schema_version=${version + 1}").use { it.step() }
            } finally {
                connection.prepare("PRAGMA writable_schema=OFF").use { it.step() }
            }
            // The final VACUUM reclaims the removed spelling pages. On a large database that VACUUM
            // can itself OOM; the schema rows are already gone, so the copy is valid without it.
            if (db.length() <= LARGE_DB) connection.prepare("VACUUM").use { it.step() }
            return doomed.size
        } finally {
            runCatching { connection.close() }
        }
    }

    /** The CREATE SQL of every table, enough to decide whether the file needs desktop conversion. */
    private fun readSchema(db: File): List<String> {
        val connection = openDb(db.absolutePath)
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

    /** Byte-for-byte staging copy. Used only for databases whose schema needs spellfix1 removal. */
    private fun copyFile(source: File, out: File) {
        source.inputStream().use { input ->
            java.io.BufferedOutputStream(out.outputStream()).use { output ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                }
            }
        }
    }

    /**
     * Open a conversion connection with a small page cache and disk-backed temp storage. Left at
     * SQLite's defaults, a big sort or FTS read can request more memory than Android's allocator
     * will give one app, which aborts the process instead of throwing — no caller can catch that.
     */
    private fun openDb(path: String) = BundledSQLiteDriver().open(path).apply {
        runCatching { prepare("PRAGMA cache_size=-32768").use { it.step() } }
        runCatching { prepare("PRAGMA temp_store=FILE").use { it.step() } }
        runCatching { prepare("PRAGMA mmap_size=0").use { it.step() } }
    }

    /** A compact copy in [out], with any WAL already folded in. The source is never modified. */
    private fun vacuumInto(source: File, out: File) {
        val connection = openDb(source.absolutePath)
        try {
            val target = out.absolutePath.replace("'", "''")
            connection.prepare("VACUUM INTO '$target'").use { it.step() }
        } finally {
            runCatching { connection.close() }
        }
    }

    private fun setDeleteJournal(db: File) {
        val connection = openDb(db.absolutePath)
        try {
            connection.prepare("PRAGMA journal_mode=DELETE").use { it.step() }
        } finally {
            runCatching { connection.close() }
        }
    }
}
