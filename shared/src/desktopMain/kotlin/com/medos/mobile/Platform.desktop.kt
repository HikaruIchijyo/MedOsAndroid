package com.medos.mobile

import androidx.compose.runtime.Composable

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) { /* desktop: use the on-screen back arrow / Esc handled in the shell */ }

@Composable
actual fun SystemBarsEffect(darkTheme: Boolean) { /* no system bars on desktop */ }

@Composable
actual fun rememberShareAction(): (String) -> Unit {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    return { text -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }
}
