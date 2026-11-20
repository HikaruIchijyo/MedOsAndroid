package com.medos.mobile.data

/**
 * A parsed EPUB. Only the spine's readable documents are kept: no styles, fonts or media are
 * copied, and the original file is never modified. Chapters are in book order, with plain text
 * ready for the exact-range highlight system the rest of the app uses.
 */
data class EpubBook(
    val title: String,
    val chapters: List<EpubChapter>,
)

data class EpubChapter(
    val title: String,
    val text: String,
)
