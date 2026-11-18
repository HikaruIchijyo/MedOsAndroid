package com.medos.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.PackFileKind
import com.medos.mobile.data.packs.PackFile
import com.medos.mobile.data.packs.PackImportResult
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Everything about the content on this device: which packs are installed, importing new ones from
 * a pack `.zip` or a bare SQLite `.db`, and the integrity checks over what is installed. The app ships no data, so this screen
 * is the only way content gets in.
 */
@Composable
fun DataStatusScreen(repo: MedRepository, onBack: () -> Unit, onOpenPack: (String) -> Unit = {}) {
    val x = Med.extras
    val packs = LocalPacks.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(packs?.store?.installed().orEmpty()) }
    var found by remember { mutableStateOf<List<PackFile>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<PackImportResult>>(emptyList()) }
    var removing by remember { mutableStateOf<InstalledPack?>(null) }

    val status = remember(repo, installed) { repo.dataStatus() }
    val passed = status.tests.count { it.passed }
    val total = status.tests.size
    val allGood = total > 0 && passed == total

    fun refresh() {
        installed = packs?.store?.installed().orEmpty()
        repo.invalidate()
    }

    // Show what is waiting as soon as the screen opens, so importing is one tap. Reading a zip's
    // manifest means touching a multi-GB file, so it stays off the main thread.
    LaunchedEffect(packs) {
        if (packs != null) {
            found = withContext(Dispatchers.IO) { packs.installer.pending(packs.importFolder) }
            scanned = true
        }
    }

    SubScreen("Data & packs", "Content imported on this device", onBack) {
        item {
            Section("Installed") {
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
                                        allGood -> "${installed.size} pack${if (installed.size == 1) "" else "s"} ready"
                                        else -> "$passed of $total checks passed"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Muted(
                                    if (status.installed) "${gb(status.sizeBytes)} on this device · sha ${status.fingerprint.take(12)}"
                                    else "The app ships no medical data",
                                )
                            }
                        }
                        installed.forEach { pack ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onOpenPack("data:${pack.id}") }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Inventory2, null, tint = x.blue.fg, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(pack.title, style = MaterialTheme.typography.labelLarge)
                                    Muted("${pack.manifest.version} · ${gb(pack.bytesOnDisk)} · ${pack.manifest.entries.size} files")
                                }
                                TextButton({ removing = pack }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                        if (installed.isEmpty()) {
                            Muted("Copy a pack .zip or a .db file to the import folder below, then tap Import.")
                        }
                    }
                }
            }
        }

        if (packs != null) {
            item {
                Section("Import") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Muted("Packs are read from this folder. Nothing is copied into the app.")
                            Text(
                                packs.importFolder,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            found = withContext(Dispatchers.IO) { packs.installer.pending(packs.importFolder) }
                                            scanned = true
                                            if (found.isEmpty()) {
                                                results = results + PackImportResult(
                                                    "", true,
                                                    "Every pack in ${packs.importFolder} is installed and up to date",
                                                )
                                            }
                                        }
                                    },
                                    enabled = busy == null,
                                ) { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Scan folder") }
                                if (found.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                val queue = found
                                                results = emptyList()
                                                for (zip in queue) {
                                                    busy = zip.name
                                                    val r = withContext(Dispatchers.IO) { packs.installer.importFile(zip.path) }
                                                    results = results + r
                                                }
                                                busy = null
                                                found = emptyList()
                                                refresh()
                                            }
                                        },
                                        enabled = busy == null,
                                    ) { Text("Import ${found.size}") }
                                }
                            }
                            if (scanned && found.isEmpty() && busy == null) {
                                Muted("No new packs waiting. Copy a pack .zip or a .db file to ${packs?.importFolder ?: "the import folder"} and tap Scan folder.")
                            }
                            if (busy != null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Muted("Importing $busy · verifying every file")
                                }
                            }
                            found.forEach { zip ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(
                                        if (zip.kind == PackFileKind.Database) Icons.Rounded.Storage else Icons.Rounded.FolderZip,
                                        null, tint = x.teal.fg, modifier = Modifier.size(20.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(zip.name, style = MaterialTheme.typography.labelLarge)
                                        Muted(gb(zip.bytes) + if (zip.kind == PackFileKind.Database) " · SQLite database" else " · pack")
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                busy = zip.name
                                                val r = withContext(Dispatchers.IO) { packs.installer.importFile(zip.path) }
                                                results = results + r
                                                busy = null
                                                found = found - zip
                                                refresh()
                                            }
                                        },
                                        enabled = busy == null,
                                    ) { Text("Import") }
                                }
                            }
                            results.forEach { r ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(
                                        if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                                        tint = if (r.ok) x.green.fg else x.rose.fg, modifier = Modifier.size(20.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(r.packId.ifBlank { "Import" }, style = MaterialTheme.typography.labelLarge)
                                        Muted(r.message)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (status.installed) {
            item {
                Section("Checks") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            status.tests.forEach { t ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(
                                        if (t.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                                        tint = if (t.passed) x.green.fg else x.rose.fg, modifier = Modifier.size(20.dp),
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
                Section("Tables") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Muted("Row counts recorded in each pack's manifest.")
                            status.counts.entries.sortedBy { it.key }.take(40).forEach { (table, rows) ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(table, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    StatusBadge("$rows rows", x.blue.fg, x.blue.bg)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val target = removing
    if (target != null && packs != null) {
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${target.title}?") },
            text = { Text("The pack files are deleted from ${packs.importFolder}. You can import them again at any time.") },
            confirmButton = {
                TextButton({
                    val ok = packs.store.remove(target.id)
                    removing = null
                    results = results + PackImportResult(target.id, ok, if (ok) "Removed ${target.title}" else "Could not remove ${target.title}")
                    refresh()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Keep") } },
        )
    }
}

private fun gb(n: Long): String = when {
    n >= 1_000_000_000 -> "%.2f GB".format(n / 1e9)
    n >= 1_000_000 -> "%.0f MB".format(n / 1e6)
    else -> "%.0f KB".format(n / 1e3)
}
