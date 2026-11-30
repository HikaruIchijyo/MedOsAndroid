package com.example.myapplication.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AlgoNode
import com.example.myapplication.data.Algorithm
import com.example.myapplication.data.MedDose
import com.example.myapplication.data.NodeChoice
import com.example.myapplication.data.NodeKind
import com.example.myapplication.data.Tone
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary

/**
 * Walk mode — one node at a time. Mirrors components/acls/WalkView.tsx.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AclsWalkView(
    algo: Algorithm,
    nodeId: String,
    path: List<String>,
    accent: Color,
    cprDue: Boolean = false,
    weightKg: Double? = null,
    onChoose: (NodeChoice) -> Unit,
    onPrimary: (AlgoNode) -> Unit,
    onJump: (String) -> Unit,
    onMed: ((MedDose) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val node = algo.nodes[nodeId] ?: return
    var showDetail by remember(nodeId) { mutableStateOf(false) }
    var medInfo by remember(nodeId) { mutableStateOf<MedDose?>(null) }
    val surface = appSurface
    val textPri = appOnBg
    val textSec = appTextSecondary
    val border = appBorder

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Breadcrumb trail
        val trail = path.takeLast(7)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
            items(trail.size) { i ->
                val id = trail[i]
                val n = algo.nodes[id]
                val last = i == trail.size - 1
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .border(1.dp, if (last) accent else border, RoundedCornerShape(999.dp))
                            .background(if (last) accent.copy(alpha = 0.12f) else surface, RoundedCornerShape(999.dp))
                            .clickable(enabled = !last) { onJump(id) }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = (n?.num?.let { "$it · " } ?: "") + (n?.title ?: id),
                            fontSize = 11.sp,
                            fontWeight = if (last) FontWeight.Bold else FontWeight.Normal,
                            color = if (last) textPri else textSec,
                        )
                    }
                    if (!last) {
                        Icon(Icons.Filled.ChevronRight, null, tint = textSec, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }

        // Current node card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surface, RoundedCornerShape(12.dp))
                .border(1.dp, border, RoundedCornerShape(12.dp))
                .padding(top = 3.dp)
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(accent))
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumBadge(node.num, accent)
                    if (node.num != null) Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        MonoLabel(kindLabel(node.kind), textSec, 9.sp)
                        Text(node.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = textPri)
                    }
                    if (node.kind == NodeKind.LOOP) {
                        Icon(Icons.Filled.Autorenew, null, tint = accent, modifier = Modifier.size(22.dp))
                    }
                }

                node.question?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, fontSize = 16.5.sp, fontWeight = FontWeight.Bold, color = textPri, lineHeight = 22.sp)
                }

                node.bullets?.let { bullets ->
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        bullets.forEach { b ->
                            Row {
                                Text("•  ", color = textSec, fontSize = 13.5.sp)
                                RichLine(b, baseColor = textSec, boldColor = textPri)
                            }
                        }
                    }
                }

                node.meds?.takeIf { it.isNotEmpty() }?.let { meds ->
                    Spacer(Modifier.height(13.dp))
                    MonoLabel(if (onMed != null) "Meds at this step — tap to log" else "Meds at this step", textSec, 9.sp)
                    Spacer(Modifier.height(7.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        meds.forEach { m ->
                            Row(
                                modifier = Modifier
                                    .background(appSurfaceVariant, RoundedCornerShape(9.dp))
                                    .border(1.dp, border, RoundedCornerShape(9.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .clickable { onMed?.invoke(m) ?: run { medInfo = if (medInfo == m) null else m } }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text(m.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textPri)
                                    Text(m.dose, fontSize = 11.5.sp, color = textSec)
                                    m.computedDose(weightKg)?.let { computed ->
                                        Text("→ $computed", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = accent)
                                    }
                                }
                                if (m.detail != null) {
                                    Box(
                                        modifier = Modifier
                                            .clickable { medInfo = if (medInfo == m) null else m }
                                            .padding(horizontal = 8.dp),
                                    ) {
                                        Icon(Icons.Filled.Info, null, tint = textSec, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    medInfo?.detail?.let { d ->
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(appSurfaceVariant, RoundedCornerShape(9.dp))
                                .padding(11.dp),
                        ) {
                            Text(buildString { append(medInfo?.name); append(". ") }, fontWeight = FontWeight.Bold, color = textPri, fontSize = 13.sp)
                            Text(d, fontSize = 13.sp, color = textSec, lineHeight = 18.sp)
                        }
                    }
                }

                node.detail?.let { detail ->
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .border(1.dp, border, RoundedCornerShape(999.dp))
                            .clickable { showDetail = !showDetail }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.School, null, tint = textSec, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (showDetail) "Hide detail" else "Why / how — detail", fontSize = 11.5.sp, color = textSec, fontWeight = FontWeight.Medium)
                    }
                    if (showDetail) {
                        Spacer(Modifier.height(9.dp))
                        Text(
                            detail, fontSize = 13.5.sp, color = textSec, lineHeight = 19.sp,
                            modifier = Modifier.fillMaxWidth().background(appSurfaceVariant, RoundedCornerShape(9.dp)).padding(11.dp),
                        )
                    }
                }
            }
        }

        // Advance controls
        if (node.kind == NodeKind.DECISION && node.choices != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                node.choices.forEach { choice ->
                    val (bg, fg, brd) = toneColors(choice.tone, surface, textPri, border)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .border(1.5.dp, brd, RoundedCornerShape(12.dp))
                            .background(bg, RoundedCornerShape(12.dp))
                            .clickable { onChoose(choice) }
                            .padding(vertical = 15.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(choice.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = fg, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        choice.sub?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(it, fontSize = 11.5.sp, color = fg.copy(alpha = 0.88f))
                        }
                    }
                }
            }
        }

        if ((node.kind == NodeKind.ACTION || node.kind == NodeKind.LOOP) && node.primaryLabel != null && node.next != null) {
            val infinite = rememberInfiniteTransition(label = "pulse")
            val pulse by infinite.animateFloat(
                initialValue = 1f, targetValue = 0.55f,
                animationSpec = infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse),
                label = "pulseAlpha",
            )
            val bg = if (node.primaryEvent == "shock") Color(0xFFE11D48) else accent
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (node.kind == NodeKind.LOOP && cprDue) bg.copy(alpha = pulse) else bg, RoundedCornerShape(12.dp))
                    .clickable { onPrimary(node) }
                    .padding(vertical = 16.dp, horizontal = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(node.primaryLabel, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                if (node.kind == NodeKind.LOOP && cprDue) {
                    Text("2-minute cycle complete — check rhythm now", fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.92f))
                }
            }
        }

        if (node.kind == NodeKind.OUTCOME) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface, RoundedCornerShape(10.dp))
                    .padding(start = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.width(3.dp).height(44.dp).background(accent))
                Row(modifier = Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Flag, null, tint = accent, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "End of this pathway. Use the map to review, or jump back to any earlier step from the trail above.",
                        fontSize = 13.5.sp, color = textSec,
                    )
                }
            }
        }
    }
}

private fun kindLabel(kind: NodeKind): String = when (kind) {
    NodeKind.DECISION -> "Decision"
    NodeKind.LOOP -> "CPR cycle"
    NodeKind.OUTCOME -> "Hand-off"
    NodeKind.ACTION -> "Action"
}

private fun toneColors(tone: Tone, neutralBg: Color, neutralFg: Color, neutralBorder: Color): Triple<Color, Color, Color> = when (tone) {
    Tone.DANGER -> Triple(Color(0xFFE11D48), Color.White, Color(0xFFE11D48))
    Tone.SAFE -> Triple(Color(0xFF10B981), Color.White, Color(0xFF10B981))
    Tone.NEUTRAL -> Triple(neutralBg, neutralFg, neutralBorder)
}
