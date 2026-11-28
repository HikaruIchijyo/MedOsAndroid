package com.medos.mobile.ui.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.GenericDbRef
import com.medos.mobile.data.detectSchema
import com.medos.mobile.data.rowCount
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.data.packs.canStartRefresh
import com.medos.mobile.data.packs.ModuleGroup
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.data.packs.ModuleIndex
import com.medos.mobile.data.packs.PackFileKind
import com.medos.mobile.data.packs.refreshing
import com.medos.mobile.rememberFilePicker
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.LocalModuleIndex
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sizeLabel
import com.medos.mobile.ui.theme.Med

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The section that owns a DB's reader, from the same registry import and grouping use. */
internal fun dbSection(db: GenericDbRef) = detectSchema(
    db.tables.map { it.name },
    db.relPath + " " + db.packId + " " + db.packTitle,
    db.schemaKind,
)?.section

/** One consistent icon + colour per main-module container, parallel to familyVisual. */
@Composable
private fun GroupIcon(kind: ModuleGroupKind, size: Dp) {
    val x = Med.extras
    val (icon, tone) = when (kind) {
        ModuleGroupKind.QUIZ_BANKS -> Icons.Rounded.Quiz to x.rose
        ModuleGroupKind.LIBRARIES -> Icons.Rounded.MenuBook to x.amber
        ModuleGroupKind.DRUGS -> Icons.Rounded.Medication to x.green
        ModuleGroupKind.TOOLS -> Icons.Rounded.Build to x.violet
        ModuleGroupKind.GLOSSARY -> Icons.Rounded.Spellcheck to x.teal
        ModuleGroupKind.REFERENCE -> Icons.Rounded.Storage to x.blue
        ModuleGroupKind.OTHER -> Icons.Rounded.Inventory2 to x.blue
        ModuleGroupKind.SEARCH_FEEDS -> Icons.Rounded.Search to x.teal
    }
    IconChip(icon, tone, size, kind.title)
}

/**
 * Modules: everything about the content on this device in one place — what is installed, what is
 * waiting to be imported, and the checks over it. The app ships no data, so this is the only way
 * content gets in. Installed packs are presented as one card per [ModuleGroup], so ten NBME forms
 * read as a single "Question Banks" module instead of a wall of near-identical rows. Search-only
 * feeds are kept out of the tiles and shown in a collapsed "Search data" disclosure.
 *
 * It reads from [ImportController] and the [moduleIndex] snapshot computed by the host; nothing
 * here touches the disk during composition. The body is a lazy [SheetList] so every card — including
 * the ones at the bottom — is reachable by scrolling the content before the sheet can resize itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesSheet(
    import: ImportController, moduleIndex: ModuleIndex, back: Boolean, onBack: () -> Unit,
    onOpenGroup: (ModuleGroup) -> Unit,
    onOpenPack: (List<InstalledPack>) -> Unit, onOpenDb: (GenericDbRef) -> Unit, onClose: () -> Unit,
) {
    val x = Med.extras
    // One shared animation clock for the Rescan icon; it only turns while the scan is running.
    val scanSpin = rememberInfiniteTransition(label = "rescan").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "rescanSpin",
    )
    // The single-file picker is the primary import action: one tap picks exactly one file, so a
    // folder full of archives can never be bulk-imported by accident.
    val pickFile = rememberFilePicker { path -> import.importPath(path) }
    val rd = LocalRepoData.current
    val status = rd.status
    val installed = import.installed
    val failed = status.tests.count { !it.passed }
    val total = status.tests.size
    val allGood = total > 0 && failed == 0
    val bytes = installed.sumOf { it.bytesOnDisk }
    val groups = moduleIndex.groups
    val hidden = moduleIndex.hidden
    val mainModuleCount = moduleIndex.mainModuleCount
    val visibleDbs = groups.flatMap { it.dbs }
    val hiddenCount = hidden.sumOf { it.count }
    // A file opened from another app is staged in app-private storage and is not in `found`, so the
    // folder-derived pending list below can be empty while an import is running or was rejected.
    // Show that state near the top with the same stable key on every recomposition.
    val activeError = import.visibleError?.let { Diagnostics.sanitizeFileName(it) }
    val activeImport = import.running || import.busy != null || activeError != null

    // A pull scans the install folder; rescan() owns its own IO coroutine and flips `scanning`
    // synchronously, so the in-flight flag only bridges the gap until that scan settles. The
    // repository reload is already driven by the identity-change invalidate inside rescan().
    var refreshInFlight by remember { mutableStateOf(false) }
    val isRefreshing = refreshing(rd.loaded, import.scanning, refreshInFlight)
    val onRefresh: () -> Unit = {
        if (canStartRefresh(rd.loaded, import.scanning, refreshInFlight)) {
            refreshInFlight = true
            import.rescan(silent = false)
        }
    }
    LaunchedEffect(refreshInFlight, import.scanning) {
        if (refreshInFlight && !import.scanning) refreshInFlight = false
    }

    // Disclosure state lives in the sheet, not in a lazy item: items are recycled as they scroll off,
    // so state declared inside one would be lost the moment the card left the viewport.
    var dbExpanded by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        SheetList {
            item(key = "header") {
                SheetHeader(
                    "Modules",
                    when {
                        mainModuleCount == 0 && hiddenCount == 0 -> "No content installed"
                        mainModuleCount == 0 -> "Search data only"
                        else -> "$mainModuleCount module${if (mainModuleCount == 1) "" else "s"} · ${sizeLabel(bytes)}"
                    },
                    onBack.takeIf { back },
                ) {
                    IconButton({ import.sheetOpen = true }) { Icon(Icons.Rounded.Terminal, "Import log") }
                    // Always reachable, even when the sheet was opened without a back arrow (e.g. from the
                    // Library). Swiping a tall sheet down is easy to miss; this is an unmistakable exit.
                    IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
                }
            }

            if (activeImport) {
                item(key = "import-active") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconChip(
                                    if (activeError != null) Icons.Rounded.Error else Icons.Rounded.Bolt,
                                    if (activeError != null) x.rose else x.teal,
                                    size = 38.dp,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        when {
                                            activeError != null -> "Import could not start"
                                            import.running -> "Import running"
                                            else -> "Import finished"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    activeError?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            TextButton({ import.sheetOpen = true }) { Text("Open import sheet") }
                        }
                    }
                }
            }

            item(key = "status") {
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
                                        mainModuleCount == 0 && hiddenCount == 0 -> "No content installed"
                                        mainModuleCount == 0 -> "Search data only"
                                        allGood -> "$mainModuleCount module${if (mainModuleCount == 1) "" else "s"} ready"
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
            }

            // ── Import ──
            item(key = "import-label") { SectionLabel("Import") }
            item(key = "import-action") {
                Button(
                    onClick = pickFile,
                    Modifier.fillMaxWidth(),
                    enabled = !import.running,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose one .zip or .db to import")
                }
            }
            item(key = "import-card") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!import.canImport) {
                            Muted("Packs are not reachable on this platform.")
                        } else {
                            Muted("Zips found here are listed below — press Import all to bring them in. Folders you already unzipped are adopted automatically on scan. External packs are normalized on import.")
                            Text(
                                import.importFolder,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilledTonalButton(
                                    onClick = { import.rescan() },
                                    enabled = !import.running && !import.scanning,
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh, null,
                                        Modifier.size(18.dp).graphicsLayer {
                                            rotationZ = if (import.scanning) scanSpin.value else 0f
                                        },
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (import.scanning) "Scanning…" else "Rescan")
                                }
                                if (import.found.isNotEmpty()) {
                                    FilledTonalButton(onClick = { import.importAll() }, enabled = !import.running) {
                                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Import all ${import.found.size} waiting")
                                    }
                                }
                            }
                            // The scan always says what it did: spinning icon + "Scanning…" while it runs,
                            // then one honest line — no new files, or how many were found. Nothing here
                            // guesses or invents content; the count is the real pending list.
                            import.scanStatus?.let { Muted(it) }
                            if (import.scanStatus == null && import.scanned && import.found.isEmpty() && !import.running) {
                                Muted("No new packs waiting.")
                            }
                        }
                    }
                }
            }

            // ── Installed, one card per main-module group (search feeds excluded) ──
            if (groups.isNotEmpty()) {
                item(key = "installed-label") { SectionLabel("Installed modules") }
                itemsIndexed(groups, key = { _, group -> group.kind.name }) { _, group ->
                    ModuleGroupCard(group, onOpen = onOpenGroup)
                }
            }

            // ── Every non-search SQLite file, including nested/unknown-schema ones ──
            // Unknown-schema DBs (e.g. a nested vendor DB with its own manifest) are listed here because
            // no content reader handles them; the detail sheet shows metadata only, never a row browser.
            if (visibleDbs.isNotEmpty()) {
                item(key = "databases") {
                    // Same disclosure shape as "Search data": collapsed by default, every row stays
                    // reachable and unchanged when opened. Nothing is filtered or deleted here.
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable { dbExpanded = !dbExpanded }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Storage, null, tint = x.blue.fg, modifier = Modifier.size(20.dp))
                                Text("Databases · ${visibleDbs.size}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                Icon(
                                    if (dbExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AnimatedVisibility(dbExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    visibleDbs.forEach { db ->
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpenDb(db) }
                                                .padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Icon(Icons.Rounded.Storage, null, tint = x.blue.fg, modifier = Modifier.size(20.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(db.fileName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Muted("${db.packTitle} · ${sizeLabel(db.bytes)} · ${db.tables.size} table${if (db.tables.size == 1) "" else "s"}")
                                            }
                                            when {
                                                db.knownSchema -> StatusBadge(
                                                    "Reader · ${dbSection(db)?.title ?: "Library"}", x.teal.fg, x.teal.bg,
                                                )
                                                dbSection(db) == ModuleGroupKind.SEARCH_FEEDS ->
                                                    StatusBadge("Search data", x.amber.fg, x.amber.bg)
                                                else -> StatusBadge("Metadata", x.amber.fg, x.amber.bg)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Search-only feeds: collapsed, informational, never standalone tiles ──
            if (hidden.isNotEmpty()) {
                item(key = "search-data") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionLabel("Search data")
                        MedCard {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                        .clickable { searchExpanded = !searchExpanded }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Rounded.Search, null, tint = x.teal.fg, modifier = Modifier.size(20.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Search data ($hiddenCount)", style = MaterialTheme.typography.labelLarge)
                                        Muted("Used by Search · tap to expand")
                                    }
                                    Icon(
                                        if (searchExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                AnimatedVisibility(searchExpanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        hidden.forEach { group ->
                                            group.dbs.forEach { db ->
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Icon(Icons.Rounded.Storage, null, tint = x.blue.fg, modifier = Modifier.size(18.dp))
                                                    Text(db.fileName, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    StatusBadge("Used by Search", x.teal.fg, x.teal.bg)
                                                }
                                            }
                                            group.packs.forEach { pack ->
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Icon(Icons.Rounded.FolderZip, null, tint = x.teal.fg, modifier = Modifier.size(18.dp))
                                                    Text(pack.title, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    StatusBadge("Used by Search", x.teal.fg, x.teal.bg)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Checks: only what failed, with a way to see everything ──
            if (status.installed) {
                item(key = "checks-label") {
                    SectionLabel(if (failed == 0) "Checks" else "Checks · $failed failed")
                }
                item(key = "checks") {
                    val shown = if (showAll) status.tests else status.tests.filter { !it.passed }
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
            }

            // ── Pending imports, deliberately last: installed content is what the user came to see. ──
            if (import.found.isNotEmpty()) {
                item(key = "pending-label") { SectionLabel("Pending import · ${import.found.size}") }
                item(key = "pending") {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            }

            item(key = "import-log") {
                TextButton({ import.sheetOpen = true }) {
                    Icon(Icons.Rounded.Terminal, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import log")
                }
            }
        }
    }

    PackRemoveConfirmation(import)
}

/**
 * The single removal confirmation, shared by the Modules list and the group drill-down. Member rows
 * only set [ImportController.removing] inside a click handler; this dialog is the sole caller of
 * [ImportController.remove]. No state is written during composition.
 */
@Composable
internal fun PackRemoveConfirmation(import: ImportController) {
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
    group: ModuleGroup,
    onOpen: (ModuleGroup) -> Unit,
) {
    val count = group.count
    MedCard {
        Row(
            // The whole card (and its chevron) drills into the group's member list. Each member then
            // opens an existing metadata-only detail sheet — never a database browser.
            Modifier.fillMaxWidth().clickable { onOpen(group) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupIcon(group.kind, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(group.kind.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted("$count ${if (count == 1) "item" else "items"} · ${sizeLabel(group.bytes)}")
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DetailStat(icon: ImageVector, label: String, value: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * The only thing a module tap opens. Every number here comes from the manifest already held in
 * memory ([InstalledPack.manifest]) plus the size on disk — nothing reads a SQLite file, so the
 * database browser's "Reading the pack…" spin (and the Back press it swallowed) is unreachable.
 */
@Composable
fun ModuleDetailsSheet(packs: List<InstalledPack>, onBack: () -> Unit, onClose: () -> Unit) {
    val x = Med.extras
    val first = packs.firstOrNull()
    if (first == null) {
        SheetList {
            item(key = "header") { SheetHeader("Module", null, onBack) { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } } }
            item(key = "missing") { Muted("This module is no longer installed.") }
            item(key = "done") { Button(onClose, Modifier.fillMaxWidth()) { Text("Done") } }
        }
        return
    }
    val family = ModuleFamily.ofPack(first.id, first.title, first.manifest.source)
    val title = if (family == null || family == ModuleFamily.OTHER)
        ModuleFamily.familyLabel(first.id, first.title, first.manifest.source, first.manifest.family)
    else family.title
    val diskBytes = packs.sumOf { it.bytesOnDisk }
    val installBytes = packs.sumOf { it.manifest.installBytes }
    val fileCount = packs.sumOf { it.manifest.entries.size }
    val dbCount = packs.sumOf { it.manifest.databasePaths.size }
    val rowCount = packs.sumOf { p -> p.manifest.tables.values.sumOf { ts -> ts.sumOf { it.rows ?: 0L } } }
    val versions = packs.map { it.manifest.version }.filter { it.isNotBlank() }.distinct()
    val generated = packs.map { it.manifest.generated }.filter { it.isNotBlank() }.distinct()
    val licences = packs.map { it.manifest.licence }.filter { it.isNotBlank() }.distinct()
    val sources = packs.map { it.manifest.source }.filter { it.isNotBlank() }.distinct()
    val types = packs.map { it.manifest.type }.filter { it.isNotBlank() }.distinct()
    val vendors = packs.map { it.manifest.vendor.ifBlank { it.manifest.source } }.filter { it.isNotBlank() }.distinct()
    val capabilities = packs.flatMap { it.manifest.capabilities }.filter { it.isNotBlank() }.distinct()
    val zipShas = packs.map { it.manifest.zipSha256 }.filter { it.isNotBlank() }.distinct()
    val installedFrom = packs.map { it.manifest.installedFrom }.filter { it.isNotBlank() }.distinct()
    val installedAt = packs.map { it.manifest.installedAt }.filter { it.isNotBlank() }.distinct()
    val warnings = packs.flatMap { p -> p.manifest.healthWarnings.map { "${p.title}: $it" } }.distinct()
    val questionCount = packs.sumOf { p ->
        p.manifest.tables.values.sumOf { ts -> ts.filter { it.name == "Questions" }.sumOf { it.rows ?: 0L } }
    }
    val provenance = packs.flatMap { it.manifest.provenance }
    val tables = packs.flatMap { p ->
        p.manifest.tables.flatMap { (file, ts) -> ts.map { t -> Triple(file, t.name, t.rows ?: 0L) } }
    }

    SheetList {
        item(key = "header") {
            SheetHeader(
                title,
                if (packs.size == 1) "Installed module · metadata only" else "${packs.size} packs in this module · metadata only",
                onBack,
            ) { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        }

        item(key = "identity") {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        FamilyIcon(family, size = 46.dp)
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Muted(sources.joinToString(" · ").ifBlank { first.manifest.id })
                        }
                        StatusBadge("Installed", x.teal.fg, x.teal.bg)
                    }
                    if (first.manifest.summary.isNotBlank()) Muted(first.manifest.summary)
                }
            }
        }

        item(key = "glance-label") { SectionLabel("At a glance") }
        item(key = "glance") {
            MedCard {
                Column(Modifier.padding(16.dp)) {
                    if (packs.size == 1) DetailStat(Icons.Rounded.Fingerprint, "Pack ID", first.id, x.teal.fg)
                    if (types.isNotEmpty()) DetailStat(Icons.Rounded.Category, "Type", types.joinToString(", "), x.blue.fg)
                    if (vendors.isNotEmpty()) DetailStat(Icons.Rounded.Business, "Vendor", vendors.joinToString(", "), x.blue.fg)
                    DetailStat(Icons.Rounded.Storage, "Size on disk", sizeLabel(diskBytes), x.teal.fg)
                    DetailStat(Icons.Rounded.DataUsage, "Install size", sizeLabel(installBytes), x.blue.fg)
                    DetailStat(Icons.Rounded.InsertDriveFile, "Files", "$fileCount", x.violet.fg)
                    DetailStat(Icons.Rounded.Storage, "Databases", "$dbCount", x.blue.fg)
                    DetailStat(Icons.Rounded.TableRows, "Rows (lines)", "$rowCount", x.green.fg)
                    if (questionCount > 0) DetailStat(Icons.Rounded.Quiz, "Questions", "$questionCount", x.green.fg)
                    if (versions.isNotEmpty()) DetailStat(Icons.Rounded.Label, "Version", versions.joinToString(", "), x.amber.fg)
                    if (capabilities.isNotEmpty()) DetailStat(Icons.Rounded.Extension, "Capabilities", capabilities.joinToString(", "), x.violet.fg)
                    if (generated.isNotEmpty()) DetailStat(Icons.Rounded.Event, "Generated", generated.joinToString(", "), x.amber.fg)
                    if (installedAt.isNotEmpty()) DetailStat(Icons.Rounded.Schedule, "Installed at", installedAt.joinToString(", "), x.amber.fg)
                    if (installedFrom.isNotEmpty()) DetailStat(Icons.Rounded.FolderOpen, "Installed from", installedFrom.joinToString(", "), x.amber.fg)
                    if (zipShas.isNotEmpty()) DetailStat(Icons.Rounded.Tag, "ZIP SHA-256", zipShas.joinToString(", ") { it.take(16) + "…" }, x.amber.fg)
                    if (licences.isNotEmpty()) DetailStat(Icons.Rounded.Gavel, "Licence", licences.joinToString(", "), x.amber.fg)
                }
            }
        }

        if (tables.isNotEmpty()) {
            item(key = "tables-label") { SectionLabel("Tables & row counts") }
            item(key = "tables") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val shown = tables.take(40)
                        shown.forEach { (file, name, rows) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (file.isNotBlank()) Muted(file.substringAfterLast('/'), Modifier)
                                }
                                Text("$rows rows", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (tables.size > shown.size) Muted("… and ${tables.size - shown.size} more tables")
                    }
                }
            }
        }

        if (warnings.isNotEmpty()) {
            item(key = "warnings-label") { SectionLabel("Health / warnings") }
            item(key = "warnings") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        warnings.forEach { w ->
                            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.WarningAmber, null, tint = x.amber.fg, modifier = Modifier.size(18.dp))
                                Muted(w)
                            }
                        }
                    }
                }
            }
        }

        if (packs.size > 1) {
            item(key = "packs-label") { SectionLabel("Packs in this module") }
            item(key = "packs") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        packs.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.FolderZip, null, tint = x.teal.fg, modifier = Modifier.size(18.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Muted("${sizeLabel(p.bytesOnDisk)} · ${p.manifest.entries.size} files")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (provenance.isNotEmpty()) {
            item(key = "sources-label") { SectionLabel("Sources") }
            item(key = "sources") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        provenance.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.source.ifBlank { "Imported" }, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                Muted("${p.files} files · ${sizeLabel(p.bytes)}")
                            }
                        }
                    }
                }
            }
        }

        item(key = "info") {
            MedCard {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Info, null, tint = x.amber.fg, modifier = Modifier.size(18.dp))
                    Muted("Metadata only. This screen never opens a database; content is read from the app's own study screens.")
                }
            }
        }

        item(key = "done") { Button(onClose, Modifier.fillMaxWidth()) { Text("Done") } }
    }
}

/**
 * Members of one main-module group. Every row opens an existing metadata-only detail sheet, so no
 * SQLite browser (and no `data:`/`table:`/`file:` route) is reachable from here.
 */
@Composable
fun ModuleGroupDetailSheet(
    import: ImportController,
    group: ModuleGroup, onBack: () -> Unit, onClose: () -> Unit,
    onOpenPack: (List<InstalledPack>) -> Unit, onOpenDb: (GenericDbRef) -> Unit,
) {
    val x = Med.extras
    SheetList {
        item(key = "header") {
            SheetHeader(
                group.kind.title,
                "${group.count} ${if (group.count == 1) "item" else "items"} · ${sizeLabel(group.bytes)} · metadata only",
                onBack,
            ) { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        }

        if (group.kind == ModuleGroupKind.SEARCH_FEEDS) {
            item(key = "feed-note") {
                MedCard {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Search, null, tint = x.teal.fg, modifier = Modifier.size(18.dp))
                        Muted("These feeds are used by Search only. They are not standalone modules and are not shown as tiles.")
                    }
                }
            }
        }

        if (group.packs.isNotEmpty()) {
            item(key = "packs-label") { SectionLabel("Packs · ${group.packs.size}") }
            item(key = "packs") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        group.packs.forEach { pack ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenPack(listOf(pack)) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.FolderZip, null, tint = x.teal.fg, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(pack.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Muted("${sizeLabel(pack.bytesOnDisk)} · ${pack.manifest.entries.size} files")
                                }
                                TextButton({ import.removing = pack }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        if (group.dbs.isNotEmpty()) {
            item(key = "dbs-label") { SectionLabel("Databases · ${group.dbs.size}") }
            item(key = "dbs") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        group.dbs.forEach { db ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenDb(db) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Storage, null, tint = x.blue.fg, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(db.fileName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Muted("${db.packTitle} · ${sizeLabel(db.bytes)} · ${db.tables.size} table${if (db.tables.size == 1) "" else "s"}")
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        item(key = "info") {
            MedCard {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Info, null, tint = x.amber.fg, modifier = Modifier.size(18.dp))
                    Muted("Metadata only. This screen never opens a database; content is read from the app's own study screens.")
                }
            }
        }

        item(key = "done") { Button(onClose, Modifier.fillMaxWidth()) { Text("Done") } }
    }
    PackRemoveConfirmation(import)
}

/**
 * Metadata-only view of one installed SQLite file (including nested/unknown-schema DBs such as a
 * vendor database with its own manifest). Everything shown comes from the repository's bounded
 * `sqlite_master` index — file name, size, table names and row counts. It intentionally opens no
 * database and exposes no `data:`/`table:`/`file:` row browser (Phase 9 invariant).
 */
@Composable
fun GenericDbDetailSheet(
    db: GenericDbRef, onBack: () -> Unit, onClose: () -> Unit,
    /** Navigates to the owning section's module card; null when no installed module owns it. */
    onOpenSection: (() -> Unit)? = null,
) {
    val x = Med.extras
    val rows = db.tables.sumOf { it.rows ?: 0L }
    val section = dbSection(db)
    val isFeed = section == ModuleGroupKind.SEARCH_FEEDS
    SheetList {
        item(key = "header") {
            SheetHeader(db.fileName, "Installed database · metadata only", onBack) {
                IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
            }
        }

        item(key = "identity") {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        IconChip(Icons.Rounded.Storage, x.blue, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(db.fileName, style = MaterialTheme.typography.titleMedium)
                            Muted(db.packTitle)
                        }
                        when {
                            db.knownSchema -> StatusBadge(
                                "Reader · ${section?.title ?: "Library"}", x.teal.fg, x.teal.bg,
                            )
                            isFeed -> StatusBadge("Search data", x.amber.fg, x.amber.bg)
                            else -> StatusBadge("Metadata only", x.amber.fg, x.amber.bg)
                        }
                    }
                }
            }
        }

        item(key = "glance-label") { SectionLabel("At a glance") }
        item(key = "glance") {
            MedCard {
                Column(Modifier.padding(16.dp)) {
                    DetailStat(Icons.Rounded.FolderZip, "Pack", db.packTitle, x.teal.fg)
                    DetailStat(Icons.Rounded.InsertDriveFile, "File", db.relPath, x.blue.fg)
                    DetailStat(Icons.Rounded.Storage, "Size", sizeLabel(db.bytes), x.teal.fg)
                    DetailStat(Icons.Rounded.TableRows, "Tables", "${db.tables.size}", x.violet.fg)
                    DetailStat(Icons.Rounded.DataUsage, "Rows (lines)", "$rows", x.green.fg)
                }
            }
        }

        item(key = "tables-label") { SectionLabel("Tables & row counts") }
        item(key = "tables") {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    db.tables.forEach { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Muted(if (t.rows == null) "—" else "${t.rows} rows")
                        }
                    }
                }
            }
        }

        item(key = "note") {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Info, null, tint = x.amber.fg, modifier = Modifier.size(18.dp))
                        Muted(
                            when {
                                db.knownSchema -> "This database matches a study reader the app already ships. Open it from ${section?.title ?: "its module"} on the Modules screen."
                                isFeed -> "Search feed. It is indexed for Search only and has no reader screen; this view is metadata only."
                                section != null -> "Recognised as ${section.title} content, but no reader handles this structure yet. This view is metadata only."
                                else -> "Metadata only. This screen never opens the database — its content is not part of the app's supported readers."
                            }
                        )
                    }
                    if (db.knownSchema && onOpenSection != null) {
                        TextButton(onOpenSection) { Text("Open ${section?.title ?: "module"}") }
                    }
                }
            }
        }

        item(key = "done") { Button(onClose, Modifier.fillMaxWidth()) { Text("Done") } }
    }
}

/**
 * Full-screen Modules destination on the phone. The same bounded, read-only module view the sheet
 * shows, wrapped as an ordinary route so Back, deep links and pinning behave like every other
 * screen. Metadata taps still open sheets on top of this route; no database is ever opened as a
 * route, so the old "can't close the database" loop stays impossible.
 */
@Composable
fun ModulesScreen(import: ImportController, onSheet: (SheetPage) -> Unit, onBack: () -> Unit) {
    // One index is built by the shell; the full-screen route must not rebuild it on every open.
    val moduleIndex = LocalModuleIndex.current
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        ModulesSheet(
            import = import, moduleIndex = moduleIndex, back = true, onBack = onBack,
            onOpenGroup = { onSheet(SheetPage.ModuleGroupDetail(it, back = false)) },
            onOpenPack = { onSheet(SheetPage.ModuleDetails(it, back = false)) },
            onOpenDb = { onSheet(SheetPage.GenericDb(it, back = false)) },
            onClose = onBack,
        )
    }
}
