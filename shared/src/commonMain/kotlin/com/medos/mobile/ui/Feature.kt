package com.medos.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.medos.mobile.data.AppFlags
import com.medos.mobile.data.AppSettings
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.data.packs.classify

/**
 * Every top-level destination. Any of them can be pinned to the bottom bar; the rest live in More.
 * [icon] is the filled icon (selected / used in lists), [idleIcon] the outlined one used by unselected bar items.
 */
enum class Feature(
    val route: String, val label: String, val icon: ImageVector, val idleIcon: ImageVector, val blurb: String, val barLabel: String? = null,
) {
    Home("home", "Home", Icons.Rounded.Home, Icons.Outlined.Home, "Your overview"),
    Search("search", "Search", Icons.Rounded.Search, Icons.Outlined.Search, "Find anything"),
    Library("library", "Library", Icons.Rounded.AutoStories, Icons.Outlined.AutoStories, "Reference content from your packs"),
    QBank("qbank", "Q-Bank", Icons.Rounded.Quiz, Icons.Outlined.Quiz, "Questions by bank and subject, with explanations"),
    Flashcards("flashcards", "Flashcards", Icons.Rounded.Layers, Icons.Outlined.Layers, "Spaced-repetition review of your wrong answers"),
    Stats("stats", "Study stats", Icons.Rounded.BarChart, Icons.Outlined.BarChart, "Accuracy, streaks and progress by bank"),
    Clinical("clinical", "Clinical", Icons.Rounded.HealthAndSafety, Icons.Outlined.HealthAndSafety, "Topics and guidelines"),
    Dose("dose", "Dose calc", Icons.Rounded.Vaccines, Icons.Outlined.Vaccines, "Weight and renal based dosing"),
    Calculators("calculators", "Calculators", Icons.Rounded.Calculate, Icons.Outlined.Calculate, "Scores and dosing calculators", barLabel = "Calc"),
    Acls("acls", "ACLS", Icons.Rounded.Emergency, Icons.Outlined.Emergency, "Resuscitation algorithms and live code mode"),
    Drugs("drugs", "Drugs", Icons.Rounded.Medication, Icons.Outlined.Medication, "Monographs, dosing and interactions"),
    Glossary("glossary", "Glossary", Icons.Rounded.Spellcheck, Icons.Outlined.Spellcheck, "Abbreviations and definitions"),
    Diseases("diseases", "Diseases", Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart, "Clinical conditions and guidelines"),
    Anatomy3D("anatomy3d", "Anatomy 3D", Icons.Rounded.ViewInAr, Icons.Outlined.ViewInAr, "Every 3D model installed on this device"),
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
 * Destinations that have something to show on this device. A screen whose database or pack is not
 * installed is hidden rather than offered as an empty shell. While the first content scan is still
 * running we keep the full list for one frame, so the bar does not flash empty and then refill.
 */
@Composable
fun availableFeatures(): List<Feature> {
    val installedPacks = LocalPacks.current?.store?.installed().orEmpty()
    val installed = installedPacks.map { it.id.lowercase() }.toSet()
    val rd = LocalRepoData.current
    val loaded = rd.loaded
    if (!loaded) return Feature.visible
    val hasDocuments = rd.documents.isNotEmpty()
    val hasClinical = rd.clinicalArticles.isNotEmpty()
    val hasDrugs = rd.drugs.isNotEmpty()
    val hasBanks = rd.quizBanks.isNotEmpty()
    val hasGlossary = rd.glossaryCount > 0
    return Feature.visible.filter { f ->
        when (f) {
            // A bare-bone install still has a calculator: it needs no data pack.
            Feature.Home, Feature.Search, Feature.Calculators, Feature.Dose -> true
            Feature.Library -> hasDocuments
            Feature.QBank, Feature.Flashcards, Feature.Stats -> hasBanks
            Feature.Clinical, Feature.Diseases -> hasClinical
            Feature.Drugs -> hasDrugs
            Feature.Glossary -> hasGlossary
            Feature.Acls -> installed.any { it == "acls" || it.contains("acls") }
            Feature.Anatomy3D -> installed.any { it.contains("anatomy") }
            // A generic tool/model DB also qualifies; classify() is pure and reads only the two
            // in-memory snapshots, so gating never writes state during composition.
            Feature.Tools -> classify(installedPacks, rd.genericDbIndex).groups
                .any { it.kind == ModuleGroupKind.TOOLS }
        }
    }
}
