package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.Module
import com.medos.mobile.data.fmt
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med

private fun formatSize(mb: Double) = if (mb >= 1024) "${(mb / 1024).fmt(2)} GB" else "${mb.fmt(0)} MB"

@Composable
fun ModulesSheet(modules: List<Module>, back: Boolean, onBack: () -> Unit, onInstall: (Module) -> Unit, onRemove: (Module) -> Unit, onRefresh: () -> Unit = {}) {
    val installed = modules.filter { it.installed }
    val used = installed.sumOf { it.sizeMb.toDouble() }
    val total = modules.sumOf { it.sizeMb.toDouble() }
    SheetColumn {
        SheetHeader("Modules", "${installed.size} of ${modules.size} installed · ${formatSize(used)}", onBack.takeIf { back }) {
            IconButton(onRefresh) { Icon(Icons.Rounded.Refresh, "Check for updates") }
        }
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Installed content", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("${formatSize(used)} of ${formatSize(total)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LinearProgressIndicator(
                    progress = { (used / total).toFloat() }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
                )
            }
        }
        FilledTonalButton({ /* TODO pick .zip */ }, Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.large) {
            Icon(Icons.Rounded.FileUpload, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Import content pack (.zip)")
        }
        modules.forEach { m -> ModuleCard(m, onInstall, onRemove) }
    }
}

@Composable
private fun ModuleCard(m: Module, onInstall: (Module) -> Unit, onRemove: (Module) -> Unit) {
    val x = Med.extras
    MedCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (m.installed) StatusBadge("Ready", x.teal.fg, x.teal.bg)
                else StatusBadge("Not installed", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
            }
            Text(m.desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(listOfNotNull("${m.sizeMb.toDouble().fmt(1)} MB", m.meta).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (m.installed) {
                    m.primaryAction?.let { OutlinedButton({ /* TODO */ }) { Text(it) } }
                    TextButton({ onRemove(m) }) { Text("Remove", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else FilledTonalButton({ onInstall(m) }) { Text("Install") }
            }
        }
    }
}
