package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Set by the platform shell once the import folder is reachable (storage permission granted), so
 * the shared UI can scan and import there with its log sheet open instead of doing that work on a
 * background thread behind the user's back. `MedApp` clears it once it has started the import.
 */
object StartupImport {
    var requested by mutableStateOf(false)
}
