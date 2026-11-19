package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.medos.mobile.data.*
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Q-Bank browser over the verbatim questions of every imported Q-bank pack. */
@Composable
fun QBankScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val tone = x.amber
    val rd = LocalRepoData.current
    val subjects = rd.quizSubjects
    var selected by remember(subjects) { mutableStateOf(subjects.firstOrNull()?.id) }
    var tutor by remember { mutableStateOf(true) }
    var blockSize by remember { mutableStateOf(40) }
    val chosen = subjects.firstOrNull { it.id == selected }
    val bundledTotal = subjects.sumOf { it.questionCount }

    LaunchedEffect(rd.loaded) {
        if (!rd.loaded) return@LaunchedEffect
        if (subjects.isEmpty()) {
            data.log(LogLevel.Warn, "Q-Bank", "Opened · no Q-bank pack installed · import one in Settings › Modules")
        } else {
            data.log(LogLevel.Info, "Q-Bank", "Opened · ${subjects.size} bank(s) · $bundledTotal questions")
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("Q-Bank", "Questions from your imported packs", onBack) }
        item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IconChip(Icons.Rounded.Quiz, tone, size = 40.dp)
                        Column(Modifier.weight(1f)) {
                            Text("Question banks", style = MaterialTheme.typography.titleMedium)
                            Muted(if (subjects.isEmpty()) "No bank installed" else "${subjects.size} banks on this device")
                        }
                        StatusBadge("Verbatim", x.green.fg, x.green.bg)
                    }
                    Muted("$bundledTotal complete questions across ${subjects.size} subjects, copied row-for-row with source answers, explanations and references.")
                }
            }
        }
        if (!rd.loaded && subjects.isEmpty()) {
            item { SkeletonList(3) }
        } else if (subjects.isEmpty()) {
            item {
                MedCard {
                    Text("No question data is available on this device. Import a Q-bank pack in Settings › Modules.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            item { SectionLabel("Subjects") }
            items(subjects) { s ->
                val on = s.id == selected
                MedCard(onClick = { selected = s.id }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (on) Icon(Icons.Rounded.CheckCircle, null, tint = tone.fg, modifier = Modifier.size(20.dp))
                        }
                        Muted("${s.questionCount} of ${s.sourceCount} questions bundled")
                        MedProgress(s.questionCount.toFloat() / s.sourceCount.coerceAtLeast(1), Modifier.padding(top = 6.dp), tone.fg)
                    }
                }
            }
            item { SectionLabel("Start a block") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BlockSizeChip("30", blockSize == 30, tone) { blockSize = 30 }
                    BlockSizeChip("40", blockSize == 40, tone) { blockSize = 40 }
                    BlockSizeChip("60", blockSize == 60, tone) { blockSize = 60 }
                    BlockSizeChip("All", blockSize == -1, tone) { blockSize = -1 }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeChip("Tutor", tutor, tone, Modifier.weight(1f)) { tutor = true }
                    ModeChip("Timed", !tutor, tone, Modifier.weight(1f)) { tutor = false }
                }
            }
            item {
                val take = if (blockSize == -1) chosen?.questionCount ?: 0 else blockSize.coerceAtMost(chosen?.questionCount ?: 0)
                SolidButton("Start $take questions", Icons.Rounded.PlayArrow, tone, Modifier.fillMaxWidth()) {
                    chosen?.let {
                        data.activeQuizSubjectId = it.id
                        data.activeQuizQuestionId = null
                        data.activeQuizBlockSize = blockSize
                        data.log(LogLevel.Info, "Q-Bank", "Started $take questions of ${it.name} (${it.questionCount} total, ${if (tutor) "tutor" else "timed"}, block $blockSize)")
                        onOpen("question")
                    }
                }
            }
        }
        item { Muted("Questions, answers, explanations and references are verbatim source rows. Verify against current guidelines before clinical use.") }
    }
}

@Composable
private fun ModeChip(label: String, on: Boolean, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier.height(40.dp).clip(shape).background(if (on) tone.fg.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (on) tone.fg else MaterialTheme.colorScheme.outlineVariant, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge,
            color = if (on) tone.fg else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SolidButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (tone.fg.luminance() > 0.45f) Color(0xFF0B1214) else Color.White
    Button(
        onClick, modifier.height(48.dp), shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(containerColor = tone.fg, contentColor = ink),
    ) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
