package com.medos.mobile.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

/** One consistent icon + colour per data family, shared by the Modules and Import sheets. */
@Composable
fun familyVisual(family: ModuleFamily?): Pair<ImageVector, Tone> {
    val x = Med.extras
    return when (family) {
        ModuleFamily.AMBOSS -> Icons.Rounded.School to x.blue
        ModuleFamily.UWORLD -> Icons.Rounded.AutoStories to x.violet
        ModuleFamily.UPTODATE -> Icons.Rounded.Update to x.teal
        ModuleFamily.DRUGS -> Icons.Rounded.Medication to x.green
        ModuleFamily.LIBRARY -> Icons.Rounded.MenuBook to x.amber
        ModuleFamily.QBANK -> Icons.Rounded.Quiz to x.rose
        ModuleFamily.OTHER -> Icons.Rounded.Storage to x.blue
        null -> Icons.Rounded.Inventory2 to x.blue
    }
}

/** Icon chip for a family module. */
@Composable
fun FamilyIcon(family: ModuleFamily?, size: Dp = 42.dp, description: String? = null) {
    val (icon, tone) = familyVisual(family)
    IconChip(icon, tone, size, description ?: family?.title)
}
