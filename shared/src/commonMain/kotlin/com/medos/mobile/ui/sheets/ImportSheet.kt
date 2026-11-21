package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.ui.ImportController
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
    // Clear the field whenever the prompt opens or closes, so no entered secret lingers in state.
    LaunchedEffect(request) { password = "" }

    if (request != null) {
        AlertDialog(
            onDismissRequest = { import.cancelPassword() },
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
                import.log.isEmpty() -> "Nothing imported yet"
                else -> "Newest first · also written to import.log"
            },
            onClose,
        )

        if (busy != null) {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(busy.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val frac = progress?.let { pr ->
                        when {
                            pr.totalBytes > 0 -> (pr.doneBytes.toFloat() / pr.totalBytes).coerceIn(0f, 1f)
                            pr.totalFiles > 0 -> (pr.doneFiles.toFloat() / pr.totalFiles).coerceIn(0f, 1f)
                            else -> 0f
                        }
                    }
                    if (frac != null && frac > 0f) {
                        LinearProgressIndicator({ frac }, Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            progress?.stage?.replaceFirstChar { it.uppercase() } ?: "Starting",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                MedCard {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        IconChip(
                            if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                            if (r.ok) x.green else x.rose, size = 36.dp,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(r.packId.ifBlank { "Import" }, style = MaterialTheme.typography.titleSmall)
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

        if (busy == null) {
            Button(onClose, Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}
