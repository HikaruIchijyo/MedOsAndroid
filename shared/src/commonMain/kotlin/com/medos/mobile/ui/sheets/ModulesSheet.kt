package com.medos.mobile.ui.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.rowCount
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.data.packs.PackFileKind
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sizeLabel
import com.medos.mobile.ui.theme.Med

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Modules: everything about the content on this device in one place — what is installed, what is
 * waiting to be imported, and the checks over it. The app ships no data, so this is the only way
 * content gets in. Installed packs are presented as one card per [ModuleFamily], so ten NBME forms
 * read as a single "Question Banks" module instead of a wall of near-identical rows.
 *
 * It reads from [ImportController] and the shared snapshot; nothing here touches the disk during
 * composition.
 */
@Composable
fun ModulesSheet(import: ImportController, back: Boolean, onBack: () -> Unit, onOpenPack: (String) -> Unit, onClose: () -> Unit) {
    val x = Med.extras
    val status = LocalRepoData.current.status
    val installed = import.installed
    val failed = status.tests.count { !it.passed }
    val total = status.tests.size
    val allGood = total > 0 && failed == 0
    val bytes = installed.sumOf { it.bytesOnDisk }
    val grouped = installed.groupBy { ModuleFamily.ofPack(it.id, it.title, it.manifest.source) }

    SheetColumn {
        SheetHeader(
            "Modules",
            when {
                installed.isEmpty() -> "No content installed"
                else -> "${grouped.size} module${if (grouped.size == 1) "" else "s"} · ${sizeLabel(bytes)}"
            },
            onBack.takeIf { back },
        ) {
            IconButton({ import.sheetOpen = true }) { Icon(Icons.Rounded.Terminal, "Import log") }
            // Always reachable, even when the sheet was opened without a back arrow (e.g. from the
            // Library). Swiping a tall sheet down is easy to miss; this is an unmistakable exit.
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
        }

        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconChip(
                        when {
                            installed.isEmpty() -> Icons.Rounded.FolderOff
                            allGood -> Icons.Rounded.Verified
                            else -> Icons.Rounded.WarningAmber
                        },
                        when {
                            installed.isEmpty() -> x.amber
                            allGood -> x.green
                            else -> x.amber
                        },
                        size = 44.dp,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                installed.isEmpty() -> "No content installed"
                                allGood -> "${grouped.size} module${if (grouped.size == 1) "" else "s"} ready"
                                else -> "$failed of $total checks failed"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Muted(
                            if (status.installed) "${sizeLabel(bytes)} on this device · ${status.rowCount} verbatim rows"
                            else "The app ships no medical data",
                        )
                    }
                    StatusBadge(
                        if (installed.isEmpty()) "Empty" else if (allGood) "Ready" else "Check",
                        if (allGood && installed.isNotEmpty()) x.teal.fg else x.amber.fg,
                        if (allGood && installed.isNotEmpty()) x.teal.bg else x.amber.bg,
                    )
                }
            }
        }

        // ── Import ──
        SectionLabel("Import")
        OutlinedButton(
            onClick = { import.sheetOpen = true; import.scan(importNow = true) },
            Modifier.fillMaxWidth(),
            enabled = !import.running,
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(Icons.Rounded.FolderZip, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import full app data (.zip)")
        }
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!import.canImport) {
                    Muted("Packs are not reachable on this platform.")
                } else {
                    Muted("Drop a pack .zip or a SQLite .db into this folder, then scan. Nothing is copied into the app.")
                    Text(
                        import.importFolder,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = { import.rescan() }, enabled = !import.running) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Rescan")
                        }
                        if (import.found.isNotEmpty()) {
                            Button(onClick = { import.importAll() }, enabled = !import.running) {
                                Text("Import ${import.found.size}")
                            }
                        }
                    }
                    if (import.scanned && import.found.isEmpty() && !import.running) {
                        Muted("No new packs waiting.")
                    }
                    import.found.forEach { f ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (f.kind == PackFileKind.Database) Icons.Rounded.Storage else Icons.Rounded.FolderZip,
                                null, tint = x.teal.fg, modifier = Modifier.size(20.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Muted(sizeLabel(f.bytes) + if (f.kind == PackFileKind.Database) " · SQLite database" else " · pack")
                            }
                            TextButton(onClick = { import.importOne(f) }, enabled = !import.running) { Text("Import") }
                        }
                    }
                }
            }
        }

        // ── Installed, one card per family ──
        if (grouped.isNotEmpty()) {
            SectionLabel("Installed modules")
            grouped.forEach { (family, packs) ->
                ModuleGroupCard(
                    family, packs,
                    onOpen = { onOpenPack(it.id) },
                    onRemove = { import.removing = it },
                )
            }
        }

        // ── Checks: only what failed, with a way to see everything ──
        if (status.installed) {
            var showAll by remember { mutableStateOf(false) }
            val shown = if (showAll) status.tests else status.tests.filter { !it.passed }
            SectionLabel(if (failed == 0) "Checks" else "Checks · $failed failed")
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (failed == 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = x.green.fg, modifier = Modifier.size(20.dp))
                            Muted("All $total integrity checks passed")
                        }
                    }
                    shown.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (t.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                                tint = if (t.passed) x.green.fg else x.rose.fg, modifier = Modifier.size(20.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(t.name, style = MaterialTheme.typography.labelLarge)
                                Muted(t.detail)
                            }
                        }
                    }
                    TextButton({ showAll = !showAll }) {
                        Text(if (showAll) "Show only failures" else "Show all $total checks")
                    }
                }
            }
        }

        TextButton({ import.sheetOpen = true }) {
            Icon(Icons.Rounded.Terminal, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Import log")
        }
    }

    val target = import.removing
    if (target != null) {
        AlertDialog(
            onDismissRequest = { import.removing = null },
            title = { Text("Remove ${target.title}?") },
            text = { Text("The pack files are deleted from ${import.importFolder}. You can import them again at any time.") },
            confirmButton = { TextButton({ import.remove(target) }) { Text("Remove") } },
            dismissButton = { TextButton({ import.removing = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun ModuleGroupCard(
    family: ModuleFamily?,
    packs: List<InstalledPack>,
    onOpen: (InstalledPack) -> Unit,
    onRemove: (InstalledPack) -> Unit,
) {
    val bytes = packs.sumOf { it.bytesOnDisk }
    val databases = packs.sumOf { p ->
        p.manifest.entries.count { e ->
            e.path.endsWith(".db", true) || e.path.endsWith(".sqlite", true) || e.path.endsWith(".sqlite3", true)
        }
    }
    val title = family?.title ?: packs.firstOrNull()?.title ?: "Module"
    val single = packs.size == 1
    var expanded by remember { mutableStateOf(false) }

    MedCard {
        Row(
            Modifier.fillMaxWidth().clickable { if (single) onOpen(packs.first()) else expanded = !expanded }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FamilyIcon(family, size = 44.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(
                    buildString {
                        if (databases > 0) { append(databases); append(if (databases == 1) " database" else " databases") }
                        if (databases > 0 && packs.size > 1) append(" · ")
                        if (packs.size > 1) { append(packs.size); append(" packs") }
                        if ((databases > 0 || packs.size > 1)) append(" · ")
                        append(sizeLabel(bytes))
                    },
                )
            }
            if (single) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        AnimatedVisibility(expanded && !single) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                packs.forEach { pack ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(pack) }
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(pack.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Muted("${sizeLabel(pack.bytesOnDisk)} · ${pack.manifest.entries.size} files")
                        }
                        TextButton({ onRemove(pack) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
