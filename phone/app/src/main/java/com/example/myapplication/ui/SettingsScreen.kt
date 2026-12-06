package com.example.myapplication.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AppLog
import com.example.myapplication.data.SESSION_FILE_NAME
import com.example.myapplication.data.SessionStore
import com.example.myapplication.ui.theme.BorderColor
import com.example.myapplication.ui.theme.BorderColorLight
import com.example.myapplication.ui.theme.MedCyan
import com.example.myapplication.ui.theme.MedGreen
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedPurple
import com.example.myapplication.ui.theme.MedRed
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.OnDarkSurface
import com.example.myapplication.ui.theme.OnLightSurface
import com.example.myapplication.ui.theme.TextSecondary
import com.example.myapplication.ui.theme.TextSecondaryLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SettingsCategory(val title: String, val subtitle: String, val icon: ImageVector, val accent: Color) {
    Content("Content & connection", "Passwords, laptop connection, storage, import", Icons.Default.Storage, MedTeal),
    Backup("Backup & restore", "Save or restore your session data", Icons.Default.Save, MedCyan),
    About("About MedOS", "Version and local data info", Icons.Default.Info, MedPurple),
}

@Composable
private fun appIsDark(): Boolean = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
private fun MedosCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val isDark = appIsDark()
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isDark) com.example.myapplication.ui.theme.DarkSurfaceVariant else com.example.myapplication.ui.theme.LightSurfaceVariant
        ),
        shape = RoundedCornerShape(18.dp)
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenContentPasswords: () -> Unit,
    onOpenLaptopConnection: () -> Unit,
    onOpenManageStorage: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenLogs: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var category by remember { mutableStateOf<SettingsCategory?>(null) }

    // Inside a category, back returns to the main settings page.
    // On the main settings page, back exits settings (returns to previous screen).
    BackHandler(enabled = true) {
        if (category != null) category = null else onBack()
    }

    val isDark = appIsDark()
    val bg = if (isDark) com.example.myapplication.ui.theme.DarkBg else com.example.myapplication.ui.theme.LightBg
    val onSurface = if (isDark) OnDarkSurface else OnLightSurface
    val secondary = if (isDark) TextSecondary else TextSecondaryLight
    val border = if (isDark) BorderColor else BorderColorLight
    val card = if (isDark) com.example.myapplication.ui.theme.DarkSurfaceVariant else com.example.myapplication.ui.theme.LightSurfaceVariant

    LazyColumn(
        modifier = modifier.fillMaxSize().background(bg).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(8.dp)) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (category != null) category = null else onBack()
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = onSurface)
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text(
                        text = category?.title ?: "Settings",
                        color = onSurface,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = category?.subtitle ?: "Manage content, connection, and backups",
                        color = secondary,
                        fontSize = 13.sp
                    )
                }
            }
        }

        if (category == null) {
            item {
                MedosCard {
                    Column {
                        SettingsCategory.entries.forEachIndexed { index, item ->
                            SettingsNavRow(
                                title = item.title,
                                subtitle = item.subtitle,
                                icon = item.icon,
                                accent = item.accent,
                                onClick = { category = item },
                                tag = "settings-category-${item.name.lowercase()}"
                            )
                            if (index != SettingsCategory.entries.lastIndex) {
                                HorizontalDivider(color = border)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        } else {
            when (category) {
                SettingsCategory.Content -> {
                    item { SectionLabel("Content & connection") }
                    item {
                        MedosCard {
                            Column {
                                SettingsActionRow("Content passwords", "Manage passwords for encrypted items on this device", Icons.Default.Lock, MedOrange, onOpenContentPasswords)
                                HorizontalDivider(color = border)
                                SettingsActionRow("Laptop connection", "Pair your phone and check the desktop connection", Icons.Default.Devices, MedTeal, onOpenLaptopConnection)
                                HorizontalDivider(color = border)
                                SettingsActionRow("Manage storage", "Offload content or download books from desktop", Icons.Default.Storage, MedGreen, onOpenManageStorage)
                                HorizontalDivider(color = border)
                                SettingsActionRow("Import data (.zip)", "Install a MedOS bundle or pack from this phone", Icons.Default.UploadFile, MedCyan, onOpenImport)
                            }
                        }
                    }
                }
                SettingsCategory.Backup -> {
                    item { SectionLabel("Session backup") }
                    item { BackupRestoreCard(card = card, onSurface = onSurface, secondary = secondary) }
                }
                SettingsCategory.About -> {
                    item { SectionLabel("About") }
                    item {
                        MedosCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("MedOS", color = onSurface, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text("Local medical study workspace for Android.", color = secondary, fontSize = 13.sp)
                                Text("Your session data is stored on this device. Use Backup & restore to save a copy to a file you choose.", color = secondary, fontSize = 13.sp)
                            }
                        }
                    }
                    item {
                        MedosCard(Modifier.clickable(onClick = onOpenLogs).testTag("settings-open-logs")) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Info, contentDescription = null, tint = MedPurple)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Logs", color = onSurface, fontWeight = FontWeight.SemiBold)
                                    Text("View app logs for troubleshooting", color = secondary, fontSize = 12.sp)
                                }
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = secondary)
                            }
                        }
                    }
                }
                null -> Unit
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun BackupRestoreCard(card: Color, onSurface: Color, secondary: Color) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val exportName = remember {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        "medos-backup-$stamp.json"
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true; error = null; message = null
            val result = runCatching { exportBackup(context, uri) }
            busy = false
            result.onSuccess { count ->
                message = "Backup saved ($count session records)."
                AppLog.i("Backup", "Exported $count sessions")
            }.onFailure { e ->
                error = e.message ?: "Backup failed."
                AppLog.e("Backup", "Export failed", e)
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true; error = null; message = null
            val result = runCatching { importBackup(context, uri) }
            busy = false
            result.onSuccess { count ->
                message = "Restore complete. Imported $count session records."
                AppLog.i("Backup", "Imported $count sessions")
            }.onFailure { e ->
                error = e.message ?: "Restore failed."
                AppLog.e("Backup", "Import failed", e)
            }
        }
    }

    MedosCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Save a copy of your session data (QBank sessions, used-question IDs, and marked questions) to a file you choose, or restore from a previous backup.", color = secondary, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                BackupActionButton(
                    label = "Backup to file",
                    icon = Icons.Default.Save,
                    accent = MedCyan,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) { exportLauncher.launch(exportName) }
                BackupActionButton(
                    label = "Restore from file",
                    icon = Icons.Default.Restore,
                    accent = MedOrange,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MedCyan)
                    Spacer(Modifier.width(10.dp))
                    Text("Working...", color = secondary, fontSize = 13.sp)
                }
            }
            message?.let { Text(it, color = MedGreen, fontSize = 13.sp) }
            error?.let { Text(it, color = MedRed, fontSize = 13.sp) }
            Text("Restore merges sessions into this device. Existing records are kept; newer matching records are updated.", color = secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun BackupActionButton(
    label: String,
    icon: ImageVector,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.14f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = accent)
            Spacer(Modifier.width(10.dp))
            Text(label, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

private suspend fun exportBackup(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
    val sessions = SessionStore.asJsonArray(context)
    val qbankPrefs = context.getSharedPreferences("medos_qbank_prefs", Context.MODE_PRIVATE)
    val usedByDb = JSONObject()
    val markedByDb = JSONArray()
    qbankPrefs.all.forEach { (key, value) ->
        when {
            key.startsWith("used_qids_") && value is Set<*> -> {
                val bank = key.removePrefix("used_qids_")
                val arr = JSONArray()
                value.mapNotNull { it?.toString()?.toIntOrNull() }.sorted().forEach { arr.put(it) }
                if (arr.length() > 0) usedByDb.put(bank, arr)
            }
            key == "flagged_qids" && value is Set<*> -> {
                value.mapNotNull { it?.toString() }.sorted().forEach { markedByDb.put(it) }
            }
        }
    }
    val payload = JSONObject()
        .put("format", "medos-backup")
        .put("version", 2)
        .put("exportedAt", System.currentTimeMillis())
        .put("sessions", sessions)
        .put("qbank", JSONObject().put("usedIdsByDb", usedByDb).put("flaggedQids", markedByDb))
    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
        out.write(payload.toString(2))
    } ?: error("Could not open the selected file for writing.")
    sessions.length()
}

private suspend fun importBackup(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        ?: error("Could not read the selected file.")
    val root = JSONObject(text)
    val sessions: JSONArray = when {
        root.optJSONArray("sessions") != null -> root.optJSONArray("sessions")!!
        root.optJSONObject("qbank")?.optJSONArray("sessions") != null -> root.optJSONObject("qbank")!!.optJSONArray("sessions")!!
        root.has("id") && root.has("bank") -> JSONArray().put(root) // single session object
        else -> JSONArray()
    }
    val imported = if (sessions.length() > 0) SessionStore.mergeFrom(context, sessions) else 0

    val qbank = root.optJSONObject("qbank")
    if (qbank != null) {
        val prefs = context.getSharedPreferences("medos_qbank_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val usedByDb = qbank.optJSONObject("usedIdsByDb") ?: JSONObject()
        for (bank in usedByDb.keys()) {
            val arr = usedByDb.optJSONArray(bank) ?: continue
            val existing = prefs.getStringSet("used_qids_$bank", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toMutableSet()
            for (i in 0 until arr.length()) {
                val v = arr.optInt(i, Int.MIN_VALUE)
                if (v > 0) existing.add(v)
            }
            editor.putStringSet("used_qids_$bank", existing.map { it.toString() }.toSet())
        }
        val flagged = qbank.optJSONArray("flaggedQids")
        if (flagged != null) {
            val existing = prefs.getStringSet("flagged_qids", emptySet()).orEmpty().toMutableSet()
            for (i in 0 until flagged.length()) {
                val v = flagged.optString(i).trim()
                if (v.isNotEmpty()) existing.add(v)
            }
            editor.putStringSet("flagged_qids", existing)
        }
        editor.apply()
    }
    if (sessions.length() == 0 && qbank == null) {
        error("This file doesn't look like a MedOS backup.")
    }
    imported
}

@Composable
private fun SettingsActionRow(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    val onSurface = if (appIsDark()) OnDarkSurface else OnLightSurface
    val secondary = if (appIsDark()) TextSecondary else TextSecondaryLight
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(subtitle, color = secondary, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = secondary)
    }
}

@Composable
private fun SettingsNavRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    tag: String,
) {
    val onSurface = if (appIsDark()) OnDarkSurface else OnLightSurface
    val secondary = if (appIsDark()) TextSecondary else TextSecondaryLight
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(38.dp).background(accent.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = secondary, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = secondary)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = if (appIsDark()) TextSecondary else TextSecondaryLight,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
}
