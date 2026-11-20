package com.medos.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.medos.mobile.data.AppFlags
import com.medos.mobile.data.AppSettings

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
    Clinical("clinical", "Clinical", Icons.Rounded.HealthAndSafety, Icons.Outlined.HealthAndSafety, "Topics and guidelines"),
    Dose("dose", "Dose calc", Icons.Rounded.Vaccines, Icons.Outlined.Vaccines, "Weight and renal based dosing"),
    Calculators("calculators", "Calculators", Icons.Rounded.Calculate, Icons.Outlined.Calculate, "Scores and dosing calculators", barLabel = "Calc"),
    Acls("acls", "ACLS", Icons.Rounded.Emergency, Icons.Outlined.Emergency, "Resuscitation algorithms and live code mode"),
    Drugs("drugs", "Drugs", Icons.Rounded.Medication, Icons.Outlined.Medication, "Monographs, dosing and interactions"),
    Glossary("glossary", "Glossary", Icons.Rounded.Spellcheck, Icons.Outlined.Spellcheck, "Abbreviations and definitions"),
    Diseases("diseases", "Diseases", Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart, "Clinical conditions and guidelines"),
    Anatomy3D("anatomy3d", "Anatomy 3D", Icons.Rounded.ViewInAr, Icons.Outlined.ViewInAr, "Every 3D model installed on this device");

    val shortLabel: String get() = barLabel ?: label
    companion object {
        /** Every destination the user can reach today (see [AppFlags]). */
        val visible: List<Feature> get() = entries.filter { it != Dose || AppFlags.doseCalculatorVisible }

        fun fromRoute(r: String) = visible.firstOrNull { it.route == r }
    }
}

fun AppSettings.pinnedFeatures(): List<Feature> = pinnedRoutes.mapNotNull(Feature::fromRoute)
