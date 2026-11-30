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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AlgoNode
import com.example.myapplication.data.Algorithm
import com.example.myapplication.data.NodeKind
import com.example.myapplication.data.Tone
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appTextSecondary

/**
 * Map mode — the whole algorithm as the familiar two-column chart, built from
 * the same node graph as walk mode (mirrors components/acls/MapView.tsx).
 * Every box is tappable — tapping moves the walker there.
 */
@Composable
fun AclsMapView(
    algo: Algorithm,
    currentId: String?,
    accent: Color,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nodes = algo.nodes.values.filter { it.map != null }
    if (nodes.isEmpty()) return
    val nCols = nodes.maxOf { it.map!!.col + it.map!!.span }
    val rows = nodes.groupBy { it.map!!.row }.toSortedMap()
    val textSec = appTextSecondary

    Column(modifier = modifier.horizontalScroll(rememberScrollState())) {
        Column(modifier = Modifier.widthIn(min = if (nCols > 1) 560.dp else 320.dp).padding(horizontal = 2.dp)) {
            algo.mapCols?.let { cols ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    cols.forEachIndexed { i, label ->
                        MonoLabel(label, if (i == 0) Color(0xFFBE123C) else textSec, 9.sp)
                        if (i < cols.lastIndex) Spacer(Modifier.width(24.dp))
                    }
                }
            }

            val rowKeys = rows.keys.toList()
            rowKeys.forEachIndexed { idx, rowIdx ->
                val nodesInRow = rows.getValue(rowIdx)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    var col = 0
                    while (col < nCols) {
                        val node = nodesInRow.find { it.map!!.col == col }
                        if (node != null) {
                            MapNodeBox(
                                node = node,
                                current = node.id == currentId,
                                accent = accent,
                                onClick = { onJump(node.id) },
                                modifier = Modifier.weight(node.map!!.span.toFloat()),
                            )
                            col += node.map!!.span
                        } else {
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            col += 1
                        }
                    }
                }
                if (idx < rowKeys.lastIndex) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Filled.ArrowDownward, null, tint = appBorder, modifier = Modifier.size(15.dp).padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MapNodeBox(node: AlgoNode, current: Boolean, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val surface = appSurface
    val textPri = appOnBg
    val textSec = appTextSecondary
    val border = appBorder

    val (bg, brd) = when {
        node.kind == NodeKind.DECISION -> Color(0xFFE11D48).copy(alpha = 0.08f) to Color(0xFFE11D48).copy(alpha = 0.45f)
        node.kind == NodeKind.OUTCOME -> Color(0xFF10B981).copy(alpha = 0.10f) to Color(0xFF10B981).copy(alpha = 0.4f)
        node.kind == NodeKind.LOOP -> accent.copy(alpha = 0.07f) to border
        node.primaryEvent == "shock" -> surface to Color(0xFFE11D48).copy(alpha = 0.55f)
        else -> surface to border
    }
    val outline = if (current) accent else Color.Transparent
    val infinite = rememberInfiniteTransition(label = "mapPulse")
    val pulseAlpha by infinite.animateFloat(
        initialValue = 1f, targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
        label = "mapPulseAlpha",
    )

    Column(
        modifier = modifier
            .border(if (current) 2.5.dp else 1.dp, if (current) outline.copy(alpha = pulseAlpha) else brd, RoundedCornerShape(if (node.kind == NodeKind.DECISION) 999.dp else 10.dp))
            .background(bg, RoundedCornerShape(if (node.kind == NodeKind.DECISION) 999.dp else 10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        horizontalAlignment = if (node.kind == NodeKind.DECISION) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumBadge(node.num, if (node.kind == NodeKind.LOOP) accent.copy(alpha = 0.8f) else textSec)
            if (node.num != null) Spacer(Modifier.width(6.dp))
            Text(
                text = node.question ?: node.title,
                fontSize = if (node.kind == NodeKind.DECISION) 12.5.sp else 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (node.kind == NodeKind.DECISION) Color(0xFFBE123C) else textPri,
                textAlign = if (node.kind == NodeKind.DECISION) TextAlign.Center else TextAlign.Start,
            )
            if (node.primaryEvent == "shock") {
                Spacer(Modifier.width(3.dp))
                Icon(Icons.Filled.Bolt, null, tint = Color(0xFFE11D48), modifier = Modifier.size(14.dp))
            }
        }

        if (node.kind != NodeKind.DECISION) {
            node.bullets?.take(4)?.forEach { b ->
                Spacer(Modifier.height(2.dp))
                RichLine(b, baseColor = textSec, boldColor = textPri)
            }
        }

        if (node.kind == NodeKind.DECISION && node.choices != null) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                node.choices.forEach { c ->
                    Text(
                        text = "${c.label.substringBefore("—").trim()} → ${c.to}",
                        fontSize = 9.5.sp,
                        color = if (c.tone == Tone.DANGER) Color(0xFFBE123C) else textSec,
                    )
                }
            }
        }

        node.goto?.let { g ->
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier
                    .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Loop, null, tint = accent, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
                Text(g.label, fontSize = 9.5.sp, color = accent)
            }
        }
    }
}
