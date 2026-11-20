package com.medos.mobile.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A highlight drawn on a PDF page. Coordinates are normalised to 0..1 of the rendered page, so a
 * highlight follows the text when the page is zoomed or the window resized. [color] is an ARGB int.
 * [note] is the user's own text attached to the highlight (optional).
 */
@Serializable
data class PdfHighlight(
    val id: String,
    val page: Int,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val color: Long,
    val note: String = "",
)

/** Stable key for a document's notes: derived from its absolute path so two files never share notes. */
fun pdfNotesKey(path: String): String {
    var h = 1469598103934665603UL // FNV-1a 64-bit
    for (b in path.encodeToByteArray()) {
        h = (h xor b.toULong()) * 1099511628211UL
    }
    return h.toString(16).padStart(16, '0')
}

private val pdfJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun encodePdfHighlights(items: List<PdfHighlight>): String = pdfJson.encodeToString(items)

fun decodePdfHighlights(raw: String): List<PdfHighlight> =
    runCatching { pdfJson.decodeFromString<List<PdfHighlight>>(raw) }.getOrDefault(emptyList())
