package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.ContentManager
import com.example.myapplication.data.SyncManager
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.MedCyan
import com.example.myapplication.ui.theme.MedGreen
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedRed
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(modifier: Modifier = Modifier) {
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

    Column(modifier.fillMaxSize().background(appBg)) {
        TopAppBar(
            windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
            title = { Text("Manage Storage", color = MedTeal, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            actions = {
                IconButton(onClick = { refresh() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = MedTeal)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = appSurface),
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("Keep only what you need", color = appOnBg, fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "MedOS content on this device: ${ContentManager.humanSize(used)}  ·  " +
                                "${ContentManager.humanSize(free)} free",
                            color = appTextSecondary, fontSize = 13.sp,
                        )
                    }
                }
            }

            item {
                Text("On this device", color = appOnBg, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            if (inventory.isEmpty()) {
                item { Text("No managed content found.", color = appTextSecondary, fontSize = 13.sp) }
            }
            items(inventory) { g ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = appSurface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(g.label, color = appOnSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "${ContentManager.humanSize(g.sizeBytes)} · ${g.kind}",
                                color = appTextSecondary, fontSize = 11.sp,
                            )
                        }
                        IconButton(onClick = { confirmDelete = g }) {
                            Icon(Icons.Default.Delete, contentDescription = "Offload ${g.label}", tint = MedRed)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Download from desktop", color = appOnBg, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { if (!finding) findDesktop() }, enabled = !finding) {
                        if (finding) CircularProgressIndicator(color = MedTeal, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        else Text("Find desktop", color = MedTeal, fontWeight = FontWeight.Bold)
                    }
                }
                status?.let { Text(it, color = appTextSecondary, fontSize = 12.sp) }
            }

            items(remoteBooks) { b ->
                val onDevice = remember(b.path) { ContentManager.isBookOnDevice(context, b.path) }
                val progress = downloads[b.path]
                Card(
                    colors = CardDefaults.cardColors(containerColor = appSurface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(b.title, color = appOnSurface, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2)
                                Text(
                                    "${if (b.folder.isNotBlank()) b.folder + " · " else ""}${ContentManager.humanSize(b.sizeBytes)}",
                                    color = appTextSecondary, fontSize = 11.sp,
                                )
                            }
                            when {
                                onDevice && progress == null -> Text("On device", color = MedGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                progress != null && progress < 1f -> Text("${(progress * 100).toInt()}%", color = MedOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                progress != null -> Text("Done", color = MedGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                else -> IconButton(onClick = {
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
                                    Icon(Icons.Default.CloudDownload, contentDescription = "Download ${b.title}", tint = MedCyan)
                                }
                            }
                        }
                        if (progress != null && progress < 1f) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = MedOrange)
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = appSurfaceVariant,
            title = { Text("Offload ${g.label}?", color = appOnBg) },
            text = {
                Text(
                    "This removes ${ContentManager.humanSize(g.sizeBytes)} from this device. " +
                        if (g.kind == "books")
                            "You can download it again from your desktop on the same Wi-Fi."
                        else
                            "This cannot be re-downloaded over Wi-Fi — restoring it means importing the full data bundle again.",
                    color = appTextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = g
                    confirmDelete = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { ContentManager.delete(context, target.key) }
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
