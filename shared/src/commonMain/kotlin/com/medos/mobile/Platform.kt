package com.medos.mobile

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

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

/** Whether Material You (wallpaper colours) is available on this device. */
expect fun dynamicColorSupported(): Boolean

/** The system wallpaper palette, or null where the platform has none (desktop, Android < 12). */
@Composable
expect fun rememberSystemColorScheme(dark: Boolean): ColorScheme?
