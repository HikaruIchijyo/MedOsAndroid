package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** On-device view of the bundled data pack: integrity self-tests, provenance ledger, fingerprint. */
@Composable
fun DataStatusScreen(pilot: PilotRepository, onBack: () -> Unit) {
    val x = Med.extras
    val status = remember(pilot) { pilot.dataStatus() }
    val passed = status.tests.count { it.passed }
    val total = status.tests.size
    val allGood = total > 0 && passed == total
    SubScreen("Data status", "Bundled content and provenance", onBack) {
        item {
            Section("Self-test") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconChip(
                                if (allGood) Icons.Rounded.Verified else Icons.Rounded.WarningAmber,
                                if (allGood) x.green else x.amber, size = 42.dp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (total == 0) "No bundled data" else if (allGood) "All checks passed" else "$passed of $total checks passed",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Muted("On-device integrity of the bundled data pack")
                            }
                        }
                        if (total == 0) {
                            Muted("Open this screen on Android to check the bundled pilot data pack.")
                        } else status.tests.forEach { t ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(
                                    if (t.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                                    tint = if (t.passed) x.green.fg else x.rose.fg,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column {
                                    Text(t.name, style = MaterialTheme.typography.labelLarge)
                                    Muted(t.detail)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Section("Provenance ledger") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Muted("Every bundled cell is a verbatim source copy. Selectors and source files are recorded at build time.")
                        status.provenance.forEach { row ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(row.dataset, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    StatusBadge("${row.rows} rows", x.blue.fg, x.blue.bg)
                                }
                                Muted("Source: ${row.sourceFile}")
                                Muted("Selector: ${row.selector}")
                                Muted("Built: ${row.builtAt}")
                            }
                        }
                        if (status.provenance.isEmpty()) Muted("No provenance ledger is bundled on this device.")
                    }
                }
            }
        }
        item {
            Section("Fingerprint") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Muted("SHA-256 of bundled pilot.db")
                        Text(
                            status.fingerprint.ifBlank { "unavailable" },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
