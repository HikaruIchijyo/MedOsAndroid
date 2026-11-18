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
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med

private fun formatSize(bytes: Long) = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1024L * 1024 * 1024 -> "${(bytes / (1024.0 * 1024 * 1024)).fmt(2)} GB"
    bytes >= 1024L * 1024 -> "${(bytes / (1024.0 * 1024)).fmt(1)} MB"
    else -> "${bytes / 1024} KB"
}

/**
 * The app ships a single bundled core data pack. Earlier builds showed a fake catalogue of
 * installable modules; here everything comes from the real data status — its provenance ledger,
 * row counts, size, fingerprint and integrity checks. Optional downloadable packs are a later phase.
 */
@Composable
fun ModulesSheet(status: DataStatus, back: Boolean, onBack: () -> Unit) {
    val x = Med.extras
    val bundled = status.provenance.isNotEmpty()
    val rows = status.provenance.sumOf { it.rows }
    val failed = status.tests.count { !it.passed }
    SheetColumn {
        SheetHeader("Modules", if (bundled) "1 bundled data pack" else "No bundled data", onBack.takeIf { back })
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconChip(Icons.Rounded.Inventory2, x.green, size = 42.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Core data pack", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Verbatim reference content, bundled and verified on device",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(
                        if (!bundled) "Missing" else if (failed == 0) "Ready" else "Check failed",
                        if (failed == 0) x.teal.fg else x.amber.fg,
                        if (failed == 0) x.teal.bg else x.amber.bg,
                    )
                }
                if (bundled) {
                    Text(
                        "${formatSize(status.sizeBytes)} · $rows verbatim rows · ${status.provenance.size} datasets",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Integrity: ${status.tests.size - failed}/${status.tests.size} checks passed",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (bundled) {
            SectionLabel("Included datasets")
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    status.provenance.forEach { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(row.dataset, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("${row.rows} rows", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("From ${row.sourceFile}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            "Optional downloadable content packs are not yet available. Full provenance and self-tests are in Settings > Data status.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
