package com.medos.mobile

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.medos.mobile.data.EpubBook
import com.medos.mobile.data.LibraryFile
import kotlinx.coroutines.CoroutineScope

/** System back (Android). No-op on desktop. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/**
 * True when the OS already animates and owns the edge-back gesture. The custom edge swipe must be
 * off then, or one swipe would navigate twice. Always false on desktop, where no such gesture exists.
 */
expect fun platformOwnsBackGesture(): Boolean

/** Leave the app after the user confirms the exit prompt on Home. */
expect fun exitApp()

/** Light/dark status + navigation bar icons (Android). No-op on desktop. */
@Composable
expect fun SystemBarsEffect(darkTheme: Boolean)

/** Share plain text: Android share sheet, desktop clipboard. */
@Composable
expect fun rememberShareAction(): (String) -> Unit

/**
 * Share a real file (Android: FileProvider content URI, desktop: clipboard text). Returns true when
 * the share was handed off. Used for saved log files so a long log is not truncated into an intent extra.
 */
@Composable
expect fun rememberShareFileAction(): (path: String) -> Boolean

/** Two tactile levels; no duration or pattern is invented, the platform owns the feel. */
enum class HapticTick { Selection, Confirm }

/** Real vibration on Android (VIBRATE permission), a no-op on desktop. */
@Composable
expect fun rememberHaptics(): (HapticTick) -> Unit

/**
 * Apply the chosen launcher icon by its id ("a", "b" or "c"). Android toggles the
 * launcher activity-aliases; desktop swaps the window and taskbar image. Safe to call repeatedly.
 */
@Composable
expect fun rememberAppIconSetter(): (String) -> Unit

/**
 * Open an absolute path with whatever app the platform has for it: a PDF reader, an EPUB reader, a
 * gallery. Returns false when nothing could take it, so the caller can say so instead of failing
 * silently. Packs keep their files as ordinary files, so this is the way content the app has no
 * screen for still opens.
 */
@Composable
expect fun rememberFileOpener(): (String) -> Boolean

/** Whether Material You (wallpaper colours) is available on this device. */
expect fun dynamicColorSupported(): Boolean

/** The installed app's version ("0.2.0 (<build>)"), read from the platform, never hardcoded. */
@Composable
expect fun rememberAppVersion(): String

/** The system wallpaper palette, or null where the platform has none (desktop, Android < 12). */
@Composable
expect fun rememberSystemColorScheme(dark: Boolean): ColorScheme?

/**
 * Decode a small image from an absolute file path (a pack-supplied Q-Bank icon), or null when the
 * file is missing or not a readable image. Callers wrap this in `remember(path)` so it runs once.
 */
expect fun loadPackImage(path: String): ImageBitmap?

/**
 * Decode a pack image for inline article figures, sampling large originals down to [maxDimension]
 * so a scroll through a figure-heavy article does not fill device memory. Null when unreadable.
 */
expect fun loadPackImageScaled(path: String, maxDimension: Int): ImageBitmap?

/** Read a small text file by absolute path (e.g. a pack's anatomy_defs.json), or null if unreadable. */
expect fun readTextFile(path: String): String?

/** Read a binary file by absolute path (e.g. an anatomy GLB model), or null if unreadable. */
expect fun readBytesFile(path: String): ByteArray?

/**
 * Parse an EPUB's table of contents and spine into plain-text chapters. Returns null when the file
 * is missing, encrypted, or has no readable documents; the caller shows that honestly instead of
 * handing out an empty reader.
 */
expect fun loadEpubBook(path: String): EpubBook?

/** Render nearby pages ahead of the scroll so continuous mode never pauses on a blank page. */
expect fun preloadPdfPages(path: String, page: Int, count: Int)

/** Where a PDF document's highlights are persisted. Only user annotations — never the PDF itself. */
expect fun loadPdfHighlights(key: String): List<com.medos.mobile.data.PdfHighlight>
expect fun savePdfHighlights(key: String, highlights: List<com.medos.mobile.data.PdfHighlight>)

/**
 * The platform PDF page surface. Android renders the real page with PdfRenderer and lets the user
 * drag to highlight; the desktop target shows a clear fallback (there is no in-app renderer there).
 */
@Composable
expect fun PdfPageCanvas(
    path: String,
    page: Int,
    zoom: Float,
    highlights: List<com.medos.mobile.data.PdfHighlight>,
    highlightMode: Boolean,
    highlightColor: Long,
    /** Continuous mode: leave vertical drags to the parent list instead of panning the page. */
    parentScrolls: Boolean = false,
    onPageCount: (Int) -> Unit,
    onZoom: (Float) -> Unit,
    onAddHighlight: (com.medos.mobile.data.PdfHighlight) -> Unit,
    onRemoveHighlight: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier,
)

/** Native device unlock: biometrics with a device-credential (PIN/pattern) fallback. */
interface AppLock {
    val available: Boolean
    /** Tracks whether the app is in the foreground, so a returning user is asked to unlock again. */
    val foreground: Boolean
    fun authenticate(onSuccess: () -> Unit, onError: (String) -> Unit)
}

@Composable
expect fun rememberAppLock(): AppLock

/** One source file the converter can turn into a pack, as seen by the shared UI. */
data class ConvertItem(
    val path: String, val name: String, val size: Long,
    val packId: String, val title: String, val isZip: Boolean,
    /** A `.zip` with no MedOS manifest — a raw PC-data archive that will be unpacked on import. */
    val isRawData: Boolean = false,
)

/**
 * Write a user-data backup as a real file under the app's shared MedOs folder (Android:
 * `/sdcard/MedOs`). Returns the absolute path written, or null when the device refused it.
 * The file holds only user state — never medical content.
 */
expect fun saveMedOsFile(name: String, text: String): String?

/** A backup document found in the app's MedOs folder, newest first. */
data class BackupFile(val name: String, val path: String, val size: Long, val modified: Long)

/**
 * Delete all data the app generated: installed packs, the import log, PDF notes and the local user
 * database that holds settings, tabs, bookmarks and progress. [packsRoot] is the packs folder; its
 * parent is the MedOs root. Files the user copied in (books, source ZIPs) are left alone.
 * Returns how many top-level items were removed, or -1 if the operation failed.
 */
expect fun deleteAllAppData(packsRoot: String): Int

/** List `MedOS-backup-*.json` files in the shared MedOs folder, newest first. */
expect fun listMedOsBackups(): List<BackupFile>

/** Read one backup document back from the MedOs folder; null if it is gone or unreadable. */
expect fun readMedOsBackup(path: String): String?

/**
 * List readable book/document files under [folder] (recursively, to a shallow depth). Used by the
 * Library so files the user copied into the MedOs books folder appear as real, openable entries.
 */
expect fun discoverLibraryFiles(folder: String): List<LibraryFile>

/** List loose databases/archives (including unreadable FTS3/FTS4 ones) so the Library can show them. */
expect fun discoverDataFiles(folder: String): List<LibraryFile>

/** List GLB/glTF model files under a folder for the Anatomy 3D module. Names and sizes only. */
expect fun discoverModelFiles(folder: String): List<LibraryFile>

/** List readable source files in a folder without opening the large databases. */
expect fun discoverConvertSources(folder: String, packsRoot: String): List<ConvertItem>

/**
 * One-time structural upkeep: rename legacy `<packs>/<id>` folders to readable names, backfill
 * origin/folderName metadata and keep nested bank ids stable. Called once before the startup scan.
 */
expect fun migratePackFolders(packsRoot: String)

/** Launch the platform's on-device converter runner (Android foreground service / desktop coroutine). */
expect fun startConverterWork(sources: List<String>, packsRoot: String)

/** Ask the running converter to stop and clean up its partial output. */
expect fun cancelConverterWork()

/**
 * Root folder holding packs, the user database, logs and notes. Fixed on Android, configurable on
 * desktop. Read once at startup: changing it takes effect on the next launch and never moves files.
 */
expect fun storageRoot(): String

/** True only on desktop, where Storage settings can change [storageRoot]. */
expect fun storageRootEditable(): Boolean

/**
 * Validate and save a new desktop storage root. Returns null on success, otherwise a short reason
 * the path was rejected. Nothing is copied or moved; the saved value is read on the next launch.
 */
expect fun setStorageRoot(path: String): String?

/**
 * A process-lifetime coroutine scope. Imports must outlive the screen that started them: a scope
 * tied to a composable is cancelled when that screen leaves composition or the Activity is
 * recreated, losing a multi-gigabyte import mid-flight (plan C1).
 */
expect fun applicationScope(): CoroutineScope

/** Keep the process alive with an ongoing progress notification while a pack import runs (plan C1). */
expect fun startImportForeground(label: String)

/** Refresh the import's foreground notification from the controller's latest progress. */
expect fun updateImportForeground(
    label: String, stage: String, done: Long, total: Long,
    doneFiles: Int = 0, totalFiles: Int = 0,
)

/** End the import's foreground session and remove its notification. */
expect fun stopImportForeground()

/**
 * A folder chooser for the source of a conversion. The returned callback opens it; [onPicked]
 * receives a plain path when the platform can resolve one (a primary-storage SAF tree, or a
 * desktop directory), otherwise a content URI the user can still read through the system picker.
 */
@Composable
expect fun rememberFolderPicker(onPicked: (String) -> Unit): () -> Unit

/**
 * A single-file chooser for one pack/DB zip. [onPicked] receives a plain path the importer can open
 * directly; when the platform can only hand back a content URI it is copied to a local cache file
 * first so the rest of the import pipeline stays the same on every target.
 */
@Composable
expect fun rememberFilePicker(onPicked: (String) -> Unit): () -> Unit

/** Ask for notification permission where it is needed (Android 13+); a no-op elsewhere. */
@Composable
expect fun rememberNotificationPermissionRequest(): () -> Unit

/**
 * State of plain-path access to shared storage, which the pack store needs. SAF folder picking is
 * the non-scary primary path for choosing a conversion source; all-files access stays an explicit
 * opt-in, requested through [request] only when the user taps the in-app prompt.
 */
data class StorageAccess(val granted: Boolean, val request: () -> Unit)

@Composable
expect fun rememberStorageAccess(): StorageAccess
