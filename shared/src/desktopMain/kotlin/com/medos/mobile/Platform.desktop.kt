package com.medos.mobile

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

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
