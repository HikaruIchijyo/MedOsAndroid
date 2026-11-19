package com.medos.mobile.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.OpenTab
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

/**
 * What the header's tab button needs: how many tabs are open and how to show the switcher.
 *
 * It is a CompositionLocal because every header has the button, but threading a sheet callback
 * through every screen (and the desktop shell) would be noise. [count] is read inside composition,
 * so the badge recomposes as tabs open and close.
 */
class TabHost(val count: () -> Int, val openSheet: () -> Unit)

val LocalTabHost = staticCompositionLocalOf<TabHost?> { null }

/** The tab switcher in a header: a tab icon with the real number of open tabs. */
@Composable
fun TabBadge(modifier: Modifier = Modifier) {
    val host = LocalTabHost.current ?: return
    val count = host.count()
    FilledTonalIconButton(host.openSheet, modifier, shape = RoundedCornerShape(13.dp)) {
        BadgedBox(
            badge = {
                if (count > 0) Badge { Text(if (count > 99) "99+" else "$count") }
            },
        ) { Icon(Icons.Rounded.Tab, "Open tabs") }
    }
}

/** The icon a tab shows, by the kind of content it holds. */
fun tabIcon(kind: String): ImageVector = when (kind) {
    OpenTab.KIND_READER -> Icons.Rounded.MenuBook
    OpenTab.KIND_DRUG -> Icons.Rounded.Medication
    OpenTab.KIND_CALCULATOR -> Icons.Rounded.Calculate
    OpenTab.KIND_QUESTION -> Icons.Rounded.Quiz
    OpenTab.KIND_BOOK -> Icons.Rounded.MenuBook
    else -> Icons.Rounded.Description
}

/** The accent a tab uses, matching the section its content belongs to. */
@Composable
fun tabTone(kind: String): Tone = Med.extras.let { x ->
    when (kind) {
        OpenTab.KIND_DRUG -> x.violet
        OpenTab.KIND_CALCULATOR -> x.teal
        OpenTab.KIND_QUESTION -> x.amber
        OpenTab.KIND_BOOK -> x.rose
        else -> x.green
    }
}

/** Small leading glyph used in tab cards and the desktop strip. */
@Composable
fun TabGlyph(tab: OpenTab, modifier: Modifier = Modifier) {
    Icon(tabIcon(tab.kind), null, modifier.size(16.dp), tint = tabTone(tab.kind).fg)
}
