package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.*
import kotlin.math.roundToInt

private fun fmtDose(mg: Double): String =
    if (mg >= 1000) { val g = mg / 1000; if (g % 1.0 == 0.0) "${g.toInt()} g" else "${g.fmt(1)} g" } else "${mg.roundToInt()} mg"

/** Turns a frequency_code or divisions_per_day into a human interval. */
private fun RealDoseRule.intervalHours(): Int? = when (frequencyCode?.lowercase()) {
    "qd", "daily" -> 24
    "bid" -> 12
    "tid" -> 8
    "qid" -> 6
    "q12h" -> 12
    "q8h" -> 8
    "q6h" -> 6
    "q24h" -> 24
    else -> divisionsPerDay?.let { d -> if (d > 0 && d <= 24) (24.0 / d).roundToInt() else null }
}

/** Apply the first matching renal tier (text factor like "250-500 mg q12h" is a note, not a multiplier). */
private data class RealDose(val doseLabel: String, val doseMg: Double?, val intervalHours: Int?, val note: String?, val capped: Boolean)

private fun computeDose(rule: RealDoseRule, drug: RealDrug, weight: Double?, crcl: Double?): RealDose? {
    if (weight == null || weight <= 0) return null
    val interval = rule.intervalHours() ?: 8
    var base: Double? = rule.fixedMg
    var label: String
    if (base == null && rule.perKgLowMg != null) {
        base = rule.perKgLowMg * weight
        label = "${fmtDose(base)} ${rule.doseUnit}"
    } else {
        label = if (base != null) "${fmtDose(base)} ${rule.doseUnit}" else "—"
    }
    var capped = false
    rule.maxPerDoseMg?.let { max ->
        if (base != null && base > max) { base = max; label = "${fmtDose(max)} ${rule.doseUnit}"; capped = true }
    }
    if (base == null) label = "weight-based (see rule)"

    var note: String? = null
    if (crcl != null) {
        val tier = drug.renal.firstOrNull { t ->
            (t.crclMax == null || crcl <= t.crclMax) && (t.crclMin == null || crcl >= t.crclMin) && t.text.isNotBlank()
        }
        if (tier != null) note = tier.text
    }
    return RealDose(label, base, interval, note, capped)
}

/**
 * Dose calculator UI backed by the bundled real drug subset. Every dose carries its source and
 * review status; unreviewed records are marked UNCONFIRMED and must be verified before prescribing.
 */
@Composable
fun DoseScreen(pilot: PilotRepository, onBack: () -> Unit, onOpenDrug: () -> Unit) {
    val x = Med.extras
    val drugs = remember { pilot.realDrugs() }
    var drug by remember(drugs) { mutableStateOf(drugs.firstOrNull()) }
    var rule by remember(drug) { mutableStateOf(drug?.rules?.firstOrNull()) }
    var weight by remember { mutableStateOf("70") }
    var crcl by remember { mutableStateOf("78") }
    val clipboard = LocalClipboardManager.current
    val result = remember(drug, rule, weight, crcl) {
        computeDose(rule ?: return@remember null, drug ?: return@remember null, weight.toDoubleOrNull(), crcl.toDoubleOrNull())
    }
    val confirmed = rule?.let { it.rxReady && it.reviewStatus == "reviewed" } ?: false

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = false, bottomBar = true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("Dose calculator", "Real drug reference · verify before prescribing", onBack) }
            if (drugs.isEmpty()) {
                item {
                    MedCard {
                        Text("No drug module is bundled on this platform. Download the drug data pack to use the calculator.",
                            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                item { SectionLabel("Drug") }
                item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drugs) { d -> FilterChip(d == drug, { drug = d; rule = d.rules.firstOrNull() }, { Text(d.name) }) } } }
                item { SectionLabel("Indication / rule") }
                item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drug?.rules ?: emptyList()) { r -> FilterChip(r === rule, { rule = r }, { Text(r.indication) }) } } }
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
                            if (result == null) Text("Enter a weight to calculate", style = MaterialTheme.typography.bodyLarge)
                            else {
                                Text(result.doseLabel, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp))
                                Text(result.intervalHours?.let { "every $it h" } ?: "interval see source", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (result.note != null) Text("Renal: ${result.note}", style = MaterialTheme.typography.labelMedium, color = x.amber.fg)
                                if (result.capped) Text("Capped at the per-dose maximum from the source.", style = MaterialTheme.typography.labelMedium, color = x.amber.fg)
                            }
                            Spacer(Modifier.height(4.dp))
                            if (confirmed) StatusBadge("Reviewed · rx-ready", x.green.fg, x.green.bg)
                            else StatusBadge("UNCONFIRMED — parsed dose, verify before use", x.amber.fg, x.amber.bg)
                        }
                    }
                }
                item {
                    val r = rule
                    MedCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Source", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${drug?.source} · ${r?.sourceName ?: "unknown source"} · ${r?.reviewStatus ?: "unreviewed"}",
                                style = MaterialTheme.typography.labelMedium)
                            if (r?.population != null) Text("Population: ${r.population}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(drug?.interactions ?: emptyList()) { t -> ItemCard(Icons.Rounded.WarningAmber, x.amber, t) }
            }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            MedButton("Monograph", onOpenDrug, Modifier.weight(1f), icon = Icons.Rounded.MenuBook)
            MedButton("Copy dose", {
                result?.let { clipboard.setText(AnnotatedString("${drug?.name}: ${it.doseLabel}" + (it.intervalHours?.let { h -> " every $h h" } ?: "") + " [unconfirmed — verify]")) }
            }, Modifier.weight(1.4f), primary = true, icon = Icons.Rounded.ContentCopy)
        }
    }
}
