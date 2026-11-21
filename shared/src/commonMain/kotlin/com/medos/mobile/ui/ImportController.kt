package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.medos.mobile.data.AppData
import com.medos.mobile.data.LogLevel
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.pad2
import com.medos.mobile.data.packs.ImportProgress
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.PackImportFailure
import com.medos.mobile.data.packs.PackFile
import com.medos.mobile.data.packs.PackFileKind
import com.medos.mobile.data.packs.PackImportResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Importing packs, in one place instead of inside a screen.
 *
 * It lives as long as the app does: an import started from the Modules sheet keeps going when the
 * user closes the sheet or switches tab, and the log sheet can pop up over whatever screen they are
 * on. Every disk touch happens on [Dispatchers.IO] — scanning a folder of multi-GB archives, hashing
 * and unpacking them, listing installed packs — so the UI thread never waits for the SD card.
 */
class ImportController(
    private val repo: MedRepository,
    private val packs: PackSources?,
    private val data: AppData,
    private val scope: CoroutineScope,
) {

    /** Packs on disk, as of the last [refresh]. */
    var installed by mutableStateOf<List<InstalledPack>>(emptyList())
        private set

    /** Files in the import folder that are new or newer than what is installed. */
    var found by mutableStateOf<List<PackFile>>(emptyList())
        private set

    /** True once the import folder has been looked at, so "nothing waiting" can be said. */
    var scanned by mutableStateOf(false)
        private set

    /** The file being imported right now, null when idle. */
    var busy by mutableStateOf<PackFile?>(null)
        private set

    /** Live progress of [busy], reported from the importing thread. */
    var progress by mutableStateOf<ImportProgress?>(null)
        private set

    /** Results of this session's imports and removals, newest last. */
    var results by mutableStateOf<List<PackImportResult>>(emptyList())
        private set

    /** Newest first. Mirrored to `/sdcard/MedOs/import.log` so it survives the app. */
    val log = mutableStateListOf<String>()

    /** True while the import log sheet should be on screen (opened automatically by an import). */
    var sheetOpen by mutableStateOf(false)

    /** A pack the user asked to remove, waiting for the confirm dialog. */
    var removing by mutableStateOf<InstalledPack?>(null)

    /** Name of an encrypted archive waiting for the user's password, null when none is waiting. */
    var passwordRequest by mutableStateOf<String?>(null)
        private set

    /** Set when a supplied password did not unlock the archive, shown inside the password dialog. */
    var passwordError by mutableStateOf<String?>(null)
        private set

    /** The entered secret lives only here, for this session. Never logged, persisted or shared. */
    private var archiveSecret: String? = null

    /** The rest of the current batch, kept so a password prompt can pause and resume it. */
    private var pendingQueue: List<PackFile> = emptyList()

    /** A file the user picked explicitly: a periodic rescan must not replace it in [found]. */
    private var oneShot = false

    val importFolder: String get() = packs?.importFolder.orEmpty()
    val packsRoot: String get() = packs?.store?.root.orEmpty()
    val canImport: Boolean get() = packs != null
    val running: Boolean get() = busy != null

    init {
        refresh()
    }

    // ───────────── reading the device ─────────────

    /** Re-read the installed list. Cheap: the store caches manifests until they change. */
    fun refresh() {
        val p = packs ?: return
        scope.launch {
            installed = withContext(Dispatchers.IO) { p.store.installed() }
        }
    }

    /**
     * Look for new packs in the import folder. With [importNow] it goes straight on to importing
     * them — that is what the automatic import at start-up does.
     */
    fun scan(importNow: Boolean = false, showSheet: Boolean = true) {
        val p = packs ?: return
        scope.launch {
            val list = withContext(Dispatchers.IO) { p.installer.pending(p.importFolder) }
            if (!oneShot && pendingQueue.isEmpty()) found = list
            scanned = true
            if (!importNow) return@launch
            if (list.isEmpty()) {
                line("No new packs in ${p.importFolder}")
            } else {
                importAll(showSheet = showSheet)
            }
        }
    }

    /** Start-up path: find whatever the user dropped in the folder and import it quietly. */
    fun autoImport() = scan(importNow = true, showSheet = false)

    /**
     * Full device rescan: forget the cached manifests, re-read the installed packs and the import
     * folder, and reload every content list only when the set of installed packs actually changed.
     * Called by the Rescan button and by the app's periodic check; [silent] keeps the periodic run
     * from writing a log line when there is nothing new.
     */
    fun rescan(silent: Boolean = false) {
        val p = packs ?: return
        if (rescanning || busy != null) return
        rescanning = true
        scope.launch {
            try {
                val before = installed.map { "${it.id}:${it.manifest.version}" }.toSet()
                withContext(Dispatchers.IO) { p.store.invalidate() }
                val now = withContext(Dispatchers.IO) { p.store.installed() }
                val pending = withContext(Dispatchers.IO) { p.installer.pending(p.importFolder) }
                val after = now.map { "${it.id}:${it.manifest.version}" }.toSet()
                installed = now
                if (!oneShot && pendingQueue.isEmpty()) found = pending
                scanned = true
                if (after != before) {
                    repo.invalidate()
                    data.log(LogLevel.Info, "Packs", "Pack list changed · ${now.size} installed · ${pending.size} waiting")
                    line("Rescan · pack list changed · ${now.size} installed, ${pending.size} waiting")
                } else if (!silent) {
                    line("Rescan · no changes · ${now.size} installed, ${pending.size} waiting")
                }
            } finally {
                rescanning = false
            }
        }
    }

    private var rescanning = false

    // ───────────── importing ─────────────

    /** Import every waiting file, one after another. */
    fun importAll(showSheet: Boolean = true) {
        val p = packs ?: return
        val queue = found
        if (queue.isEmpty() || busy != null) return
        oneShot = false
        pendingQueue = queue
        if (showSheet) sheetOpen = true
        scope.launch { drain(p, clearResults = true) }
    }

    /** Import one file, the log sheet open so its progress is visible. */
    fun importOne(file: PackFile) {
        val p = packs ?: return
        if (busy != null) return
        oneShot = true
        pendingQueue = listOf(file)
        sheetOpen = true
        passwordError = null
        scope.launch { drain(p, clearResults = false) }
    }

    /** Import a single file chosen in the system picker, independent of the folder scan. */
    fun importPath(path: String) {
        val file = java.io.File(path)
        if (!file.isFile) {
            line("FAILED · ${file.name} is not a file")
            return
        }
        val kind = when {
            file.name.endsWith(".zip", true) -> PackFileKind.Zip
            file.name.endsWith(".db", true) || file.name.endsWith(".sqlite", true) ||
                file.name.endsWith(".sqlite3", true) -> PackFileKind.Database
            else -> null
        }
        if (kind == null) {
            line("FAILED · ${file.name} is not a pack .zip or SQLite database")
            return
        }
        importOne(PackFile(file.absolutePath, file.name, file.length(), kind))
    }

    /**
     * Work through the queue until it is empty or an encrypted archive needs a password. Submitting
     * a password calls back in here with the same queue, so the batch carries on where it stopped.
     */
    private suspend fun drain(p: PackSources, clearResults: Boolean) {
        if (pendingQueue.isEmpty() || passwordRequest != null) return
        if (clearResults) {
            results = emptyList()
            passwordError = null
            line("Import started · ${pendingQueue.size} file${if (pendingQueue.size == 1) "" else "s"} in ${p.importFolder}")
        }
        while (pendingQueue.isNotEmpty() && passwordRequest == null) {
            val file = pendingQueue.first()
            runOne(p, file)
            // An encrypted file stays at the head of the queue until a password unlocks it.
            if (passwordRequest == null) pendingQueue = pendingQueue.drop(1)
        }
        if (passwordRequest != null) return
        if (!oneShot) found = withContext(Dispatchers.IO) { p.installer.pending(p.importFolder) }
        oneShot = false
        line("Import finished · ${results.count { it.ok }} ok, ${results.count { !it.ok }} failed")
        // Once per batch: dropping the repository caches reloads every heavy list, so doing it
        // per file would make a 20-pack import reload them 20 times.
        repo.invalidate()
        refresh()
    }

    /** Use the entered password for the paused archive and carry on with the rest of the batch. */
    fun submitPassword(value: String) {
        if (passwordRequest == null || busy != null) return
        val entered = value.trim()
        if (entered.isEmpty()) {
            passwordError = "Enter the archive password or its three keys"
            return
        }
        archiveSecret = entered
        passwordRequest = null
        passwordError = null
        val p = packs ?: return
        scope.launch { drain(p, clearResults = false) }
    }

    /** Skip a password-protected file without retrying it; the rest of the batch still runs. */
    fun cancelPassword() {
        val name = passwordRequest ?: return
        passwordRequest = null
        passwordError = null
        archiveSecret = null
        pendingQueue = pendingQueue.drop(1)
        line("Skipped $name — no password supplied")
        if (pendingQueue.isEmpty()) oneShot = false
        val p = packs ?: return
        scope.launch { drain(p, clearResults = false) }
    }

    private suspend fun runOne(p: PackSources, file: PackFile) {
        busy = file
        progress = ImportProgress(file.name, "starting", 0, 0, 0, file.bytes)
        line("${file.name} · ${sizeLabel(file.bytes)}")
        val result = withContext(Dispatchers.IO) {
            p.installer.importFile(file.path, { pr -> progress = pr }, secret = archiveSecret)
        }
        results = results + result
        when (result.failure) {
            PackImportFailure.Encrypted -> {
                passwordRequest = file.name
                passwordError = null
                line("${file.name} · password required")
            }
            PackImportFailure.BadSecret -> {
                archiveSecret = null
                passwordRequest = file.name
                passwordError = "That password or those keys did not unlock ${file.name}. Try again."
                line("FAILED · ${result.message}")
            }
            PackImportFailure.None -> {
                line(if (result.ok) "OK · ${result.message}" else "FAILED · ${result.message}")
            }
        }
        data.log(if (result.ok) LogLevel.Info else LogLevel.Warn, "Packs", result.message)
        busy = null
        progress = null
        if (result.failure == PackImportFailure.None) found = found - file
        installed = withContext(Dispatchers.IO) { p.store.installed() }
    }

    /** Delete an installed pack from disk. The caller confirms first. */
    fun remove(pack: InstalledPack) {
        val p = packs ?: return
        removing = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { p.store.remove(pack.id) }
            val message = if (ok) "Removed ${pack.title}" else "Could not remove ${pack.title}"
            results = results + PackImportResult(pack.id, ok, message)
            line(if (ok) "OK · $message" else "FAILED · $message")
            data.log(if (ok) LogLevel.Info else LogLevel.Warn, "Packs", message)
            repo.invalidate()
            installed = withContext(Dispatchers.IO) { p.store.installed() }
        }
    }

    /** One line in the sheet and in `import.log`, stamped like the app's own log. */
    fun line(text: String) {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val row = "${pad2(t.hour)}:${pad2(t.minute)}:${pad2(t.second)}  $text"
        log.add(0, row)
        if (log.size > 400) log.removeAt(log.lastIndex)
        val p = packs ?: return
        scope.launch(Dispatchers.IO) { p.installer.appendLog(row) }
    }
}
