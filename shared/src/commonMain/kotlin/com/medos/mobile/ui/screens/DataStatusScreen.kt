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

/** On-device view of the installed content: integrity self-tests, table counts, pack fingerprint. */
@Composable
fun DataStatusScreen(repo: MedRepository, onBack: () -> Unit) {
    val x = Med.extras
    val status = remember(repo) { repo.dataStatus() }
    val passed = status.tests.count { it.passed }
    val total = status.tests.size
    val allGood = total > 0 && passed == total
    SubScreen("Data status", "Installed content and integrity", onBack) {
        item {
            Section("Self-test") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconChip(
                                if (!status.installed) Icons.Rounded.FolderOff else if (allGood) Icons.Rounded.Verified else Icons.Rounded.WarningAmber,
                                if (allGood) x.green else x.amber, size = 42.dp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when {
                                        !status.installed -> "No content installed"
                                        allGood -> "All checks passed"
                                        else -> "$passed of $total checks passed"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Muted(
                                    if (status.installed) "On-device integrity of the installed pack"
                                    else "The app ships no medical data",
                                )
                            }
                        }
                        if (!status.installed) {
                            Muted("Import a content pack to fill the app. Nothing is bundled with the APK.")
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
        if (status.installed) {
            item {
                Section("Installed tables") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Muted("Live row counts read from the installed pack.")
                            status.counts.entries.sortedBy { it.key }.forEach { (table, rows) ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(table, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    StatusBadge("$rows rows", x.blue.fg, x.blue.bg)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Section("Fingerprint") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Muted("SHA-256 of the installed pack")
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
}
