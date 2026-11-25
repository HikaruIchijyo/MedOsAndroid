package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.PackVerification
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.availableFeatures
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.pinnedFeatures
import com.medos.mobile.ui.sheets.SheetPage
import com.medos.mobile.cancelConverterWork
import com.medos.mobile.deleteAllAppData
import com.medos.mobile.dynamicColorSupported
import com.medos.mobile.rememberAppLock
import com.medos.mobile.rememberAppVersion
import com.medos.mobile.rememberShareAction
import com.medos.mobile.stopImportForeground
import com.medos.mobile.ui.LocalDataRestored
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalUserDataStore
import com.medos.mobile.ui.theme.Accent
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.swatch
import com.medos.mobile.ui.theme.LocalNavColors
import com.medos.mobile.ui.theme.ThemeMode
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ───────────── Hub ─────────────
@Composable
fun SettingsHub(settings: AppSettings, onBack: () -> Unit, onOpen: (String) -> Unit, onSheet: (SheetPage) -> Unit) {
    val x = Med.extras
    SubScreen("Settings", "Appearance, navigation, data and app info", onBack) {
        item {
            Section("Personalise") {
                ItemCard(
                    Icons.Rounded.Person, x.green, "Profile & security",
                    "${settings.profileName.ifBlank { "Your profile" }} · ${if (settings.appLock) "App lock on" else "App lock off"}",
                    { onOpen("settings/profile") },
                )
                ItemCard(Icons.Rounded.Palette, x.violet, "Appearance", "Theme · ${settings.themeMode.label}", { onOpen("settings/appearance") })
                // One Reading entry holds every reader control (text, font, highlights, notes).
                // A second "Reader toolkit" card used to appear here as a confusing duplicate.
                ItemCard(Icons.Rounded.MenuBook, x.blue, "Reading", "Text size, font, highlights and notes", { onOpen("settings/reading") })
                ItemCard(Icons.Rounded.Tune, x.amber, "Home and feedback", "Recent items, haptics", { onOpen("settings/experience") })
            }
        }
        item {
            Section("Navigation") {
                ItemCard(
                    Icons.Rounded.Tab, x.teal, "Navigation & startup",
                    "${settings.pinnedRoutes.size} in the bar · launch behaviour",
                    { onOpen("settings/navigation") },
                )
            }
        }
        item {
            Section("Your data") {
                ItemCard(Icons.Rounded.Backup, x.teal, "Backup & restore", "Save and restore your progress to a file", { onSheet(SheetPage.UserData) })
                ItemCard(Icons.Rounded.Inventory2, x.green, "Modules", "Installed packs, direct data-ZIP import and integrity checks", { onSheet(SheetPage.Modules(back = false)) })
                ItemCard(Icons.Rounded.Build, x.blue, "Convert data packs", "Turn readable databases in a folder into MedOS packs", { onOpen("convert") })
                ItemCard(Icons.Rounded.Terminal, x.amber, "Logs", "Diagnostics and recent events", { onOpen("logs") })
                ItemCard(Icons.Rounded.DeleteForever, x.rose, "Delete all data", "Packs, logs, notes, settings and progress", { onOpen("settings/data") })
            }
        }
        item { Section("About") { ItemCard(Icons.Rounded.Info, x.green, "About MedOS", "Version ${rememberAppVersion()}", { onOpen("settings/about") }) } }
    }
}

/**
 * The one irreversible action in the app. It deletes generated data only — source ZIPs and books
 * the user copied into the MedOs folder are left alone — and asks for a typed `DELETE` so a stray
 * tap cannot wipe a 10 GB import. The result is written to Logs and the shell is rebuilt from the
 * now-empty store, which returns to onboarding.
 */
@Composable
fun DeleteAllDataSettings(data: AppData, onBack: () -> Unit) {
    val packs = LocalPacks.current
    val store = LocalUserDataStore.current as? SettingsStorage
    val restored = LocalDataRestored.current
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    fun deleteEverything() {
        val root = packs?.store?.root
        if (root.isNullOrBlank()) {
            result = "No data folder is available on this device."
            return
        }
        busy = true
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                // Nothing may keep writing into a pack we are about to delete.
                runCatching { cancelConverterWork() }
                runCatching { stopImportForeground() }
                deleteAllAppData(root)
            }
            // Clear through the open connection; deleting the DB file underneath it would leave
            // writes going to an unlinked inode until the next process start.
            withContext(Dispatchers.IO) { runCatching { store?.clear() } }
            val message = if (removed < 0)
                "Could not delete all app data. Check storage access and try again."
            else
                "Deleted $removed item${if (removed == 1) "" else "s"}: installed packs, import log and PDF notes. Settings, notes and progress were reset."
            data.log(if (removed < 0) LogLevel.Error else LogLevel.Info, "Data", message)
            result = message
            typed = ""
            busy = false
            restored()
            onBack()
        }
    }

    SubScreen("Delete all data", "This cannot be undone", onBack) {
        item {
            Section("What will be removed") {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Everything the app has generated on this device:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                        listOf(
                            "All installed packs and their databases, indexes and media",
                            "The import log and PDF notes",
                            "Settings, tabs, bookmarks, notes, Q-Bank answers and reading progress",
                        ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
                        Text(
                            "Source ZIPs and books you copied into the MedOs folder are not touched, but they must be imported again. A backup of your progress is kept if you saved one.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
        item {
            Section("Confirm") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Type DELETE to confirm", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            typed, { typed = it },
                            label = { Text("DELETE") }, singleLine = true, maxLines = 1,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                        )
                        Button(
                            { deleteEverything() },
                            Modifier.fillMaxWidth(),
                            enabled = typed == "DELETE" && !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) { Text(if (busy) "Deleting…" else "Delete everything") }
                        result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}

// ───────────── Profile & security ─────────────
/**
 * The local display name from onboarding and the native app lock. The name never leaves the device;
 * the lock is the OS biometric/device-credential gate, with no secret stored in MedOS.
 */
@Composable
fun ProfileSecuritySettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val x = Med.extras
    val lock = rememberAppLock()
    var name by remember { mutableStateOf(settings.profileName) }
    var error by remember { mutableStateOf<String?>(null) }
    SubScreen("Profile & security", "Your name and the app lock", onBack) {
        item {
            Section("Profile") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            name, { name = it; vm.setProfileName(it.trim().take(60)) },
                            label = { Text("Your name") },
                            placeholder = { Text("Optional — shown only on this device") },
                            singleLine = true, maxLines = 1, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Used only to greet you in MedOS. It is never sent anywhere or added to a backup of medical content.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item {
            Section("App lock") {
                SwitchCard(
                    Icons.Rounded.Lock, x.blue, "Require device unlock",
                    if (lock.available) "Use your fingerprint, face or screen lock" else "Set a PIN, pattern or password on this device first",
                    settings.appLock,
                    { enabled ->
                        if (!enabled) { error = null; vm.setAppLock(false) }
                        else if (!lock.available) error = "No device lock is configured. Add one in your device settings first."
                        else lock.authenticate({ error = null; vm.setAppLock(true) }) { err -> error = err }
                    },
                    enabled = lock.available || settings.appLock,
                )
                error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = Med.extras.rose.fg) }
                Text("MedOS holds no password of its own. Unlocking uses Android's native prompt; turning the lock off asks for no confirmation.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ───────────── Reader toolkit ─────────────
/** Reader controls reachable from Settings, mirroring the in-reader tools sheet. */
@Composable
fun ReaderToolkitSettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val scale = settings.readerScale
    SubScreen("Reader toolkit", "How imported text looks and behaves", onBack) {
        item {
            Section("Text size") {
                MedCard {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton({ vm.setScale(scale - 0.1f) }, enabled = scale > 0.81f) { Text("A−", style = MaterialTheme.typography.labelLarge) }
                        Slider(scale, { vm.setScale(it) }, valueRange = 0.8f..1.4f, steps = 5, modifier = Modifier.weight(1f))
                        FilledTonalIconButton({ vm.setScale(scale + 0.1f) }, enabled = scale < 1.39f) { Text("A+", style = MaterialTheme.typography.labelLarge) }
                    }
                }
            }
        }
        item {
            Section("Typeface") {
                MedCard { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderFont.entries.forEach { f -> FilterChip(settings.readerFont == f, { vm.setFont(f) }, { Text(f.label) }) }
                } }
            }
        }
        item {
            Section("PDF reading") {
                SwitchCard(
                    Icons.Rounded.AutoStories, Med.extras.blue, "Continuous reading",
                    "Flow pages into one scrollable strip instead of turning them one at a time",
                    settings.continuousReading, vm::setContinuousReading,
                )
            }
        }
        item {
            Section("Working with text") {
                Text("Long-press any passage in a topic, question, EPUB chapter or glossary entry to copy it, search it globally, highlight a term or add a note. The reader's menu also has the outline, copy/share and focus mode.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Section("Preview · ${(scale * 100).roundToInt()}%") {
                MedCard {
                    Text(
                        "This preview uses the same type as the topics, drug monographs and explanations you import.",
                        Modifier.padding(16.dp), fontSize = (15 * scale).sp, lineHeight = (23 * scale).sp, color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

// ───────────── Appearance ─────────────
@Composable
fun AppearanceSettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val note = when (settings.themeMode) {
        ThemeMode.System -> "Follows your device setting."
        ThemeMode.Light -> "Bright surfaces with soft borders."
        ThemeMode.Dark -> "Deep slate surfaces, easy on the eyes."
        ThemeMode.Black -> "Pure black for OLED screens. Saves battery."
    }
    val dynamicAvailable = dynamicColorSupported()
    SubScreen("Appearance", "Theme and display", onBack) {
        item {
            Section("Theme") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ThemeMode.entries.forEach { m -> ThemeTile(m, m == settings.themeMode, Modifier.weight(1f)) { vm.setTheme(m) } }
                        }
                        Text(
                            if (settings.dynamicColor && dynamicAvailable) "Wallpaper colours from Material You, in ${settings.themeMode.label.lowercase()} mode."
                            else note,
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (dynamicAvailable) {
            item {
                Section("Material You") {
                    SwitchCard(
                        Icons.Rounded.Palette, Med.extras.violet,
                        "Wallpaper colours",
                        "Take the system palette instead of the brand accent",
                        settings.dynamicColor, vm::setDynamicColor,
                    )
                }
            }
        }
        if (!settings.dynamicColor || !dynamicAvailable) {
            item {
                Section("Accent") {
                    MedCard { Box(Modifier.padding(14.dp)) { AccentPicker(settings.accent, vm::setAccent) } }
                }
            }
        }
        item {
            Section("App icon") {
                MedCard { Box(Modifier.padding(14.dp)) { AppIconPicker(settings.appIcon, vm::setAppIcon) } }
            }
        }
    }
}

/** Three launcher designs, previewed with the same geometry the launcher icon uses. */
@Composable
fun AppIconPicker(selected: AppIcon, onSelect: (AppIcon) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppIcon.entries.forEach { i ->
                val on = i == selected
                val shape = MaterialTheme.shapes.large
                Column(
                    Modifier.weight(1f).clip(shape).background(if (on) cs.primaryContainer.copy(alpha = 0.5f) else cs.surfaceContainerLow)
                        .border(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, shape)
                        .clickable { onSelect(i) }.padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MedLogo(64.dp, variant = i)
                    Text(i.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text(i.blurb, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        Text(
            "Android 13+ also shows a themed (monochrome) version when you turn on themed icons.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }
}

/** Brand accents, each shown in the primary colour it produces in the current mode. */
@Composable
fun AccentPicker(selected: Accent, onSelect: (Accent) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Accent.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { a ->
                    val on = a == selected
                    Column(
                        Modifier.weight(1f).clip(MaterialTheme.shapes.large)
                            .background(if (on) cs.primaryContainer.copy(alpha = 0.4f) else cs.surfaceContainerLow)
                            .border(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, MaterialTheme.shapes.large)
                            .clickable { onSelect(a) }.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(a.swatch()),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Icon(Icons.Rounded.Check, "Selected", Modifier.size(18.dp), tint = Color.White)
                        }
                        Text(a.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val LIGHT_BG = Color(0xFFF5F7F8); private val LIGHT_CARD = Color.White
private val DARK_BG = Color(0xFF0D1214); private val DARK_CARD = Color(0xFF1D292E)

@Composable
internal fun ThemeTile(mode: ThemeMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(64.dp).clip(shape).border(if (selected) 2.dp else 1.dp, ring, shape)) {
            when (mode) {
                ThemeMode.System -> Row(Modifier.fillMaxSize()) { Swatch(LIGHT_BG, LIGHT_CARD, Modifier.weight(1f)); Swatch(DARK_BG, DARK_CARD, Modifier.weight(1f)) }
                ThemeMode.Light -> Swatch(LIGHT_BG, LIGHT_CARD, Modifier.fillMaxSize())
                ThemeMode.Dark -> Swatch(DARK_BG, DARK_CARD, Modifier.fillMaxSize())
                ThemeMode.Black -> Swatch(Color.Black, Color(0xFF161819), Modifier.fillMaxSize())
            }
        }
        Text(mode.label, style = MaterialTheme.typography.labelMedium, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Swatch(bg: Color, card: Color, modifier: Modifier) {
    Box(modifier.background(bg).padding(8.dp), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(6.dp)).background(card))
    }
}

// ───────────── Navigation (pin tabs) ─────────────
@Composable
fun NavigationSettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val pinned = settings.pinnedFeatures()
    val available = availableFeatures().filter { it !in pinned }
    val full = pinned.size >= MaxPinned
    SubScreen("Navigation", "The bottom bar and launch behaviour", onBack) {
        // Browser tabs are deliberately not here: they are off by default and live under
        // Developer options so a normal install never opens an extra tab or shows a tab bar.
        item { Section("Preview") { MedCard { Box(Modifier.padding(12.dp)) { BarPreview(pinned) } } } }
        item {
            Section("Pinned · ${pinned.size} of $MaxPinned") {
                pinned.forEachIndexed { i, f ->
                    ItemCard(f.icon, f.tone(), f.label) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ vm.movePin(f.route, -1) }, Modifier.size(32.dp), enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up", Modifier.size(20.dp)) }
                            IconButton({ vm.movePin(f.route, 1) }, Modifier.size(32.dp), enabled = i < pinned.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Move down", Modifier.size(20.dp)) }
                            Spacer(Modifier.width(8.dp))
                            Switch(true, { vm.togglePin(f.route) }, enabled = f != Feature.Home)
                        }
                    }
                }
                Text("More is always the last tab. Home stays pinned.", Modifier.padding(start = 4.dp, top = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (available.isNotEmpty()) item {
            Section("Available to pin") {
                available.forEach { f -> SwitchCard(f.icon, f.tone(), f.label, null, false, { vm.togglePin(f.route) }, enabled = !full) }
                if (full) Text("The bar is full. Turn one off to pin another.", Modifier.padding(start = 4.dp, top = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Startup switches come last: the tab/pinning controls are the reason someone opens this
        // screen, and the launch behaviour reads as a separate, less frequent choice below them.
        item {
            Section("Startup") {
                SwitchCard(
                    Icons.Rounded.History, Med.extras.teal, "Continue where you left off",
                    if (settings.continueOnLaunch) "Reopen the last screen when the app starts"
                    else "Always start on Home",
                    settings.continueOnLaunch, { vm.setContinueOnLaunch(it) },
                )
                SwitchCard(
                    Icons.Rounded.PlayArrow, Med.extras.violet, "Resume each screen",
                    if (settings.resumeScreens) "Topics, questions and lists reopen where you left them"
                    else "Every screen starts fresh",
                    settings.resumeScreens, { vm.setResumeScreens(it) },
                )
            }
        }
    }
}

// ───────────── Developer ─────────────
/**
 * Experimental switches live here, out of the normal settings path. Browser tabs are off on a
 * fresh install and stay off until someone turns them on deliberately; auto-opening a tab is a
 * separate, equally explicit choice.
 */
@Composable
fun DeveloperSettings(settings: AppSettings, vm: AppViewModel, data: AppData, onBack: () -> Unit) {
    val packs = LocalPacks.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<PackVerification?>(null) }
    var working by remember { mutableStateOf(false) }
    SubScreen("Developer options", "Off by default — turn on only if you need them", onBack) {
        item {
            Section("Installed files") {
                MedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Verify & repair files", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Checks every file listed in your installed packs against its manifest. Media left inside an old source ZIP is extracted to disk when that ZIP is still available.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            {
                                val store = packs?.store ?: return@Button
                                working = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { store.verifyAndRepair() }
                                    store.invalidate()
                                    val summary = buildString {
                                        append("Verify: ${result.checked} files checked, ${result.present} intact")
                                        if (result.repaired > 0) append(", ${result.repaired} repaired")
                                        if (result.missing > 0) append(", ${result.missing} missing")
                                        if (result.wrongSize > 0) append(", ${result.wrongSize} wrong size")
                                        if (result.unrepairable > 0) append(", ${result.unrepairable} unrepairable")
                                    }
                                    data.log(if (result.healthy) LogLevel.Info else LogLevel.Warn, "Packs", summary)
                                    report = result
                                    working = false
                                }
                            },
                            enabled = packs != null && !working,
                        ) { Text(if (working) "Checking…" else "Verify & repair") }
                        report?.let { r ->
                            Text(
                                "${r.checked} checked · ${r.present} intact · ${r.repaired} repaired · ${r.missing} missing · ${r.wrongSize} wrong size · ${r.unrepairable} unrepairable",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (r.healthy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
        item { DeveloperTabControls(settings, vm) }
    }
}

/** The one set of tab switches, shared by the phone's hidden screen and desktop's hidden category. */
@Composable
fun DeveloperTabControls(settings: AppSettings, vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Section("Browser-style tabs") {
            SwitchCard(
                Icons.Rounded.Tab, Med.extras.blue, "Browser-like tabs",
                if (settings.browserTabs) "Open several topics side by side and switch between them"
                else "One screen at a time — opening something replaces the current view",
                settings.browserTabs, { vm.setBrowserTabs(it) },
            )
        }
        Section("New tabs") {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TabOpenMode.entries.forEach { mode ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = settings.browserTabs || mode == TabOpenMode.Off) { vm.setTabOpenMode(mode) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(mode == settings.tabOpenMode, { vm.setTabOpenMode(mode) },
                                enabled = settings.browserTabs || mode == TabOpenMode.Off)
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                                Text(mode.label, style = MaterialTheme.typography.titleMedium,
                                    color = if (settings.browserTabs || mode == TabOpenMode.Off)
                                        MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(mode.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Section("Desktop tab bar") {
            SwitchCard(
                Icons.Rounded.Tab, Med.extras.violet, "Show top tab bar",
                "Visible only while browser-like tabs are on",
                settings.showTopTabs, { vm.setTopTabs(it) }, enabled = settings.browserTabs,
            )
        }
        Text(
            "Experimental. Turning browser-like tabs off returns to one screen at a time and clears the tab mode.",
            Modifier.padding(start = 4.dp, top = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BarPreview(pinned: List<Feature>) {
    val nav = com.medos.mobile.ui.theme.LocalNavColors.current
    val shape = RoundedCornerShape(22.dp)
    val entries = pinned.map { it.icon to it.shortLabel } + (Icons.Rounded.MoreHoriz to "More")
    Row(
        Modifier.fillMaxWidth().clip(shape).background(nav.container).border(1.dp, nav.border, shape).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        entries.forEachIndexed { i, (icon, label) ->
            val on = i == 0
            val fg = if (on) nav.onSelected else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(15.dp)).background(if (on) nav.selected else Color.Transparent),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
                Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp), color = fg, maxLines = 1)
            }
        }
    }
}

// ───────────── Reading ─────────────
@Composable
fun ReadingSettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val scale = settings.readerScale
    SubScreen("Reading", "How imported text looks and behaves", onBack) {
        item {
            Section("Text size") {
                MedCard {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton({ vm.setScale(scale - 0.1f) }, enabled = scale > 0.81f) { Text("A−", style = MaterialTheme.typography.labelLarge) }
                        Slider(scale, { vm.setScale(it) }, valueRange = 0.8f..1.4f, steps = 5, modifier = Modifier.weight(1f))
                        FilledTonalIconButton({ vm.setScale(scale + 0.1f) }, enabled = scale < 1.39f) { Text("A+", style = MaterialTheme.typography.labelLarge) }
                    }
                }
            }
        }
        item {
            Section("Typeface") {
                MedCard { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderFont.entries.forEach { f -> FilterChip(settings.readerFont == f, { vm.setFont(f) }, { Text(f.label) }) }
                } }
            }
        }
        item {
            Section("PDF reading") {
                SwitchCard(
                    Icons.Rounded.AutoStories, Med.extras.blue, "Continuous reading",
                    "Flow pages into one scrollable strip instead of turning them one at a time",
                    settings.continuousReading, vm::setContinuousReading,
                )
            }
        }
        item {
            Section("Working with text") {
                Text("Long-press any passage in a topic, question, EPUB chapter or glossary entry to copy it, search it globally, highlight a term or add a note. The reader's menu also has the outline, copy/share and focus mode.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Section("Preview · ${(scale * 100).roundToInt()}%") {
                MedCard {
                    Text(
                        "This preview uses the same type as the topics, drug monographs and explanations you import. Choose a size that stays comfortable on your screen.",
                        Modifier.padding(16.dp), fontSize = (15 * scale).sp, lineHeight = (23 * scale).sp, color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

// ───────────── Home and feedback ─────────────
@Composable
fun ExperienceSettings(settings: AppSettings, vm: AppViewModel, onBack: () -> Unit) {
    val x = Med.extras
    SubScreen("Home and feedback", "Recent items and haptics", onBack) {
        item { Section("Home") { SwitchCard(Icons.Rounded.History, x.teal, "Show recent content on Home", "Quick links to recently opened content", settings.showRecents, vm::setRecents) } }
        item { Section("Feedback") {
            SwitchCard(Icons.Rounded.Vibration, x.blue, "Haptic feedback", "Subtle feedback when switching tabs", settings.haptics, vm::setHaptics)
            SwitchCard(Icons.Rounded.VolumeUp, x.blue, "Sound effects", "Quiet UI sounds; turn off for a fully silent app", settings.sound, vm::setSound)
        } }
        item { Section("Diagnostics") {
            SwitchCard(
                Icons.Rounded.Terminal, x.amber, "Debug logs",
                "Include low-level timing and module events in Logs; the readable event log stays on either way",
                settings.debugLogs, vm::setDebugLogs,
            )
        } }
    }
}

// ───────────── About ─────────────
@Composable
fun AboutSettings(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val x = Med.extras
    val share = rememberShareAction()
    // Read from the installed package, so the number here is the build the user is running.
    val version = rememberAppVersion()
    // Hidden door to Developer options: five taps on the version row, like Android's build number.
    // No hint is shown anywhere in Settings.
    var taps by remember { mutableStateOf(0) }
    LaunchedEffect(taps) {
        if (taps > 0) {
            delay(3000)
            taps = 0
        }
    }
    SubScreen("About", "MedOS Mobile", onBack) {
        item {
            Section("App") {
                ItemCard(Icons.Rounded.Info, x.green, "Version", version, {
                    taps++
                    if (taps >= 5) {
                        taps = 0
                        onOpen("settings/developer")
                    }
                })
                ItemCard(Icons.Rounded.Gavel, x.violet, "Open source licenses", "Libraries this app is built on", { onOpen("settings/licenses") })
                ItemCard(Icons.Rounded.Mail, x.blue, "Send feedback", "Opens the share sheet with app details", {
                    share("MedOS $version\n\nWhat happened:\n\nWhat you expected:\n")
                })
            }
        }
    }
}

/** Every third-party library the app links, with its licence. */
private val Licenses = listOf(
    "Kotlin standard library" to "Apache License 2.0",
    "Compose Multiplatform (runtime, foundation, material3, ui)" to "Apache License 2.0",
    "AndroidX Activity, Core and Lifecycle" to "Apache License 2.0",
    "kotlinx-coroutines" to "Apache License 2.0",
    "kotlinx-datetime" to "Apache License 2.0",
    "Material Icons (extended)" to "Apache License 2.0",
)

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val x = Med.extras
    SubScreen("Licenses", "Third-party libraries", onBack) {
        item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Licenses.forEach { (name, license) ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(name, style = MaterialTheme.typography.titleSmall)
                            Text(license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Full licence texts ship with each library and are available from its project page. No medical content is bundled with this app.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
