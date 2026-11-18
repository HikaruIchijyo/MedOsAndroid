package com.medos.mobile.data.packs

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
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.map { PackFile(it.absolutePath, it.name, it.length()) }
            ?: emptyList()
    }

    override fun pending(folder: String): List<PackFile> = findPacks(folder).filter { zip ->
        val manifest = readManifest(zip.path) ?: return@filter true
        val installed = store.find(manifest.id) ?: return@filter true
        installed.manifest.version != manifest.version || installed.manifest.installBytes != manifest.installBytes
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

    override fun importZip(zipPath: String): PackImportResult {
        val zipFile = File(zipPath)
        if (!zipFile.isFile) return PackImportResult("", false, "File not found: ${zipFile.name}")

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

                val target = File(root, manifest.id)
                val old = File(root, ".old-${manifest.id}-${System.nanoTime()}")
                if (target.exists() && !target.renameTo(old)) {
                    return PackImportResult(manifest.id, false, "Could not replace the installed ${manifest.id} pack")
                }
                if (!tmp.renameTo(target)) {
                    if (old.exists()) old.renameTo(target)
                    return PackImportResult(manifest.id, false, "Could not move the pack into place")
                }
                old.deleteRecursively()
                return PackImportResult(manifest.id, true, "Installed ${manifest.title.ifBlank { manifest.id }}", bytes, files)
            } finally {
                if (tmp.exists()) tmp.deleteRecursively()
            }
        }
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
