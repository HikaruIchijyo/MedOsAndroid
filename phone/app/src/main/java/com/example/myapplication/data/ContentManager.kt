package com.example.myapplication.data

import android.content.Context
import android.os.StatFs
import com.example.myapplication.data.AppLog as Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class ArtifactReplacementResult(
    val installed: Boolean,
    val artifactsChanged: Boolean,
)

/** Replace a fully downloaded artifact while reporting cache invalidation separately from success. */
internal fun replaceDownloadedArtifact(target: File, partial: File): ArtifactReplacementResult {
    val hadInstalledArtifact = target.exists()
    if (hadInstalledArtifact && !runCatching(target::delete).getOrDefault(false)) {
        runCatching(partial::delete)
        return ArtifactReplacementResult(installed = false, artifactsChanged = false)
    }
    val installed = runCatching { partial.renameTo(target) }.getOrDefault(false)
    if (!installed) runCatching(partial::delete)
    return ArtifactReplacementResult(
        installed = installed,
        artifactsChanged = hadInstalledArtifact || installed,
    )
}

/**
 * On-device content manager — lets the user keep only what they need.
 *
 *  • Inventory of what's installed under <externalFilesDir>/data/<group>, with sizes.
 *  • Offload (delete) a qbank bank or a whole module folder to free space.
 *  • Pull books back from a MedOS desktop on the same LAN (reuses SyncManager
 *    discovery + the desktop /content endpoints).
 *
 * Deletes are sandboxed to the data dir; DB handles are closed first so a delete
 * can't race an open SQLite file.
 */
object ContentManager {
    private const val TAG = "ContentManager"
    private const val HTTP_TIMEOUT = 8000

    data class Group(
        val key: String,        // display key, e.g. "qbank/step1"
        val label: String,
        val kind: String,       // qbank | qbank-pack | library-pack | pack | module | books
        val sizeBytes: Long,
        val relativePath: String = key,   // path under rootPath
        val rootPath: String? = null,     // absolute data root; null = default root
    )

    data class RemoteBook(val path: String, val title: String, val folder: String, val sizeBytes: Long)

    // Top-level module folders we recognise (relPath -> label).
    private val MODULES = listOf(
        "uptodate" to "UpToDate",
        "amboss" to "AMBOSS library",
        "drugs" to "Drug reference",
        "umls" to "UMLS",
        "concepts" to "Concept tags",
        "firstaid" to "First Aid",
        "search" to "Global search",
        "glossary" to "Glossary",
        "reference" to "Reference",
        "lexi" to "Lexicomp calc",
    )

    private fun bankLabel(key: String): String = when (key) {
        "step1" -> "UWorld Step 1"; "step2" -> "UWorld Step 2"; "step3" -> "UWorld Step 3"
        "amboss-step1" -> "AMBOSS Step 1"; "amboss-step2" -> "AMBOSS Step 2"; "amboss-step3" -> "AMBOSS Step 3"
        "amboss-abim-2025" -> "AMBOSS Internal Medicine (ABIM) 2025"
        "uworld-abim-2026-march" -> "UWorld Internal Medicine (ABIM) 2026"
        else -> humanisedKey(key)
    }

    /** "mingming-cardio-2026" -> "Mingming Cardio 2026", for packs without a manifest label. */
    internal fun humanisedKey(key: String): String = key
        .replace('-', ' ')
        .replace('_', ' ')
        .split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
        .ifBlank { key }

    private fun dataDir(context: Context): File = DatabaseManager.getDataDir(context)

    private fun folderSize(f: File): Long =
        if (!f.exists()) 0L
        else if (f.isFile) f.length()
        else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Everything currently installed on this device, with sizes. */
    fun inventory(context: Context): List<Group> = inventory(DatabaseManager.dataDirectories(context))

    /**
     * The same inventory against explicit data roots, so the scan is host-testable.
     *
     * A pack is listed once, using the same discovery rules as playback: `qbank/` wins over a
     * same-key `local-databases/` folder, and a folder without a usable database is invisible.
     */
    internal fun inventory(roots: List<File>): List<Group> {
        val out = mutableListOf<Group>()
        val claimed = mutableSetOf<String>()

        // QBanks and legacy folders, from every root.
        for (pack in MingMingPacks.discoverQbankPacks(roots)) {
            val parent = pack.directory.parentFile ?: continue
            val root = parent.parentFile ?: continue
            claimed += pack.key
            out.add(
                Group(
                    key = "${parent.name}/${pack.directory.name}",
                    label = pack.displayName ?: bankLabel(pack.key),
                    kind = if (pack.legacy) "qbank" else "qbank-pack",
                    sizeBytes = folderSize(pack.directory),
                    relativePath = "${parent.name}/${pack.directory.name}",
                    rootPath = root.absolutePath,
                ),
            )
        }

        // Non-qbank MingMing packs live in local-databases/ and are "modules" too.
        for (root in roots) {
            val parent = File(root, "local-databases")
            parent.listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { directory ->
                    val pack = MingMingPacks.scan(directory) ?: return@forEach
                    if (pack.isQbank || !claimed.add(pack.key)) return@forEach
                    out.add(
                        Group(
                            key = "local-databases/${directory.name}",
                            label = pack.displayName ?: pack.key,
                            kind = if (pack.manifest?.type == MingMingManifest.TYPE_LIBRARY) "library-pack" else "pack",
                            sizeBytes = folderSize(directory),
                            relativePath = "local-databases/${directory.name}",
                            rootPath = root.absolutePath,
                        ),
                    )
                }
        }

        // Library (books) and known modules: first root that has them wins.
        for (root in roots) {
            if (out.none { it.kind == "books" }) {
                val books = File(root, "library").takeIf { it.exists() } ?: File(root, "books")
                if (books.exists()) {
                    out.add(
                        Group(
                            key = books.relativeToOrSelf(root).path.replace('\\', '/'),
                            label = "Library (books)",
                            kind = "books",
                            sizeBytes = folderSize(books),
                            relativePath = books.relativeToOrSelf(root).path.replace('\\', '/'),
                            rootPath = root.absolutePath,
                        ),
                    )
                }
            }
            for ((rel, label) in MODULES) {
                if (out.any { it.relativePath == rel && it.kind == "module" }) continue
                val dir = File(root, rel)
                if (dir.exists()) {
                    out.add(
                        Group(
                            key = rel,
                            label = label,
                            kind = "module",
                            sizeBytes = folderSize(dir),
                            relativePath = rel,
                            rootPath = root.absolutePath,
                        ),
                    )
                }
            }
        }
        return out.sortedByDescending { it.sizeBytes }
    }

    fun freeBytes(context: Context): Long = try {
        val st = StatFs(dataDir(context).absolutePath)
        st.availableBlocksLong * st.blockSizeLong
    } catch (_: Exception) { 0L }

    fun usedBytes(context: Context): Long = inventory(context).sumOf { it.sizeBytes }

    /** Offload a group from its own data root. Returns true if the folder is gone afterward. */
    fun delete(context: Context, group: Group): Boolean {
        val root = group.rootPath?.let(::File) ?: dataDir(context)
        return delete(root, group.relativePath)
    }

    /** Offload a path under the default data root. */
    fun delete(context: Context, relPath: String): Boolean =
        delete(context, Group(relPath, relPath, "module", 0L, relativePath = relPath))

    /** Root-scoped delete, so tests can exercise the guard without an Android Context. */
    internal fun delete(root: File, relativePath: String): Boolean {
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, relativePath).canonicalFile
        if (target == canonicalRoot || !target.path.startsWith(canonicalRoot.path + File.separator)) {
            Log.w(TAG, "refusing delete outside data dir: $relativePath"); return false
        }
        DatabaseManager.invalidateArtifactState()
        val deleted = try { (!target.exists()) || target.deleteRecursively() } catch (e: Exception) {
            Log.e(TAG, "delete failed: $relativePath", e); false
        }
        DatabaseManager.invalidateArtifactState()
        return deleted
    }

    fun isBookOnDevice(context: Context, relPath: String): Boolean {
        val root = dataDir(context)
        return File(File(root, "library/books"), relPath).exists() || File(File(root, "books"), relPath).exists()
    }

    // ── Desktop pull ─────────────────────────────────────────────────────────
    fun fetchRemoteBooks(peer: SyncManager.Peer): List<RemoteBook> {
        val raw = httpGet("http://${peer.ip}:${peer.port}/content/books") ?: return emptyList()
        return try {
            val arr = JSONObject(raw).optJSONArray("books") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let {
                    RemoteBook(it.optString("path"), it.optString("title"), it.optString("folder"), it.optLong("size"))
                }
            }
        } catch (e: Exception) { Log.w(TAG, "fetchRemoteBooks: ${e.message}"); emptyList() }
    }

    /** Download one book into data/library/books/<relPath>. onProgress(0..1). */
    fun downloadBook(
        context: Context,
        peer: SyncManager.Peer,
        relPath: String,
        onProgress: (Float) -> Unit = {},
    ): Boolean {
        val booksRoot = File(dataDir(context), "library/books")
        val target = File(booksRoot, relPath)
        target.parentFile?.mkdirs()
        val tmp = File(target.absolutePath + ".part")
        var conn: HttpURLConnection? = null
        var artifactsMayHaveChanged = false
        val downloaded = try {
            val url = "http://${peer.ip}:${peer.port}/content/book?path=" +
                URLEncoder.encode(relPath, "UTF-8")
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = HTTP_TIMEOUT; readTimeout = HTTP_TIMEOUT; requestMethod = "GET"
            }
            if (conn.responseCode != 200) { Log.w(TAG, "download ${conn.responseCode} for $relPath"); return false }
            val total = conn.contentLengthLong.coerceAtLeast(1)
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int; var done = 0L
                    while (input.read(buf).also { read = it } >= 0) {
                        out.write(buf, 0, read); done += read
                        onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            replaceDownloadedArtifact(target, tmp).also { replacement ->
                artifactsMayHaveChanged = replacement.artifactsChanged
            }.installed
        } catch (e: Exception) {
            Log.e(TAG, "downloadBook failed: $relPath", e); tmp.delete(); false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
        if (artifactsMayHaveChanged) DatabaseManager.invalidateArtifactState()
        return downloaded
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = HTTP_TIMEOUT; readTimeout = HTTP_TIMEOUT; requestMethod = "GET"
            }
            if (conn.responseCode != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) { Log.w(TAG, "GET $urlStr: ${e.message}"); null }
        finally { try { conn?.disconnect() } catch (_: Exception) {} }
    }

    fun humanSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble(); var u = 0
        while (v >= 1024 && u < units.lastIndex) { v /= 1024; u++ }
        return if (u >= 3) String.format("%.2f %s", v, units[u]) else String.format("%.0f %s", v, units[u])
    }
}
