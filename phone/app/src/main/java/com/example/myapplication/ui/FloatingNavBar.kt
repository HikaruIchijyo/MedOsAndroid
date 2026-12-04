package com.example.myapplication.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.IconStyle
import com.example.myapplication.ui.theme.LocalAmoledTheme
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appElevated
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appTextSecondary

/**
 * Fixed, bottom-centred navigation pill. The reference project allowed dragging and a
 * saved offset; this reimplementation deliberately does not: no pointerInput, no offset
 * state, no reset preference.
 */
@Composable
internal fun FloatingNavBar(
    items: List<BottomNavItem>,
    selected: (BottomNavItem) -> Boolean,
    iconStyle: IconStyle,
    onSelect: (BottomNavItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val amoled = LocalAmoledTheme.current
    val shape = RoundedCornerShape(28.dp)
    val container = if (amoled) appElevated else appSurface

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .then(
                    if (amoled) Modifier
                    else Modifier.shadow(
                        elevation = 16.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.35f),
                        spotColor = Color.Black.copy(alpha = 0.35f),
                    )
                )
                .background(container, shape)
                .border(1.dp, appBorder, shape)
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                val isSelected = selected(item)
                val itemWeight by animateFloatAsState(
                    targetValue = if (isSelected) 1.3f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "nav-item-weight",
                )
                FloatingNavItem(
                    item = item,
                    selected = isSelected,
                    iconStyle = iconStyle,
                    onClick = { onSelect(item) },
                    modifier = Modifier
                        .weight(itemWeight)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun FloatingNavItem(
    item: BottomNavItem,
    selected: Boolean,
    iconStyle: IconStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tile = RoundedCornerShape(22.dp)
    val accent = MaterialTheme.colorScheme.primary
    val contentColor = if (selected) accent else appTextSecondary

    Box(
        modifier = modifier
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
            )
            .background(
                if (selected) accent.copy(alpha = 0.16f) else Color.Transparent,
                tile,
            ),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = navIcon(item, iconStyle, selected),
                contentDescription = item.title,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = item.title,
                color = contentColor,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
