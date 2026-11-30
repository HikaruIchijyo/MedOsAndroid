package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.ArticleOutlineItem
import com.example.myapplication.data.RelatedContentRepository
import com.example.myapplication.data.RelatedContentRepository.RelatedItem
import com.example.myapplication.data.RelatedContentResult
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun sourceColor(source: String): Color = when (source) {
    "utd" -> MedGreen
    "amboss" -> MedTeal
    "drugs" -> MedPurple
    "firstaid" -> MedPink
    "qbank" -> MedOrange
    "diseases" -> MedRed
    "uworld", "books" -> MedCyan
    else -> MedCyan
}

private fun sourceLabel(source: String): String = when (source) {
    "utd" -> "UpToDate"
    "amboss" -> "AMBOSS"
    "drugs" -> "Drugs"
    "firstaid" -> "First Aid"
    "qbank" -> "QBank"
    "uworld" -> "UWorld Lib"
    "books" -> "Library"
    "diseases" -> "Diseases"
    else -> source.replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConceptLinksSheet(
    title: String,
    cuis: List<String>,
    onOpenItem: (RelatedItem) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var result by remember(cuis) { mutableStateOf<RelatedContentResult?>(null) }
    var retryNonce by remember(cuis) { mutableIntStateOf(0) }
    LaunchedEffect(cuis, retryNonce) {
        result = null
        result = withContext(Dispatchers.IO) {
            RelatedContentRepository.relatedForCuis(context, cuis)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = appSurface) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Text(
                "$title — related across MedOS",
                color = appOnSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 10.dp), maxLines = 2
            )
            RelatedItemsBody(
                result,
                MedTeal,
                onOpen = { item -> onDismiss(); onOpenItem(item) },
                onRetry = { retryNonce += 1 },
            )
        }
    }
}

@Composable
private fun RelatedItemsBody(
    result: RelatedContentResult?,
    accent: Color,
    onOpen: (RelatedItem) -> Unit,
    onRetry: () -> Unit,
) {
    when (result) {
        null -> Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
            CircularProgressIndicator(color = accent)
        }
        RelatedContentResult.Empty -> {
            Text(
                "No linked topics found.",
                color = appTextSecondary, fontSize = 14.sp,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        }
        is RelatedContentResult.Failure -> Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(result.message, color = appTextSecondary, fontSize = 14.sp)
            OutlinedButton(onClick = onRetry) { Text("Retry") }
        }
        is RelatedContentResult.Success -> {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                items(result.items) { item ->
                    val sc = sourceColor(item.source)
                    Card(
                        onClick = { onOpen(item) },
                        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(4.dp, 34.dp).background(sc, RoundedCornerShape(2.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    sourceLabel(item.source).uppercase(),
                                    color = sc, fontSize = 10.sp, fontWeight = FontWeight.Bold
                                )
                                Text(
                                    item.title,
                                    color = appOnSurface, fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium, maxLines = 2
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reader hub: **Outline** (current article section index) + **Related** (cross-MedOS).
 * Matches the desktop UpToDate side-panel split of Outline vs Libraries/Related.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelatedContentButton(
    source: String,
    docId: String?,
    accent: Color,
    onOpen: (String) -> Unit,
    outline: List<ArticleOutlineItem> = emptyList(),
    onOutlineClick: (ArticleOutlineItem) -> Unit = {}
) {
    if (docId.isNullOrBlank()) return
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var relatedResult by remember(source, docId) { mutableStateOf<RelatedContentResult?>(null) }
    var retryNonce by remember(source, docId) { mutableIntStateOf(0) }
    var selectedSource by remember(source, docId) { mutableStateOf<String?>(null) }
    var tab by remember(source, docId, outline) {
        mutableStateOf(if (outline.isNotEmpty()) 0 else 1)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        ReaderSourceSwitcher(
            currentSourceName = source,
            currentId = docId,
            onOpen = onOpen,
            compact = true,
        )
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.Hub, contentDescription = "Outline & related content", tint = accent)
        }
    }

    if (open) {
        LaunchedEffect(source, docId, retryNonce) {
            relatedResult = null
            relatedResult = withContext(Dispatchers.IO) {
                RelatedContentRepository.relatedFor(context, source, docId)
            }
        }
        ModalBottomSheet(onDismissRequest = { open = false }, containerColor = appSurface) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Text(
                    "Article tools",
                    color = appOnSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
                Text(
                    "Viewing ${sourceLabel(source)}",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                TabRow(
                    selectedTabIndex = tab,
                    containerColor = appSurface,
                    contentColor = accent
                ) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = {
                            Text(
                                "Outline" + if (outline.isNotEmpty()) " (${outline.size})" else "",
                                fontSize = 13.sp
                            )
                        }
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = {
                            Text(
                                "Related" + ((relatedResult as? RelatedContentResult.Success)?.items?.let { " (${it.size})" } ?: ""),
                                fontSize = 13.sp
                            )
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))

                when (tab) {
                    0 -> {
                        if (outline.isEmpty()) {
                            Text(
                                "No section index for this article yet.",
                                color = appTextSecondary,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 16.dp)
                            )
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(bottom = 28.dp)
                            ) {
                                items(outline) { item ->
                                    Card(
                                        onClick = {
                                            open = false
                                            onOutlineClick(item)
                                        },
                                        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            Modifier.padding(
                                                start = (12 + (item.level - 1).coerceAtLeast(0) * 12).dp,
                                                top = 12.dp,
                                                end = 12.dp,
                                                bottom = 12.dp
                                            ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                Modifier
                                                    .size(4.dp, 28.dp)
                                                    .background(accent, RoundedCornerShape(2.dp))
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                item.title,
                                                color = appOnSurface,
                                                fontSize = 14.sp,
                                                fontWeight = if (item.level <= 1) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 2
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> when (val result = relatedResult) {
                        null -> Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
                            CircularProgressIndicator(color = accent)
                        }
                        RelatedContentResult.Empty -> Text(
                            "No linked topics found for this article.",
                            color = appTextSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                        is RelatedContentResult.Failure -> Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 16.dp),
                        ) {
                            Text(result.message, color = appTextSecondary, fontSize = 14.sp)
                            OutlinedButton(onClick = { retryNonce += 1 }) { Text("Retry") }
                        }
                        is RelatedContentResult.Success -> {
                            val list = result.items
                            val sources = list.groupingBy { it.source }.eachCount()
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 10.dp)
                            ) {
                                item {
                                    FilterChip(
                                        selected = selectedSource == null,
                                        onClick = { selectedSource = null },
                                        label = { Text("All ${list.size}") }
                                    )
                                }
                                sources.forEach { (itemSource, count) ->
                                    item {
                                        FilterChip(
                                            selected = selectedSource == itemSource,
                                            onClick = {
                                                selectedSource =
                                                    if (selectedSource == itemSource) null else itemSource
                                            },
                                            label = { Text("${sourceLabel(itemSource)} $count") }
                                        )
                                    }
                                }
                            }
                            val visible = selectedSource?.let { selected ->
                                list.filter { it.source == selected }
                            } ?: list
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 28.dp)
                            ) {
                                items(visible) { item ->
                                    val sc = sourceColor(item.source)
                                    Card(
                                        onClick = { open = false; onOpen(item.url) },
                                        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                Modifier
                                                    .size(4.dp, 34.dp)
                                                    .background(sc, RoundedCornerShape(2.dp))
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    sourceLabel(item.source).uppercase(),
                                                    color = sc,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    item.title,
                                                    color = appOnSurface,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 2
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
