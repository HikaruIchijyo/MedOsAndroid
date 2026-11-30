package com.example.myapplication.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    onToggleTheme: () -> Unit,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = { onNavigateToTab(Screen.Search) },
    onOpenSync: () -> Unit = {},
) {
    val context = LocalContext.current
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
                verticalArrangement = Arrangement.spacedBy(28.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("MedOS", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                                color = appOnBg, modifier = Modifier.semantics { heading() })
                            Text("Your study, in one place.", style = MaterialTheme.typography.bodyMedium, color = appTextSecondary)
                        }
                        IconButton(onClick = onOpenSync) { Icon(Icons.Outlined.Devices, "Connect to laptop", tint = appTextSecondary) }
                        IconButton(onClick = onToggleTheme) {
                            Icon(if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                if (isDarkTheme) "Switch to light mode" else "Switch to dark mode", tint = appTextSecondary)
                        }
                    }
                }
                item {
                    Surface(onClick = onOpenSearch, shape = RoundedCornerShape(18.dp), color = appSurfaceVariant) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 19.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text("Search your medical library", Modifier.weight(1f), color = appTextSecondary, style = MaterialTheme.typography.bodyLarge)
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = appTextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                item {
                    if (expanded) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        StudyHomeCard(activeBlock, { onNavigateToTab(Screen.Qbank) }, Modifier.weight(1.05f))
                        RecentReading(recents, onNavigateToItem, Modifier.weight(1f))
                    } else StudyHomeCard(activeBlock, { onNavigateToTab(Screen.Qbank) })
                }
                if (!expanded) item { RecentReading(recents, onNavigateToItem) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HomeSectionTitle("Explore your library")
                        HomeLink("Clinical reference", "UpToDate, AMBOSS, UWorld and drugs", Icons.Outlined.MenuBook) { onNavigateToTab(Screen.Clinical) }
                        HorizontalDivider(color = appBorder.copy(alpha = .5f))
                        HomeLink("Books & First Aid", "Your reading, saved in one place", Icons.Outlined.LibraryBooks) { onNavigateToTab(Screen.Library) }
                    }
                }
                item {
                    HomeSectionTitle("Tools when you need them")
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HomeTool("Calculators", Icons.Outlined.Calculate, Modifier.weight(1f)) { onNavigateToTab(Screen.Calculators) }
                        HomeTool("Drugs", Icons.Outlined.Medication, Modifier.weight(1f)) { onNavigateToItem(SearchSource.DRUGS, "") }
                        HomeTool("ACLS", Icons.Outlined.Emergency, Modifier.weight(1f)) { onNavigateToTab(Screen.Emergency) }
                        HomeTool("Storage", Icons.Outlined.FolderOpen, Modifier.weight(1f)) { onNavigateToTab(Screen.Storage) }
                    }
                }
                item { Text("Your content stays on this device. Connect to your laptop to sync study progress.",
                    style = MaterialTheme.typography.bodySmall, color = appTextSecondary, modifier = Modifier.padding(bottom = 10.dp)) }
            }
        }
    }
}

@Composable
private fun StudyHomeCard(active: Pair<Int, Int>?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.School, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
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
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun RecentReading(recents: List<RecentsStore.Recent>, onOpen: (SearchSource, String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HomeSectionTitle("Continue reading")
        if (recents.isEmpty()) Text("Articles and books you open will appear here.", color = appTextSecondary, style = MaterialTheme.typography.bodyMedium)
        else recents.take(3).forEachIndexed { index, recent ->
            HomeLink(recent.title, recent.source.displayName(), Icons.Outlined.History) { onOpen(recent.source, recent.id) }
            if (index < minOf(2, recents.lastIndex)) HorizontalDivider(color = appBorder.copy(alpha = .5f))
        }
    }
}

@Composable
private fun HomeSectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        color = appOnBg, modifier = Modifier.semantics { heading() })
}

@Composable
private fun HomeLink(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(onClick = onClick, color = appBg, shape = RoundedCornerShape(10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = appOnBg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = appTextSecondary)
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = appTextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun HomeTool(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, color = appSurface, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(horizontal = 3.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(label, color = appOnSurface, style = MaterialTheme.typography.labelMedium, maxLines = 2)
        }
    }
}
