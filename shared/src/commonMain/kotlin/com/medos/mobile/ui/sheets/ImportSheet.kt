package com.medos.mobile.ui.sheets

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.rememberFilePicker
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.ImportForeground
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sizeLabel
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

@Composable
fun ImportSheet(import: ImportController, onClose: () -> Unit) {
    val x = Med.extras
    val progress = import.progress
    val busy = import.busy
    val request = import.passwordRequest
    var password by remember { mutableStateOf("") }
    val pickFile = rememberFilePicker { path -> import.importPath(path) }
    LaunchedEffect(request) { password = "" }

    if (request != null) {
        AlertDialog(
            onDismissRequest = { import.cancelPassword() },
            icon = { Icon(Icons.Rounded.Lock, null) },
            title = { Text("Password-protected archive") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "$request is encrypted. Enter its password to import it. The universal PC-data "
                            + "archive can also be opened with its three internal keys, separated by spaces.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password or three keys") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = import.passwordError != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    import.passwordError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { Button(onClick = { import.submitPassword(password) }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { import.cancelPassword() }) { Text("Skip") } },
        )
    }

    SheetColumn {
        SheetHeader(
            "Import",
            when {
                busy != null -> "Importing ${import.batchDone + 1}/${import.batchTotal.coerceAtLeast(1)}"
                import.running -> "Working…"
                import.log.isEmpty() -> "Nothing imported yet"
                else -> "Oldest first (newest at the bottom) · also written to import.log"
            },
            onClose,
        )

        // An intent-opened file can be rejected before an import ever starts (staging failure, not
        // a pack, unreadable file). The same sheetOpen flag that opens this sheet raised it, so show
        // the reason inline — a raw toast/dialog vanished or raced with the sheet coming up.
        import.visibleError?.let { rawError ->
            val error = Diagnostics.sanitizeFileName(rawError)
            MedCard {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconChip(Icons.Rounded.Error, x.rose, size = 38.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Import could not start", style = MaterialTheme.typography.titleSmall)
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    IconButton(onClick = { import.dismissVisibleError() }) {
                        Icon(Icons.Rounded.Close, "Dismiss error")
                    }
                }
            }
        }

        if (import.running) {
            MedCard {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconChip(Icons.Rounded.Bolt, x.teal, size = 38.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (ImportForeground.runningInBackground) "Running in background" else "Import running",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            if (ImportForeground.runningInBackground)
                                "Progress continues in the notification."
                            else "You can close this sheet or leave the app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (import.batchTotal > 1) {
                        StatusBadge("${import.batchDone}/${import.batchTotal}", x.teal.fg, x.teal.bg)
                    }
                }
            }
        }

        if (!import.running) {
            MedCard(onClick = pickFile) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    IconChip(Icons.Rounded.FolderOpen, x.teal, size = 46.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Choose a pack or database file", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "A data .zip, a finished pack .zip, or a SQLite .db",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (busy != null) {
            ImportProgressCard(busy.name, busy.bytes, progress, import.batchDone, import.batchTotal)
        }

        if (import.results.isNotEmpty()) {
            SectionLabel("Results")
            import.results.forEach { r ->
                val family = ModuleFamily.entries.firstOrNull { it.id == r.packId }
                val msg = r.message.lowercase()
                val isSkip = msg.contains("skipped")
                val isUpdate = msg.startsWith("updated")
                val icon = when {
                    !r.ok -> Icons.Rounded.Error
                    isSkip -> Icons.Rounded.CheckCircle
                    isUpdate -> Icons.Rounded.SystemUpdateAlt
                    else -> Icons.Rounded.CheckCircle
                }
                val tint = when {
                    !r.ok -> x.rose
                    isSkip -> x.blue
                    isUpdate -> x.violet
                    else -> x.green
                }
                val label = when {
                    !r.ok -> "Failed"
                    isSkip -> "Skipped"
                    isUpdate -> "Updated"
                    else -> "Installed"
                }
                MedCard {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconChip(icon, tint, size = 38.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(family?.title ?: r.packId.ifBlank { "Import" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                StatusBadge(label, tint.fg, tint.bg)
                            }
                            Text(
                                r.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            // Post-import trust: what the repository actually sees, not the zip's claim.
                            r.report?.let { report ->
                                if (report.summary.isNotBlank()) {
                                    Text(report.summary, style = MaterialTheme.typography.labelSmall, color = x.teal.fg)
                                }
                                if (report.hasWarnings) {
                                    Text(
                                        report.warnings.joinToString(" · ").ifBlank { "${report.missingMedia} images missing from this pack" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = x.amber.fg,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (import.log.isNotEmpty()) {
                val clipboard = LocalClipboardManager.current
                val scope = rememberCoroutineScope()
                var copiedAll by remember { mutableStateOf(false) }
                TextButton(onClick = {
                    val all = import.logsAsText()
                    if (all.isBlank()) return@TextButton
                    clipboard.setText(AnnotatedString(all))
                    copiedAll = true
                    scope.launch { delay(1200); copiedAll = false }
                }) { Text(if (copiedAll) "Copied" else "Copy all") }
            }
        }
        MedCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (import.log.isEmpty()) {
                    Text(
                        "Nothing yet. Drop a pack .zip or a .db file in ${import.importFolder} and import it from Modules.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CopyableLogLines(import.log.asReversed().takeLast(120))
            }
        }

        if (!import.running) {
            Button(onClose, Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}

/** Long-press any log line to copy exactly that line — the same gesture the app-wide Logs use. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CopyableLogLines(lines: List<String>) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copiedIndex by remember { mutableStateOf(-1) }
    lines.forEachIndexed { index, line ->
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = {
                clipboard.setText(AnnotatedString(line))
                copiedIndex = index
                scope.launch { delay(1200); if (copiedIndex == index) copiedIndex = -1 }
            }).padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                line,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (copiedIndex == index) Text("Copied", style = MaterialTheme.typography.labelSmall, color = Med.extras.green.fg)
        }
    }
}

@Composable
private fun ImportProgressCard(name: String, bytes: Long, progress: com.medos.mobile.data.packs.ImportProgress?, batchDone: Int, batchTotal: Int) {
    val x = Med.extras
    val rawFrac = progress?.let { pr ->
        when {
            pr.totalFiles > 0 -> (pr.doneFiles.toFloat() / pr.totalFiles).coerceIn(0f, 1f)
            pr.totalBytes > 0 -> (pr.doneBytes.toFloat() / pr.totalBytes).coerceIn(0f, 1f)
            else -> 0f
        }
    } ?: 0f
    val frac by animateFloatAsState(targetValue = rawFrac, animationSpec = tween(350), label = "import-progress")
    val mark = remember(name) { TimeSource.Monotonic.markNow() }
    var lastBytes by remember(name) { mutableStateOf(0L) }
    var lastMark by remember(name) { mutableStateOf(mark) }
    var speedBps by remember(name) { mutableStateOf(0L) }
    val doneBytes = progress?.doneBytes ?: 0L
    LaunchedEffect(doneBytes) {
        if (doneBytes > lastBytes) {
            val now = TimeSource.Monotonic.markNow()
            val dt = (now - lastMark).inWholeMilliseconds.coerceAtLeast(1)
            val db = doneBytes - lastBytes
            speedBps = (db * 1000L / dt)
            lastBytes = doneBytes
            lastMark = now
        }
    }

    MedCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconChip(Icons.Rounded.InstallMobile, x.violet, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val stage = progress?.stage?.replaceFirstChar { it.uppercase() } ?: "Starting"
                    Text(
                        "$stage…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "${(frac * 100).toInt()}%",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = x.teal.fg,
                )
            }

            LinearProgressIndicator(
                progress = { frac },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                trackColor = x.teal.bg,
                color = x.teal.fg,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildString {
                        val pr = progress
                        if (pr != null && pr.totalBytes > 0) {
                            append(sizeLabel(pr.doneBytes)); append(" / "); append(sizeLabel(pr.totalBytes))
                        } else {
                            append(sizeLabel(bytes))
                        }
                        if (pr != null && pr.totalFiles > 0) {
                            append(" · "); append(pr.doneFiles); append("/"); append(pr.totalFiles); append(" files")
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (speedBps > 0) {
                    val remaining = ((progress?.totalBytes ?: 0L) - (progress?.doneBytes ?: 0L)).coerceAtLeast(0)
                    val eta = if (remaining > 0) remaining / speedBps else 0L
                    Text(
                        buildString {
                            append(sizeLabel(speedBps)); append("/s")
                            if (eta > 0) { append(" · "); append(eta); append("s left") }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (batchTotal > 1) {
                Text(
                    "Batch: ${batchDone + 1} of $batchTotal",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
