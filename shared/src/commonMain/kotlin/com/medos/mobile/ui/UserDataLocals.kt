package com.medos.mobile.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.UserDataStore

/** The local user-data database, when the platform could open one. Null on a device with no writable store. */
val LocalUserDataStore = staticCompositionLocalOf<UserDataStore?> { null }

/** Called after a restore so the shell rebuilds its in-memory state from the imported data. */
val LocalDataRestored = staticCompositionLocalOf<() -> Unit> { {} }
