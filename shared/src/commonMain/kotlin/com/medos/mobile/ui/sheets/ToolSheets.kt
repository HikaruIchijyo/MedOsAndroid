package com.medos.mobile.ui.sheets

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.rememberShareAction
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.screens.tone
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.ThemeMode
import kotlin.math.roundToInt

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ───────────────────────── Open tabs ─────────────────────────
@Composable
fun OpenTabsSheet(
    topics: List<OpenTopic>, activeId: String,
    onSelect: (OpenTopic) -> Unit, onClose: (OpenTopic) -> Unit, onCloseAll: () -> Unit, onNew: () -> Unit,
) {
    SheetColumn {
        SheetHeader("Open tabs", "${topics.size} topics") {
            OutlinedButton(onCloseAll, enabled = topics.isNotEmpty(), shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Text("Close all") }
        }
        val cells: List<OpenTopic?> = topics + null
        cells.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { t ->
                    if (t == null) NewTabCard(Modifier.weight(1f), onNew)
                    else TabCard(t, t.id == activeId, Modifier.weight(1f), { onSelect(t) }, { onClose(t) })
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TabCard(t: OpenTopic, active: Boolean, modifier: Modifier, onClick: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    Column(
        modifier.clip(shape).background(cs.surfaceContainerLow).border(if (active) 2.dp else 1.dp, if (active) cs.primary else cs.outlineVariant, shape)
            .clickable(onClick = onClick).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest)) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.7f, 0.95f, 0.5f).forEach { w -> Box(Modifier.fillMaxWidth(w).height(6.dp).clip(CircleShape).background(cs.outlineVariant)) }
            }
            IconButton(onClose, Modifier.align(Alignment.TopEnd).size(30.dp)) { Icon(Icons.Rounded.Close, "Close ${t.title}", Modifier.size(16.dp), tint = cs.onSurfaceVariant) }
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(t.source, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun NewTabCard(modifier: Modifier, onClick: () -> Unit) {
    val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Column(
        modifier.height(138.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onClick).drawBehind {
            drawRoundRect(line, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Add, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("New tab", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────── Quick peek ─────────────────────────
@Composable
fun QuickPeekSheet(item: ContentItem, related: List<ContentItem>, onOpen: () -> Unit, onOpenRelated: (ContentItem) -> Unit, onSave: () -> Unit, saved: Boolean) {
    val share = rememberShareAction()
    val tone = item.source.tone()
    val cs = MaterialTheme.colorScheme
    SheetColumn {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconChip(item.source.icon(), tone, size = 52.dp)
            Column {
                Text(item.title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 30.sp))
                Text("${item.source.label} · ${item.kind}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        MedCard { Text(item.summary.ifBlank { "No preview available for this item." }, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
        if (item.facts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item.facts.forEach { f ->
                Text(
                    f, Modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MedButton("Open", onOpen, Modifier.weight(1f), primary = true, icon = Icons.Rounded.MenuBook)
            MedButton(if (saved) "Saved" else "Save", onSave, Modifier.weight(1f), icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder)
            MedButton("", { share("${item.title} · ${item.source.label}") }, Modifier.weight(1f), icon = Icons.Rounded.Share)
        }
        if (related.isNotEmpty()) Section("Related") {
            related.forEach { r -> ItemCard(r.source.icon(), r.source.tone(), r.title, r.source.label, { onOpenRelated(r) }) }
        }
    }
}

fun Source.icon() = when (this) {
    Source.UpToDate -> Icons.Rounded.Description; Source.Drugs -> Icons.Rounded.Medication
    Source.Calculators -> Icons.Rounded.Calculate; Source.QBank -> Icons.Rounded.Quiz
    Source.Glossary -> Icons.Rounded.Translate
}

// ───────────────────────── Calc result ─────────────────────────
@Composable
fun CalcResultSheet(calc: CalcState, history: List<CalcHistory>, onNote: () -> Unit) {
    val x = Med.extras
    val clipboard = LocalClipboardManager.current
    val share = rememberShareAction()
    val v = calc.egfr
    SheetColumn {
        SheetHeader("Result", "eGFR (CKD-EPI 2021)")
        MedCard {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (v == null) Text("Enter age and creatinine", style = MaterialTheme.typography.bodyLarge)
                else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${v.roundToInt()}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 56.sp, lineHeight = 60.sp))
                        Muted("mL/min/1.73 m²", Modifier.padding(bottom = 10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusBadge("Stage ${calc.stageCode(v)}", x.green.fg, x.green.bg)
                        Muted(calc.stageLabel(v))
                    }
                }
            }
        }
        if (v != null) MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("What it means", style = MaterialTheme.typography.titleMedium)
                Muted(calc.meaning(v))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MedButton("Copy", { calc.resultText()?.let { clipboard.setText(AnnotatedString(it)) } }, Modifier.weight(1f), primary = true, icon = Icons.Rounded.ContentCopy)
            MedButton("Note", onNote, Modifier.weight(1f), icon = Icons.Rounded.StickyNote2)
            MedButton("", { calc.resultText()?.let(share) }, Modifier.weight(1f), icon = Icons.Rounded.Share)
        }
        Section("History") {
            history.take(6).forEach { h -> ItemCard(null, x.teal, "${h.value} · ${h.stage}", "${h.whenText} · ${h.meta}") }
        }
    }
}

// ───────────────────────── Drug dose ─────────────────────────
@Composable
fun DoseSheet(onOpenMonograph: () -> Unit) {
    val x = Med.extras
    val drug = remember { DoseData.drugs.first() }
    var rule by remember { mutableStateOf(drug.rules.first()) }
    var weight by remember { mutableStateOf("70") }
    val clipboard = LocalClipboardManager.current
    val result = DoseEngine.calculate(drug, rule, weight.toDoubleOrNull(), 78.0)
    SheetColumn {
        SheetHeader("Dose calculator", drug.name)
        SectionLabel("Indication")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            drug.rules.forEach { r -> FilterChip(r == rule, { rule = r }, { Text(r.indication) }) }
        }
        SectionLabel("Weight")
        OutlinedTextField(
            weight, { weight = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.fillMaxWidth(), singleLine = true,
            suffix = { Text("kg") }, shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        MedCard {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Muted("Recommended dose")
                if (result == null) Text("Enter a weight", style = MaterialTheme.typography.bodyLarge)
                else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${formatDose(result.doseMg)} IV", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 36.sp, lineHeight = 40.sp))
                        Muted("every ${result.intervalHours} hours", Modifier.padding(bottom = 6.dp))
                    }
                    Muted("Adjust if CrCl < 50 mL/min")
                }
            }
        }
        val warn = drug.interactions.first()
        val title = warn.substringBefore(":"); val body = warn.substringAfter(": ", warn)
        val shape = MaterialTheme.shapes.large
        Row(
            Modifier.fillMaxWidth().clip(shape).background(x.amber.fg.copy(alpha = 0.08f)).border(1.dp, x.amber.fg.copy(alpha = 0.55f), shape).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            IconChip(Icons.Rounded.WarningAmber, x.amber, size = 44.dp)
            Column { Text("$title interaction", style = MaterialTheme.typography.titleMedium); Muted(body) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MedButton("Open monograph", onOpenMonograph, Modifier.weight(1.6f), primary = true, icon = Icons.Rounded.MenuBook)
            MedButton("", { result?.let { clipboard.setText(AnnotatedString("${drug.name} ${rule.indication}: ${formatDose(it.doseMg)} every ${it.intervalHours} h")) } }, Modifier.weight(1f), icon = Icons.Rounded.ContentCopy)
        }
    }
}

fun formatDose(mg: Double): String =
    if (mg >= 1000) { val g = mg / 1000; if (g % 1.0 == 0.0) "${g.toInt()} g" else "${g.fmt(1)} g" } else "${mg.roundToInt()} mg"

// ───────────────────────── Reader tools ─────────────────────────
val ReaderOutline = listOf("Definition", "Initial assessment", "Severity", "Treatment")
/** LazyColumn item index of each outline section in ReaderScreen. */
val ReaderOutlineIndex = listOf(2, 3, 5, 7)

@Composable
fun ReaderToolsSheet(title: String, reader: ReaderState, settings: AppSettings, vm: AppViewModel, onClose: () -> Unit) {
    val x = Med.extras
    SheetColumn {
        SheetHeader("Reader tools", title) { IconButton(onClose) { Icon(Icons.Rounded.Close, "Close") } }
        SectionLabel("Outline")
        MedCard {
            ReaderOutline.forEachIndexed { i, name ->
                val on = i == reader.section
                Text(
                    name, Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { reader.section = i; reader.jumpTo = ReaderOutlineIndex[i]; onClose() }.padding(horizontal = 16.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                if (i < ReaderOutline.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        SectionLabel("Text")
        MedCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("A−", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(settings.readerScale, { vm.setScale(it) }, Modifier.weight(1f), valueRange = 0.8f..1.4f, steps = 5)
                    Text("A+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderFont.entries.forEach { f -> FilterChip(settings.readerFont == f, { vm.setFont(f) }, { Text(f.label) }) }
                }
            }
        }
        SectionLabel("Display")
        SwitchCard(Icons.Rounded.Visibility, x.blue, "Focus mode", "Hide the bars while reading", reader.focusMode, { reader.focusMode = it })
        ItemCard(Icons.Rounded.DarkMode, x.amber, "Theme", settings.themeMode.label, { vm.cycleTheme() }) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}
