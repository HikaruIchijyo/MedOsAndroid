package com.medos.mobile.data

import kotlin.math.min

/**
 * Rules-based dosing. The engine only APPLIES verified records; it never invents doses.
 * TODO(agent): load DrugRecord from your licensed Drug Reference module. Values below are DEMO ONLY.
 */
data class DoseRule(
    val indication: String, val fixedMg: Double? = null, val perKgMg: Double? = null,
    val maxSingleMg: Double? = null, val intervalHours: Int, val maxDailyMg: Double,
)
/** Tiers ascending by [upToCrCl] (inclusive). First tier the patient fits is used. */
data class RenalTier(val upToCrCl: Double, val doseFactor: Double = 1.0, val intervalHours: Int? = null, val label: String? = null)
data class DrugRecord(
    val name: String, val drugClass: String, val rules: List<DoseRule>, val renal: List<RenalTier>,
    val interactions: List<String>, val source: String, val version: String,
)
data class DoseResult(val doseMg: Double, val intervalHours: Int, val dailyMg: Double, val cappedAtMax: Boolean, val renalNote: String?, val maxDailyMg: Double)

object DoseEngine {
    fun calculate(drug: DrugRecord, rule: DoseRule, weightKg: Double?, crcl: Double?): DoseResult? {
        if (weightKg == null || weightKg <= 0 || crcl == null || crcl < 0) return null
        var dose = rule.fixedMg ?: ((rule.perKgMg ?: return null) * weightKg)
        rule.maxSingleMg?.let { dose = min(dose, it) }
        var interval = rule.intervalHours
        var note: String? = null
        drug.renal.firstOrNull { crcl <= it.upToCrCl }?.let { t ->
            if (t.doseFactor != 1.0 || t.intervalHours != null) { dose *= t.doseFactor; interval = t.intervalHours ?: interval; note = t.label }
        }
        val perDay = 24.0 / interval
        val capped = dose * perDay > rule.maxDailyMg
        if (capped) dose = rule.maxDailyMg / perDay
        return DoseResult(dose, interval, dose * perDay, capped, note, rule.maxDailyMg)
    }
}

object DoseData {
    val drugs = listOf(
        DrugRecord(
            "Meropenem", "Carbapenem",
            listOf(
                DoseRule("Meningitis", fixedMg = 2000.0, intervalHours = 8, maxDailyMg = 6000.0),
                DoseRule("Sepsis", fixedMg = 1000.0, intervalHours = 8, maxDailyMg = 3000.0),
                DoseRule("Intra-abdominal", fixedMg = 1000.0, intervalHours = 8, maxDailyMg = 3000.0),
            ),
            listOf(
                RenalTier(9.99, 0.5, 24, "CrCl under 10: half dose every 24 hours"),
                RenalTier(25.0, 0.5, 12, "CrCl 10-25: half dose every 12 hours"),
                RenalTier(50.0, 1.0, 12, "CrCl 26-50: full dose every 12 hours"),
                RenalTier(Double.MAX_VALUE),
            ),
            listOf("Valproate: carbapenems lower valproate levels. Avoid the combination.", "Probenecid: raises meropenem levels. Not recommended."),
            "Drug Reference module", "2026.03 (demo)",
        ),
        DrugRecord(
            "Paracetamol", "Analgesic, antipyretic",
            listOf(DoseRule("Adult IV or oral", perKgMg = 15.0, maxSingleMg = 1000.0, intervalHours = 6, maxDailyMg = 4000.0)),
            listOf(RenalTier(10.0, 1.0, 8, "CrCl 10 or less: every 8 hours"), RenalTier(Double.MAX_VALUE)),
            listOf("Warfarin: regular high-dose use can raise INR."),
            "Drug Reference module", "2026.03 (demo)",
        ),
    )
}
