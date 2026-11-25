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

    /**
     * A single zip staged by an Open-with/Share-to intent (Telegram, Files, Gmail). The platform
     * shell copies the content-URI stream to app-private cache and sets this; [MedApp] clears it
     * before calling `ImportController.importPath`, so one tap imports exactly one file. It is
     * deliberately independent of [requested]: that flag only triggers a folder *scan*, which must
     * never bulk-import other archives lying beside the one the user opened.
     */
    var incomingPath: String? by mutableStateOf(null)

    /** A staging failure (unreadable URI, not a zip, too large), logged once by [MedApp]. */
    var incomingError: String? by mutableStateOf(null)

    /**
     * One pending request to raise the Import UI. Both shells watch it, so an intent-opened file
     * shows its progress and result even when the import itself rejects the file before claiming the
     * import lock. The shells clear it only when the user dismisses the sheet/drawer.
     */
    var raiseImportUi by mutableStateOf(false)
}
