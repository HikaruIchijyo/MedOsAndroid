package com.medos.mobile

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** System back (Android). No-op on desktop. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** Light/dark status + navigation bar icons (Android). No-op on desktop. */
@Composable
expect fun SystemBarsEffect(darkTheme: Boolean)

/** Share plain text: Android share sheet, desktop clipboard. */
@Composable
expect fun rememberShareAction(): (String) -> Unit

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

/** The installed app's version ("0.1.59 (59)"), read from the platform, never hardcoded. */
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
