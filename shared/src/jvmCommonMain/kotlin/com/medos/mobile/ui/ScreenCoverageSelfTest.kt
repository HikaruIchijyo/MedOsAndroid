package com.medos.mobile.ui

import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.packs.ModuleGroupKind

/**
 * Pure, static coverage assertions — no device, network, repository, real data or fixtures. The
 * table must be exhaustive over every destination, every route must be a registered one, every
 * supplier must be a real (non-hidden) module group, and every module-dependent row must carry
 * working install guidance. This is the CI enforcement of the "each screen has a module" contract.
 */
object ScreenCoverageSelfTest {

    private const val INSTALL_PATH = "Settings › Modules"

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val rows = SCREEN_COVERAGE
        fun row(key: String) = rows.firstOrNull { it.key == key }

        // ── Exhaustive over destinations ────────────────────────────────────────────────────────
        check("one row per destination plus three actions",
            rows.size == Feature.entries.size + 3, "got ${rows.size}, expected ${Feature.entries.size + 3}")
        check("unique row keys", rows.map { it.key }.toSet().size == rows.size)
        Feature.entries.forEach { f ->
            val r = row(f.name)
            check("$f.name has a coverage row", r != null)
            check("$f.name route is its registered route", r?.route == f.route, "got ${r?.route}")
            check("$f.name row points back to the feature", r?.feature == f)
        }
        val actions = rows.filter { it.feature == null }
        check("exactly three action rows", actions.size == 3, "got ${actions.map { it.key }}")
        check("action routes are the known Q-Bank actions",
            actions.map { it.route }.toSet() == qbankActionRoutes(), "got ${actions.map { it.route }}")
        check("dispatched action routes are real", qbankActionRoutes().containsAll(setOf("incorrect", "highlights")))

        // ── Every row is well-formed ────────────────────────────────────────────────────────────
        rows.forEach { r ->
            check("${r.key} backed by a module or data-independent",
                r.supplies.isNotEmpty() || r.dataIndependent, "supplies=${r.supplies}")
            // The log sanitizer must leave every registered route byte-for-byte unchanged.
            check("${r.key} has a non-blank route",
                r.route.isNotBlank() && Diagnostics.sanitizeRelPath(r.route) == r.route, r.route)
            check("${r.key} install hint names $INSTALL_PATH", INSTALL_PATH in r.installHint, r.installHint)
            check("${r.key} supplies only real module groups",
                r.supplies.all { it in ModuleGroupKind.entries }, r.supplies.joinToString())
            check("${r.key} never claims a hidden search feed",
                ModuleGroupKind.SEARCH_FEEDS !in r.supplies, r.supplies.joinToString())
        }

        // ── Approved mapping: nothing invented, no fabricated module ────────────────────────────
        fun supplies(key: String) = row(key)?.supplies.orEmpty()
        val qb = setOf(ModuleGroupKind.QUIZ_BANKS)
        listOf("QBank", "Flashcards", "Stats", "incorrect", "export").forEach { key ->
            check("$key supplied by Question Banks", supplies(key) == qb, supplies(key).joinToString())
        }
        check("Library supplied by Libraries", supplies("Library") == setOf(ModuleGroupKind.LIBRARIES))
        check("Clinical supplied by Libraries", supplies("Clinical") == setOf(ModuleGroupKind.LIBRARIES))
        listOf("Ddx", "Pathways").forEach { key ->
            check("$key supplied by Libraries", supplies(key) == setOf(ModuleGroupKind.LIBRARIES))
        }
        listOf("Drugs", "Dose").forEach { key ->
            check("$key supplied by Drugs", supplies(key) == setOf(ModuleGroupKind.DRUGS))
        }
        run {
            val data = com.medos.mobile.data.AppData()
            data.activeSanfordDocumentId = "sanford:42"
            val first = data.consumeSanfordBack()
            val second = data.consumeSanfordBack()
            check("Drugs coverage allows the Sanford tab",
                row("Drugs")?.installHint?.contains("Sanford", ignoreCase = true) == true &&
                    first && !second && data.activeSanfordDocumentId == null,
                "${row("Drugs")?.installHint.orEmpty()} · first=$first second=$second id=${data.activeSanfordDocumentId}")
        }
        check("Glossary supplied by Glossary", supplies("Glossary") == setOf(ModuleGroupKind.GLOSSARY))
        check("Diseases supplied by Reference", supplies("Diseases") == setOf(ModuleGroupKind.REFERENCE))
        listOf("Acls", "Anatomy3D", "Tools").forEach { key ->
            check("$key supplied by Tools", supplies(key) == setOf(ModuleGroupKind.TOOLS))
        }
        check("highlights covers every reader group", supplies("highlights") == READER_GROUPS,
            supplies("highlights").joinToString())

        val independent = rows.filter { it.dataIndependent }.map { it.key }.toSet()
        check("only Home/Search/Calculators are data-independent",
            independent == setOf("Home", "Search", "Calculators"), independent.joinToString())
        check("data-independent rows have no invented supplier",
            rows.filter { it.dataIndependent }.all { it.supplies.isEmpty() })
        check("Q-Bank screens share the exact UI install copy",
            listOf("QBank", "Flashcards", "Stats", "incorrect", "export")
                .all { row(it)?.installHint == QBANK_INSTALL_HINT })
        check("highlights shares the exact UI install copy",
            row("highlights")?.installHint == HIGHLIGHTS_INSTALL_HINT)

        val header = if (failures == 0) "ScreenCoverage OK · $checks checks"
        else "ScreenCoverage FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
