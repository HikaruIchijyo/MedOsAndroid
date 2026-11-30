package com.example.myapplication.ui

private val sourceScript = Regex("(?is)<script\\b([^>]*)>(.*?)</script\\s*>")
private val sourceScriptStart = Regex("(?is)<script\\b[^>]*>")
private val externalScriptSource = Regex("(?i)(?:^|\\s)src\\s*=")
private val formControl = Regex("(?i)<(input|select|textarea|button)\\b")

/**
 * Preserve the pack's original evaluator only for a locally identified UTD
 * calculator. This does not port formulas or mark them as native validated tools.
 * Ordinary article scripts remain excluded from the reader.
 */
internal fun prepareReaderSourceScripts(html: String, localUtdCalculator: Boolean = false): String {
    val scripts = sourceScript.findAll(html).toList()
    if (localUtdCalculator && scripts.any { it.groupValues[2].isNotBlank() } &&
        scripts.size == sourceScriptStart.findAll(html).count() &&
        scripts.none { externalScriptSource.containsMatchIn(it.groupValues[1]) }
    ) return html

    val withoutScripts = sourceScript.replace(html, "")
    if (!localUtdCalculator) return withoutScripts

    // Keep the source reference visible, but never present a dead interactive form.
    val reference = formControl.replace(withoutScripts) { "<${it.groupValues[1]} disabled" }
    return """<p role="status"><strong>Reference only.</strong> The local calculator runtime is unavailable in this installed pack.</p>""" + reference
}
