package com.medos.mobile.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.PackTableRef
import com.medos.mobile.data.TablePage
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything one imported pack contains, table by table.
 *
 * Screens exist for the content the app understands (reader, drugs, Q-Bank). This is the honest
 * fallback for the rest: every table the pack declares can be opened and read row by row, exactly
 * as the source stored it, so importing a pack never hides data behind a missing screen.
 */
@Composable
fun PackScreen(repo: MedRepository, packId: String, onOpenTable: (relPath: String, table: String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    var tables by remember(packId) { mutableStateOf<List<PackTableRef>?>(null) }
    LaunchedEffect(packId) {
        tables = withContext(Dispatchers.IO) { repo.packTables(packId) }
    }
    val list = tables.orEmpty()
    val byFile = list.groupBy { it.relPath }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val title = list.firstOrNull()?.packTitle ?: packId
            ScreenHeader(title, "Tables in this pack", onBack)
        }
        if (tables == null) {
            item { Muted("Reading the pack…") }
        } else if (list.isEmpty()) {
            item {
                MedCard {
                    Text(
                        "This pack declares no tables. Open Settings › Data & packs to check what is installed.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            item {
                Muted(
                    "${list.size} tables in ${byFile.size} files. Rows are read from the pack as stored.",
                    Modifier.padding(horizontal = 4.dp),
                )
            }
            byFile.forEach { (rel, group) ->
                item { SectionLabel(rel.substringAfterLast('/')) }
                items(group.size) { i ->
                    val t = group[i]
                    ItemCard(
                        Icons.Rounded.TableChart, if (i % 2 == 0) x.blue else x.teal,
                        t.table, t.rows?.let { "$it rows" } ?: "row count not recorded",
                    ) { onOpenTable(t.relPath, t.table) }
                }
            }
        }
    }
}

/**
 * One table, one page of rows at a time. Wide tables scroll sideways; long values are cut on
 * screen but the pack keeps them whole.
 */
@Composable
fun TableScreen(
    repo: MedRepository, packId: String, relPath: String, table: String, onBack: () -> Unit,
) {
    val pageSize = 50
    val scope = rememberCoroutineScope()
    var page by remember(packId, relPath, table) { mutableStateOf<TablePage?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(packId, relPath, table) {
        page = null
        failed = false
        loading = true
        val first = withContext(Dispatchers.IO) { repo.tablePage(packId, relPath, table, 0, pageSize) }
        loading = false
        if (first == null) failed = true else page = first
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(table, relPath.substringAfterLast('/'), onBack)
        val p = page
        when {
            failed -> Muted("This table could not be read from the pack.", Modifier.padding(18.dp))
            p == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                Muted(
                    "Showing ${p.rows.size} of ${p.total ?: "?"} rows · ${p.columns.size} columns",
                    Modifier.padding(horizontal = 18.dp),
                )
                HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.weight(1f)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Row(Modifier.padding(vertical = 8.dp)) {
                        p.columns.forEach { c ->
                            Text(
                                c, Modifier.width(CellWidth).padding(horizontal = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    p.rows.forEachIndexed { i, row ->
                        Row(Modifier.padding(vertical = 6.dp)) {
                            row.forEach { cell ->
                                Text(
                                    cell ?: "∅", Modifier.width(CellWidth).padding(horizontal = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (cell == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 6, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (i < p.rows.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
                if (p.hasMore) {
                    Button(
                        onClick = {
                            if (loading) return@Button
                            loading = true
                            scope.launch {
                                val next = withContext(Dispatchers.IO) {
                                    repo.tablePage(packId, relPath, table, p.rows.size, pageSize)
                                }
                                loading = false
                                if (next != null) page = p.copy(rows = p.rows + next.rows)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        enabled = !loading,
                    ) { Text(if (loading) "Loading…" else "Load $pageSize more") }
                } else {
                    Muted("End of table", Modifier.padding(16.dp))
                }
            }
        }
    }
}

private val CellWidth = 180.dp

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
