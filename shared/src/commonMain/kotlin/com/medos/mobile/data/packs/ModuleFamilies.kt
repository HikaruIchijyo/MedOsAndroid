package com.medos.mobile.data.packs

/**
 * One installed module per data family. A raw PC-data archive ships dozens of loose SQLite files;
 * installing each as its own pack clutters the Modules screen with "NBME 1", "NBME 2", … entries.
 * Grouping them by family gives the user the modules they think in: AMBOSS, UWorld, UpToDate,
 * Drugs, Library & Indexes, Question Banks and everything else.
 *
 * The classifier looks at the archive-relative path (vendor names live in the directory names as
 * well as the file names), so it works for both the phone archive (`data/...`) and the desktop
 * archive (`MedOS/data/...`). It is shared by the on-device converter, which names the packs, and
 * by the UI, which picks an icon for each module.
 */
enum class ModuleFamily(val id: String, val title: String) {
    AMBOSS("medos-amboss", "AMBOSS"),
    UWORLD("medos-uworld", "UWorld"),
    UPTODATE("medos-uptodate", "UpToDate"),
    DRUGS("medos-drugs", "Drugs & Pharmacology"),
    LIBRARY("medos-library", "Library & Indexes"),
    QBANK("medos-qbanks", "Question Banks"),
    OTHER("medos-data", "Medical Databases");

    companion object {

        /** Entry types the mobile app has no reader for; never convert or install these. */
        fun unsupported(path: String): Boolean {
            val n = path.lowercase()
            return n.endsWith(".anki") || n.endsWith(".anki2") || n.endsWith(".apkg") ||
                n.endsWith(".anki3") || "/anki" in n || n.startsWith("anki") ||
                n.endsWith("thumbs.db")
        }

        /**
         * Family for one archive entry, from its path. Order matters: a vendor name wins over a
         * generic word (e.g. `uworldstep1library` is UWorld, not a library index).
         */
        fun ofPath(path: String): ModuleFamily {
            val n = path.lowercase()
            return when {
                "amboss" in n -> AMBOSS
                "uworld" in n ||
                    "step1library" in n || "step 1 library" in n -> UWORLD
                "uptodate" in n || "utdasset" in n || "utdtoc" in n || "utdqf" in n ||
                    "utdddx" in n || "utdpathways" in n || "utd_graphic" in n ||
                    "unidex" in n || "/pathways" in n -> UPTODATE
                "nbme" in n || "mehlman" in n || "boardvitals" in n || "mksap" in n ||
                    "qbank" in n || "assesment" in n || "assessment" in n -> QBANK
                "drug" in n || "rxnorm" in n || "openfda" in n || "sanford" in n ||
                    "martindale" in n || "trissel" in n -> DRUGS
                "index" in n || "search" in n || "glossary" in n || "concept" in n ||
                    "reference" in n || "book_chapter" in n || "firstaid" in n ||
                    "library" in n || "cliniccons" in n || "content_concepts" in n -> LIBRARY
                else -> OTHER
            }
        }

        /** Map an installed pack back to a family: our own family id first, then its own name. */
        fun ofPack(id: String, title: String, source: String): ModuleFamily? {
            entries.firstOrNull { it.id == id }?.let { return it }
            val text = "$title $source"
            if (text.isBlank()) return null
            return ofPath(text)
        }
    }
}
