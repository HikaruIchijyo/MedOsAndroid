package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private fun fmtDose(mg: Double): String =
    if (mg >= 1000) { val g = mg / 1000; if (g % 1.0 == 0.0) "${g.toInt()} g" else "${g.fmt(1)} g" } else "${mg.roundToInt()} mg"

/**
 * Dose calculator UI. Logic is in data/Dose.kt (DoseEngine). Records must come from a verified source.
 */
@Composable
fun DoseScreen(onBack: () -> Unit, onOpenDrug: () -> Unit) {
    val x = Med.extras
    var drug by remember { mutableStateOf(DoseData.drugs.first()) }
    var rule by remember(drug) { mutableStateOf(drug.rules.first()) }
    var weight by remember { mutableStateOf("70") }
    var crcl by remember { mutableStateOf("78") }
    val clipboard = LocalClipboardManager.current
    val result = DoseEngine.calculate(drug, rule, weight.toDoubleOrNull(), crcl.toDoubleOrNull())

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = false, bottomBar = true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("Dose calculator", "Weight, renal function and indication", onBack) }
            item { SectionLabel("Drug") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(DoseData.drugs) { d -> FilterChip(d == drug, { drug = d }, { Text(d.name) }) } } }
            item { SectionLabel("Indication") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drug.rules) { r -> FilterChip(r == rule, { rule = r }, { Text(r.indication) }) } } }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(weight, { weight = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.weight(1f), label = { Text("Weight (kg)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(crcl, { crcl = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.weight(1f), label = { Text("CrCl (mL/min)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            }
            item {
                MedCard {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Recommended dose", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (result == null) Text("Enter weight and CrCl", style = MaterialTheme.typography.bodyLarge)
                        else {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${fmtDose(result.doseMg)} IV", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 36.sp))
                                Text("every ${result.intervalHours} h", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            MedProgress((result.dailyMg / result.maxDailyMg).toFloat(), Modifier.padding(top = 4.dp), x.violet.fg)
                            Text("${fmtDose(result.dailyMg)}/day of ${fmtDose(result.maxDailyMg)} maximum", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (result.renalNote != null) StatusBadge(result.renalNote, x.amber.fg, x.amber.bg) else StatusBadge("No renal adjustment", x.green.fg, x.green.bg)
                            if (result.cappedAtMax) Text("Dose reduced to stay within the daily maximum.", style = MaterialTheme.typography.labelMedium, color = x.amber.fg)
                        }
                    }
                }
            }
            items(drug.interactions) { t -> ItemCard(Icons.Rounded.WarningAmber, x.amber, t) }
            item {
                MedCard {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.VerifiedUser, null, tint = x.green.fg, modifier = Modifier.size(18.dp))
                        Text("Source: ${drug.source} · ${drug.version}. Verify against local protocol before prescribing.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            MedButton("Monograph", onOpenDrug, Modifier.weight(1f), icon = Icons.Rounded.MenuBook)
            MedButton("Copy dose", {
                result?.let { clipboard.setText(AnnotatedString("${drug.name} ${rule.indication}: ${fmtDose(it.doseMg)} every ${it.intervalHours} h")) }
            }, Modifier.weight(1.4f), primary = true, icon = Icons.Rounded.ContentCopy)
        }
    }
}
