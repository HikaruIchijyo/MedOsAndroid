package com.medos.mobile.ui.sheets

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.medos.mobile.data.LogEntry
import com.medos.mobile.data.LogLevel
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable
fun LogLevel.tone(): Tone = Med.extras.let { when (this) { LogLevel.Info -> it.blue; LogLevel.Warn -> it.amber; LogLevel.Error -> it.rose } }

@Composable
fun LogsSheet(logs: List<LogEntry>, back: Boolean, onBack: () -> Unit, onClear: () -> Unit, onCopy: () -> Unit = {}) {
    var filter by remember { mutableStateOf<LogLevel?>(null) }
    // Callers pass displayLogs(): oldest first, newest at the bottom. Filtering keeps that order.
    val shown = logs.filter { filter == null || it.level == filter }
    val listState = rememberLazyListState()
    FollowLatestLogs(listState, shown.size, shown.lastOrNull())
    SheetList(state = listState) {
        item { SheetHeader("Logs", "${logs.size} events", onBack.takeIf { back }) {
            IconButton(onCopy, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.ContentCopy, "Copy logs") }
            IconButton(onClear, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.DeleteSweep, "Clear logs") }
        } }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == null, { filter = null }, { Text("All ${logs.size}") })
                LogLevel.entries.forEach { l ->
                    FilterChip(filter == l, { filter = if (filter == l) null else l }, { Text("${l.label} ${logs.count { it.level == l }}") })
                }
            }
        }
        if (shown.isEmpty()) item { MedCard {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("No log events", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } } else items(shown) { LogCard(it) }
    }
}

/** One log event. Long-press copies exactly that line so a single import error can be shared. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogCard(e: LogEntry) {
    val tone = e.level.tone()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val line = "${e.time} ${e.level.label} ${e.tag}: ${e.message}"
    MedCard {
        Column(
            Modifier
                .combinedClickable(onClick = {}, onLongClick = {
                    clipboard.setText(AnnotatedString(line))
                    copied = true
                    scope.launch { delay(1200); copied = false }
                })
                .drawBehind { drawRect(tone.fg, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)) }
                .padding(start = 17.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(e.level.label, tone.fg, tone.bg)
                Text(e.tag, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(e.time, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (copied) Text("Copied", style = MaterialTheme.typography.labelSmall, color = tone.fg)
            }
            Text(e.message, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp))
        }
    }
}
