package com.medos.mobile.data.packs

/**
 * Pure, display-only label rules for installed packs. Nothing here edits a stored title, id, route
 * or media link — these functions only decide what text a shelf is labelled with on screen, so the
 * source pack stays authoritative and verbatim in the repository and in search.
 */
object PackLabels {
    /**
     * R13: the user's own spelling is `Lexicom`. Vendor manifests use several casings and a `/P`
     * suffix (`Lexicomp/P`, `Lexicom/p`, `Lexicom/P`, …). Collapse every such variant to exactly
     * `Lexicom` for display. Any other label is returned byte-for-byte unchanged.
     */
    fun displayLabel(raw: String): String =
        if (Regex("^lexicom(p)?/p$", RegexOption.IGNORE_CASE).matches(raw.trim())) "Lexicom" else raw

    /**
     * R12: the duplicate "clinical reference P" / "UpToDate P" shelf repeats content already shown
     * under UpToDate. Hide only that derived shelf from the visible clinical tabs; its articles,
     * search hits and deep links remain in the data. The trailing standalone `P` token is what
     * distinguishes the duplicate from the real vendor shelf.
     */
    fun isDuplicateClinicalTabLabel(label: String): Boolean {
        val tokens = label.trim().lowercase().split(Regex("\\s+"))
        if (tokens.lastOrNull() != "p") return false
        val stem = tokens.dropLast(1).joinToString(" ")
        return stem.contains("uptodate") || stem.contains("clinical reference")
    }
}
