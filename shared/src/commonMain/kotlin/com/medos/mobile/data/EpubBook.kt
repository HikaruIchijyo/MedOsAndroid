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

/**
 * One contiguous slice of a chapter's plain text. [start]/[end] are offsets into the whole chapter,
 * so saved chapter-relative highlights keep working even though the reader no longer composes a
 * whole chapter as a single native text view.
 */
data class EpubTextChunk(
    val start: Int,
    val end: Int,
    val text: String,
)

/**
 * Split a chapter into [start, end) ranges. Boundaries prefer a paragraph, then any whitespace,
 * near the target length so a word is never cut in two. If a single paragraph is longer than the
 * target plus a small look-ahead, it is cut at the target — never inside a UTF-16 surrogate pair.
 * Returning ranges keeps the reader from copying the whole book's text into its row list.
 */
fun splitEpubRanges(text: String, chunkSize: Int = 2400): List<Pair<Int, Int>> {
    val target = chunkSize.coerceAtLeast(200)
    if (text.isEmpty()) return emptyList()
    if (text.length <= target) return listOf(0 to text.length)

    val out = ArrayList<Pair<Int, Int>>()
    var start = 0
    while (start < text.length) {
        if (text.length - start <= target) {
            out += start to text.length
            break
        }
        val cut = start + target
        val lower = start + (target * 3 / 5)
        var boundary = -1
        // A newline is the nicest place to stop; look back only within the last 40% of the window.
        for (i in cut - 1 downTo lower) {
            if (text[i] == '\n') { boundary = i + 1; break }
        }
        if (boundary < 0) {
            for (i in cut - 1 downTo lower) {
                if (text[i].isWhitespace()) { boundary = i + 1; break }
            }
        }
        if (boundary < 0) {
            // Long paragraph: take the first whitespace just after the target instead of splitting
            // a word, but never grow the chunk by more than a fifth.
            val forward = (cut + target / 5).coerceAtMost(text.length)
            for (i in cut until forward) {
                if (text[i].isWhitespace()) { boundary = i + 1; break }
            }
        }
        if (boundary < 0) boundary = cut
        if (boundary > start && boundary < text.length &&
            text[boundary - 1].code in 0xD800..0xDBFF && text[boundary].code in 0xDC00..0xDFFF
        ) boundary += 1
        if (boundary <= start) boundary = start + 1
        out += start to boundary
        start = boundary
    }
    return out
}

/** Text-bearing form of [splitEpubRanges], used by callers that need the slice immediately. */
fun splitEpubText(text: String, chunkSize: Int = 2400): List<EpubTextChunk> =
    splitEpubRanges(text, chunkSize).map { (start, end) -> EpubTextChunk(start, end, text.substring(start, end)) }

/** One row of the EPUB's single continuous reading list. */
sealed interface EpubRow {
    val chapter: Int
    val key: String

    data class Heading(override val chapter: Int, val title: String) : EpubRow {
        override val key = "heading:$chapter"
    }

    data class Body(override val chapter: Int, val index: Int, val start: Int, val end: Int) : EpubRow {
        override val key = "body:$chapter:$index"
    }
}

/** Heading + body ranges for every chapter, in book order. Pure so navigation can be tested. */
fun EpubBook.readingRows(chunkSize: Int = 2400): List<EpubRow> = buildList {
    chapters.forEachIndexed { chapter, item ->
        add(EpubRow.Heading(chapter, item.title))
        splitEpubRanges(item.text, chunkSize).forEachIndexed { index, (start, end) ->
            add(EpubRow.Body(chapter, index, start, end))
        }
    }
}
