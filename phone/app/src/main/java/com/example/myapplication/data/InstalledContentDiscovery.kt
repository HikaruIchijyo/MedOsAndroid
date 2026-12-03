package com.example.myapplication.data

import java.io.File

/** Lightweight setup presence gate. Source readers still validate their own schemas. */
internal object InstalledContentDiscovery {
    private val referencePaths = listOf(
        "amboss/amboss-2025.db", "amboss/amboss.db", "uptodate/utdasset.sqlite",
        "uptodate/utd_content.db", "uptodate/utdasset_decrypted.sqlite", "uptodate/unidex.en.sqlite",
        "drugs/drug_reference.sqlite", "drug_reference.sqlite", "glossary/glossary.db", "glossary.db",
        "cliniccons/cliniccons_disease_reference.sqlite", "diseases/cliniccons_disease_reference.sqlite",
        "cliniccons_disease_reference.sqlite", "lexi/calc/calc.sqlite", "Lexi/calc/calc.sqlite",
        "calculators/mdcalc-live-catalog.compact.json",
        "WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
    )

    fun hasContent(roots: List<File>): Boolean = roots.any { root ->
        runCatching { hasContentAtRoot(root) }.getOrDefault(false)
    }

    private fun hasContentAtRoot(root: File): Boolean {
        if (referencePaths.any { nonemptyFile(File(root, it)) }) return true
        if (databaseIn(File(root, "uworld-library"))) return true
        // Loose legacy files directly under qbank/ (e.g. qbank/uworld.db) plus manifest-aware packs.
        if (databaseIn(File(root, "qbank"))) return true
        if (MingMingPacks.discoverQbankPacks(listOf(root)).isNotEmpty()) return true
        if (databaseIn(File(root, "uworld"))) return true
        if (File(root, "uworld").listFiles()?.any { it.isDirectory && databaseIn(it) } == true) return true
        for (relative in listOf("library/books", "books", "library")) {
            val directory = File(root, relative)
            if (directory.isDirectory && directory.walkTopDown().maxDepth(4).take(4_096)
                    .any { it.extension.equals("pdf", ignoreCase = true) && nonemptyFile(it) }) return true
        }
        return false
    }

    private fun databaseIn(directory: File): Boolean = directory.isDirectory &&
        directory.listFiles()?.any { it.extension.equals("db", ignoreCase = true) && nonemptyFile(it) } == true

    private fun nonemptyFile(file: File): Boolean = file.isFile && file.length() > 0L
}
