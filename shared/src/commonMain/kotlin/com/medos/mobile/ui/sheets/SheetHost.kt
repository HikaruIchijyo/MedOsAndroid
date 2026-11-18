package com.medos.mobile.ui.sheets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.components.SheetHandle
import kotlinx.coroutines.launch

/** Every pop-up is one page. Phone: pages of a bottom sheet. Desktop: pages of the right drawer. */
sealed interface SheetPage {
    data object More : SheetPage
    data class Modules(val back: Boolean = true) : SheetPage
    data class Logs(val back: Boolean = true) : SheetPage
    data class ConfirmRemove(val module: Module, val back: Boolean) : SheetPage
    data object OpenTabs : SheetPage
    data object ReaderTools : SheetPage
    data object CalcResult : SheetPage
    data object DoseSheet : SheetPage
    data class Peek(val item: ContentItem) : SheetPage
}

/** Everything a sheet page might need. [onNavigate] closes the sheet first, [onClose] just closes it. */
class SheetEnv(
    val data: AppData, val settings: AppSettings, val vm: AppViewModel, val pilot: PilotRepository, val unpinned: List<Feature>,
    val onPage: (SheetPage?) -> Unit, val onNavigate: (String) -> Unit, val onClose: () -> Unit,
)

@Composable
fun SheetPageContent(p: SheetPage, env: SheetEnv) {
    val data = env.data
    val clipboard = LocalClipboardManager.current
    when (p) {
        SheetPage.More -> MoreSheet(env.unpinned, data.modules.count { it.installed }, data.logs.size, onOpenPage = env.onPage, onNavigate = env.onNavigate)
        is SheetPage.Modules -> ModulesSheet(
            data.modules, p.back, onBack = { env.onPage(SheetPage.More) },
            onInstall = { m ->
                data.modules.indexOfFirst { it.name == m.name }.takeIf { it >= 0 }?.let { data.modules[it] = m.copy(installed = true) }
                data.log(LogLevel.Info, "Modules", "${m.name} installed (${m.sizeMb.fmt(1)} MB)")
            },
            onRemove = { m -> env.onPage(SheetPage.ConfirmRemove(m, p.back)) },
            onRefresh = { data.log(LogLevel.Info, "Modules", "Checked for updates · all content is current") },
        )
        is SheetPage.Logs -> LogsSheet(
            data.logs, p.back, onBack = { env.onPage(SheetPage.More) }, onClear = { data.logs.clear() },
            onCopy = { clipboard.setText(AnnotatedString(data.logsAsText())) },
        )
        is SheetPage.ConfirmRemove -> ConfirmRemoveSheet(
            p.module, onCancel = { env.onPage(SheetPage.Modules(p.back)) },
            onConfirm = {
                data.modules.indexOfFirst { it.name == p.module.name }.takeIf { it >= 0 }?.let { data.modules[it] = data.modules[it].copy(installed = false) }
                data.log(LogLevel.Warn, "Modules", "${p.module.name} removed")
                env.onPage(SheetPage.Modules(p.back))
            },
        )
        SheetPage.OpenTabs -> OpenTabsSheet(
            data.openTopics, data.activeTopic,
            onSelect = { t -> data.activeTopic = t.id; env.onNavigate(t.route) },
            onClose = { t -> data.closeTopic(t.id) },
            onCloseAll = { data.openTopics.clear() },
            onNew = { env.onNavigate("search") },
        )
        SheetPage.ReaderTools -> ReaderToolsSheet("Hyponatremia: Evaluation of adults", data.reader, env.settings, env.vm, env.onClose)
        SheetPage.CalcResult -> CalcResultSheet(data.calc, data.calcHistory, onNote = data::saveCalcToHistory)
        SheetPage.DoseSheet -> DoseSheet(env.pilot, onOpenMonograph = { env.onNavigate("drug") })
        is SheetPage.Peek -> {
            var saved by remember(p.item.title) { mutableStateOf(false) }
            val related = remember(p.item) { SampleData.searchable.filter { it.title != p.item.title && it.source == p.item.source && it.summary.isNotBlank() || (it.source == Source.Calculators && p.item.title == "Hyponatremia") }.take(2) }
            QuickPeekSheet(
                p.item, related,
                onOpen = { env.onNavigate(if (p.item.source == Source.Drugs) "drug" else if (p.item.source == Source.Calculators) "egfr" else "reader") },
                onOpenRelated = { r -> env.onPage(SheetPage.Peek(r)) },
                onSave = { saved = !saved; data.log(LogLevel.Info, "Bookmarks", "${if (saved) "Saved" else "Removed"} ${p.item.title}") }, saved = saved,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheetHost(page: SheetPage?, data: AppData, settings: AppSettings, vm: AppViewModel, pilot: PilotRepository, unpinned: List<Feature>, onPage: (SheetPage?) -> Unit, onNavigate: (String) -> Unit) {
    if (page == null) return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close(after: () -> Unit = {}) { scope.launch { state.hide() }.invokeOnCompletion { onPage(null); after() } }
    val env = SheetEnv(data, settings, vm, pilot, unpinned, onPage, onNavigate = { r -> close { onNavigate(r) } }, onClose = { close() })

    ModalBottomSheet(
        onDismissRequest = { onPage(null) }, sheetState = state,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp,
        dragHandle = { SheetHandle() },
    ) {
        AnimatedContent(
            targetState = page, modifier = Modifier.fillMaxWidth(), label = "sheetPage",
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
        ) { p -> SheetPageContent(p, env) }
    }
}
