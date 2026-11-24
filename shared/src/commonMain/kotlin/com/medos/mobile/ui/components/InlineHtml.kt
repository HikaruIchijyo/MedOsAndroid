package com.medos.mobile.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.medos.mobile.data.decodeEntities

private val TAG_RE = Regex("<(/?)([a-zA-Z0-9]+)(?:\\s[^>]*)?>")

/**
 * Render simple inline HTML tags (<i>/<em>/<b>/<strong>) inside data-driven names/titles.
 * Unknown tags are dropped; entities are decoded exactly once. Works in bold contexts because
 * styles are applied as spans on top of the surrounding Text style. Entities are decoded BEFORE
 * tag parsing so an encoded `&lt;i&gt;title&lt;/i&gt;` is treated as markup too, not shown raw.
 */
fun inlineHtml(text: String?): AnnotatedString {
    val raw = decodeEntities(text.orEmpty())
    if (raw.isEmpty()) return AnnotatedString("")
    if (!raw.contains('<') && !raw.contains('&')) return AnnotatedString(raw)

    data class Frame(var bold: Int = 0, var italic: Int = 0)
    return buildAnnotatedString {
        val frames = ArrayDeque(listOf(Frame()))
        fun styleOf(): SpanStyle? {
            val f = frames.last()
            val b = if (f.bold > 0) FontWeight.Bold else null
            val it = if (f.italic > 0) FontStyle.Italic else null
            return if (b == null && it == null) null else SpanStyle(fontWeight = b, fontStyle = it)
        }
        fun appendStyled(s: String) {
            if (s.isEmpty()) return
            val st = styleOf()
            if (st == null) append(s) else withStyle(st) { append(s) }
        }
        var idx = 0
        while (idx < raw.length) {
            val lt = raw.indexOf('<', idx)
            if (lt < 0) { appendStyled(raw.substring(idx)); break }
            if (lt > idx) appendStyled(raw.substring(idx, lt))
            val m = TAG_RE.matchAt(raw, lt)
            if (m == null) { appendStyled("<"); idx = lt + 1; continue }
            val closing = m.groupValues[1] == "/"
            when (m.groupValues[2].lowercase()) {
                "b", "strong" -> {
                    if (closing) {
                        if (frames.size > 1) frames.removeLast() else frames[0] = Frame()
                    } else {
                        val f = frames.last().copy(); f.bold += 1; frames.addLast(f)
                    }
                }
                "i", "em" -> {
                    if (closing) {
                        if (frames.size > 1) frames.removeLast() else frames[0] = Frame()
                    } else {
                        val f = frames.last().copy(); f.italic += 1; frames.addLast(f)
                    }
                }
                "br" -> append("\n")
                else -> Unit // strip unknown tags
            }
            idx = m.range.last + 1
        }
    }
}

/** Plain text with inline HTML stripped to readable text (entities decoded). */
fun stripInlineHtml(text: String?): String = inlineHtml(text).text
