package com.medos.mobile.data.packs

import com.medos.mobile.data.htmlToText

/**
 * Pure, display-only label rules for installed packs. Nothing here edits a stored title, id, route
 * or media link — these functions only decide what text a shelf is labelled with on screen, so the
 * source pack stays authoritative and verbatim in the repository and in search.
 */
object PackLabels {
    /** `Lexicom/L`, `Lexicomp/P`, `Lexicom/p` and spaced slash variants, case-insensitive. */
    private val LEXICOM_VARIANT = Regex("^lexicomp?\\s*/\\s*(p|l|lexi|lexicomp)$", RegexOption.IGNORE_CASE)

    /**
     * R13: the user's own spelling is `Lexicom`. Vendor manifests use several casings and a `/P`
     * or `/L` suffix (`Lexicomp/P`, `Lexicom/p`, `Lexicom / L`, …). Collapse every such variant to
     * exactly `Lexicom` for display. Any other label is returned byte-for-byte unchanged.
     */
    fun displayLabel(raw: String): String {
        // Scoped to display only: a shelf title that carries raw HTML/entities is decoded here so
        // the tab reads as text. Plain labels stay byte-for-byte identical, and the repository,
        // search index and source manifest keep the original string.
        val cleaned = if ('<' in raw || '&' in raw) htmlToText(raw).trim() else raw
        return if (LEXICOM_VARIANT.matches(cleaned.trim())) "Lexicom" else cleaned
    }

    /**
     * Hide only derived duplicate shelves from the visible clinical tabs; their articles, search
     * hits and deep links remain in the data. Two cases:
     *  - the duplicate "clinical reference P" / "UpToDate P" shelf (trailing standalone `P`);
     *  - the verbatim UpToDate Pathways / UpToDate DDX topic feeds, whose raw HTML/JSON is unreadable
     *    as a shelf and which are deep-link-only screens. Both require the UpToDate stem plus the
     *    specific token, so an unrelated shelf that merely mentions a pathway is never hidden.
     */
    fun isDuplicateClinicalTabLabel(label: String): Boolean {
        val trimmed = label.trim().lowercase()
        val tokens = trimmed.split(Regex("\\s+"))
        val trailingP = tokens.lastOrNull() == "p" &&
            tokens.dropLast(1).joinToString(" ").let {
                it.contains("uptodate") || it.contains("clinical reference")
            }
        val upToDate = trimmed.contains("uptodate")
        return trailingP ||
            (upToDate && (trimmed.contains("pathway") || trimmed.contains("ddx")))
    }

    /**
     * The only sources presented as Clinical shelves: UpToDate, Lexicom, Drug Reference, UWorld
     * Library and AMBOSS Library. This is display-only — an unlisted source keeps every article,
     * search hit and deep link; it simply is not a shelf tab. Indexes, metadata and calculator data
     * remain searchable feeds/modules instead of masquerading as clinical reading.
     */
    fun isClinicalShelf(key: String, label: String): Boolean {
        if (key.equals("utd", true) || key.equals("drugs", true) ||
            key.equals("uworld", true) || key.equals("amboss", true)) return true
        return label.trim().equals("lexicom", true)
    }
}
