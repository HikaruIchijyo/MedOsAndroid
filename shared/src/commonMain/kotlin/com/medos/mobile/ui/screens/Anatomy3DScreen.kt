package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.AppData
import com.medos.mobile.data.LogLevel
import com.medos.mobile.data.LibraryFile
import com.medos.mobile.discoverModelFiles
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SearchField
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.listPadding
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A More-section module that lists every 3D model actually present on the device.
 *
 * Models come from two real places: GLB/glTF entries inside installed packs, and loose model files
 * the user copied under the MedOs folder. Nothing is invented or downloaded by the app. Opening a
 * row uses the same in-app glTF parser and Canvas viewer as the Anatomy atlas.
 */
@Composable
fun Anatomy3DScreen(data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val packs = LocalPacks.current
    val x = Med.extras
    var models by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(packs, packs?.importFolder) {
        val found = withContext(Dispatchers.IO) {
            val out = LinkedHashMap<String, LibraryFile>()
            val store = packs?.store
            store?.installed()?.forEach { p ->
                p.manifest.entries
                    .filter { it.path.endsWith(".glb", true) || it.path.endsWith(".gltf", true) }
                    .forEach { e ->
                        val abs = store.file(p.id, e.path)
                        if (abs != null) {
                            out[abs] = LibraryFile(abs, e.path.substringAfterLast('/'), e.bytes, com.medos.mobile.data.PackEntryKind.Model, p.title)
                        }
                    }
            }
            val root = packs?.importFolder?.trimEnd('/').orEmpty()
            if (root.isNotBlank()) {
                discoverModelFiles(root)
                    .filter { "/packs/" !in it.path }
                    .forEach { out[it.path] = it }
            }
            out.values.sortedWith(compareBy({ it.name.lowercase() }, { it.source }))
        }
        models = found
        data.log(LogLevel.Info, "Anatomy 3D", "Opened · ${found.size} 3D model file(s) on this device")
    }

    val shown = remember(models, query) {
        val q = query.trim()
        if (q.isBlank()) models else models.filter {
            it.name.contains(q, true) || it.source.contains(q, true) || it.path.contains(q, true)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                "Anatomy 3D",
                "${models.size} model${if (models.size == 1) "" else "s"} · ${sizeText(models.sumOf { it.bytes })}",
                onBack,
            )
        }
        if (models.isNotEmpty()) {
            item { SearchField(query, { query = it }, "Search 3D models") }
        }
        item {
            Text(
                "Every GLB and glTF file installed on this device. Models are parsed and drawn in the app — no WebView, network or external viewer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (models.isEmpty()) {
            item {
                MedCard {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No 3D models found", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Copy .glb files into the MedOs folder, or install the Anatomy pack in Settings › Modules. Models are listed here automatically.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            item { SectionLabel("Models · ${shown.size}") }
            if (shown.isEmpty()) {
                item { Text("No model matches “$query”.", style = MaterialTheme.typography.bodyMedium) }
            } else {
                items(shown, key = { it.path }) { model ->
                    MedCard(onClick = { onOpen("glb:${model.name}|${model.path}") }) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            androidx.compose.foundation.layout.Box(
                                Modifier.size(46.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.ViewInAr, null, tint = x.blue.fg)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(model.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                Text(
                                    listOf(model.source.ifBlank { "On this device" }, sizeText(model.bytes)).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}
