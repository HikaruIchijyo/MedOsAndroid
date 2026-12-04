package com.example.myapplication.ui

import androidx.compose.ui.graphics.vector.ImageVector
import com.example.myapplication.data.IconStyle
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.School
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Stethoscope

/** Primary-navigation icon resolver. Lucide is a real vector set, not renamed Material. */
internal fun navIcon(item: BottomNavItem, style: IconStyle, selected: Boolean): ImageVector =
    when (style) {
        IconStyle.Material -> if (selected) item.selectedIcon else item.icon
        // Lucide has a single weight: selection is shown by colour and the tile.
        IconStyle.Lucide -> when (item) {
            BottomNavItem.Home -> Lucide.House
            BottomNavItem.Search -> Lucide.Search
            BottomNavItem.Qbank -> Lucide.School
            BottomNavItem.Clinical -> Lucide.Stethoscope
            BottomNavItem.More -> Lucide.Ellipsis
            else -> Lucide.Ellipsis // unreachable: only the five primary items are passed
        }
    }
