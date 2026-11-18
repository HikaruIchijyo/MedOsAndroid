package com.medos.mobile.data

import kotlin.math.roundToInt

fun formatMg(mg: Double): String = if (mg >= 1000) {
    val g = mg / 1000
    if (g % 1.0 == 0.0) "${g.toInt()} g" else "${(g * 10).roundToInt() / 10.0} g"
} else "${mg.roundToInt()} mg"

internal fun fmtNum(n: Double): String =
    if (n % 1.0 == 0.0) n.toInt().toString() else "${(n * 10).roundToInt() / 10.0}"

/** Translate the source frequency_code (or divisions_per_day) into an interval in hours. */
fun RealDoseRule.intervalHours(): Int? = when (frequencyCode?.lowercase()) {
    "qd", "daily" -> 24
    "bid" -> 12
    "tid" -> 8
    "qid" -> 6
    "q4h" -> 4
    "q6h" -> 6
    "q8h" -> 8
    "q12h" -> 12
    "q24h" -> 24
    else -> divisionsPerDay?.let { d -> if (d > 0 && d <= 24) (24.0 / d).roundToInt() else null }
}

/**
 * The adult-versus-pediatric choice is explicit, never inferred from weight: choosing a weight
 * band for a patient is a clinical decision the user must make themselves.
 */
enum class DosePopulation(val label: String, val key: String) {
    Adult("Adult · fixed", "adult"), Pediatric("Pediatric · mg/kg", "pediatric"),
}

/** Rules for the chosen population, preferring ones with a usable interval, then rx-ready ones. */
fun rulesForPopulation(drug: RealDrug, population: DosePopulation): List<RealDoseRule> =
    drug.rules.filter { it.population.equals(population.key, ignoreCase = true) }
        .ifEmpty {
            drug.rules.filter {
                if (population == DosePopulation.Pediatric) it.perKgLowMg != null else it.fixedMg != null
            }
        }
        .sortedWith(
            compareByDescending<RealDoseRule> { it.intervalHours() != null }
                .thenByDescending { it.rxReady },
        )

/** A calculated dose with its derivation, so the UI can show *why* a number was produced. */
data class RealDose(
    val doseLabel: String,
    val basis: String,
    val intervalHours: Int?,
    val dailyLabel: String,
    val note: String?,
    val capped: Boolean,
    val warnings: List<String>,
)

/**
 * Applies verbatim source rules. It never invents a dose: a rule must supply either a fixed dose
 * or a mg/kg amount. `dose_basis = per_day` mg/kg amounts are divided by the source's daily
 * divisions before display — treating them as per-dose would be a dosing error.
 */
object RealDoseEngine {
    fun compute(drug: RealDrug, rule: RealDoseRule, weightKg: Double?, crcl: Double?): RealDose? {
        if (weightKg == null || weightKg <= 0) return null
        val interval = rule.intervalHours()
        val divisions = rule.divisionsPerDay?.takeIf { it > 0 } ?: interval?.let { 24.0 / it }
        val warnings = mutableListOf<String>()

        var dose: Double
        var basis: String
        when {
            rule.perKgLowMg != null -> {
                val perKg = rule.perKgLowMg
                if (rule.doseBasis.equals("per_day", ignoreCase = true)) {
                    val dailyRaw = perKg * weightKg
                    if (divisions == null || divisions <= 0) {
                        dose = dailyRaw
                        basis = "$perKg mg/kg/day × ${fmtNum(weightKg)} kg"
                        warnings += "Source gives a daily amount but no interval — confirm how to divide it."
                    } else {
                        dose = dailyRaw / divisions
                        basis = "$perKg mg/kg/day × ${fmtNum(weightKg)} kg ÷ ${fmtNum(divisions)} doses"
                    }
                } else {
                    dose = perKg * weightKg
                    basis = "$perKg mg/kg/dose × ${fmtNum(weightKg)} kg"
                }
                rule.perKgHighMg?.takeIf { it > perKg }?.let { basis += " (source range $perKg–${fmtNum(it)} mg/kg)" }
            }
            rule.fixedMg != null -> {
                dose = rule.fixedMg
                basis = "fixed ${formatMg(dose)} from source · weight independent"
            }
            else -> return null
        }

        var capped = false
        rule.maxPerDoseMg?.let { limit ->
            if (dose > limit) { dose = limit; capped = true; warnings += "Capped at per-dose maximum ${formatMg(limit)} from source." }
        }
        rule.maxPerKgDoseMg?.let { limit ->
            val cap = limit * weightKg
            if (dose > cap) { dose = cap; capped = true; warnings += "Capped at ${fmtNum(limit)} mg/kg/dose from source." }
        }

        var dailyMg: Double? = if (interval != null) dose * (24.0 / interval) else null
        rule.maxPerDayMg?.let { limit ->
            val perDayFactor = interval?.let { 24.0 / it }
            if (perDayFactor != null && dailyMg != null && dailyMg > limit) {
                dailyMg = limit
                dose = limit / perDayFactor
                capped = true
                warnings += "Capped at daily maximum ${formatMg(limit)} from source."
            }
        }
        rule.maxPerKgDayMg?.let { limit ->
            val cap = limit * weightKg
            val perDayFactor = interval?.let { 24.0 / it }
            if (cap > 0 && dailyMg != null && dailyMg > cap && perDayFactor != null) {
                dailyMg = cap
                dose = cap / perDayFactor
                capped = true
                warnings += "Capped at ${fmtNum(limit)} mg/kg/day from source."
            }
        }
        rule.maxWeightKg?.let { limit ->
            if (weightKg > limit) warnings += "Source states max weight ${fmtNum(limit)} kg; entered ${fmtNum(weightKg)} kg."
        }

        // Prefer a renal tier with explicit CrCl bounds over the general information tier.
        val note = crcl?.let { c ->
            drug.renal.filter { t ->
                (t.crclMax == null || c <= t.crclMax) && (t.crclMin == null || c >= t.crclMin) && t.text.isNotBlank()
            }.sortedWith(
                compareByDescending<RealRenalAdjust> { it.crclMin != null || it.crclMax != null }
                    .thenByDescending { (it.factor ?: 1.0) != 1.0 }
            ).firstOrNull()?.text
        }

        return RealDose(
            doseLabel = formatMg(dose),
            basis = basis,
            intervalHours = interval,
            dailyLabel = dailyMg?.let { "≈ ${formatMg(it)} / day" } ?: "interval from source",
            note = note,
            capped = capped,
            warnings = warnings,
        )
    }
}
