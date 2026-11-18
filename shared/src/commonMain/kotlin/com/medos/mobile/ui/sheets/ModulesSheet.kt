package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.DataStatus
import com.medos.mobile.data.fmt
import com.medos.mobile.data.rowCount
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med

private fun formatSize(bytes: Long) = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1024L * 1024 * 1024 -> "${(bytes / (1024.0 * 1024 * 1024)).fmt(2)} GB"
    bytes >= 1024L * 1024 -> "${(bytes / (1024.0 * 1024)).fmt(1)} MB"
    else -> "${bytes / 1024} KB"
}

/**
 * What is installed right now. The app itself carries no medical data: every dataset below comes
 * from a pack the user imported, with its live row counts, size, fingerprint and integrity checks.
 */
@Composable
fun ModulesSheet(status: DataStatus, back: Boolean, onBack: () -> Unit) {
    val x = Med.extras
    val installed = status.installed
    val failed = status.tests.count { !it.passed }
    SheetColumn {
        SheetHeader("Modules", if (installed) "1 content pack" else "No content installed", onBack.takeIf { back })
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconChip(Icons.Rounded.Inventory2, x.green, size = 42.dp)
                    Column(Modifier.weight(1f)) {
                        Text(if (installed) "Content pack" else "No content pack", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (installed) "Verbatim reference content, verified on device"
                            else "Import a pack to add reference content, drugs and questions",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(
                        if (!installed) "Not installed" else if (failed == 0) "Ready" else "Check failed",
                        if (failed == 0) x.teal.fg else x.amber.fg,
                        if (failed == 0) x.teal.bg else x.amber.bg,
                    )
                }
                if (installed) {
                    Text(
                        "${formatSize(status.sizeBytes)} · ${status.rowCount} verbatim rows · ${status.counts.size} tables",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Integrity: ${status.tests.size - failed}/${status.tests.size} checks passed",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (installed) {
            SectionLabel("Installed tables")
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    status.counts.entries.sortedBy { it.key }.forEach { (table, rows) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(table, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text("$rows rows", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            SectionLabel("Fingerprint")
            MedCard {
                Text(
                    status.fingerprint.ifBlank { "unavailable" }, Modifier.padding(16.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
        Text(
            if (installed) "Full integrity checks and the pack fingerprint are in Settings > Data status."
            else "Content packs are imported from Settings > Modules. Nothing is bundled with the app.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
