package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.screens.tone
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.flow.first

/** Counts shown by the More sheet's Data card; read only by that keyed item. */
data class MoreCounts(val mainModules: Int, val searchFeeds: Int, val logCount: Int)

/**
 * Stable inputs for [MoreSheet]. The host memoises the count provider and the callbacks so a
 * recomposition never rebuilds a keyed tile just because a lambda or a count was read again.
 */
class MoreSheetInfo(
    val unpinned: List<Feature>,
    val counts: () -> MoreCounts,
    val canPin: Boolean,
    val onTogglePin: (String) -> Unit,
    val onNavigate: (String) -> Unit,
    val onClose: () -> Unit,
    /** Duration-only: (event, elapsed ms); the host decides where the line is logged. */
    val onTiming: (String, Long) -> Unit,
)

/** Everything not pinned to the bottom bar lives here. Items open full screens WITHOUT the nav bar. */
@Composable
fun MoreSheet(info: MoreSheetInfo) {
    val x = Med.extras
    // Chunk once, not on every composition: the first scroll should not re-lay out the tile grid.
    val toolRows = remember(info.unpinned) { info.unpinned.chunked(2) }
    val listState = rememberLazyListState()
    val opened = remember { Diagnostics.mark() }
    LaunchedEffect(Unit) {
        info.onTiming("more_sheet_first_open", Diagnostics.elapsedMs(opened))
        // One flow and one emission: a scroll must not restart this effect on every frame.
        snapshotFlow { listState.firstVisibleItemScrollOffset }.first { it > 0 }
        info.onTiming("more_sheet_first_scroll", Diagnostics.elapsedMs(opened))
    }
    SheetList(state = listState) {
        item(key = "header") { SheetHeader("More") { IconButton(info.onClose) { Icon(Icons.Rounded.Close, "Close") } } }
        if (toolRows.isNotEmpty()) {
            item(key = "tools-title") { SectionLabel("Tools and browse") }
            // Route-keyed, not index-keyed: pinning a tile removes it from the list, and an index
            // key made the next row adopt the removed tile's slot (and stale pin state) on scroll.
            itemsIndexed(toolRows, key = { _, pair -> "tools:" + pair.joinToString("+") { it.route } }) { _, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { f ->
                        FeatureTile(f, Modifier.weight(1f), info.canPin, info.onTogglePin, info.onNavigate)
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item(key = "content") {
            Section("Your content") {
                ItemCard(Icons.Rounded.Bookmarks, x.amber, "Bookmarks", "Saved topics and pages", { info.onNavigate("bookmarks") })
                ItemCard(Icons.Rounded.Highlight, x.amber, "Highlights", "Saved passages from every screen", { info.onNavigate("highlights") })
                ItemCard(Icons.Rounded.StickyNote2, x.green, "Notes", "Your own notes", { info.onNavigate("notes") })
            }
        }
        item(key = "learning") {
            Section("Learning") {
                ItemCard(Icons.Rounded.Layers, x.violet, "Flashcards", "Spaced-repetition review of due cards", { info.onNavigate("flashcards") })
                ItemCard(Icons.Rounded.BarChart, x.blue, "Study stats", "Accuracy, streaks and progress by bank", { info.onNavigate("stats") })
            }
        }
        item(key = "data") {
            // The provider is read here, not in the sheet's own composition: a log line changing
            // the count invalidates only this card, never the tile rows.
            val counts = info.counts()
            Section("Data") {
                ItemCard(
                    Icons.Rounded.Folder, x.blue, "Modules",
                    when {
                        counts.mainModules == 0 && counts.searchFeeds == 0 -> "No content installed"
                        counts.mainModules == 0 -> "${counts.searchFeeds} search feeds"
                        counts.searchFeeds == 0 -> "${counts.mainModules} main modules"
                        else -> "${counts.mainModules} main modules · ${counts.searchFeeds} search feeds"
                    },
                    { info.onNavigate("modules") },
                )
                ItemCard(Icons.Rounded.Terminal, x.amber, "Logs", "${counts.logCount} events · filter, copy and clear", { info.onNavigate("logs") })
                // Backup & restore lives in Settings › Your data only. Keeping a second copy here made
                // the same action look like two different features in two different places.
            }
        }
        item(key = "app") {
            Section("App") {
                ItemCard(Icons.Rounded.Settings, x.violet, "Settings", "Appearance, navigation and app info", { info.onNavigate("settings") })
                // Pin/reorder lives in Settings › Navigation only; a second copy here made the same
                // action look like two different features in two different places.
                ItemCard(Icons.Rounded.HelpOutline, x.teal, "Help and feedback", "Guides, report a problem", { info.onNavigate("help") })
            }
        }
    }
}

@Composable
private fun FeatureTile(
    f: Feature, modifier: Modifier, canPin: Boolean,
    onTogglePin: (String) -> Unit, onNavigate: (String) -> Unit,
) {
    val route = f.route
    val onPin = remember(route, onTogglePin) { { onTogglePin(route) } }
    val onClick = remember(route, onNavigate) { { onNavigate(route) } }
    val pinLabel = remember(f.label) { "Pin ${f.label} to the bottom bar" }
    MedCard(modifier, onClick) {
        // One row instead of a Box with an overlaid button: fewer layout nodes per tile on
        // the first scroll, with the same chip, label and pin affordance.
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconChip(f.icon, f.tone(), size = 36.dp)
            Text(f.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
            // Pin the same pinnedRoutes state NavigationSettings uses; the nav bar updates at once.
            IconButton(onPin, enabled = canPin, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.PushPin, pinLabel, Modifier.size(16.dp))
            }
        }
    }
}
