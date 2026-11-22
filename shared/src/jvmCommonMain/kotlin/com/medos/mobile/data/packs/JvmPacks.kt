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

    private val lock = Any()

    /** One manifest read per folder, kept until the manifest file itself changes. */
    private class Cached(val mtime: Long, val length: Long, val pack: InstalledPack)

    private val byDir = HashMap<String, Cached>()
    private var all: List<InstalledPack>? = null

    override fun installed(): List<InstalledPack> = synchronized(lock) {
        all?.let { return it }
        val dirs = rootDir().listFiles() ?: run { all = emptyList(); return emptyList() }
        val list = dirs.filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir -> read(dir) }
            .sortedBy { it.title.lowercase() }
        all = list
        list
    }

    override fun find(id: String): InstalledPack? {
        if (!validId(id)) return null
        return synchronized(lock) { read(File(rootDir(), id)) }
    }

    override fun file(id: String, relPath: String): String? {
        if (!validId(id)) return null
        val base = File(rootDir(), id)
        val target = File(base, relPath)
        val canonicalBase = base.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalBase.path + File.separator)) return null
        if (canonicalTarget.isFile) return canonicalTarget.absolutePath
        // Lazy media: the file was never copied at import time. Extract it from the source ZIP on
        // first access and leave it in the pack so later reads are plain file lookups.
        if (materialise(id, canonicalTarget, relPath)) return canonicalTarget.takeIf { it.isFile }?.absolutePath
        return null
    }

    /**
     * Extract one lazy media entry from the source ZIP into the pack. Encrypted entries are never
     * lazy (the secret is held in memory for the import only, never written to a manifest), so a
     * missing source ZIP or an unreadable entry simply returns false and the caller shows no image.
     * The CRC check lives in [ZipCrypto.open]; the size check here catches a truncated extraction.
     */
    private fun materialise(id: String, target: File, relPath: String): Boolean {
        val pack = find(id) ?: return false
        val sourcePath = pack.manifest.sourcePath
        if (sourcePath.isBlank()) return false
        val info = pack.manifest.entries.firstOrNull { it.path == relPath } ?: return false
        if (!info.isLazy) return false
        val source = File(sourcePath)
        if (!source.isFile) return false
        return synchronized(lock) {
            if (target.isFile) return@synchronized true
            val tmp = File(target.parentFile, "${target.name}.partial-${System.nanoTime()}")
            try {
                val entry = ZipCrypto.Entry(
                    name = info.zipName.ifBlank { relPath },
                    method = info.zipMethod,
                    flags = info.zipFlags,
                    crc = info.zipCrc,
                    compressedSize = info.zipCompressed,
                    uncompressedSize = info.zipUncompressed,
                    localOffset = info.zipOffset,
                    dosTime = 0, // only used for the encryption header, which lazy media never has
                )
                target.parentFile?.mkdirs()
                ZipCrypto.open(sourcePath, entry, ZipCrypto.Keys(0, 0, 0)).use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output, 1 shl 16) }
                }
                if (info.bytes > 0 && tmp.length() != info.bytes) {
                    runCatching { tmp.delete() }
                    return@synchronized false
                }
                if (!tmp.renameTo(target)) {
                    runCatching { tmp.delete() }
                    return@synchronized false
                }
                true
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                false
            }
        }
    }

    override fun verifyAndRepair(): PackVerification {
        var checked = 0
        var present = 0
        var repaired = 0
        var missing = 0
        var wrongSize = 0
        var unrepairable = 0
        for (pack in installed()) {
            val base = File(rootDir(), pack.id).canonicalFile
            for (info in pack.manifest.entries) {
                checked++
                val target = File(base, info.path)
                val canonical = target.canonicalFile
                if (!canonical.path.startsWith(base.path + File.separator)) {
                    unrepairable++
                    continue
                }
                if (canonical.isFile) {
                    if (info.bytes > 0 && canonical.length() != info.bytes) wrongSize++ else present++
                    continue
                }
                // Old packs kept their media inside the source ZIP. Pull it out now so readers
                // never have to do a lazy extraction during a question review.
                if (info.isLazy && materialise(pack.id, canonical, info.path)) repaired++
                else if (info.isLazy) unrepairable++ else missing++
            }
        }
        return PackVerification(checked, present, repaired, missing, wrongSize, unrepairable)
    }

    override fun remove(id: String): Boolean {
        if (!validId(id)) return false
        val dir = File(rootDir(), id)
        val ok = dir.isDirectory && dir.deleteRecursively()
        invalidate()
        return ok
    }

    override fun invalidate() = synchronized(lock) {
        byDir.clear()
        all = null
    }

    private fun read(dir: File): InstalledPack? {
        val manifestFile = File(dir, PackJson.MANIFEST)
        if (!manifestFile.isFile) return null
        val mtime = manifestFile.lastModified()
        val length = manifestFile.length()
        byDir[dir.name]?.let { if (it.mtime == mtime && it.length == length) return it.pack }
        val text = runCatching { manifestFile.readText() }.getOrNull() ?: return null
        val manifest = parseManifest(text) ?: return null
        if (manifest.id.isBlank() || manifest.id != dir.name) return null
        // The manifest already records the installed size: walking tens of thousands of files on
        // every list would make the Modules screen crawl. Only a manifest without it is measured.
        val bytes = if (manifest.installBytes > 0) manifest.installBytes
        else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val pack = InstalledPack(manifest, dir.absolutePath, bytes)
        byDir[dir.name] = Cached(mtime, length, pack)
        return pack
    }

    private fun parseManifest(text: String): PackManifest? {
        // v3
        if (text.contains(""medos.resource.v3"") || text.contains(""schemaVersion":3") || text.contains(""schemaVersion": 3")) {
            val v3 = runCatching { ResourceV3Json.format.decodeFromString<ResourceManifestV3>(text) }.getOrNull()
            if (v3 != null && v3.id.isNotBlank()) return v3.toPackManifest()
        }
        return runCatching { PackJson.format.decodeFromString<PackManifest>(text) }.getOrNull()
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

    companion object {
        /** Process-wide so a converter's private installer reaches the same UI sink. */
        private var liveLog: ((String) -> Unit)? = null
        private const val MAX_LOG_BYTES = 512 * 1024
    }

    override fun setLogSink(sink: ((String) -> Unit)?) {
        liveLog = sink
    }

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
            val entry = zip.getEntry(PackJson.MANIFEST) ?: return@runCatching null
            PackJson.format.decodeFromString<PackManifest>(
                zip.getInputStream(entry).readBytes().decodeToString(),
            )
        }
    }.getOrNull() ?: readManifestViaCentralDirectory(zipPath)

    /** ZIP64 archives can defeat ZipFile; read just the manifest entry through our own reader. */
    private fun readManifestViaCentralDirectory(zipPath: String): PackManifest? = runCatching {
        val entry = ZipCrypto.entries(zipPath) { it == PackJson.MANIFEST }.firstOrNull() ?: return@runCatching null
        ZipCrypto.open(zipPath, entry, ZipCrypto.Keys(0, 0, 0)).use { input ->
            PackJson.format.decodeFromString<PackManifest>(input.readBytes().decodeToString())
        }
    }.getOrNull()

    override fun importFile(
        path: String, progress: (ImportProgress) -> Unit, secret: String?,
    ): PackImportResult {
        val file = File(path)
        if (!file.isFile) return PackImportResult("", false, "File not found: ${file.name}")
        return when (kindOf(file.name)) {
            // A zip with a MedOS manifest is already a finished pack. A raw PC-data zip and a
            // bare .db go through the on-device converter: it compacts them, keeps FTS3/FTS4/FTS5,
            // strips the one unsupported spellfix1 index, hashes the result and installs it.
            PackFileKind.Zip -> when {
                readManifest(path) != null -> importZip(file, progress)
                // The universal PC-data archive is ZipCrypto encrypted. Ask for its password before
                // touching the payload; the central directory alone tells us it needs one.
                runCatching { ZipCrypto.hasEncryptedEntry(path) }.getOrDefault(false) && secret.isNullOrBlank() ->
                    PackImportResult(
                        "", false,
                        "${file.name} is password-protected. Enter its password, or the three archive keys, to import it.",
                        failure = PackImportFailure.Encrypted,
                    )
                else -> convertOnDevice(file, progress, secret)
            }
            PackFileKind.Database -> convertOnDevice(file, progress, secret)
            null -> PackImportResult(
                "", false,
                "${file.name} is not a pack: import a .zip pack or a SQLite .db file",
            )
        }
    }

    /** Route raw user data through the converter so no desktop step is ever required. */
    private fun convertOnDevice(file: File, progress: (ImportProgress) -> Unit, secret: String?): PackImportResult {
        val outcome = DeviceConverter(store).convert(file.absolutePath, { p ->
            progress(ImportProgress(p.file, p.stage, p.index, p.count, p.bytes, p.totalBytes))
        }, { false }, secret = secret)
        val id = if (kindOf(file.name) == PackFileKind.Database) databaseId(file.name) else ""
        return PackImportResult(id, outcome.ok, outcome.message, failure = outcome.failure)
    }

    override fun appendLog(line: String) {
        // Live first: the Logs sheet shows each bad entry while the import is still running.
        liveLog?.invoke(line)
        runCatching {
            val packs = File(store.root)
            val folder = packs.parentFile ?: packs
            folder.mkdirs()
            val log = File(folder, "import.log")
            // A 10 GB import with thousands of bad entries must not grow without bound.
            if (log.length() > MAX_LOG_BYTES) log.writeBytes(log.readBytes().takeLast(MAX_LOG_BYTES.toInt() / 2).toByteArray())
            log.appendText(line + "\n")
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

    fun importZip(zipFile: File, progress: (ImportProgress) -> Unit = {}): PackImportResult {
        java.util.zip.ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.getEntry(PackJson.MANIFEST)
                ?: return PackImportResult("", false, "${zipFile.name} has no ${PackJson.MANIFEST}; not a MedOS pack")
            val manifestText = runCatching { zip.getInputStream(manifestEntry).readBytes().decodeToString() }
                .getOrNull() ?: return PackImportResult("", false, "The manifest in ${zipFile.name} could not be read")
            // v3 detection
            if (manifestText.contains("\"schema\"") && manifestText.contains("medos.resource.v3")) {
                return importV3Zip(zip, zipFile, manifestText, progress)
            }
            val manifest = runCatching {
                PackJson.format.decodeFromString<PackManifest>(manifestText)
            }.getOrNull() ?: return PackImportResult("", false, "The manifest in ${zipFile.name} could not be read")
            if (manifest.schemaVersion == 3) {
                return importV3Zip(zip, zipFile, manifestText, progress)
            }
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

            val totalFiles = expected.size
            val totalBytes = if (manifest.installBytes > 0) manifest.installBytes else expected.values.sumOf { it.bytes }
            progress(ImportProgress(zipFile.name, "unpacking", 0, totalFiles, 0, totalBytes))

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
                    // Every 32 files is often enough to look live without flooding the UI thread.
                    if (files % 32 == 0 || files == totalFiles) {
                        progress(ImportProgress(zipFile.name, "verifying", files, totalFiles, bytes, totalBytes))
                    }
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

    private fun importV3Zip(zip: java.util.zip.ZipFile, zipFile: File, manifestText: String, progress: (ImportProgress) -> Unit): PackImportResult {
        val v3 = runCatching { ResourceV3Json.format.decodeFromString<ResourceManifestV3>(manifestText) }
            .getOrNull() ?: return PackImportResult("", false, "The v3 manifest in ${zipFile.name} could not be read")
        if (v3.schemaVersion != ResourceV3Json.SCHEMA_VERSION && v3.schema != ResourceV3Json.SCHEMA) {
            return PackImportResult(v3.id, false, "Unsupported v3 schema: ${v3.schema} ${v3.schemaVersion}")
        }
        if (!JvmPackStore.validId(v3.id)) {
            return PackImportResult(v3.id, false, "The pack id ${v3.id} is not valid")
        }
        val expected = v3.files.associateBy { it.path }
        if (expected.size != v3.files.size) {
            return PackImportResult(v3.id, false, "The manifest lists the same file twice")
        }
        val root = File(store.root).apply { mkdirs() }
        val needed = v3.installBytes + (v3.installBytes / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(v3.id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }
        val totalFiles = expected.size
        val totalBytes = if (v3.installBytes > 0) v3.installBytes else expected.values.sumOf { it.bytes }
        progress(ImportProgress(zipFile.name, "unpacking", 0, totalFiles, 0, totalBytes))
        val tmp = File(root, ".import-${v3.id}-${System.nanoTime()}")
        var files = 0
        var bytes = 0L
        try {
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory || e.name == PackJson.MANIFEST) continue
                val safe = safeRelative(e.name)
                    ?: return PackImportResult(v3.id, false, "Unsafe path in the pack: ${e.name}")
                val want = expected[safe]
                    ?: return PackImportResult(v3.id, false, "The pack contains ${safe}, which its manifest does not list")
                val diskRel = safe.removePrefix("files/")
                val out = File(tmp, diskRel)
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
                    return PackImportResult(v3.id, false, "$safe is $size bytes, the manifest says ${want.bytes}")
                }
                val got = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
                if (!got.equals(want.sha256, ignoreCase = true)) {
                    return PackImportResult(v3.id, false, "$safe does not match its SHA-256 in the manifest")
                }
                files++
                bytes += size
                if (files % 32 == 0 || files == totalFiles) {
                    progress(ImportProgress(zipFile.name, "verifying", files, totalFiles, bytes, totalBytes))
                }
            }
            val missing = expected.keys.filter { !File(tmp, it.path.removePrefix("files/")).isFile }
            if (missing.isNotEmpty()) {
                return PackImportResult(v3.id, false, "The pack is missing ${missing.size} file(s), e.g. ${missing.first()}")
            }
            // Keep the original v3 manifest for forward compatibility.
            File(tmp, PackJson.MANIFEST).writeText(manifestText)
            val moved = moveIntoPlace(tmp, v3.id)
            if (moved != null) return moved
            return PackImportResult(v3.id, true, "Installed ${v3.title.ifBlank { v3.id }}", bytes, files)
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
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
    private fun importDatabase(source: File, progress: (ImportProgress) -> Unit = {}): PackImportResult {
        val id = databaseId(source.name)
        val root = File(store.root).apply { mkdirs() }
        val needed = source.length() + (source.length() / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }

        val tmp = File(root, ".import-$id-${System.nanoTime()}")
        val rel = "data/${source.name}"
        progress(ImportProgress(source.name, "copying", 0, 1, 0, source.length()))
        try {
            val out = File(tmp, rel)
            out.parentFile?.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            var lastReport = 0L
            source.inputStream().use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        bytes += n
                        // A bare .db can be gigabytes; report per 32 MB so the bar moves.
                        if (bytes - lastReport >= 32L shl 20) {
                            lastReport = bytes
                            progress(ImportProgress(source.name, "copying", 0, 1, bytes, source.length()))
                        }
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

            progress(ImportProgress(source.name, "reading tables", 0, 1, bytes, source.length()))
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

    /**
     * Install a pack a converter already built in [tmp] (manifest written, files hashed). Reuses the
     * same atomic swap as a normal import, so a failure leaves the previously installed pack intact.
     */
    internal fun commitPack(tmp: File, id: String, bytes: Long, files: Int, title: String): PackImportResult {
        val failure = moveIntoPlace(tmp, id)
        if (failure != null) return failure
        return PackImportResult(id, true, "Converted and installed $title", bytes, files)
    }

    /**
     * Bounded read connection: a small page cache and disk-backed temp storage. Left at SQLite's
     * defaults, count(*) over a multi-billion-row FTS table can ask for more native memory than
     * Android grants one app, and the allocator aborts the process instead of throwing.
     */
    private fun openReadDb(path: String) = BundledSQLiteDriver().open(path).apply {
        runCatching { prepare("PRAGMA cache_size=-32768").use { it.step() } }
        runCatching { prepare("PRAGMA temp_store=FILE").use { it.step() } }
        runCatching { prepare("PRAGMA mmap_size=0").use { it.step() } }
    }

    /** Table names and row counts read from the file itself. Empty when it is not a database. */
    internal fun tableCounts(db: File): List<PackTableInfo> = runCatching {
        val connection = openReadDb(db.absolutePath)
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

    /** Table names without row counts — the safe choice for a database too large to count. */
    internal fun tableNames(db: File): List<PackTableInfo> = runCatching {
        val connection = openReadDb(db.absolutePath)
        try {
            val out = ArrayList<PackTableInfo>()
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            ).use { st ->
                while (st.step()) out += PackTableInfo(st.getText(0), null)
            }
            out
        } finally {
            runCatching { connection.close() }
        }
    }.getOrDefault(emptyList())

    internal fun sha256(file: File): String {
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
    internal fun databaseId(fileName: String): String {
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
    internal fun databaseVersion(db: File): String = "${db.length()}-${db.lastModified()}"

    internal fun titleFor(fileName: String): String = fileName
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
        // Deleting a replaced multi-GB pack can take seconds and would otherwise hold up the
        // import thread after the new pack is already live. Do it on a daemon thread: the new
        // pack is fully in place, so nothing depends on the old folder any more.
        if (old.exists()) {
            Thread {
                runCatching { old.deleteRecursively() }
            }.apply { isDaemon = true; name = "medos-old-pack-cleanup"; start() }
        }
        // The folder list and manifest cache are now stale; the next read must see this pack.
        store.invalidate()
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
