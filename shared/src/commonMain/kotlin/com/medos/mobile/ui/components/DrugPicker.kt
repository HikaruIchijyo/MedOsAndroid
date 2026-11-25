package com.medos.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.RealDrug

/** Bounded number of drug names shown at once; the full pack is never rendered as chips. */
private const val MaxDrugResults = 40

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(
    t, m, style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/**
 * A searchable, bounded replacement for the old `LazyRow(items(drugs))` chip strip that dumped
 * thousands of verbatim names at the top of every drug surface. Names come straight from the cached
 * identities and are never rewritten; the list is capped and filtered before it is composed.
 */
@Composable
fun SearchableDrugPicker(
    drugs: List<RealDrug>,
    selectedId: Int?,
    onPick: (RealDrug) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val selected = remember(drugs, selectedId) { drugs.firstOrNull { it.drugId == selectedId } }
    Column(modifier) {
        MedCard(onClick = { open = !open }) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.Medication, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        selected?.name ?: "Choose a drug",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Muted(if (open) "Search the installed drug pack" else "${drugs.size} drugs · tap to search")
                }
            }
        }
        if (open) {
            SearchField(query, { query = it; open = true }, "Search drugs by name or class")
            val results = remember(query, drugs) {
                val q = query.trim()
                if (q.isBlank()) drugs.take(MaxDrugResults)
                else drugs.filter { it.name.contains(q, true) || it.drugClass.contains(q, true) }
                    .take(MaxDrugResults)
            }
            MedCard(Modifier.padding(top = 8.dp)) {
                if (results.isEmpty()) {
                    Muted("No matching drug in the installed pack", Modifier.padding(16.dp))
                } else {
                    LazyColumn(Modifier.heightIn(max = 264.dp)) {
                        items(results, key = { it.drugId }) { d ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        onPick(d)
                                        query = ""
                                        open = false
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Text(d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (d.drugClass.isNotBlank()) Muted(d.drugClass)
                            }
                        }
                    }
                }
            }
            if (results.size == MaxDrugResults) {
                Muted("Showing the first $MaxDrugResults matches — keep typing to narrow", Modifier.padding(start = 4.dp, top = 6.dp))
            }
        }
    }
}
