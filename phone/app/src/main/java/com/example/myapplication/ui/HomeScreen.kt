package com.example.myapplication.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.RecentsStore
import com.example.myapplication.data.SearchSource
import com.example.myapplication.data.SessionStore
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Home opens the same search and study workspaces, never a second search engine. */
@Composable
fun HomeScreen(
    onNavigateToItem: (SearchSource, String) -> Unit,
    onNavigateToTab: (Screen) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = { onNavigateToTab(Screen.Search) },
    onOpenSync: () -> Unit = {},
) {
    val context = LocalContext.current
    val iconStyle = AppSettings.iconStyle
    var recents by remember { mutableStateOf(emptyList<RecentsStore.Recent>()) }
    var activeBlock by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entered = true
        withContext(Dispatchers.IO) {
            val active = runCatching { SessionStore.loadAll(context).firstOrNull { it.optString("completedAt").isBlank() } }.getOrNull()
            RecentsStore.load(context) to active?.let {
                (it.optJSONObject("answers")?.length() ?: 0) to (it.optJSONArray("questions")?.length() ?: 0)
            }
        }.let { (recent, active) -> recents = recent; activeBlock = active }
    }
    AnimatedVisibility(visible = entered,
        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it.coerceAtMost(24) },
        modifier = modifier.fillMaxSize().background(appBg)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val expanded = maxWidth >= 760.dp
            LazyColumn(Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = if (expanded) 32.dp else 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                item {
                    MedosCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("MedOS", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                                    color = appOnSurface, modifier = Modifier.semantics { heading() })
                                Text("Your study, in one place.", style = MaterialTheme.typography.bodyMedium, color = appTextSecondary)
                            }
                            IconButton(onClick = onOpenSync) {
                                Icon(medosIcon(MedosIcon.Monitor, iconStyle), "Connect to laptop", tint = appTextSecondary)
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(medosIcon(MedosIcon.Settings, iconStyle), "Settings", tint = appTextSecondary)
                            }
                        }
                    }
                }
                item {
                    MedosCard(onClick = onOpenSearch) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(medosIcon(MedosIcon.Search, iconStyle), null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text("Search your medical library", Modifier.weight(1f), color = appTextSecondary, style = MaterialTheme.typography.bodyLarge)
                            Icon(medosIcon(MedosIcon.ChevronRight, iconStyle), null, tint = appTextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                item {
                    if (expanded) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        StudyHomeCard(activeBlock, iconStyle, { onNavigateToTab(Screen.Qbank) }, Modifier.weight(1.05f))
                        RecentReading(recents, iconStyle, onNavigateToItem, Modifier.weight(1f))
                    } else StudyHomeCard(activeBlock, iconStyle, { onNavigateToTab(Screen.Qbank) })
                }
                if (!expanded) item { RecentReading(recents, iconStyle, onNavigateToItem) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HomeSectionTitle("Explore your library")
                        MedosCardRow("Clinical reference", subtitle = "UpToDate, AMBOSS, UWorld and drugs",
                            icon = medosIcon(MedosIcon.Clinical, iconStyle), onClick = { onNavigateToTab(Screen.Clinical) },
                            trailing = { Icon(medosIcon(MedosIcon.ChevronRight, iconStyle), null, tint = appTextSecondary, modifier = Modifier.size(18.dp)) })
                        MedosCardRow("Books & First Aid", subtitle = "Your reading, saved in one place",
                            icon = medosIcon(MedosIcon.Library, iconStyle), onClick = { onNavigateToTab(Screen.Library) },
                            trailing = { Icon(medosIcon(MedosIcon.ChevronRight, iconStyle), null, tint = appTextSecondary, modifier = Modifier.size(18.dp)) })
                    }
                }
                item {
                    HomeSectionTitle("Tools when you need them")
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HomeTool("Calculators", medosIcon(MedosIcon.Calculator, iconStyle), Modifier.weight(1f)) { onNavigateToTab(Screen.Calculators) }
                        HomeTool("Drugs", medosIcon(MedosIcon.Drug, iconStyle), Modifier.weight(1f)) { onNavigateToItem(SearchSource.DRUGS, "") }
                        HomeTool("ACLS", medosIcon(MedosIcon.Emergency, iconStyle), Modifier.weight(1f)) { onNavigateToTab(Screen.Emergency) }
                        HomeTool("Storage", medosIcon(MedosIcon.Modules, iconStyle), Modifier.weight(1f)) { onNavigateToTab(Screen.Storage) }
                    }
                }
                item { Text("Your content stays on this device. Connect to your laptop to sync study progress.",
                    style = MaterialTheme.typography.bodySmall, color = appTextSecondary, modifier = Modifier.padding(bottom = 10.dp)) }
            }
        }
    }
}

@Composable
private fun StudyHomeCard(active: Pair<Int, Int>?, iconStyle: com.example.myapplication.data.IconStyle, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, appCardBorder),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(medosIcon(MedosIcon.Qbank, iconStyle), null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                Text("YOUR PRACTICE", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(if (active == null) "Ready for your\nnext question?" else "Pick up where\nyou left off.",
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(active?.let { "${it.first} of ${it.second} answered in your saved block" }
                ?: "Build a block around what you want to learn. Review your answers and keep your progress.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Button(onClick = onOpen, shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
                Text(if (active == null) "Open Qbank" else "Continue practice")
                Spacer(Modifier.width(16.dp))
                Icon(medosIcon(MedosIcon.ChevronRight, iconStyle), null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun RecentReading(
    recents: List<RecentsStore.Recent>,
    iconStyle: com.example.myapplication.data.IconStyle,
    onOpen: (SearchSource, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HomeSectionTitle("Continue reading")
        if (recents.isEmpty()) {
            MedosCard {
                Text("Articles and books you open will appear here.", color = appTextSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        } else recents.take(3).forEach { recent ->
            MedosCardRow(
                title = recent.title,
                subtitle = recent.source.displayName(),
                icon = medosIcon(MedosIcon.History, iconStyle),
                onClick = { onOpen(recent.source, recent.id) },
                trailing = { Icon(medosIcon(MedosIcon.ChevronRight, iconStyle), null, tint = appTextSecondary, modifier = Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
private fun HomeSectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        color = appOnBg, modifier = Modifier.semantics { heading() })
}

@Composable
private fun HomeTool(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    MedosCard(modifier = modifier.heightIn(min = 84.dp), onClick = onClick) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(
                label,
                color = appOnSurface,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
