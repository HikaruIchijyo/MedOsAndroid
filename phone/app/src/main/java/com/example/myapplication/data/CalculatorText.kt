package com.example.myapplication.data

/** Small, dependency-free helpers for calculator text shown in the UI. */
object CalculatorText {
    private val commentPattern = Regex("""(?s)<!--.*?-->""")
    private val scriptPattern = Regex("""(?is)<script\b[^>]*>.*?</script\s*>""")
    private val stylePattern = Regex("""(?is)<style\b[^>]*>.*?</style\s*>""")
    private val breakPattern = Regex("""(?i)<br\s*/?>""")
    private val blockTagPattern = Regex(
        """(?i)</?(?:p|div|section|article|header|footer|main|aside|blockquote|h[1-6]|table|thead|tbody|tfoot|tr|ul|ol|dl)\b[^>]*>"""
    )
    private val openListItemPattern = Regex("""(?i)<li\b[^>]*>""")
    private val closeListItemPattern = Regex("""(?i)</li\s*>""")
    private val remainingTagPattern = Regex("""</?[A-Za-z][A-Za-z0-9-]*(?:\s[^>]*)?/?>""")
    private val entityPattern = Regex("""&(?:(#x[0-9a-fA-F]+)|(#\d+)|([A-Za-z][A-Za-z0-9]+));""")
    private val horizontalWhitespacePattern = Regex("""[^\S\n]+""")

    private val namedEntities = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to "\u00A0",
        "ndash" to "–",
        "mdash" to "—",
        "hellip" to "…",
        "bull" to "•",
        "ge" to "≥",
        "le" to "≤",
        "ne" to "≠",
        "times" to "×",
        "divide" to "÷",
        "deg" to "°",
        "plusmn" to "±",
        "micro" to "µ",
        "frac12" to "½",
        "frac14" to "¼",
        "frac34" to "¾",
        "trade" to "™",
        "reg" to "®",
        "copy" to "©",
    )

    /** Converts bundled markup into plain text; returns null when nothing readable remains. */
    fun toReadableText(raw: String?): String? {
        if (raw.isNullOrBlank()) return null

        var text = commentPattern.replace(raw, "")
        text = scriptPattern.replace(text, "")
        text = stylePattern.replace(text, "")
        text = breakPattern.replace(text, "\n")
        text = blockTagPattern.replace(text, "\n")
        text = openListItemPattern.replace(text, "\n• ")
        text = closeListItemPattern.replace(text, "\n")
        text = remainingTagPattern.replace(text, "")
        text = decodeEntities(text)
        text = text.replace('\u00A0', ' ')

        val normalized = text.replace('\r', '\n')
            .lineSequence()
            .map { horizontalWhitespacePattern.replace(it, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return normalized.takeIf { it.isNotEmpty() }
    }

    /** Scores may include half points, but whole scores must not show a trailing .0. */
    fun formatScore(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        return if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
    }

    /**
     * Prefers the data's real unit. A blank or identifier-like unit (`height_cm`,
     * `spo2_percent`) falls back to a readable hint from the field label; a real unit
     * is never replaced.
     */
    fun displayUnit(raw: String?, label: String?): String? {
        val rawText = raw?.trim().orEmpty()
        if (rawText.isNotEmpty() && '_' !in rawText) return toReadableText(rawText)
        return unitHint(label)
    }

    private fun unitHint(label: String?): String? {
        val text = toReadableText(label)?.lowercase() ?: return null
        return when {
            "respiratory rate" in text -> "breaths/min"
            "oxygen saturation" in text || Regex("""\bspo2\b""").containsMatchIn(text) -> "%"
            "blood pressure" in text -> "mmHg"
            Regex("""\bsystolic\b""").containsMatchIn(text) -> "mmHg"
            Regex("""\bdiastolic\b""").containsMatchIn(text) -> "mmHg"
            "heart rate" in text || Regex("""\bpulse\b""").containsMatchIn(text) -> "bpm"
            Regex("""\bbmi\b""").containsMatchIn(text) -> "kg/m²"
            Regex("""\bheight\b""").containsMatchIn(text) -> "cm"
            Regex("""\bweight\b""").containsMatchIn(text) -> "kg"
            Regex("""\btemperature\b""").containsMatchIn(text) -> "°C"
            Regex("""\bdistance\b""").containsMatchIn(text) -> "m"
            Regex("""\bage\b""").containsMatchIn(text) && "month" !in text -> "years"
            else -> null
        }
    }

    private fun decodeEntities(text: String): String = entityPattern.replace(text) { match ->
        when {
            match.groupValues[1].isNotEmpty() -> decodeNumericEntity(match.groupValues[1], 16, match.value)
            match.groupValues[2].isNotEmpty() -> decodeNumericEntity(match.groupValues[2], 10, match.value)
            else -> namedEntities[match.groupValues[3]] ?: match.value
        }
    }

    private fun decodeNumericEntity(value: String, radix: Int, original: String): String {
        val digits = if (radix == 16) value.removePrefix("#x") else value.removePrefix("#")
        val codePoint = digits.toIntOrNull(radix) ?: return original
        return codePointToString(codePoint)
    }

    private fun codePointToString(value: Int): String {
        val safe = value.takeIf { it in 0..Character.MAX_CODE_POINT } ?: 0xFFFD
        return String(Character.toChars(safe))
    }
}
