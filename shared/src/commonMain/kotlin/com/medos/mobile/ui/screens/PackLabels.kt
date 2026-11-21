package com.medos.mobile.ui.screens

import com.medos.mobile.data.PackEntryKind

/**
 * Shared labels for files that still appear in content screens (books, 3-D models, ACLS manuals).
 *
 * The generic pack/table/file database browser used to live here. It is gone: tapping a module now
 * opens a metadata-only sheet, so no SQLite browser screen exists to spin forever or swallow Back.
 * Only the small, pure helpers below remain.
 */

internal val PackEntryKind.label: String
    get() = when (this) {
        PackEntryKind.Database -> "SQLite database"
        PackEntryKind.Image -> "Image"
        PackEntryKind.Pdf -> "PDF"
        PackEntryKind.Epub -> "Book"
        PackEntryKind.Audio -> "Audio"
        PackEntryKind.Video -> "Video"
        PackEntryKind.Model -> "3-D model"
        PackEntryKind.Text -> "Text"
        PackEntryKind.Data -> "Data file"
        PackEntryKind.Archive -> "Archive"
        PackEntryKind.Other -> "File"
    }

internal fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.0f KB".format(bytes / 1e3)
    else -> "$bytes B"
}
