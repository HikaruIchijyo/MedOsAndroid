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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import com.example.myapplication.data.AclsEngine
import com.example.myapplication.data.AclsReference
import com.example.myapplication.data.CauseGroup
import com.example.myapplication.data.CodeSession
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary

/* ── Code log sheet ─────────────────────────────────────────────── */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AclsLogSheet(
    session: CodeSession,
    algoTitle: String,
    onDismiss: () -> Unit,
    onNotesChange: (String) -> Unit,
    onReset: (() -> Unit)? = null,
) {
    val surface = appSurface
    val textPri = appOnBg
    val textSec = appTextSecondary
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var tab by remember { mutableStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    val transcript = remember(session) { AclsEngine.buildTranscript(session, algoTitle) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = surface, sheetState = rememberModalBottomSheetState()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).heightIn(max = 560.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Code Log", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textPri, modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier.clickable(onClick = onDismiss).padding(6.dp),
                ) { Icon(Icons.Filled.Close, null, tint = textSec, modifier = Modifier.size(20.dp)) }
            }
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillTab("Events (${session.events.size})", tab == 0) { tab = 0 }
                PillTab("Notes", tab == 1) { tab = 1 }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .border(1.dp, appBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(transcript))
                            copied = true
                        }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, null, tint = if (copied) Color(0xFF10B981) else textSec, modifier = Modifier.size(14.dp))
                    }
                }
                Box(
                    modifier = Modifier
                        .border(1.dp, appBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "MedOS Code Log — $algoTitle")
                                putExtra(Intent.EXTRA_TEXT, transcript)
                            }
                            context.startActivity(Intent.createChooser(send, "Share code log"))
                        }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                ) { Icon(Icons.Filled.Share, null, tint = textSec, modifier = Modifier.size(14.dp)) }
            }
            Spacer(Modifier.height(10.dp))

            if (tab == 0) {
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(session.events.size) { i ->
                        val e = session.events[i]
                        val wallFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).border(0.dp, Color.Transparent),
                            verticalAlignment = Alignment.Top,
                        ) {
                            // Real wall-clock time (primary) + elapsed-since-start (secondary).
                            Column(modifier = Modifier.width(66.dp)) {
                                Text(wallFmt.format(java.util.Date(e.at)), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = textPri, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                Text("+${AclsEngine.fmtClock(e.t)}", fontSize = 10.sp, color = textSec, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(formatClinicalEvent(e), fontSize = 13.sp, color = textPri)
                            }
                            e.n?.let { Text("#$it", fontSize = 11.5.sp, color = textSec) }
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = session.notes,
                    onValueChange = onNotesChange,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                    placeholder = { Text("Free-text notes — team members, patient details, context.", fontSize = 12.5.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    colors = TextFieldDefaults.colors(
                        unfocusedContainerColor = appSurfaceVariant,
                        focusedContainerColor = appSurfaceVariant,
                    ),
                )
            }

            if (onReset != null) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFE11D48).copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .background(Color(0xFFE11D48).copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onReset)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Filled.DeleteForever, null, tint = Color(0xFFE11D48), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Discard this code (reset without saving)", color = Color(0xFFE11D48), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun PillTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .border(1.dp, if (selected) Color(0xFF0EA5E9) else appBorder, RoundedCornerShape(999.dp))
            .background(if (selected) Color(0xFF0EA5E9).copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = appOnBg)
    }
}

/* ── H's & T's checklist sheet ──────────────────────────────────── */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AclsCausesSheet(causes: Map<String, Boolean>, onToggle: (String, String) -> Unit, onDismiss: () -> Unit, pediatric: Boolean = false) {
    val surface = appSurface
    val textPri = appOnBg
    val textSec = appTextSecondary
    var openHint by remember { mutableStateOf<String?>(null) }
    val allCauses = remember(pediatric) { AclsReference.REVERSIBLE_CAUSES.filter { pediatric || !it.pediatricOnly } }
    val done = allCauses.count { causes[it.id] == true }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = surface, sheetState = rememberModalBottomSheetState()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(max = 560.dp)) {
            Text("Reversible Causes — H's & T's ($done/${allCauses.size})",
                fontSize = 17.sp, fontWeight = FontWeight.Bold, color = textPri)
            Spacer(Modifier.height(10.dp))
            LazyColumn {
                listOf(CauseGroup.H to "The H's", CauseGroup.T to "The T's").forEach { (group, label) ->
                    item {
                        MonoLabel(label, textSec)
                        Spacer(Modifier.height(6.dp))
                    }
                    val causesInGroup = allCauses.filter { it.group == group }
                    items(causesInGroup.size) { i ->
                        val c = causesInGroup[i]
                        val on = causes[c.id] == true
                        val open = openHint == c.id
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .border(1.dp, if (on) Color(0xFF10B981).copy(alpha = 0.45f) else appBorder, RoundedCornerShape(10.dp))
                                .background(if (on) Color(0xFF10B981).copy(alpha = 0.10f) else appSurfaceVariant, RoundedCornerShape(10.dp)),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    modifier = Modifier.weight(1f).clickable { onToggle(c.id, c.label) }.padding(11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank, null,
                                        tint = if (on) Color(0xFF10B981) else textSec, modifier = Modifier.size(19.dp),
                                    )
                                    Spacer(Modifier.width(9.dp))
                                    Text(c.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = textPri)
                                }
                                Box(
                                    modifier = Modifier.clickable { openHint = if (open) null else c.id }.padding(11.dp),
                                ) {
                                    Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = textSec, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (open) {
                                Column(modifier = Modifier.padding(start = 40.dp, end = 12.dp, bottom = 10.dp)) {
                                    Text("Suspect: ${c.hint}", fontSize = 12.sp, color = textSec, lineHeight = 17.sp)
                                    Spacer(Modifier.height(3.dp))
                                    Text("Act: ${c.action}", fontSize = 12.sp, color = textSec, lineHeight = 17.sp)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(6.dp)) }
                }
                item { Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}

/* ── Collapsible reference sections ─────────────────────────────── */

@Composable
fun AclsRefSections(algoId: String, modifier: Modifier = Modifier) {
    val sections = remember(algoId) { AclsReference.sectionsFor(algoId) }
    var open by remember(algoId) { mutableStateOf<String?>(null) }
    val textPri = appOnBg
    val textSec = appTextSecondary
    val surface = appSurface
    val border = appBorder

    Column(modifier = modifier.fillMaxWidth()) {
        MonoLabel("Reference", textSec)
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surface, RoundedCornerShape(12.dp))
                .border(1.dp, border, RoundedCornerShape(12.dp)),
        ) {
            sections.forEachIndexed { i, s ->
                val isOpen = open == s.id
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(border))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { open = if (isOpen) null else s.id }
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = textPri, modifier = Modifier.weight(1f))
                    Icon(if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = textSec, modifier = Modifier.size(18.dp))
                }
                if (isOpen) {
                    Column(modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 13.dp)) {
                        s.rows.forEach { r ->
                            Row(modifier = Modifier.padding(bottom = 6.dp)) {
                                Column {
                                    Text(
                                        buildString { r.head?.let { append("$it: ") } },
                                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textPri,
                                    )
                                }
                            }
                            Text(r.text, fontSize = 13.sp, color = textSec, lineHeight = 18.5.sp, modifier = Modifier.padding(bottom = 8.dp))
                        }
                    }
                }
            }
        }
    }
}
