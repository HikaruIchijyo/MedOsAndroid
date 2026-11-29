package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.medos.mobile.startImportForeground
import com.medos.mobile.stopImportForeground
import com.medos.mobile.updateImportForeground
import com.medos.mobile.data.AppData
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.LogLevel
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.pad2
import com.medos.mobile.data.packs.ImportProgress
import com.medos.mobile.data.packs.ImportReport
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.PackImportFailure
import com.medos.mobile.data.packs.PackFile
import com.medos.mobile.data.packs.PackFileKind
import com.medos.mobile.data.packs.PackImportResult
import com.medos.mobile.data.packs.PendingPackDetail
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

    /**
     * The one canonical installed-pack fingerprint. Seeded with the deterministic empty value so a
     * first composition never walks the packs folder; published atomically with [installed] on IO.
     */
    var installedFingerprint by mutableStateOf(installedPackFingerprint(emptyList()))
        private set

    /**
     * True once the first IO snapshot has published [installed] and [installedFingerprint] together.
     * The seed fingerprint is the empty-pack value, so a repo reload must not trust it before this
     * latch flips — otherwise a completed cache is judged stale against an empty pack list.
     */
    var installedReady by mutableStateOf(false)
        private set

    /** Files in the import folder that are new or newer than what is installed. */
    var found by mutableStateOf<List<PackFile>>(emptyList())
        private set

    /** Same view as [found], with the reason each file survived the pending filters. */
    var foundDetails by mutableStateOf<List<PendingPackDetail>>(emptyList())
        private set

    /** True once the import folder has been looked at, so "nothing waiting" can be said. */
    var scanned by mutableStateOf(false)
        private set

    /** True while a user-triggered rescan runs; drives the spinning refresh icon on the scan button. */
    var scanning by mutableStateOf(false)
        private set

    /** One-line, user-visible result of the last rescan. Never contains a path or file contents. */
    var scanStatus by mutableStateOf<String?>(null)
        private set

    /** The file being imported right now, null when idle. */
    var busy by mutableStateOf<PackFile?>(null)
        private set

    /** Live progress of [busy], reported from the importing thread. */
    var progress by mutableStateOf<ImportProgress?>(null)
        private set

    /** Batch progress: total files in current batch and how many finished (ok/failed/skipped). */
    var batchTotal by mutableStateOf(0)
        private set
    var batchDone by mutableStateOf(0)
        private set

    /** Results of this session's imports and removals, newest last. */
    var results by mutableStateOf<List<PackImportResult>>(emptyList())
        private set

    /** Newest first. Mirrored to `/sdcard/MedOs/import.log` so it survives the app. */
    val log = mutableStateListOf<String>()

    /**
     * One-shot request for the shell to open its own Import sheet/drawer. Every entry point raises
     * a NEW token, even when the sheet is already open, so a second intent still lands. The shells
     * take the token once; `true -> true` on a plain boolean could never do that.
     */
    var sheetRequest by mutableStateOf(0L)
        private set
    private var sheetRequestSeq = 0L
    private var sheetRequestSeen = 0L

    /** Raise a fresh open request. Never write the shell's sheet/drawer state from here. */
    fun requestSheet() { sheetRequest = ++sheetRequestSeq }

    /** Return the unread token once, or null when this shell has already handled it. */
    fun takeSheetRequest(): Long? {
        val token = sheetRequest
        if (token == sheetRequestSeen) return null
        sheetRequestSeen = token
        return token
    }

    /**
     * A direct navigation to another sheet/drawer wins over a queued Import request: consume it so a
     * stale token cannot steal the page a moment later. Called by both shells before every write.
     */
    fun consumeSheetRequest() { sheetRequestSeen = sheetRequest }

    /**
     * Bumped only when a completed import actually published visible question banks. RepoData watches
     * this epoch, so a cache hit after a raw-ZIP import still re-reads BANKS without a restart.
     */
    var importEpoch by mutableStateOf(0L)
        private set

    /**
     * A one-shot, user-visible failure from a file opened via intent/picker that could not be
     * imported. Shown as a sanitized line inside [com.medos.mobile.ui.sheets.ImportSheet], which the
     * sheet request above opens, so an Open-with/Share-to import is never a silent no-op.
     */
    var visibleError by mutableStateOf<String?>(null)
        private set

    /** A rejection is as visible as a running import: request the sheet first. */
    fun reportVisibleError(message: String) {
        visibleError = message
        requestSheet()
    }
    fun dismissVisibleError() { visibleError = null }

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

    /**
     * Fingerprint captured synchronously when the batch was claimed. Compared with the published
     * fingerprint at the end: a ZIP that unpacked no databases changed nothing and must not trigger
     * a full repository reload. Fixed at claim time so a password pause cannot shift the baseline.
     */
    private var batchStartFingerprint: String = installedPackFingerprint(emptyList())

    /** Installed identities claimed at tryBegin, before any file in this batch can change them. */
    private var batchStartPackIds: Set<String> = emptySet()
    /** Ids already accounted for by this batch's reports, including new packs found from raw ZIPs. */
    private var batchKnownPackIds: Set<String> = emptySet()
    /** Final attempt per file path; a password retry replaces the earlier Encrypted/BadSecret. */
    private val batchFileResults = LinkedHashMap<String, PackImportResult>()

    /**
     * One guard for every import entry point. It is a plain field, not Compose state: it flips on
     * the caller's thread *before* the coroutine launches, so two taps in the same frame cannot both
     * start an import and a scan cannot overwrite a one-shot queue mid-flight. This is the race that
     * made "import one of three ZIPs" import all three.
     */
    private var importing = false

    val importFolder: String get() = packs?.importFolder.orEmpty()
    val packsRoot: String get() = packs?.store?.root.orEmpty()
    val canImport: Boolean get() = packs != null
    /** True for the whole batch, including the moment just after a file is picked. */
    val running: Boolean get() = importing

    init {
        // Per-entry converter errors are appended by the installer on the IO thread. Forward them
        // to the in-app log as they happen so the Logs sheet is genuinely live during a long import.
        packs?.installer?.setLogSink { text -> data.log(LogLevel.Warn, "Import", text) }
        refresh()
    }

    // ───────────── reading the device ─────────────

    /**
     * Read the installed list on IO and publish it as one atomic snapshot. Composition reads only
     * [installed] (via LocalInstalledPacks), so a single assignment keeps every viewer on the same
     * view of the device; no screen ever calls store.installed() itself.
     */
    private suspend fun publishInstalled(p: PackSources) = withContext(Dispatchers.IO) {
        val mark = Diagnostics.mark()
        val snapshot = p.store.installed()
        // The content-sensitive fingerprint is computed here on IO too, never during composition.
        val fingerprint = installedPackFingerprint(snapshot)
        installed = snapshot
        installedFingerprint = fingerprint
        // Flip only after both assignments above, so any effect waiting on the latch sees a pair.
        installedReady = true
        data.logEvent(
            Diagnostics.Phase.MODULE, "packs_snapshot",
            kv = Diagnostics.sanitizeKv("installed" to snapshot.size),
            durMs = Diagnostics.elapsedMs(mark),
        )
    }

    /**
     * Publish one pending view and emit a per-file reason line. This is the only place that writes
     * [found]/[foundDetails], so a scan, a rescan and the post-batch refresh cannot disagree.
     */
    private fun publishPending(details: List<PendingPackDetail>, event: String) {
        found = details.map { it.file }
        foundDetails = details
        scanned = true
        details.forEach { d ->
            data.logEvent(
                Diagnostics.Phase.IMPORT, "pending_reason",
                target = Diagnostics.sanitizeFileName(d.file.name),
                kv = Diagnostics.sanitizeKv("reason" to d.reason.code, "bytes" to d.file.bytes),
                out = Diagnostics.Out.PENDING, reason = d.reason.code,
            )
        }
        data.logEvent(
            Diagnostics.Phase.IMPORT, event,
            kv = Diagnostics.sanitizeKv("waiting" to details.size),
            out = if (details.isEmpty()) Diagnostics.Out.OK else Diagnostics.Out.PENDING,
        )
    }

    /** Re-read the installed list. Cheap: the store caches manifests until they change. */
    fun refresh() {
        val p = packs ?: return
        scope.launch { publishInstalled(p) }
    }

    /**
     * Look for new packs in the import folder. Scanning only lists what is there — it never starts
     * an import behind the user's back. [importNow] hands the freshly found list to the explicit
     * import-all action; [showSheet] opens the log while that batch runs.
     */
    fun scan(importNow: Boolean = false, showSheet: Boolean = true) {
        val p = packs ?: return
        if (importing) return
        scope.launch {
            // Pathway 2: a module the user already unzipped by hand has a manifest but no zip. Its
            // files are already on the device, so adopt it automatically — no "Import all" needed.
            val adopted = adoptUncompressed(p)
            if (adopted > 0) {
                // Publish the new fingerprint before invalidating: the reload triggered by
                // repo.changes must see the adopted packs, or it paints the old identity lists.
                val fp = installedFingerprint
                publishInstalled(p)
                if (installedFingerprint != fp) repo.invalidate()
            }
            val list = withContext(Dispatchers.IO) { p.installer.pendingDetailed(p.importFolder) }
            publishPending(list, "scan_done")
            val files = list.map { it.file }
            when {
                files.isEmpty() && importNow -> line("No new packs in ${Diagnostics.sanitizeRelPath(p.importFolder)}")
                files.isNotEmpty() && importNow -> importAll(showSheet = showSheet, queue = files)
                files.isNotEmpty() -> line("${files.size} pack${if (files.size == 1) "" else "s"} waiting · pick one to import it")
            }
        }
    }

    /**
     * Pathway 2: adopt pack folders the user extracted under the import folder. The installer
     * verifies each folder against its manifest and skips copies it already adopted, so a periodic
     * rescan re-reads nothing and stays silent. Returns how many folders were newly installed.
     */
    private suspend fun adoptUncompressed(p: PackSources): Int {
        val results = withContext(Dispatchers.IO) {
            runCatching { p.installer.importUncompressedFolders(p.importFolder) }.getOrDefault(emptyList())
        }
        var added = 0
        for (r in results) {
            // "skipped" is the normal case on a repeated scan — never log it, or the 45-second
            // rescan would fill the log with identical lines.
            if (r.message.contains("skipped", true)) continue
            added++
            line(if (r.ok) "OK · adopted ${r.message}" else "FAILED · ${r.message}")
            data.log(if (r.ok) LogLevel.Info else LogLevel.Warn, "Packs", r.message)
        }
        return added
    }

    /** Start-up path: report what is waiting in the folder. A launch never bulk-imports it. */
    fun scanAtStartup() = scan(importNow = false, showSheet = false)

    /**
     * Full device rescan: forget the cached manifests, re-read the installed packs and the import
     * folder, and reload every content list only when the set of installed packs actually changed.
     * Called by the Rescan button and by the app's periodic check; [silent] keeps the periodic run
     * from writing a log line when there is nothing new.
     */
    fun rescan(silent: Boolean = false) {
        val p = packs ?: return
        if (rescanning || importing) return
        rescanning = true
        // Visible feedback starts synchronously on the tap: the refresh icon spins and the sheet
        // shows "Scanning…" while the IO work runs, then the real outcome replaces it.
        scanning = true
        scanStatus = "Scanning…"
        scope.launch {
            try {
                // Identity includes the installed zip SHA: a re-import with the same id/version but
                // different bytes is a real change and must invalidate the repository (B2).
                val before = installed.map { "${it.id}:${it.manifest.version}:${it.manifest.zipSha256}" }.toSet()
                withContext(Dispatchers.IO) { p.store.invalidate() }
                // Pathway 2: pick up hand-extracted folders on every device rescan, not just at
                // startup, so unzipping files while the app is open still adopts them.
                adoptUncompressed(p)
                val (now, nowFingerprint) = withContext(Dispatchers.IO) {
                    val snapshot = p.store.installed()
                    snapshot to installedPackFingerprint(snapshot)
                }
                val pending = withContext(Dispatchers.IO) { p.installer.pendingDetailed(p.importFolder) }
                val after = now.map { "${it.id}:${it.manifest.version}:${it.manifest.zipSha256}" }.toSet()
                installed = now
                installedFingerprint = nowFingerprint
                // Only the display list changes. The import queue is owned by tryBegin and a rescan
                // can never swap it out from under a running single-file import.
                publishPending(pending, "rescan_done")
                scanStatus = if (pending.isEmpty()) "Scanning complete · no new files found"
                else "Scanning complete · found ${pending.size} new file${if (pending.size == 1) "" else "s"}"
                val changed = after != before
                data.logEvent(
                    Diagnostics.Phase.MODULE, "rescan",
                    kv = Diagnostics.sanitizeKv("installed" to now.size, "waiting" to pending.size, "changed" to changed),
                    out = if (changed) Diagnostics.Out.WARN else Diagnostics.Out.OK,
                    reason = if (changed) Diagnostics.Reason.PACK_LIST_CHANGED else Diagnostics.Reason.NONE,
                )
                if (changed) {
                    repo.invalidate()
                    data.log(LogLevel.Info, "Packs", "Pack list changed · ${now.size} installed · ${pending.size} waiting")
                    line("Rescan · pack list changed · ${now.size} installed, ${pending.size} waiting")
                } else if (!silent) {
                    line("Rescan · no changes · ${now.size} installed, ${pending.size} waiting")
                }
            } finally {
                rescanning = false
                scanning = false
            }
        }
    }

    private var rescanning = false

    // ───────────── importing ─────────────

    /**
     * Import every waiting file, one after another. Only the explicit "Import all N waiting"
     * button (or scan with importNow) calls this — a picker never does.
     */
    fun importAll(showSheet: Boolean = true, queue: List<PackFile> = found) {
        val p = packs ?: return
        if (!tryBegin(queue, showSheet = showSheet, clearErrors = true)) return
        scope.launch { drain(p, clearResults = true) }
    }

    /** Import exactly one file — the action behind the file picker and the per-file Import button. */
    fun importOne(file: PackFile) {
        val p = packs ?: return
        if (!tryBegin(listOf(file), showSheet = true, clearErrors = true)) return
        scope.launch { drain(p, clearResults = false) }
    }

    /**
     * Claim the import lock and fix the queue in one synchronous step. Because this runs on the
     * caller's thread before the coroutine starts, a second tap, a startup scan or the 45-second
     * rescan cannot replace the queue with every file in the folder.
     */
    private fun tryBegin(queue: List<PackFile>, showSheet: Boolean, clearErrors: Boolean): Boolean {
        if (importing || queue.isEmpty()) return false
        importing = true
        pendingQueue = queue
        batchStartFingerprint = installedFingerprint
        batchStartPackIds = installed.map { it.id }.toSet()
        batchKnownPackIds = batchStartPackIds
        batchFileResults.clear()
        batchTotal = queue.size
        batchDone = 0
        if (showSheet) requestSheet()
        if (clearErrors) passwordError = null
        // Raise a foreground service before the coroutine starts, so Android does not kill the
        // process mid-import when the Logs sheet is closed or the app is backgrounded (plan C1).
        ImportForeground.start(queue.first().name)
        startImportForeground(queue.first().name)
        return true
    }

    /** Outcome of an off-thread file check in [importPath], applied back on the UI thread. */
    private sealed interface PathCheck {
        data class Bad(val safeName: String, val message: String) : PathCheck
        data class Good(val file: PackFile) : PathCheck
    }

    /** Import a single file chosen in the system picker, independent of the folder scan. */
    fun importPath(path: String) {
        // An Open-with/Share-to file must show up in the Import sheet from the first frame: the
        // pending card is driven by the same token as a Modules-sheet import, and a rejection that
        // happens before tryBegin still needs an open sheet to render its sanitized error. Keep
        // this token on the caller — the coroutine below must not delay the first-frame sheet.
        requestSheet()
        scope.launch(Dispatchers.Main) {
            // isFile/length are a stat on a folder that may be network-backed (OneDrive, SD card).
            // Do that off the UI thread; only the tiny state updates come back to Main.
            val check = withContext(Dispatchers.IO) {
                val file = java.io.File(path)
                // Only a base name reaches user-visible text: a staged path or a shared display
                // name may contain control characters or folder segments we must not echo back.
                val safeName = Diagnostics.sanitizeFileName(file.name)
                if (!file.isFile) {
                    PathCheck.Bad(safeName, "FAILED · $safeName is not a file")
                } else {
                    val kind = when {
                        file.name.endsWith(".zip", true) -> PackFileKind.Zip
                        file.name.endsWith(".db", true) || file.name.endsWith(".sqlite", true) ||
                            file.name.endsWith(".sqlite3", true) -> PackFileKind.Database
                        else -> null
                    }
                    if (kind == null) {
                        PathCheck.Bad(safeName, "FAILED · $safeName is not a pack .zip or SQLite database")
                    } else {
                        PathCheck.Good(PackFile(file.absolutePath, file.name, file.length(), kind))
                    }
                }
            }
            when (check) {
                is PathCheck.Good -> importOne(check.file)
                is PathCheck.Bad -> {
                    line(check.message); reportVisibleError(check.message)
                    data.logEvent(
                        Diagnostics.Phase.IMPORT, "import_rejected", target = check.safeName,
                        out = Diagnostics.Out.FAIL, reason = Diagnostics.Reason.IMPORT_BAD_FILE,
                    )
                }
            }
        }
    }

    /**
     * Work through the queue until it is empty or an encrypted archive needs a password. Submitting
     * a password calls back in here with the same queue, so the batch carries on where it stopped.
     */
    private suspend fun drain(p: PackSources, clearResults: Boolean) {
        if (pendingQueue.isEmpty() || passwordRequest != null) {
            importing = false
            if (passwordRequest == null) {
                ImportForeground.stop()
                stopImportForeground()
            }
            return
        }
        try {
            if (clearResults) {
                results = emptyList()
                line("Import started · ${pendingQueue.size} file${if (pendingQueue.size == 1) "" else "s"} in ${Diagnostics.sanitizeRelPath(p.importFolder)}")
                line("Running in background · you can close this screen or leave the app; progress continues in the notification")
                data.logEvent(
                    Diagnostics.Phase.IMPORT, "import_batch_start",
                    kv = Diagnostics.sanitizeKv("files" to pendingQueue.size),
                )
            }
            while (pendingQueue.isNotEmpty() && passwordRequest == null) {
                val file = pendingQueue.first()
                runOne(p, file)
                // An encrypted file stays at the head of the queue until a password unlocks it.
                if (passwordRequest == null) {
                    pendingQueue = pendingQueue.drop(1)
                    batchDone++
                }
            }
            // Paused on a password: submitPassword/cancelPassword resumes the very same queue.
            if (passwordRequest != null) return
            // Recompute the visible list once, after the whole batch — not per file, which made rows
            // vanish under the user's finger mid-import.
            publishPending(withContext(Dispatchers.IO) { p.installer.pendingDetailed(p.importFolder) }, "batch_pending")
            // Final attempt per file, cleared once in tryBegin: a password retry supersedes its
            // earlier rejection, and an older batch's tally can never leak into this summary.
            val batchResults = batchFileResults.values.toList()
            val okCount = batchResults.count { it.ok }
            val failedCount = batchResults.count { !it.ok }
            line("Import finished · $okCount ok, $failedCount failed")
            data.logEvent(
                Diagnostics.Phase.IMPORT, "import_batch_done",
                kv = Diagnostics.sanitizeKv("ok" to okCount, "failed" to failedCount),
                out = if (failedCount == 0) Diagnostics.Out.OK else Diagnostics.Out.WARN,
            )
            // Publish the installed view FIRST, then decide whether to refresh. A pack can be
            // replaced under the same id/version, so files landed in a completed import count as a
            // change even when the fingerprint is identical; a zero-file no-op still stays cheap.
            // The changes flow that triggers the reload now sees the new fingerprint, so
            // ensureFastLists() cannot be skipped on stale.
            publishInstalled(p)
            val changed = importNeedsRefresh(installedFingerprint, batchStartFingerprint, batchResults)
            val banksVisible = importBanksVisible()
            data.logEvent(
                Diagnostics.Phase.IMPORT, "import_refresh",
                kv = Diagnostics.sanitizeKv(
                    "changed" to changed, "banks" to banksVisible, "installed" to installed.size,
                    "ok" to okCount, "failed" to failedCount,
                ),
                out = if (changed || banksVisible) Diagnostics.Out.WARN else Diagnostics.Out.OK,
                reason = if (changed) Diagnostics.Reason.PACK_LIST_CHANGED else Diagnostics.Reason.NONE,
            )
            // A raw ZIP can install a pack under an id it did not declare. The fingerprint may not
            // change if the pack was already known, but the repository still has to re-read banks.
            // Bump BEFORE invalidate(): RepoData sees the new epoch in the reload this triggers.
            if (banksVisible) importEpoch += 1
            if (changed || banksVisible) repo.invalidate()
        } finally {
            // The lock belongs to the batch, held from tryBegin until it is truly done. A pending
            // password deliberately keeps it so no second import can start while the dialog is up.
            if (passwordRequest == null) {
                importing = false
                pendingQueue = emptyList()
                // The whole batch (including any password pauses) is over: drop the foreground
                // notification and wake lock. A pending password deliberately keeps them up.
                ImportForeground.stop()
                stopImportForeground()
            }
        }
    }

    /** Use the entered password for the paused archive and carry on with the rest of the batch. */
    fun submitPassword(value: String) {
        if (passwordRequest == null || !importing) return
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
        if (!importing) return
        passwordRequest = null
        passwordError = null
        archiveSecret = null
        pendingQueue = pendingQueue.drop(1)
        batchDone++
        line("Skipped $name — no password supplied")
        data.logEvent(
            Diagnostics.Phase.IMPORT, "import_file_done",
            target = Diagnostics.sanitizeFileName(name),
            out = Diagnostics.Out.CANCEL, reason = Diagnostics.Reason.IMPORT_SKIPPED,
        )
        val p = packs ?: return
        // drain either continues with the rest of the queue or releases the lock when it is empty.
        scope.launch { drain(p, clearResults = false) }
    }

    private suspend fun runOne(p: PackSources, file: PackFile) {
        val mark = Diagnostics.mark()
        val target = Diagnostics.sanitizeFileName(file.name)
        busy = file
        progress = ImportProgress(file.name, "starting", 0, 0, 0, file.bytes)
        updateImportForeground(file.name, "starting", 0, file.bytes)
        line("${file.name} · ${sizeLabel(file.bytes)}")
        data.logEvent(
            Diagnostics.Phase.IMPORT, "import_file_start", target = target,
            kv = Diagnostics.sanitizeKv("bytes" to file.bytes, "kind" to file.kind.name),
        )
        val imported = withContext(Dispatchers.IO) {
            p.installer.importFile(file.path, { pr ->
                progress = pr
                updateImportForeground(pr.fileName, pr.stage, pr.doneBytes, pr.totalBytes, pr.doneFiles, pr.totalFiles)
            }, secret = archiveSecret)
        }
        // Publish the installed view BEFORE building the report: a raw ZIP often reports no packId,
        // and the only trustworthy evidence of what landed is the new ids in this published list.
        publishInstalled(p)
        // Post-import trust report: read back what the repository actually sees, rather than
        // trusting the zip's own name or the "installed" message. A bounded sample of questions
        // detects media refs the pack did not ship, which the UI shows as an inline placeholder.
        val result = if (imported.ok) {
            val report = if (imported.packId.isBlank() && imported.files > 0) {
                val newIds = installed.map { it.id }.toSet() - batchKnownPackIds
                val r = buildReport(p, newIds)
                batchKnownPackIds = batchKnownPackIds + newIds
                r
            } else buildReport(p, listOf(imported.packId))
            if (imported.packId.isNotBlank()) batchKnownPackIds += imported.packId
            imported.copy(report = report)
        } else imported
        batchFileResults[file.path] = result
        results = results + result
        result.report?.let { r ->
            if (r.summary.isNotBlank()) line("   · ${r.summary}")
            r.warnings.forEach { line("   · Warning: $it") }
        }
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
        val (out, reason) = when (result.failure) {
            PackImportFailure.Encrypted -> Diagnostics.Out.PENDING to Diagnostics.Reason.IMPORT_PASSWORD
            PackImportFailure.BadSecret -> Diagnostics.Out.FAIL to Diagnostics.Reason.IMPORT_BAD_SECRET
            PackImportFailure.None -> if (result.ok) Diagnostics.Out.OK to Diagnostics.Reason.NONE
            else Diagnostics.Out.FAIL to Diagnostics.Reason.LOAD_ERROR
        }
        data.logEvent(
            Diagnostics.Phase.IMPORT, "import_file_done", target = target,
            kv = Diagnostics.sanitizeKv("ok" to result.ok, "bytes" to result.bytes, "files" to result.files),
            durMs = Diagnostics.elapsedMs(mark), out = out, reason = reason,
        )
        data.log(if (result.ok) LogLevel.Info else LogLevel.Warn, "Packs", result.message)
        busy = null
        progress = null
        // Do not mutate `found` here: removing a row after each file made a list of several ZIPs
        // shift under the user's finger and could send the next tap to the wrong file. The visible
        // list is recomputed once, after the entire batch, in drain().
        publishInstalled(p)
    }

    /**
     * Read back a freshly installed pack through the same repository the screens use. Nothing is
     * invented: if the pack shipped no question banks the report is null and no row is shown.
     * Only a small sample of questions is opened, so a 3,659-question bank stays fast to import.
     */
    private suspend fun buildReport(p: PackSources, packIds: Collection<String>): ImportReport? {
        val ids = packIds.filter { it.isNotBlank() }.toSet()
        if (ids.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                // Only the newly installed packs can have stale connections or media indexes.
                // A full invalidate() would publish a global change tick here and restart the
                // identity reload before the installed list has actually been published.
                ids.forEach(repo::invalidatePack)
                val banks = repo.quizBanks().filter { it.packId in ids }
                if (banks.isEmpty()) return@runCatching null
                var missing = 0
                var opened = 0
                for (bank in banks.take(4)) {
                    val questions = repo.quizQuestions(bank.id, limit = 5)
                    opened += questions.size
                    missing += questions.sumOf { it.missingMedia }
                }
                val warnings = ArrayList<String>()
                if (missing > 0) warnings += "$missing image${if (missing == 1) "" else "s"} referenced by $opened sampled question${if (opened == 1) "" else "s"} are not in this pack"
                if (banks.any { b -> b.subjects.any { s -> s.sourceCount > s.questionCount } }) {
                    warnings += "Some subjects contain fewer questions than the source declares"
                }
                val title = ids.firstNotNullOfOrNull { id -> p.store.find(id)?.title.takeIf { !it.isNullOrBlank() } }
                    ?: banks.first().name
                ImportReport(
                    bankName = title,
                    banks = banks.map { it.name },
                    questionCount = banks.sumOf { it.questionCount },
                    missingMedia = missing,
                    warnings = warnings,
                )
            }.getOrNull()
        }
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
            data.logEvent(
                Diagnostics.Phase.MODULE, "pack_removed",
                target = Diagnostics.sanitizeFileName(pack.title),
                out = if (ok) Diagnostics.Out.OK else Diagnostics.Out.FAIL,
            )
            // Publish the new fingerprint before invalidating so the reload sees the removal.
            publishInstalled(p)
            repo.invalidate()
        }
    }

    /**
     * Every import-log line in one clipboard-ready string, oldest first (newest at the bottom) —
     * the same shape the app's own Logs screen offers. Empty when nothing has been logged.
     */
    fun logsAsText(): String = if (log.isEmpty()) "" else log.asReversed().joinToString("\n")

    /** One line in the sheet and in `import.log`, stamped like the app's own log. */
    fun line(text: String) {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val row = "${pad2(t.hour)}:${pad2(t.minute)}:${pad2(t.second)}  $text"
        log.add(0, row)
        if (log.size > 400) log.removeAt(log.lastIndex)
        val p = packs ?: return
        scope.launch(Dispatchers.IO) { p.installer.appendLog(row) }
    }

    /** Final attempt per file only: a successful password retry supersedes an earlier rejection. */
    internal fun importBanksVisible(): Boolean = banksVisibleIn(batchFileResults.values)
}

/**
 * Whether a finished batch must re-index the repository. A converter can replace a pack's bytes
 * under the same id and version, so a completed import with files landed refreshes even when the
 * installed-pack fingerprint is unchanged. No-op results (zero files) stay cheap.
 */
internal fun importNeedsRefresh(
    installed: String, batchStart: String, results: List<PackImportResult>,
): Boolean = installed != batchStart || results.any { it.ok && it.files > 0 }

/**
 * True only when every final per-file result succeeded and at least one landed banks that the
 * repository actually read. Mixed failures, zero-file no-ops and password skips must not bump the
 * import epoch: they left no new bank identity for RepoData to re-read.
 */
internal fun banksVisibleIn(results: Collection<PackImportResult>): Boolean =
    results.isNotEmpty() && results.none { !it.ok } &&
        results.any { it.ok && it.report != null && it.files > 0 }
