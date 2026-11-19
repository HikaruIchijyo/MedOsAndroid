package com.medos.mobile

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
