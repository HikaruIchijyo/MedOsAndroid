package com.example.myapplication.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AclsAlgorithms
import com.example.myapplication.data.AclsEngine
import com.example.myapplication.data.AclsStore
import com.example.myapplication.data.Algorithm
import com.example.myapplication.data.CodeSession
import com.example.myapplication.data.CounterKey
import com.example.myapplication.data.Outcome
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ACLS hub — the emergency landing screen. One giant START CODE card (straight
 * into the running cardiac arrest code), the walkable algorithm library, and
 * past code logs. Mirrors components/acls/AclsHub.tsx.
 */
@Composable
fun AclsHubScreen(onOpen: (String) -> Unit, onOpenManual: (java.io.File) -> Unit = {}, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val history = remember { AclsStore.loadHistory(context) }
    val manuals = remember { com.example.myapplication.data.DatabaseManager.getAclsManuals(context) }
    var activeSession by remember { mutableStateOf(AclsStore.loadAnyActive(context)) }
    var blockedAlgorithmId by remember { mutableStateOf<String?>(null) }
    var confirmDiscardActive by remember { mutableStateOf(false) }

    fun openSafely(algorithmId: String) {
        val active = activeSession
        if (active != null && active.algoId != algorithmId) {
            blockedAlgorithmId = algorithmId
        } else {
            onOpen(algorithmId)
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Emergency · ACLS", fontSize = 27.sp, fontWeight = FontWeight.Black, color = appOnBg)
            }
            Spacer(Modifier.height(3.dp))
            MonoLabel("AHA Guidelines 2025", Color(0xFF0EA5E9))
            Spacer(Modifier.height(8.dp))
            Text(
                "Walkable resuscitation algorithms with live cycle timers, dose logging, and voice reminders. " +
                    "Reference aid for trained providers — not a substitute for clinical judgment.",
                fontSize = 13.sp, color = appTextSecondary, lineHeight = 19.sp,
            )
        }

        activeSession?.let { active ->
            val activeAlgorithm = AclsAlgorithms.byId(active.algoId)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF59E0B).copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.History, "Active code", tint = Color(0xFFB45309), modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Active code in progress", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = appOnBg)
                        Text(activeAlgorithm?.title ?: active.algoId, fontSize = 12.sp, color = appTextSecondary)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onOpen(active.algoId) }) { Text("Resume active") }
                    TextButton(onClick = { confirmDiscardActive = true }) { Text("Discard") }
                }
            }
        }

        // START CODE
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFF9F1239))), RoundedCornerShape(20.dp))
                .clickable { openSafely("cardiac-arrest") }
                .padding(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(56.dp).background(Color.White.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Favorite, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("CODE — Cardiac Arrest", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(3.dp))
                Text(
                    "CPR 2-min cycles · epinephrine window · shock & dose log · voice prompts",
                    color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp,
                )
            }
            Icon(Icons.Filled.ArrowForward, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }

        // Algorithm library — 2×2 grid
        Column {
            MonoLabel("Algorithms", appTextSecondary)
            Spacer(Modifier.height(9.dp))
            val rows = AclsAlgorithms.all.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                rows.forEach { rowAlgos ->
                    Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        rowAlgos.forEach { a ->
                            AlgorithmCard(a, modifier = Modifier.weight(1f)) { openSafely(a.id) }
                        }
                        if (rowAlgos.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // AHA 2025 provider manuals (bundled PDFs)
        if (manuals.isNotEmpty()) {
            Column {
                MonoLabel("AHA 2025 Provider Manuals", appTextSecondary)
                Spacer(Modifier.height(9.dp))
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    manuals.forEach { file ->
                        val isAcls = file.name.lowercase().contains("advanced cardiovascular")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(appSurface, RoundedCornerShape(12.dp))
                                .border(1.dp, appBorder, RoundedCornerShape(12.dp))
                                .clickable { onOpenManual(file) }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.MenuBook, null,
                                tint = Color(0xFFE11D48), modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (isAcls) "ACLS Provider Manual" else "BLS Provider Manual",
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = appOnBg,
                                )
                                Text("American Heart Association · 2025 · PDF", fontSize = 11.5.sp, color = appTextSecondary)
                            }
                            Icon(Icons.Filled.ArrowForward, null, tint = appTextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Past codes
        if (history.isNotEmpty()) {
            Column {
                MonoLabel("Past code logs", appTextSecondary)
                Spacer(Modifier.height(9.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().background(appSurface, RoundedCornerShape(12.dp)).border(1.dp, appBorder, RoundedCornerShape(12.dp)),
                ) {
                    history.forEach { h -> HistoryRow(h) }
                }
            }
        }
    }

    if (blockedAlgorithmId != null) {
        val active = activeSession
        AlertDialog(
            onDismissRequest = { blockedAlgorithmId = null },
            title = { Text("Active code still running") },
            text = {
                Text(
                    "Resume ${AclsAlgorithms.byId(active?.algoId.orEmpty())?.title ?: "the active code"}, or explicitly discard/end it before opening a different live algorithm.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    blockedAlgorithmId = null
                    active?.let { onOpen(it.algoId) }
                }) { Text("Resume active") }
            },
            dismissButton = { TextButton(onClick = { blockedAlgorithmId = null }) { Text("Cancel") } },
        )
    }
    if (confirmDiscardActive) {
        AlertDialog(
            onDismissRequest = { confirmDiscardActive = false },
            title = { Text("Discard active code?") },
            text = { Text("This removes the unfinished session. It will not be added to code history.") },
            confirmButton = {
                TextButton(onClick = {
                    AclsStore.clearActive(context)
                    activeSession = null
                    confirmDiscardActive = false
                }) { Text("Discard active") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscardActive = false }) { Text("Keep active") } },
        )
    }
}

@Composable
private fun AlgorithmCard(algo: Algorithm, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .background(appSurface, RoundedCornerShape(12.dp))
            .border(1.dp, appBorder, RoundedCornerShape(12.dp))
            .padding(top = 3.dp)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(algo.accent))
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(algo.icon, null, tint = algo.accent, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(algo.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = appOnBg)
            }
            Spacer(Modifier.height(5.dp))
            Text(algo.blurb, fontSize = 11.5.sp, color = appTextSecondary, lineHeight = 15.5.sp)
            Spacer(Modifier.height(6.dp))
            MonoLabel(if (algo.codeMode) "Live code mode + timers" else "Walkable guide", if (algo.codeMode) Color(0xFFBE123C) else appTextSecondary, 8.sp)
        }
    }
}

@Composable
private fun HistoryRow(s: CodeSession) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val algo = remember(s.algoId) { AclsAlgorithms.byId(s.algoId) }
    val title = algo?.title ?: s.algoId
    val rosc = s.outcome == Outcome.ROSC
    val dur = (s.endedAt ?: s.startedAt) - s.startedAt
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(8.dp).background(if (rosc) Color(0xFF10B981) else appTextSecondary, CircleShape))
        Spacer(Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "${if (rosc) "ROSC" else "Ended"} · ${AclsEngine.fmtClock(dur)} — $title",
                modifier = Modifier.testTag("history-title-${s.id}"),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = appOnBg,
            )
            Text(
                "${dateFmt.format(Date(s.startedAt))} · CPR ${s.counters[CounterKey.CPR] ?: 0} · ⚡ ${s.counters[CounterKey.SHOCK] ?: 0} · EPI ${s.counters[CounterKey.EPI] ?: 0}",
                fontSize = 11.sp, color = appTextSecondary,
            )
            Text(
                "${if (s.mode == com.example.myapplication.data.PatientMode.PEDIATRIC) "Pediatric" else "Adult"}${s.weightKg?.let { " · ${"%.1f".format(it)} kg" } ?: ""}",
                fontSize = 10.5.sp, color = appTextSecondary,
            )
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Copy code log"; role = Role.Button }
                .border(1.dp, appBorder, RoundedCornerShape(7.dp)).clickable {
                clipboard.setText(AnnotatedString(AclsEngine.buildTranscript(s, title)))
                copied = true
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                null, tint = if (copied) Color(0xFF10B981) else appTextSecondary, modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Share code log"; role = Role.Button }
                .border(1.dp, appBorder, RoundedCornerShape(7.dp)).clickable {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "MedOS Code Log — $title")
                    putExtra(Intent.EXTRA_TEXT, AclsEngine.buildTranscript(s, title))
                }
                context.startActivity(Intent.createChooser(send, "Share code log"))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Share, null, tint = appTextSecondary, modifier = Modifier.size(15.dp)) }
    }
}
