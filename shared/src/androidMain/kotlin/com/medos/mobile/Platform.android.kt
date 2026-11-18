package com.medos.mobile

import android.app.Activity
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.medos.mobile.data.SettingsStorage

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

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
actual fun rememberAppIconSetter(): (AppIcon) -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return remember(ctx) {
        { choice: AppIcon ->
            val pm = ctx.packageManager
            val enabled = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val disabled = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            fun alias(i: AppIcon) = android.content.ComponentName(ctx.packageName, "com.medos.mobile.Icon${i.id.uppercase()}")
            fun isOn(i: AppIcon): Boolean {
                val st = pm.getComponentEnabledSetting(alias(i))
                // DEFAULT means "as declared in the manifest": only the Cross alias is enabled there.
                return st == enabled ||
                    (st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && i == AppIcon.Cross)
            }
            if (!isOn(choice) || AppIcon.entries.any { it != choice && isOn(it) }) {
                // Enable the new alias first so there is always a launcher entry, then disable the rest.
                pm.setComponentEnabledSetting(alias(choice), enabled, android.content.pm.PackageManager.DONT_KILL_APP)
                AppIcon.entries.filter { it != choice }.forEach {
                    pm.setComponentEnabledSetting(alias(it), disabled, android.content.pm.PackageManager.DONT_KILL_APP)
                }
            }
        }
    }
}
