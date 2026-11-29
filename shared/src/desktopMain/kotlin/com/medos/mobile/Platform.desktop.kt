package com.medos.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.medos.mobile.ui.ConverterController

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) { /* desktop: use the on-screen back arrow / Esc handled in the shell */ }

actual fun platformOwnsBackGesture(): Boolean = false

/** Desktop closes through the window's own title-bar control; no in-app exit needed. */
actual fun exitApp() = Unit

@Composable
actual fun rememberAppVersion(): String = System.getProperty("medos.version") ?: "desktop build"

@Composable
actual fun SystemBarsEffect(darkTheme: Boolean) { /* no system bars on desktop */ }

@Composable
actual fun rememberShareAction(): (String) -> Unit {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    return { text -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }
}

@Composable
actual fun rememberShareFileAction(): (String) -> Boolean {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    return { path -> runCatching {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(java.io.File(path).readText()))
        true
    }.getOrDefault(false) }
}

@Composable
actual fun rememberHaptics(): (HapticTick) -> Unit = { }

@Composable
actual fun rememberAppIconSetter(): (String) -> Unit = { id ->
    runCatching {
        // icon-a/b/c.png live in desktopApp/src/main/resources
        val url = Thread.currentThread().contextClassLoader?.getResource("icon-$id.png")
        if (url != null) {
            val img = javax.imageio.ImageIO.read(url)
            java.awt.Window.getWindows().forEach { it.setIconImage(img) }
            if (java.awt.Taskbar.isTaskbarSupported()) runCatching { java.awt.Taskbar.getTaskbar().setIconImage(img) }
        }
    }
}

@Composable
actual fun rememberFileOpener(): (String) -> Boolean = { path ->
    runCatching {
        if (java.awt.Desktop.isDesktopSupported()) {
            java.awt.Desktop.getDesktop().open(java.io.File(path)); true
        } else false
    }.getOrDefault(false)
}

actual fun dynamicColorSupported(): Boolean = false

@Composable
actual fun rememberSystemColorScheme(dark: Boolean): ColorScheme? = null

private fun maybeDecryptedMedia(path: String): ByteArray? = runCatching {
    val file = java.io.File(path)
    com.medos.mobile.data.QBankCrypto.decryptMedia(file.readBytes(), file.name)
}.getOrNull()

actual fun loadPackImage(path: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val file = java.io.File(path)
    file.inputStream().use { androidx.compose.ui.res.loadImageBitmap(it) }
}.recoverCatching {
    val plain = maybeDecryptedMedia(path) ?: throw it
    plain.inputStream().use { androidx.compose.ui.res.loadImageBitmap(it) }
}.getOrNull()

actual fun loadPackImageScaled(path: String, maxDimension: Int): androidx.compose.ui.graphics.ImageBitmap? =
    loadPackImage(path)

actual fun readTextFile(path: String): String? = runCatching { java.io.File(path).readText() }.getOrNull()
actual fun readBytesFile(path: String): ByteArray? = runCatching { java.io.File(path).readBytes() }.getOrNull()

actual fun loadEpubBook(path: String): com.medos.mobile.data.EpubBook? =
    com.medos.mobile.data.packs.JvmEpubLoader.load(path)

actual fun storageRoot(): String = DesktopStorageRoot.current()
actual fun storageRootEditable(): Boolean = true
actual fun setStorageRoot(path: String): String? = DesktopStorageRoot.set(path)

actual fun loadPdfHighlights(key: String): List<com.medos.mobile.data.PdfHighlight> {
    val dir = java.io.File(storageRoot(), "pdf-notes")
    val raw = runCatching { java.io.File(dir, "$key.json").readText() }.getOrNull() ?: return emptyList()
    return com.medos.mobile.data.decodePdfHighlights(raw)
}

actual fun preloadPdfPages(path: String, page: Int, count: Int) = Unit

actual fun savePdfHighlights(key: String, highlights: List<com.medos.mobile.data.PdfHighlight>) {
    runCatching {
        val dir = java.io.File(storageRoot(), "pdf-notes").apply { mkdirs() }
        java.io.File(dir, "$key.json").writeText(com.medos.mobile.data.encodePdfHighlights(highlights))
    }
}

@Composable
actual fun PdfPageCanvas(
    path: String,
    page: Int,
    zoom: Float,
    highlights: List<com.medos.mobile.data.PdfHighlight>,
    highlightMode: Boolean,
    highlightColor: Long,
    parentScrolls: Boolean,
    onPageCount: (Int) -> Unit,
    onZoom: (Float) -> Unit,
    onAddHighlight: (com.medos.mobile.data.PdfHighlight) -> Unit,
    onRemoveHighlight: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            "The highlighting reader is available in the MedOS phone app. On desktop, open the PDF with another app from the Library.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(24.dp),
        )
    }
}

@Composable
actual fun rememberAppLock(): AppLock = object : AppLock {
    override val available: Boolean = false
    override val foreground: Boolean = true
    override fun authenticate(onSuccess: () -> Unit, onError: (String) -> Unit) = onSuccess()
}

// Desktop converter runs on a single IO coroutine; cancel just flips a flag the engine checks.
private val desktopCancel = java.util.concurrent.atomic.AtomicBoolean(false)
private val desktopScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)

actual fun saveMedOsFile(name: String, text: String): String? = runCatching {
    val root = java.io.File(storageRoot()).apply { mkdirs() }
    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
    val file = java.io.File(root, safe)
    file.writeText(text)
    file.absolutePath
}.getOrNull()

private fun medOsRoot() = java.io.File(storageRoot())

actual fun deleteAllAppData(packsRoot: String): Int = runCatching {
    val packs = java.io.File(packsRoot).canonicalFile
    val root = packs.parentFile ?: packs
    var removed = 0
    packs.takeIf { it.isDirectory }?.listFiles()?.forEach { child ->
        if (child.deleteRecursively()) removed++
    }
    for (name in listOf("import.log", "pdf-notes")) {
        val target = java.io.File(root, name)
        if ((target.isFile || target.isDirectory) && target.deleteRecursively()) removed++
    }
    // The user database is cleared through its open connection by SettingsStorage.clear().
    removed
}.getOrDefault(-1)

actual fun listMedOsBackups(): List<BackupFile> = runCatching {
    (medOsRoot().listFiles { f -> f.isFile && f.name.startsWith("MedOS-backup-") && f.name.endsWith(".json") }
        ?: emptyArray())
        .map { BackupFile(it.name, it.absolutePath, it.length(), it.lastModified()) }
        .sortedByDescending { it.modified }
}.getOrDefault(emptyList())

actual fun readMedOsBackup(path: String): String? = runCatching {
    val root = medOsRoot().canonicalPath
    val file = java.io.File(path).canonicalFile
    if (!file.parentFile?.canonicalPath.equals(root, ignoreCase = true)) return null
    if (!file.name.startsWith("MedOS-backup-") || !file.name.endsWith(".json")) return null
    file.readText()
}.getOrNull()

actual fun discoverLibraryFiles(folder: String): List<com.medos.mobile.data.LibraryFile> =
    com.medos.mobile.data.packs.JvmLibraryScanner.scan(folder)

actual fun discoverDataFiles(folder: String): List<com.medos.mobile.data.LibraryFile> =
    com.medos.mobile.data.packs.JvmLibraryScanner.scanDataFiles(folder)

actual fun discoverModelFiles(folder: String): List<com.medos.mobile.data.LibraryFile> =
    com.medos.mobile.data.packs.JvmLibraryScanner.scanModels(folder)

actual fun discoverConvertSources(folder: String, packsRoot: String): List<ConvertItem> =
    com.medos.mobile.data.packs.DeviceConverter(
        com.medos.mobile.data.packs.JvmPackStore(packsRoot),
    ).discover(folder).map {
        ConvertItem(it.path, it.name, it.size, it.packId, it.title,
            it.kind == com.medos.mobile.data.packs.PackFileKind.Zip, it.isRawData)
    }

actual fun migratePackFolders(packsRoot: String) {
    if (packsRoot.isBlank()) return
    com.medos.mobile.data.packs.JvmPackStore(packsRoot).apply {
        migrateFolderNames()
        groupMedicalFolders(java.io.File(storageRoot(), "pdf-notes"))
    }
}

actual fun startConverterWork(sources: List<String>, packsRoot: String) {
    desktopCancel.set(false)
    desktopScope.launch {
        val store = com.medos.mobile.data.packs.JvmPackStore(packsRoot)
        val converter = com.medos.mobile.data.packs.DeviceConverter(store)
        val results = ArrayList<String>()
        sources.forEachIndexed { i, path ->
            if (desktopCancel.get()) return@forEachIndexed
            com.medos.mobile.ui.ConverterController.update(path.substringAfterLast('/'), "starting", i, sources.size, 0, 0)
            val outcome = runCatching {
                converter.convert(path, { p ->
                    com.medos.mobile.ui.ConverterController.update(p.file, p.stage, p.index, p.count, p.bytes, p.totalBytes)
                }, { desktopCancel.get() }, secret = ConverterController.secret)
            }.getOrElse {
                com.medos.mobile.data.packs.DeviceConverter.Outcome(path, false, it.message ?: "Conversion failed")
            }
            results += "${if (outcome.ok) "OK" else "FAIL"} · ${outcome.message}"
            com.medos.mobile.ui.ConverterController.line(results.last())
        }
        val summary = if (desktopCancel.get()) "Conversion cancelled" else "${results.count { it.startsWith("OK") }}/${sources.size} converted"
        com.medos.mobile.ui.ConverterController.finish(summary)
    }
}

actual fun cancelConverterWork() { desktopCancel.set(true) }

// Desktop has no background/suspend lifecycle to protect: imports already run in a process-lifetime
// scope, so the foreground hooks are no-ops here (plan C1).
actual fun applicationScope(): CoroutineScope = desktopScope
actual fun startImportForeground(label: String) = Unit
actual fun updateImportForeground(
    label: String, stage: String, done: Long, total: Long,
    doneFiles: Int, totalFiles: Int,
) = Unit
actual fun stopImportForeground() = Unit

@Composable
actual fun rememberFolderPicker(onPicked: (String) -> Unit): () -> Unit = remember(onPicked) {
    {
        runCatching {
            val chooser = javax.swing.JFileChooser().apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY }
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                onPicked(chooser.selectedFile.absolutePath)
            }
        }
    }
}

@Composable
actual fun rememberFilePicker(onPicked: (String) -> Unit): () -> Unit = remember(onPicked) {
    {
        runCatching {
            val chooser = javax.swing.JFileChooser().apply { fileSelectionMode = javax.swing.JFileChooser.FILES_ONLY }
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                onPicked(chooser.selectedFile.absolutePath)
            }
        }
    }
}

@Composable
actual fun rememberNotificationPermissionRequest(): () -> Unit = {}

@Composable
actual fun rememberStorageAccess(): StorageAccess = StorageAccess(true) {}
