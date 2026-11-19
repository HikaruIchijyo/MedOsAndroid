package com.medos.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.medos.mobile.ui.theme.LocalNavColors
import com.medos.mobile.ui.theme.Tone

/** Bottom padding for scrolling lists: main screens clear the nav bar; detail screens with a dock/actions clear those. */
@Composable
fun listPadding(main: Boolean, bottomBar: Boolean = false): PaddingValues {
    val lift = LocalBarLift.current
    return PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (main) FloatingBarClearance else if (bottomBar) 104.dp + lift else 32.dp + lift)
}

/** Main screens (onBack == null) get the large title; detail screens get back arrow + compact title. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack, Modifier.offset(x = (-8).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (onBack == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge, maxLines = 1)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

@Composable
fun MedButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, tonal: Boolean = false, icon: ImageVector? = null, enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(15.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (icon != null) { Icon(icon, text.ifEmpty { null }, Modifier.size(18.dp)); if (text.isNotEmpty()) Spacer(Modifier.width(8.dp)) }
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
    if (primary) Button(
        onClick, modifier.height(48.dp), enabled = enabled, shape = shape, content = content,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
    ) else if (tonal) Button(
        onClick, modifier.height(48.dp), enabled = enabled, shape = shape, content = content,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
    ) else OutlinedButton(
        onClick, modifier.height(48.dp), enabled = enabled, shape = shape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content,
    )
}

@Composable
fun MedProgress(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) =
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
        color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant, strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
    )

/** Colourful quick-tool tile: tinted card, solid colour icon block. */
@Composable
fun ColorTile(label: String, icon: ImageVector, tone: Tone, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    val ink = if (tone.fg.luminance() > 0.45f) Color(0xFF0B1214) else Color.White
    Column(
        modifier.clip(shape).background(tone.fg.copy(alpha = 0.16f)).border(1.dp, tone.fg.copy(alpha = 0.4f), shape)
            .clickable(onClick = onClick).padding(vertical = 16.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(tone.fg), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = ink, modifier = Modifier.size(24.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

// ───────── contextual dock (readers, calculators) ─────────
@Composable
fun BottomDock(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val nav = LocalNavColors.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.navigationBarsPadding().padding(bottom = 12.dp + LocalBarLift.current)
            .then(if (nav.elevated) Modifier.shadow(14.dp, shape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.4f)) else Modifier)
            .clip(shape).background(nav.container).border(1.dp, nav.border, shape).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = content,
    )
}

@Composable
fun DockButton(icon: ImageVector, label: String? = null, active: Boolean = false, onClick: () -> Unit = {}) {
    val nav = LocalNavColors.current
    val fg = if (active) nav.onSelected else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.height(42.dp).defaultMinSize(minWidth = 42.dp).clip(shape)
            .background(if (active) nav.selected else Color.Transparent)
            // A tinted ring makes "on" unmistakable even when the selected tint is close to the
            // dock's own colour (AMOLED / light themes) — the icon alone looked the same off/on.
            .border(1.dp, if (active) nav.onSelected.copy(alpha = 0.7f) else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (label != null) 12.dp else 9.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = fg, modifier = Modifier.size(20.dp))
        if (label != null) Text(label, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

@Composable
fun DockDivider() = Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(MaterialTheme.colorScheme.outlineVariant))

/** Full-width action row pinned to the bottom of detail screens (Submit, Copy dose, ...). */
@Composable
fun BottomActions(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val nav = LocalNavColors.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.fillMaxWidth().imePadding().navigationBarsPadding()
            .padding(bottom = LocalBarLift.current)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .then(if (nav.elevated) Modifier.shadow(14.dp, shape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.4f)) else Modifier)
            .clip(shape).background(nav.container).border(1.dp, nav.border, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
