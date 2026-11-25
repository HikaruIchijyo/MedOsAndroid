package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.PackEntryKind
import com.medos.mobile.data.packEntryKind
import com.medos.mobile.discoverModelFiles
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.ui.LocalModuleIndex
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.SearchField
import com.medos.mobile.ui.components.listPadding
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A More-section destination for installed tool/model content. It is deliberately **metadata only**:
 * a list of the asset/model entries inside installed TOOLS packs plus any generic DB classified
 * TOOLS, showing name, type, size and the pack it came from. Nothing is invented, there is no
 * generic SQLite/file browser, and only real, openable routes are used — a `.glb` row opens the
 * existing in-app viewer via `glb:`, every other row is informational.
 */
@Composable
fun ToolsScreen(onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val packs = LocalPacks.current
    val rd = LocalRepoData.current
    val moduleIndex = LocalModuleIndex.current
    val x = Med.extras
    var rows by remember { mutableStateOf<List<ToolRow>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(packs, rd.genericDbIndex) {
        val found = withContext(Dispatchers.IO) {
            val out = ArrayList<ToolRow>()
            val store = packs?.store
            // Use the shared index: store.installed() re-read every manifest on each Tools visit.
            val group = moduleIndex.groups.firstOrNull { it.kind == ModuleGroupKind.TOOLS }
            group?.packs?.forEach { pack ->
                pack.manifest.entries.forEach { entry ->
                    val kind = packEntryKind(entry.path)
                    // v3 manifests list the archive path (files/…); the installed file drops that
                    // prefix. Try both so a model row opens the real file on disk.
                    val abs = store?.file(pack.id, entry.path)
                        ?: store?.file(pack.id, entry.path.removePrefix("files/"))
                    out += ToolRow(
                        name = entry.path.substringAfterLast('/'),
                        kind = kind,
                        bytes = entry.bytes,
                        pack = pack.title,
                        path = abs.orEmpty(),
                    )
                }
            }
            group?.dbs?.forEach { db ->
                out += ToolRow(
                    name = db.fileName,
                    kind = PackEntryKind.Database,
                    bytes = db.bytes,
                    pack = db.packTitle,
                    path = "",
                )
            }
            // Anatomy 3D has no tile of its own: fold its real loose-model discovery into Tools as
            // a labelled section. Only files that exist on the device are listed; the same glb:
            // viewer route opens them, and the anatomy3d deep link stays intact.
            val modelRoot = packs?.importFolder?.trimEnd('/').orEmpty()
            if (modelRoot.isNotBlank()) {
                discoverModelFiles(modelRoot)
                    .filter { "/packs/" !in it.path }
                    .forEach { m ->
                        out += ToolRow(
                            name = m.name,
                            kind = PackEntryKind.Model,
                            bytes = m.bytes,
                            pack = m.source,
                            path = m.path,
                        )
                    }
            }
            out.distinctBy { it.path.ifBlank { "${it.pack}/${it.name}" } }
                .sortedWith(compareBy({ it.name.lowercase() }, { it.pack }))
        }
        rows = found
    }

    val shown = remember(rows, query) {
        val q = query.trim()
        if (q.isBlank()) rows else rows.filter {
            it.name.contains(q, true) || it.pack.contains(q, true) || it.kindLabel.contains(q, true)
        }
    }
    // Models get their own labelled section (the old Anatomy 3D tile); everything else stays a
    // metadata-only asset row. A null row is a section header.
    val listed = remember(shown) {
        val out = ArrayList<Pair<String?, ToolRow?>>()
        val models = shown.filter { it.kind == PackEntryKind.Model && it.path.isNotBlank() }
        val assets = shown.filter { it !in models }
        if (models.isNotEmpty()) {
            out += "3D models · ${models.size}" to null
            models.forEach { out += null to it }
        }
        if (assets.isNotEmpty()) {
            out += "Assets · ${assets.size}" to null
            assets.forEach { out += null to it }
        }
        out
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                "Tools",
                "${rows.size} item${if (rows.size == 1) "" else "s"} · ${sizeText(rows.sumOf { it.bytes })}",
                onBack,
            )
        }
        if (rows.isNotEmpty()) item { SearchField(query, { query = it }, "Search tool assets") }
        item {
            Text(
                "Assets and models from installed tool packs, listed with their type, size and source pack. "
                + "3D models open in the app; other files are shown as metadata only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (rows.isEmpty()) {
            item {
                MedCard {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No tool assets found", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Import a tool or model pack in Settings › Modules. Its assets and models are listed here automatically.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            if (listed.isEmpty()) {
                item { Text("No asset matches “$query”.", style = MaterialTheme.typography.bodyMedium) }
            } else {
                items(listed, key = { it.second?.path?.ifBlank { "${it.second?.pack}/${it.second?.name}" } ?: "header:${it.first}" }) { (header, row) ->
                    if (row == null) {
                        if (header != null) SectionLabel(header)
                    } else {
                        val model = row.kind == PackEntryKind.Model && row.path.isNotBlank()
                        MedCard(onClick = if (model) {{ onOpen("glb:${row.name}|${row.path}") }} else null) {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(
                                    if (model) Icons.Rounded.ViewInAr
                                    else if (row.kind == PackEntryKind.Database) Icons.Rounded.Build
                                    else Icons.Rounded.InsertDriveFile,
                                    null,
                                    tint = x.blue.fg,
                                    modifier = Modifier.size(28.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(row.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                    Text(
                                        listOf(row.kindLabel, sizeText(row.bytes), row.pack).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One metadata row. [path] is non-blank only when there is a real file to open (models). */
private data class ToolRow(
    val name: String,
    val kind: PackEntryKind,
    val bytes: Long,
    val pack: String,
    val path: String,
) {
    val kindLabel: String get() = when (kind) {
        PackEntryKind.Model -> "3D model"
        PackEntryKind.Database -> "Database"
        PackEntryKind.Image -> "Image"
        PackEntryKind.Pdf -> "PDF"
        PackEntryKind.Epub -> "EPUB"
        PackEntryKind.Audio -> "Audio"
        PackEntryKind.Video -> "Video"
        PackEntryKind.Text -> "Text"
        PackEntryKind.Data -> "Data"
        PackEntryKind.Archive -> "Archive"
        PackEntryKind.Other -> "File"
    }
}
