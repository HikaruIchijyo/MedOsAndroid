package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.screens.tone
import com.medos.mobile.ui.theme.Med

/** Everything not pinned to the bottom bar lives here. Items open full screens WITHOUT the nav bar. */
@Composable
fun MoreSheet(
    unpinned: List<Feature>, mainModules: Int, searchFeeds: Int, logCount: Int,
    canPin: Boolean, onTogglePin: (String) -> Unit,
    onNavigate: (String) -> Unit, onClose: () -> Unit,
) {
    val x = Med.extras
    // Chunk once, not on every composition: the first scroll should not re-lay out the tile grid.
    val toolRows = remember(unpinned) { unpinned.chunked(2) }
    SheetList {
        item(key = "header") { SheetHeader("More") { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } } }
        if (toolRows.isNotEmpty()) {
            item(key = "tools-title") { SectionLabel("Tools and browse") }
            itemsIndexed(toolRows, key = { i, _ -> "tools:$i" }) { i, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { f ->
                        FeatureTile(
                            f, Modifier.weight(1f), canPin,
                            onPin = { onTogglePin(f.route) },
                            onClick = { onNavigate(f.route) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item(key = "content") {
            Section("Your content") {
                ItemCard(Icons.Rounded.Bookmarks, x.amber, "Bookmarks", "Saved topics and pages", { onNavigate("bookmarks") })
                ItemCard(Icons.Rounded.Highlight, x.amber, "Highlights", "Saved passages from every screen", { onNavigate("highlights") })
                ItemCard(Icons.Rounded.StickyNote2, x.green, "Notes", "Your own notes", { onNavigate("notes") })
            }
        }
        item(key = "learning") {
            Section("Learning") {
                ItemCard(Icons.Rounded.Layers, x.violet, "Flashcards", "Spaced-repetition review of due cards", { onNavigate("flashcards") })
                ItemCard(Icons.Rounded.BarChart, x.blue, "Study stats", "Accuracy, streaks and progress by bank", { onNavigate("stats") })
            }
        }
        item(key = "data") {
            Section("Data") {
                ItemCard(
                    Icons.Rounded.Folder, x.blue, "Modules",
                    when {
                        mainModules == 0 && searchFeeds == 0 -> "No content installed"
                        mainModules == 0 -> "$searchFeeds search feeds"
                        searchFeeds == 0 -> "$mainModules main modules"
                        else -> "$mainModules main modules · $searchFeeds search feeds"
                    },
                    { onNavigate("modules") },
                )
                ItemCard(Icons.Rounded.Terminal, x.amber, "Logs", "$logCount events · filter, copy and clear", { onNavigate("logs") })
                // Backup & restore lives in Settings › Your data only. Keeping a second copy here made
                // the same action look like two different features in two different places.
            }
        }
        item(key = "app") {
            Section("App") {
                ItemCard(Icons.Rounded.Settings, x.violet, "Settings", "Appearance, navigation and app info", { onNavigate("settings") })
                // Pin/reorder lives in Settings › Navigation only; a second copy here made the same
                // action look like two different features in two different places.
                ItemCard(Icons.Rounded.HelpOutline, x.teal, "Help and feedback", "Guides, report a problem", { onNavigate("help") })
            }
        }
    }
}

@Composable
private fun FeatureTile(
    f: Feature, modifier: Modifier, canPin: Boolean,
    onPin: () -> Unit, onClick: () -> Unit,
) {
    MedCard(modifier, onClick) {
        Box(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconChip(f.icon, f.tone(), size = 36.dp)
                Text(f.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f).padding(end = 20.dp))
            }
            // Pin the same pinnedRoutes state NavigationSettings uses; the nav bar updates at once.
            IconButton(onPin, enabled = canPin, modifier = Modifier.align(Alignment.TopEnd).size(28.dp)) {
                Icon(Icons.Rounded.PushPin, "Pin ${f.label} to the bottom bar", Modifier.size(16.dp))
            }
        }
    }
}
