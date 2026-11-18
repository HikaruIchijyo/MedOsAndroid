package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.serialization.decodeFromString
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Packs on disk, one directory per pack:
 *
 *     <root>/<id>/manifest.json
 *     <root>/<id>/data/...            verbatim files from the archive
 *
 * Nothing here writes to the app's private storage: the packs are ordinary files the user can
 * copy, inspect and delete, on the phone's shared storage or in the desktop home directory.
 */
class JvmPackStore(override val root: String) : PackStore {

    private fun rootDir() = File(root)

    override fun installed(): List<InstalledPack> {
        val dirs = rootDir().listFiles() ?: return emptyList()
        return dirs.filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir -> read(dir) }
            .sortedBy { it.title.lowercase() }
    }

    override fun find(id: String): InstalledPack? {
        if (!validId(id)) return null
        return read(File(rootDir(), id))
    }

    override fun file(id: String, relPath: String): String? {
        if (!validId(id)) return null
        val base = File(rootDir(), id)
        val target = File(base, relPath)
        val canonicalBase = base.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalBase.path + File.separator)) return null
        return canonicalTarget.takeIf { it.isFile }?.absolutePath
    }

    override fun remove(id: String): Boolean {
        if (!validId(id)) return false
        val dir = File(rootDir(), id)
        return dir.isDirectory && dir.deleteRecursively()
    }

    private fun read(dir: File): InstalledPack? {
        val manifestFile = File(dir, PackJson.MANIFEST)
        if (!manifestFile.isFile) return null
        val manifest = runCatching {
            PackJson.format.decodeFromString<PackManifest>(manifestFile.readText())
        }.getOrNull() ?: return null
        if (manifest.id.isBlank() || manifest.id != dir.name) return null
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return InstalledPack(manifest, dir.absolutePath, bytes)
    }

    companion object {
        private val ID_RE = Regex("[a-z0-9][a-z0-9-]{0,63}")
        fun validId(id: String) = ID_RE.matches(id)
    }
}

/**
 * Verifies a pack zip against its own manifest and installs it under [store]'s root.
 *
 * Every file is hashed while it is unpacked and compared with the manifest; a mismatch, a missing
 * file or an extra file aborts the import and leaves the previously installed pack untouched. The
 * pack is unpacked into a sibling temp directory and only moved into place once it verifies, so an
 * interrupted import never leaves a half-installed pack behind.
 */
class JvmPackInstaller(private val store: JvmPackStore) : PackInstaller {

    override fun findPacks(folder: String): List<PackFile> {
        val dir = File(folder)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && kindOf(f.name) != null }
            ?.sortedByDescending { it.lastModified() }
            ?.map { PackFile(it.absolutePath, it.name, it.length(), kindOf(it.name)!!) }
            ?: emptyList()
    }

    override fun pending(folder: String): List<PackFile> = findPacks(folder).filter { file ->
        val (id, version) = when (file.kind) {
            PackFileKind.Zip -> {
                val m = readManifest(file.path) ?: return@filter true
                m.id to m.version
            }
            PackFileKind.Database -> {
                val db = File(file.path)
                databaseId(db.name) to databaseVersion(db)
            }
        }
        val installed = store.find(id) ?: return@filter true
        installed.manifest.version != version
    }

    /** The manifest inside [zipPath] without unpacking anything, or null when it is not a pack. */
    fun readManifest(zipPath: String): PackManifest? = runCatching {
        java.util.zip.ZipFile(File(zipPath)).use { zip ->
            val entry = zip.getEntry(PackJson.MANIFEST) ?: return null
            PackJson.format.decodeFromString<PackManifest>(
                zip.getInputStream(entry).readBytes().decodeToString(),
            )
        }
    }.getOrNull()

    override fun importFile(path: String): PackImportResult {
        val file = File(path)
        if (!file.isFile) return PackImportResult("", false, "File not found: ${file.name}")
        return when (kindOf(file.name)) {
            PackFileKind.Zip -> importZip(file)
            PackFileKind.Database -> importDatabase(file)
            null -> PackImportResult(
                "", false,
                "${file.name} is not a pack: import a .zip pack or a SQLite .db file",
            )
        }
    }

    private fun kindOf(name: String): PackFileKind? {
        val n = name.lowercase()
        return when {
            n.endsWith(".zip") -> PackFileKind.Zip
            n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") -> PackFileKind.Database
            else -> null
        }
    }

    fun importZip(zipFile: File): PackImportResult {
        java.util.zip.ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.getEntry(PackJson.MANIFEST)
                ?: return PackImportResult("", false, "${zipFile.name} has no ${PackJson.MANIFEST}; not a MedOS pack")
            val manifest = runCatching {
                PackJson.format.decodeFromString<PackManifest>(zip.getInputStream(manifestEntry).readBytes().decodeToString())
            }.getOrNull() ?: return PackImportResult("", false, "The manifest in ${zipFile.name} could not be read")
            if (manifest.schemaVersion != PackJson.SCHEMA_VERSION) {
                return PackImportResult(manifest.id, false, "Pack schema ${manifest.schemaVersion} is not supported (need ${PackJson.SCHEMA_VERSION})")
            }
            if (!JvmPackStore.validId(manifest.id)) {
                return PackImportResult(manifest.id, false, "The pack id ${manifest.id} is not valid")
            }

            val expected = manifest.entries.associateBy { it.path }
            if (expected.size != manifest.entries.size) {
                return PackImportResult(manifest.id, false, "The manifest lists the same file twice")
            }

            val root = File(store.root).apply { mkdirs() }
            val needed = manifest.installBytes + (manifest.installBytes / 10)
            if (root.usableSpace in 1 until needed) {
                return PackImportResult(
                    manifest.id, false,
                    "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free",
                )
            }

            val tmp = File(root, ".import-${manifest.id}-${System.nanoTime()}")
            var files = 0
            var bytes = 0L
            try {
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory || e.name == PackJson.MANIFEST) continue
                    val safe = safeRelative(e.name)
                        ?: return PackImportResult(manifest.id, false, "Unsafe path in the pack: ${e.name}")
                    val want = expected[safe]
                        ?: return PackImportResult(manifest.id, false, "The pack contains ${safe}, which its manifest does not list")
                    val out = File(tmp, safe)
                    out.parentFile?.mkdirs()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    zip.getInputStream(e).use { input ->
                        FileOutputStream(out).use { output ->
                            val buf = ByteArray(1 shl 20)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                digest.update(buf, 0, n)
                                output.write(buf, 0, n)
                                size += n
                            }
                        }
                    }
                    if (size != want.bytes) {
                        return PackImportResult(manifest.id, false, "${safe} is $size bytes, the manifest says ${want.bytes}")
                    }
                    val got = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
                    if (!got.equals(want.sha256, ignoreCase = true)) {
                        return PackImportResult(manifest.id, false, "$safe does not match its SHA-256 in the manifest")
                    }
                    files++
                    bytes += size
                }
                val missing = expected.keys.filter { !File(tmp, it).isFile }
                if (missing.isNotEmpty()) {
                    return PackImportResult(manifest.id, false, "The pack is missing ${missing.size} file(s), e.g. ${missing.first()}")
                }
                File(tmp, PackJson.MANIFEST).writeText(
                    PackJson.format.encodeToString(PackManifest.serializer(), manifest),
                )

                val moved = moveIntoPlace(tmp, manifest.id)
                if (moved != null) return moved
                return PackImportResult(manifest.id, true, "Installed ${manifest.title.ifBlank { manifest.id }}", bytes, files)
            } finally {
                if (tmp.exists()) tmp.deleteRecursively()
            }
        }
    }

    /**
     * A single SQLite file the user dropped in the import folder.
     *
     * It is wrapped in a pack on the spot: the file is copied verbatim (WAL and SHM sidecars
     * included, so nothing uncommitted is lost), hashed, and its table list and row counts are read
     * from the file itself. The manifest is therefore a true record of what the file contains —
     * nothing about it is guessed.
     *
     * A raw database keeps its own full-text tables as they are; only packs we build convert FTS4
     * to FTS5. Rows are always readable through the pack browser, whatever index it carries.
     */
    private fun importDatabase(source: File): PackImportResult {
        val id = databaseId(source.name)
        val root = File(store.root).apply { mkdirs() }
        val needed = source.length() + (source.length() / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }

        val tmp = File(root, ".import-$id-${System.nanoTime()}")
        val rel = "data/${source.name}"
        try {
            val out = File(tmp, rel)
            out.parentFile?.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            source.inputStream().use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        bytes += n
                    }
                }
            }
            if (bytes != source.length()) {
                return PackImportResult(id, false, "${source.name} changed while it was being copied; try again")
            }
            val sha = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

            // SQLite keeps recent writes in -wal/-shm next to the database. Copying only the main
            // file would silently drop them, so they travel with it and are listed in the manifest.
            val entries = ArrayList<PackEntryInfo>()
            entries += PackEntryInfo(rel, bytes, sha, "stored")
            for (suffix in listOf("-wal", "-shm")) {
                val side = File(source.parentFile, source.name + suffix)
                if (!side.isFile) continue
                val sideRel = "data/${side.name}"
                val sideOut = File(tmp, sideRel)
                side.copyTo(sideOut, overwrite = true)
                entries += PackEntryInfo(sideRel, sideOut.length(), sha256(sideOut), "stored")
            }

            val tables = tableCounts(out)
            if (tables.isEmpty()) {
                return PackImportResult(id, false, "${source.name} has no tables; it is not a SQLite database")
            }

            val title = titleFor(source.name.substringBeforeLast('.'))
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id,
                title = title,
                summary = "SQLite database imported from ${source.name}",
                source = source.name,
                licence = "imported by the user",
                version = databaseVersion(source),
                generated = java.time.LocalDate.now().toString(),
                installBytes = entries.sumOf { it.bytes },
                entries = entries,
                tables = mapOf(rel to tables),
                provenance = listOf(PackProvenance(source.name, entries.size, entries.sumOf { it.bytes })),
            )
            File(tmp, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )
            moveIntoPlace(tmp, id)?.let { return it }
            return PackImportResult(
                id, true, "Imported ${manifest.title}", manifest.installBytes, entries.size,
            )
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /** Table names and row counts read from the file itself. Empty when it is not a database. */
    private fun tableCounts(db: File): List<PackTableInfo> = runCatching {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(db.absolutePath)
        try {
            val out = ArrayList<PackTableInfo>()
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            ).use { st ->
                val names = ArrayList<String>()
                while (st.step()) names += st.getText(0)
                for (name in names) {
                    val escaped = name.replace("\"", "\"\"")
                    val rows = runCatching {
                        connection.prepare("SELECT count(*) FROM \"$escaped\"").use { c ->
                            if (c.step()) c.getLong(0) else null
                        }
                    }.getOrNull()
                    out += PackTableInfo(name, rows)
                }
            }
            out
        } finally {
            runCatching { connection.close() }
        }
    }.getOrDefault(emptyList())

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    /** A folder-safe id from a file name: "Drug Reference (2026).db" → "drug-reference-2026". */
    private fun databaseId(fileName: String): String {
        val slug = fileName.lowercase()
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .trim('-')
            .replace(Regex("-+"), "-")
            .take(56)
            .trim('-')
        return if (slug.isNotEmpty() && JvmPackStore.validId(slug)) slug else "db-" + slug.take(40).ifEmpty { "import" }
    }

    /** Changes whenever the file changes, so a newer copy of the same database imports again. */
    private fun databaseVersion(db: File): String = "${db.length()}-${db.lastModified()}"

    private fun titleFor(fileName: String): String = fileName
        .replace('_', ' ')
        .replace('-', ' ')
        .split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        .ifBlank { fileName }

    /** Swaps the temp folder into place, keeping the old pack if anything fails. */
    private fun moveIntoPlace(tmp: File, id: String): PackImportResult? {
        val root = tmp.parentFile ?: return PackImportResult(id, false, "Could not install the pack")
        val target = File(root, id)
        val old = File(root, ".old-$id-${System.nanoTime()}")
        if (target.exists() && !target.renameTo(old)) {
            return PackImportResult(id, false, "Could not replace the installed $id pack")
        }
        if (!tmp.renameTo(target)) {
            if (old.exists()) old.renameTo(target)
            return PackImportResult(id, false, "Could not move the pack into place")
        }
        old.deleteRecursively()
        return null
    }

    /** Rejects absolute paths, `..` and empty segments: a pack may only write inside its own folder. */
    private fun safeRelative(name: String): String? {
        if (name.isBlank() || name.startsWith("/") || name.contains('\\')) return null
        val parts = name.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun gb(n: Long) = "%.1f GB".format(n / 1e9)
}
