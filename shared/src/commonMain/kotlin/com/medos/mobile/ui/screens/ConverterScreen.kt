package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.ConvertItem
import com.medos.mobile.discoverConvertSources
import com.medos.mobile.rememberFolderPicker
import com.medos.mobile.rememberNotificationPermissionRequest
import com.medos.mobile.ui.ConverterController
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.listPadding
import com.medos.mobile.ui.sizeLabel

/**
 * Convert screen (plan 7.1–7.5): point at a folder of readable databases, see exactly what was found
 * and how much space each needs, then convert. Progress comes from [ConverterController], which is
 * updated by the Android foreground service (or the desktop coroutine), so it survives leaving the
 * screen and the screen going off. The app ships no keys: raw FTS3/FTS4 databases are rejected with
 * a message pointing at the desktop converter rather than silently producing a broken pack.
 */
@Composable
fun ConverterScreen(packsRoot: String, importFolder: String, onBack: (() -> Unit)? = null) {
    var folder by rememberSaveable { mutableStateOf("$importFolder/inbox") }
    var items by remember { mutableStateOf<List<ConvertItem>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Plain remember, not rememberSaveable: the archive password must never be written into a saved
    // instance-state bundle. It lives only in memory for this screen's lifetime.
    var secret by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    val pickFolder = rememberFolderPicker { path -> folder = path; scanned = false }
    val askNotifications = rememberNotificationPermissionRequest()

    fun scan() {
        error = null
        val found = runCatching { discoverConvertSources(folder, packsRoot) }
            .onFailure { error = it.message ?: "Could not read that folder" }
            .getOrElse { emptyList() }
        items = found
        selected.clear()
        scanned = true
    }

    val running by ConverterControllerRunning()
    val log by remember { derivedStateOf { ConverterController.log } }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader("Convert to pack", "Build installable packs from databases on this device", onBack) {
                IconButton(onClick = askNotifications) { Icon(Icons.Rounded.Notifications, "Enable progress notifications") }
            }
        }

        item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Source folder", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = folder, onValueChange = { folder = it; scanned = false },
                        label = { Text("Folder with .db or .zip files") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = secret, onValueChange = { secret = it },
                        label = { Text("Archive password (or three keys)") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        supportingText = { Text("Only needed for encrypted PC-data zips. Held in memory for this run, never saved.") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = pickFolder, enabled = !running) { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Browse") }
                        OutlinedButton(onClick = { folder = "$importFolder/inbox"; scanned = false }, enabled = !running) { Text("Inbox") }
                        OutlinedButton(onClick = ::scan, enabled = !running) { Text("Find") }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Text(
                        "A PC-data zip is imported directly: each readable SQLite database inside becomes its own verified pack, and nested pack .zips are unpacked one at a time. Old FTS3/FTS4/FTS5 databases work as-is; only the rare spellfix1 file is reported and skipped. Encrypted archives work too — enter the password above (or the three internal keys for the universal archive); it is used only for this run and never stored. The app ships no archive/download keys.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (scanned) {
            item { SectionLabel("Found ${items.size} source file(s)") }
            if (items.isEmpty()) {
                item {
                    MedCard {
                        Text(
                            "No .db or .zip files in that folder. Copy a database there, or use Browse to pick its folder.",
                            Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selected.clear(); selected.addAll(items.map { it.path }) }) { Text("Select all") }
                        TextButton(onClick = { selected.clear() }) { Text("Clear") }
                    }
                }
                items(items, key = { it.path }) { f ->
                    val checked = f.path in selected
                    MedCard(onClick = {
                        if (checked) selected.remove(f.path) else selected.add(f.path)
                    }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(checked = checked, onCheckedChange = {
                                if (it) selected.add(f.path) else selected.remove(f.path)
                            })
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                Text(
                                    "${if (f.isRawData) "PC-data zip → installs every readable database" else if (f.isZip) "pack zip" else "database"} · ${sizeLabel(f.size)} → ${f.packId}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                item {
                    Button(
                        onClick = {
                            error = null
                            askNotifications()
                            ConverterController.start(selected.toList(), packsRoot, secret)
                            secret = "" // hand it to the controller, then drop our in-memory copy
                        },
                        enabled = selected.isNotEmpty() && !running,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Rounded.Build, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Convert ${selected.size} selected") }
                }
            }
        }

        if (running) {
            item {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Converting ${ConverterController.fileName}", style = MaterialTheme.typography.titleSmall)
                        Text(ConverterController.stage.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ConverterController.totalBytes > 0) {
                            LinearProgressIndicator(progress = { ConverterController.fraction }, modifier = Modifier.fillMaxWidth())
                            Text("${sizeLabel(ConverterController.bytes)} of ${sizeLabel(ConverterController.totalBytes)}", style = MaterialTheme.typography.labelSmall)
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        OutlinedButton(onClick = { ConverterController.cancel() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.StopCircle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel")
                        }
                    }
                }
            }
        }

        if (ConverterController.message.isNotBlank()) {
            item {
                MedCard {
                    Text(ConverterController.message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (log.isNotEmpty()) {
            item { SectionLabel("Conversion log") }
            items(log) { line ->
                Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp))
            }
        }

        item {
            Text(
                "Conversion compacts each database and writes it as a new pack under the packs folder, named only after it verifies. A cancelled run leaves nothing half-built.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConverterControllerRunning(): State<Boolean> = remember { derivedStateOf { ConverterController.running } }
