package com.example.myapplication.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.ContentManager
import com.example.myapplication.data.SyncManager
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appCard
import com.example.myapplication.ui.theme.appCardInset
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary
import com.example.myapplication.ui.theme.MedCyan
import com.example.myapplication.ui.theme.MedGreen
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedRed
import com.example.myapplication.ui.theme.MedTeal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where a module's bytes live, for the Modules grouping and the Logs summary. */
internal enum class ModuleSource(val label: String) {
    Bundled("Bundled"),
    External("External storage"),
    Imported("Imported"),
}

/**
 * Classify a [ContentManager.Group] without new install bookkeeping.
 *
 * App-internal storage is the bundled data root; the external files data root holds content put
 * there from a desktop. A validated manifest pack under the external root arrived through the
 * in-app `.zip` importer, while legacy qbank folders and known module folders are treated as
 * external content.
 */
internal fun moduleSource(context: Context, group: ContentManager.Group): ModuleSource {
    val root = group.rootPath?.let(::File) ?: return ModuleSource.Bundled
    val internalData = File(context.filesDir, "data")
    val externalData = context.getExternalFilesDir(null)?.let { File(it, "data") }
    return when {
        sameFile(root, internalData) -> ModuleSource.Bundled
        externalData != null && sameFile(root, externalData) ->
            if (group.kind == "qbank-pack" || group.kind == "library-pack" || group.kind == "pack") {
                ModuleSource.Imported
            } else {
                ModuleSource.External
            }
        else -> ModuleSource.External
    }
}

private fun sameFile(a: File, b: File): Boolean =
    a.absolutePath == b.absolutePath ||
        runCatching { a.canonicalPath == b.canonicalPath }.getOrDefault(false)

/** Everything installed on the device, across every data root, plus desktop book downloads. */
@Composable
fun StorageScreen(
    onBack: () -> Unit,
    onOpenLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var inventory by remember { mutableStateOf<List<ContentManager.Group>>(emptyList()) }
    var free by remember { mutableStateOf(0L) }
    var used by remember { mutableStateOf(0L) }
    var confirmDelete by remember { mutableStateOf<ContentManager.Group?>(null) }

    var peer by remember { mutableStateOf<SyncManager.Peer?>(null) }
    var finding by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var remoteBooks by remember { mutableStateOf<List<ContentManager.RemoteBook>>(emptyList()) }
    val downloads = remember { mutableStateMapOf<String, Float>() }

    fun refresh() {
        scope.launch {
            val inv = withContext(Dispatchers.IO) { ContentManager.inventory(context) }
            val f = withContext(Dispatchers.IO) { ContentManager.freeBytes(context) }
            inventory = inv; used = inv.sumOf { it.sizeBytes }; free = f
        }
    }
    LaunchedEffect(Unit) { refresh() }

    fun findDesktop() {
        finding = true; status = "Searching for a MedOS desktop…"
        scope.launch {
            val peers = withContext(Dispatchers.IO) { SyncManager.discover(context, 5000) }
            val p = peers.firstOrNull()
            peer = p
            if (p == null) {
                status = "No MedOS desktop found on this Wi-Fi"
            } else {
                val books = withContext(Dispatchers.IO) { ContentManager.fetchRemoteBooks(p) }
                remoteBooks = books
                status = "${p.name}: ${books.size} books available"
            }
            finding = false
        }
    }

    val sections = remember(inventory) {
        inventory.groupBy { moduleSource(context, it) }
    }

    Column(modifier.fillMaxSize().background(appBg)) {
        MedosScreenHeader(
            title = "Modules",
            subtitle = "Installed packs and content",
            onBack = onBack,
            actions = {
                IconButton(
                    onClick = { refresh() },
                    modifier = Modifier.testTag("modules-refresh"),
                ) {
                    Icon(
                        imageVector = medosIcon(MedosIcon.Refresh, AppSettings.iconStyle),
                        contentDescription = "Refresh",
                        tint = MedTeal,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("modules-list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MedosCard {
                    Text("Keep only what you need", color = appOnSurface, fontWeight = FontWeight.Black, fontSize = 18.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "MedOS content on this device: ${ContentManager.humanSize(used)}  ·  " +
                            "${ContentManager.humanSize(free)} free",
                        color = appTextSecondary, fontSize = 13.sp,
                    )
                }
            }

            if (inventory.isEmpty()) {
                item { Text("No managed content found.", color = appTextSecondary, fontSize = 13.sp) }
            }

            ModuleSource.values().forEach { source ->
                val groups = sections[source].orEmpty()
                if (groups.isEmpty()) return@forEach
                item(key = "section-${source.name}") {
                    ModuleSourceSection(
                        source = source,
                        groups = groups,
                        onOffload = { confirmDelete = it },
                    )
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Download from desktop",
                        color = appOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { if (!finding) findDesktop() }, enabled = !finding) {
                        if (finding) CircularProgressIndicator(color = MedTeal, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        else Text("Find desktop", color = MedTeal, fontWeight = FontWeight.Bold)
                    }
                }
                status?.let { Text(it, color = appTextSecondary, fontSize = 12.sp) }
            }

            items(remoteBooks, key = { "book-" + it.path }) { b ->
                val onDevice = remember(b.path) { ContentManager.isBookOnDevice(context, b.path) }
                val progress = downloads[b.path]
                val subtitle = "${if (b.folder.isNotBlank()) b.folder + " · " else ""}${ContentManager.humanSize(b.sizeBytes)}"
                MedosCardRow(
                    title = b.title,
                    subtitle = subtitle,
                    icon = medosIcon(MedosIcon.Book, AppSettings.iconStyle),
                    trailing = {
                        when {
                            onDevice && progress == null -> StatusChip("Installed", MedGreen)
                            progress != null && progress < 1f -> StatusChip("${(progress * 100).toInt()}%", MedOrange)
                            progress != null -> StatusChip("Installed", MedGreen)
                            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip("Available", MedCyan)
                                IconButton(onClick = {
                                    val p = peer ?: return@IconButton
                                    downloads[b.path] = 0f
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            ContentManager.downloadBook(context, p, b.path) { downloads[b.path] = it }
                                        }
                                        downloads[b.path] = if (ok) 1f else 0f
                                        if (!ok) { downloads.remove(b.path); status = "Download failed: ${b.title}" }
                                        else refresh()
                                    }
                                }) {
                                    Icon(
                                        imageVector = medosIcon(MedosIcon.CloudUpload, AppSettings.iconStyle),
                                        contentDescription = "Download ${b.title}",
                                        tint = MedCyan,
                                    )
                                }
                            }
                        }
                    },
                ) {
                    if (progress != null && progress < 1f) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = MedOrange)
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                MedosCardRow(
                    title = "View logs",
                    subtitle = "Recent app logs for troubleshooting",
                    icon = medosIcon(MedosIcon.Logs, AppSettings.iconStyle),
                    onClick = onOpenLogs,
                    testTag = "modules-open-logs",
                    trailing = {
                        Icon(
                            imageVector = medosIcon(MedosIcon.ChevronRight, AppSettings.iconStyle),
                            contentDescription = null,
                            tint = appTextSecondary,
                        )
                    },
                )
            }
        }
    }

    confirmDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = appCard,
            title = { Text("Offload ${g.label}?", color = appOnSurface) },
            text = {
                Text(
                    "This removes ${ContentManager.humanSize(g.sizeBytes)} from this device. " + when (g.kind) {
                        "books" -> "You can download it again from your desktop on the same Wi-Fi."
                        "qbank-pack" -> "This pack was imported from a device file; re-import it to restore it."
                        else -> "This cannot be re-downloaded over Wi-Fi — restoring it means importing the full data bundle again."
                    },
                    color = appTextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = g
                    confirmDelete = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { ContentManager.delete(context, target) }
                        if (ok) refresh()
                    }
                }) { Text("Offload", color = MedRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = appTextSecondary) }
            },
        )
    }
}

@Composable
private fun ModuleSourceSection(
    source: ModuleSource,
    groups: List<ContentManager.Group>,
    onOffload: (ContentManager.Group) -> Unit,
) {
    var expanded by rememberSaveable(source.name) { mutableStateOf(true) }
    val iconStyle = AppSettings.iconStyle
    val icon = when (source) {
        ModuleSource.Bundled -> MedosIcon.Database
        ModuleSource.External -> MedosIcon.HardDrive
        ModuleSource.Imported -> MedosIcon.Upload
    }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "modules-${source.name}")
    MedosCard(testTag = "modules-section-${source.name.lowercase()}") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = medosIcon(icon, iconStyle),
                contentDescription = null,
                tint = MedTeal,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(source.label, color = appOnSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "${groups.size} module${if (groups.size == 1) "" else "s"} loaded · " +
                        ContentManager.humanSize(groups.sumOf { it.sizeBytes }),
                    color = appTextSecondary,
                    fontSize = 12.sp,
                )
            }
            Icon(
                imageVector = medosIcon(MedosIcon.Expand, iconStyle),
                contentDescription = if (expanded) "Collapse ${source.label}" else "Expand ${source.label}",
                tint = appTextSecondary,
                modifier = Modifier.rotate(rotation),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                groups.forEach { group ->
                    ModuleRow(group = group, onOffload = { onOffload(group) })
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(group: ContentManager.Group, onOffload: () -> Unit) {
    val iconStyle = AppSettings.iconStyle
    val icon = when {
        group.kind.startsWith("qbank") -> MedosIcon.Qbank
        group.kind == "books" -> MedosIcon.Library
        group.kind == "module" -> MedosIcon.Modules
        else -> MedosIcon.Database
    }
    val subtitle = buildString {
        append(ContentManager.humanSize(group.sizeBytes))
        append(" · ")
        append(kindLabel(group.kind))
        if (group.key != group.label) {
            append(" · ")
            append(group.key)
        }
    }
    Surface(
        color = appCardInset,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("modules-row-${group.key}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = medosIcon(icon, iconStyle),
                contentDescription = null,
                tint = MedTeal,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(group.label, color = appOnSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(subtitle, color = appTextSecondary, fontSize = 12.sp)
            }
            StatusChip("Installed", MedGreen)
            IconButton(
                onClick = onOffload,
                modifier = Modifier.testTag("modules-offload-${group.key}"),
            ) {
                Icon(
                    imageVector = medosIcon(MedosIcon.Trash, iconStyle),
                    contentDescription = "Offload ${group.label}",
                    tint = MedRed,
                )
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, color: Color) {
    Surface(color = appCardInset, shape = RoundedCornerShape(10.dp)) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

private fun kindLabel(kind: String): String = when (kind) {
    "qbank" -> "QBank"
    "qbank-pack" -> "QBank pack"
    "library-pack" -> "Library pack"
    "pack" -> "Pack"
    "books" -> "Books"
    "module" -> "Module"
    else -> kind
}
