package com.medos.mobile.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.UserDataStore

/** The local user-data database, when the platform could open one. Null on a device with no writable store. */
val LocalUserDataStore = staticCompositionLocalOf<UserDataStore?> { null }

/** Called after a restore so the shell rebuilds its in-memory state from the imported data. */
val LocalDataRestored = staticCompositionLocalOf<() -> Unit> { {} }

/** One bounded UI event. MedApp forwards these to the same phase timeline as repository events. */
data class UiDiagnostic(
    val phase: Diagnostics.Phase = Diagnostics.Phase.MODULE,
    val event: String,
    val target: String = "-",
    val kv: String = "-",
    val durMs: Long = -1L,
    val out: String = Diagnostics.Out.OK,
    val reason: String = Diagnostics.Reason.NONE,
)

/** Defaults to a no-op so previews and self-tests never need a shell. */
val LocalUiDiagnostics = staticCompositionLocalOf<(UiDiagnostic) -> Unit> { {} }
