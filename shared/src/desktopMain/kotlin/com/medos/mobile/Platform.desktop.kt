package com.medos.mobile

import androidx.compose.runtime.Composable
import com.medos.mobile.data.AppIcon

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) { /* desktop: use the on-screen back arrow / Esc handled in the shell */ }

@Composable
actual fun SystemBarsEffect(darkTheme: Boolean) { /* no system bars on desktop */ }

@Composable
actual fun rememberShareAction(): (String) -> Unit {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    return { text -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }
}

@Composable
actual fun rememberAppIconSetter(): (AppIcon) -> Unit = { choice ->
    runCatching {
        // icon-a/b/c.png live in desktopApp/src/main/resources
        val url = AppIcon::class.java.getResource("/icon-${choice.id}.png")
        if (url != null) {
            val img = javax.imageio.ImageIO.read(url)
            java.awt.Window.getWindows().forEach { it.setIconImage(img) }
            if (java.awt.Taskbar.isTaskbarSupported()) runCatching { java.awt.Taskbar.getTaskbar().setIconImage(img) }
        }
    }
}
