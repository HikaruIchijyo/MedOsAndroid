package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.rememberFilePicker
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.ImportForeground
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sizeLabel
import com.medos.mobile.ui.theme.Med

/**
 * The import log. It opens by itself the moment an import starts, so a multi-GB pack is never
 * unpacking behind a still screen: every stage and every result is visible as it happens, and the
 * same lines are appended to `import.log` next to the packs.
 */
@Composable
fun ImportSheet(import: ImportController, onClose: () -> Unit) {
    val x = Med.extras
    val progress = import.progress
    val busy = import.busy
    val request = import.passwordRequest
    var password by remember { mutableStateOf("") }
    val pickFile = rememberFilePicker { path -> import.importPath(path) }
    // Clear the field whenever the prompt opens or closes, so no entered secret lingers in state.
    LaunchedEffect(request) { password = "" }

    if (request != null) {
        AlertDialog(
            onDismissRequest = { import.cancelPassword() },
            icon = { Icon(Icons.Rounded.Lock, null) },
            title = { Text("Password-protected archive") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "$request is encrypted. Enter its password to import it. The universal PC-data "
                            + "archive can also be opened with its three internal keys, separated by spaces.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password or three keys") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = import.passwordError != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    import.passwordError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { Button(onClick = { import.submitPassword(password) }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { import.cancelPassword() }) { Text("Skip") } },
        )
    }

    SheetColumn {
        SheetHeader(
            "Import",
            when {
                busy != null -> "Working on ${busy.name}"
                import.running -> "Working…"
                import.log.isEmpty() -> "Nothing imported yet"
                else -> "Newest first · also written to import.log"
            },
            onClose,
        )

        // Plan C1: reassure the user that closing this sheet or leaving the app cannot cancel the
        // import — it keeps running in the foreground service with a progress notification.
        if (import.running) {
            MedCard {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconChip(Icons.Rounded.InstallMobile, x.teal, size = 38.dp)
                    Text(
                        if (ImportForeground.runningInBackground)
                            "Still running in the background — progress continues in the notification."
                        else "Running in the background — you can close this sheet or leave the app.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Use the batch-wide guard, not `busy`: between two files `busy` is briefly null while the
        // import is still running, and showing the picker there let a second import race the first.
        if (!import.running) {
            MedCard(onClick = pickFile) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    IconChip(Icons.Rounded.FolderOpen, x.teal, size = 46.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Choose a pack or database file", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "A data .zip, a finished pack .zip, or a SQLite .db",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Info, null, tint = x.amber.fg, modifier = Modifier.size(16.dp))
                Text(
                    "Related files are grouped into one module each. Anki collections are skipped — this app has no Anki reader.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (busy != null) {
            val frac = progress?.let { pr ->
                when {
                    pr.totalFiles > 0 -> (pr.doneFiles.toFloat() / pr.totalFiles).coerceIn(0f, 1f)
                    pr.totalBytes > 0 -> (pr.doneBytes.toFloat() / pr.totalBytes).coerceIn(0f, 1f)
                    else -> 0f
                }
            }
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconChip(Icons.Rounded.InstallMobile, x.violet, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(busy.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                progress?.stage?.replaceFirstChar { it.uppercase() }?.let { "$it…" } ?: "Starting…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (frac != null) {
                            Text(
                                "${(frac * 100).toInt()}%",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (frac != null && frac > 0f) {
                        LinearProgressIndicator({ frac }, Modifier.fillMaxWidth(), trackColor = x.teal.bg)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = x.teal.bg)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            buildString {
                                val pr = progress
                                if (pr != null && pr.totalBytes > 0) {
                                    append(sizeLabel(pr.doneBytes)); append(" / "); append(sizeLabel(pr.totalBytes))
                                } else {
                                    append(sizeLabel(busy.bytes))
                                }
                                if (pr != null && pr.totalFiles > 0) {
                                    append(" · "); append(pr.doneFiles); append("/"); append(pr.totalFiles); append(" files")
                                }
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (import.results.isNotEmpty()) {
            SectionLabel("Results")
            import.results.forEach { r ->
                val family = ModuleFamily.entries.firstOrNull { it.id == r.packId }
                MedCard {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (family != null) {
                            FamilyIcon(family, size = 38.dp)
                        } else {
                            IconChip(
                                if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                if (r.ok) x.green else x.rose, size = 38.dp,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(family?.title ?: r.packId.ifBlank { "Import" }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                r.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        SectionLabel("Log")
        MedCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (import.log.isEmpty()) {
                    Text(
                        "Nothing yet. Drop a pack .zip or a .db file in ${import.importFolder} and import it from Modules.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                import.log.forEach { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!import.running) {
            Button(onClose, Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}
