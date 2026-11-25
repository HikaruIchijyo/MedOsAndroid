package com.medos.mobile.ui

import com.medos.mobile.data.packs.ModuleGroupKind

/**
 * Static coverage contract between a destination and the installed module groups that can supply
 * its content. This is pure metadata: no repository call, no disk I/O, no state write and no
 * fabricated module or route. `ScreenCoverageSelfTest` checks it exhaustively over the app's
 * destinations, so a new screen cannot ship without a backing module (or an explicit
 * data-independent marker) and honest install guidance.
 *
 * The four Q-Bank-derived screens and this table share [QBANK_INSTALL_HINT] so the UI and the
 * contract cannot drift apart.
 */

/** Copy used by the Q-Bank-derived empty states and by their coverage rows. */
const val QBANK_INSTALL_HINT =
    "Import a Q-Bank pack in Settings › Modules to answer questions and build your review history."

/** Copy for the highlights empty state, matching its cross-cutting coverage row. */
const val HIGHLIGHTS_INSTALL_HINT =
    "Open a topic, question or glossary entry and highlight a passage; import its pack in Settings › Modules first."

/** Copy for screens that need no installed data but still offer pack management. */
const val DATA_INDEPENDENT_HINT =
    "No pack needed here; open Settings › Modules to manage what is installed."

/** Groups whose own content the user can highlight (reader text, questions, drugs, glossary, disease). */
val READER_GROUPS: Set<ModuleGroupKind> = setOf(
    ModuleGroupKind.QUIZ_BANKS,
    ModuleGroupKind.LIBRARIES,
    ModuleGroupKind.DRUGS,
    ModuleGroupKind.GLOSSARY,
    ModuleGroupKind.REFERENCE,
)

/**
 * One row per top-level [Feature] plus the three Q-Bank actions. [feature] is null only for those
 * actions, which are not destinations in their own right. [supplies] names real module groups; an
 * empty set is allowed only when [dataIndependent] is true. Hidden search feeds are never a supplier.
 */
data class ScreenCoverage(
    val key: String,
    val route: String,
    val feature: Feature?,
    val supplies: Set<ModuleGroupKind>,
    val dataIndependent: Boolean,
    val installHint: String,
)

/** Q-Bank actions: `incorrect` and `highlights` are dispatched routes, `export` is an in-screen action. */
private val QBANK_ACTION_ROUTES = setOf("incorrect", "export", "highlights")

/**
 * The coverage table. Feature rows use [Feature.route] directly so a rename cannot leave a stale
 * route behind. Actions are keyed by their own identifier.
 */
val SCREEN_COVERAGE: List<ScreenCoverage> = listOf(
    // Data-independent: aggregate every installed group or need no data at all.
    ScreenCoverage("Home", Feature.Home.route, Feature.Home, emptySet(), true, DATA_INDEPENDENT_HINT),
    ScreenCoverage("Search", Feature.Search.route, Feature.Search, emptySet(), true, DATA_INDEPENDENT_HINT),
    ScreenCoverage("Calculators", Feature.Calculators.route, Feature.Calculators, emptySet(), true, DATA_INDEPENDENT_HINT),

    // Reader and reference destinations.
    ScreenCoverage("Library", Feature.Library.route, Feature.Library, setOf(ModuleGroupKind.LIBRARIES), false,
        "Import a library or reader pack in Settings › Modules to see topics here."),
    ScreenCoverage("Clinical", Feature.Clinical.route, Feature.Clinical, setOf(ModuleGroupKind.LIBRARIES), false,
        "Import a clinical topics pack in Settings › Modules to see topics here."),
    ScreenCoverage("Ddx", Feature.Ddx.route, Feature.Ddx, setOf(ModuleGroupKind.LIBRARIES), false,
        "Import a DDx library pack in Settings › Modules to see differentials here."),
    ScreenCoverage("Pathways", Feature.Pathways.route, Feature.Pathways, setOf(ModuleGroupKind.LIBRARIES), false,
        "Import a pathways library pack in Settings › Modules to see pathways here."),
    ScreenCoverage("Diseases", Feature.Diseases.route, Feature.Diseases, setOf(ModuleGroupKind.REFERENCE), false,
        "Import a clinical reference pack in Settings › Modules to see conditions here."),
    ScreenCoverage("Glossary", Feature.Glossary.route, Feature.Glossary, setOf(ModuleGroupKind.GLOSSARY), false,
        "Import a glossary pack in Settings › Modules to see definitions here."),

    // Drug destinations.
    ScreenCoverage("Drugs", Feature.Drugs.route, Feature.Drugs, setOf(ModuleGroupKind.DRUGS), false,
        "Import a drug reference pack in Settings › Modules to see monographs here; Sanford topics are searched from Search."),
    ScreenCoverage("Dose", Feature.Dose.route, Feature.Dose, setOf(ModuleGroupKind.DRUGS), false,
        "Import a drug reference pack in Settings › Modules for dosing data."),

    // Tool destinations.
    ScreenCoverage("Acls", Feature.Acls.route, Feature.Acls, setOf(ModuleGroupKind.TOOLS), false,
        "Import the ACLS pack in Settings › Modules to see algorithms here."),
    ScreenCoverage("Anatomy3D", Feature.Anatomy3D.route, Feature.Anatomy3D, setOf(ModuleGroupKind.TOOLS), false,
        "Import an anatomy pack in Settings › Modules to see 3D models here."),
    ScreenCoverage("Tools", Feature.Tools.route, Feature.Tools, setOf(ModuleGroupKind.TOOLS), false,
        "Import a tool or model pack in Settings › Modules to list its assets here."),

    // Q-Bank-derived destinations and actions.
    ScreenCoverage("QBank", Feature.QBank.route, Feature.QBank, setOf(ModuleGroupKind.QUIZ_BANKS), false, QBANK_INSTALL_HINT),
    ScreenCoverage("Flashcards", Feature.Flashcards.route, Feature.Flashcards, setOf(ModuleGroupKind.QUIZ_BANKS), false, QBANK_INSTALL_HINT),
    ScreenCoverage("Stats", Feature.Stats.route, Feature.Stats, setOf(ModuleGroupKind.QUIZ_BANKS), false, QBANK_INSTALL_HINT),
    ScreenCoverage("incorrect", "incorrect", null, setOf(ModuleGroupKind.QUIZ_BANKS), false, QBANK_INSTALL_HINT),
    ScreenCoverage("export", "export", null, setOf(ModuleGroupKind.QUIZ_BANKS), false, QBANK_INSTALL_HINT),

    // Cross-cutting: highlights come from any reader content the user has opened.
    ScreenCoverage("highlights", "highlights", null, READER_GROUPS, false, HIGHLIGHTS_INSTALL_HINT),
)

/** The three Q-Bank action routes, exposed so the self-test can prove the table is complete. */
fun qbankActionRoutes(): Set<String> = QBANK_ACTION_ROUTES
