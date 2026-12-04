package com.example.myapplication.data

/**
 * Question, explanation and answer cells reach the reader already formatted by
 * [QbankRepository.renderUWorldHtml]: either the pack's own HTML, or plaintext that
 * `UWorldCrypto.escapePlainText` escaped (`&amp;`, `&#39;`, `&lt;`, …) and that the reference
 * annotator then decorated with real `<span class="glossary …">` tags.
 *
 * So the reader must not escape those values again. Doing so turned `&#39;` into a visible
 * `&#39;` and a real `<span …>` into visible tag source in the WebView. Only a value that
 * carries neither a tag nor an entity is still raw text (a caller that skipped the repository),
 * and only that one is escaped here.
 */
internal fun qbankHtml(value: String): String {
    val trimmed = value.trim()
    if (trimmed.isBlank()) return ""
    val html = if (qbankHtmlTag.containsMatchIn(trimmed) || qbankHtmlEntity.containsMatchIn(trimmed)) {
        trimmed
    } else {
        escapeHtml(trimmed).replace("\n", "<br>")
    }
    return html
        // Strip the question/explanation's own light-mode stylesheets so the reader's
        // dark/light theme wins. Some UWorld/AMBOSS stems & explanations ship embedded
        // <style> blocks (body{color:#000}, white backgrounds) + stylesheet <link>s that
        // out-specify MedOSWebView's reader style → dark-on-dark or light-on-light text.
        .replace(Regex("""(?is)<style[^>]*>.*?</style>"""), "")
        .replace(Regex("""(?i)<link[^>]*rel\s*=\s*['"]?stylesheet['"]?[^>]*>"""), "")
}

/** A real tag: a name, an end tag or a declaration, closed on the same line. `< 90` is not one. */
private val qbankHtmlTag = Regex("""(?i)<(?:[a-z!/][^>]*)>""")

/** A named or numeric character reference, which means the value is already escaped. */
private val qbankHtmlEntity = Regex("""&(?:#\d+|#x[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);""")

/**
 * True when the rendered explanation carries something worth a card: visible text,
 * media/exhibit/table HTML, or a medos-content link. Tag-only or blank HTML is false.
 */
internal fun qbankHasExplanation(raw: String): Boolean {
    val html = qbankHtml(raw)
    if (html.isBlank()) return false
    val text = html
        .replace(Regex("""(?is)<(script|style)[^>]*>.*?</\1>"""), " ")
        .replace(Regex("""(?s)<[^>]+>"""), " ")
        .replace(Regex("""&(?:#\d+|#x[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);"""), " ")
        .replace('\u00A0', ' ')
        .trim()
    if (text.isNotEmpty()) return true
    return Regex("""(?is)<(img|video|audio|iframe|table|figure|svg)\b""").containsMatchIn(html) ||
        html.contains("medos-content://")
}

private fun escapeHtml(value: String): String {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}
