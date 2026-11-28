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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.HighlightOff
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.medos.mobile.data.EpubRow
import com.medos.mobile.data.EpubTextChunk
import com.medos.mobile.data.LibraryFile
import com.medos.mobile.data.ReaderFont
import com.medos.mobile.data.readingRows
import com.medos.mobile.loadEpubBook
import com.medos.mobile.ui.components.BottomDock
import com.medos.mobile.ui.components.DockButton
import com.medos.mobile.ui.components.DockDivider
import com.medos.mobile.ui.components.LongPressText
import com.medos.mobile.ui.highlightSaved
import com.medos.mobile.ui.highlightsForChunk
import com.medos.mobile.ui.sheets.ReaderToolsSheet
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** One IO parse yields the book plus the row metadata the LazyColumn needs. */
private data class LoadedEpub(val book: EpubBook, val rows: List<EpubRow>, val chapterAt: IntArray)

/**
 * A real in-app EPUB reader. The spine is flattened into one continuous list: every chapter is a
 * heading plus its selectable body inside a single [LazyColumn], so scrolling never stops at a
 * chapter boundary and one scroll position covers the whole book. Text tools, outline, focus mode
 * and theme come from the same Reader tools sheet as the normal reader.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubReaderScreen(
    data: AppData,
    settings: AppSettings,
    vm: AppViewModel,
    book: LibraryFile,
    onBack: () -> Unit,
) {
    // Parse and flatten the spine on IO. readingRows() scans and splits every chapter, so doing it
    // in composition stalled the first frame of large books; the maps are ready before the list is.
    val loaded by produceState<LoadedEpub?>(null, book.path) {
        value = withContext(Dispatchers.IO) {
            loadEpubBook(book.path)?.let { parsed ->
                val rows = parsed.readingRows()
                LoadedEpub(parsed, rows, IntArray(rows.size) { rows[it].chapter })
            }
        }
    }
    val epub = loaded?.book
    val count = epub?.chapters?.size ?: 0
    // Heading + small body chunks. A whole chapter used to be one native TextView with thousands of
    // spans; LazyColumn now only composes the few slices actually on screen.
    val rows = remember(loaded) { loaded?.rows.orEmpty() }
    val chapterAt = remember(loaded) { loaded?.chapterAt ?: IntArray(0) }
    fun itemForChapter(target: Int): Int {
        if (count == 0) return 0
        val wanted = target.coerceIn(0, count - 1)
        return rows.indexOfFirst { it.chapter == wanted }.takeIf { it >= 0 } ?: 0
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var chapter by rememberSaveable(book.path) {
        mutableIntStateOf(data.bookProgress[book.path]?.page ?: 0)
    }
    var showIndex by rememberSaveable(book.path) { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var indexQuery by remember { mutableStateOf("") }
    var toolsOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val reader = data.reader

    fun goTo(target: Int) {
        if (count == 0) return
        val wanted = target.coerceIn(0, count - 1)
        chapter = wanted
        scope.launch { listState.scrollToItem(itemForChapter(wanted)) }
    }

    // Restore the saved chapter once the book has parsed. Rows are heading + body slices, so the
    // chapter is mapped to its first row instead of assuming one item per chapter.
    var restored by remember(book.path) { mutableStateOf(false) }
    LaunchedEffect(count, rows) {
        if (count > 0 && !restored && rows.isNotEmpty()) {
            val target = (data.bookProgress[book.path]?.page ?: 0).coerceIn(0, count - 1)
            chapter = target
            listState.scrollToItem(itemForChapter(target))
            restored = true
        }
    }
    LaunchedEffect(book.path, chapter, count) {
        if (count > 0) {
            // A scroll crosses many chapter boundaries; writing the reading position on each one
            // used to hit storage in the middle of the gesture. Wait until the scroll settles.
            delay(350)
            data.rememberBookPosition(book.path, chapter, count)
        }
    }
    // One scroll position for the whole book: the chapter owning the top row is the progress.
    LaunchedEffect(count, chapterAt) {
        if (count == 0) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
            val visible = chapterAt.getOrElse(index) { 0 }.coerceIn(0, count - 1)
            if (visible != chapter) chapter = visible
        }
    }

    val scale = settings.readerScale
    val family = when (settings.readerFont) {
        ReaderFont.Sans -> FontFamily.Default
        ReaderFont.Serif -> FontFamily.Serif
        ReaderFont.Mono -> FontFamily.Monospace
    }
    val body = (16f * scale).sp
    val line = (26f * scale).sp
    val x = Med.extras
    val source = "EPUB: ${book.name}"
    val locatorPrefix = "epub:${book.path}:"
    // Group once instead of scanning every saved highlight for every chapter on every frame.
    val savedByChapter = remember(data.highlights.size, locatorPrefix) {
        data.highlights.filter { it.locator.startsWith(locatorPrefix) }
            .groupBy { it.locator }
    }
    // Keep the find term stable across recompositions: a fresh List here would invalidate every
    // chapter's remembered highlight text on each scroll frame and make the reader stutter.
    val findTerm = if (reader.highlighting && find.trim().length >= 2) find.trim() else ""
    val findTerms = remember(findTerm) { if (findTerm.isEmpty()) emptyList() else listOf(findTerm) }
    val current = epub?.chapters?.getOrNull(chapter)

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            if (!reader.focusMode) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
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
                            maxLines = 1,
                        )
                    }
                    FilledTonalIconButton({ findOpen = !findOpen; if (!findOpen) find = "" }) {
                        Icon(Icons.Rounded.Search, "Find in book")
                    }
                    FilledTonalIconButton({ showIndex = true }) {
                        Icon(Icons.Rounded.List, "Chapters")
                    }
                }
                if (findOpen) {
                    OutlinedTextField(
                        find, { find = it },
                        label = { Text("Find in this book") },
                        singleLine = true,
                        trailingIcon = {
                            if (find.isNotEmpty()) IconButton({ find = "" }) { Icon(Icons.Rounded.Close, "Clear") }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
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
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp,
                        ),
                    ) {
                        itemsIndexed(rows, key = { _, row -> row.key }) { _, row ->
                            when (row) {
                                is EpubRow.Heading -> Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                                    Text(
                                        row.title,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                                }
                                is EpubRow.Body -> {
                                    val chapterText = epub?.chapters?.getOrNull(row.chapter)?.text.orEmpty()
                                    val chapterLocator = "$locatorPrefix${row.chapter}"
                                    val saved = savedByChapter[chapterLocator].orEmpty()
                                    val bodyText = remember(chapterText, row.start, row.end) {
                                        chapterText.substring(row.start, row.end)
                                    }
                                    val chunk = remember(bodyText, row.start, row.end) {
                                        EpubTextChunk(row.start, row.end, bodyText)
                                    }
                                    val adapted = remember(chapterText, saved, chunk) {
                                        highlightsForChunk(saved, chapterText, chunk)
                                    }
                                    val marked = remember(bodyText, adapted, findTerms) {
                                        highlightSaved(bodyText, adapted, x.amber.fg, findTerms)
                                    }
                                    LongPressText(
                                        text = marked,
                                        source = source,
                                        locator = chapterLocator,
                                        offsetBase = row.start,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontSize = body, lineHeight = line, fontFamily = family,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (reader.focusMode) {
            FilledTonalIconButton(
                { reader.focusMode = false },
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
                shape = RoundedCornerShape(13.dp),
            ) { Icon(Icons.Rounded.CloseFullscreen, "Exit focus mode") }
        } else if (count > 0) {
            BottomDock(Modifier.align(Alignment.BottomCenter)) {
                DockButton(Icons.Rounded.ArrowBackIosNew) { goTo(chapter - 1) }
                Text("${chapter + 1} / $count", style = MaterialTheme.typography.labelMedium)
                DockButton(Icons.Rounded.ArrowForwardIos) { goTo(chapter + 1) }
                DockDivider()
                DockButton(Icons.Rounded.Remove) { vm.setScale(scale - 0.1f) }
                Text("${(scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                DockButton(Icons.Rounded.Add) { vm.setScale(scale + 0.1f) }
                DockDivider()
                DockButton(
                    if (reader.highlighting) Icons.Rounded.Highlight else Icons.Rounded.HighlightOff,
                    active = reader.highlighting,
                ) { reader.highlighting = !reader.highlighting }
                DockButton(Icons.Rounded.Tune) { toolsOpen = true }
            }
        }
    }

    if (toolsOpen) {
        ModalBottomSheet(
            onDismissRequest = { toolsOpen = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
        ) {
            ReaderToolsSheet(
                doc = null, reader = reader, settings = settings, vm = vm,
                onClose = { toolsOpen = false },
                title = book.name,
                outline = epub?.chapters?.map { it.title }.orEmpty(),
                outlineTitle = "Chapters",
                emptyOutline = "This EPUB has no readable chapters.",
                outlineSelected = chapter,
                onOutline = { target -> goTo(target) },
            )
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
                        itemsIndexed(shown) { _, ch ->
                            val actual = chapters.indexOf(ch)
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (actual == chapter) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                    )
                                    .clickable { showIndex = false; goTo(actual) }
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
