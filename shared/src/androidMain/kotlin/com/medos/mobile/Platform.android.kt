package com.medos.mobile

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.medos.mobile.data.SettingsStorage
import com.medos.mobile.ui.ImportForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-lifetime scope for work that must survive a screen closing or an Activity recreation.
 * Held at file scope, not in a composable, so a multi-minute import is never cancelled by the UI.
 */
private val medosAppScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

actual fun applicationScope(): CoroutineScope = medosAppScope

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // One back primitive for the whole app. PredictiveBackHandler is backed by the platform's
    // OnBackInvokedCallback, so it covers both the gesture and the hardware key and lets the system
    // show the commit animation. A cancelled swipe aborts the flow and must not navigate; a normal
    // completion (including a plain key press) fires exactly one back action.
    PredictiveBackHandler(enabled) { progress ->
        try {
            progress.collect { }
            onBack()
        } catch (_: kotlin.coroutines.cancellation.CancellationException) {
            // The user backed out of the gesture: no navigation, no haptic, no double fire.
        }
    }
}

/**
 * API 33+ with `enableOnBackInvokedCallback="true"` (and 34+ by default for this target SDK) routes
 * edge swipes through the OnBackInvokedCallback that [PlatformBackHandler] already handles.
 */
actual fun platformOwnsBackGesture(): Boolean = Build.VERSION.SDK_INT >= 33

/** Finish the Activity only after the in-app "Leave MedOS?" dialog was confirmed. */
actual fun exitApp() { AndroidEnv.activity?.finish() }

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
actual fun rememberShareFileAction(): (String) -> Boolean {
    val ctx = LocalContext.current
    return remember(ctx) { { path: String ->
        runCatching {
            val file = java.io.File(path)
            if (!file.isFile) return@runCatching false
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    } }
}

@Composable
actual fun rememberHaptics(): (HapticTick) -> Unit {
    val view = LocalView.current
    return remember(view) { { tick: HapticTick ->
        val constant = when (tick) {
            HapticTick.Selection -> android.view.HapticFeedbackConstants.CLOCK_TICK
            HapticTick.Confirm -> android.view.HapticFeedbackConstants.CONTEXT_CLICK
        }
        // View-level haptics work on every API level, unlike Compose's TextHandleMove which most
        // devices ignore. The global "haptic feedback" setting is still respected.
        view.performHapticFeedback(constant)
        Unit
    } }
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

private fun maybeDecryptedMedia(path: String): ByteArray? = runCatching {
    val file = java.io.File(path)
    val bytes = file.readBytes()
    com.medos.mobile.data.QBankCrypto.decryptMedia(bytes, file.name)
}.getOrNull()

actual fun loadPackImage(path: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap()
        ?: maybeDecryptedMedia(path)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
}.getOrNull()

actual fun loadPackImageScaled(path: String, maxDimension: Int): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(path, bounds)
    var bw = bounds.outWidth; var bh = bounds.outHeight
    var plain: ByteArray? = null
    if (bw <= 0 || bh <= 0) {
        plain = maybeDecryptedMedia(path) ?: return@runCatching null
        android.graphics.BitmapFactory.decodeByteArray(plain, 0, plain.size, bounds)
        bw = bounds.outWidth; bh = bounds.outHeight
    }
    val largest = maxOf(bw, bh)
    var sample = 1
    while (largest / (sample * 2) >= maxDimension && sample < 16) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = if (plain != null) android.graphics.BitmapFactory.decodeByteArray(plain, 0, plain.size, opts)
    else android.graphics.BitmapFactory.decodeFile(path, opts)
    bmp?.asImageBitmap()
}.getOrNull()

actual fun readTextFile(path: String): String? = runCatching { java.io.File(path).readText() }.getOrNull()
actual fun readBytesFile(path: String): ByteArray? = runCatching { java.io.File(path).readBytes() }.getOrNull()

actual fun loadEpubBook(path: String): com.medos.mobile.data.EpubBook? =
    com.medos.mobile.data.packs.JvmEpubLoader.load(path)

/**
 * Native lock: the platform BiometricPrompt with device credentials allowed, so a phone with no
 * enrolled biometrics still unlocks with the user's PIN/pattern/password. API 26–27 fall back to
 * KeyguardManager's credential intent. Nothing about the lock is stored in the app — it is purely
 * the OS gate in front of the UI.
 */
@Composable
actual fun rememberAppLock(): AppLock {
    val context = LocalContext.current
    var callbacks by remember { mutableStateOf<Pair<() -> Unit, (String) -> Unit>?>(null) }
    val foregroundState = remember { mutableStateOf(true) }
    // While the OS credential activity is on screen, our activity stops; that is not the user leaving
    // the app, so ignore foreground changes until authentication finishes to avoid an unlock loop.
    var authInFlight by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(context) {
        val app = context.applicationContext as? android.app.Application
        val cb = object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: Activity) { if (!authInFlight) foregroundState.value = true }
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) { if (!authInFlight) foregroundState.value = false }
            override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        }
        app?.registerActivityLifecycleCallbacks(cb)
        onDispose { app?.unregisterActivityLifecycleCallbacks(cb) }
    }
    val credentialLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val pair = callbacks
        callbacks = null
        authInFlight = false
        if (result.resultCode == Activity.RESULT_OK) pair?.first?.invoke()
        else pair?.second?.invoke("Device unlock was not completed")
    }
    return remember(context, credentialLauncher) {
        object : AppLock {
            override val available: Boolean get() = lockAvailable(context)
            override val foreground: Boolean get() = foregroundState.value

            override fun authenticate(onSuccess: () -> Unit, onError: (String) -> Unit) {
                callbacks = onSuccess to onError
                authInFlight = true
                fun done(error: String? = null) {
                    callbacks = null
                    authInFlight = false
                    if (error != null) onError(error) else onSuccess()
                }
                if (Build.VERSION.SDK_INT >= 28 && lockAvailable(context)) {
                    val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
                    // Both build() and authenticate() can throw SecurityException when the process
                    // lacks USE_BIOMETRIC (older installs, restrictive OEM builds). Catch both so a
                    // lock can never crash the app on the main thread; fall through to the device-
                    // credential activity below, which needs only an ordinary device lock.
                    val authenticated = runCatching {
                        val prompt = BiometricPrompt.Builder(context)
                            .setTitle("Unlock MedOS")
                            .setSubtitle("Confirm your device lock")
                            .setDeviceCredentialAllowed(true)
                            .setNegativeButton("Cancel", executor) { _: DialogInterface?, _: Int -> done("Unlock cancelled") }
                            .build()
                        prompt.authenticate(
                            CancellationSignal(), executor,
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    executor.execute { done() }
                                }
                                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                    // ERROR_CANCELED = 1, ERROR_USER_CANCELED = 10 (stable platform values).
                                    val cancelled = errorCode == 1 || errorCode == 10
                                    executor.execute { if (cancelled) done("Unlock cancelled") else done(errString.toString()) }
                                }
                            },
                        )
                    }.isSuccess
                    if (authenticated) return
                }
                val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                val intent = runCatching {
                    km?.createConfirmDeviceCredentialIntent("Unlock MedOS", "Confirm your device lock")
                }.getOrNull()
                if (intent != null) credentialLauncher.launch(intent)
                else done("No device lock is configured on this phone")
            }
        }
    }
}

private fun lockAvailable(context: Context): Boolean =
    (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

/** Android keeps its fixed primary-storage folder; only the desktop shell can change this. */
actual fun storageRoot(): String =
    java.io.File(Environment.getExternalStorageDirectory(), "MedOs").absolutePath
actual fun storageRootEditable(): Boolean = false
actual fun setStorageRoot(path: String): String? = "Storage location can only be changed on Windows."

actual fun saveMedOsFile(name: String, text: String): String? = runCatching {
    val root = java.io.File(Environment.getExternalStorageDirectory(), "MedOs").apply { mkdirs() }
    // A fixed prefix keeps backups together and stops a crafted name escaping the folder.
    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
    val file = java.io.File(root, safe)
    file.writeText(text)
    file.absolutePath
}.getOrNull()

private fun medOsRoot() = java.io.File(Environment.getExternalStorageDirectory(), "MedOs")

actual fun deleteAllAppData(packsRoot: String): Int = runCatching {
    val packs = java.io.File(packsRoot).canonicalFile
    val root = packs.parentFile ?: packs
    var removed = 0
    // Keep the packs folder itself: imports and the store expect it to exist.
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
        groupMedicalFolders(java.io.File(Environment.getExternalStorageDirectory(), "MedOs/pdf-notes"))
    }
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

// ───────────── pack import foreground service (plan C1) ─────────────

actual fun startImportForeground(label: String) {
    val ctx = AndroidEnv.appContext ?: return
    runCatching {
        val intent = Intent(ctx, ImportService::class.java).apply {
            action = ImportService.ACTION_START
            putExtra(ImportService.EXTRA_LABEL, label)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
        else ctx.startService(intent)
    }.onFailure {
        // A foreground-service restriction must not stop the import: the app-scoped coroutine
        // still runs; it just lacks the extra process priority and notification this run.
        Log.w("MedOS/Platform", "Import foreground service could not start; import continues in app scope", it)
    }
}

actual fun updateImportForeground(
    label: String, stage: String, done: Long, total: Long,
    doneFiles: Int, totalFiles: Int,
) {
    ImportForeground.update(label, stage, done, total, doneFiles, totalFiles)
    ImportService.refresh()
}

actual fun stopImportForeground() {
    ImportService.stop()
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

/** SAF single-file picker: primary storage resolves to a path; other providers are cached locally. */
@Composable
actual fun rememberFilePicker(onPicked: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = resolveDocumentPath(uri) ?: copyUriToCache(ctx, uri)
        if (path != null) onPicked(path)
    }
    return {
        launcher.launch(
            arrayOf(
                "application/zip", "application/x-zip-compressed", "application/octet-stream",
                "application/x-sqlite3", "application/vnd.sqlite3", "*/*",
            ),
        )
    }
}

private fun resolveDocumentPath(uri: Uri): String? {
    val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
    val parts = id.split(":", limit = 2)
    if (parts.size == 2 && parts[0].equals("primary", true)) {
        return java.io.File(Environment.getExternalStorageDirectory(), parts[1]).absolutePath
    }
    return null
}

private fun copyUriToCache(ctx: Context, uri: Uri): String? = runCatching {
    val name = runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.ifBlank { "picked-data" } ?: "picked-data"
    val out = java.io.File(ctx.cacheDir, "picked-${System.currentTimeMillis()}-${name.substringAfterLast('/')}")
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        java.io.BufferedOutputStream(out.outputStream()).use { output -> input.copyTo(output, 1 shl 16) }
    } ?: return null
    out.absolutePath
}.getOrNull()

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
