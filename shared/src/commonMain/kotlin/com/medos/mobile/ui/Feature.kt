package com.medos.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.medos.mobile.data.AppFlags
import com.medos.mobile.data.AppSettings
import com.medos.mobile.data.GenericDbRef
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.data.packs.ModuleIndex

/**
 * Every top-level destination. Any of them can be pinned to the bottom bar; the rest live in More.
 * [icon] is the filled icon (selected / used in lists), [idleIcon] the outlined one used by unselected bar items.
 */
enum class Feature(
    val route: String, val label: String, val icon: ImageVector, val idleIcon: ImageVector, val blurb: String, val barLabel: String? = null,
    /** False hides the tile from nav/More/pinned lists. Routes, deep links, search and data stay intact. */
    val showTile: Boolean = true,
) {
    Home("home", "Home", Icons.Rounded.Home, Icons.Outlined.Home, "Your overview"),
    Search("search", "Search", Icons.Rounded.Search, Icons.Outlined.Search, "Find anything"),
    Library("library", "Library", Icons.Rounded.AutoStories, Icons.Outlined.AutoStories, "Reference content from your packs"),
    QBank("qbank", "Q-Bank", Icons.Rounded.Quiz, Icons.Outlined.Quiz, "Questions by bank and subject, with explanations"),
    Flashcards("flashcards", "Flashcards", Icons.Rounded.Layers, Icons.Outlined.Layers, "Spaced-repetition review of your wrong answers"),
    Stats("stats", "Study stats", Icons.Rounded.BarChart, Icons.Outlined.BarChart, "Accuracy, streaks and progress by bank"),
    Clinical("clinical", "Clinical", Icons.Rounded.HealthAndSafety, Icons.Outlined.HealthAndSafety, "Topics and guidelines"),
    Ddx("ddx", "DDx", Icons.Rounded.Science, Icons.Outlined.Science, "Differentials from your installed packs", showTile = false),
    Pathways("pathways", "Pathways", Icons.Rounded.AccountTree, Icons.Outlined.AccountTree, "Pathways from your installed packs", showTile = false),
    Dose("dose", "Dose calc", Icons.Rounded.Vaccines, Icons.Outlined.Vaccines, "Weight and renal based dosing"),
    Calculators("calculators", "Calculators", Icons.Rounded.Calculate, Icons.Outlined.Calculate, "Scores and dosing calculators", barLabel = "Calc"),
    Acls("acls", "ACLS", Icons.Rounded.Emergency, Icons.Outlined.Emergency, "Resuscitation algorithms and live code mode"),
    Drugs("drugs", "Drugs", Icons.Rounded.Medication, Icons.Outlined.Medication, "Monographs, dosing and interactions"),
    Glossary("glossary", "Glossary", Icons.Rounded.Spellcheck, Icons.Outlined.Spellcheck, "Abbreviations and definitions", showTile = false),
    Diseases("diseases", "Diseases", Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart, "Clinical conditions and guidelines", showTile = false),
    Anatomy3D("anatomy3d", "Anatomy 3D", Icons.Rounded.ViewInAr, Icons.Outlined.ViewInAr, "Every 3D model installed on this device", showTile = false),
    Tools("tools", "Tools", Icons.Rounded.Build, Icons.Outlined.Build, "Assets and models from installed tool packs");

    val shortLabel: String get() = barLabel ?: label
    companion object {
        /** Every destination the user can reach today (see [AppFlags]). */
        val visible: List<Feature> get() = entries.filter { it != Dose || AppFlags.doseCalculatorVisible }

        fun fromRoute(r: String) = visible.firstOrNull { it.route == r }
    }
}

fun AppSettings.pinnedFeatures(): List<Feature> = pinnedRoutes.mapNotNull(Feature::fromRoute)

/**
 * Pure, in-memory evidence for the two new readers. A screen is offered only when at least one
 * installed database actually carries its tables; nothing here opens a file or writes state during
 * composition. The `diagnoses`-only DDx case also needs a DDx token in the pack's own metadata so an
 * unrelated table with that generic name cannot open the screen.
 */
fun hasDdxEvidence(dbs: List<GenericDbRef>): Boolean = dbs.any { db ->
    val names = db.tables.map { it.name.lowercase() }
    val ddxTables = names.any { it == "ddx" || it.startsWith("ddx_") }
    val genericDiagnoses = "diagnoses" in names &&
        (db.relPath + " " + db.packId + " " + db.packTitle).contains("ddx", ignoreCase = true)
    ddxTables || genericDiagnoses
}

fun hasPathwayEvidence(dbs: List<GenericDbRef>): Boolean = dbs.any { db ->
    db.tables.any { it.name.equals("pathways", true) || it.name.equals("pathway_graph", true) }
}

fun hasSanfordEvidence(dbs: List<GenericDbRef>): Boolean = dbs.any { db ->
    db.tables.any { it.name.equals("sanford_topics", true) }
}

/**
 * The installed-pack snapshot, cached off the UI thread by [ImportController] and provided once by
 * `MedApp`. Composition must never call `store.installed()`: that walks the packs folder and parses
 * manifests, and doing it inside a composable blocked the first frame (and re-ran on every scroll).
 * The empty default keeps previews and unprovided hosts working.
 */
val LocalInstalledPacks = staticCompositionLocalOf<List<InstalledPack>> { emptyList() }

/**
 * One module index per app, built once from the two in-memory snapshots and shared by the shell,
 * sheets and screens. Several places used to call classify() independently, so opening a sheet
 * reopened every manifest and re-grouped the whole library on the UI thread.
 */
val LocalModuleIndex = staticCompositionLocalOf<ModuleIndex> { ModuleIndex(emptyList(), emptyList()) }

/**
 * Destinations that have something to show on this device. A screen whose database or pack is not
 * installed is hidden rather than offered as an empty shell. While the first content scan is still
 * running we keep the full list for one frame, so the bar does not flash empty and then refill.
 *
 * Tiles flagged [Feature.showTile] = false (Glossary, Diseases, DDx, Pathways, Anatomy 3D) are never
 * offered, but their enum entries, routes, deep links, search hits and data are untouched. 3-D models
 * are reachable from the single Tools tile instead.
 */
@Composable
fun availableFeatures(): List<Feature> {
    val installedPacks = LocalInstalledPacks.current
    val rd = LocalRepoData.current
    // A stale cache paints identities instantly while a live refresh runs. Keep the full tile set
    // for that window too, so newly installed packs do not make the bar blink during the refresh.
    val loaded = rd.loaded && !rd.stale
    val genericDbs = rd.genericDbIndex
    // The shell already grouped the same snapshots; reusing that index keeps sheet opens off the
    // classifier's path. Previews without a provider get the empty default.
    val hasTools = LocalModuleIndex.current.groups.any { it.kind == ModuleGroupKind.TOOLS }
    if (!loaded) return Feature.visible.filter { it.showTile }
    val installed = installedPacks.map { it.id.lowercase() }.toSet()
    val hasDocuments = rd.documents.isNotEmpty()
    val hasClinical = rd.clinicalArticles.isNotEmpty()
    val hasDrugs = rd.drugs.isNotEmpty()
    val hasBanks = rd.quizBanks.isNotEmpty()
    val hasGlossary = rd.glossaryCount > 0
    val hasDdx = hasDdxEvidence(genericDbs)
    val hasPathways = hasPathwayEvidence(genericDbs)
    return Feature.visible.filter { f ->
        f.showTile && when (f) {
            // A bare-bone install still has a calculator: it needs no data pack.
            Feature.Home, Feature.Search, Feature.Calculators, Feature.Dose -> true
            Feature.Library -> hasDocuments
            Feature.QBank, Feature.Flashcards, Feature.Stats -> hasBanks
            Feature.Clinical, Feature.Diseases -> hasClinical
            Feature.Ddx -> hasDdx
            Feature.Pathways -> hasPathways
            Feature.Drugs -> hasDrugs
            Feature.Glossary -> hasGlossary
            Feature.Acls -> installed.any { it == "acls" || it.contains("acls") }
            Feature.Anatomy3D -> installed.any { it.contains("anatomy") }
            // A generic tool/model DB also qualifies; classify() is pure and reads only the two
            // in-memory snapshots, so gating never writes state during composition.
            Feature.Tools -> hasTools
        }
    }
}
