package com.medos.mobile.data

/**
 * A book or document file the Library can list and open, wherever it lives on the device:
 * loose files the user copied into the MedOs books folder, or book files inside an installed pack.
 *
 * [path] is absolute so the platform's file opener can hand it straight to a PDF/EPUB reader.
 */
data class LibraryFile(
    val path: String,
    val name: String,
    val bytes: Long,
    val kind: PackEntryKind,
    val source: String,
    /**
     * False when the file is listed in an installed pack's manifest but its bytes are not on this
     * device. Such a row can be browsed but not opened; the Library calls it "Not downloaded".
     */
    val available: Boolean = true,
)

/** Only these formats are real, readable books; databases and images stay in their own screens. */
val PackEntryKind.isBook: Boolean
    get() = this == PackEntryKind.Pdf || this == PackEntryKind.Epub || this == PackEntryKind.Text

val LibraryFile.isBook: Boolean get() = kind.isBook
