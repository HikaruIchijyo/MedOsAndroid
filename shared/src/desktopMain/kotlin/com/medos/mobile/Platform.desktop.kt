package com.medos.mobile

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) { /* desktop: use the on-screen back arrow / Esc handled in the shell */ }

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

actual fun loadPackImage(path: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    java.io.File(path).inputStream().use { androidx.compose.ui.res.loadImageBitmap(it) }
}.getOrNull()

actual fun readTextFile(path: String): String? = runCatching { java.io.File(path).readText() }.getOrNull()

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
    val root = java.io.File(System.getProperty("user.home"), "MedOs").apply { mkdirs() }
    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
    val file = java.io.File(root, safe)
    file.writeText(text)
    file.absolutePath
}.getOrNull()

private fun medOsRoot() = java.io.File(System.getProperty("user.home"), "MedOs")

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

actual fun discoverConvertSources(folder: String, packsRoot: String): List<ConvertItem> =
    com.medos.mobile.data.packs.DeviceConverter(
        com.medos.mobile.data.packs.JvmPackStore(packsRoot),
    ).discover(folder).map {
        ConvertItem(it.path, it.name, it.size, it.packId, it.title,
            it.kind == com.medos.mobile.data.packs.PackFileKind.Zip, it.isRawData)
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
                }, { desktopCancel.get() })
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
actual fun rememberNotificationPermissionRequest(): () -> Unit = {}

@Composable
actual fun rememberStorageAccess(): StorageAccess = StorageAccess(true) {}
