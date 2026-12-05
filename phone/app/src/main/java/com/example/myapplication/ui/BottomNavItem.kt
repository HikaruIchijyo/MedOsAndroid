package com.example.myapplication.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector

enum class Screen {
    Home,
    Search,         // global unified search
    Clinical,       // merged UTD + AMBOSS + Drugs
    Calculators,
    Qbank,
    More,
    // Sub-screens (not in bottom nav directly)
    FirstAid,
    Library,
    Storage,        // installed packs: offload / download from desktop (shown as Modules)
    UworldLibrary,  // UWorld reference library reader
    Diseases,       // Clinic Consult disease reference + algorithm images
    Emergency,      // Emergency/ACLS: walkable resuscitation algorithms + live code mode
    Settings,       // appearance, navigation, reading, content & device settings
    Logs,           // in-app log viewer (read-only, secondary)
}

/** The five destinations that own the primary navigation. */
internal val PRIMARY_SCREENS: Set<Screen> = setOf(
    Screen.Home,
    Screen.Search,
    Screen.Qbank,
    Screen.Clinical,
    Screen.More,
)

internal fun isPrimaryDestination(screen: Screen): Boolean = screen in PRIMARY_SCREENS

sealed class BottomNavItem(
    val screen: Screen,
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    /** Semantic key used by [navIcon] so the style setting reaches the nav bar too. */
    val iconKey: MedosIcon,
) {
    object Home        : BottomNavItem(Screen.Home,        "Home",        Icons.Outlined.Home,           Icons.Filled.Home,           MedosIcon.Home)
    object Search      : BottomNavItem(Screen.Search,      "Search",      Icons.Outlined.Search,         Icons.Filled.Search,         MedosIcon.Search)
    object Clinical    : BottomNavItem(Screen.Clinical,    "Clinical",    Icons.Outlined.MenuBook,       Icons.Filled.MenuBook,       MedosIcon.Clinical)
    object Calculators : BottomNavItem(Screen.Calculators, "Calculators", Icons.Outlined.Calculate,      Icons.Filled.Calculate,      MedosIcon.Calculator)
    object Qbank       : BottomNavItem(Screen.Qbank,       "QBank",       Icons.Outlined.School,         Icons.Filled.School,         MedosIcon.Qbank)
    object More        : BottomNavItem(Screen.More,        "More",        Icons.Outlined.MoreHoriz,      Icons.Filled.MoreHoriz,      MedosIcon.More)

    /** Any other screen the user adds to the primary navigation. */
    class Custom(
        screen: Screen,
        title: String,
        icon: ImageVector,
        selectedIcon: ImageVector,
        iconKey: MedosIcon,
    ) : BottomNavItem(screen, title, icon, selectedIcon, iconKey)
}

/** Every screen can be pinned to the navigation bar, with a fitting label and icon. */
internal fun bottomNavItemFor(screen: Screen): BottomNavItem = when (screen) {
    Screen.Home -> BottomNavItem.Home
    Screen.Search -> BottomNavItem.Search
    Screen.Qbank -> BottomNavItem.Qbank
    Screen.Clinical -> BottomNavItem.Clinical
    Screen.Calculators -> BottomNavItem.Calculators
    Screen.More -> BottomNavItem.More
    Screen.FirstAid -> BottomNavItem.Custom(
        screen, "First Aid", Icons.Outlined.MedicalServices, Icons.Filled.MedicalServices, MedosIcon.BookOpen,
    )
    Screen.Library -> BottomNavItem.Custom(
        screen, "Library", Icons.Outlined.CollectionsBookmark, Icons.Filled.CollectionsBookmark, MedosIcon.BookOpen,
    )
    Screen.Storage -> BottomNavItem.Custom(
        screen, "Modules", Icons.Outlined.Folder, Icons.Filled.Folder, MedosIcon.Modules,
    )
    Screen.UworldLibrary -> BottomNavItem.Custom(
        screen, "UWorld", Icons.Outlined.School, Icons.Filled.School, MedosIcon.BookOpen,
    )
    Screen.Diseases -> BottomNavItem.Custom(
        screen, "Diseases", Icons.Outlined.Healing, Icons.Filled.Healing, MedosIcon.Drug,
    )
    Screen.Emergency -> BottomNavItem.Custom(
        screen, "Emergency", Icons.Outlined.Emergency, Icons.Filled.Emergency, MedosIcon.Emergency,
    )
    Screen.Settings -> BottomNavItem.Custom(
        screen, "Settings", Icons.Outlined.Settings, Icons.Filled.Settings, MedosIcon.Settings,
    )
    Screen.Logs -> BottomNavItem.Custom(
        screen, "Logs", Icons.Outlined.BugReport, Icons.Filled.BugReport, MedosIcon.Logs,
    )
}

/** Human name shown in the navigation editor for any screen. */
internal fun screenLabel(screen: Screen, item: BottomNavItem = bottomNavItemFor(screen)): String = item.title
