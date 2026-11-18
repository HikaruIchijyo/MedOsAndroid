package com.medos.mobile.data

import kotlin.math.pow
import kotlin.math.sqrt

data class CalcField(val key: String, val label: String, val default: String)
data class CalcOutput(val value: String, val unit: String, val label: String)

/**
 * A runnable formula calculator. `subtitle` and `category` are the display metadata
 * used by the catalog, so the list and the working calculator are the same object —
 * adding a spec here makes it appear in the UI automatically.
 */
class CalcSpec(
    val title: String, val subtitle: String, val category: CalcCategory,
    val fields: List<CalcField>, val usesSex: Boolean = false,
    val run: (v: Map<String, Double>, female: Boolean) -> CalcOutput?,
) {
    companion object {
        val all = listOf(
            CalcSpec("BMI", "Body mass index: weight (kg) / height² (m²)", CalcCategory.BodyMetrics,
                listOf(CalcField("w", "Weight (kg)", "70"), CalcField("h", "Height (cm)", "170"))) { v, _ ->
                val h = v["h"]!! / 100; if (h <= 0) null else {
                    val b = v["w"]!! / (h * h)
                    CalcOutput(b.fmt(1), "kg/m²", when { b < 18.5 -> "Underweight"; b < 25 -> "Normal"; b < 30 -> "Overweight"; else -> "Obesity" })
                }
            },
            CalcSpec("Ideal Body Weight", "Devine formula for adult drug dosing", CalcCategory.BodyMetrics,
                listOf(CalcField("h", "Height (cm)", "170")), usesSex = true) { v, f ->
                val over = v["h"]!! / 2.54 - 60
                CalcOutput(((if (f) 45.5 else 50.0) + 2.3 * over).fmt(1), "kg", "Devine formula")
            },
            CalcSpec("Body Surface Area", "Mosteller formula for paediatric and chemotherapy dosing", CalcCategory.BodyMetrics,
                listOf(CalcField("w", "Weight (kg)", "70"), CalcField("h", "Height (cm)", "170"))) { v, _ ->
                CalcOutput(sqrt(v["w"]!! * v["h"]!! / 3600).fmt(2), "m²", "Mosteller formula")
            },
            CalcSpec("Creatinine Clearance", "Cockcroft-Gault for drug dose adjustment", CalcCategory.Renal,
                listOf(CalcField("a", "Age (years)", "54"), CalcField("w", "Weight (kg)", "70"), CalcField("c", "Creatinine (mg/dL)", "0.9")), usesSex = true) { v, f ->
                if (v["c"]!! <= 0) null else {
                    val r = (140 - v["a"]!!) * v["w"]!! / (72 * v["c"]!!) * (if (f) 0.85 else 1.0)
                    CalcOutput(r.fmt(0), "mL/min", "Cockcroft-Gault" + if (r < 50) " · adjust renally cleared drugs" else "")
                }
            },
            CalcSpec("Anion Gap", "Na⁺ − (Cl⁻ + HCO₃⁻) with albumin correction", CalcCategory.AcidBase,
                listOf(CalcField("na", "Sodium (mmol/L)", "140"), CalcField("cl", "Chloride (mmol/L)", "104"), CalcField("hco3", "Bicarbonate (mmol/L)", "24"), CalcField("alb", "Albumin (g/dL)", "4.0"))) { v, _ ->
                val ag = v["na"]!! - v["cl"]!! - v["hco3"]!!
                val corrected = ag + 2.5 * (4.0 - v["alb"]!!)
                CalcOutput(corrected.fmt(1), "mmol/L", "Albumin corrected · ${if (corrected > 12) "raised" else "normal"} (8-12)")
            },
        )
        fun find(title: String) = all.firstOrNull { it.title == title }
    }
}

/**
 * The catalog shown in the calculators screens. Every entry except eGFR maps directly
 * to a runnable CalcSpec. eGFR keeps its own screen (it also records history), so it is
 * listed here explicitly as a real, implemented calculator.
 */
fun calculatorCatalog(): List<Calculator> =
    listOf(Calculator("eGFR (CKD-EPI)", "CKD-EPI equations using creatinine or cystatin C", CalcCategory.Renal)) +
        CalcSpec.all.map { Calculator(it.title, it.subtitle, it.category) }
