package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.AppData
import com.medos.mobile.data.PackEntryKind
import com.medos.mobile.readTextFile
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.components.LongPressText
import com.medos.mobile.ui.components.MedCard
import com.medos.mobile.ui.components.ScreenHeader
import com.medos.mobile.ui.components.SearchField
import com.medos.mobile.ui.components.SectionLabel
import com.medos.mobile.ui.components.listPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private data class AnatomyModel(val name: String, val path: String, val bytes: Long)
private data class AnatomyState(val definitions: List<Pair<String, String>>, val models: List<AnatomyModel>)

/**
 * The 3D anatomy pack is real content on the device: a JSON atlas of named structures and a set of
 * GLB models. Both are shown in-app: the atlas is searchable text, and each GLB is parsed and drawn
 * by our own Canvas viewer (no WebView, no network, no dependency on an external 3D app). A secondary
 * "Open externally" action keeps a native glTF viewer as an option. Nothing is shown unless the pack
 * is actually installed.
 */
@Composable
fun AnatomyScreen(data: AppData, onBack: () -> Unit, onOpenModel: (String) -> Unit) {
    val packs = LocalPacks.current
    val x = com.medos.mobile.ui.theme.Med.extras
    val json = remember { Json { ignoreUnknownKeys = true } }
    var state by remember { mutableStateOf<AnatomyState?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val openModel = rememberFileOpener()

    LaunchedEffect(packs) {
        val store = packs?.store ?: return@LaunchedEffect
        state = withContext(Dispatchers.IO) {
            val installed = store.installed()
            val pack = installed.firstOrNull { p ->
                p.id.contains("anatom", true) || p.title.contains("anatom", true) ||
                    p.manifest.entries.any { it.path.endsWith(".glb", true) }
            } ?: return@withContext null

            val defs = runCatching {
                store.file(pack.id, "app/public/anatomy_defs.json")
                    ?.let { readTextFile(it) }
                    ?.let { json.decodeFromString<Map<String, String>>(it) }
            }.getOrNull()

            val models = pack.manifest.entries
                .filter { it.path.endsWith(".glb", true) || it.path.endsWith(".gltf", true) }
                .mapNotNull { e ->
                    store.file(pack.id, e.path)?.let { AnatomyModel(e.path.substringAfterLast('/'), it, e.bytes) }
                }
                .sortedBy { it.name.lowercase() }

            AnatomyState(
                definitions = defs?.toList()
                    ?.sortedBy { it.first.lowercase() }
                    ?: emptyList(),
                models = models,
            )
        }
    }

    val shown = remember(state, query) {
        val q = query.trim()
        if (q.isBlank()) state?.definitions.orEmpty()
        else state?.definitions.orEmpty().filter { it.first.contains(q, true) || it.second.contains(q, true) }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = listPadding(main = false),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("Anatomy", "3D models and the anatomy atlas", onBack) }
        if (state == null) {
            item {
                MedCard {
                    Text(
                        "The Anatomy pack is not installed. Copy anatomy.zip into the MedOs folder, then import it in Settings › Modules to see the models and atlas.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            val s = state!!
            item { SectionLabel("3D models") }
            if (s.models.isEmpty()) {
                item { Text("No GLB models are listed in this pack.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(s.models, key = { it.path }) { m ->
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.ViewInAr, null, tint = x.violet.fg)
                                Column(Modifier.weight(1f)) {
                                    Text(m.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(sizeText(m.bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                // The router opens GLBs through the glb:<name>|<absolute path> route.
                                // Passing a bare path matched no route and left a blank screen.
                                Button(onClick = { onOpenModel("glb:${m.name}|${m.path}") }) {
                                    Text("View in app")
                                }
                                androidx.compose.material3.TextButton(onClick = { openModel(m.path) }) {
                                    Text("Open externally")
                                }
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Models are drawn in-app from the GLB file. Drag to rotate and pinch to zoom; “Open externally” uses a native glTF viewer if you have one.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { SectionLabel("Anatomy atlas · ${s.definitions.size} structures") }
            item { SearchField(query, { query = it }, "Search ${s.definitions.size} structures") }
            if (shown.isEmpty()) {
                item { Text("No structure matches “${query.trim()}”.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(shown, key = { it.first }) { (term, definition) ->
                    MedCard {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LongPressText(term, style = MaterialTheme.typography.titleSmall.copy(color = x.violet.fg), source = "Anatomy: $term")
                            LongPressText(definition, style = MaterialTheme.typography.bodyMedium, source = "Anatomy: $term")
                        }
                    }
                }
            }
        }
    }
}
