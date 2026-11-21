package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.AppData
import com.medos.mobile.data.SavedHighlight
import com.medos.mobile.ui.components.LongPressText
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.Section
import com.medos.mobile.ui.components.SubScreen
import com.medos.mobile.ui.theme.Med

/**
 * Every saved highlight in one place, with the exact passage and the screen it came from. Tapping
 * one reopens that screen with the passage marked again — a PDF highlight jumps to its page.
 */
@Composable
fun HighlightsScreen(data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var filter by remember { mutableStateOf("All") }
    var editing by remember { mutableStateOf<SavedHighlight?>(null) }
    var draft by remember { mutableStateOf("") }
    val kinds = listOf("All") + data.highlights.map { it.kind }.distinct().sorted()
    val shown = if (filter == "All") data.highlights.toList() else data.highlights.filter { it.kind == filter }

    SubScreen("Highlights", "Saved from topics, questions and books", onBack) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                kinds.forEach { k -> FilterChip(filter == k, { filter = k }, { Text(k) }) }
            }
        }
        if (shown.isEmpty()) {
            item {
                EmptyState(
                    Icons.Rounded.Highlight, Med.extras.amber,
                    if (data.highlights.isEmpty()) "No highlights yet" else "No $filter highlights",
                    "Long-press a passage in a topic, question or glossary entry and choose Highlight. PDF books have their own drag-to-highlight tool.",
                )
            }
        } else item {
            Section("${shown.size} saved") {
                shown.forEach { h ->
                    MedCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.foundation.layout.Box(
                                    Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(Color(h.color.toInt())),
                                )
                                Text(h.kind.uppercase(), style = MaterialTheme.typography.labelSmall, color = Med.extras.amber.fg, fontWeight = FontWeight.SemiBold)
                                Text("·", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(h.source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
                                if (h.createdAt.isNotBlank()) Text(h.createdAt.take(16), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LongPressText("“${h.anchor}”", source = "Highlight", locator = h.locator,
                                style = MaterialTheme.typography.bodyMedium)
                            if (h.note.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.StickyNote2, null, Modifier.size(14.dp), tint = Med.extras.green.fg)
                                LongPressText(h.note, source = "Highlight note", locator = h.locator, maxLines = 3,
                                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ openHighlight(data, h, onOpen) }) {
                                    Icon(Icons.Rounded.OpenInNew, null, Modifier.size(16.dp))
                                    Text("  Open where saved")
                                }
                                TextButton({ draft = h.note; editing = h }) { Text("Edit note") }
                                IconButton({ data.removeHighlight(h) }) { Icon(Icons.Rounded.DeleteOutline, "Delete highlight", Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { h ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Note on highlight") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LongPressText("“${h.anchor}”", source = "Highlight", locator = h.locator,
                        style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
                    OutlinedTextField(draft, { draft = it }, label = { Text("Your note") }, minLines = 3, maxLines = 5, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton({ data.setHighlightNote(h, draft); editing = null }) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
}

/** Reopen the exact place a highlight came from, marking the passage again on arrival. */
private fun openHighlight(data: AppData, h: SavedHighlight, onOpen: (String) -> Unit) {
    // The saved highlight carries its exact character range, so the destination screen marks only
    // the passage the user actually selected. Setting the global find term here used to paint every
    // occurrence of short words like "it" throughout the document.
    if (h.kind == "Library" && h.coords.isNotBlank()) {
        val parts = h.coords.split(':')
        val path = h.locator.removePrefix("pdf:").removePrefix("book:")
        if (path.startsWith("/")) {
            val page = parts.firstOrNull()?.toIntOrNull() ?: 0
            data.jumpToPdfHighlight(path, page)
            onOpen("pdf")
            return
        }
    }
    val loc = h.locator
    onOpen(when {
        loc.isBlank() -> "reader"
        loc.startsWith("reader:") && loc.removePrefix("reader:").isBlank() -> "reader"
        else -> loc
    })
}
