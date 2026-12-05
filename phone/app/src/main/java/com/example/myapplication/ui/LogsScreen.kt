package com.example.myapplication.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AppLog
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.ContentManager
import com.example.myapplication.data.IconStyle
import com.example.myapplication.data.ThemeMode
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedRed
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appCard
import com.example.myapplication.ui.theme.appCardBorder
import com.example.myapplication.ui.theme.appCardInset
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only view of [AppLog]: newest first, redacted at write time, RAM only. */
@Composable
fun LogsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val version by AppLog.changes.collectAsState()
    val snapshot = remember(version) { AppLog.snapshotWithCounts() }
    val entries = snapshot.entries
    // The noisy levels stay hidden until the reader asks for them.
    var selectedLevels by remember { mutableStateOf(DEFAULT_LOG_LEVELS) }
    var confirmClear by remember { mutableStateOf(false) }
    var copiedCount by remember { mutableStateOf<Int?>(null) }
    var copiedSingle by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val formatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    val context = LocalContext.current
    var inventory by remember { mutableStateOf<List<ContentManager.Group>>(emptyList()) }
    LaunchedEffect(Unit) {
        inventory = withContext(Dispatchers.IO) {
            runCatching { ContentManager.inventory(context) }.getOrDefault(emptyList())
        }
    }
    val sourceCounts = remember(inventory) {
        inventory.groupingBy { moduleSource(context, it).label }.eachCount()
    }

    val visibleEntries = remember(entries, selectedLevels) {
        entries.filter { it.level.toLogLevel() in selectedLevels }
    }

    fun copyCountLabel(count: Int): String = when (count) {
        0 -> "Nothing to copy"
        1 -> "Copied 1 entry"
        else -> "Copied $count entries"
    }

    fun formatLine(entry: AppLog.Entry): String = buildString {
        append(formatter.format(Date(entry.timeMs)))
        append(' ')
        append(entry.level.label)
        append('/')
        append(entry.tag)
        append("  ")
        append(entry.message)
        entry.throwable?.let { append('\n'); append(it) }
    }

    Column(modifier.fillMaxSize().background(appBg)) {
        MedosScreenHeader(
            title = "Logs",
            subtitle = "${entries.size} of ${AppLog.MAX_ENTRIES} recent entries",
            onBack = onBack,
            actions = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(visibleEntries.joinToString("\n", transform = ::formatLine)))
                        copiedCount = visibleEntries.size
                        copiedSingle = false
                    },
                    enabled = visibleEntries.isNotEmpty(),
                    modifier = Modifier.testTag("logs-copy"),
                ) { Text("Copy") }
                TextButton(
                    onClick = { confirmClear = true },
                    enabled = entries.isNotEmpty(),
                    modifier = Modifier.testTag("logs-clear"),
                ) { Text("Clear") }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("logs-list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "logs-summary") {
                MedosCard(testTag = "logs-summary") {
                    Text(
                        "Session overview",
                        color = appOnSurface,
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${inventory.size} packs loaded · ${entries.size} of ${AppLog.MAX_ENTRIES} entries",
                        color = appTextSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Sources  Bundled ${sourceCounts[ModuleSource.Bundled.label] ?: 0} · " +
                            "External ${sourceCounts[ModuleSource.External.label] ?: 0} · " +
                            "Imported ${sourceCounts[ModuleSource.Imported.label] ?: 0}",
                        color = appTextSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${themeLabel(AppSettings.themeMode)} theme · " +
                            "${navLabel(AppSettings.floatingNav)} · " +
                            "${iconLabel(AppSettings.iconStyle)}",
                        color = appTextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            item(key = "logs-filters") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LogFilterChip(
                        label = "All ${entries.size}",
                        selected = selectedLevels.size == AppLog.LogLevel.values().size,
                        onClick = { selectedLevels = AppLog.LogLevel.values().toSet() },
                    )
                    AppLog.LogLevel.values().forEach { level ->
                        LogFilterChip(
                            label = "${level.label} ${snapshot.levelCounts[level] ?: 0}",
                            selected = level in selectedLevels,
                            onClick = {
                                selectedLevels = if (level in selectedLevels) {
                                    selectedLevels - level
                                } else {
                                    selectedLevels + level
                                }
                            },
                        )
                    }
                }
            }

            copiedCount?.let { count ->
                item(key = "logs-copied") {
                    Text(
                        text = if (copiedSingle && count == 1) "Copied this entry" else copyCountLabel(count),
                        color = appTextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            if (entries.isEmpty()) {
                item(key = "logs-empty") {
                    MedosCard(testTag = "logs-empty") {
                        Text(
                            text = "No log entries yet. Use the app and come back.",
                            color = appTextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                }
            } else if (visibleEntries.isEmpty()) {
                item(key = "logs-filter-empty") {
                    MedosCard {
                        Text(
                            text = if (selectedLevels.isEmpty()) {
                                "No levels selected. Pick one above."
                            } else {
                                "No ${selectedLevels.sortedBy { it.ordinal }.joinToString(" + ") { it.label }} entries in this session."
                            },
                            color = appTextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else {
                itemsIndexed(visibleEntries, key = { index, entry -> "logs-${entry.timeMs}-$index" }) { index, entry ->
                    var expanded by remember(entry.timeMs, entry.tag, entry.message) { mutableStateOf(false) }
                    val collapsible = entry.message.length > COLLAPSE_CHARS ||
                        entry.message.lineSequence().count() > COLLAPSE_LINES ||
                        entry.throwable != null
                    LogEntryCard(
                        entry = entry,
                        time = formatter.format(Date(entry.timeMs)),
                        expanded = expanded,
                        collapsible = collapsible,
                        testTag = "logs-entry-$index",
                        onToggle = { expanded = !expanded },
                        onCopy = {
                            clipboard.setText(AnnotatedString(formatLine(entry)))
                            copiedCount = 1
                            copiedSingle = true
                        },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = appCard,
            title = { Text("Clear logs?", color = appOnSurface) },
            text = { Text("This removes every entry from this session.", color = appTextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        AppLog.clear()
                    },
                    modifier = Modifier.testTag("logs-clear-confirm"),
                ) { Text("Clear", color = MedRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = appTextSecondary) }
            },
        )
    }
}

private val DEFAULT_LOG_LEVELS = setOf(AppLog.LogLevel.INFO, AppLog.LogLevel.ERROR)
private const val COLLAPSE_CHARS = 240
private const val COLLAPSE_LINES = 4

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogEntryCard(
    entry: AppLog.Entry,
    time: String,
    expanded: Boolean,
    collapsible: Boolean,
    testTag: String,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    val showEverything = !collapsible || expanded
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .combinedClickable(
                onClick = { if (collapsible) onToggle() },
                onLongClick = onCopy,
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = appCard, contentColor = appOnSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, appCardBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = entry.tag,
                    color = appOnSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Column(horizontalAlignment = Alignment.End) {
                    LevelChip(entry.level)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = time,
                        color = appTextSecondary,
                        fontSize = 10.sp,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = entry.message,
                color = appOnSurface,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = if (showEverything) Int.MAX_VALUE else COLLAPSE_LINES,
                overflow = if (showEverything) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            if (showEverything) {
                entry.throwable?.let { trace ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = trace,
                        color = appTextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
            if (collapsible) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (expanded) "Show less" else "Show all",
                    color = MedTeal,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun LogFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = appCardInset,
            labelColor = appTextSecondary,
            selectedContainerColor = appCardInset,
            selectedLabelColor = MedTeal,
        ),
    )
}

@Composable
private fun LevelChip(level: AppLog.Level) {
    val color = when (level.toLogLevel()) {
        AppLog.LogLevel.DEBUG -> appTextSecondary
        AppLog.LogLevel.INFO -> MedTeal
        AppLog.LogLevel.WARN -> MedOrange
        AppLog.LogLevel.ERROR -> MedRed
    }
    Box(
        modifier = Modifier
            .width(24.dp)
            .padding(top = 1.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            text = level.label,
            color = color,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
    }
}

private fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.Light -> "Light"
    ThemeMode.Dark -> "Dark"
    ThemeMode.Amoled -> "AMOLED"
}

private fun navLabel(floating: Boolean): String =
    if (floating) "Floating nav" else "Bottom nav"

private fun iconLabel(style: IconStyle): String = when (style) {
    IconStyle.Material -> "Material icons"
    IconStyle.Lucide -> "Lucide icons"
}
