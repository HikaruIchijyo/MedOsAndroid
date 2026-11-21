package com.medos.mobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.medos.mobile.ui.theme.Tone

/** Small-caps title above a stack of cards (one card per item, 8dp apart). */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    icon: ImageVector?, tone: Tone, title: String, subtitle: String? = null,
    onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(when {
            onLongClick != null -> Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick)
            onClick != null -> Modifier.clickable(onClick = onClick)
            else -> Modifier
        }).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) IconChip(icon, tone, size = 38.dp)
        Column(Modifier.weight(1f)) {
            Text(inlineHtml(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(inlineHtml(subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            trailing != null -> trailing()
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** The default list item: one row, one card. */
@Composable
fun ItemCard(
    icon: ImageVector?, tone: Tone, title: String, subtitle: String? = null,
    onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null,
) = MedCard(modifier) { ListRow(icon, tone, title, subtitle, onClick, null, trailing) }

/** Same row as [ItemCard] with a long-press action, for opening content in a new tab. */
@Composable
fun LongPressItemCard(
    icon: ImageVector?, tone: Tone, title: String, subtitle: String? = null,
    onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null,
) = MedCard(modifier) { ListRow(icon, tone, title, subtitle, onClick, onLongClick, trailing) }

@Composable
fun SwitchCard(icon: ImageVector?, tone: Tone, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) =
    ItemCard(icon, tone, title, subtitle, onClick = if (enabled) ({ onChange(!checked) }) else null) {
        Switch(checked, onChange, enabled = enabled)
    }
