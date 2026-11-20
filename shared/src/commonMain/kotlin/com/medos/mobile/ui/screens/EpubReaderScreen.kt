package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.AppData
import com.medos.mobile.data.AppSettings
import com.medos.mobile.data.AppViewModel
import com.medos.mobile.data.EpubBook
import com.medos.mobile.data.LibraryFile
import com.medos.mobile.data.ReaderFont
import com.medos.mobile.loadEpubBook
import com.medos.mobile.ui.components.BottomDock
import com.medos.mobile.ui.components.DockButton
import com.medos.mobile.ui.components.DockDivider
import com.medos.mobile.ui.components.LongPressText
import com.medos.mobile.ui.highlightSaved
import com.medos.mobile.ui.savedHighlights
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * A real in-app EPUB reader. The EPUB's spine is parsed to plain-text chapters; each chapter is one
 * continuous, scrollable page. The same exact-range highlight engine as the article reader is used,
 * so a passage saved here appears at that exact place when the book is opened again.
 */
@Composable
fun EpubReaderScreen(
    data: AppData,
    settings: AppSettings,
    vm: AppViewModel,
    book: LibraryFile,
    onBack: () -> Unit,
) {
    val epub by produceState<EpubBook?>(null, book.path) {
        value = withContext(Dispatchers.IO) { loadEpubBook(book.path) }
    }
    var chapter by rememberSaveable(book.path) {
        mutableIntStateOf(data.bookProgress[book.path]?.page ?: 0)
    }
    var showIndex by rememberSaveable(book.path) { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var indexQuery by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    val count = epub?.chapters?.size ?: 0
    LaunchedEffect(book.path, chapter, count) { data.rememberBookPosition(book.path, chapter, count) }
    LaunchedEffect(count) { if (count > 0 && chapter >= count) chapter = count - 1 }

    val scale = settings.readerScale
    val family = when (settings.readerFont) {
        ReaderFont.Sans -> FontFamily.Default
        ReaderFont.Serif -> FontFamily.Serif
        ReaderFont.Mono -> FontFamily.Monospace
    }
    val body = (16f * scale).sp
    val line = (26f * scale).sp

    val current = epub?.chapters?.getOrNull(chapter)
    val x = Med.extras
    val locator = "epub:${book.path}:$chapter"
    val source = "EPUB: ${book.name}"
    val saved = remember(data.highlights.size, locator, source) {
        savedHighlights(data, locator, source)
    }
    val marked = remember(current?.text, saved, find) {
        val text = current?.text.orEmpty()
        val terms = if (data.reader.highlighting && find.trim().length >= 2) listOf(find.trim()) else emptyList()
        highlightSaved(text, saved, x.amber.fg, terms)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                androidx.compose.material3.IconButton(onBack) { androidx.compose.material3.Icon(Icons.Rounded.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {
                    Text(book.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            epub == null -> "Opening…"
                            count == 0 -> "No readable chapters"
                            else -> "${current?.title ?: "Chapter"} · ${chapter + 1} of $count"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.FilledTonalIconButton({ find = if (find.isBlank()) find else "" }) {
                    androidx.compose.material3.Icon(Icons.Rounded.Search, "Find in book")
                }
                androidx.compose.material3.FilledTonalIconButton({ showIndex = true }) {
                    androidx.compose.material3.Icon(Icons.Rounded.List, "Chapters")
                }
            }

            if (find.isNotBlank()) {
                OutlinedTextField(
                    find, { find = it },
                    label = { Text("Find in this chapter") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
                when {
                    epub == null -> Row(
                        Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                        Text("Opening this EPUB…", style = MaterialTheme.typography.bodyMedium)
                    }
                    count == 0 -> Text(
                        "This EPUB has no readable chapters. It may be encrypted or damaged; the file itself was not changed.",
                        Modifier.align(Alignment.Center).padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Column(
                        Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = 12.dp),
                    ) {
                        Text(
                            current?.title.orEmpty(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 12.dp))
                        LongPressText(
                            text = marked,
                            source = source,
                            locator = locator,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = body, lineHeight = line, fontFamily = family,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
                        Spacer(Modifier.height(40.dp))
                    }
                }
            }

            BottomDock(Modifier.align(Alignment.CenterHorizontally)) {
                DockButton(Icons.Rounded.ArrowBackIosNew) { chapter = (chapter - 1).coerceAtLeast(0) }
                Text("${if (count == 0) 0 else chapter + 1} / $count", style = MaterialTheme.typography.labelMedium)
                DockButton(Icons.Rounded.ArrowForwardIos) { chapter = (chapter + 1).coerceAtMost(count - 1) }
                DockDivider()
                DockButton(Icons.Rounded.Remove) { vm.setScale(scale - 0.1f) }
                Text("${(scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                DockButton(Icons.Rounded.Add) { vm.setScale(scale + 0.1f) }
                DockDivider()
                DockButton(Icons.Rounded.List, "Index", active = showIndex) { showIndex = true }
            }
        }
    }

    if (showIndex) {
        AlertDialog(
            onDismissRequest = { showIndex = false },
            title = { Text("Chapters") },
            text = {
                val chapters = epub?.chapters.orEmpty()
                val shown = remember(indexQuery, chapters) {
                    if (indexQuery.isBlank()) chapters
                    else chapters.filter { it.title.contains(indexQuery.trim(), true) }
                }
                Column {
                    OutlinedTextField(
                        indexQuery, { indexQuery = it },
                        label = { Text("Find a chapter") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        itemsIndexed(shown) { i, ch ->
                            val actual = chapters.indexOf(ch)
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (actual == chapter) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                    )
                                    .clickable { chapter = actual; showIndex = false }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${actual + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(6.dp))
                                Text(ch.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ showIndex = false }) { Text("Close") } },
        )
    }
}
