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
 *
 * A raw PC-data archive is imported as one module per [ModuleFamily]: every SQLite file of a
 * family (e.g. all four AMBOSS question banks plus the AMBOSS library) is compacted into a single
 * pack with several manifest entries, instead of littering the Modules screen with one pack per
 * file. As on the desktop, the whole folder is imported: sibling media (Q-bank images, bank icons,
 * HTML, PDF/EPUB, GLB, …) is copied verbatim at its original relative path and listed in the same
 * manifest, so the readers can resolve it. Only cache/scratch noise and formats the app has no
 * reader for (Anki collections) are skipped.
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

        /**
         * The desktop's exact exclusion list (pack_paths.py EXCLUDE_DIR_NAMES), lowercased here so
         * a differently-cased archive entry is treated the same way. Anything else under a shipped
         * folder is content, including the sibling images/HTML/PDFs a bank refers to at their
         * original relative paths.
         */
        private val CACHE_DIRS = setOf(
            ".downloads", "cache", "_fa_snippet_cache", "__pycache__", ".cache",
            "rxnorm_full_05042026", "wsa", "phone", "scratch", "archive", ".git",
            "collection.media", "node_modules",
        )
        /** Exact file names the desktop never ships, whatever folder they sit in (EXCLUDE_NAMES). */
        private val EXCLUDE_NAMES = setOf(
            "utdasset_decrypted.sqlite", "fcontentsearch.db", "utd_index.sqlite",
            "qbank_state.sqlite3", "anki_progress.sqlite", "anki_userdecks.sqlite",
            "users.sqlite", "sync_node.json", "user_content.json", "torrent_state.json",
            "status.json", "ctgov_cache.sqlite",
        )
        /** SQLite sidecars and logs are never content (EXCLUDE_SUFFIXES). */
        private val NOISE_SUFFIXES = listOf("-wal", "-shm", "-journal", ".log", ".pid", ".tmp", ".err")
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

    /** One database compacted into a family pack, with everything needed for its manifest entry. */
    private data class PreparedDb(
        val short: String,
        val rel: String,
        val rawBytes: Long,
        val bytes: Long,
        val sha: String,
        val tables: List<PackTableInfo>,
        val spellfix: Boolean,
    )

    private fun kindOf(name: String): PackFileKind? = when {
        name.endsWith(".db", true) || name.endsWith(".sqlite", true) || name.endsWith(".sqlite3", true) -> PackFileKind.Database
        name.endsWith(".zip", true) -> PackFileKind.Zip
        else -> null
    }

    /**
     * Mirrors the desktop's whole-folder walk: only cache/scratch noise is left out. A media file
     * beside a database is part of the module, not an optional extra — question explanations and
     * bank icons resolve it at its archive-relative path.
     */
    private fun isExcluded(name: String): Boolean {
        val n = name.replace('\\', '/').lowercase()
        if (n.endsWith("/")) return true
        val parts = n.split('/')
        val base = parts.lastOrNull() ?: return true
        if (base in EXCLUDE_NAMES) return true
        if (parts.any { it in CACHE_DIRS }) return true
        return NOISE_SUFFIXES.any { base.endsWith(it) }
    }

    /** A raw-zip entry worth looking at: not a directory marker and not cache/scratch noise. */
    private fun isRawContent(name: String) = !isExcluded(name)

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
     * Import a PC-data zip directly. Every SQLite database is grouped with its family and installed
     * as ONE module (AMBOSS, UWorld, UpToDate, Drugs, Library & Indexes, Question Banks, other data),
     * so a 40 GB archive produces a handful of meaningful packs instead of hundreds of loose ones.
     * Every non-database file in the same folders is copied into that module at its original
     * relative path — the desktop's whole-folder model — so embedded question images and bank icons
     * survive the import. Databases are compacted one at a time into a family's temp folder, so the archive is never
     * extracted all at once and a cancelled run leaves no half-built pack. A nested `.zip` (a pack
     * archive inside the big PC archive) is imported the same way. Formats the app cannot read —
     * Anki collections — are skipped with an honest message, and 0-byte stubs are never installed.
     */
    private fun convertRawZip(
        source: File, total: Long, secret: String?, onProgress: (Progress) -> Unit, check: () -> Unit,
    ): Outcome {
        val root = File(store.root).apply { mkdirs() }
        // commitPack's atomic swap expects the temp folder to be a DIRECT child of the packs root:
        // it renames <root>/.convert-* to <root>/<id>. A deeper temp tree cannot be swapped in.
        val temps = ArrayList<File>()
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
            val groups = LinkedHashMap<ModuleFamily, MutableList<RawEntry>>()
            val assets = LinkedHashMap<ModuleFamily, MutableList<RawEntry>>()
            val nested = ArrayList<Pair<Int, RawEntry>>()
            val unsupported = ArrayList<String>()
            val empty = ArrayList<String>()
            entries.forEachIndexed { index, entry ->
                val short = File(entry.name).name
                when {
                    ModuleFamily.unsupported(entry.name) -> unsupported += short
                    isNestedPackZip(entry.name) -> nested += (index to entry)
                    isDatabaseName(entry.name) -> {
                        if (entry.size <= 0) empty += short
                        else groups.getOrPut(ModuleFamily.groupFor(entry.name)) { ArrayList() } += entry
                    }
                    // Whole-folder import: a database's sibling media is part of the same module.
                    // The shared folder decides the group so a media file with no vendor word in
                    // its name never ends up in a different pack from the database that uses it.
                    entry.size > 0 -> assets.getOrPut(ModuleFamily.groupFor(entry.name)) { ArrayList() } += entry
                }
            }
            val dbCount = groups.values.sumOf { it.size }
            val assetCount = assets.values.sumOf { it.size }
            if (dbCount == 0 && assetCount == 0 && nested.isEmpty()) {
                val detail = buildString {
                    if (unsupported.isNotEmpty()) append(" Found ${unsupported.size} Anki file(s), which this app cannot read.")
                    if (empty.isNotEmpty()) append(" Found ${empty.size} empty database stub(s).")
                }
                return Outcome(
                    source.absolutePath, false,
                    "No supported content found in ${source.name}.$detail",
                )
            }

            val families = LinkedHashSet<ModuleFamily>().apply { addAll(groups.keys); addAll(assets.keys) }
            val totalUnits = dbCount + assetCount + nested.size
            var doneUnits = 0
            var doneBytes = 0L
            var installedDbs = 0
            var installedMedia = 0
            val upToDate = ArrayList<String>()
            val skipped = ArrayList<String>()
            val failed = ArrayList<String>()
            val processedSources = HashSet<String>()

            // ── one installed module per family ──
            for (family in families) {
                check()
                val dbs = groups[family].orEmpty()
                val medias = assets[family].orEmpty()
                processedSources += dbs.map { File(it.name).name.lowercase() }
                if (familyUpToDate(family, dbs, medias)) {
                    upToDate += "${family.title} (${dbs.size + medias.size})"
                    doneUnits += dbs.size + medias.size
                    doneBytes += (dbs + medias).sumOf { it.size }
                    onProgress(Progress(source.name, "already installed · ${family.title}", doneUnits, totalUnits, doneBytes, total))
                    continue
                }

                val famTmp = File(root, ".convert-${family.id}-${System.nanoTime()}").apply { mkdirs() }
                temps += famTmp
                val files = ArrayList<PackEntryInfo>()
                val tables = LinkedHashMap<String, List<PackTableInfo>>()
                val provenance = ArrayList<PackProvenance>()
                var installedBytes = 0L
                var okHere = 0
                var okMedia = 0
                val listed = HashSet<String>()

                for (db in dbs) {
                    check()
                    val short = File(db.name).name
                    val rel = relativePath(db.name)
                    onProgress(Progress(source.name, "${family.title} · $short", doneUnits, totalUnits, doneBytes, total))
                    try {
                        val extracted = File(famTmp, "_raw-$short")
                        copyZipEntry(db, extracted)
                        check()
                        val prepared = prepareDatabase(extracted, File(famTmp, rel), rel, onProgress, check,
                            { stage, bytes ->
                                onProgress(Progress(source.name, "$short · $stage", doneUnits, totalUnits,
                                    (doneBytes + bytes.coerceAtMost(db.size)).coerceAtMost(total), total))
                            }, short)
                        files += PackEntryInfo(rel, prepared.bytes, prepared.sha, "stored")
                        listed += rel
                        tables[rel] = prepared.tables
                        provenance += PackProvenance(short, 1, prepared.rawBytes)
                        installedBytes += prepared.bytes
                        okHere++
                        extracted.delete()
                    } catch (e: Cancelled) {
                        throw e
                    } catch (e: BadArchiveSecret) {
                        throw e
                    } catch (e: Exception) {
                        failed += "$short: ${e.message ?: "could not read this entry"}"
                    }
                    doneBytes += db.size
                    doneUnits++
                    onProgress(Progress(source.name, "${family.title} · $short", doneUnits, totalUnits, doneBytes, total))
                }

                // Sibling media sits beside a bank's database and is referenced at its original
                // relative path. Two strategies:
                //  - unencrypted entries read through our own ZIP reader are LEFT IN THE ZIP. The
                //    manifest records their offset/size/CRC and store.file() extracts on first
                //    access. This is the big speed win: a 10 GB archive of images is never copied
                //    or hashed at import time (plan A3). The source ZIP must stay on the device.
                //  - encrypted entries (and archives we can only read through ZipFile) are copied
                //    in one streaming pass that hashes as it writes (plan A1).
                // Throttle progress: tens of thousands of tiny media files would otherwise flood
                // the UI with one recomposition each.
                var lastMediaUi = 0L
                fun mediaProgress(stage: String, force: Boolean = false) {
                    val now = System.currentTimeMillis()
                    if (force || now - lastMediaUi >= 200) {
                        lastMediaUi = now
                        onProgress(Progress(source.name, stage, doneUnits, totalUnits, doneBytes, total))
                    }
                }
                val sourcePath = medias.firstOrNull()?.source?.zipPath.orEmpty()
                for (media in medias) {
                    check()
                    val short = File(media.name).name
                    val rel = relativePath(media.name)
                    if (!listed.add(rel)) {
                        skipped += "$short: duplicate path $rel"
                        doneBytes += media.size
                        doneUnits++
                        continue
                    }
                    mediaProgress("${family.title} · $short")
                    val lazySource = media.source?.takeIf { it.entry.flags and 1 == 0 }
                    if (lazySource != null) {
                        // No copy, no hash, no I/O beyond the central directory we already read.
                        files += lazyEntry(rel, media, lazySource)
                        installedBytes += media.size
                        okMedia++
                        doneBytes += media.size
                        doneUnits++
                        continue
                    }
                    val out = File(famTmp, rel)
                    try {
                        val (bytes, sha) = copyZipEntryHashed(media, out)
                        check()
                        files += PackEntryInfo(rel, bytes, sha, "stored")
                        installedBytes += bytes
                        okMedia++
                    } catch (e: Cancelled) {
                        throw e
                    } catch (e: BadArchiveSecret) {
                        throw e
                    } catch (e: Exception) {
                        runCatching { out.delete() } // a corrupt entry must not leave a partial file
                        val detail = e.message ?: "could not read this entry"
                        failed += "$short: $detail"
                        // A2: surface each bad entry in the log instead of burying it in the summary.
                        installer.appendLog("${source.name}: media $short: $detail")
                    }
                    doneBytes += media.size
                    doneUnits++
                }
                mediaProgress("${family.title} · media done", force = true)

                if (okHere > 0 || okMedia > 0) {
                    val today = java.time.LocalDate.now().toString()
                    val manifest = PackManifest(
                        schemaVersion = PackJson.SCHEMA_VERSION,
                        id = family.id,
                        title = family.title,
                        summary = buildString {
                            append("Installed from ${source.name}")
                            if (okHere > 0) append(" · $okHere database${if (okHere == 1) "" else "s"}")
                            if (okMedia > 0) append(" · $okMedia media file${if (okMedia == 1) "" else "s"}")
                        },
                        source = source.name,
                        licence = "imported by the user",
                        version = "${(dbs + medias).sumOf { it.size }}-$today",
                        generated = today,
                        installBytes = installedBytes,
                        // Recorded only when at least one lazy entry actually points at it.
                        sourcePath = if (files.any { it.isLazy }) sourcePath else "",
                        entries = files,
                        tables = tables,
                        provenance = provenance,
                    )
                    File(famTmp, PackJson.MANIFEST).writeText(
                        PackJson.format.encodeToString(PackManifest.serializer(), manifest),
                    )
                    check()
                    onProgress(Progress(source.name, "installing ${family.title}", doneUnits, totalUnits, doneBytes, total))
                    val result = installer.commitPack(famTmp, family.id, installedBytes, okHere + okMedia, family.title)
                    if (result.ok) {
                        installedDbs += okHere
                        installedMedia += okMedia
                    } else failed += "${family.title}: ${result.message}"
                }
                famTmp.deleteRecursively()
            }

            // ── nested already-built packs import on their own ──
            nested.forEach { (index, entry) ->
                check()
                val short = File(entry.name).name
                onProgress(Progress(source.name, "extracting $short", doneUnits, totalUnits, doneBytes, total))
                try {
                    val packed = File(root, ".convert-nested-$index-${System.nanoTime()}-$short")
                    temps += packed
                    copyZipEntry(entry, packed)
                    check()
                    val scale = entry.size.toFloat() / packed.length().coerceAtLeast(1)
                    val outcome = convertZip(packed, packed.length(), null, { p ->
                        val inside = (p.bytes.toFloat() * scale).toLong().coerceIn(0, entry.size)
                        onProgress(Progress(source.name, p.stage, doneUnits, totalUnits,
                            (doneBytes + inside).coerceAtMost(total), total))
                    }, check)
                    if (outcome.ok) installedDbs++ else skipped += "$short: ${outcome.message}"
                    packed.delete()
                } catch (e: Cancelled) {
                    throw e
                } catch (e: BadArchiveSecret) {
                    throw e
                } catch (e: Exception) {
                    failed += "$short: ${e.message ?: "could not read this entry"}"
                }
                doneBytes += entry.size
                doneUnits++
                onProgress(Progress(source.name, "done $short", doneUnits, totalUnits, doneBytes, total))
            }

            // Old per-file converter packs are superseded by the new grouped modules.
            removeSuperseded(processedSources)

            val parts = mutableListOf(
                "$installedDbs database${if (installedDbs == 1) "" else "s"}" +
                    (if (installedMedia > 0) " and $installedMedia media file${if (installedMedia == 1) "" else "s"}" else "") +
                    " installed from ${source.name}",
            )
            if (upToDate.isNotEmpty()) parts += "${upToDate.size} module${if (upToDate.size == 1) "" else "s"} already installed (${upToDate.joinToString(", ")})"
            if (unsupported.isNotEmpty()) parts += "skipped ${unsupported.size} unsupported file${if (unsupported.size == 1) "" else "s"} (Anki / thumbnails)"
            if (empty.isNotEmpty()) parts += "skipped ${empty.size} empty database${if (empty.size == 1) "" else "s"}"
            if (skipped.isNotEmpty()) parts += "${skipped.size} skipped (${skipped.take(2).joinToString("; ")})"
            if (failed.isNotEmpty()) parts += "${failed.size} unreadable (${failed.take(3).joinToString("; ")})"
            val ok = installedDbs > 0 || installedMedia > 0 || upToDate.isNotEmpty()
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
            temps.forEach { it.deleteRecursively() }
        }
    }

    /**
     * True when the installed family module already holds every database at the same raw size and
     * every sibling media file at its original path. A pack imported by the old DB-only converter
     * therefore fails this check and is rebuilt with its media — which is the point of the fix.
     */
    private fun familyUpToDate(family: ModuleFamily, dbs: List<RawEntry>, media: List<RawEntry>): Boolean {
        val pack = store.find(family.id) ?: return false
        val want = HashMap<String, Long>()
        for (db in dbs) {
            val name = File(db.name).name.lowercase()
            if (want.put(name, db.size) != null) return false // duplicate names: rebuild to be safe
        }
        val have = HashMap<String, Long>()
        pack.manifest.provenance.forEach { have[it.source.lowercase()] = it.bytes }
        if (!want.all { (name, size) -> have[name] == size }) return false
        val mediaPaths = media.map { relativePath(it.name) }.toSet()
        if (mediaPaths.size != media.size) return false
        val listed = pack.manifest.entries.map { it.path }.toSet()
        return mediaPaths.all { it in listed }
    }

    /**
     * Remove a legacy one-file-per-database converter pack once its database has been folded into
     * a grouped module. Only packs that were themselves compacted on device (our own converter)
     * and whose single source file is one we just processed are touched — official packs and
     * manually imported databases are left alone.
     */
    private fun removeSuperseded(processed: Set<String>) {
        if (processed.isEmpty()) return
        val familyIds = ModuleFamily.entries.map { it.id }.toSet()
        store.installed().toList().forEach { pack ->
            val m = pack.manifest
            if (m.id in familyIds || m.entries.size != 1) return@forEach
            if (!m.summary.startsWith("Compacted on device")) return@forEach
            if (m.source.substringAfterLast('/').lowercase() in processed) store.remove(pack.id)
        }
    }

    /** Manifest-relative path: keep enough of the archive directory to avoid name collisions. */
    private fun relativePath(entryName: String): String {
        var p = entryName.replace('\\', '/').trimStart('/')
        if (p.startsWith("MedOS/", ignoreCase = true)) p = p.substring(6)
        if (p.startsWith("data/", ignoreCase = true)) p = p.substring(5)
        // Media entries are now copied verbatim from an untrusted archive: never let a crafted
        // path escape the pack's temp folder.
        val parts = p.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            .map { it.replace(Regex("[^A-Za-z0-9._() -]"), "_") }
        return "data/" + parts.joinToString("/")
    }

    /** Locator of one entry inside its source ZIP, used for lazy media extraction. */
    private data class RawZipSource(val zipPath: String, val entry: ZipCrypto.Entry)

    /** One database/nested-pack entry, with an opener that decrypts it on demand. */
    private class RawEntry(
        val name: String,
        val size: Long,
        val open: () -> java.io.InputStream,
        /** Non-null when read from our central-directory reader, so the file can be left in the ZIP. */
        val source: RawZipSource? = null,
    )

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
            val list = ZipCrypto.entries(source.absolutePath, ::isRawContent)
            return RawZip(list.map { e ->
                RawEntry(e.name, e.uncompressedSize,
                    open = { ZipCrypto.open(source.absolutePath, e, keys) },
                    source = RawZipSource(source.absolutePath, e))
            }) {}
        }
        // The phone and PC data archives are ZIP64 with tens of thousands of entries. Android's
        // ZipFile reports an "Invalid offset" and a handful of entries for those, while our own
        // central-directory reader handles both classic and ZIP64. Use it first, keep ZipFile as a
        // fallback for an unusual archive the reader cannot parse.
        val parsed = runCatching { ZipCrypto.entries(source.absolutePath, ::isRawContent) }.getOrNull()
        if (parsed != null) {
            val none = ZipCrypto.Keys(0, 0, 0)
            return RawZip(parsed.map { e ->
                RawEntry(e.name, e.uncompressedSize,
                    open = { ZipCrypto.open(source.absolutePath, e, none) },
                    source = RawZipSource(source.absolutePath, e))
            }) {}
        }
        val zip = java.util.zip.ZipFile(source)
        val list = zip.entries().toList().filter { e -> isRawContent(e.name) }
        return RawZip(list.map { e -> RawEntry(e.name, e.size, open = { zip.getInputStream(e) }) }) { zip.close() }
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

    /**
     * Copy an entry and compute its SHA-256 in the same pass. Used for media that must be copied
     * (encrypted entries, or archives read through ZipFile where no locator is available): the old
     * path wrote the file and then reopened it to hash it, two full reads of a multi-gigabyte entry.
     */
    private fun copyZipEntryHashed(entry: RawEntry, out: File): Pair<Long, String> {
        out.parentFile?.mkdirs()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        var size = 0L
        entry.open().use { input ->
            java.io.BufferedOutputStream(out.outputStream()).use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                    size += n
                }
            }
        }
        return size to digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    /** Build a lazy manifest entry from a source-ZIP locator; the file itself stays in the ZIP. */
    private fun lazyEntry(rel: String, media: RawEntry, source: RawZipSource) = PackEntryInfo(
        path = rel,
        bytes = media.size,
        sha256 = "",
        method = "lazy",
        zipOffset = source.entry.localOffset,
        zipCompressed = source.entry.compressedSize,
        zipUncompressed = source.entry.uncompressedSize,
        zipCrc = source.entry.crc,
        zipMethod = source.entry.method,
        zipFlags = source.entry.flags,
        zipName = source.entry.name,
    )

    private fun isNestedPackZip(name: String) = name.endsWith(".zip", true)

    private fun isDatabaseName(name: String) =
        name.endsWith(".db", true) || name.endsWith(".sqlite", true) || name.endsWith(".sqlite3", true)

    /** A single loose database dropped in the import folder: still installed as its own pack. */
    private fun convertDatabase(
        source: File, total: Long, onProgress: (Progress) -> Unit,
        check: () -> Unit, step: (String, Long) -> Unit,
    ): Outcome {
        val id = installer.databaseId(source.name)
        val root = File(store.root).apply { mkdirs() }
        val tmp = File(root, ".convert-$id-${System.nanoTime()}")
        try {
            val rel = relativePath(source.name)
            val p = prepareDatabase(source, File(tmp, rel), rel, onProgress, check, step, source.name)
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id,
                title = installer.titleFor(source.name.substringBeforeLast('.')),
                summary = if (p.spellfix) "Compacted on device from ${source.name} · spellfix1 index removed"
                          else "Compacted on device from ${source.name}",
                source = source.name,
                licence = "imported by the user",
                version = installer.databaseVersion(source),
                generated = java.time.LocalDate.now().toString(),
                installBytes = p.bytes,
                entries = listOf(PackEntryInfo(rel, p.bytes, p.sha, "stored")),
                tables = mapOf(rel to p.tables),
                provenance = listOf(PackProvenance(source.name, 1, p.rawBytes)),
            )
            File(tmp, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )
            check()
            step("installing", source.length())
            val result = installer.commitPack(tmp, id, p.bytes, 1, manifest.title)
            return Outcome(source.absolutePath, result.ok, result.message)
        } catch (e: Cancelled) {
            tmp.deleteRecursively()
            throw e
        } catch (e: Exception) {
            return Outcome(source.absolutePath, false, e.message ?: "Could not convert ${source.name}")
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /**
     * Compact [source] into [out] (a pack-relative SQLite file), hash it and read its table list.
     * This is the shared building block for both a single loose database and a family module; it
     * never commits anything, so a family can collect several of these into one manifest.
     */
    private fun prepareDatabase(
        source: File, out: File, rel: String, onProgress: (Progress) -> Unit,
        check: () -> Unit, step: (String, Long) -> Unit, displayName: String,
    ): PreparedDb {
        step("reading schema", 0)
        check()
        // Read sqlite_master before any write: a virtual table we cannot open must be reported,
        // not copied half-converted. This is a plain table read and works on any SQLite build.
        val schema = readSchema(source)
        val hasSpellfix = schema.any(::needsDesktopConversion)

        // A spellfix1 schema can stop SQLite from opening the file at all, so strip it from a
        // byte-for-byte staging copy first. The source is never modified; VACUUM INTO then
        // compacts the cleaned copy into the pack file.
        //
        // The staging copy must NOT sit under the pack's temp tree: commitPack() moves that whole
        // tree into the installed pack, so a staging folder there is installed as unlisted duplicate
        // databases. A real 10.87 GB import carried 1.8 GB of them. Keep it in the app's private
        // cache instead and delete it as soon as this database is done.
        val stagingRoot = File(System.getProperty("java.io.tmpdir", "."), "medos-staging-${System.nanoTime()}")
        val staging = if (hasSpellfix) {
            step("removing spellfix1 index", 0)
            val copy = File(stagingRoot, displayName)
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
                throw IllegalStateException(
                    "$displayName declares a spellfix1 table but its schema could not be updated on device; nothing was installed.",
                )
            }
            copy
        } else source

        try {
            step("compacting", source.length() / 2)
            check()
            // The pack file keeps the database's real name, not the temp name used while extracting
            // it from a raw archive — otherwise the manifest points at a file no user recognises.
            out.parentFile?.mkdirs()
            if (source.length() > LARGE_DB) {
                // A multi-GB FTS database needs more native memory to VACUUM than Android grants one
                // app; the allocator aborts the whole process (no catchable exception). [staging] is
                // already a complete SQLite database (a verbatim copy, or spellfix1 removed in place
                // via writable_schema), so copy it byte-for-byte. Every real row is preserved.
                copyFile(staging, out)
            } else {
                vacuumInto(staging, out)
            }
            check()

            // journal_mode=DELETE leaves no -wal/-shm sidecars to trip over on the next open.
            setDeleteJournal(out)
            check()

            step("hashing", source.length())
            val sha = installer.sha256(out)
            val bytes = out.length()
            check()

            step("reading tables", source.length())
            // count(*) on a huge FTS table is itself an unbounded native allocation. For a large
            // database report the table names without row counts rather than risk an abort.
            val tables = if (bytes > LARGE_DB) installer.tableNames(out) else installer.tableCounts(out)
            if (tables.isEmpty()) throw IllegalStateException("$displayName has no tables; it is not a SQLite database")

            return PreparedDb(displayName, rel, source.length(), bytes, sha, tables, hasSpellfix)
        } finally {
            stagingRoot.deleteRecursively()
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
