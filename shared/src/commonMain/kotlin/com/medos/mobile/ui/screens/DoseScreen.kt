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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.data.*
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.rememberLiveDosing
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.*

/**
 * Dose calculator over the drug reference pack's verbatim rules. A rule's basis (fixed vs mg/kg, per dose vs
 * per day) is shown with the result, and unreviewed doses stay marked UNCONFIRMED.
 */
@Composable
fun DoseScreen(repo: MedRepository, onBack: () -> Unit, onOpenDrug: () -> Unit) {
    val x = Med.extras
    val rd = LocalRepoData.current
    val drugs = rd.drugs
    // A cached snapshot paints drug identities only. Never pass empty/cached rules to the engine:
    // ask for the live read on demand and keep this screen in a refreshing state until it lands.
    val live = rememberLiveDosing(rd)
    var drug by remember(live, drugs) { mutableStateOf(if (live) drugs.firstOrNull() else null) }
    var population by remember { mutableStateOf(DosePopulation.Adult) }
    val rules = remember(live, drug, population) {
        if (live) drug?.let { rulesForPopulation(it, population) } ?: emptyList() else emptyList()
    }
    var rule by remember(live, drug, population) { mutableStateOf(rules.firstOrNull()) }
    var weight by remember { mutableStateOf("") }
    var crcl by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val result = remember(live, drug, rule, weight, crcl) {
        if (!live) return@remember null
        val d = drug ?: return@remember null
        val r = rule ?: return@remember null
        RealDoseEngine.compute(d, r, weight.toDoubleOrNull(), crcl.toDoubleOrNull())
    }
    val confirmed = rule?.let { it.rxReady && it.reviewStatus.equals("reviewed", ignoreCase = true) } ?: false

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = false, bottomBar = true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("Dose calculator", "Real drug reference · verify before prescribing", onBack) }
            if (!live) {
                item {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Refreshing dosing data…", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (drugs.isEmpty()) {
                item {
                    MedCard {
                        Text("No drug data is available on this device. Import the Drug reference pack in Settings › Modules.",
                            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                item { SectionLabel("Drug") }
                item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drugs) { d -> FilterChip(d == drug, { drug = d }, { Text(d.name) }) } } }
                item { SectionLabel("Population / dose basis") }
                item { Segmented(DosePopulation.entries, population, { it.label }, { population = it }) }
                item { SectionLabel("Indication / rule") }
                item {
                    if (rules.isEmpty()) {
                        Text(
                            "This drug has no ${population.label.lowercase()} dosing rule in the pack. Choose another population or drug.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(rules) { r -> FilterChip(r === rule, { rule = r }, { Text(r.indication) }) }
                        }
                    }
                }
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
                            if (result == null) Text(
                                if (rule == null) "No dosing rule to calculate from" else "Enter a weight to calculate",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            else {
                                Text(result.doseLabel, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp))
                                Text(result.intervalHours?.let { "every $it h" } ?: "interval from source", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(result.basis, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(result.dailyLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (result.note != null) Text("Renal: ${result.note}", style = MaterialTheme.typography.labelMedium, color = x.amber.fg)
                                result.warnings.forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = x.amber.fg) }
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
                            Text("${drug?.source} · ${r?.sourceName ?: "unknown"} · ${r?.reviewStatus ?: "unreviewed"}",
                                style = MaterialTheme.typography.labelMedium)
                            if (r != null) {
                                Text("Population: ${r.population} · basis: ${r.doseBasis ?: "not stated"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (r.minAgeYears != null || r.maxAgeYears != null)
                                    Text("Age range: ${r.minAgeYears?.toString() ?: "0"}–${r.maxAgeYears?.toString() ?: "any"} years", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (r.maxWeightKg != null) Text("Max weight: ${r.maxWeightKg} kg", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                items(drug?.interactions ?: emptyList()) { t -> ItemCard(Icons.Rounded.WarningAmber, x.amber, t) }
            }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            MedButton("Monograph", onOpenDrug, Modifier.weight(1f), tonal = true, icon = Icons.Rounded.MenuBook)
            MedButton("Copy dose", {
                result?.let {
                    clipboard.setText(AnnotatedString(
                        "${drug?.name}: ${it.doseLabel}" +
                            (it.intervalHours?.let { h -> " every $h h" } ?: "") +
                            " (${it.basis})\n${it.dailyLabel}" +
                            (it.note?.let { n -> "\nRenal: $n" } ?: "") +
                            it.warnings.joinToString("") { w -> "\n$w" } +
                            // Only say a dose is unconfirmed when it really is.
                            if (confirmed) "\nReviewed · rx-ready" else "\nUNCONFIRMED — verify before use",
                    ))
                }
            }, Modifier.weight(1.4f), primary = true, icon = Icons.Rounded.ContentCopy, enabled = result != null)
        }
    }
}
