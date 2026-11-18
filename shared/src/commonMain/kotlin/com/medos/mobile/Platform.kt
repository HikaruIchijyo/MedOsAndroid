package com.medos.mobile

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
