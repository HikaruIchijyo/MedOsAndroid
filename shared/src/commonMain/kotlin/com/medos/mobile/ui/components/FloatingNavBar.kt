package com.medos.mobile.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.ui.theme.LocalNavColors

/** [idleIcon] (outlined) is shown when not selected, [icon] (filled) when selected. */
data class BarItem(val label: String, val icon: ImageVector, val idleIcon: ImageVector, val selected: Boolean, val onClick: () -> Unit)

/**
 * Floating rounded bar: every item is icon over label, the selected item gets a rounded tile and a filled icon.
 * Colours come from LocalNavColors so the bar follows Light / Dark / AMOLED automatically.
 */
@Composable
fun FloatingNavBar(items: List<BarItem>, haptics: Boolean, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val nav = LocalNavColors.current
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth().height(74.dp)
            .then(if (nav.elevated) Modifier.shadow(16.dp, shape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.45f)) else Modifier)
            .clip(shape).background(nav.container).border(1.dp, nav.border, shape).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEach { item ->
            val weight by animateFloatAsState(if (item.selected) 1.3f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
            val tile by animateColorAsState(if (item.selected) nav.selected else nav.selected.copy(alpha = 0f))
            val fg by animateColorAsState(if (item.selected) nav.onSelected else nav.idle)
            val iconScale by animateFloatAsState(if (item.selected) 1.08f else 1f)
            Column(
                Modifier.weight(weight).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(tile)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) {
                        if (haptics && !item.selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        item.onClick()
                    },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(if (item.selected) item.icon else item.idleIcon, item.label, tint = fg, modifier = Modifier.size(24.dp).scale(iconScale))
                Spacer(Modifier.height(3.dp))
                Text(
                    item.label, maxLines = 1, color = fg,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, letterSpacing = 0.sp, fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Medium),
                )
            }
        }
    }
}
