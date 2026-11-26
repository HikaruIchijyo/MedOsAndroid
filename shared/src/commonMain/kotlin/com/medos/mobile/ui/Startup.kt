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
     * A single file staged by an Open-with/Share-to intent (Telegram, Files, Gmail). The platform
     * shell copies the content-URI stream to app-private cache and sets this; [MedApp] clears it
     * and raises the one `ImportController.sheetOpen` flag BEFORE calling `importPath`, so one tap
     * imports exactly one file and its progress/result are visible even if the file is rejected
     * before the importer claims its lock. Deliberately independent of [requested]: that flag only
     * triggers a folder *scan*, which must never bulk-import archives beside the one the user opened.
     */
    var incomingPath: String? by mutableStateOf(null)

    /**
     * A staging failure (unreadable URI, not a pack, too large). [MedApp] clears it, raises the same
     * one Import sheet flag synchronously, and reports it as a sanitized line in `ImportSheet` —
     * an intent-opened file is never a silent no-op.
     */
    var incomingError: String? by mutableStateOf(null)
}
