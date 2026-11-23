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
                    "books" in n || "faiss" in n || "bm25" in n ||
                    "library" in n || "cliniccons" in n || "content_concepts" in n -> LIBRARY
                else -> OTHER
            }
        }

        /**
         * PC-style whole-folder grouping. The desktop ships each pack as a folder and readers look
         * up sibling files inside that same pack, so the folder a file lives in decides its module —
         * not a vendor word that happens to appear in the file name. Classifying per file name splits
         * a bank's database from its media when the media has no vendor word in its name, e.g.
         * `data/qbank/step2/uworldSTEP2-2026-march.db` (UWorld) from
         * `data/qbank/step2/media/L39394.jpg` (Question Banks). The shared folder wins; a loose file
         * directly under `data/` still falls back to its name.
         */
        fun groupFor(entryName: String): ModuleFamily {
            val path = entryName.replace('\\', '/')
            val cut = path.lastIndexOf('/')
            if (cut > 0) {
                val folder = ofPath(path.substring(0, cut))
                if (folder != OTHER) return folder
            }
            return ofPath(path)
        }

        /** Map an installed pack back to a family: our own family id first, then its own name. */
        fun ofPack(id: String, title: String, source: String): ModuleFamily? {
            entries.firstOrNull { it.id == id }?.let { return it }
            val text = "$id $title $source"
            if (text.isBlank()) return null
            // Independent qbank zips (qbank-*) are always grouped under Q-Banks module.
            if (id.startsWith("qbank-") || id.contains("-qbank")) return QBANK
            return ofPath(text)
        }

        /**
         * Split an archive-relative database path such as `data/SampleVendor_Ethics/Ethics.db` into the
         * source's own family and subject tokens. Both are preserved verbatim (only separators are
         * normalized and words title-cased for display) — nothing is invented. The folder directly
         * above the file must carry at least two tokens (a family and a subject); generic storage
         * folders are skipped so `data/qbank/step1/uworld.db` never becomes family "Step1".
         */
        fun subjectTokens(path: String): Pair<String, String>? {
            val parts = path.replace('\\', '/').split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val folder = parts[parts.size - 2].trim()
            if (folder.length < 3 || folder.startsWith(".")) return null
            if (folder.equals("data", true) || folder.equals("files", true) ||
                folder.equals("media", true) || folder.equals("qbank", true) ||
                folder.equals("databases", true) || folder.equals("sqlite", true)) return null
            val tokens = folder.replace('_', ' ').replace('-', ' ').split(Regex("\\s+"))
                .filter { it.isNotBlank() }
            if (tokens.size < 2) return null
            fun pretty(s: String) = s.replaceFirstChar { it.uppercaseChar() }
            return pretty(tokens.first()) to pretty(tokens.drop(1).joinToString(" "))
        }

        /**
         * Display family label for an installed pack. A known family wins (so AMBOSS/UWorld/NBME
         * naming is unchanged), then path-derived metadata, then the legacy enum fallback with
         * OTHER ("Medical Databases") only as a last resort.
         */
        fun familyLabel(id: String, title: String, source: String, familyMeta: String = ""): String {
            entries.firstOrNull { it.id == id }?.let { return it.title }
            if (familyMeta.isNotBlank()) return familyMeta
            if (id.startsWith("qbank-") || id.contains("-qbank")) return QBANK.title
            return ofPack(id, title, source)?.title ?: OTHER.title
        }
    }
}
