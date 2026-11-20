package com.medos.mobile.data

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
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
 * [default] prefills only reference constants/standard assumptions (e.g. FiO₂ 21%, target Na 140)
 * — never a patient measurement. [optional] fields may be left blank and are treated as absent.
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

/** Milligrams of each systemic steroid equal to 5 mg prednisone. Shared by the two-way converter. */
private val steroidOptions = listOf(
    20.0 to "Hydrocortisone", 25.0 to "Cortisone",
    5.0 to "Prednisone / prednisolone", 4.0 to "Methylprednisolone / triamcinolone",
    0.75 to "Dexamethasone", 0.6 to "Betamethasone",
)

private fun steroidName(equivalent: Double): String =
    steroidOptions.firstOrNull { it.first == equivalent }?.second?.lowercase()
        ?: "target steroid"

/** Oral morphine-equivalent factor for each opioid; the same list drives both ends of the converter. */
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
 * A runnable formula calculator. `subtitle` and `category` are the display metadata
 * used by the catalog, so the list and the working calculator are the same object —
 * adding a spec here makes it appear in the UI automatically.
 *
 * These are the real formulas from the desktop calculator runtime, ported to share one
 * implementation across phone and desktop. No result is computed until the user enters values;
 * nothing is prefilled except standard reference constants.
 */
class CalcSpec(
    val title: String, val subtitle: String, val category: CalcCategory,
    val fields: List<CalcField>, val usesSex: Boolean = false,
    val run: (v: Map<String, Double>, female: Boolean) -> CalcOutput?,
) {
    companion object {
        val all = listOf(
            // ── Body metrics ──────────────────────────────────────────────────────────────────
            CalcSpec("BMI", "Body mass index: weight (kg) / height² (m²)", CalcCategory.BodyMetrics,
                listOf(num("weight", "Weight (kg)", "70"), num("height", "Height (cm)", "170"))) { v, _ ->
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
            CalcSpec("Ideal Body Weight", "Devine formula — ideal body weight for drug dosing", CalcCategory.BodyMetrics,
                listOf(num("height", "Height (cm)", "170"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"))) { v, _ ->
                val inches = v["height"]!! / 2.54
                val base = if (v["sex"] == 1.0) 50.0 else 45.5
                CalcOutput(maxOf(base + 2.3 * (inches - 60), base).fmt(1), "kg", "Devine formula")
            },
            CalcSpec("Body Surface Area", "Mosteller formula — BSA for paediatric and chemotherapy dosing", CalcCategory.BodyMetrics,
                listOf(num("weight", "Weight (kg)", "70"), num("height", "Height (cm)", "170"))) { v, _ ->
                CalcOutput(sqrt(v["weight"]!! * v["height"]!! / 3600).fmt(2), "m²", "Mosteller formula")
            },

            // ── Renal ─────────────────────────────────────────────────────────────────────────
            CalcSpec("Creatinine Clearance", "Cockcroft-Gault — creatinine clearance for drug dose adjustment", CalcCategory.Renal,
                listOf(num("creatinine", "Serum creatinine (mg/dL)", "0.9"), num("age", "Age (years)", "54"),
                    num("weight", "Weight (kg)", "70"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"))) { v, _ ->
                val c = v["creatinine"]!!
                if (c <= 0) null else {
                    val r = (140 - v["age"]!!) * v["weight"]!! / (72 * c) * (if (v["sex"] == 0.0) 0.85 else 1.0)
                    CalcOutput(r.fmt(0), "mL/min", "Cockcroft-Gault" + if (r < 50) " · adjust renally cleared drugs" else "")
                }
            },
            CalcSpec("Fractional Excretion of Sodium", "FENa from urine and plasma sodium and creatinine", CalcCategory.Renal,
                listOf(num("una", "Urine sodium (mEq/L)", "40"), num("pna", "Plasma sodium (mEq/L)", "140"),
                    num("ucr", "Urine creatinine (mg/dL)", "100"), num("pcr", "Plasma creatinine (mg/dL)", "1.0"))) { v, _ ->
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
                    sel("black", "Black race coefficient", 0.0 to "No", 1.0 to "Yes"))) { v, _ ->
                val cr = v["creatinine"]!!
                if (cr <= 0) null else {
                    val gfr = 175 * cr.pow(-1.154) * v["age"]!!.pow(-0.203) *
                        (if (v["sex"] == 0.0) 0.742 else 1.0) * (if (v["black"] == 1.0) 1.212 else 1.0)
                    CalcOutput(gfr.fmt(0), "mL/min/1.73m²", "IDMS-traceable MDRD equation")
                }
            },
            CalcSpec("Schwartz GFR", "Pediatric bedside Schwartz estimated GFR", CalcCategory.Renal,
                listOf(num("height", "Height (cm)", "120"), num("creatinine", "Serum creatinine (mg/dL)", "0.6"),
                    sel("k", "Schwartz constant", 0.413 to "0.413 — bedside Schwartz",
                        0.55 to "0.55 — child/adolescent female", 0.7 to "0.70 — adolescent male"))) { v, _ ->
                val cr = v["creatinine"]!!
                if (cr <= 0) null else CalcOutput((v["k"]!! * v["height"]!! / cr).fmt(0), "mL/min/1.73m²", "Bedside Schwartz equation")
            },

            // ── Acid-base ─────────────────────────────────────────────────────────────────────
            CalcSpec("Anion Gap", "Na⁺ − (Cl⁻ + HCO₃⁻), albumin-corrected", CalcCategory.AcidBase,
                listOf(num("na", "Sodium (mEq/L)", "140"), num("cl", "Chloride (mEq/L)", "104"),
                    num("hco3", "HCO₃ (mEq/L)", "24"),
                    // A patient's albumin is never prefilled; leaving it out gives the raw gap only.
                    num("albumin", "Albumin (g/dL)", "4.0", optional = true))) { v, _ ->
                val raw = v["na"]!! - (v["cl"]!! + v["hco3"]!!)
                val alb = v["albumin"]
                val corrected = if (alb != null) raw + 2.5 * (4.0 - alb) else raw
                val status = if (corrected >= 12) "elevated — consider unmeasured anions" else "normal"
                CalcOutput(corrected.fmt(1), "mEq/L",
                    if (alb != null) "Raw AG ${raw.fmt(1)} · albumin-corrected · $status"
                    else "Raw AG ${raw.fmt(1)} · enter albumin for a corrected gap · $status")
            },
            CalcSpec("Winter's Formula", "Expected PaCO₂ range in metabolic acidosis", CalcCategory.AcidBase,
                listOf(num("hco3", "Serum HCO₃ (mEq/L)", "12"))) { v, _ ->
                val b = v["hco3"]!!
                CalcOutput("${(1.5 * b + 6).fmt(0)}–${(1.5 * b + 10).fmt(0)}", "mmHg", "Expected respiratory compensation")
            },
            CalcSpec("A-a Gradient", "Alveolar–arterial oxygen gradient", CalcCategory.AcidBase,
                listOf(num("fio2", "FiO₂ (%)", "21", default = 21.0), num("paco2", "PaCO₂ (mmHg)", "40"),
                    num("pao2", "PaO₂ (mmHg)", "95"))) { v, _ ->
                val g = (v["fio2"]!! / 100) * (760 - 47) - (v["paco2"]!! / 0.8) - v["pao2"]!!
                CalcOutput(g.fmt(1), "mmHg",
                    if (g < 15) "Normal on room air" else "Elevated — consider V/Q mismatch, diffusion impairment or shunt")
            },
            CalcSpec("Bicarbonate Deficit", "Estimated bicarbonate replacement deficit", CalcCategory.AcidBase,
                listOf(num("weight", "Weight (kg)", "70"), num("current", "Current bicarbonate (mEq/L)", "18"),
                    num("target", "Target bicarbonate (mEq/L)", "24", default = 24.0, optional = true),
                    sel("volume", "Distribution volume", 0.5 to "0.5 × weight", 0.4 to "0.4 × weight", 0.6 to "0.6 × weight"))) { v, _ ->
                val deficit = maxOf(0.0, v["volume"]!! * v["weight"]!! * ((v["target"] ?: 24.0) - v["current"]!!))
                CalcOutput(deficit.fmt(0), "mEq", "Estimate only — reassess with serial blood gases / chemistry")
            },

            // ── Cardiac ────────────────────────────────────────────────────────────────────────
            CalcSpec("Corrected QT (QTc)", "QT interval corrected for heart rate", CalcCategory.Cardiac,
                listOf(sel("formula", "Formula", 0.0 to "Bazett", 1.0 to "Fridericia", 2.0 to "Framingham",
                    3.0 to "Hodges", 4.0 to "Rautaharju"),
                    num("hr", "Heart rate (bpm)", "72"), num("qt", "QT interval (ms)", "400"))) { v, _ ->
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
            CalcSpec("Framingham Risk Score", "10-year hard coronary heart disease risk", CalcCategory.Cardiac,
                listOf(num("age", "Age (years)", "55"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"),
                    num("tc", "Total cholesterol (mg/dL)", "200"), num("hdl", "HDL cholesterol (mg/dL)", "50"),
                    num("sbp", "Systolic BP (mmHg)", "120"), sel("smoker", "Current smoker", 0.0 to "No", 1.0 to "Yes"),
                    sel("tx_bp", "On BP treatment", 0.0 to "No", 1.0 to "Yes"))) { v, _ ->
                val age = v["age"]!!
                if (age < 30 || age > 79) CalcOutput("N/A", "", "Framingham hard CHD equation is for ages 30–79")
                else {
                    val tc = v["tc"]!!; val hdl = v["hdl"]!!; val sbp = v["sbp"]!!
                    val smoker = v["smoker"]!!; val tx = v["tx_bp"]!!; val male = v["sex"] == 1.0
                    val lnAge = ln(age); val lnTc = ln(tc); val lnHdl = ln(hdl); val lnSbp = ln(sbp)
                    val smokerAge = if (smoker != 0.0) ln(minOf(age, if (male) 70.0 else 78.0)) else 0.0
                    val sum = if (male)
                        52.00961 * lnAge + 20.014077 * lnTc - 0.905964 * lnHdl + 1.305784 * lnSbp +
                            0.241549 * tx + 12.096316 * smoker - 4.605038 * lnAge * lnTc -
                            2.84367 * smokerAge - 2.93323 * lnAge * lnAge - 172.300168
                    else
                        31.764001 * lnAge + 22.465206 * lnTc - 1.187731 * lnHdl + 2.552905 * lnSbp +
                            0.420251 * tx + 13.07543 * smoker - 5.060998 * lnAge * lnTc -
                            2.996945 * smokerAge - 146.5933061
                    val risk = (1 - (if (male) 0.9402 else 0.98767).pow(exp(sum))) * 100
                    CalcOutput(risk.fmt(1), "%", "10-year hard CHD risk · ${when {
                        risk < 10 -> "low"
                        risk < 20 -> "intermediate"
                        else -> "high"
                    }}")
                }
            },
            CalcSpec("Mean Arterial Pressure", "MAP from systolic and diastolic blood pressure", CalcCategory.Cardiac,
                listOf(num("sbp", "Systolic BP (mmHg)", "120"), num("dbp", "Diastolic BP (mmHg)", "80"))) { v, _ ->
                val map = (v["sbp"]!! + 2 * v["dbp"]!!) / 3
                CalcOutput(map.fmt(0), "mmHg", when {
                    map < 65 -> "<65 mmHg — low perfusion pressure"
                    map <= 105 -> "Typical target range"
                    else -> "Elevated MAP"
                })
            },

            // ── Hematology ─────────────────────────────────────────────────────────────────────
            CalcSpec("Absolute Neutrophil Count", "ANC from WBC and neutrophil percentages", CalcCategory.Hematology,
                listOf(num("wbc", "WBC count (10³/µL)", "7.5"), num("neutrophils", "Segmented neutrophils (%)", "60"),
                    num("bands", "Bands (%)", "0", default = 0.0, optional = true))) { v, _ ->
                val anc = v["wbc"]!! * 1000 * (((v["neutrophils"] ?: 0.0) + (v["bands"] ?: 0.0)) / 100)
                CalcOutput(anc.fmt(0), "cells/µL", when {
                    anc >= 1500 -> "Normal / not neutropenic"
                    anc >= 1000 -> "Mild neutropenia"
                    anc >= 500 -> "Moderate neutropenia"
                    else -> "Severe neutropenia"
                })
            },

            // ── Liver & GI ─────────────────────────────────────────────────────────────────────
            CalcSpec("Glasgow-Blatchford Score", "Upper GI bleed risk at presentation", CalcCategory.Hepatology,
                listOf(num("bun", "BUN (mg/dL)", "18"), sel("sex", "Sex", 0.0 to "Female", 1.0 to "Male"),
                    num("hgb", "Hemoglobin (g/dL)", "12"), num("sbp", "Initial systolic BP (mmHg)", "110"),
                    sel("pulse", "Heart rate ≥100", 0.0 to "No", 1.0 to "Yes"),
                    sel("melaena", "Melena present", 0.0 to "No", 1.0 to "Yes"),
                    sel("syncope", "Recent syncope", 0.0 to "No", 2.0 to "Yes"),
                    sel("liver", "Hepatic disease history", 0.0 to "No", 2.0 to "Yes"),
                    sel("chf", "Cardiac failure present", 0.0 to "No", 2.0 to "Yes"))) { v, _ ->
                val bun = v["bun"]!!
                val bunPts = when {
                    bun >= 70 -> 6; bun >= 28 -> 4; bun >= 22.4 -> 3; bun >= 18.2 -> 2; else -> 0
                }
                val hgb = v["hgb"]!!; val male = v["sex"] == 1.0
                val hgbPts = if (male) when {
                    hgb < 10 -> 6; hgb < 12 -> 3; hgb < 13 -> 1; else -> 0
                } else when {
                    hgb < 10 -> 6; hgb < 12 -> 1; else -> 0
                }
                val sbp = v["sbp"]!!
                val sbpPts = when {
                    sbp < 90 -> 3; sbp < 100 -> 2; sbp < 110 -> 1; else -> 0
                }
                val total = bunPts + hgbPts + sbpPts + v["pulse"]!!.toInt() + v["melaena"]!!.toInt() +
                    v["syncope"]!!.toInt() + v["liver"]!!.toInt() + v["chf"]!!.toInt()
                CalcOutput(total.toString(), "points",
                    "Hemoglobin contributes $hgbPts · ${when {
                        total < 2 -> "very low risk"
                        total < 6 -> "increased risk"
                        else -> "high risk — urgent endoscopy"
                    }}")
            },
            CalcSpec("MELD Score", "Model for End-Stage Liver Disease — 90-day mortality estimate", CalcCategory.Hepatology,
                listOf(num("creatinine", "Creatinine (mg/dL)", "1.0"), num("bilirubin", "Bilirubin (mg/dL)", "1.5"),
                    num("inr", "INR", "1.2"), sel("dialysis", "On dialysis", 0.0 to "No", 1.0 to "Yes"))) { v, _ ->
                val cr = if (v["dialysis"] == 1.0) 4.0 else maxOf(1.0, minOf(v["creatinine"]!!, 4.0))
                val bil = maxOf(1.0, v["bilirubin"]!!)
                val meld = 3.78 * ln(bil) + 11.2 * ln(maxOf(1.0, v["inr"]!!)) + 9.57 * ln(cr) + 6.43
                CalcOutput(meld.fmt(0), "points", when {
                    meld < 10 -> "<10 — low short-term mortality"
                    meld < 20 -> "10–19 — about 6% 90-day mortality"
                    meld < 30 -> "20–29 — about 20% 90-day mortality"
                    else -> "≥30 — high 90-day mortality risk"
                })
            },
            CalcSpec("MELD-Na Score", "MELD with serum sodium correction", CalcCategory.Hepatology,
                listOf(num("creatinine", "Creatinine (mg/dL)", "1.0"), num("bilirubin", "Bilirubin (mg/dL)", "1.5"),
                    num("inr", "INR", "1.2"), num("sodium", "Sodium (mEq/L)", "135"),
                    sel("dialysis", "On dialysis", 0.0 to "No", 1.0 to "Yes"))) { v, _ ->
                val cr = if (v["dialysis"] == 1.0) 4.0 else maxOf(1.0, minOf(v["creatinine"]!!, 4.0))
                val bil = maxOf(1.0, v["bilirubin"]!!)
                val meld = 3.78 * ln(bil) + 11.2 * ln(maxOf(1.0, v["inr"]!!)) + 9.57 * ln(cr) + 6.43
                val na = maxOf(125.0, minOf(140.0, v["sodium"]!!))
                val score = maxOf(6.0, minOf(40.0, meld - na - 0.025 * meld * (140 - na) + 140))
                CalcOutput(score.fmt(0), "points",
                    "MELD ${meld.fmt(0)} · Na capped to ${na.fmt(0)} mEq/L · ${when {
                        score < 10 -> "lower short-term mortality"
                        score < 20 -> "moderate risk"
                        score < 30 -> "high risk"
                        else -> "very high risk"
                    }}")
            },
            CalcSpec("FIB-4 Index", "Noninvasive liver fibrosis estimate from age, AST, ALT and platelets", CalcCategory.Hepatology,
                listOf(num("age", "Age (years)", "50"), num("ast", "AST (U/L)", "40"), num("alt", "ALT (U/L)", "35"),
                    num("platelets", "Platelets (10³/µL)", "200"))) { v, _ ->
                val age = v["age"]!!; val ast = v["ast"]!!; val alt = v["alt"]!!; val plt = v["platelets"]!!
                if (alt <= 0 || plt <= 0) null else {
                    val score = (age * ast) / (plt * sqrt(alt))
                    val interpretation = if (age <= 35) "Less reliable at age ≤35 — use alternative assessment"
                    else if (age < 65) when {
                        score < 1.3 -> "Advanced fibrosis excluded"
                        score <= 2.67 -> "Further investigation needed"
                        else -> "Advanced fibrosis likely"
                    } else when {
                        score < 2.0 -> "Advanced fibrosis excluded"
                        score <= 2.67 -> "Further investigation needed"
                        else -> "Advanced fibrosis likely"
                    }
                    CalcOutput(score.fmt(2), "points", interpretation)
                }
            },

            // ── Toxicology ─────────────────────────────────────────────────────────────────────
            CalcSpec("Acetaminophen Toxicity Assessment", "Timed acetaminophen level against treatment thresholds", CalcCategory.Toxicology,
                listOf(num("dose", "Estimated ingestion dose (mg/kg)", "150"), num("hours", "Hours since ingestion", "6"),
                    num("level", "Acetaminophen concentration (mcg/mL)", "100"))) { v, _ ->
                val hours = v["hours"]!!
                val threshold = if (hours >= 4) 150 * 0.5.pow((hours - 4) / 4) else 150.0
                val treat = (hours >= 4 && v["level"]!! >= threshold) || v["dose"]!! >= 150
                CalcOutput(if (treat) "Treat / toxic risk" else "Below treatment line", "",
                    "Nomogram threshold at ${hours.fmt(0)} h: ${threshold.fmt(0)} mcg/mL")
            },
            CalcSpec("Morphine Milligram Equivalents", "Convert between opioids by oral morphine equivalents", CalcCategory.Toxicology,
                listOf(
                    num("dailyDose", "Total daily dose (mg/day or mcg/hr patch)", "60"),
                    sel("from", "Convert from", *opioidOptions.toTypedArray()),
                    sel("to", "Convert to", *opioidOptions.toTypedArray()),
                )) { v, _ ->
                val from = v["from"]!!
                val to = v["to"]!!
                if (from <= 0 || to <= 0) null else {
                    val mme = v["dailyDose"]!! * from
                    val target = mme / to
                    CalcOutput(
                        target.fmt(1), "${opioidUnit(to)} ${opioidName(to)}",
                        "≈ ${mme.fmt(1)} MME/day · safety screen only — tables vary by opioid and route",
                    )
                }
            },

            // ── Fluids & electrolytes ──────────────────────────────────────────────────────────
            CalcSpec("Maintenance Fluids", "4-2-1 hourly maintenance fluid estimate", CalcCategory.Fluids,
                listOf(num("weight", "Weight (kg)", "20"))) { v, _ ->
                val w = v["weight"]!!
                val hourly = when {
                    w <= 10 -> 4 * w
                    w <= 20 -> 40 + 2 * (w - 10)
                    else -> 60 + (w - 20)
                }
                CalcOutput(hourly.fmt(0), "mL/hr", "${(hourly * 24).fmt(0)} mL/day by the 4-2-1 rule")
            },
            CalcSpec("Corrected Calcium", "Albumin-corrected serum calcium", CalcCategory.Fluids,
                listOf(num("calcium", "Measured calcium (mg/dL)", "9.0"), num("albumin", "Albumin (g/dL)", "4.0"))) { v, _ ->
                CalcOutput((v["calcium"]!! + 0.8 * (4 - v["albumin"]!!)).fmt(2), "mg/dL", "Albumin-corrected calcium")
            },
            CalcSpec("Corrected Sodium", "Sodium correction for hyperglycemia", CalcCategory.Fluids,
                listOf(num("sodium", "Measured sodium (mEq/L)", "135"), num("glucose", "Glucose (mg/dL)", "180"),
                    sel("factor", "Correction factor", 1.6 to "1.6 mEq/L", 2.4 to "2.4 mEq/L"))) { v, _ ->
                val corrected = v["sodium"]!! + v["factor"]!! * (maxOf(0.0, v["glucose"]!! - 100) / 100)
                CalcOutput(corrected.fmt(1), "mEq/L", "Glucose-corrected sodium")
            },
            CalcSpec("Serum Osmolality", "Calculated osmolality with optional osmolar gap", CalcCategory.Fluids,
                listOf(num("sodium", "Sodium (mEq/L)", "140"), num("glucose", "Glucose (mg/dL)", "90"),
                    num("bun", "BUN (mg/dL)", "15"), num("ethanol", "Ethanol (mg/dL)", "0", default = 0.0, optional = true),
                    num("measured", "Measured osmolality (mOsm/kg)", "0", default = 0.0, optional = true))) { v, _ ->
                val calculated = 2 * v["sodium"]!! + v["glucose"]!! / 18 + v["bun"]!! / 2.8 + (v["ethanol"] ?: 0.0) / 3.7
                val measured = v["measured"] ?: 0.0
                if (measured > 0)
                    CalcOutput((measured - calculated).fmt(1), "mOsm/kg gap", "Calculated osmolality ${calculated.fmt(1)} mOsm/kg")
                else
                    CalcOutput(calculated.fmt(1), "mOsm/kg", "Calculated osmolality")
            },
            CalcSpec("Free Water Deficit", "Estimated free water deficit in hypernatremia", CalcCategory.Fluids,
                listOf(num("weight", "Weight (kg)", "70"), num("sodium", "Current sodium (mEq/L)", "150"),
                    num("target", "Target sodium (mEq/L)", "140", default = 140.0, optional = true),
                    sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child",
                        0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female"))) { v, _ ->
                val target = v["target"] ?: 140.0
                if (target <= 0) null else {
                    val deficit = maxOf(0.0, v["tbw"]!! * v["weight"]!! * (v["sodium"]!! / target - 1))
                    CalcOutput(deficit.fmt(2), "L", "Estimated free water deficit")
                }
            },
            CalcSpec("Sodium Deficit", "Estimated sodium deficit in hyponatremia", CalcCategory.Fluids,
                listOf(num("weight", "Weight (kg)", "70"), num("current", "Current sodium (mEq/L)", "125"),
                    num("target", "Target sodium (mEq/L)", "135", default = 135.0, optional = true),
                    sel("tbw", "TBW fraction", 0.6 to "0.6 — adult male / child",
                        0.5 to "0.5 — adult female / older male", 0.45 to "0.45 — older female"))) { v, _ ->
                val deficit = maxOf(0.0, ((v["target"] ?: 135.0) - v["current"]!!) * v["weight"]!! * v["tbw"]!!)
                CalcOutput(deficit.fmt(0), "mEq Na", "Estimated sodium deficit")
            },

            // ── Critical care ──────────────────────────────────────────────────────────────────
            CalcSpec("Advanced Life Support: Adult", "Adult resuscitation medication support by scenario", CalcCategory.CriticalCare,
                listOf(num("weight", "Weight (kg)", "70"),
                    sel("scenario", "Scenario", 0.0 to "Cardiac arrest", 1.0 to "Bradycardia",
                        2.0 to "Narrow-complex tachycardia", 3.0 to "Anaphylaxis IM epinephrine"))) { v, _ ->
                val lines = listOf(
                    "Epinephrine 1 mg IV/IO every 3–5 min",
                    "Atropine 1 mg IV every 3–5 min, max 3 mg; consider pacing / pressor infusion",
                    "Adenosine 6 mg rapid IV, then 12 mg if needed",
                    "Epinephrine IM 0.3–0.5 mg adult dose; weight entered ${v["weight"]!!.fmt(0)} kg",
                )
                val i = v["scenario"]!!.toInt().coerceIn(0, 3)
                CalcOutput(lines[i], "", "Verify against local ACLS protocol and patient context.")
            },
            CalcSpec("Shock Index", "Heart rate divided by systolic blood pressure", CalcCategory.CriticalCare,
                listOf(num("hr", "Heart rate (bpm)", "100"), num("sbp", "Systolic BP (mmHg)", "120"))) { v, _ ->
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
            CalcSpec("Parkland Formula", "Initial burn resuscitation crystalloid estimate", CalcCategory.CriticalCare,
                listOf(num("weight", "Weight (kg)", "70"), num("tbsa", "Burn size (% TBSA)", "30"))) { v, _ ->
                val total = 4 * v["weight"]!! * v["tbsa"]!!
                val half = (total / 2).fmt(0)
                CalcOutput(total.fmt(0), "mL in first 24 h", "$half mL in first 8 h · $half mL in next 16 h")
            },
            CalcSpec("PERC Rule", "Pulmonary Embolism Rule-out Criteria for very low-risk patients", CalcCategory.CriticalCare,
                listOf(sel("age50", "Age ≥50", 0.0 to "No", 1.0 to "Yes"),
                    sel("hr100", "Heart rate ≥100", 0.0 to "No", 1.0 to "Yes"),
                    sel("spo2", "O₂ saturation <95%", 0.0 to "No", 1.0 to "Yes"),
                    sel("leg", "Unilateral leg swelling", 0.0 to "No", 1.0 to "Yes"),
                    sel("hemoptysis", "Hemoptysis", 0.0 to "No", 1.0 to "Yes"),
                    sel("surgery", "Recent surgery or trauma", 0.0 to "No", 1.0 to "Yes"),
                    sel("prior", "Prior PE or DVT", 0.0 to "No", 1.0 to "Yes"),
                    sel("hormone", "Hormone use", 0.0 to "No", 1.0 to "Yes"))) { v, _ ->
                val count = v.values.sumOf { it.toInt() }
                CalcOutput(if (count == 0) "PERC negative" else "PERC positive",
                    "", "$count criteria present · only apply to very low-risk patients")
            },

            // ── Oncology ───────────────────────────────────────────────────────────────────────
            CalcSpec("Carboplatin Dose (Calvert)", "Dose from target AUC and GFR/CrCl", CalcCategory.Oncology,
                listOf(num("auc", "Target AUC (mg/mL/min)", "5"), num("gfr", "GFR or CrCl (mL/min)", "80"))) { v, _ ->
                CalcOutput((v["auc"]!! * (v["gfr"]!! + 25)).fmt(0), "mg", "Dose = target AUC × (GFR + 25)")
            },

            // ── Lipids ─────────────────────────────────────────────────────────────────────────
            CalcSpec("LDL Calculated", "Friedewald estimated LDL cholesterol", CalcCategory.Lipids,
                listOf(num("tc", "Total cholesterol (mg/dL)", "200"), num("hdl", "HDL cholesterol (mg/dL)", "50"),
                    num("tg", "Triglycerides (mg/dL)", "120"))) { v, _ ->
                val tg = v["tg"]!!
                val ldl = v["tc"]!! - v["hdl"]!! - tg / 5
                CalcOutput(ldl.fmt(1), "mg/dL",
                    if (tg >= 400) "Friedewald unreliable when triglycerides ≥400 mg/dL" else "Friedewald equation")
            },

            // ── Pharmacology ───────────────────────────────────────────────────────────────────
            CalcSpec("Steroid Conversion", "Convert between systemic corticosteroids · prednisone-equivalent", CalcCategory.Pharmacology,
                listOf(
                    num("dose", "Dose to convert (mg)", "10"),
                    sel("from", "Convert from", *steroidOptions.toTypedArray()),
                    sel("to", "Convert to", 5.0 to "Prednisone / prednisolone", *steroidOptions.filter { it.first != 5.0 }.toTypedArray()),
                )) { v, _ ->
                val from = v["from"]!!
                val to = v["to"]!!
                if (from <= 0 || to <= 0) null else {
                    val dose = v["dose"]!!
                    // Each option is the mg equal to 5 mg prednisone, so the prednisone-equivalent
                    // is dose × 5 / from, and the target dose multiplies that by to / 5.
                    val target = dose * to / from
                    val prednisone = dose * 5 / from
                    CalcOutput(target.fmt(2), "mg ${steroidName(to)}",
                        "≈ ${prednisone.fmt(2)} mg prednisone equivalent")
                }
            },
        )
        fun find(title: String) = (all + scoreSpecs()).firstOrNull { it.title == title }
    }
}

/** Every runnable spec, both the formula calculators and the point-based clinical scores. */
internal fun allCalcSpecs(): List<CalcSpec> = CalcSpec.all + scoreSpecs()

/**
 * The catalog shown in the calculators screens. Every entry except eGFR maps directly
 * to a runnable CalcSpec. eGFR keeps its own screen (it also records history), so it is
 * listed here explicitly as a real, implemented calculator.
 */
fun calculatorCatalog(): List<Calculator> =
    listOf(Calculator("eGFR (CKD-EPI)", "CKD-EPI equations using creatinine or cystatin C", CalcCategory.Renal)) +
        allCalcSpecs().map { Calculator(it.title, it.subtitle, it.category) }
