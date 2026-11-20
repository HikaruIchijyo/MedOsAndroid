package com.medos.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.medos.mobile.data.SettingsStorage

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun rememberAppVersion(): String {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
            else @Suppress("DEPRECATION") info.versionCode.toLong()
            "${info.versionName} ($code)"
        }.getOrElse { "unknown" }
    }
}

@Composable
actual fun SystemBarsEffect(darkTheme: Boolean) {
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

@Composable
actual fun rememberShareAction(): (String) -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember(ctx) {
        { text: String ->
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            ctx.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

@Composable
actual fun rememberAppIconSetter(): (String) -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return remember(ctx) {
        { choice: String ->
            val pm = ctx.packageManager
            val enabled = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val disabled = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val ids = listOf("a", "b", "c")
            fun alias(id: String) = android.content.ComponentName(ctx.packageName, "com.medos.mobile.Icon${id.uppercase()}")
            fun isOn(id: String): Boolean {
                val st = pm.getComponentEnabledSetting(alias(id))
                // DEFAULT means "as declared in the manifest": only the Shield alias (a) is enabled there.
                return st == enabled ||
                    (st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && id == "a")
            }
            if (!isOn(choice) || ids.any { it != choice && isOn(it) }) {
                // Enable the new alias first so there is always a launcher entry, then disable the rest.
                pm.setComponentEnabledSetting(alias(choice), enabled, android.content.pm.PackageManager.DONT_KILL_APP)
                ids.filter { it != choice }.forEach {
                    pm.setComponentEnabledSetting(alias(it), disabled, android.content.pm.PackageManager.DONT_KILL_APP)
                }
            }
        }
    }
}

@Composable
actual fun rememberFileOpener(): (String) -> Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember(ctx) {
        { path: String ->
            runCatching {
                val file = java.io.File(path)
                // file:// URIs are refused since Android 7; the pack files are shared through the
                // FileProvider declared in the manifest instead.
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                val mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(
                    android.content.Intent.createChooser(view, file.name)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            }.getOrDefault(false)
        }
    }
}

actual fun dynamicColorSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun dynamicScheme(dark: Boolean): ColorScheme {
    val ctx = LocalContext.current
    return if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
}

@Composable
actual fun rememberSystemColorScheme(dark: Boolean): ColorScheme? =
    if (dynamicColorSupported()) dynamicScheme(dark) else null

actual fun loadPackImage(path: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap()
}.getOrNull()

actual fun readTextFile(path: String): String? = runCatching { java.io.File(path).readText() }.getOrNull()

actual fun saveMedOsFile(name: String, text: String): String? = runCatching {
    val root = java.io.File(Environment.getExternalStorageDirectory(), "MedOs").apply { mkdirs() }
    // A fixed prefix keeps backups together and stops a crafted name escaping the folder.
    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
    val file = java.io.File(root, safe)
    file.writeText(text)
    file.absolutePath
}.getOrNull()

private fun medOsRoot() = java.io.File(Environment.getExternalStorageDirectory(), "MedOs")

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
    val ctx = AndroidEnv.appContext ?: return
    runCatching {
        val intent = Intent(ctx, ConverterService::class.java).apply {
            action = ConverterService.ACTION_START
            putExtra(ConverterService.EXTRA_SOURCES, sources.toTypedArray())
            putExtra(ConverterService.EXTRA_PACKS_ROOT, packsRoot)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
        else ctx.startService(intent)
    }.onFailure {
        com.medos.mobile.ui.ConverterController.finish("Could not start the converter: ${it.message ?: "unknown error"}")
    }
}

actual fun cancelConverterWork() {
    val ctx = AndroidEnv.appContext ?: return
    runCatching {
        ctx.startService(Intent(ctx, ConverterService::class.java).setAction(ConverterService.ACTION_CANCEL))
    }
}

/**
 * SAF tree picker (plan 7.7): a persisted grant to the chosen folder, so the user can point the app
 * at `/sdcard/MedOs` without the all-files permission. On primary shared storage we resolve the tree
 * back to a plain path the converter engine can use; other providers keep the (persisted) URI.
 */
@Composable
actual fun rememberFolderPicker(onPicked: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, flags) }
        onPicked(resolveTreePath(uri) ?: uri.toString())
    }
    return { launcher.launch(null) }
}

private fun resolveTreePath(uri: Uri): String? {
    if (!DocumentsContract.isTreeUri(uri)) return null
    val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val parts = id.split(":", limit = 2)
    if (parts.size == 2 && parts[0].equals("primary", true)) {
        return java.io.File(Environment.getExternalStorageDirectory(), parts[1]).absolutePath
    }
    return null
}

@Composable
actual fun rememberNotificationPermissionRequest(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
actual fun rememberStorageAccess(): StorageAccess {
    val granted by AndroidEnv.storageGranted
    return StorageAccess(granted) { AndroidEnv.requestStorageAccess?.invoke() }
}
