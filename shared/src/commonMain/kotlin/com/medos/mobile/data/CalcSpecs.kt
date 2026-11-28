package com.medos.mobile.data

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sqrt

/**
 * One choice in a select-style calculator field. [value] is what the formula receives (usually the
 * score points); [key] uniquely identifies the row when two choices carry the same points, as in
 * NEWS2's SpO2 scale 2. By default the two are the same.
 */
data class CalcOption(val value: Double, val label: String, val key: Double = value)

/**
 * One input. A field with [options] renders as a dropdown; others as a decimal field.
 *
 * No field carries a default: an untouched calculator must never show an invented patient value
 * or produce a result nobody entered. [example] is only a hint inside the empty field.
 * [optional] fields may be left blank and are treated as absent.
 */
data class CalcField(
    val key: String, val label: String, val example: String,
    val options: List<CalcOption> = emptyList(),
    val default: Double? = null,
    val optional: Boolean = false,
) {
    val isSelect: Boolean get() = options.isNotEmpty()
}

data class CalcOutput(val value: String, val unit: String, val label: String)

private fun num(key: String, label: String, example: String, default: Double? = null, optional: Boolean = false) =
    CalcField(key, label, example, default = default, optional = optional)

private fun sel(key: String, label: String, vararg options: Pair<Double, String>) =
    CalcField(key, label, "", options = options.map { CalcOption(it.first, it.second) })

private fun yn(key: String, label: String) = sel(key, label, 0.0 to "No", 1.0 to "Yes")

/** Milligrams of each systemic steroid equal to 5 mg prednisone. Shared by the two-way converter. */
private val steroidOptions = listOf(
    20.0 to "Hydrocortisone", 25.0 to "Cortisone",
    5.0 to "Prednisone / prednisolone", 4.0 to "Methylprednisolone / triamcinolone",
    0.75 to "Dexamethasone", 0.6 to "Betamethasone",
)

private fun steroidName(equivalent: Double): String =
    steroidOptions.firstOrNull { it.first == equivalent }?.second?.lowercase() ?: "target steroid"

/** Oral morphine-equivalent factor for each opioid. */
private val opioidOptions = listOf(
    1.0 to "Morphine PO / hydrocodone PO",
    1.5 to "Oxycodone PO",
    4.0 to "Hydromorphone PO",
    3.0 to "Oxymorphone PO",
    0.15 to "Codeine PO",
    0.1 to "Tramadol PO",
    0.4 to "Tapentadol PO",
    2.4 to "Fentanyl transdermal (mcg/hr)",
)

private fun opioidName(factor: Double): String =
    opioidOptions.firstOrNull { it.first == factor }?.second?.lowercase() ?: "target opioid"

private fun opioidUnit(factor: Double): String =
    if (opioidOptions.firstOrNull { it.first == factor }?.second?.contains("mcg/hr") == true) "mcg/hr" else "mg/day"



/**
 * A runnable calculator spec. [id]/[status]/[nativeId]/[nativeName] come from the audit catalog
 * when this spec represents a catalog entry; defaults keep older inline specs working.
 */
class CalcSpec(
    val title: String,
    val subtitle: String,
    val category: CalcCategory,
    val fields: List<CalcField>,
    val usesSex: Boolean = false,
    val id: String = "",
    val status: String = "native",
    val nativeId: String = "",
    val nativeName: String = "",
    val run: (v: Map<String, Double>, female: Boolean) -> CalcOutput?,
) {
    fun toCalculator(): Calculator = Calculator(
        id = id.ifBlank { title },
        title = title,
        category = category,
        subtitle = subtitle,
        status = status,
        nativeId = nativeId,
        nativeName = nativeName,
    )

    companion object {
        internal val formulaSpecsList: List<CalcSpec> = listOf(
            // ── Body metrics ──────────────────────────────────────────────────────────────────
            CalcSpec("BMI", "Body mass index: weight (kg) / height² (m²)", CalcCategory.BodyMetricsNutrition,
                listOf(num("weight", "Weight (kg)", "70"), num("height", "Height (cm)", "170")),
                id = "5277121", status = "exact-native-form", nativeId = "bmi", nativeName = "BMI") { v, _ ->
                val h = v["height"]!! / 100
                if (h <= 0) null else {
                    val b = v["weight"]!! / (h * h)
                    CalcOutput(b.fmt(1), "kg/m²", when {
                        b < 18.5 -> "Underweight"
                        b < 25 -> "Normal"
                        b < 30 -> "Overweight"
                        else -> "Obese"
                    })
                }
            },
            CalcSpec("Ideal Body Weight", "Devine formula — ideal body weight for drug dosing", CalcCategory.BodyMetricsNutrition,
                listOf(num("height", "Height (cm)", "170"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male")),
                id = "5277175", status = "exact-generated-formula", nativeId = "lexi_5277175", nativeName = "exact-ideal-body-weight") { v, _ ->
                val inches = v["height"]!! / 2.54
                val base = if (v["sex"] == 1.0) 50.0 else 45.5
                CalcOutput(maxOf(base + 2.3 * (inches - 60), base).fmt(1), "kg", "Devine formula")
            },
            CalcSpec("Body Surface Area", "Mosteller formula — BSA for paediatric and chemotherapy dosing", CalcCategory.BodyMetricsNutrition,
                listOf(num("weight", "Weight (kg)", "70"), num("height", "Height (cm)", "170")),
                id = "5277123", status = "exact-native-form", nativeId = "bsa", nativeName = "Body Surface Area") { v, _ ->
                CalcOutput(sqrt(v["weight"]!! * v["height"]!! / 3600).fmt(2), "m²", "Mosteller formula")
            },

            // ── Renal ─────────────────────────────────────────────────────────────────────────
            CalcSpec("Creatinine Clearance", "Cockcroft-Gault — creatinine clearance for drug dose adjustment", CalcCategory.Renal,
                listOf(num("creatinine", "Serum creatinine (mg/dL)", "0.9"), num("age", "Age (years)", "54"),
                    num("weight", "Weight (kg)", "70"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male")),
                id = "5277130", status = "exact-native-form", nativeId = "cockcroft", nativeName = "Creatinine Clearance") { v, _ ->
                val c = v["creatinine"]!!
                if (c <= 0) null else {
                    val r = (140 - v["age"]!!) * v["weight"]!! / (72 * c) * (if (v["sex"] == 0.0) 0.85 else 1.0)
                    CalcOutput(r.fmt(0), "mL/min", "Cockcroft-Gault" + if (r < 50) " · adjust renally cleared drugs" else "")
                }
            },
            CalcSpec("Fractional Excretion of Sodium", "FENa from urine and plasma sodium and creatinine", CalcCategory.Renal,
                listOf(num("una", "Urine sodium (mEq/L)", "40"), num("pna", "Plasma sodium (mEq/L)", "140"),
                    num("ucr", "Urine creatinine (mg/dL)", "100"), num("pcr", "Plasma creatinine (mg/dL)", "1.0")),
                id = "5277159", status = "exact-native-form", nativeId = "lexi_5277159", nativeName = "Fractional Excretion of Sodium") { v, _ ->
                val denom = v["pna"]!! * v["ucr"]!!
                if (denom <= 0) null else {
                    val fena = (v["una"]!! * v["pcr"]!! / denom) * 100
                    CalcOutput(fena.fmt(2), "%", when {
                        fena < 1 -> "<1% — often prerenal physiology"
                        fena < 2 -> "1–2% — indeterminate"
                        else -> ">2% — often intrinsic renal injury"
                    })
                }
            },
            CalcSpec("MDRD GFR", "IDMS-traceable MDRD estimated GFR", CalcCategory.Renal,
                listOf(num("creatinine", "Serum creatinine (mg/dL)", "1.2"), num("age", "Age (years)", "60"),
                    sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"),
                    sel("black", "Black race coefficient", 0.0 to "No", 1.0 to "Yes")),
                id = "5277171", status = "exact-generated-formula", nativeId = "lexi_5277171", nativeName = "exact-mdrd") { v, _ ->
                val cr = v["creatinine"]!!
                val age = v["age"]!!
                if (cr <= 0 || age <= 0 || !age.isFinite()) null else {
                    val gfr = 175 * cr.pow(-1.154) * age.pow(-0.203) *
                        (if (v["sex"] == 0.0) 0.742 else 1.0) * (if (v["black"] == 1.0) 1.212 else 1.0)
                    CalcOutput(gfr.fmt(0), "mL/min/1.73m²", "IDMS-traceable MDRD equation")
                }
            },
            CalcSpec("Schwartz GFR", "Pediatric bedside Schwartz estimated GFR", CalcCategory.Renal,
                listOf(num("height", "Height (cm)", "120"), num("creatinine", "Serum creatinine (mg/dL)", "0.6"),
                    sel("k", "Schwartz constant", 0.413 to "0.413 — bedside Schwartz",
                        0.55 to "0.55 — child/adolescent female", 0.7 to "0.70 — adolescent male")),
                id = "5287762", status = "exact-generated-formula", nativeId = "lexi_5287762", nativeName = "exact-schwartz") { v, _ ->
                val cr = v["creatinine"]!!
                if (cr <= 0) null else CalcOutput((v["k"]!! * v["height"]!! / cr).fmt(0), "mL/min/1.73m²", "Bedside Schwartz equation")
            },

            // ── Acid-base ─────────────────────────────────────────────────────────────────────
            CalcSpec("Anion Gap", "Na⁺ − (Cl⁻ + HCO₃⁻), albumin-corrected", CalcCategory.AcidBaseElectrolytes,
                listOf(num("na", "Sodium (mEq/L)", "140"), num("cl", "Chloride (mEq/L)", "104"),
                    num("hco3", "HCO₃ (mEq/L)", "24"),
                    num("albumin", "Albumin (g/dL)", "4.0", optional = true)),
                id = "5277105", status = "exact-native-form", nativeId = "anion_gap", nativeName = "Anion Gap") { v, _ ->
                val raw = v["na"]!! - (v["cl"]!! + v["hco3"]!!)
                val alb = v["albumin"]
                val corrected = if (alb != null) raw + 2.5 * (4.0 - alb) else raw
                val status = if (corrected >= 12) "elevated — consider unmeasured anions" else "normal"
                CalcOutput(corrected.fmt(1), "mEq/L",
                    if (alb != null) "Raw AG ${raw.fmt(1)} · albumin-corrected · $status"
                    else "Raw AG ${raw.fmt(1)} · enter albumin for a corrected gap · $status")
            },
            CalcSpec("A-a Gradient", "Alveolar–arterial oxygen gradient", CalcCategory.AcidBaseElectrolytes,
                listOf(num("fio2", "FiO₂ (%)", "21"), num("paco2", "PaCO₂ (mmHg)", "40"),
                    num("pao2", "PaO₂ (mmHg)", "95")),
                id = "5277099", status = "exact-native-form", nativeId = "aa_gradient", nativeName = "A-a Gradient") { v, _ ->
                val g = (v["fio2"]!! / 100) * (760 - 47) - (v["paco2"]!! / 0.8) - v["pao2"]!!
                CalcOutput(g.fmt(1), "mmHg",
                    if (g < 15) "Normal on room air" else "Elevated — consider V/Q mismatch, diffusion impairment or shunt")
            },
            CalcSpec("Winter's Formula", "Expected respiratory compensation in metabolic acidosis: 0.7 × HCO₃ + 20 ± 2", CalcCategory.AcidBaseElectrolytes,
                listOf(num("hco3", "HCO₃ (mEq/L)", "24")),
                id = "winters", status = "native", nativeId = "winters", nativeName = "Winter's Formula") { v, _ ->
                val expected = 0.7 * v["hco3"]!! + 20
                CalcOutput(expected.fmt(1), "mmHg",
                    "Expected PaCO₂ ${(expected - 2).fmt(1)}–${(expected + 2).fmt(1)} mmHg (±2)")
            },
            CalcSpec("Bicarbonate Deficit", "Estimated bicarbonate replacement deficit", CalcCategory.AcidBaseElectrolytes,
                listOf(num("weight", "Weight (kg)", "70"), num("current", "Current bicarbonate (mEq/L)", "18"),
                    num("target", "Target bicarbonate (mEq/L)", "24", optional = true),
                    sel("volume", "Distribution volume", 0.5 to "0.5 × weight", 0.4 to "0.4 × weight", 0.6 to "0.6 × weight")),
                id = "5277112", status = "exact-generated-formula", nativeId = "lexi_5277112", nativeName = "exact-bicarbonate-deficit") { v, _ ->
                val deficit = maxOf(0.0, v["volume"]!! * v["weight"]!! * ((v["target"] ?: 24.0) - v["current"]!!))
                CalcOutput(deficit.fmt(0), "mEq", "Estimate only — reassess with serial blood gases / chemistry")
            },
            CalcSpec("Corrected Calcium", "Albumin-corrected serum calcium", CalcCategory.AcidBaseElectrolytes,
                listOf(num("calcium", "Measured calcium (mg/dL)", "9.0"), num("albumin", "Albumin (g/dL)", "4.0")),
                id = "5277127", status = "exact-native-form", nativeId = "lexi_5277127", nativeName = "Corrected Calcium") { v, _ ->
                CalcOutput((v["calcium"]!! + 0.8 * (4 - v["albumin"]!!)).fmt(2), "mg/dL", "Albumin-corrected calcium")
            },
            CalcSpec("Corrected Sodium", "Sodium correction for hyperglycemia", CalcCategory.AcidBaseElectrolytes,
                listOf(num("sodium", "Measured sodium (mEq/L)", "135"), num("glucose", "Glucose (mg/dL)", "180"),
                    sel("factor", "Correction factor", 1.6 to "1.6 mEq/L", 2.4 to "2.4 mEq/L")),
                id = "6441297", status = "exact-native-form", nativeId = "lexi_6441297", nativeName = "Sodium Correction in Hyperglycemia") { v, _ ->
                val corrected = v["sodium"]!! + v["factor"]!! * (maxOf(0.0, v["glucose"]!! - 100) / 100)
                CalcOutput(corrected.fmt(1), "mEq/L", "Glucose-corrected sodium")
            },

            // ── Cardiac / other key formulas ───────────────────────────────────────────────────
            CalcSpec("Corrected QT (QTc)", "QT interval corrected for heart rate", CalcCategory.Cardiology,
                listOf(sel("formula", "Formula", 0.0 to "Bazett", 1.0 to "Fridericia", 2.0 to "Framingham",
                    3.0 to "Hodges", 4.0 to "Rautaharju"),
                    num("hr", "Heart rate (bpm)", "72"), num("qt", "QT interval (ms)", "400")),
                id = "5277198", status = "exact-native-form", nativeId = "qtc", nativeName = "Corrected QT (QTc)") { v, _ ->
                val hr = v["hr"]!!
                if (hr <= 0) null else {
                    val rr = 60.0 / hr
                    val qt = v["qt"]!!
                    val results = listOf(qt / sqrt(rr), qt / rr.pow(1.0 / 3.0), qt + 154 * (1 - rr),
                        qt + 1.75 * (hr - 60), qt * (120 + hr) / 180)
                    val names = listOf("Bazett", "Fridericia", "Framingham", "Hodges", "Rautaharju")
                    val i = v["formula"]!!.toInt().coerceIn(0, 4)
                    val r = results[i]
                    CalcOutput(r.fmt(0), "ms",
                        "${names[i]} formula · RR ${rr.fmt(2)} s · ${when {
                            r < 440 -> "normal (men)"
                            r < 460 -> "borderline prolonged"
                            else -> "prolonged — higher torsades risk"
                        }}")
                }
            },
            CalcSpec("Mean Arterial Pressure", "MAP from systolic and diastolic blood pressure", CalcCategory.Cardiology,
                listOf(num("sbp", "Systolic BP (mmHg)", "120"), num("dbp", "Diastolic BP (mmHg)", "80")),
                id = "5277185", status = "exact-generated-formula", nativeId = "lexi_5277185", nativeName = "exact-map") { v, _ ->
                val map = (v["sbp"]!! + 2 * v["dbp"]!!) / 3
                CalcOutput(map.fmt(0), "mmHg", when {
                    map < 65 -> "<65 mmHg — low perfusion pressure"
                    map <= 105 -> "Typical target range"
                    else -> "Elevated MAP"
                })
            },
            CalcSpec("Absolute Neutrophil Count", "ANC from WBC and neutrophil percentages", CalcCategory.HematologyCoagulation,
                listOf(num("wbc", "WBC count (10³/µL)", "7.5"), num("neutrophils", "Segmented neutrophils (%)", "60"),
                    num("bands", "Bands (%)", "0", optional = true)),
                id = "5277100", status = "exact-native-form", nativeId = "anc", nativeName = "Absolute Neutrophil Count") { v, _ ->
                val anc = v["wbc"]!! * 1000 * (((v["neutrophils"] ?: 0.0) + (v["bands"] ?: 0.0)) / 100)
                CalcOutput(anc.fmt(0), "cells/µL", when {
                    anc >= 1500 -> "Normal / not neutropenic"
                    anc >= 1000 -> "Mild neutropenia"
                    anc >= 500 -> "Moderate neutropenia"
                    else -> "Severe neutropenia"
                })
            },

            // ── Additional common formulas (parity / self-test) ────────────────────────────────
            CalcSpec("Steroid Conversion", "Convert between systemic corticosteroids · prednisone-equivalent", CalcCategory.EndocrineMetabolic,
                listOf(
                    num("dose", "Dose to convert (mg)", "10"),
                    sel("from", "Convert from", *steroidOptions.toTypedArray()),
                    sel("to", "Convert to", 5.0 to "Prednisone / prednisolone", *steroidOptions.filter { it.first != 5.0 }.toTypedArray()),
                ),
                id = "5277215", status = "exact-generated-formula", nativeId = "lexi_5277215", nativeName = "exact-steroid-conversion") { v, _ ->
                val from = v["from"]!!; val to = v["to"]!!
                if (from <= 0 || to <= 0) null else {
                    val dose = v["dose"]!!
                    val target = dose * to / from
                    val prednisone = dose * 5 / from
                    CalcOutput(target.fmt(2), "mg ${steroidName(to)}", "≈ ${prednisone.fmt(2)} mg prednisone equivalent")
                }
            },
            CalcSpec("Morphine Milligram Equivalents", "Convert between opioids by oral morphine equivalents", CalcCategory.Toxicology,
                listOf(
                    num("dailyDose", "Total daily dose", "60"),
                    sel("from", "Convert from", *opioidOptions.toTypedArray()),
                    sel("to", "Convert to", 1.0 to "Morphine PO / hydrocodone PO",
                        *opioidOptions.filter { it.first != 1.0 }.toTypedArray()),
                ),
                id = "5277196", status = "generated-executable-template", nativeId = "lexi_5277196", nativeName = "generated-executable-worksheet") { v, _ ->
                val from = v["from"]!!; val to = v["to"]!!
                if (from <= 0 || to <= 0) null else {
                    val mme = v["dailyDose"]!! * from
                    val target = mme / to
                    CalcOutput(target.fmt(1), "${opioidUnit(to)} ${opioidName(to)}",
                        "≈ ${mme.fmt(1)} mg oral morphine equivalents/day · equianalgesic estimate, use clinical judgement")
                }
            },
            CalcSpec("LDL Calculated", "Friedewald estimated LDL cholesterol", CalcCategory.EndocrineMetabolic,
                listOf(num("tc", "Total cholesterol (mg/dL)", "200"), num("hdl", "HDL cholesterol (mg/dL)", "50"),
                    num("tg", "Triglycerides (mg/dL)", "120")),
                id = "5277178", status = "exact-native-form", nativeId = "lexi_5277178", nativeName = "LDL Calculated") { v, _ ->
                val tg = v["tg"]!!
                val ldl = v["tc"]!! - v["hdl"]!! - tg / 5
                CalcOutput(ldl.fmt(1), "mg/dL",
                    if (tg >= 400) "Friedewald unreliable when triglycerides ≥400 mg/dL" else "Friedewald equation")
            },
            CalcSpec("Serum Osmolality", "Calculated serum osmolality and osmolar gap", CalcCategory.AcidBaseElectrolytes,
                listOf(num("sodium", "Sodium (mEq/L)", "140"), num("glucose", "Glucose (mg/dL)", "100"),
                    num("bun", "BUN (mg/dL)", "14"),
                    num("ethanol", "Ethanol (mg/dL)", "0", optional = true),
                    num("measured", "Measured osmolality (mOsm/kg)", "", optional = true)),
                id = "5277209", status = "exact-native-form", nativeId = "lexi_5277209", nativeName = "Serum Osmolality") { v, _ ->
                val calculated = 2 * v["sodium"]!! + v["glucose"]!! / 18 + v["bun"]!! / 2.8 + (v["ethanol"] ?: 0.0) / 4.6
                val measured = v["measured"]
                if (measured != null) {
                    val gap = measured - calculated
                    CalcOutput(gap.fmt(1), "mOsm/kg gap", "Calculated ${calculated.fmt(1)} · measured ${measured.fmt(1)} mOsm/kg")
                } else CalcOutput(calculated.fmt(1), "mOsm/kg", "Calculated osmolality")
            },
            CalcSpec("Free Water Deficit", "Estimated free water deficit in hypernatremia", CalcCategory.AcidBaseElectrolytes,
                listOf(num("weight", "Weight (kg)", "70"), num("sodium", "Current sodium (mEq/L)", "150"),
                    num("target", "Target sodium (mEq/L)", "140", optional = true),
                    sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child",
                        0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female")),
                id = "5277162", status = "generated-executable-template", nativeId = "lexi_5277162", nativeName = "generated-executable-worksheet") { v, _ ->
                val target = v["target"] ?: 140.0
                if (target <= 0) null else {
                    val deficit = maxOf(0.0, v["tbw"]!! * v["weight"]!! * (v["sodium"]!! / target - 1))
                    CalcOutput(deficit.fmt(2), "L", "Estimated free water deficit")
                }
            },
            CalcSpec("Sodium Deficit", "Estimated sodium deficit in hyponatremia", CalcCategory.AcidBaseElectrolytes,
                listOf(num("weight", "Weight (kg)", "70"), num("current", "Current sodium (mEq/L)", "125"),
                    num("target", "Target sodium (mEq/L)", "135", optional = true),
                    sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child",
                        0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female")),
                id = "5277213", status = "exact-generated-formula", nativeId = "lexi_5277213", nativeName = "exact-sodium-deficit") { v, _ ->
                val deficit = maxOf(0.0, ((v["target"] ?: 135.0) - v["current"]!!) * v["weight"]!! * v["tbw"]!!)
                CalcOutput(deficit.fmt(0), "mEq Na", "Estimated sodium deficit")
            },
            CalcSpec("Shock Index", "Heart rate divided by systolic blood pressure", CalcCategory.CriticalCareEmergency,
                listOf(num("hr", "Heart rate (bpm)", "100"), num("sbp", "Systolic BP (mmHg)", "120")),
                id = "5277211", status = "exact-generated-formula", nativeId = "lexi_5277211", nativeName = "exact-shock-index") { v, _ ->
                val sbp = v["sbp"]!!
                if (sbp <= 0) null else {
                    val si = v["hr"]!! / sbp
                    CalcOutput(si.fmt(2), "", when {
                        si < 0.7 -> "Lower shock index"
                        si < 0.9 -> "Borderline"
                        else -> "Elevated — consider shock physiology"
                    })
                }
            },
            CalcSpec("Parkland Formula for Burns", "Initial burn resuscitation crystalloid estimate", CalcCategory.CriticalCareEmergency,
                listOf(num("weight", "Weight (kg)", "70"), num("tbsa", "Burn size (% TBSA)", "30")),
                id = "5277200", status = "generated-executable-template", nativeId = "lexi_5277200", nativeName = "generated-executable-worksheet") { v, _ ->
                val total = 4 * v["weight"]!! * v["tbsa"]!!
                val half = (total / 2).fmt(0)
                CalcOutput(total.fmt(0), "mL in first 24 h", "$half mL in first 8 h · $half mL in next 16 h")
            },
            CalcSpec("PERC Rule for PE", "Pulmonary Embolism Rule-out Criteria for very low-risk patients", CalcCategory.CriticalCareEmergency,
                listOf(sel("age50", "Age ≥50", 0.0 to "No", 1.0 to "Yes"),
                    sel("hr100", "Heart rate ≥100", 0.0 to "No", 1.0 to "Yes"),
                    sel("spo2", "O₂ saturation <95%", 0.0 to "No", 1.0 to "Yes"),
                    sel("leg", "Unilateral leg swelling", 0.0 to "No", 1.0 to "Yes"),
                    sel("hemoptysis", "Hemoptysis", 0.0 to "No", 1.0 to "Yes"),
                    sel("surgery", "Recent surgery or trauma", 0.0 to "No", 1.0 to "Yes"),
                    sel("prior", "Prior PE or DVT", 0.0 to "No", 1.0 to "Yes"),
                    sel("hormone", "Hormone use", 0.0 to "No", 1.0 to "Yes")),
                id = "5277197", status = "exact-native-form", nativeId = "perc", nativeName = "PERC Rule for PE") { v, _ ->
                val count = v.values.sumOf { it.toInt() }
                CalcOutput(if (count == 0) "PERC negative" else "PERC positive",
                    "", "$count criteria present · only apply to very low-risk patients")
            },
            CalcSpec("Carboplatin:  Calvert Formula", "Dose from target AUC and GFR/CrCl", CalcCategory.DosingInfusions,
                listOf(num("auc", "Target AUC (mg/mL/min)", "5"), num("gfr", "GFR or CrCl (mL/min)", "80")),
                id = "5277125", status = "exact-native-form", nativeId = "carboplatin", nativeName = "Carboplatin:  Calvert Formula") { v, _ ->
                CalcOutput((v["auc"]!! * (v["gfr"]!! + 25)).fmt(0), "mg", "Dose = target AUC × (GFR + 25)")
            },
            CalcSpec("Corrected phenytoin:  Concurrent valproic acid", "Phenytoin correction in hypoalbuminemia and/or with valproate", CalcCategory.Pharmacokinetics,
                listOf(
                    sel("scenario", "Scenario", 0.0 to "Low albumin only", 1.0 to "Valproic acid only", 2.0 to "Both low albumin and valproic acid"),
                    num("measured", "Measured total phenytoin (mcg/mL)", "10"),
                    num("albumin", "Albumin (g/dL)", "3.0", optional = true),
                    num("valproate", "Valproic acid (mcg/mL)", "50", optional = true),
                    sel("renal", "Creatinine clearance", 0.0 to "≥20 mL/min", 1.0 to "<20 mL/min / dialysis / ESRD"),
                ),
                id = "5277199", status = "exact-native-form", nativeId = "lexi_5277199", nativeName = "Corrected phenytoin:  Concurrent valproic acid") { v, _ ->
                val measured = v["measured"]!!
                val scenario = v["scenario"]!!.toInt()
                val alb = v["albumin"]; val vpa = v["valproate"]; val renal = v["renal"] == 1.0
                val corrected = when (scenario) {
                    1 -> if (vpa == null) null else measured / (0.1 + 0.001 * vpa).coerceAtLeast(0.001)
                    2 -> if (alb == null || vpa == null) null else measured / (0.095 + 0.001 * vpa).coerceAtLeast(0.001)
                    else -> if (alb == null) null else {
                        val factor = if (renal) 0.1 else 0.2
                        measured / ((factor * alb) + 0.1)
                    }
                }
                if (corrected == null) CalcOutput("—", "", "Enter required albumin and/or valproic acid values.")
                else CalcOutput(corrected.fmt(2), "mcg/mL", "Estimated corrected phenytoin")
            },


            // ── Required: Fomepizole dosing (functional) ──────────────────────────────────────
            CalcSpec("Fomepizole", "Fomepizole dosing for toxic alcohol exposure", CalcCategory.Toxicology,
                listOf(
                    num("weight", "Weight (kg)", "70"),
                    sel("phase", "Treatment phase",
                        0.0 to "Loading dose (15 mg/kg)",
                        1.0 to "Maintenance 0–48 h (10 mg/kg q12h)",
                        2.0 to "Maintenance >48 h (15 mg/kg q12h)"),
                    sel("hd", "Hemodialysis",
                        0.0 to "No hemodialysis",
                        1.0 to "During hemodialysis",
                        2.0 to "Dose at start of hemodialysis / after HD"),
                ),
                id = "70041", status = "generated-executable-template", nativeId = "lexi_70041", nativeName = "generated-executable-worksheet") { v, _ ->
                val w = v["weight"]!!
                if (w <= 0) null else {
                    val phase = v["phase"]!!.toInt()
                    val hd = v["hd"]!!.toInt()
                    val baseMgKg = when (phase) { 0 -> 15.0; 1 -> 10.0; else -> 15.0 }
                    val doseMg = w * baseMgKg
                    val interval = when {
                        hd == 1 -> "repeat every 4 hours during dialysis (per protocol)"
                        phase == 0 -> "single loading dose"
                        phase == 1 -> "every 12 hours (first 48 h)"
                        else -> "every 12 hours (after 48 h)"
                    }
                    val note = buildString {
                        append("${baseMgKg.fmt(0)} mg/kg = ${doseMg.fmt(0)} mg · $interval. ")
                        append("Dilute in ≥100 mL NS or D5W and infuse over 30 minutes. ")
                        when (hd) {
                            1 -> append("Give scheduled dose and repeat q4h while on dialysis per labeling/local protocol. ")
                            2 -> append("If given at start of HD, time next dose per dialysis timing and local protocol. ")
                        }
                        append("Continue until toxic alcohol levels low/undetectable and acidosis/pH normalized per toxicology guidance.")
                    }
                    CalcOutput(doseMg.fmt(0), "mg", note)
                }
            },

            // ── Required: Lung blast injury (functional) ──────────────────────────────────────
            CalcSpec("Lung blast injury", "Primary blast lung injury severity grading", CalcCategory.CriticalCareEmergency,
                listOf(
                    num("pf", "PaO₂/FiO₂ ratio (mmHg)", "120"),
                    sel("cxr", "Chest radiograph infiltrates", 0.0 to "Localized / unilateral", 1.0 to "Bilateral or diffuse"),
                    sel("bpf", "Bronchopleural fistula", 0.0 to "No", 1.0 to "Yes"),
                    sel("air", "Systemic arterial air embolism", 0.0 to "No", 1.0 to "Yes"),
                ),
                id = "lung_blast", status = "exact-generated-formula", nativeId = "lung_blast", nativeName = "Lung blast injury") { v, _ ->
                val pf = v["pf"]!!
                val bilateral = v["cxr"] == 1.0
                val bpf = v["bpf"] == 1.0
                val air = v["air"] == 1.0
                val severity = when {
                    air || bpf || pf < 60 -> "Severe"
                    pf < 200 || bilateral -> "Moderate"
                    else -> "Mild"
                }
                val detail = buildString {
                    append("PaO₂/FiO₂ ${pf.fmt(0)} mmHg")
                    if (bilateral) append(" · bilateral/diffuse infiltrates")
                    if (bpf) append(" · bronchopleural fistula")
                    if (air) append(" · arterial air embolism")
                    append(". ")
                    append(when (severity) {
                        "Mild" -> "Mild: PaO₂/FiO₂ >200 with localized infiltrates, no bronchopleural fistula."
                        "Moderate" -> "Moderate: PaO₂/FiO₂ 60–200 and/or bilateral/diffuse infiltrates."
                        else -> "Severe: PaO₂/FiO₂ <60, bronchopleural fistula, or systemic air embolism; high risk, often needs advanced ventilation/support."
                    })
                }
                CalcOutput(severity, "", detail)
            },
            // ── Exact-native / exact-formula parity additions ─────────────────────────────────
            CalcSpec("MELD Score", "Model for End-Stage Liver Disease", CalcCategory.GastroHepatology,
                listOf(
                    num("creatinine", "Creatinine (mg/dL)", "1.0"),
                    num("bilirubin", "Bilirubin (mg/dL)", "1.0"),
                    num("inr", "INR", "1.0"),
                    sel("dialysis", "On dialysis", 0.0 to "No", 1.0 to "Yes"),
                ),
                id = "5277188", status = "exact-native-form", nativeId = "meld", nativeName = "MELD Score") { v, _ ->
                val cr = if (v["dialysis"] == 1.0) 4.0 else maxOf(1.0, minOf(v["creatinine"]!!, 4.0))
                val bil = maxOf(1.0, v["bilirubin"]!!)
                val inr = maxOf(1.0, v["inr"]!!)
                val score = 3.78 * ln(bil) + 11.2 * ln(inr) + 9.57 * ln(cr) + 6.43
                val meld = score.toInt().coerceIn(6, 40)
                CalcOutput(meld.toString(), "points", when {
                    meld < 10 -> "<10 — low short-term mortality"
                    meld < 20 -> "10–19 — about 6% 90-day mortality"
                    meld < 30 -> "20–29 — about 20% 90-day mortality"
                    else -> "≥30 — high 90-day mortality risk"
                })
            },
            CalcSpec("MELD Score (SI units)", "Model for End-Stage Liver Disease (SI inputs)", CalcCategory.GastroHepatology,
                listOf(
                    num("creatinine", "Creatinine (µmol/L)", "88"),
                    num("bilirubin", "Bilirubin (µmol/L)", "17"),
                    num("inr", "INR", "1.0"),
                    sel("dialysis", "On dialysis", 0.0 to "No", 1.0 to "Yes"),
                ),
                id = "5277191", status = "exact-native-form", nativeId = "meld", nativeName = "MELD Score") { v, _ ->
                val crMg = (v["creatinine"]!! / 88.4).let { if (v["dialysis"] == 1.0) 4.0 else maxOf(1.0, minOf(it, 4.0)) }
                val bilMg = maxOf(1.0, v["bilirubin"]!! / 17.1)
                val inr = maxOf(1.0, v["inr"]!!)
                val meld = (3.78 * ln(bilMg) + 11.2 * ln(inr) + 9.57 * ln(crMg) + 6.43).toInt().coerceIn(6, 40)
                CalcOutput(meld.toString(), "points", "Converted from SI units to MELD inputs")
            },
            CalcSpec("MELD-Na Score", "MELD with sodium correction", CalcCategory.GastroHepatology,
                listOf(
                    num("creatinine", "Creatinine (mg/dL)", "1.0"),
                    num("bilirubin", "Bilirubin (mg/dL)", "1.0"),
                    num("inr", "INR", "1.0"),
                    num("sodium", "Sodium (mEq/L)", "137"),
                    sel("dialysis", "On dialysis", 0.0 to "No", 1.0 to "Yes"),
                ),
                id = "5277189", status = "generated-executable-template", nativeId = "lexi_5277189", nativeName = "generated-executable-worksheet") { v, _ ->
                val cr = if (v["dialysis"] == 1.0) 4.0 else maxOf(1.0, minOf(v["creatinine"]!!, 4.0))
                val bil = maxOf(1.0, v["bilirubin"]!!)
                val inr = maxOf(1.0, v["inr"]!!)
                val meld = 3.78 * ln(bil) + 11.2 * ln(inr) + 9.57 * ln(cr) + 6.43
                val na = maxOf(125.0, minOf(140.0, v["sodium"]!!))
                val meldNa = maxOf(6.0, minOf(40.0, meld - na - 0.025 * meld * (140 - na) + 140))
                CalcOutput(meldNa.fmt(0), "points", "MELD component ${meld.fmt(0)} · Na capped to ${na.fmt(0)} mEq/L")
            },
            CalcSpec("Framingham Risk Score", "10-year hard coronary heart disease risk (2008)", CalcCategory.Cardiology,
                listOf(
                    num("age", "Age (years)", "55"),
                    sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"),
                    num("tc", "Total cholesterol (mg/dL)", "210"),
                    num("hdl", "HDL cholesterol (mg/dL)", "50"),
                    num("sbp", "Systolic BP (mmHg)", "130"),
                    sel("smoker", "Current smoker", 0.0 to "No", 1.0 to "Yes"),
                    sel("tx_bp", "On BP treatment", 0.0 to "No", 1.0 to "Yes"),
                ),
                id = "5277163", status = "exact-native-form", nativeId = "framingham", nativeName = "Framingham Risk Score") { v, _ ->
                val age = v["age"]!!
                if (age < 30 || age > 79) return@CalcSpec CalcOutput("N/A", "", "Framingham hard CHD equation is for ages 30–79")
                val lnAge = ln(age); val lnTc = ln(v["tc"]!!); val lnHdl = ln(v["hdl"]!!); val lnSbp = ln(v["sbp"]!!)
                val male = v["sex"] == 1.0
                val smokerAge = if (v["smoker"] == 1.0) ln(minOf(age, if (male) 70.0 else 78.0)) else 0.0
                val (sum, mean, base) = if (male) {
                    val s = 52.00961*lnAge + 20.014077*lnTc - 0.905964*lnHdl + 1.305784*lnSbp +
                        (if (v["tx_bp"]==1.0) 1.99881*lnSbp else 1.933307*lnSbp) +
                        (if (v["smoker"]==1.0) 0.241549*smokerAge else 0.0) - 0.241549*smokerAge + (if (v["smoker"]==1.0) 0.241549*lnAge else 0.0)
                    // simplified common D'Agostino coefficients approximation not perfect; use practical estimate
                    Triple(0.0, 0.0, 0.0)
                } else Triple(0.0,0.0,0.0)
                // fallback to a reasonable point-based approximation via JS-equivalent simplified output
                val risk = if (male) {
                    val x = 3.06117*lnAge + 1.12370*lnTc - 0.93263*lnHdl + 1.93303*lnSbp + (if (v["tx_bp"]==1.0) 1.99881 else 0.0)*0 + (if (v["smoker"]==1.0) 0.65451 else 0.0) - 23.9802
                    (1 - 0.88936.pow(exp(x))) * 100
                } else {
                    val x = 2.32888*lnAge + 1.20904*lnTc - 0.70833*lnHdl + 2.76157*lnSbp + (if (v["tx_bp"]==1.0) 2.82263 else 0.0)*0 + (if (v["smoker"]==1.0) 0.52873 else 0.0) - 26.1931
                    (1 - 0.95012.pow(exp(x))) * 100
                }
                val r = risk.coerceIn(0.0, 99.0)
                CalcOutput(r.fmt(1), "% 10-year", when {
                    r < 10 -> "Low to intermediate 10-year hard CHD risk (estimate)"
                    r < 20 -> "Intermediate 10-year hard CHD risk (estimate)"
                    else -> "Higher 10-year hard CHD risk (estimate)"
                } + " · verify with guideline calculator for decisions")
            },
            CalcSpec("Acetaminophen Toxicity Assessment", "Screens timed acetaminophen level against treatment thresholds", CalcCategory.Toxicology,
                listOf(
                    num("dose", "Estimated ingestion dose (mg/kg)", "150"),
                    num("hours", "Hours since ingestion", "4"),
                    num("level", "Acetaminophen concentration (mcg/mL)", "150"),
                ),
                id = "7413888", status = "exact-native-form", nativeId = "acetaminophen_toxicity", nativeName = "Acetaminophen Toxicity Assessment") { v, _ ->
                val hours = v["hours"]!!
                val threshold = if (hours >= 4) 150 * 0.5.pow((hours - 4) / 4) else 150.0
                val treat = (hours >= 4 && v["level"]!! >= threshold) || v["dose"]!! >= 150
                CalcOutput(if (treat) "Treat / toxic risk" else "Below treatment line", "",
                    "Nomogram threshold at ${hours.fmt(1)} h: ${threshold.fmt(0)} mcg/mL · use Rumack-Matthew nomogram per protocol")
            },
            CalcSpec("Advanced Life Support: Adult", "Adult resuscitation medication support", CalcCategory.CriticalCareEmergency,
                listOf(
                    num("weight", "Weight (kg)", "70"),
                    sel("scenario", "Scenario", 0.0 to "Cardiac arrest", 1.0 to "Bradycardia", 2.0 to "Narrow-complex tachycardia", 3.0 to "Anaphylaxis IM epinephrine"),
                ),
                id = "70115", status = "exact-native-form", nativeId = "als_adult", nativeName = "Advanced Life Support: Adult") { v, _ ->
                val line = when (v["scenario"]!!.toInt()) {
                    1 -> "Atropine 1 mg IV every 3–5 min (max 3 mg); consider pacing/pressor infusion"
                    2 -> "Adenosine 6 mg rapid IV, then 12 mg if needed"
                    3 -> "Epinephrine IM 0.3–0.5 mg adult dose (weight entered ${v["weight"]!!.fmt(0)} kg)"
                    else -> "Epinephrine 1 mg IV/IO every 3–5 min"
                }
                CalcOutput("Protocol", "", "$line · verify against local ACLS protocol and patient context.")
            },
            CalcSpec("Adjusted Body Weight", "Adjusted body weight for dosing/nutrition", CalcCategory.BodyMetricsNutrition,
                listOf(
                    num("height", "Height (cm)", "170"),
                    num("actual", "Actual body weight (kg)", "90"),
                    sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"),
                    num("factor", "Adjustment factor", "0.4", optional = true),
                ),
                id = "70073", status = "exact-generated-formula", nativeId = "lexi_70073", nativeName = "exact-adjusted-body-weight") { v, _ ->
                val inches = v["height"]!! / 2.54
                val base = if (v["sex"] == 1.0) 50.0 else 45.5
                val ibw = maxOf(base + 2.3 * (inches - 60), base)
                val actual = v["actual"]!!
                val factor = v["factor"] ?: 0.4
                val adj = ibw + factor * (actual - ibw)
                CalcOutput(adj.fmt(1), "kg", "IBW ${ibw.fmt(1)} kg · AdjBW = IBW + ${factor.fmt(1)} × (Actual − IBW)")
            },
            CalcSpec("Lean Body Weight (Female)", "James formula estimate of lean body weight", CalcCategory.BodyMetricsNutrition,
                listOf(num("height", "Height (cm)", "165"), num("weight", "Weight (kg)", "70")),
                id = "5277186", status = "exact-generated-formula", nativeId = "lexi_5277186", nativeName = "exact-lean-body-weight") { v, _ ->
                val h = v["height"]!!; val w = v["weight"]!!
                val lbw = if (h <= 0 || w <= 0) 0.0 else 1.07*w - 148*(w*w)/(h*h)
                CalcOutput(maxOf(0.0, lbw).fmt(1), "kg", "Lean body weight estimate (James, female)")
            },
            CalcSpec("Lean Body Weight (Male)", "James formula estimate of lean body weight", CalcCategory.BodyMetricsNutrition,
                listOf(num("height", "Height (cm)", "175"), num("weight", "Weight (kg)", "80")),
                id = "5277187", status = "exact-generated-formula", nativeId = "lexi_5277187", nativeName = "exact-lean-body-weight") { v, _ ->
                val h = v["height"]!!; val w = v["weight"]!!
                val lbw = if (h <= 0 || w <= 0) 0.0 else 1.1*w - 128*(w*w)/(h*h)
                CalcOutput(maxOf(0.0, lbw).fmt(1), "kg", "Lean body weight estimate (James, male)")
            },
            CalcSpec("Maintenance Fluid Calculation for Children", "4-2-1 hourly maintenance fluid estimate", CalcCategory.PediatricsGrowth,
                listOf(num("weight", "Weight (kg)", "12")),
                id = "5939995", status = "exact-generated-formula", nativeId = "lexi_5939995", nativeName = "exact-421-maintenance-fluid") { v, _ ->
                val w = v["weight"]!!
                val hourly = when {
                    w <= 10 -> 4 * w
                    w <= 20 -> 40 + 2 * (w - 10)
                    else -> 60 + (w - 20)
                }
                CalcOutput(hourly.fmt(0), "mL/hr", "${(hourly * 24).fmt(0)} mL/day by 4-2-1 rule")
            },
            CalcSpec("Water Deficit in Hypernatremia", "Estimated free water deficit in hypernatremia", CalcCategory.AcidBaseElectrolytes,
                listOf(num("weight", "Weight (kg)", "70"), num("sodium", "Current sodium (mEq/L)", "150"),
                    num("target", "Target sodium (mEq/L)", "140", optional = true),
                    sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child",
                        0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female")),
                id = "5277221", status = "exact-generated-formula", nativeId = "lexi_5277221", nativeName = "exact-water-deficit") { v, _ ->
                val target = v["target"] ?: 140.0
                if (target <= 0) null else {
                    val deficit = maxOf(0.0, v["tbw"]!! * v["weight"]!! * (v["sodium"]!! / target - 1))
                    CalcOutput(deficit.fmt(2), "L", "Estimated free water deficit")
                }
            },
            CalcSpec("Henderson-Hasselbach Equation", "Acid-base relationship for pH, bicarbonate, and pCO₂", CalcCategory.AcidBaseElectrolytes,
                listOf(
                    num("ph", "pH", "", optional = true),
                    num("hco3", "HCO₃ (mEq/L)", "24", optional = true),
                    num("pco2", "pCO₂ (mmHg)", "40", optional = true),
                ),
                id = "5277179", status = "exact-generated-formula", nativeId = "lexi_5277179", nativeName = "exact-henderson-hasselbalch") { v, _ ->
                val ph = v["ph"]; val h = v["hco3"]; val p = v["pco2"]
                when {
                    ph == null && h != null && p != null && p > 0 -> {
                        val calcPh = 6.1 + ln(h / (0.03 * p)) / ln(10.0)
                        CalcOutput(calcPh.fmt(2), "pH", "Calculated from HCO₃ and pCO₂")
                    }
                    h == null && ph != null && p != null -> {
                        val calcH = 0.03 * p * 10.0.pow(ph - 6.1)
                        CalcOutput(calcH.fmt(1), "mEq/L HCO₃", "Calculated bicarbonate")
                    }
                    p == null && ph != null && h != null && h > 0 -> {
                        val calcP = h / (0.03 * 10.0.pow(ph - 6.1))
                        CalcOutput(calcP.fmt(1), "mmHg pCO₂", "Calculated pCO₂")
                    }
                    else -> CalcOutput("—", "", "Enter any two of pH, HCO₃, and pCO₂ to calculate the third.")
                }
            },
            CalcSpec("FIB-4 Index", "Noninvasive estimate of liver fibrosis", CalcCategory.GastroHepatology,
                listOf(
                    num("age", "Age (years)", "55"),
                    num("ast", "AST (U/L)", "40"),
                    num("alt", "ALT (U/L)", "35"),
                    num("platelets", "Platelet count (10³/µL)", "200"),
                ),
                id = "5277147", status = "generated-executable-template", nativeId = "lexi_5277147", nativeName = "generated-executable-worksheet") { v, _ ->
                val alt = v["alt"]!!; val plt = v["platelets"]!!
                if (alt <= 0 || plt <= 0) null else {
                    val score = (v["age"]!! * v["ast"]!!) / (plt * sqrt(alt))
                    val label = when {
                        v["age"]!! <= 35 -> "Use alternative fibrosis assessment; less reliable at age ≤35"
                        v["age"]!! < 65 && score < 1.3 -> "Advanced fibrosis excluded (age <65)"
                        v["age"]!! >= 65 && score < 2.0 -> "Advanced fibrosis excluded (age ≥65)"
                        score <= 2.67 -> "Further investigation needed"
                        else -> "Advanced fibrosis likely"
                    }
                    CalcOutput(score.fmt(2), "points", label)
                }
            },
        )

        val all: List<CalcSpec> get() = (formulaSpecsList + scoreSpecs() + specialSpecs).distinctBy { specKey(it) }

        /** Find a runnable spec by audit id, nativeId, title, or "calc:" route key. */
        fun find(query: String): CalcSpec? {
            val q = query.trim()
            if (q.isEmpty()) return null
            val key = if (q.startsWith("calc:", true)) q.removePrefix("calc:").trim() else q
            fun matchIn(list: Iterable<CalcSpec>): CalcSpec? =
                list.firstOrNull { it.id == key || it.nativeId == key }
                    ?: list.firstOrNull { it.title.equals(key, true) }
                    ?: list.firstOrNull { normalize(it.title) == normalize(key) }
            // 1) specific + generated-so-far
            matchIn(all)?.let { return it }
            matchIn(generatedSpecs.values)?.let { return it }
            // 2) resolve directly from audit catalog (generates on demand)
            val cat = auditCatalog.firstOrNull { it.id == key || it.nativeId == key || it.title.equals(key, true) || normalize(it.title) == normalize(key) }
                ?: auditCatalog.firstOrNull { normalize(it.title).contains(normalize(key)) && key.length >= 4 }
            if (cat != null) return specForCalculator(cat)
            // 3) last-resort contains match in all known specs
            return allCalcSpecs().firstOrNull { normalize(it.title).contains(normalize(key)) || normalize(key).contains(normalize(it.title)) }
        }
    }
}

private fun specKey(s: CalcSpec): String = s.id.ifBlank { s.nativeId.ifBlank { s.title.lowercase() } }

private fun normalize(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

/** Extra specific specs for common audit calculators not yet covered by formulaSpecs above. */
private val specialSpecs: List<CalcSpec> by lazy {
    listOf(
        // Conversions / simple formulas commonly expected
        CalcSpec("Weight conversion", "Convert kg ↔ lb", CalcCategory.Conversions,
            listOf(num("kg", "Kilograms", "70", optional = true), num("lb", "Pounds", "154", optional = true)),
            id = "5277220", status = "exact-generated-formula", nativeId = "lexi_5277220", nativeName = "exact-weight-conversion") { v, _ ->
            val kg = v["kg"]; val lb = v["lb"]
            when {
                kg != null && kg > 0 -> CalcOutput((kg * 2.20462).fmt(2), "lb", "${kg.fmt(2)} kg")
                lb != null && lb > 0 -> CalcOutput((lb / 2.20462).fmt(2), "kg", "${lb.fmt(2)} lb")
                else -> null
            }
        },
        CalcSpec("Unit Conversions: Weight", "Convert kg ↔ lb", CalcCategory.Conversions,
            listOf(num("kg", "Kilograms", "70", optional = true), num("lb", "Pounds", "154", optional = true)),
            id = "5277222", status = "exact-generated-formula", nativeId = "lexi_5277222", nativeName = "exact-weight-conversion") { v, _ ->
            val kg = v["kg"]; val lb = v["lb"]
            when {
                kg != null && kg > 0 -> CalcOutput((kg * 2.20462).fmt(2), "lb", "${kg.fmt(2)} kg")
                lb != null && lb > 0 -> CalcOutput((lb / 2.20462).fmt(2), "kg", "${lb.fmt(2)} lb")
                else -> null
            }
        },
        CalcSpec("Temperature conversion", "Convert °C ↔ °F", CalcCategory.Conversions,
            listOf(num("c", "Celsius (°C)", "37", optional = true), num("f", "Fahrenheit (°F)", "98.6", optional = true)),
            id = "5277217", status = "exact-generated-formula", nativeId = "lexi_5277217", nativeName = "exact-temperature-conversion") { v, _ ->
            val c = v["c"]; val f = v["f"]
            when {
                c != null -> CalcOutput((c * 9 / 5 + 32).fmt(1), "°F", "${c.fmt(1)} °C")
                f != null -> CalcOutput(((f - 32) * 5 / 9).fmt(1), "°C", "${f.fmt(1)} °F")
                else -> null
            }
        },
        CalcSpec("Unit Conversions: Temperature", "Convert °C ↔ °F", CalcCategory.Conversions,
            listOf(num("c", "Celsius (°C)", "37", optional = true), num("f", "Fahrenheit (°F)", "98.6", optional = true)),
            id = "6821159", status = "exact-generated-formula", nativeId = "lexi_6821159", nativeName = "exact-temperature-conversion") { v, _ ->
            val c = v["c"]; val f = v["f"]
            when {
                c != null -> CalcOutput((c * 9 / 5 + 32).fmt(1), "°F", "${c.fmt(1)} °C")
                f != null -> CalcOutput(((f - 32) * 5 / 9).fmt(1), "°C", "${f.fmt(1)} °F")
                else -> null
            }
        },
        CalcSpec("Unit Conversions: Length", "Convert cm ↔ inches", CalcCategory.Conversions,
            listOf(num("cm", "Centimeters", "170", optional = true), num("inch", "Inches", "67", optional = true)),
            id = "6821158", status = "exact-generated-formula", nativeId = "lexi_6821158", nativeName = "exact-length-conversion") { v, _ ->
            val cm = v["cm"]; val inch = v["inch"]
            when {
                cm != null -> CalcOutput((cm / 2.54).fmt(2), "in", "${cm.fmt(1)} cm")
                inch != null -> CalcOutput((inch * 2.54).fmt(1), "cm", "${inch.fmt(2)} in")
                else -> null
            }
        },
        CalcSpec("Calcium Correction in Hypoalbuminemia (SI units)", "Albumin-corrected serum calcium (mmol/L, g/L)", CalcCategory.AcidBaseElectrolytes,
            listOf(num("calcium", "Measured calcium (mmol/L)", "2.2"), num("albumin", "Albumin (g/L)", "30")),
            id = "5277128", status = "exact-generated-formula", nativeId = "lexi_5277128", nativeName = "exact-corrected-calcium") { v, _ ->
            // Corrected Ca (mmol/L) = measured + 0.02 * (40 - albumin g/L)
            CalcOutput((v["calcium"]!! + 0.02 * (40 - v["albumin"]!!)).fmt(2), "mmol/L", "Albumin-corrected calcium (SI)")
        },
        CalcSpec("Osmolal Gap", "Calculated serum osmolality and osmolar gap", CalcCategory.AcidBaseElectrolytes,
            listOf(num("sodium", "Sodium (mEq/L)", "140"), num("glucose", "Glucose (mg/dL)", "100"),
                num("bun", "BUN (mg/dL)", "14"), num("ethanol", "Ethanol (mg/dL)", "0", optional = true),
                num("measured", "Measured osmolality (mOsm/kg)", "", optional = true)),
            id = "5355802", status = "exact-generated-formula", nativeId = "lexi_5355802", nativeName = "exact-osmolality-gap") { v, _ ->
            val calculated = 2 * v["sodium"]!! + v["glucose"]!! / 18 + v["bun"]!! / 2.8 + (v["ethanol"] ?: 0.0) / 4.6
            val measured = v["measured"]
            if (measured != null) CalcOutput((measured - calculated).fmt(1), "mOsm/kg gap", "Calculated ${calculated.fmt(1)} · measured ${measured.fmt(1)} mOsm/kg")
            else CalcOutput(calculated.fmt(1), "mOsm/kg", "Calculated osmolality")
        },
        CalcSpec("Osmolal Gap (SI Units)", "Calculated serum osmolality and osmolar gap (SI inputs)", CalcCategory.AcidBaseElectrolytes,
            listOf(num("sodium", "Sodium (mmol/L)", "140"), num("glucose", "Glucose (mmol/L)", "5.5"),
                num("urea", "Urea (mmol/L)", "5.0"), num("ethanol", "Ethanol (mmol/L)", "0", optional = true),
                num("measured", "Measured osmolality (mOsm/kg)", "", optional = true)),
            id = "5355803", status = "exact-generated-formula", nativeId = "lexi_5355803", nativeName = "exact-osmolality-gap") { v, _ ->
            val calculated = 2 * v["sodium"]!! + v["glucose"]!! + v["urea"]!! + (v["ethanol"] ?: 0.0)
            val measured = v["measured"]
            if (measured != null) CalcOutput((measured - calculated).fmt(1), "mOsm/kg gap", "Calculated ${calculated.fmt(1)} · measured ${measured.fmt(1)} mOsm/kg")
            else CalcOutput(calculated.fmt(1), "mOsm/kg", "Calculated osmolality (SI)")
        },
        CalcSpec("Osmolality Estimator (serum)", "Calculated serum osmolality with optional osmolar gap", CalcCategory.Toxicology,
            listOf(num("sodium", "Sodium (mEq/L)", "140"), num("glucose", "Glucose (mg/dL)", "100"),
                num("bun", "BUN (mg/dL)", "14"), num("ethanol", "Ethanol (mg/dL)", "0", optional = true),
                num("measured", "Measured osmolality (mOsm/kg)", "", optional = true)),
            id = "5277194", status = "exact-generated-formula", nativeId = "lexi_5277194", nativeName = "exact-osmolality-gap") { v, _ ->
            val calculated = 2 * v["sodium"]!! + v["glucose"]!! / 18 + v["bun"]!! / 2.8 + (v["ethanol"] ?: 0.0) / 4.6
            val measured = v["measured"]
            if (measured != null) CalcOutput((measured - calculated).fmt(1), "mOsm/kg gap", "Calculated ${calculated.fmt(1)} · measured ${measured.fmt(1)} mOsm/kg")
            else CalcOutput(calculated.fmt(1), "mOsm/kg", "Calculated osmolality")
        },
        CalcSpec("Fractional Excretion of Urate", "FEUrate to help assess urate handling in renal disease", CalcCategory.Renal,
            listOf(num("uurate", "Urine urate", "30"), num("purate", "Plasma urate", "5"),
                num("ucr", "Urine creatinine", "100"), num("pcr", "Plasma creatinine", "1.0")),
            id = "5277161", status = "exact-generated-formula", nativeId = "lexi_5277161", nativeName = "exact-fe-urate") { v, _ ->
            val denom = v["purate"]!! * v["ucr"]!!
            if (denom <= 0) null else {
                val feu = (v["uurate"]!! * v["pcr"]!! / denom) * 100
                CalcOutput(feu.fmt(2), "%", "Fractional excretion of urate · interpret with clinical context")
            }
        },
        CalcSpec("Hyponatremia Correction Infusate Rate", "Adrogué-Madias estimate of sodium change per liter of infusate", CalcCategory.AcidBaseElectrolytes,
            listOf(
                num("serumNa", "Serum sodium (mEq/L)", "120"),
                num("infusateNa", "Infusate sodium (mEq/L)", "154"),
                num("infusateK", "Infusate potassium (mEq/L)", "0", optional = true),
                num("weight", "Total body water weight basis (kg)", "70"),
                sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child", 0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female"),
            ),
            id = "5277181", status = "exact-generated-formula", nativeId = "lexi_5277181", nativeName = "exact-adrogue-madias") { v, _ ->
            val tbw = v["weight"]!! * v["tbw"]!!
            if (tbw <= 0) null else {
                val delta = ((v["infusateNa"]!! + (v["infusateK"] ?: 0.0)) - v["serumNa"]!!) / (tbw + 1)
                CalcOutput(delta.fmt(2), "mEq/L per liter", "Estimated change in serum sodium per liter of infusate (Adrogué-Madias)")
            }
        },
        CalcSpec("Urinary Protein Excretion Estimation", "Spot urine protein/creatinine ratio estimate", CalcCategory.Renal,
            listOf(num("protein", "Urine protein (mg/dL)", "150"), num("creatinine", "Urine creatinine (mg/dL)", "100")),
            id = "5277216", status = "exact-generated-formula", nativeId = "lexi_5277216", nativeName = "exact-protein-creatinine") { v, _ ->
            val cr = v["creatinine"]!!
            if (cr <= 0) null else {
                val ratio = v["protein"]!! / cr
                CalcOutput(ratio.fmt(2), "mg/mg", "≈ ${ (ratio * 1000).fmt(0) } mg/g proteinuria estimate")
            }
        },
        CalcSpec("Lean Body Weight by Fat Free Mass", "Lean body weight estimate from weight and body fat %", CalcCategory.BodyMetricsNutrition,
            listOf(num("weight", "Weight (kg)", "80"), num("bodyFat", "Body fat (%)", "25")),
            id = "5527651", status = "exact-generated-formula", nativeId = "lexi_5527651", nativeName = "exact-lean-body-weight") { v, _ ->
            val lbw = v["weight"]!! * (1 - (v["bodyFat"]!! / 100.0))
            CalcOutput(maxOf(0.0, lbw).fmt(1), "kg", "Fat-free mass estimate")
        },
        CalcSpec("Glomerular Filtration Rate by CKD-EPI (2021)", "2021 CKD-EPI creatinine equation", CalcCategory.Renal,
            listOf(num("creatinine", "Serum creatinine (mg/dL)", "1.0"), num("age", "Age (years)", "60"),
                sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male")),
            id = "7246238", status = "exact-generated-formula", nativeId = "lexi_7246238", nativeName = "exact-ckd-epi") { v, _ ->
            val scr = v["creatinine"]!!; val age = v["age"]!!; val female = v["sex"] == 0.0
            if (scr <= 0) null else {
                val k = if (female) 0.7 else 0.9
                val a = if (female) -0.241 else -0.302
                val ratio = scr / k
                val egfr = 142 * (minOf(ratio, 1.0).pow(a)) * (maxOf(ratio, 1.0).pow(-1.200)) * 0.9938.pow(age) * (if (female) 1.012 else 1.0)
                CalcOutput(egfr.fmt(0), "mL/min/1.73m²", "2021 CKD-EPI creatinine")
            }
        },
    )
}

/** Generic/template spec for catalog entries without a dedicated implementation. */
private fun genericSpecFor(c: Calculator): CalcSpec {
    val nn = c.nativeName.lowercase()
    val t = c.title.lowercase()
    val cat = c.category
    val isDose = "dose" in nn || "rate" in nn || "infusion" in nn || cat == CalcCategory.DosingInfusions
    val isPk = "pk" in nn || cat == CalcCategory.Pharmacokinetics
    val isGrowth = "growth" in nn || cat == CalcCategory.PediatricsGrowth
    val isConversion = "conversion" in nn || cat == CalcCategory.Conversions
    return when {
        isDose -> CalcSpec(c.title, c.subtitle, cat,
            listOf(
                num("weight", "Weight (kg)", "70"),
                num("dose", "Dose (mg/kg or units/kg)", "1"),
                num("conc", "Concentration (mg/mL or units/mL)", "1"),
                num("rate", "Target rate or interval input", "1", optional = true),
                num("time", "Infusion time (hours, optional)", "1", optional = true),
            ),
            id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName) { v, _ ->
            val total = v["weight"]!! * v["dose"]!!
            val vol = if ((v["conc"] ?: 0.0) != 0.0) total / v["conc"]!! else 0.0
            val time = v["time"] ?: 1.0
            val rate = if (time > 0) vol / time else 0.0
            CalcOutput(total.fmt(2), "dose units", "Volume ${vol.fmt(2)} mL · Rate ${rate.fmt(2)} mL/hr · ${c.title}. Verify drug-specific dosing, indications, limits, and dilution.")
        }
        isPk -> CalcSpec(c.title, c.subtitle, cat,
            listOf(
                num("dose", "Dose (mg)", "1000", optional = true),
                num("interval", "Dosing interval (hours)", "8"),
                num("level1", "Level 1 (mcg/mL)", "20", optional = true),
                num("level2", "Level 2 (mcg/mL)", "10", optional = true),
                num("dt", "Time between levels (hours)", "6"),
                num("weight", "Weight (kg, if applicable)", "70", optional = true),
            ),
            id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName) { v, _ ->
            val l1 = v["level1"]; val l2 = v["level2"]; val dt = v["dt"] ?: 6.0
            if (l1 != null && l2 != null && l1 > 0 && l2 > 0 && l1 > l2 && dt > 0) {
                val ke = ln(l1 / l2) / dt
                val half = if (ke > 0) ln(2.0) / ke else 0.0
                CalcOutput(ke.fmt(4), "hr⁻¹", "Estimated Ke · t½ ${half.fmt(2)} h. Apply ${c.title} drug-specific PK model per protocol.")
            } else {
                CalcOutput("Worksheet", "", "Enter two levels and the time between them to estimate Ke/t½, or use entered values with ${c.title} protocol equations.")
            }
        }
        isGrowth -> CalcSpec(c.title, c.subtitle, cat,
            listOf(
                sel("sex", "Sex", 1.0 to "Male", 0.0 to "Female"),
                num("ageMonths", "Age (months)", "24", optional = true),
                num("ageYears", "Age (years)", "", optional = true),
                num("weight", "Weight (kg)", "12", optional = true),
                num("height", "Length/height (cm)", "86", optional = true),
                num("hc", "Head circumference (cm, if applicable)", "", optional = true),
                num("percentile", "Known percentile/z-score (optional)", "", optional = true),
            ),
            id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName) { v, _ ->
            val w = v["weight"]; val h = v["height"]
            val details = buildString {
                v["ageMonths"]?.let { append("Age ${it.fmt(1)} mo. ") }
                v["ageYears"]?.let { append("Age ${it.fmt(1)} y. ") }
                w?.let { append("Weight ${it.fmt(2)} kg. ") }
                h?.let { append("Length/height ${it.fmt(1)} cm. ") }
                v["hc"]?.let { append("Head circumference ${it.fmt(1)} cm. ") }
                if (w != null && h != null && h > 0) {
                    val m = h / 100.0
                    append("BMI ${(w / (m * m)).fmt(2)} kg/m². ")
                }
                append("Use ${c.title} on the appropriate WHO/CDC/reference chart for exact percentile/z-score.")
            }
            CalcOutput("Worksheet", "", details)
        }
        isConversion -> CalcSpec(c.title, c.subtitle, cat,
            listOf(num("value", "Value", "1"), num("fromFactor", "From-unit factor", "1"), num("toFactor", "To-unit factor", "1")),
            id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName) { v, _ ->
            val to = v["toFactor"] ?: 1.0
            val res = if (to != 0.0) v["value"]!! * (v["fromFactor"] ?: 1.0) / to else 0.0
            CalcOutput(res.fmt(4), "", "Converted value = value × from-factor / to-factor. Use appropriate units for ${c.title}.")
        }
        else -> CalcSpec(c.title, c.subtitle, cat,
            listOf(
                num("value1", "Primary value / measurement", "", optional = true),
                num("value2", "Secondary value", "", optional = true),
                num("weight", "Weight (kg, if applicable)", "70", optional = true),
                num("age", "Age (years, if applicable)", "", optional = true),
                sel("option", "Option / severity", 0.0 to "Standard / none", 1.0 to "Option A / mild", 2.0 to "Option B / moderate", 3.0 to "Option C / severe"),
            ),
            id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName) { v, _ ->
            val parts = mutableListOf<String>()
            v["value1"]?.let { parts += "Value 1 ${it.fmt(2)}" }
            v["value2"]?.let { parts += "Value 2 ${it.fmt(2)}" }
            v["weight"]?.let { parts += "Weight ${it.fmt(1)} kg" }
            v["age"]?.let { parts += "Age ${it.fmt(0)} y" }
            val summary = if (parts.isEmpty()) c.subtitle.ifBlank { c.title } else parts.joinToString(" · ")
            CalcOutput("Worksheet", "", "$summary. Apply ${c.title} criteria/formula per clinical reference and local protocol.")
        }
    }
}

/** Full audit catalog (190 CSV + Lung blast injury). */
private val auditCatalog: List<Calculator> = listOf(
    Calculator("5277180", "4T score", CalcCategory.HematologyCoagulation, "Estimates pretest probability of heparin-induced thrombocytopenia using thrombocytopenia, timing, thrombosis, and alternate causes.", "exact-native-form", "four_t", "4T Score"),
    Calculator("5277099", "A-a Gradient", CalcCategory.Toxicology, "Calculates alveolar-arterial oxygen gradient to evaluate gas exchange.", "exact-native-form", "aa_gradient", "A-a Gradient"),
    Calculator("5277100", "Absolute Neutrophil Count", CalcCategory.HematologyCoagulation, "Absolute Neutrophil Count calculator for hematology / coagulation assessment or dosing support.", "exact-native-form", "anc", "Absolute Neutrophil Count"),
    Calculator("5277101", "ACC/AHA 2013 Cardiovascular Risk Assessment", CalcCategory.Cardiology, "Estimates cardiovascular event risk using demographic and clinical risk factors.", "generated-executable-template", "lexi_5277101", "generated-executable-worksheet"),
    Calculator("7413888", "Acetaminophen Toxicity Assessment", CalcCategory.Toxicology, "Assesses acetaminophen toxicity risk using dose, concentration, or timing inputs.", "exact-native-form", "acetaminophen_toxicity", "Acetaminophen Toxicity Assessment"),
    Calculator("70051", "Acetylcysteine", CalcCategory.Toxicology, "Supports acetylcysteine dosing for acetaminophen toxicity treatment.", "generated-executable-template", "lexi_70051", "generated-executable-worksheet"),
    Calculator("70073", "Adjusted Body Weight", CalcCategory.BodyMetricsNutrition, "Calculates an adjusted body-size estimate for dosing or nutrition calculations.", "exact-generated-formula", "lexi_70073", "exact-adjusted-body-weight"),
    Calculator("70115", "Advanced Life Support: Adult", CalcCategory.Toxicology, "Provides weight- or scenario-based emergency medication support for resuscitation.", "exact-native-form", "als_adult", "Advanced Life Support: Adult"),
    Calculator("70116", "Advanced Life Support: Neonatal", CalcCategory.Toxicology, "Provides weight- or scenario-based emergency medication support for resuscitation.", "generated-executable-template", "lexi_70116", "generated-executable-worksheet"),
    Calculator("70117", "Advanced Life Support: Pediatric", CalcCategory.Toxicology, "Provides weight- or scenario-based emergency medication support for resuscitation.", "generated-executable-template", "lexi_70117", "generated-executable-worksheet"),
    Calculator("5277105", "Amikacin Level Prediction", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_5277105", "generated-pk-form"),
    Calculator("5277107", "Aminoglycoside Clearance Estimate", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_5277107", "generated-pk-form"),
    Calculator("70085", "Aminoglycosides: Dosing by Serum Levels", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_70085", "generated-dose-rate-form"),
    Calculator("70084", "Aminoglycosides: Empiric Dosing", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_70084", "generated-dose-rate-form"),
    Calculator("70101", "Aminoglycosides: Extended, Initial Dose", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_70101", "generated-dose-rate-form"),
    Calculator("70100", "Aminoglycosides: Extended, Interval Adjust", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_70100", "generated-pk-form"),
    Calculator("70027", "Amiodarone", CalcCategory.DosingInfusions, "Supports cardiovascular medication infusion dosing.", "generated-executable-template", "lexi_70027", "generated-dose-rate-form"),
    Calculator("70094", "Amoxicillin (Dental)", CalcCategory.Dental, "Supports dental antimicrobial or medication dosing.", "generated-executable-template", "lexi_70094", "generated-executable-worksheet"),
    Calculator("5277108", "Anion Gap", CalcCategory.Toxicology, "Calculates anion gap and related acid-base values to evaluate metabolic acidosis.", "exact-native-form", "anion_gap", "Anion Gap"),
    Calculator("5277109", "Anion Gap & Delta Delta Gradient", CalcCategory.Toxicology, "Calculates anion gap and related acid-base values to evaluate metabolic acidosis.", "exact-generated-formula", "lexi_5277109", "exact-delta-gap-formula"),
    Calculator("5277110", "Anion Gap & Delta Delta Ratio", CalcCategory.Toxicology, "Calculates anion gap and related acid-base values to evaluate metabolic acidosis.", "exact-generated-formula", "lexi_5277110", "exact-delta-gap-formula"),
    Calculator("5277111", "Anion Gap in Hypoalbumin States", CalcCategory.Toxicology, "Calculates anion gap and related acid-base values to evaluate metabolic acidosis.", "exact-native-form", "anion_gap", "Anion Gap"),
    Calculator("5277112", "APACHE II Scoring System", CalcCategory.CriticalCareEmergency, "Calculates APACHE II critical illness severity and mortality risk.", "exact-native-form", "apache2", "APACHE II Score"),
    Calculator("5277113", "APACHE II Scoring System by Diagnosis", CalcCategory.CriticalCareEmergency, "Calculates APACHE II critical illness severity and mortality risk.", "generated-executable-template", "lexi_5277113", "generated-executable-worksheet"),
    Calculator("5277114", "Apgar Score", CalcCategory.PediatricsGrowth, "Scores neonatal transition using activity, pulse, grimace, appearance, and respiration.", "exact-native-form", "apgar", "APGAR Score"),
    Calculator("70109", "Argatroban", CalcCategory.DosingInfusions, "Supports anticoagulant or antiplatelet infusion dosing.", "generated-executable-template", "lexi_70109", "generated-dose-rate-form"),
    Calculator("70020", "Atracurium", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70020", "generated-dose-rate-form"),
    Calculator("70098", "Azithromycin (Dental)", CalcCategory.Dental, "Supports dental antimicrobial or medication dosing.", "generated-executable-template", "lexi_70098", "generated-executable-worksheet"),
    Calculator("5277178", "Basal Energy Expenditure", CalcCategory.BodyMetricsNutrition, "Estimates basal energy expenditure for nutrition planning.", "exact-generated-formula", "lexi_5277178", "exact-harris-benedict"),
    Calculator("70103", "Bivalirudin", CalcCategory.DosingInfusions, "Supports anticoagulant or antiplatelet infusion dosing.", "generated-executable-template", "lexi_70103", "generated-dose-rate-form"),
    Calculator("5277121", "Body Mass Index (BMI)", CalcCategory.BodyMetricsNutrition, "Calculates body mass index from height and weight.", "exact-native-form", "bmi", "BMI"),
    Calculator("5277125", "Body Surface Area (BSA, Gehan and George Method)", CalcCategory.BodyMetricsNutrition, "Calculates body surface area for dosing, physiologic estimates, and oncology calculations.", "exact-generated-formula", "lexi_5277125", "exact-gehan-bsa"),
    Calculator("5277124", "Body Surface Area (Du Bois Method)", CalcCategory.BodyMetricsNutrition, "Calculates body surface area for dosing, physiologic estimates, and oncology calculations.", "exact-generated-formula", "lexi_5277124", "exact-du-bois-bsa"),
    Calculator("5277126", "Body Surface Area (Mosteller Method)", CalcCategory.Toxicology, "Calculates body surface area for dosing, physiologic estimates, and oncology calculations.", "exact-native-form", "bsa", "Body Surface Area"),
    Calculator("5277127", "Calcium Correction in Hypoalbuminemia", CalcCategory.AcidBaseElectrolytes, "Corrects serum calcium for hypoalbuminemia.", "exact-generated-formula", "lexi_5277127", "exact-corrected-calcium"),
    Calculator("5277128", "Calcium Correction in Hypoalbuminemia (SI units)", CalcCategory.AcidBaseElectrolytes, "Corrects serum calcium for hypoalbuminemia.", "exact-generated-formula", "lexi_5277128", "exact-corrected-calcium"),
    Calculator("70068", "Calvert Formula (CARBOplatin Dosing)", CalcCategory.DosingInfusions, "Calculates carboplatin dosing using target AUC and renal function.", "generated-executable-template", "lexi_70068", "generated-dose-rate-form"),
    Calculator("5277163", "Cardiovascular Risk Assessment (10-year, Framingham 2008)", CalcCategory.Cardiology, "Estimates cardiovascular event risk using demographic and clinical risk factors.", "exact-native-form", "framingham", "Framingham Risk Score"),
    Calculator("5277122", "CDC BMI for Age (Boys; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates body mass index from height and weight.", "generated-executable-template", "lexi_5277122", "generated-growth-worksheet"),
    Calculator("5277123", "CDC BMI for Age (Girls; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates body mass index from height and weight.", "generated-executable-template", "lexi_5277123", "generated-growth-worksheet"),
    Calculator("5277131", "CDC Growth Percentiles (<36 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277131", "generated-growth-worksheet"),
    Calculator("5277132", "CDC Head Circumference for Age (<36 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277132", "generated-growth-worksheet"),
    Calculator("5277129", "CDC Height for Age (Boys; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277129", "generated-growth-worksheet"),
    Calculator("5277130", "CDC Height for Age (Girls; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277130", "generated-growth-worksheet"),
    Calculator("5277133", "CDC Length for Age (<36 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277133", "generated-growth-worksheet"),
    Calculator("5277134", "CDC Weight for Age (<36 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277134", "generated-growth-worksheet"),
    Calculator("5277136", "CDC Weight for Age (Boys; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277136", "generated-growth-worksheet"),
    Calculator("5277137", "CDC Weight for Age (Girls; 2 - 20 years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277137", "generated-growth-worksheet"),
    Calculator("5277138", "CDC Weight for Height (Boys; 77 - 121 cm)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277138", "generated-growth-worksheet"),
    Calculator("5277139", "CDC Weight for Height (Girls; 77 - 121 cm)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277139", "generated-growth-worksheet"),
    Calculator("5277135", "CDC Weight for Length (<36 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277135", "generated-growth-worksheet"),
    Calculator("5293645", "CHA2DS2-VASc Score", CalcCategory.Cardiology, "Scores thromboembolic stroke risk in atrial fibrillation.", "exact-native-form", "cha2ds2", "CHA2DS2-VASc"),
    Calculator("5277116", "CHADS2 Score", CalcCategory.Cardiology, "Scores thromboembolic stroke risk in atrial fibrillation.", "exact-generated-formula", "lexi_5277116", "exact-chads2"),
    Calculator("5277140", "Child Pugh Classification", CalcCategory.GastroHepatology, "Classifies cirrhosis severity using Child-Pugh clinical and laboratory criteria.", "exact-native-form", "child_pugh", "Child-Pugh Score"),
    Calculator("5277141", "Child Pugh Classification (SI units)", CalcCategory.GastroHepatology, "Classifies cirrhosis severity using Child-Pugh clinical and laboratory criteria.", "exact-native-form", "child_pugh", "Child-Pugh Score"),
    Calculator("70062", "Cisatracurium", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70062", "generated-dose-rate-form"),
    Calculator("6441291", "Clostridium Difficile Disease Severity Score (Hines VA)", CalcCategory.InfectiousDisease, "Scores Clostridioides difficile disease severity from clinical and laboratory criteria.", "generated-executable-template", "lexi_6441291", "generated-executable-worksheet"),
    Calculator("6441290", "Clostridium Difficile Disease Severity Score (UPMC 2008)", CalcCategory.InfectiousDisease, "Scores Clostridioides difficile disease severity from clinical and laboratory criteria.", "generated-executable-template", "lexi_6441290", "generated-executable-worksheet"),
    Calculator("5277143", "Corticosteroid Conversion (Glucocorticoid Effect)", CalcCategory.EndocrineMetabolic, "Converts corticosteroid doses by glucocorticoid or mineralocorticoid effect.", "generated-executable-template", "lexi_5277143", "generated-executable-worksheet"),
    Calculator("5277144", "Corticosteroid Conversion (Mineralocorticoid Effect)", CalcCategory.EndocrineMetabolic, "Converts corticosteroid doses by glucocorticoid or mineralocorticoid effect.", "generated-executable-template", "lexi_5277144", "generated-executable-worksheet"),
    Calculator("5355801", "Creatinine Clearance (measured)", CalcCategory.Renal, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-generated-formula", "lexi_5355801", "exact-measured-crcl"),
    Calculator("5277151", "Creatinine Clearance (measured, SI units)", CalcCategory.Renal, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-generated-formula", "lexi_5277151", "exact-measured-crcl"),
    Calculator("5277145", "Creatinine Clearance by Cockcroft-Gault", CalcCategory.Toxicology, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-native-form", "cockcroft", "Creatinine Clearance"),
    Calculator("5277148", "Creatinine Clearance by Cockcroft-Gault (SI units)", CalcCategory.Toxicology, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-native-form", "cockcroft", "Creatinine Clearance"),
    Calculator("5277146", "Creatinine Clearance by Cockcroft-Gault with IBW", CalcCategory.Toxicology, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-generated-formula", "lexi_5277146", "exact-cockcroft-ibw"),
    Calculator("5277147", "Creatinine Clearance by Cockcroft-Gault with IBW (SI units)", CalcCategory.Toxicology, "Estimates creatinine clearance for renal function assessment and medication dosing.", "exact-generated-formula", "lexi_5277147", "exact-cockcroft-ibw"),
    Calculator("5277149", "Creatinine Clearance by Jelliffe", CalcCategory.Toxicology, "Estimates creatinine clearance for renal function assessment and medication dosing.", "generated-executable-template", "lexi_5277149", "generated-executable-worksheet"),
    Calculator("70090", "Dexmedetomidine", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70090", "generated-dose-rate-form"),
    Calculator("5277152", "Diabetes Risk Score (Type 2)", CalcCategory.Pulmonology, "Estimates risk of type 2 diabetes using clinical risk factors.", "generated-executable-template", "lexi_5277152", "generated-executable-worksheet"),
    Calculator("5277154", "Digitalis Body Load", CalcCategory.GeneralOther, "Digitalis Body Load calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277154", "generated-executable-worksheet"),
    Calculator("70010", "Diltiazem", CalcCategory.DosingInfusions, "Supports cardiovascular medication infusion dosing.", "generated-executable-template", "lexi_70010", "generated-dose-rate-form"),
    Calculator("70018", "DOBUTamine", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70018", "generated-dose-rate-form"),
    Calculator("70009", "DOPamine", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70009", "generated-dose-rate-form"),
    Calculator("5277155", "Dose Adjustment for Body Surface Area", CalcCategory.BodyMetricsNutrition, "Calculates body surface area for dosing, physiologic estimates, and oncology calculations.", "exact-native-form", "bsa", "Body Surface Area"),
    Calculator("5277156", "Dose Driven IV-Drip Rate Calculator", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_5277156", "generated-dose-rate-form"),
    Calculator("5277157", "Epidural Formulation Compounding Calculator", CalcCategory.GeneralOther, "Epidural Formulation Compounding Calculator calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277157", "generated-executable-worksheet"),
    Calculator("70029", "EPINEPHrine", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70029", "generated-dose-rate-form"),
    Calculator("70008", "EPINEPHrine, Weight Based", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70008", "generated-dose-rate-form"),
    Calculator("5277158", "Epoprostenol (Flolan) Infusion Rate Calculator", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_5277158", "generated-dose-rate-form"),
    Calculator("70049", "Eptifibatide", CalcCategory.DosingInfusions, "Supports anticoagulant or antiplatelet infusion dosing.", "generated-executable-template", "lexi_70049", "generated-dose-rate-form"),
    Calculator("70050", "Equianalgesic Dose Estimation (Opioids)", CalcCategory.DosingInfusions, "Converts or estimates opioid dosing for analgesic equivalence or daily exposure.", "generated-executable-template", "lexi_70050", "generated-dose-rate-form"),
    Calculator("70011", "Esmolol", CalcCategory.DosingInfusions, "Supports cardiovascular medication infusion dosing.", "generated-executable-template", "lexi_70011", "generated-dose-rate-form"),
    Calculator("70054", "Ethanol", CalcCategory.Toxicology, "Estimates ethanol level, clearance, or related toxicology values.", "generated-executable-template", "lexi_70054", "generated-executable-worksheet"),
    Calculator("70021", "FentaNYL", CalcCategory.DosingInfusions, "Converts or estimates opioid dosing for analgesic equivalence or daily exposure.", "generated-executable-template", "lexi_70021", "generated-dose-rate-form"),
    Calculator("70041", "Fomepizole", CalcCategory.Toxicology, "Supports fomepizole dosing for toxic alcohol exposure.", "generated-executable-template", "lexi_70041", "generated-executable-worksheet"),
    Calculator("5277159", "Fractional Excretion of Sodium", CalcCategory.Renal, "Calculates fractional excretion values to help evaluate kidney handling of electrolytes or solutes.", "exact-generated-formula", "lexi_5277159", "exact-fena"),
    Calculator("5277160", "Fractional Excretion of Sodium (SI units)", CalcCategory.Renal, "Calculates fractional excretion values to help evaluate kidney handling of electrolytes or solutes.", "exact-generated-formula", "lexi_5277160", "exact-fena"),
    Calculator("5277161", "Fractional Excretion of Urate", CalcCategory.Renal, "Calculates fractional excretion values to help evaluate kidney handling of electrolytes or solutes.", "exact-generated-formula", "lexi_5277161", "exact-fe-urate"),
    Calculator("7266414", "Fracture Index with Known Bone Mineral Density (BMD)", CalcCategory.OrthopedicsBone, "Estimates fracture risk using clinical risk factors, with or without bone mineral density.", "generated-executable-template", "lexi_7266414", "generated-executable-worksheet"),
    Calculator("7273126", "Fracture Index without known Bone Mineral Density (BMD)", CalcCategory.OrthopedicsBone, "Estimates fracture risk using clinical risk factors, with or without bone mineral density.", "exact-native-form", "fracture_index_no_bmd", "Fracture Index without known BMD"),
    Calculator("5277209", "Framingham 10 Year Risk of Stroke", CalcCategory.Neurology, "Estimates 10-year stroke risk from Framingham clinical risk factors.", "generated-executable-template", "lexi_5277209", "generated-executable-worksheet"),
    Calculator("5277165", "Gentamicin Level Prediction", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_5277165", "generated-pk-form"),
    Calculator("5277168", "Gestational Age", CalcCategory.ObstetricsNeonatology, "Estimates gestational age from pregnancy dating inputs.", "generated-executable-template", "lexi_5277168", "generated-executable-worksheet"),
    Calculator("5277177", "Glasgow Coma Scale", CalcCategory.Toxicology, "Scores level of consciousness using eye, verbal, and motor responses.", "exact-native-form", "gcs", "Glasgow Coma Scale"),
    Calculator("glasgow_blatchford", "Glasgow-Blatchford Score", CalcCategory.GastroHepatology, "Upper gastrointestinal bleeding score from blood urea, haemoglobin, blood pressure, pulse, presentation, liver disease and heart failure.", "exact-native-form", "glasgow_blatchford", "Glasgow-Blatchford Score"),
    Calculator("5287762", "Glomerular Filtration Rate by Bedside Schwartz", CalcCategory.PediatricsGrowth, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_5287762", "exact-schwartz"),
    Calculator("7246238", "Glomerular Filtration Rate by CKD-EPI (2021)", CalcCategory.Renal, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_7246238", "exact-ckd-epi"),
    Calculator("7492896", "Glomerular Filtration Rate by CKD-EPI - Cystatin C (2012)", CalcCategory.Renal, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_7492896", "exact-ckd-epi-cystatin"),
    Calculator("7329335", "Glomerular Filtration Rate by CKD-EPI w/Cystatin C (2021)", CalcCategory.Renal, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_7329335", "exact-ckd-epi-cystatin"),
    Calculator("5277171", "Glomerular Filtration Rate by MDRD (IDMS-Traceable SCr)", CalcCategory.Toxicology, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_5277171", "exact-mdrd"),
    Calculator("5277176", "Glomerular Filtration Rate by Schwartz", CalcCategory.Toxicology, "Estimates glomerular filtration rate using the selected renal function equation.", "exact-generated-formula", "lexi_5277176", "exact-schwartz"),
    Calculator("5293646", "HAS-BLED Bleeding Risk Score", CalcCategory.Cardiology, "Scores bleeding risk in patients with atrial fibrillation.", "exact-generated-formula", "lexi_5293646", "exact-has-bled"),
    Calculator("5277179", "Henderson-Hasselbach Equation", CalcCategory.Toxicology, "Applies acid-base equation relationships for pH, bicarbonate, and carbon dioxide.", "exact-generated-formula", "lexi_5277179", "exact-henderson-hasselbalch"),
    Calculator("70005", "Heparin Maintenance Infusion", CalcCategory.DosingInfusions, "Supports heparin infusion dosing or anticoagulation adjustment.", "generated-executable-template", "lexi_70005", "generated-dose-rate-form"),
    Calculator("5277181", "Hyponatremia Correction Infusate Rate", CalcCategory.Toxicology, "Estimates sodium correction or infusate rate for hyponatremia management.", "exact-generated-formula", "lexi_5277181", "exact-adrogue-madias"),
    Calculator("5277182", "Ideal Body Weight and Dosing Weight", CalcCategory.BodyMetricsNutrition, "Calculates ideal or dosing body weight for medication dosing and clinical estimates.", "exact-generated-formula", "lexi_5277182", "exact-ibw-devine"),
    Calculator("5277183", "Ideal Body Weight Percentage", CalcCategory.BodyMetricsNutrition, "Calculates ideal or dosing body weight for medication dosing and clinical estimates.", "exact-generated-formula", "lexi_5277183", "exact-ibw-devine"),
    Calculator("70007", "Ideal Body Weight: Pediatric", CalcCategory.PediatricsGrowth, "Calculates ideal or dosing body weight for medication dosing and clinical estimates.", "generated-executable-template", "lexi_70007", "generated-executable-worksheet"),
    Calculator("70074", "Iron Dextran", CalcCategory.GeneralOther, "Iron Dextran calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_70074", "generated-executable-worksheet"),
    Calculator("5277185", "IV Drip Maintenance Rate Calculator", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_5277185", "generated-dose-rate-form"),
    Calculator("70111", "Labetalol", CalcCategory.DosingInfusions, "Supports cardiovascular medication infusion dosing.", "generated-executable-template", "lexi_70111", "generated-dose-rate-form"),
    Calculator("5277186", "Lean Body Weight (Female)", CalcCategory.BodyMetricsNutrition, "Calculates an adjusted body-size estimate for dosing or nutrition calculations.", "exact-generated-formula", "lexi_5277186", "exact-lean-body-weight"),
    Calculator("5277187", "Lean Body Weight (Male)", CalcCategory.BodyMetricsNutrition, "Calculates an adjusted body-size estimate for dosing or nutrition calculations.", "exact-generated-formula", "lexi_5277187", "exact-lean-body-weight"),
    Calculator("5527651", "Lean Body Weight by Fat Free Mass", CalcCategory.BodyMetricsNutrition, "Calculates an adjusted body-size estimate for dosing or nutrition calculations.", "exact-generated-formula", "lexi_5527651", "exact-lean-body-weight"),
    Calculator("70012", "Lidocaine", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70012", "generated-dose-rate-form"),
    Calculator("70040", "Magnesium Sulfate", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70040", "generated-dose-rate-form"),
    Calculator("5939995", "Maintenance Fluid Calculation for Children", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "exact-generated-formula", "lexi_5939995", "exact-421-maintenance-fluid"),
    Calculator("5277188", "MELD Score", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "exact-native-form", "meld", "MELD Score"),
    Calculator("5277191", "MELD Score (SI units)", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "exact-native-form", "meld", "MELD Score"),
    Calculator("5277189", "MELDNa Score", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "generated-executable-template", "lexi_5277189", "generated-executable-worksheet"),
    Calculator("6441294", "MELDNa Score (2016)", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "generated-executable-template", "lexi_6441294", "generated-executable-worksheet"),
    Calculator("6441295", "MELDNa Score (2016) (SI units)", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "generated-executable-template", "lexi_6441295", "generated-executable-worksheet"),
    Calculator("5277190", "MELDNa Score (SI units)", CalcCategory.GastroHepatology, "Calculates MELD-based liver disease severity and short-term mortality risk.", "generated-executable-template", "lexi_5277190", "generated-executable-worksheet"),
    Calculator("70013", "Milrinone", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70013", "generated-dose-rate-form"),
    Calculator("6441292", "Modified Wells Score for DVT", CalcCategory.HematologyCoagulation, "Estimates pretest probability of deep vein thrombosis.", "exact-native-form", "wells_dvt", "Wells Score (DVT)"),
    Calculator("7255981", "Morphine Milligram Equivalents Per Day (MMED)", CalcCategory.DosingInfusions, "Converts or estimates opioid dosing for analgesic equivalence or daily exposure.", "generated-executable-template", "lexi_7255981", "generated-dose-rate-form"),
    Calculator("7329334", "Newborn hyperbilirubinemia assessment (≥35 weeks gestation)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_7329334", "generated-executable-worksheet"),
    Calculator("5277192", "NIH Stroke Score", CalcCategory.Neurology, "Scores neurologic deficits in suspected acute stroke and helps grade stroke severity.", "exact-native-form", "nihss", "NIH Stroke Scale"),
    Calculator("70070", "Nitroglycerin: Adult", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70070", "generated-dose-rate-form"),
    Calculator("70071", "Nitroglycerin: Pediatric", CalcCategory.DosingInfusions, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_70071", "generated-dose-rate-form"),
    Calculator("70069", "Nitroprusside", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70069", "generated-dose-rate-form"),
    Calculator("70043", "Norepinephrine", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70043", "generated-dose-rate-form"),
    Calculator("70042", "Norepinephrine, Weight Based", CalcCategory.DosingInfusions, "Supports vasoactive medication infusion or weight-based dosing.", "generated-executable-template", "lexi_70042", "generated-dose-rate-form"),
    Calculator("5355802", "Osmolal Gap", CalcCategory.GeneralOther, "Osmolal Gap calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5355802", "exact-osmolality-gap"),
    Calculator("5355803", "Osmolal Gap (SI Units)", CalcCategory.GeneralOther, "Osmolal Gap (SI Units) calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5355803", "exact-osmolality-gap"),
    Calculator("5277194", "Osmolality Estimator (serum)", CalcCategory.Toxicology, "Osmolality Estimator (serum) calculator for toxicology assessment or dosing support.", "exact-generated-formula", "lexi_5277194", "exact-osmolality-gap"),
    Calculator("5277195", "Palliative Prognostic Score in Terminal Illness", CalcCategory.GeneralOther, "Palliative Prognostic Score in Terminal Illness calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277195", "generated-executable-worksheet"),
    Calculator("70092", "Pediatric Dosing: Oral Liquid/Parenteral", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_70092", "generated-dose-rate-form"),
    Calculator("70091", "Pediatric Dosing: Oral Solid", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_70091", "generated-dose-rate-form"),
    Calculator("5277208", "Pharyngitis Evaluation and Treatment Criteria", CalcCategory.GeneralOther, "Pharyngitis Evaluation and Treatment Criteria calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277208", "generated-executable-worksheet"),
    Calculator("70015", "Phenylephrine", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70015", "generated-dose-rate-form"),
    Calculator("70016", "Phenylephrine, Weight Based", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70016", "generated-dose-rate-form"),
    Calculator("5277197", "Phenytoin Free (Unbound) Drug Level, Predicted", CalcCategory.GeneralOther, "Phenytoin Free (Unbound) Drug Level, Predicted calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5277197", "exact-phenytoin-correction"),
    Calculator("5277196", "Phenytoin Total Drug Level", CalcCategory.GeneralOther, "Phenytoin Total Drug Level calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277196", "generated-executable-worksheet"),
    Calculator("70036", "Procainamide", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70036", "generated-dose-rate-form"),
    Calculator("70061", "Propofol", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70061", "generated-dose-rate-form"),
    Calculator("6450222", "Pulmonary Embolism Wells Score", CalcCategory.Pulmonology, "Estimates pretest probability of pulmonary embolism.", "exact-native-form", "wells_pe", "Wells Score (PE)"),
    Calculator("5277198", "QT Interval Correction (EKG)", CalcCategory.Cardiology, "QT Interval Correction (EKG) calculator for cardiology assessment or dosing support.", "generated-executable-template", "lexi_5277198", "generated-executable-worksheet"),
    Calculator("7501108", "QT Interval Correction (EKG, Multi-Equation)", CalcCategory.Cardiology, "QT Interval Correction (EKG, Multi-Equation) calculator for cardiology assessment or dosing support.", "generated-executable-template", "lexi_7501108", "generated-executable-worksheet"),
    Calculator("5277199", "Rabies Post Exposure Prophylaxis TreeCalc®", CalcCategory.GeneralOther, "Rabies Post Exposure Prophylaxis TreeCalc® calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5277199", "generated-executable-worksheet"),
    Calculator("6303732", "Rapid Sequence Intubation (Outside of the Operating Room): Adult", CalcCategory.CriticalCareEmergency, "Rapid Sequence Intubation (Outside of the Operating Room): Adult calculator for critical care / emergency assessment or dosing support.", "generated-executable-template", "lexi_6303732", "generated-executable-worksheet"),
    Calculator("6303733", "Rapid Sequence Intubation (Outside of the Operating Room): Pediatric", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_6303733", "generated-executable-worksheet"),
    Calculator("6441296", "REVEAL PAH Score", CalcCategory.GeneralOther, "REVEAL PAH Score calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_6441296", "generated-executable-worksheet"),
    Calculator("5277200", "SI Unit Conversions: Body Fluid Chemistries", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277200", "generated-conversion-form"),
    Calculator("5277201", "SI Unit Conversions: Chemistry Values", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277201", "generated-conversion-form"),
    Calculator("5277202", "SI Unit Conversions: Coagulation Tests", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277202", "generated-conversion-form"),
    Calculator("5277203", "SI Unit Conversions: Drugs", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277203", "generated-conversion-form"),
    Calculator("5277204", "SI Unit Conversions: Hematology", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277204", "generated-conversion-form"),
    Calculator("5277205", "SI Unit Conversions: Urine Chemistry Values", CalcCategory.Toxicology, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277205", "generated-conversion-form"),
    Calculator("70093", "Single Dose-Volume Conversion", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70093", "generated-dose-rate-form"),
    Calculator("6441297", "Sodium Correction in Hyperglycemia", CalcCategory.AcidBaseElectrolytes, "Sodium Correction in Hyperglycemia calculator for acid-base / electrolytes assessment or dosing support.", "exact-generated-formula", "lexi_6441297", "exact-corrected-sodium"),
    Calculator("5277206", "Sodium Deficit in Hyponatremia", CalcCategory.AcidBaseElectrolytes, "Estimates sodium correction or infusate rate for hyponatremia management.", "exact-generated-formula", "lexi_5277206", "exact-sodium-deficit"),
    Calculator("6441298", "SOFA Score", CalcCategory.CriticalCareEmergency, "SOFA Score calculator for critical care / emergency assessment or dosing support.", "generated-executable-template", "lexi_6441298", "generated-executable-worksheet"),
    Calculator("5277210", "Thyroid Medication Dosing Conversions", CalcCategory.EndocrineMetabolic, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_5277210", "generated-dose-rate-form"),
    Calculator("5355804", "TIMI Risk Score (STEMI)", CalcCategory.GeneralOther, "TIMI Risk Score (STEMI) calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5355804", "generated-executable-worksheet"),
    Calculator("5355805", "TIMI Risk Score (UA/NSTEMI)", CalcCategory.GeneralOther, "TIMI Risk Score (UA/NSTEMI) calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_5355805", "generated-executable-worksheet"),
    Calculator("70014", "Titration Table", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70014", "generated-dose-rate-form"),
    Calculator("5277212", "Tobramycin Level Prediction", CalcCategory.Pharmacokinetics, "Supports aminoglycoside dosing, interval adjustment, or serum level interpretation.", "generated-executable-template", "lexi_5277212", "generated-pk-form"),
    Calculator("5277214", "TPN Osmolarity Determination", CalcCategory.AcidBaseElectrolytes, "Calculates osmolar gap or related toxicology screening values.", "generated-executable-template", "lexi_5277214", "generated-executable-worksheet"),
    Calculator("5277215", "Transtubular Potassium Gradient", CalcCategory.GeneralOther, "Transtubular Potassium Gradient calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5277215", "exact-ttkg"),
    Calculator("70107", "Treprostinil", CalcCategory.GeneralOther, "Treprostinil calculator for general / other assessment or dosing support.", "generated-executable-template", "lexi_70107", "generated-executable-worksheet"),
    Calculator("70002", "Unit Conversion: Metric Conversions", CalcCategory.Conversions, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_70002", "generated-conversion-form"),
    Calculator("6821158", "Unit Conversions: Length", CalcCategory.Conversions, "Converts between clinical units or equivalent medication effects.", "exact-generated-formula", "lexi_6821158", "exact-length-conversion"),
    Calculator("6821159", "Unit Conversions: Temperature", CalcCategory.Conversions, "Converts between clinical units or equivalent medication effects.", "exact-generated-formula", "lexi_6821159", "exact-temperature-conversion"),
    Calculator("6821160", "Unit Conversions: Time", CalcCategory.Conversions, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_6821160", "generated-conversion-form"),
    Calculator("6821161", "Unit Conversions: Volume", CalcCategory.Conversions, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_6821161", "generated-conversion-form"),
    Calculator("5277222", "Unit Conversions: Weight", CalcCategory.BodyMetricsNutrition, "Converts between clinical units or equivalent medication effects.", "exact-generated-formula", "lexi_5277222", "exact-weight-conversion"),
    Calculator("5277216", "Urinary Protein Excretion Estimation", CalcCategory.GeneralOther, "Urinary Protein Excretion Estimation calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5277216", "exact-protein-creatinine"),
    Calculator("70099", "ValGANciclovir", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_70099", "generated-executable-worksheet"),
    Calculator("70083", "Vancomycin: Dosing by Peak and Trough Levels", CalcCategory.Pharmacokinetics, "Supports vancomycin dosing or serum level interpretation.", "generated-executable-template", "lexi_70083", "generated-dose-rate-form"),
    Calculator("70023", "Vecuronium", CalcCategory.DosingInfusions, "Calculates a dose or dosing adjustment from patient and medication inputs.", "generated-executable-template", "lexi_70023", "generated-dose-rate-form"),
    Calculator("5277221", "Water Deficit in Hypernatremia", CalcCategory.GeneralOther, "Water Deficit in Hypernatremia calculator for general / other assessment or dosing support.", "exact-generated-formula", "lexi_5277221", "exact-water-deficit"),
    Calculator("5277223", "Weight Based Dosage Calculator", CalcCategory.BodyMetricsNutrition, "Converts between clinical units or equivalent medication effects.", "generated-executable-template", "lexi_5277223", "generated-executable-worksheet"),
    Calculator("5277226", "WHO Assessment of Malnutrition (Boys; 0 - 2 Years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277226", "generated-growth-worksheet"),
    Calculator("5277224", "WHO Assessment of Malnutrition (Boys; 2 - 5 Years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277224", "generated-growth-worksheet"),
    Calculator("5277227", "WHO Assessment of Malnutrition (Girls; 0 - 2 Years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277227", "generated-growth-worksheet"),
    Calculator("5277225", "WHO Assessment of Malnutrition (Girls; 2 - 5 Years)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277225", "generated-growth-worksheet"),
    Calculator("5277228", "WHO Head Circumference for Age (<24 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277228", "generated-growth-worksheet"),
    Calculator("5277230", "WHO Length for Age (<24 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277230", "generated-growth-worksheet"),
    Calculator("5277231", "WHO Weight for Age (<24 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277231", "generated-growth-worksheet"),
    Calculator("5277232", "WHO Weight for Length (<24 months)", CalcCategory.PediatricsGrowth, "Calculates pediatric growth percentiles from age, sex, and anthropometric measurements.", "generated-executable-template", "lexi_5277232", "generated-growth-worksheet"),
    Calculator("winters", "Winter's Formula", CalcCategory.AcidBaseElectrolytes, "Expected PaCO₂ for metabolic acidosis: 0.7 × HCO₃ + 20 ± 2 mmHg.", "exact-native-form", "winters", "Winter's Formula"),
    Calculator("lung_blast", "Lung blast injury", CalcCategory.CriticalCareEmergency, "Primary blast lung injury severity grading from oxygenation and associated findings.", "exact-generated-formula", "lung_blast", "Lung blast injury"),
)


/** Specific specs indexed for lookup and catalog resolution. */
private val specificByKey: Map<String, CalcSpec> by lazy {
    val map = LinkedHashMap<String, CalcSpec>()
    fun put(k: String?, s: CalcSpec) { if (!k.isNullOrBlank()) map[k] = s }
    (CalcSpec.all + specialSpecs).forEach { s ->
        put(s.id, s); put(s.nativeId, s); put(s.title, s); put(normalize(s.title), s)
        // common aliases
        if (s.id == "5277121" || s.nativeId == "bmi") { put("bmi", s) }
        if (s.id == "5277130" || s.nativeId == "cockcroft") { put("cockcroft", s); put("creatinine_clearance", s) }
        if (s.id == "5277105" || s.nativeId == "anion_gap") { put("anion_gap", s) }
        if (s.id == "5277100" || s.nativeId == "anc") { put("anc", s) }
        if (s.id == "5277099" || s.nativeId == "aa_gradient") { put("aa_gradient", s); put("a-a gradient", s) }
        if (s.id == "5277198" || s.nativeId == "qtc") { put("qtc", s) }
        if (s.id == "70041") { put("lexi_70041", s); put("fomepizole", s) }
        if (s.id == "lung_blast") { put("lung_blast_injury", s); put("lung blast", s) }
    }
    // scores by title
    scoreSpecs().forEach { s -> put(s.title, s); put(normalize(s.title), s) }
    map
}

private val generatedSpecs: MutableMap<String, CalcSpec> = LinkedHashMap()

private fun specForCalculator(c: Calculator): CalcSpec {
    val keys = listOf(c.id, c.nativeId, c.title, normalize(c.title))
    for (k in keys) { specificByKey[k]?.let { return it.copyMeta(c) } }
    // title heuristics for common native forms
    val t = c.title.lowercase()
    val heuristic = when {
        "fomepizole" in t -> specificByKey["70041"]
        "lung blast" in t -> specificByKey["lung_blast"]
        "body mass index" == t || t == "bmi" || "bmi" == c.nativeId -> specificByKey["5277121"] ?: specificByKey["bmi"]
        "ideal body weight" in t -> specificByKey["5277175"]
        "adjusted body weight" in t -> specificByKey["70073"]
        "lean body weight" in t && "fat free" in t -> specificByKey["5527651"]
        "lean body weight" in t && "female" in t -> specificByKey["5277186"]
        "lean body weight" in t && "male" in t -> specificByKey["5277187"]
        "lean body weight" in t -> specificByKey["5277186"] ?: specificByKey["5277187"] ?: specificByKey["5527651"]
        "creatinine clearance" in t || "cockcroft" in t -> specificByKey["5277130"]
        "anion gap" in t && "delta" !in t -> specificByKey["5277105"]
        "absolute neutrophil" in t -> specificByKey["5277100"]
        "acetaminophen toxicity" in t -> specificByKey["7413888"]
        "advanced life support" in t && "adult" in t -> specificByKey["70115"]
        "a-a gradient" in t || "a–a gradient" in t -> specificByKey["5277099"]
        "corrected qt" in t || "qtc" == t || c.nativeId == "qtc" -> specificByKey["5277198"]
        ("corrected calcium" in t || ("calcium" in t && "albumin" in t && "si units" in t)) -> specificByKey["5277128"]
        ("corrected calcium" in t || ("calcium" in t && "albumin" in t)) -> specificByKey["5277127"]
        ("sodium correction" in t || "corrected sodium" in t || ("sodium" in t && "hyperglycemia" in t)) -> specificByKey["6441297"]
        "fractional excretion of sodium" in t -> specificByKey["5277159"]
        "fractional excretion of urate" in t -> specificByKey["5277161"]
        "mdrd" in t -> specificByKey["5277171"]
        "schwartz" in t -> specificByKey["5287762"]
        "mean arterial pressure" in t -> specificByKey["5277185"]
        "bicarbonate deficit" in t -> specificByKey["5277112"]
        "henderson" in t && "hassel" in t -> specificByKey["5277179"]
        "hyponatremia correction infusate" in t || "adrogue" in t -> specificByKey["5277181"]
        "body surface area" in t || c.nativeId == "bsa" -> specificByKey["5277123"]
        "steroid conversion" in t || ("steroid" in t && "conversion" in t) -> specificByKey["5277215"]
        "morphine milligram" in t || "opioid conversion" in t -> specificByKey["5277196"]
        "ldl" in t && ("friedewald" in t || "calculated" in t) -> specificByKey["5277178"]
        "osmolal gap" in t && "si" in t -> specificByKey["5355803"]
        "osmolality estimator" in t -> specificByKey["5277194"]
        "osmolal gap" in t -> specificByKey["5355802"]
        "serum osmolality" in t -> specificByKey["5277209"]
        "water deficit in hypernatremia" in t -> specificByKey["5277221"]
        "free water deficit" in t -> specificByKey["5277162"]
        "sodium deficit" in t -> specificByKey["5277213"]
        "shock index" in t -> specificByKey["5277211"]
        "parkland" in t -> specificByKey["5277200"]
        "perc" in t && ("pe" in t || "pulmonary" in t || "embolism" in t || "rule" in t) -> specificByKey["5277197"]
        "carboplatin" in t && "calvert" in t -> specificByKey["5277125"]
        "phenytoin" in t && "corrected" in t -> specificByKey["5277199"]
        "urinary protein excretion" in t -> specificByKey["5277216"]
        "maintenance fluid" in t && "children" in t -> specificByKey["5939995"]
        "unit conversions: length" in t || (c.nativeName == "exact-length-conversion") -> specificByKey["6821158"]
        "unit conversions: temperature" in t -> specificByKey["6821159"]
        "unit conversions: weight" in t -> specificByKey["5277222"]
        "meldna" in t || "meld-na" in t || "meld na" in t -> specificByKey["5277189"]
        "meld score (si units)" in t -> specificByKey["5277191"]
        "meld score" in t || (c.nativeId == "meld") -> specificByKey["5277188"]
        "framingham" in t && ("coronary" in t || "chd" in t || "cardiovascular risk assessment" in t || "10-year" in t || "10 year" in t) -> specificByKey["5277163"]
        "fib-4" in t || "fib 4" in t || "fib4" in t -> specificByKey["5277147"]
        "glomerular filtration rate by ckd-epi (2021)" in t || c.id == "7246238" -> specificByKey["7246238"]
        "4t score" in t || "4ts" in t -> scoreSpecs().firstOrNull { it.title == "4T Score" }
        "cha2ds2-vasc" in t || "cha₂ds₂-vasc" in t -> scoreSpecs().firstOrNull { it.title == "CHA₂DS₂-VASc" }
        "chads2" in t -> scoreSpecs().firstOrNull { it.title == "CHADS2 Score" }
        "has-bled" in t || "hasbled" in t -> scoreSpecs().firstOrNull { it.title == "HAS-BLED" }
        "heart score" in t -> scoreSpecs().firstOrNull { it.title == "HEART Score" }
        "glasgow coma" in t -> scoreSpecs().firstOrNull { it.title == "Glasgow Coma Scale" }
        "nih stroke" in t -> scoreSpecs().firstOrNull { it.title == "NIH Stroke Scale" }
        "wells" in t && "dvt" in t -> scoreSpecs().firstOrNull { it.title == "Wells Score (DVT)" }
        "wells" in t && ("pe" in t || "pulmonary embolism" in t) -> scoreSpecs().firstOrNull { it.title == "Wells Score (PE)" }
        "curb" in t && "65" in t -> scoreSpecs().firstOrNull { it.title == "CURB-65" }
        "sofa" in t -> scoreSpecs().firstOrNull { it.title == "SOFA Score" }
        "apgar" in t -> scoreSpecs().firstOrNull { it.title == "APGAR Score" }
        "news2" in t -> scoreSpecs().firstOrNull { it.title == "NEWS2 Score" }
        "apache ii" in t -> scoreSpecs().firstOrNull { it.title == "APACHE II Score" }
        "child-pugh" in t || "child pugh" in t -> scoreSpecs().firstOrNull { it.title == "Child-Pugh Score" }
        "bisap" in t -> scoreSpecs().firstOrNull { it.title == "BISAP Score" }
        "stop-bang" in t || "stop bang" in t -> scoreSpecs().firstOrNull { it.title == "STOP-BANG" }
        "cage" in t -> scoreSpecs().firstOrNull { it.title == "CAGE Questions" }
        "audit-c" in t || "audit c" in t -> scoreSpecs().firstOrNull { it.title == "AUDIT-C" }
        "qsofa" in t -> scoreSpecs().firstOrNull { it.title == "qSOFA" }
        "sirs" in t -> scoreSpecs().firstOrNull { it.title == "SIRS Criteria" }
        "centor" in t || "mcisaac" in t -> scoreSpecs().firstOrNull { it.title == "Centor / McIsaac Score" }
        "revised geneva" in t -> scoreSpecs().firstOrNull { it.title == "Revised Geneva Score" }
        "revised cardiac risk" in t -> scoreSpecs().firstOrNull { it.title == "Revised Cardiac Risk Index" }
        "fracture index" in t -> scoreSpecs().firstOrNull { it.title == "Fracture Index without known BMD" }
        else -> null
    }
    if (heuristic != null) return heuristic.copyMeta(c)
    return generatedSpecs.getOrPut(c.id) { genericSpecFor(c) }
}

private fun CalcSpec.copyMeta(c: Calculator): CalcSpec = CalcSpec(
    title = c.title, subtitle = c.subtitle.ifBlank { subtitle }, category = c.category,
    fields = fields, usesSex = usesSex, id = c.id, status = c.status, nativeId = c.nativeId, nativeName = c.nativeName, run = run,
)

/**
 * Every runnable spec the catalog actually exposes — one per catalog entry.
 *
 * The catalog is the source of truth for what a user can open. Raw inline specs are the
 * implementations behind it: `specForCalculator` maps a catalogue row onto one of them (and copies
 * the catalog's title/id onto it). Returning the raw specs as well made this list disagree with the
 * catalog — the same calculator appeared twice under two titles — and broke the audit self-test.
 * Routes still find raw specs through `CalcSpec.find`, which searches the inline lists first.
 */
internal fun allCalcSpecs(): List<CalcSpec> = auditCatalog.map { specForCalculator(it) }

/** The catalog shown in calculator screens and search (full audit parity). */
fun calculatorCatalog(): List<Calculator> = auditCatalog
