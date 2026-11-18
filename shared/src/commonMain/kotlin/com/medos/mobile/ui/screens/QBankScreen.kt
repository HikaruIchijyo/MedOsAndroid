package com.medos.mobile.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

private fun Step.tone(x: com.medos.mobile.ui.theme.MedExtras): Tone = when (this) { Step.Step1 -> x.blue; Step.Step2 -> x.green; Step.Step3 -> x.violet }
private fun QProvider.tone(x: com.medos.mobile.ui.theme.MedExtras): Tone = x.all[toneIndex % x.all.size]
private fun ink(t: Tone) = if (t.fg.luminance() > 0.45f) Color(0xFF0B1214) else Color.White
private fun thousands(n: Int): String { val s = n.toString(); return if (s.length <= 3) s else s.dropLast(3) + "," + s.takeLast(3) }

/**
 * Q-Bank: pick a USMLE step, then a provider (AMBOSS, UWorld, Mehlman ...). Every provider keeps its own colour,
 * the selected bank shows stats, modes and per-subject progress.
 */
@Composable
fun QBankScreen(data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val step = data.qStep
    val banks = remember(step) { SampleData.qbanks.filter { it.step == step } }
    val bank = banks.firstOrNull { it.provider.id == data.qProviderId } ?: banks.first()
    val tone = bank.provider.tone(x)
    var tutor by remember { mutableStateOf(true) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Q-Bank", "Pick a step, then a question bank", onBack) }
        item { StepSelector(step, x) { data.qStep = it } }
        item { SectionLabel("Question banks · ${step.label}") }
        banks.chunked(2).forEach { pair ->
            item(key = "row-${pair.first().provider.id}-$step") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { b -> ProviderCard(b, b == bank, x, Modifier.weight(1f)) { data.qProviderId = b.provider.id } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item { SectionLabel("${bank.provider.name} · ${step.label}") }
        item { BankSummary(bank, tone) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Tutor", tutor, tone, Modifier.weight(1f)) { tutor = true }
                ModeChip("Timed", !tutor, tone, Modifier.weight(1f)) { tutor = false }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SolidButton("Resume block", Icons.Rounded.PlayArrow, tone, Modifier.weight(1f)) {
                    data.activeBank = bank; data.log(LogLevel.Info, "Q-Bank", "Resumed ${bank.provider.name} ${step.label} (${if (tutor) "tutor" else "timed"})"); onOpen("question")
                }
                MedButton("New test", { data.activeBank = bank; data.log(LogLevel.Info, "Q-Bank", "New ${bank.provider.name} ${step.label} test"); onOpen("question") }, Modifier.weight(1f), icon = Icons.Rounded.Add)
            }
        }
        item { SectionLabel("Subjects") }
        items(bank.subjects.size) { i ->
            val s = bank.subjects[i]
            MedCard(onClick = { data.activeBank = bank; onOpen("question") }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text("${s.percent}%", style = MaterialTheme.typography.labelLarge, color = tone.fg)
                    }
                    Text("${thousands(s.questions)} questions", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MedProgress(s.progress, Modifier.padding(top = 6.dp), tone.fg)
                }
            }
        }
    }
}

@Composable
private fun StepSelector(selected: Step, x: com.medos.mobile.ui.theme.MedExtras, onSelect: (Step) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Step.entries.forEach { s ->
            val t = s.tone(x); val on = s == selected
            val bg by animateColorAsState(if (on) t.fg else t.fg.copy(alpha = 0.12f))
            val fg = if (on) ink(t) else t.fg
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.large).background(bg).border(1.dp, t.fg.copy(alpha = if (on) 0f else 0.4f), MaterialTheme.shapes.large)
                    .clickable { onSelect(s) }.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(s.label, style = MaterialTheme.typography.titleMedium, color = fg)
                Text(s.blurb, style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp), color = fg.copy(alpha = 0.8f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProviderCard(b: QBank, selected: Boolean, x: com.medos.mobile.ui.theme.MedExtras, modifier: Modifier, onClick: () -> Unit) {
    val t = b.provider.tone(x)
    val shape = MaterialTheme.shapes.large
    Column(
        modifier.clip(shape).background(t.fg.copy(alpha = if (selected) 0.2f else 0.08f))
            .border(if (selected) 2.dp else 1.dp, t.fg.copy(alpha = if (selected) 1f else 0.35f), shape).clickable(onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(t.fg), contentAlignment = Alignment.Center) {
                Text(b.provider.name.first().toString(), style = MaterialTheme.typography.titleLarge, color = ink(t))
            }
            Column(Modifier.weight(1f)) {
                Text(b.provider.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(b.provider.tag, style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = t.fg, modifier = Modifier.size(20.dp))
        }
        MedProgress(b.progress, color = t.fg)
        Text("${thousands(b.used)} / ${thousands(b.total)} used", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BankSummary(b: QBank, tone: Tone) {
    MedCard {
        Row(Modifier.fillMaxWidth().padding(16.dp)) {
            Stat("Used", thousands(b.used), Modifier.weight(1f))
            Stat("Unused", thousands(b.unused), Modifier.weight(1f))
            Stat("Correct", if (b.used == 0) "–" else "${b.percent}%", Modifier.weight(1f), tone.fg)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp), color = color)
    }
}

@Composable
private fun ModeChip(label: String, on: Boolean, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier.height(40.dp).clip(shape).background(if (on) tone.fg.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (on) tone.fg else MaterialTheme.colorScheme.outlineVariant, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) tone.fg else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun SolidButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(48.dp), shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(containerColor = tone.fg, contentColor = ink(tone)),
    ) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}
