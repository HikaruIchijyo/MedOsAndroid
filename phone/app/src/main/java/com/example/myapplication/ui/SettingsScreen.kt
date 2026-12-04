package com.example.myapplication.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.BuildConfig
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.IconStyle
import com.example.myapplication.data.ReaderPrefs
import com.example.myapplication.data.ThemeMode
import com.example.myapplication.ui.theme.AmoledBg
import com.example.myapplication.ui.theme.AmoledElevated
import com.example.myapplication.ui.theme.DarkBg
import com.example.myapplication.ui.theme.DarkSurface
import com.example.myapplication.ui.theme.LightBg
import com.example.myapplication.ui.theme.LightSurface
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appCardBorder
import com.example.myapplication.ui.theme.appCardInset
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary

/**
 * Appearance, navigation, reading and device settings.
 *
 * Theme is hoisted (the caller owns the persisted value); the remaining
 * preferences live in [AppSettings] and update the tree immediately.
 */
@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onOpenContentPasswords: () -> Unit,
    onOpenLaptopConnection: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val iconStyle = AppSettings.iconStyle
    val floatingNav = AppSettings.floatingNav
    val readerZoom = ReaderPrefs.textZoom

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        MedosScreenHeader(
            title = "Settings",
            subtitle = "Appearance, reading, navigation & device",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ── Appearance ────────────────────────────────────────────────────
            item { SettingsSectionLabel("Appearance") }
            item {
                MedosCard(Modifier.testTag("settings-section-appearance")) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Theme",
                                color = appOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ThemeTile(
                                    mode = ThemeMode.Light,
                                    name = "Light",
                                    subtitle = "Bright surfaces",
                                    selected = themeMode == ThemeMode.Light,
                                    tag = "settings-theme-light",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onThemeModeChange(ThemeMode.Light) }
                                )
                                ThemeTile(
                                    mode = ThemeMode.Dark,
                                    name = "Dark",
                                    subtitle = "Low-light clinical",
                                    selected = themeMode == ThemeMode.Dark,
                                    tag = "settings-theme-dark",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onThemeModeChange(ThemeMode.Dark) }
                                )
                                ThemeTile(
                                    mode = ThemeMode.Amoled,
                                    name = "AMOLED",
                                    subtitle = "True black",
                                    selected = themeMode == ThemeMode.Amoled,
                                    tag = "settings-theme-amoled",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onThemeModeChange(ThemeMode.Amoled) }
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Icons",
                                color = appOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                IconStyleOption(
                                    label = "Material",
                                    style = IconStyle.Material,
                                    selected = iconStyle == IconStyle.Material,
                                    tag = "settings-icons-material",
                                    modifier = Modifier.weight(1f),
                                    onClick = { AppSettings.setIconStyle(context, IconStyle.Material) }
                                )
                                IconStyleOption(
                                    label = "Lucide",
                                    style = IconStyle.Lucide,
                                    selected = iconStyle == IconStyle.Lucide,
                                    tag = "settings-icons-lucide",
                                    modifier = Modifier.weight(1f),
                                    onClick = { AppSettings.setIconStyle(context, IconStyle.Lucide) }
                                )
                            }
                            NavPreview(iconStyle = iconStyle)
                            Text(
                                text = "Navigation preview",
                                color = appTextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // ── Reading ───────────────────────────────────────────────────────
            item { SettingsSectionLabel("Reading") }
            item {
                MedosCard(Modifier.testTag("settings-section-reading")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(medosIcon(MedosIcon.Type, iconStyle), null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Reader text size",
                                color = appOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Applies to all articles & explanations",
                                color = appTextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(
                            enabled = readerZoom > ReaderPrefs.MIN_ZOOM,
                            onClick = {
                                ReaderPrefs.setTextZoom(context, readerZoom - ReaderPrefs.STEP)
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Text(
                                text = "A−",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Black,
                                fontSize = 15.sp
                            )
                        }
                        Text(
                            text = "$readerZoom%",
                            color = appOnSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            enabled = readerZoom < ReaderPrefs.MAX_ZOOM,
                            onClick = {
                                ReaderPrefs.setTextZoom(context, readerZoom + ReaderPrefs.STEP)
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Text(
                                text = "A+",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Black,
                                fontSize = 17.sp
                            )
                        }
                    }
                }
            }

            // ── Navigation ────────────────────────────────────────────────────
            item { SettingsSectionLabel("Navigation") }
            item {
                MedosCard(Modifier.testTag("settings-section-navigation")) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsSwitchRow(
                            title = "Floating navigation",
                            subtitle = "A floating pill at the bottom of the screen",
                            checked = floatingNav,
                            tag = "settings-floating-nav",
                            onCheckedChange = { AppSettings.setFloatingNav(context, it) }
                        )
                        if (floatingNav) {
                            SettingsSwitchRow(
                                title = "Floating bottom controls",
                                subtitle = "Lift Q-Bank start and answer controls above the page",
                                checked = AppSettings.floatingControls,
                                tag = "settings-floating-controls",
                                onCheckedChange = { AppSettings.setFloatingControls(context, it) }
                            )
                        }
                    }
                }
            }

            // ── Content & device ──────────────────────────────────────────────
            item { SettingsSectionLabel("Content & device") }
            item {
                MedosCard(Modifier.testTag("settings-section-content-device")) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsActionRow(
                            title = "Content passwords",
                            subtitle = "Manage passwords for encrypted items",
                            tag = "settings-content-passwords",
                            icon = medosIcon(MedosIcon.Lock, iconStyle),
                            onClick = onOpenContentPasswords
                        )
                        SettingsActionRow(
                            title = "Laptop connection",
                            subtitle = "Pair your phone and check the desktop connection",
                            tag = "settings-laptop-connection",
                            icon = medosIcon(MedosIcon.Monitor, iconStyle),
                            onClick = onOpenLaptopConnection
                        )
                    }
                }
            }

            // ── About ─────────────────────────────────────────────────────────
            item { SettingsSectionLabel("About") }
            item {
                MedosCard(Modifier.testTag("settings-section-about")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MedOS",
                            color = appOnSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME}",
                            color = appTextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        color = appTextSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun ThemeTile(
    mode: ThemeMode,
    name: String,
    subtitle: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val previewBg = when (mode) {
        ThemeMode.Light -> LightBg
        ThemeMode.Dark -> DarkBg
        ThemeMode.Amoled -> AmoledBg
    }
    val previewSurface = when (mode) {
        ThemeMode.Light -> LightSurface
        ThemeMode.Dark -> DarkSurface
        ThemeMode.Amoled -> AmoledElevated
    }
    val previewAccent = when (mode) {
        ThemeMode.Light -> Color(0xFF286D58)
        else -> Color(0xFF8AD5BE)
    }
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accent else appBorder,
                shape = RoundedCornerShape(14.dp)
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag(tag)
            .padding(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(previewBg)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .background(previewSurface)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .width(22.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(previewAccent)
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = medosIcon(MedosIcon.Check, IconStyle.Material),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = name,
            color = appOnSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = subtitle,
            color = appTextSecondary,
            fontSize = 10.sp,
            lineHeight = 12.sp
        )
    }
}

@Composable
private fun IconStyleOption(
    label: String,
    style: IconStyle,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.12f) else appCardInset)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accent else appBorder,
                shape = RoundedCornerShape(12.dp)
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag(tag)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = navIcon(BottomNavItem.Home, style, selected = true),
            contentDescription = null,
            tint = if (selected) accent else appTextSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = if (selected) accent else appOnSurface,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun NavPreview(iconStyle: IconStyle) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings-icon-preview"),
        shape = RoundedCornerShape(18.dp),
        color = appCardInset,
        border = BorderStroke(1.dp, appCardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                BottomNavItem.Home,
                BottomNavItem.Search,
                BottomNavItem.Qbank,
                BottomNavItem.Clinical,
                BottomNavItem.More,
            ).forEach { item ->
                val selected = item == BottomNavItem.Home
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = navIcon(item, iconStyle, selected),
                            contentDescription = item.title,
                            tint = if (selected) accent else appTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.title,
                        color = if (selected) accent else appTextSecondary,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = appOnSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = appTextSecondary,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    tag: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = appOnSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = appTextSecondary,
                fontSize = 12.sp
            )
        }
        Icon(
            imageVector = medosIcon(MedosIcon.ChevronRight, AppSettings.iconStyle),
            contentDescription = null,
            tint = appTextSecondary
        )
    }
}
