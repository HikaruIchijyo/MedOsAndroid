package com.medos.mobile.data

/**
 * Mechanical HTML -> text and HTML -> sections.
 *
 * UpToDate topics arrive as one HTML document. The reader shows them as sections split at the
 * source's own headings; nothing is rewritten, reordered or summarised, and the HTML column in the
 * pack stays authoritative. Anything this function cannot map to text is dropped from the reading
 * view, never invented.
 */
private val SCRIPT = Regex("<(script|style)\\b[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
/** A real tag only: a decoded "x < y" must never be mistaken for markup. */
private val TAG = Regex("</?[A-Za-z][A-Za-z0-9:-]*(\\s[^<>]*?)?/?>", RegexOption.IGNORE_CASE)
private val HEADING = Regex("<h([1-6])\\b[^>]*>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val BLOCK = Regex("</(p|div|li|tr|h[1-6]|section|table|ul|ol|blockquote|dt|dd)>", RegexOption.IGNORE_CASE)
private val BREAK = Regex("<(br|hr)\\s*/?>", RegexOption.IGNORE_CASE)
private val SPACES = Regex("[ \\t\\r\\f\\v\\u00a0]+")
private val BLANKS = Regex("\\n{3,}")
/** Media referenced by an article, kept so the reader can show it with its own text. */
private val MEDIA_SRC = Regex(
    """<(?:img|video|audio|source)\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""",
    RegexOption.IGNORE_CASE,
)
private fun imageRefs(markup: String): List<String> = MEDIA_SRC.findAll(markup)
    .map { it.groupValues[1].trim() }
    .filter { it.isNotBlank() && !it.startsWith("data:", true) && !it.startsWith("http://", true) && !it.startsWith("https://", true) }
    .distinct()
    .toList()

fun decodeEntities(text: String): String {
    if (!text.contains('&')) return text
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c != '&') { sb.append(c); i++; continue }
        val end = text.indexOf(';', i + 1)
        if (end < 0 || end - i > 10) { sb.append(c); i++; continue }
        val body = text.substring(i + 1, end)
        val replacement = when {
            body.equals("amp", true) -> "&"
            body.equals("lt", true) -> "<"
            body.equals("gt", true) -> ">"
            body.equals("quot", true) -> "\""
            body.equals("apos", true) -> "'"
            body.equals("nbsp", true) -> " "
            body.startsWith("#x", true) -> body.drop(2).toIntOrNull(16)?.let { code -> codePoint(code) }
            body.startsWith("#") -> body.drop(1).toIntOrNull()?.let { code -> codePoint(code) }
            body.equals("ndash", true) -> "\u2013"
            body.equals("mdash", true) -> "\u2014"
            body.equals("hellip", true) -> "\u2026"
            body.equals("deg", true) -> "\u00b0"
            body.equals("plusmn", true) -> "\u00b1"
            body.equals("times", true) -> "\u00d7"
            body.equals("ge", true) -> "\u2265"
            body.equals("le", true) -> "\u2264"
            body.equals("micro", true) -> "\u00b5"
            else -> null
        }
        if (replacement == null) { sb.append(c); i++ } else { sb.append(replacement); i = end + 1 }
    }
    return sb.toString()
}

private fun codePoint(code: Int): String? =
    if (code in 1..0x10FFFF) code.toChar().toString() else null

/** Strip script/style/comment blocks for safe display. */
fun stripHtmlJunk(markup: String): String =
    if (markup.isBlank()) "" else COMMENT.replace(SCRIPT.replace(markup, " "), " ")

/** Tags stripped, block boundaries kept as newlines, entities decoded. */
fun htmlToText(markup: String): String {
    if (markup.isBlank()) return ""
    // Decode entities BEFORE stripping tags: encoded `<i>` / `<style>` must be treated as markup,
    // not shown as literal text. A second junk pass catches blocks that were encoded in the source.
    var s = decodeEntities(stripHtmlJunk(markup))
    s = stripHtmlJunk(s)
    s = HEADING.replace(s) { "\n" + TAG.replace(it.groupValues[2], " ") + "\n" }
    s = BREAK.replace(s, "\n")
    s = BLOCK.replace(s, "\n")
    s = TAG.replace(s, " ")
    s = SPACES.replace(s, " ")
    s = s.lines().joinToString("\n") { it.trim() }
    s = BLANKS.replace(s, "\n\n")
    return s.trim()
}

/** A cleaned, single-line preview for cards/peek surfaces. */
fun cleanPreview(text: String?, maxChars: Int = 400): String {
    val t = htmlToText(text.orEmpty()).replace(Regex("\\s+"), " ").trim()
    if (t.isEmpty()) return ""
    return if (t.length <= maxChars) t else t.take(maxChars).trimEnd() + "…"
}

/** Splits a document at its own headings; the text before the first heading gets [leadHeading]. */
fun htmlToSections(markup: String, leadHeading: String = "Overview"): List<ReaderSection> {
    if (markup.isBlank()) return emptyList()
    val sections = mutableListOf<ReaderSection>()
    var cursor = 0
    var heading = leadHeading
    val body = StringBuilder()

    fun flush() {
        val markup = body.toString()
        val text = htmlToText(markup)
        if (text.isNotBlank() || imageRefs(markup).isNotEmpty()) {
            sections += ReaderSection(heading, text, imageRefs(markup))
        }
        body.setLength(0)
    }

    for (m in HEADING.findAll(markup)) {
        body.appendRange(markup, cursor, m.range.first)
        flush()
        heading = htmlToText(m.groupValues[2]).ifBlank { leadHeading }
        cursor = m.range.last + 1
    }
    body.appendRange(markup, cursor, markup.length)
    flush()
    return sections
}
