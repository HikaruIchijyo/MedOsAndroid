package com.medos.mobile.ui.components

import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.*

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
        ModuleFamily.AMBOSS -> Lucide.GraduationCap to x.blue
        ModuleFamily.UWORLD -> Lucide.BookOpen to x.violet
        ModuleFamily.UPTODATE -> Lucide.RefreshCcw to x.teal
        ModuleFamily.DRUGS -> Lucide.Pill to x.green
        ModuleFamily.LIBRARY -> Lucide.BookOpen to x.amber
        ModuleFamily.QBANK -> Lucide.CircleHelp to x.rose
        ModuleFamily.OTHER -> Lucide.Database to x.blue
        null -> Lucide.Package to x.blue
    }
}

/** Icon chip for a family module. */
@Composable
fun FamilyIcon(family: ModuleFamily?, size: Dp = 42.dp, description: String? = null) {
    val (icon, tone) = familyVisual(family)
    IconChip(icon, tone, size, description ?: family?.title)
}
