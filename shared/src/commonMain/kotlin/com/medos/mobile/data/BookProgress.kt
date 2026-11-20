package com.medos.mobile.data

import kotlinx.serialization.Serializable

/**
 * The last page the user actually reached in a book, written by the reader as they turn pages.
 *
 * Nothing here is guessed or prefilled: a book only has progress once it has been opened. The
 * path is the absolute file path so two copies of the same title never share a position.
 */
@Serializable
data class BookProgress(
    val path: String,
    /** Zero-based page index, the same convention the PDF reader uses. */
    val page: Int,
    val pageCount: Int,
    val updatedAt: Long = 0L,
) {
    /** Percentage of the book already read, derived only from the two real numbers above. */
    val percent: Int get() = if (pageCount > 0) ((page + 1) * 100 / pageCount).coerceIn(0, 100) else 0

    /** Pages still to go; never an estimate of time. */
    val pagesLeft: Int get() = (pageCount - page - 1).coerceAtLeast(0)
}
