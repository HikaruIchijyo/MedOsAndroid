package com.medos.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Set by the platform shell once the import folder is reachable (storage permission granted), so
 * the shared UI can scan there and tell the user what is waiting. A launch only scans — it never
 * bulk-imports every archive in the folder. `MedApp` clears the flag once it has started the scan.
 */
object StartupImport {
    var requested by mutableStateOf(false)
}
