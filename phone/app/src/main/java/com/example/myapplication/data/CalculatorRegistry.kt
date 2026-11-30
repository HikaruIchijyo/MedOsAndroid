package com.example.myapplication.data
import kotlin.math.*

data class CalcOption(val value: Double, val label: String)

data class CalcField(    val id: String,    val label: String,    val type: String,    val unit: String? = null,    val min: Double? = null,    val max: Double? = null,    val step: Double? = null,    val default: Double? = null,    val options: List<CalcOption>? = null,    val required: Boolean = true,    val helpText: String? = null)

data class CalcBand(    val min: Double? = null,    val max: Double? = null,    val label: String,    val color: String)

data class CalcResult(    val value: String,    val unit: String,    val label: String? = null)

interface Calculator {
    val id: String
    val name: String
    val category: String
    val description: String
    val explanation: String? get() = null
    val references: List<String> get() = emptyList()
    val fields: List<CalcField>
    val bands: List<CalcBand>
    fun compute(inputs: Map<String, Double>): CalcResult
}

object CalculatorRegistry {    val allCalculators: List<Calculator> = listOf(
        object : Calculator {
            override val id = "bmi"
            override val name = "BMI"
            override val category = "Body Metrics"
            override val description = "Body Mass Index — weight (kg) / height² (m²)"
            override val explanation = "BMI is a simple index of weight-for-height that is commonly used to classify underweight, overweight and obesity in adults. It is defined as the weight in kilograms divided by the square of the height in metres (kg/m²)."
            override val references = listOf(
                "WHO: Body mass index - BMI",
                "Quetelet LAJ. Physique sociale; ou, Essai sur le développement des facultés de l'homme. Brussels: C. Muquardt; 1869."
            )
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 500.0, 0.1, null, null, helpText = "Enter measured weight in kilograms."),
                    CalcField("height", "Height", "number", "cm", 50.0, 250.0, 0.1, null, null, helpText = "Enter measured height in centimeters.")
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val height = inputs["height"] ?: 0.0
        if (height <= 0.0) return CalcResult("N/A", "kg/m²", "Invalid height")
        val bmiVal = weight / (height / 100.0).pow(2)
        return CalcResult(String.format("%.1f", bmiVal), "kg/m²")
            }
        },
        object : Calculator {
            override val id = "ibw"
            override val name = "Ideal Body Weight"
            override val category = "Body Metrics"
            override val description = "Devine formula for adult drug dosing"
            override val fields = listOf(
                    CalcField("height", "Height", "number", "cm", 100.0, 250.0, null, null, null),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val height = inputs["height"] ?: 0.0
        val sex = inputs["sex"] ?: 0.0
        val in_ = height / 2.54
        val base = if (sex == 1.0) 50.0 else 45.5
        val ibwVal = maxOf(base + 2.3 * (in_ - 60.0), base)
        return CalcResult(String.format("%.1f", ibwVal), "kg")
            }
        },
        object : Calculator {
            override val id = "bsa"
            override val name = "Body Surface Area"
            override val category = "Body Metrics"
            override val description = "Mosteller formula — chemotherapy / paediatric dosing"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 500.0, 0.1, null, null),
                    CalcField("height", "Height", "number", "cm", 50.0, 250.0, 0.1, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val height = inputs["height"] ?: 0.0
        val bsaVal = sqrt((height * weight) / 3600.0)
        return CalcResult(String.format("%.2f", bsaVal), "m²")
            }
        },
        object : Calculator {
            override val id = "egfr"
            override val name = "eGFR (CKD-EPI)"
            override val category = "Renal"
            override val description = "CKD-EPI equations for GFR using creatinine, cystatin C, or both"
            override val explanation = "The CKD-EPI (Chronic Kidney Disease Epidemiology Collaboration) equations are preferred for estimating GFR. The 2021 equations were developed to provide an accurate estimate of GFR without the use of a race coefficient, improving equity in kidney disease evaluation."
            override val references = listOf(
                "Inker LA, et al. New Creatinine- and Cystatin C-Based Equations to Estimate GFR without Race. N Engl J Med. 2021;385(19):1737-1749.",
                "Levey AS, et al. A new equation to estimate glomerular filtration rate. Ann Intern Med. 2009;150(9):604-612."
            )
            override val fields = listOf(
                    CalcField("calc", "Equation", "select", null, null, null, null, null, listOf(CalcOption(3.0, "2021 CKD-EPI Creatinine"), CalcOption(4.0, "2021 CKD-EPI Creatinine-Cystatin C"), CalcOption(0.0, "2009 CKD-EPI Creatinine"), CalcOption(1.0, "2012 CKD-EPI Cystatin C"), CalcOption(2.0, "2012 CKD-EPI Creatinine-Cystatin C"))),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male"))),
                    CalcField("age", "Age", "number", "years", 18.0, 120.0, null, null, null),
                    CalcField("creatinine", "Serum creatinine", "number", "mg/dL", 0.1, 30.0, 0.01, null, null),
                    CalcField("cystatin", "Serum cystatin C", "number", "mg/L", 0.1, 20.0, 0.01, null, null),
                    CalcField("race", "Race for older equations", "select", null, null, null, null, null, listOf(CalcOption(2.0, "Non-black / not used"), CalcOption(1.0, "Black")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val calc = inputs["calc"] ?: 3.0
        val cr = inputs["creatinine"] ?: 0.0
        val cystatin = inputs["cystatin"] ?: 0.0
        val age = inputs["age"] ?: 0.0
        val sex = inputs["sex"] ?: 0.0
        val race = inputs["race"] ?: 2.0
        val needsCr = calc == 0.0 || calc == 2.0 || calc == 3.0 || calc == 4.0
        val needsCys = calc == 1.0 || calc == 2.0 || calc == 4.0
        if ((needsCr && cr <= 0.0) || (needsCys && cystatin <= 0.0)) {
            val lbl = if (needsCr && needsCys) "This equation requires creatinine and cystatin C."
                      else if (needsCr) "This equation requires creatinine."
                      else "This equation requires cystatin C."
            return CalcResult("N/A", "", lbl)
        }
        val black = race == 1.0
        val k = if (sex == 1.0) 0.9 else 0.7
        var egfr = 0.0
        var label = "2021 CKD-EPI Creatinine"
        if (calc == 3.0) {
            val a = if (sex == 1.0) -0.302 else -0.241
            val x = cr / k
            egfr = 142.0 * minOf(x, 1.0).pow(a) * maxOf(x, 1.0).pow(-1.2) * 0.9938.pow(age) * (if (sex == 0.0) 1.012 else 1.0)
        } else if (calc == 4.0) {
            val scrA = if (sex == 1.0) (if (cr <= 0.9) -0.144 else -0.544) else (if (cr <= 0.7) -0.219 else -0.544)
            val scysA = if (cystatin <= 0.8) -0.323 else -0.778
            egfr = 135.0 * (cr / k).pow(scrA) * (cystatin / 0.8).pow(scysA) * 0.9961.pow(age) * (if (sex == 0.0) 0.963 else 1.0)
            label = "2021 CKD-EPI Creatinine-Cystatin C"
        } else if (calc == 0.0) {
            val a = if (sex == 1.0) (if (cr <= 0.9) -0.411 else -1.209) else (if (cr <= 0.7) -0.329 else -1.209)
            egfr = (if (sex == 1.0) 141.0 else 144.0) * (cr / k).pow(a) * 0.993.pow(age) * (if (black) 1.159 else 1.0)
            label = "2009 CKD-EPI Creatinine"
        } else if (calc == 1.0) {
            egfr = 133.0 * (cystatin / 0.8).pow(if (cystatin <= 0.8) -0.499 else -1.328) * 0.996.pow(age) * (if (sex == 0.0) 0.932 else 1.0)
            label = "2012 CKD-EPI Cystatin C"
        } else {
            val scrA = if (sex == 1.0) (if (cr <= 0.9) -0.207 else -0.601) else (if (cr <= 0.7) -0.248 else -0.601)
            val scysA = if (cystatin <= 0.8) -0.375 else -0.711
            egfr = (if (sex == 1.0) 135.0 else 130.0) * (cr / k).pow(scrA) * (cystatin / 0.8).pow(scysA) * 0.995.pow(age) * (if (black) 1.08 else 1.0)
            label = "2012 CKD-EPI Creatinine-Cystatin C"
        }
        return CalcResult(String.format("%.0f", egfr), "mL/min/1.73m²", label)
            }
        },
        object : Calculator {
            override val id = "cockcroft"
            override val name = "Creatinine Clearance"
            override val category = "Renal"
            override val description = "Cockcroft-Gault — for drug dosing adjustments"
            override val fields = listOf(
                    CalcField("creatinine", "Serum Creatinine", "number", "mg/dL", 0.1, 30.0, 0.01, null, null),
                    CalcField("age", "Age", "number", "years", 18.0, 120.0, null, null, null),
                    CalcField("weight", "Weight", "number", "kg", 1.0, 500.0, 0.1, null, null),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val creatinine = inputs["creatinine"] ?: 0.0
        val age = inputs["age"] ?: 0.0
        val weight = inputs["weight"] ?: 0.0
        val sex = inputs["sex"] ?: 0.0
        if (creatinine <= 0.0) return CalcResult("N/A", "mL/min", "Invalid creatinine")
        var cl = ((140.0 - age) * weight) / (72.0 * creatinine)
        if (sex == 0.0) cl *= 0.85
        return CalcResult(String.format("%.0f", cl), "mL/min")
            }
        },
        object : Calculator {
            override val id = "anion_gap"
            override val name = "Anion Gap"
            override val category = "Acid-Base"
            override val description = "Na⁺ − (Cl⁻ + HCO₃⁻) with albumin correction"
            override val fields = listOf(
                    CalcField("na", "Sodium (Na⁺)", "number", "mEq/L", 100.0, 180.0, null, null, null),
                    CalcField("cl", "Chloride (Cl⁻)", "number", "mEq/L", 50.0, 150.0, null, null, null),
                    CalcField("bicarb", "HCO₃⁻", "number", "mEq/L", 1.0, 60.0, null, null, null),
                    CalcField("albumin", "Albumin (optional)", "number", "g/dL", 0.0, 6.0, 0.1, 4.0, null, required = false)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val na = inputs["na"] ?: 0.0
        val cl = inputs["cl"] ?: 0.0
        val bicarb = inputs["bicarb"] ?: 0.0
        val albumin = inputs["albumin"] ?: 4.0
        val ag = na - (cl + bicarb)
        val corr = ag + 2.5 * (4.0 - albumin)
        return CalcResult(String.format("%.1f", corr), "mEq/L", "Raw AG = ${String.format("%.1f", ag)}, Corrected = ${String.format("%.1f", corr)}")
            }
        },
        object : Calculator {
            override val id = "anc"
            override val name = "Absolute Neutrophil Count"
            override val category = "Hematology / Coagulation"
            override val description = "Calculates ANC from WBC count and neutrophil percentages"
            override val explanation = "ANC estimates circulating neutrophils from the total white blood cell count and the differential: WBC × 1,000 × (segmented neutrophils % + bands %) / 100. Severity and duration both affect infection risk."
            override val references = listOf(
                "Fioredda F, et al. European guidelines on diagnosis and management of neutropenia in adults and children. HemaSphere. 2023;7(4):e872.",
            )
            override val fields = listOf(
                    CalcField("wbc", "WBC count", "number", "10^3/uL", 0.0, 500.0, 0.1, null, null),
                    CalcField("neutrophils", "Segmented neutrophils", "number", "%", 0.0, 100.0, 1.0, null, null),
                    CalcField("bands", "Bands", "number", "%", 0.0, 100.0, 1.0, 0.0, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val wbc = inputs["wbc"] ?: 0.0
        val neutrophils = inputs["neutrophils"] ?: 0.0
        val bands = inputs["bands"] ?: 0.0
        val ancVal = (wbc * 1000.0 * ((neutrophils + bands) / 100.0)).roundToLong()
        return CalcResult(ancVal.toString(), "cells/uL")
            }
        },
        object : Calculator {
            override val id = "four_t"
            override val name = "4T Score"
            override val category = "Hematology / Coagulation"
            override val description = "Pretest probability score for heparin-induced thrombocytopenia"
            override val fields = listOf(
                    CalcField("thrombocytopenia", "Thrombocytopenia", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Platelet fall <30% or nadir <10"), CalcOption(1.0, "1 — Fall 30-50% or nadir 10-19"), CalcOption(2.0, "2 — Fall >50% and nadir >=20"))),
                    CalcField("timing", "Timing of platelet fall", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — <4 days without recent heparin"), CalcOption(1.0, "1 — Unclear or >10 days"), CalcOption(2.0, "2 — Days 5-10 or <=1 day with recent exposure"))),
                    CalcField("thrombosis", "Thrombosis or sequelae", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — None"), CalcOption(1.0, "1 — Progressive/recurrent thrombosis or skin lesions"), CalcOption(2.0, "2 — New thrombosis, skin necrosis, or acute systemic reaction"))),
                    CalcField("other", "Other causes of thrombocytopenia", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Definite other cause"), CalcOption(1.0, "1 — Possible other cause"), CalcOption(2.0, "2 — No apparent other cause")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "winters"
            override val name = "Winter"
            override val category = "Acid-Base"
            override val description = "Expected pCO₂ for metabolic acidosis"
            override val fields = listOf(
                    CalcField("bicarb", "Serum HCO₃⁻", "number", "mEq/L", 1.0, 40.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val bicarb = inputs["bicarb"] ?: 0.0
        val low = (1.5 * bicarb + 6.0).roundToInt()
        val high = (1.5 * bicarb + 10.0).roundToInt()
        return CalcResult("$low–$high", "mmHg (expected pCO₂)")
            }
        },
        object : Calculator {
            override val id = "aa_gradient"
            override val name = "A-a Gradient"
            override val category = "Acid-Base"
            override val description = "Alveolar-arterial O₂ gradient — detects lung pathology"
            override val fields = listOf(
                    CalcField("fio2", "FiO₂", "number", "%", 21.0, 100.0, null, 21.0, null),
                    CalcField("paco2", "PaCO₂", "number", "mmHg", 10.0, 100.0, null, null, null),
                    CalcField("pao2", "PaO₂", "number", "mmHg", 10.0, 700.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val fio2 = inputs["fio2"] ?: 0.0
        val paco2 = inputs["paco2"] ?: 0.0
        val pao2 = inputs["pao2"] ?: 0.0
        val pao2_alv = ((fio2 / 100.0) * (760.0 - 47.0)) - (paco2 / 0.8)
        val grad = pao2_alv - pao2
        return CalcResult(String.format("%.1f", grad), "mmHg")
            }
        },
        object : Calculator {
            override val id = "cha2ds2vasc"
            override val name = "CHA₂DS₂-VASc"
            override val category = "Cardiology"
            override val description = "Stroke risk in non-valvular atrial fibrillation"
            override val fields = listOf(
                    CalcField("chf", "CHF / LV dysfunction", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("htn", "Hypertension", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age", "Age", "number", "years", 18.0, 130.0, null, null, null),
                    CalcField("dm", "Diabetes mellitus", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("stroke", "Prior stroke / TIA / TE", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("vasc", "Vascular disease", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("female", "Female sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val age = inputs["age"] ?: 0.0
        val agePoints = if (age >= 75.0) 2.0 else if (age >= 65.0) 1.0 else 0.0
        val sum = inputs.filterKeys { it != "age" }.values.sum() + agePoints
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "qtc"
            override val name = "Corrected QT (QTc)"
            override val category = "Cardiology"
            override val description = "QT interval corrected for heart rate using multiple formulas"
            override val fields = listOf(
                    CalcField("formula", "Formula", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Bazett"), CalcOption(1.0, "Fridericia"), CalcOption(2.0, "Framingham"), CalcOption(3.0, "Hodges"), CalcOption(4.0, "Rautaharju"))),
                    CalcField("heart_rate", "Heart rate / pulse", "number", "bpm", 20.0, 300.0, null, null, null),
                    CalcField("qt", "QT interval", "number", "ms", 100.0, 800.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val formula = inputs["formula"] ?: 0.0
        val hr = inputs["heart_rate"] ?: 0.0
        val qt = inputs["qt"] ?: 0.0
        if (hr <= 0.0) return CalcResult("N/A", "ms", "Invalid heart rate")
        val rr = 60.0 / hr
        val results = listOf(
            qt / sqrt(rr),
            qt / rr.pow(1.0 / 3.0),
            qt + 154.0 * (1.0 - rr),
            qt + 1.75 * (hr - 60.0),
            qt * (120.0 + hr) / 180.0
        )
        val names = listOf("Bazett", "Fridericia", "Framingham", "Hodges", "Rautaharju")
        val idx = formula.toInt().coerceIn(0, 4)
        return CalcResult(String.format("%.0f", results[idx]), "ms", "${names[idx]} formula")
            }
        },
        object : Calculator {
            override val id = "timi_stemi"
            override val name = "TIMI Score (STEMI)"
            override val category = "Cardiology"
            override val description = "30-day mortality in ST-elevation MI"
            override val fields = listOf(
                    CalcField("age", "Age", "number", "years", 18.0, 130.0, null, null, null),
                    CalcField("htn_dm", "HTN, DM, or angina", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("sbp", "SBP < 100 mmHg", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(3.0, "Yes"))),
                    CalcField("hr100", "HR > 100 bpm", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("killip", "Killip class II–IV", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("weight", "Weight < 67 kg", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("anterior", "Anterior STE or LBBB", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("time", "Time to treatment > 4 h", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val age = inputs["age"] ?: 0.0
        val agePoints = if (age >= 75.0) 3.0 else if (age >= 65.0) 2.0 else 0.0
        val sum = inputs.filterKeys { it != "age" }.values.sum() + agePoints
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "gcs"
            override val name = "Glasgow Coma Scale"
            override val category = "Neurology"
            override val description = "Consciousness assessment — Eye + Verbal + Motor"
            override val fields = listOf(
                    CalcField("eye", "Eye Opening", "select", null, null, null, null, null, listOf(CalcOption(4.0, "4 — Spontaneous"), CalcOption(3.0, "3 — To voice"), CalcOption(2.0, "2 — To pain"), CalcOption(1.0, "1 — None"))),
                    CalcField("verbal", "Verbal Response", "select", null, null, null, null, null, listOf(CalcOption(5.0, "5 — Oriented"), CalcOption(4.0, "4 — Confused"), CalcOption(3.0, "3 — Inappropriate words"), CalcOption(2.0, "2 — Sounds"), CalcOption(1.0, "1 — None"))),
                    CalcField("motor", "Motor Response", "select", null, null, null, null, null, listOf(CalcOption(6.0, "6 — Obeys commands"), CalcOption(5.0, "5 — Localises pain"), CalcOption(4.0, "4 — Withdraws"), CalcOption(3.0, "3 — Abnormal flexion"), CalcOption(2.0, "2 — Extension"), CalcOption(1.0, "1 — None")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val eye = inputs["eye"] ?: 0.0
        val verbal = inputs["verbal"] ?: 0.0
        val motor = inputs["motor"] ?: 0.0
        val sum = (eye + verbal + motor).toInt()
        return CalcResult(sum.toString(), "/ 15")
            }
        },
        object : Calculator {
            override val id = "nihss"
            override val name = "NIH Stroke Scale"
            override val category = "Neurology"
            override val description = "NIHSS neurologic deficit score for acute stroke severity"
            override val fields = listOf(
                    CalcField("loc", "1a. Level of consciousness", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Alert"), CalcOption(1.0, "1 — Not alert, arousable"), CalcOption(2.0, "2 — Requires repeated stimulation"), CalcOption(3.0, "3 — Coma / unresponsive"))),
                    CalcField("loc_questions", "1b. LOC questions", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Both correct"), CalcOption(1.0, "1 — One correct"), CalcOption(2.0, "2 — Neither correct"))),
                    CalcField("loc_commands", "1c. LOC commands", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Both correct"), CalcOption(1.0, "1 — One correct"), CalcOption(2.0, "2 — Neither correct"))),
                    CalcField("gaze", "2. Best gaze", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Normal"), CalcOption(1.0, "1 — Partial gaze palsy"), CalcOption(2.0, "2 — Forced deviation"))),
                    CalcField("visual", "3. Visual fields", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No visual loss"), CalcOption(1.0, "1 — Partial hemianopia"), CalcOption(2.0, "2 — Complete hemianopia"), CalcOption(3.0, "3 — Bilateral hemianopia / blindness"))),
                    CalcField("facial", "4. Facial palsy", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Normal"), CalcOption(1.0, "1 — Minor"), CalcOption(2.0, "2 — Partial"), CalcOption(3.0, "3 — Complete"))),
                    CalcField("arm_left", "5a. Motor arm — left", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No drift"), CalcOption(1.0, "1 — Drift"), CalcOption(2.0, "2 — Some effort against gravity"), CalcOption(3.0, "3 — No effort against gravity"), CalcOption(4.0, "4 — No movement"))),
                    CalcField("arm_right", "5b. Motor arm — right", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No drift"), CalcOption(1.0, "1 — Drift"), CalcOption(2.0, "2 — Some effort against gravity"), CalcOption(3.0, "3 — No effort against gravity"), CalcOption(4.0, "4 — No movement"))),
                    CalcField("leg_left", "6a. Motor leg — left", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No drift"), CalcOption(1.0, "1 — Drift"), CalcOption(2.0, "2 — Some effort against gravity"), CalcOption(3.0, "3 — No effort against gravity"), CalcOption(4.0, "4 — No movement"))),
                    CalcField("leg_right", "6b. Motor leg — right", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No drift"), CalcOption(1.0, "1 — Drift"), CalcOption(2.0, "2 — Some effort against gravity"), CalcOption(3.0, "3 — No effort against gravity"), CalcOption(4.0, "4 — No movement"))),
                    CalcField("ataxia", "7. Limb ataxia", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Absent"), CalcOption(1.0, "1 — Present in one limb"), CalcOption(2.0, "2 — Present in two limbs"))),
                    CalcField("sensory", "8. Sensory", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Normal"), CalcOption(1.0, "1 — Mild-to-moderate loss"), CalcOption(2.0, "2 — Severe-to-total loss"))),
                    CalcField("language", "9. Best language", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — No aphasia"), CalcOption(1.0, "1 — Mild-to-moderate aphasia"), CalcOption(2.0, "2 — Severe aphasia"), CalcOption(3.0, "3 — Mute/global aphasia"))),
                    CalcField("dysarthria", "10. Dysarthria", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Normal"), CalcOption(1.0, "1 — Mild-to-moderate"), CalcOption(2.0, "2 — Severe"))),
                    CalcField("extinction", "11. Extinction / inattention", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — None"), CalcOption(1.0, "1 — Visual/tactile/auditory/spatial/personal inattention"), CalcOption(2.0, "2 — Profound hemi-inattention or extinction")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "wells_dvt"
            override val name = "Wells Score (DVT)"
            override val category = "Haematology / Vascular"
            override val description = "Pre-test probability for deep vein thrombosis"
            override val fields = listOf(
                    CalcField("cancer", "Active cancer", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("paralysis", "Paralysis / paresis / recent cast", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("bedridden", "Bedridden >3d or surgery within 12 wk", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("tenderness", "Localised tenderness along deep veins", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("swelling", "Entire leg swollen", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("calf", "Calf swelling >3 cm (symptomatic side)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("pitting", "Pitting oedema (symptomatic leg only)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("collateral", "Non-varicose collateral superficial veins", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("alt_dx", "Alternative diagnosis as likely or more", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(-2.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "wells_pe"
            override val name = "Wells Score (PE)"
            override val category = "Pulmonology"
            override val description = "Pre-test probability for pulmonary embolism"
            override val fields = listOf(
                    CalcField("dvt_sx", "Clinical signs of DVT", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(3.0, "Yes"))),
                    CalcField("alt_dx", "PE more likely than alternative dx", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(3.0, "Yes"))),
                    CalcField("hr100", "HR > 100 bpm", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.5, "Yes"))),
                    CalcField("immob", "Immobilisation ≥3d or surgery in 4 wk", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.5, "Yes"))),
                    CalcField("prev_dvt", "Previous DVT / PE", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.5, "Yes"))),
                    CalcField("haemop", "Haemoptysis", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("cancer", "Active malignancy", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(CalculatorText.formatScore(sum), "points")
            }
        },
        object : Calculator {
            override val id = "curb65"
            override val name = "CURB-65"
            override val category = "Pulmonology"
            override val description = "Severity scoring for community-acquired pneumonia"
            override val fields = listOf(
                    CalcField("confusion", "Confusion (new)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("bun", "BUN > 19 mg/dL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("rr", "RR ≥ 30/min", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("bp", "SBP < 90 or DBP ≤ 60", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age65", "Age ≥ 65", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "child_pugh"
            override val name = "Child-Pugh Score"
            override val category = "Gastroenterology"
            override val description = "Liver disease severity and surgical risk"
            override val fields = listOf(
                    CalcField("bilirubin", "Bilirubin (mg/dL)", "select", null, null, null, null, null, listOf(CalcOption(1.0, "<2"), CalcOption(2.0, "2–3"), CalcOption(3.0, ">3"))),
                    CalcField("albumin", "Albumin (g/dL)", "select", null, null, null, null, null, listOf(CalcOption(1.0, ">3.5"), CalcOption(2.0, "2.8–3.5"), CalcOption(3.0, "<2.8"))),
                    CalcField("pt_inr", "INR", "select", null, null, null, null, null, listOf(CalcOption(1.0, "<1.7"), CalcOption(2.0, "1.7–2.3"), CalcOption(3.0, ">2.3"))),
                    CalcField("ascites", "Ascites", "select", null, null, null, null, null, listOf(CalcOption(1.0, "None"), CalcOption(2.0, "Mild–moderate"), CalcOption(3.0, "Severe"))),
                    CalcField("encephalopathy", "Encephalopathy", "select", null, null, null, null, null, listOf(CalcOption(1.0, "None"), CalcOption(2.0, "Grade I–II"), CalcOption(3.0, "Grade III–IV")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "meld"
            override val name = "MELD Score"
            override val category = "Gastroenterology"
            override val description = "Model for End-Stage Liver Disease — transplant priority"
            override val explanation = "The Model for End-Stage Liver Disease (MELD) is a scoring system for assessing the severity of chronic liver disease. It was initially developed to predict survival after TIPS procedures and is now used by UNOS for prioritizing patients for liver transplantation."
            override val references = listOf(
                "Kamath PS, et al. A model to predict survival in patients with end-stage liver disease. Hepatology. 2001;33(2):464-470.",
                "Wiesner R, et al. Model for end-stage liver disease (MELD) and allocation of donor livers. Gastroenterology. 2003;124(1):91-96."
            )
            override val fields = listOf(
                    CalcField("creatinine", "Creatinine", "number", "mg/dL", 0.1, 30.0, 0.01, null, null),
                    CalcField("bilirubin", "Bilirubin", "number", "mg/dL", 0.1, 50.0, 0.01, null, null),
                    CalcField("inr", "INR", "number", null, 0.5, 20.0, 0.01, null, null),
                    CalcField("dialysis", "On dialysis", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val creatinine = inputs["creatinine"] ?: 0.0
        val bilirubin = inputs["bilirubin"] ?: 0.0
        val inr = inputs["inr"] ?: 0.0
        val dialysis = inputs["dialysis"] ?: 0.0
        val cr = if (dialysis == 1.0) 4.0 else maxOf(1.0, minOf(creatinine, 4.0))
        val bil = maxOf(1.0, bilirubin)
        val inrVal = maxOf(1.0, inr)
        val meldVal = 3.78 * ln(bil) + 11.2 * ln(inrVal) + 9.57 * ln(cr) + 6.43
        return CalcResult(meldVal.roundToInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "sofa"
            override val name = "SOFA Score"
            override val category = "Critical Care"
            override val description = "Sequential Organ Failure Assessment — ICU mortality predictor"
            override val fields = listOf(
                    CalcField("pf", "PaO₂/FiO₂ ratio", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — ≥400"), CalcOption(1.0, "1 — 300–399"), CalcOption(2.0, "2 — 200–299"), CalcOption(3.0, "3 — 100–199 (MV)"), CalcOption(4.0, "4 — <100 (MV)"))),
                    CalcField("plt", "Platelets ×10³/μL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — ≥150"), CalcOption(1.0, "1 — 100–149"), CalcOption(2.0, "2 — 50–99"), CalcOption(3.0, "3 — 20–49"), CalcOption(4.0, "4 — <20"))),
                    CalcField("bil", "Bilirubin mg/dL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — <1.2"), CalcOption(1.0, "1 — 1.2–1.9"), CalcOption(2.0, "2 — 2.0–5.9"), CalcOption(3.0, "3 — 6.0–11.9"), CalcOption(4.0, "4 — ≥12"))),
                    CalcField("cv", "Cardiovascular", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — MAP≥70"), CalcOption(1.0, "1 — MAP<70"), CalcOption(2.0, "2 — Dopamine≤5 or dobutamine"), CalcOption(3.0, "3 — Dopamine5–15"), CalcOption(4.0, "4 — Dopamine>15"))),
                    CalcField("gcs", "GCS", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — 15"), CalcOption(1.0, "1 — 13–14"), CalcOption(2.0, "2 — 10–12"), CalcOption(3.0, "3 — 6–9"), CalcOption(4.0, "4 — <6"))),
                    CalcField("cr", "Creatinine mg/dL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — <1.2"), CalcOption(1.0, "1 — 1.2–1.9"), CalcOption(2.0, "2 — 2.0–3.4"), CalcOption(3.0, "3 — 3.5–4.9"), CalcOption(4.0, "4 — >5.0")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "apache2"
            override val name = "APACHE II Score"
            override val category = "Critical Care"
            override val description = "Critical illness severity score using acute physiology, age, and chronic health points"
            override val fields = listOf(
                    CalcField("organ_insufficiency", "Severe organ failure or immunocompromise", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("surgery", "Type of surgery", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Emergency"), CalcOption(1.0, "Elective"), CalcOption(2.0, "Nonoperative"))),
                    CalcField("age", "Age", "number", "years", 0.0, 130.0, null, null, null),
                    CalcField("temperature", "Temperature", "number", "°C", 20.0, 45.0, 0.1, null, null),
                    CalcField("map", "Mean arterial pressure", "number", "mmHg", 0.0, 300.0, null, null, null),
                    CalcField("ph", "Arterial pH", "number", null, 6.5, 8.0, 0.01, null, null),
                    CalcField("heart_rate", "Heart rate", "number", "bpm", 0.0, 300.0, null, null, null),
                    CalcField("respiratory_rate", "Respiratory rate", "number", "/min", 0.0, 100.0, null, null, null),
                    CalcField("sodium", "Sodium", "number", "mEq/L", 80.0, 220.0, null, null, null),
                    CalcField("potassium", "Potassium", "number", "mEq/L", 0.0, 12.0, 0.1, null, null),
                    CalcField("creatinine", "Creatinine", "number", "mg/dL", 0.0, 20.0, 0.01, null, null),
                    CalcField("acute_renal_failure", "Acute renal failure", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("hematocrit", "Hematocrit", "number", "%", 0.0, 80.0, 0.1, null, null),
                    CalcField("wbc", "White blood cell count", "number", "10^3/uL", 0.0, 100.0, 0.1, null, null),
                    CalcField("gcs", "Glasgow Coma Scale", "number", null, 3.0, 15.0, 1.0, null, null),
                    CalcField("fio2", "FiO2", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<50% or non-intubated"), CalcOption(1.0, ">=50%"))),
                    CalcField("pao2", "PaO2 if FiO2 <50%", "select", null, null, null, null, null, listOf(CalcOption(0.0, ">70"), CalcOption(1.0, "61-70"), CalcOption(3.0, "55-60"), CalcOption(4.0, "<55"))),
                    CalcField("aa_grad", "A-a gradient if FiO2 >=50%", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<200"), CalcOption(2.0, "200-349"), CalcOption(3.0, "350-499"), CalcOption(4.0, ">499")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val organ_insufficiency = inputs["organ_insufficiency"] ?: 0.0
        val surgery = inputs["surgery"] ?: 0.0
        val age = inputs["age"] ?: 0.0
        val temp = inputs["temperature"] ?: 37.0
        val map = inputs["map"] ?: 90.0
        val ph = inputs["ph"] ?: 7.4
        val hr = inputs["heart_rate"] ?: 80.0
        val rr = inputs["respiratory_rate"] ?: 15.0
        val sodium = inputs["sodium"] ?: 140.0
        val potassium = inputs["potassium"] ?: 4.0
        val creatinine = inputs["creatinine"] ?: 1.0
        val acute_renal_failure = inputs["acute_renal_failure"] ?: 0.0
        val hematocrit = inputs["hematocrit"] ?: 40.0
        val wbc = inputs["wbc"] ?: 7.0
        val gcs = inputs["gcs"] ?: 15.0
        val fio2 = inputs["fio2"] ?: 0.0
        val pao2 = inputs["pao2"] ?: 0.0
        val aa_grad = inputs["aa_grad"] ?: 0.0

        val tempPts = if (temp >= 41) 4 else if (temp >= 39) 3 else if (temp >= 38.5) 1 else if (temp >= 36) 0 else if (temp >= 34) 1 else if (temp >= 32) 2 else if (temp >= 30) 3 else 4
        val mapPts = if (map >= 160) 4 else if (map >= 130) 3 else if (map >= 110) 2 else if (map >= 70) 0 else if (map >= 50) 2 else 4
        val phPts = if (ph >= 7.7) 4 else if (ph >= 7.6) 3 else if (ph >= 7.5) 1 else if (ph >= 7.33) 0 else if (ph >= 7.25) 2 else if (ph >= 7.15) 3 else 4
        val hrPts = if (hr >= 180) 4 else if (hr >= 140) 3 else if (hr >= 110) 2 else if (hr >= 70) 0 else if (hr >= 55) 2 else if (hr >= 40) 3 else 4
        val rrPts = if (rr >= 50) 4 else if (rr >= 35) 3 else if (rr >= 25) 1 else if (rr >= 12) 0 else if (rr >= 10) 1 else if (rr >= 6) 2 else 4
        val naPts = if (sodium >= 180) 4 else if (sodium >= 160) 3 else if (sodium >= 155) 2 else if (sodium >= 150) 1 else if (sodium >= 130) 0 else if (sodium >= 120) 2 else if (sodium >= 111) 3 else 4
        val kPts = if (potassium >= 7) 4 else if (potassium >= 6) 3 else if (potassium >= 5.5) 1 else if (potassium >= 3.5) 0 else if (potassium >= 3) 1 else if (potassium >= 2.5) 2 else 4
        var crPts = if (creatinine >= 3.5) 4 else if (creatinine >= 2) 3 else if (creatinine >= 1.5) 2 else if (creatinine >= 0.6) 0 else 2
        if (acute_renal_failure == 1.0 && creatinine >= 1.5) crPts *= 2
        val hctPts = if (hematocrit >= 60) 4 else if (hematocrit >= 50) 2 else if (hematocrit >= 46) 1 else if (hematocrit >= 30) 0 else if (hematocrit >= 20) 2 else 4
        val wbcPts = if (wbc >= 40) 4 else if (wbc >= 20) 2 else if (wbc >= 15) 1 else if (wbc >= 3) 0 else if (wbc >= 1) 2 else 4
        val agePts = if (age >= 75) 6 else if (age >= 65) 5 else if (age >= 55) 3 else if (age >= 45) 2 else 0
        val chronicPts = if (organ_insufficiency == 1.0) (if (surgery == 1.0) 2 else 5) else 0
        val oxygenPts = if (fio2 == 0.0) pao2.toInt() else aa_grad.toInt()
        
        val value = tempPts + mapPts + phPts + hrPts + rrPts + naPts + kPts + crPts + hctPts + wbcPts + maxOf(0, 15 - gcs.toInt()) + agePts + chronicPts + oxygenPts
        return CalcResult(value.toString(), "points", "Physiology ${value - agePts - chronicPts}; age $agePts; chronic health $chronicPts.")
            }
        },
        object : Calculator {
            override val id = "apgar"
            override val name = "APGAR Score"
            override val category = "Obstetrics / Neonatology"
            override val description = "Neonatal wellbeing at 1 and 5 minutes"
            override val fields = listOf(
                    CalcField("activity", "Activity (Tone)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Absent"), CalcOption(1.0, "1 — Some flexion"), CalcOption(2.0, "2 — Active"))),
                    CalcField("pulse", "Pulse", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Absent"), CalcOption(1.0, "1 — <100"), CalcOption(2.0, "2 — ≥100"))),
                    CalcField("grimace", "Grimace (Reflex)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — None"), CalcOption(1.0, "1 — Grimace"), CalcOption(2.0, "2 — Cry"))),
                    CalcField("appearance", "Colour", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Blue/pale"), CalcOption(1.0, "1 — Blue extremities"), CalcOption(2.0, "2 — Pink"))),
                    CalcField("respiration", "Respiration", "select", null, null, null, null, null, listOf(CalcOption(0.0, "0 — Absent"), CalcOption(1.0, "1 — Weak/irregular"), CalcOption(2.0, "2 — Strong cry")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "glasgow_blatchford"
            override val name = "Glasgow-Blatchford Score"
            override val category = "Gastroenterology"
            override val description = "Upper GI bleed risk — need for intervention"
            override val fields = listOf(
                    CalcField("bun", "BUN (mg/dL)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<18.2"), CalcOption(2.0, "18.2–22.3"), CalcOption(3.0, "22.4–27.9"), CalcOption(4.0, "28–70"), CalcOption(6.0, "≥70"))),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male"))),
                    CalcField("hgb", "Hemoglobin", "number", "g/dL", 1.0, 25.0, 0.1, null, null),
                    CalcField("sbp", "SBP (mmHg)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "≥110"), CalcOption(1.0, "100–109"), CalcOption(2.0, "90–99"), CalcOption(3.0, "<90"))),
                    CalcField("pulse", "Pulse ≥ 100 bpm", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("melaena", "Melaena", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("syncope", "Syncope", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("liver", "Liver disease", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("chf", "Heart failure", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val bun = inputs["bun"] ?: 0.0
        val sex = inputs["sex"] ?: 0.0
        val hgb = inputs["hgb"] ?: 0.0
        val sbp = inputs["sbp"] ?: 0.0
        val pulse = inputs["pulse"] ?: 0.0
        val melaena = inputs["melaena"] ?: 0.0
        val syncope = inputs["syncope"] ?: 0.0
        val liver = inputs["liver"] ?: 0.0
        val chf = inputs["chf"] ?: 0.0
        val hgbPoints = if (sex == 1.0) (if (hgb < 10) 6 else if (hgb < 12) 3 else if (hgb < 13) 1 else 0) else (if (hgb < 10) 6 else if (hgb < 12) 1 else 0)
        val value = bun + hgbPoints + sbp + pulse + melaena + syncope + liver + chf
        return CalcResult(value.toInt().toString(), "points", "Hemoglobin contributes $hgbPoints point${if (hgbPoints == 1) "" else "s"}.")
            }
        },
        object : Calculator {
            override val id = "news2"
            override val name = "NEWS2 Score"
            override val category = "Critical Care"
            override val description = "National Early Warning Score 2 — clinical deterioration"
            override val fields = listOf(
                    CalcField("rr", "Resp rate (/min)", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤8"), CalcOption(1.0, "9–11"), CalcOption(0.0, "12–20"), CalcOption(2.0, "21–24"), CalcOption(3.0, "≥25"))),
                    CalcField("failure", "Hypercapnic respiratory failure", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("spo2", "SpO2 scale 1", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤91"), CalcOption(2.0, "92–93"), CalcOption(1.0, "94–95"), CalcOption(0.0, "≥96"))),
                    CalcField("spo2_scale2", "SpO2 scale 2", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤83"), CalcOption(2.0, "84–85"), CalcOption(1.0, "86–87"), CalcOption(0.0, "88–92 or ≥93 on room air"), CalcOption(1.0, "93–94 on O2"), CalcOption(2.0, "95–96 on O2"), CalcOption(3.0, "≥97 on O2"))),
                    CalcField("oxygen", "Room air or supplemental O2", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Room air"), CalcOption(2.0, "Supplemental O2"))),
                    CalcField("sbp", "SBP (mmHg)", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤90"), CalcOption(2.0, "91–100"), CalcOption(1.0, "101–110"), CalcOption(0.0, "111–219"), CalcOption(3.0, "≥220"))),
                    CalcField("pulse", "Pulse (bpm)", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤40"), CalcOption(1.0, "41–50"), CalcOption(0.0, "51–90"), CalcOption(1.0, "91–110"), CalcOption(2.0, "111–130"), CalcOption(3.0, "≥131"))),
                    CalcField("temp", "Temp (°C)", "select", null, null, null, null, null, listOf(CalcOption(3.0, "≤35.0"), CalcOption(1.0, "35.1–36.0"), CalcOption(0.0, "36.1–38.0"), CalcOption(1.0, "38.1–39.0"), CalcOption(2.0, "≥39.1"))),
                    CalcField("acvpu", "ACVPU (consciousness)", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Alert"), CalcOption(3.0, "Confusion / V / P / U")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val rr = inputs["rr"] ?: 0.0
        val failure = inputs["failure"] ?: 0.0
        val spo2 = inputs["spo2"] ?: 0.0
        val spo2_scale2 = inputs["spo2_scale2"] ?: 0.0
        val oxygen = inputs["oxygen"] ?: 0.0
        val sbp = inputs["sbp"] ?: 0.0
        val pulse = inputs["pulse"] ?: 0.0
        val temp = inputs["temp"] ?: 0.0
        val acvpu = inputs["acvpu"] ?: 0.0
        val value = rr + (if (failure == 1.0) spo2_scale2 else spo2) + oxygen + sbp + pulse + temp + acvpu
        return CalcResult(value.toInt().toString(), "points", if (failure == 1.0) "Using NEWS2 SpO2 scale 2 for hypercapnic respiratory failure." else "Using NEWS2 SpO2 scale 1.")
            }
        },
        object : Calculator {
            override val id = "framingham"
            override val name = "Framingham Risk Score"
            override val category = "Cardiology"
            override val description = "10-year hard coronary heart disease risk using Framingham coefficients"
            override val fields = listOf(
                    CalcField("age", "Age", "number", "years", 30.0, 79.0, null, null, null),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male"))),
                    CalcField("tc", "Total Cholesterol", "number", "mg/dL", 100.0, 400.0, null, null, null),
                    CalcField("hdl", "HDL Cholesterol", "number", "mg/dL", 20.0, 150.0, null, null, null),
                    CalcField("sbp", "Systolic BP", "number", "mmHg", 90.0, 200.0, null, null, null),
                    CalcField("smoker", "Current smoker", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("tx_bp", "On BP treatment", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val age = inputs["age"] ?: 0.0
        val sex = inputs["sex"] ?: 0.0
        val tc = inputs["tc"] ?: 0.0
        val hdl = inputs["hdl"] ?: 0.0
        val sbp = inputs["sbp"] ?: 0.0
        val smoker = inputs["smoker"] ?: 0.0
        val tx_bp = inputs["tx_bp"] ?: 0.0
        if (age < 30 || age > 79) return CalcResult("N/A", "", "Framingham hard CHD equation is for ages 30-79.")
        val lnAge = ln(age)
        val lnTc = ln(tc)
        val lnHdl = ln(hdl)
        val lnSbp = ln(sbp)
        val smokerAge = if (smoker == 1.0) ln(minOf(age, if (sex == 1.0) 70.0 else 78.0)) else 0.0
        val isMale = sex == 1.0
        val sum = if (isMale) (52.00961 * lnAge + 20.014077 * lnTc - 0.905964 * lnHdl + 1.305784 * lnSbp + 0.241549 * tx_bp + 12.096316 * smoker - 4.605038 * lnAge * lnTc - 2.84367 * smokerAge - 2.93323 * lnAge * lnAge - 172.300168) else (31.764001 * lnAge + 22.465206 * lnTc - 1.187731 * lnHdl + 2.552905 * lnSbp + 0.420251 * tx_bp + 13.07543 * smoker - 5.060998 * lnAge * lnTc - 2.996945 * smokerAge - 146.5933061)
        val baseline = if (isMale) 0.9402 else 0.98767
        val risk = (1.0 - baseline.pow(exp(sum))) * 100.0
        return CalcResult(String.format("%.1f", risk), "% (10-yr hard CHD risk)")
            }
        },
        object : Calculator {
            override val id = "acetaminophen_toxicity"
            override val name = "Acetaminophen Toxicity Assessment"
            override val category = "Toxicology"
            override val description = "Screens acetaminophen exposure by dose and timed concentration against treatment thresholds"
            override val fields = listOf(
                    CalcField("dose", "Estimated ingestion dose", "number", "mg/kg", 0.0, 1000.0, null, null, null),
                    CalcField("hours", "Hours since ingestion", "number", "hours", 0.0, 72.0, 0.1, null, null),
                    CalcField("level", "Acetaminophen concentration", "number", "mcg/mL", 0.0, 1000.0, 1.0, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val dose = inputs["dose"] ?: 0.0
        val hours = inputs["hours"] ?: 0.0
        val level = inputs["level"] ?: 0.0
        val threshold = if (hours >= 4) 150.0 * 0.5.pow((hours - 4.0) / 4.0) else 150.0
        val highDose = dose >= 150.0
        val aboveLine = hours >= 4.0 && level >= threshold
        return CalcResult(if (aboveLine || highDose) "Treat / toxic risk" else "Below treatment line", "", "Nomogram threshold at ${String.format("%.0f", hours)} h: ${String.format("%.0f", threshold)} mcg/mL")
            }
        },
        object : Calculator {
            override val id = "als_adult"
            override val name = "Advanced Life Support: Adult"
            override val category = "Critical Care / Emergency"
            override val description = "Weight-based adult resuscitation medication support"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 20.0, 300.0, null, null, null),
                    CalcField("scenario", "Scenario", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Cardiac arrest"), CalcOption(1.0, "Bradycardia"), CalcOption(2.0, "Narrow-complex tachycardia"), CalcOption(3.0, "Anaphylaxis IM epinephrine")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val scenario = (inputs["scenario"] ?: 0.0).toInt().coerceIn(0, 3)
        val lines = listOf("Epinephrine 1 mg IV/IO every 3-5 min", "Atropine 1 mg IV every 3-5 min, max 3 mg; consider pacing/pressor infusion", "Adenosine 6 mg rapid IV, then 12 mg if needed", "Epinephrine IM 0.3-0.5 mg adult dose; weight entered $weight kg")
        return CalcResult(lines[scenario], "", "Verify against local ACLS protocol and patient context.")
            }
        },
        object : Calculator {
            override val id = "fracture_index_no_bmd"
            override val name = "Fracture Index without known BMD"
            override val category = "Orthopedics / Bone"
            override val description = "Estimates osteoporotic fracture risk when bone mineral density is unavailable"
            override val explanation = "The FRACTURE Index combines age, prior fracture, maternal hip fracture, low body weight, smoking, and chair-rise ability to stratify five-year fracture risk when BMD is unavailable."
            override val references = listOf(
                "Black DM, Steinbuch M, Palermo L, et al. An assessment tool for predicting fracture risk in postmenopausal women. Osteoporos Int. 2001;12(7):519-528.",
                "Office of the Surgeon General (US). Bone Health and Osteoporosis: A Report of the Surgeon General. 2004; Table 8-2.",
            )
            override val fields = listOf(
                    CalcField("age", "Age", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<65"), CalcOption(1.0, "65-69"), CalcOption(2.0, "70-74"), CalcOption(3.0, "75-79"), CalcOption(4.0, "80-84"), CalcOption(5.0, ">=85"))),
                    CalcField("prior", "Prior fracture after age 50", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("mother", "Maternal hip fracture", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("weight", "Weight <57 kg", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("smoker", "Current smoker", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("arms", "Needs arms to rise from chair", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "meld_na"
            override val name = "MELD-Na Score"
            override val category = "Gastroenterology"
            override val description = "Model for End-Stage Liver Disease with sodium correction for cirrhosis prognosis"
            override val fields = listOf(
                    CalcField("creatinine", "Creatinine", "number", "mg/dL", 0.1, 30.0, 0.01, null, null),
                    CalcField("bilirubin", "Bilirubin", "number", "mg/dL", 0.1, 50.0, 0.01, null, null),
                    CalcField("inr", "INR", "number", null, 0.5, 20.0, 0.01, null, null),
                    CalcField("sodium", "Sodium", "number", "mEq/L", 100.0, 180.0, 1.0, null, null),
                    CalcField("dialysis", "On dialysis", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val creatinine = inputs["creatinine"] ?: 0.0
        val bilirubin = inputs["bilirubin"] ?: 0.0
        val inr = inputs["inr"] ?: 0.0
        val sodium = inputs["sodium"] ?: 0.0
        val dialysis = inputs["dialysis"] ?: 0.0
        val cr = if (dialysis == 1.0) 4.0 else maxOf(1.0, minOf(creatinine, 4.0))
        val bil = maxOf(1.0, bilirubin)
        val meld = 3.78 * ln(bil) + 11.2 * ln(maxOf(1.0, inr)) + 9.57 * ln(cr) + 6.43
        val na = maxOf(125.0, minOf(140.0, sodium))
        val meldNa = maxOf(6.0, minOf(40.0, meld - na - 0.025 * meld * (140.0 - na) + 140.0))
        return CalcResult(meldNa.roundToInt().toString(), "points", "MELD component ${meld.roundToInt()}; sodium capped to ${na.toInt()} mEq/L")
            }
        },
        object : Calculator {
            override val id = "has_bled"
            override val name = "HAS-BLED"
            override val category = "Cardiology"
            override val description = "Major bleeding risk screen for anticoagulated atrial fibrillation patients"
            override val fields = listOf(
                    CalcField("htn", "Uncontrolled hypertension", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("renal", "Abnormal renal function", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("liver", "Abnormal liver function", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("stroke", "Prior stroke", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("bleeding", "Bleeding history or predisposition", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("inr", "Labile INR", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("elderly", "Age >65", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("drugs", "Drugs predisposing to bleeding", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("alcohol", "Alcohol use", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "chads2"
            override val name = "CHADS2 Score"
            override val category = "Cardiology"
            override val description = "Stroke risk score for atrial fibrillation"
            override val fields = listOf(
                    CalcField("chf", "Congestive heart failure", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("htn", "Hypertension", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age", "Age >=75", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("dm", "Diabetes mellitus", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("stroke", "Prior stroke or TIA", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "steroid_conversion"
            override val name = "Steroid Conversion"
            override val category = "Drug Dosing"
            override val description = "Converts common systemic corticosteroids to prednisone-equivalent dose"
            override val fields = listOf(
                    CalcField("dose", "Current steroid dose", "number", "mg", 0.0, 10000.0, 0.1, null, null),
                    CalcField("equivalent", "Steroid", "select", null, null, null, null, null, listOf(CalcOption(20.0, "Hydrocortisone"), CalcOption(25.0, "Cortisone"), CalcOption(5.0, "Prednisone / prednisolone"), CalcOption(4.0, "Methylprednisolone / triamcinolone"), CalcOption(0.75, "Dexamethasone"), CalcOption(0.6, "Betamethasone")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val dose = inputs["dose"] ?: 0.0
        val equivalent = inputs["equivalent"] ?: 5.0
        val v = dose * (5.0 / (if (equivalent == 0.0) 5.0 else equivalent))
        return CalcResult(String.format("%.2f", v), "mg prednisone equivalent")
            }
        },
        object : Calculator {
            override val id = "opioid_mme"
            override val name = "Morphine Milligram Equivalents"
            override val category = "Drug Dosing"
            override val description = "Estimates total daily opioid dose in oral morphine milligram equivalents"
            override val fields = listOf(
                    CalcField("dailyDose", "Total daily dose", "number", "mg/day or mcg/hr patch", 0.0, 10000.0, 0.1, null, null),
                    CalcField("factor", "Opioid", "select", null, null, null, null, null, listOf(CalcOption(1.0, "Morphine PO / hydrocodone PO"), CalcOption(1.5, "Oxycodone PO"), CalcOption(4.0, "Hydromorphone PO"), CalcOption(3.0, "Oxymorphone PO"), CalcOption(0.15, "Codeine PO"), CalcOption(0.1, "Tramadol PO"), CalcOption(0.4, "Tapentadol PO"), CalcOption(2.4, "Fentanyl transdermal mcg/hr")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val dailyDose = inputs["dailyDose"] ?: 0.0
        val factor = inputs["factor"] ?: 0.0
        val v = dailyDose * factor
        return CalcResult(String.format("%.1f", v), "MME/day", "Use as a safety screen; conversion tables vary by opioid.")
            }
        },
        object : Calculator {
            override val id = "calvert_carboplatin"
            override val name = "Carboplatin Dose (Calvert)"
            override val category = "Oncology"
            override val description = "Carboplatin dose from target AUC and GFR/CrCl"
            override val fields = listOf(
                    CalcField("auc", "Target AUC", "number", "mg/mL/min", 1.0, 10.0, 0.1, null, null),
                    CalcField("gfr", "GFR or CrCl", "number", "mL/min", 0.0, 200.0, 1.0, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val auc = inputs["auc"] ?: 0.0
        val gfr = inputs["gfr"] ?: 0.0
        val v = (auc * (gfr + 25.0)).roundToInt()
        return CalcResult(v.toString(), "mg", "Dose = target AUC x (GFR + 25).")
            }
        },
        object : Calculator {
            override val id = "maintenance_fluids"
            override val name = "Maintenance Fluids"
            override val category = "Drug Dosing"
            override val description = "4-2-1 hourly maintenance fluid estimate"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 0.5, 300.0, 0.1, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val hourly = if (weight <= 10.0) 4.0 * weight else if (weight <= 20.0) 40.0 + 2.0 * (weight - 10.0) else 60.0 + weight - 20.0
        return CalcResult(hourly.roundToInt().toString(), "mL/hr", "${(hourly * 24.0).roundToInt()} mL/day by 4-2-1 rule")
            }
        },
        object : Calculator {
            override val id = "corrected_calcium"
            override val name = "Corrected Calcium"
            override val category = "Endocrine / Metabolic"
            override val description = "Albumin-corrected serum calcium"
            override val fields = listOf(
                    CalcField("calcium", "Measured calcium", "number", "mg/dL", 0.0, 30.0, 0.01, null, null),
                    CalcField("albumin", "Albumin", "number", "g/dL", 0.0, 8.0, 0.1, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val calcium = inputs["calcium"] ?: 0.0
        val albumin = inputs["albumin"] ?: 0.0
        val v = calcium + 0.8 * (4.0 - albumin)
        return CalcResult(String.format("%.2f", v), "mg/dL")
            }
        },
        object : Calculator {
            override val id = "corrected_sodium"
            override val name = "Corrected Sodium"
            override val category = "Endocrine / Metabolic"
            override val description = "Sodium correction for hyperglycemia"
            override val fields = listOf(
                    CalcField("sodium", "Measured sodium", "number", "mEq/L", 90.0, 180.0, null, null, null),
                    CalcField("glucose", "Glucose", "number", "mg/dL", 0.0, 2000.0, null, null, null),
                    CalcField("factor", "Correction per 100 mg/dL glucose above 100", "select", null, null, null, null, null, listOf(CalcOption(1.6, "1.6 mEq/L"), CalcOption(2.4, "2.4 mEq/L")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sodium = inputs["sodium"] ?: 0.0
        val glucose = inputs["glucose"] ?: 0.0
        val factor = inputs["factor"] ?: 1.6
        val v = sodium + factor * (maxOf(0.0, glucose - 100.0) / 100.0)
        return CalcResult(String.format("%.1f", v), "mEq/L")
            }
        },
        object : Calculator {
            override val id = "serum_osmolality"
            override val name = "Serum Osmolality"
            override val category = "Endocrine / Metabolic"
            override val description = "Calculated serum osmolality with optional osmolar gap"
            override val fields = listOf(
                    CalcField("sodium", "Sodium", "number", "mEq/L", 90.0, 180.0, null, null, null),
                    CalcField("glucose", "Glucose", "number", "mg/dL", 0.0, 2000.0, null, null, null),
                    CalcField("bun", "BUN", "number", "mg/dL", 0.0, 300.0, null, null, null),
                    CalcField("ethanol", "Ethanol", "number", "mg/dL", 0.0, 1000.0, null, 0.0, null),
                    CalcField("measured", "Measured osmolality", "number", "mOsm/kg", 0.0, 500.0, null, 0.0, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sodium = inputs["sodium"] ?: 0.0
        val glucose = inputs["glucose"] ?: 0.0
        val bun = inputs["bun"] ?: 0.0
        val ethanol = inputs["ethanol"] ?: 0.0
        val measured = inputs["measured"] ?: 0.0
        val calculated = 2.0 * sodium + glucose / 18.0 + bun / 2.8 + ethanol / 3.7
        return if (measured > 0.0) CalcResult(String.format("%.1f", measured - calculated), "mOsm/kg gap", "Calculated osmolality ${String.format("%.1f", calculated)} mOsm/kg") else CalcResult(String.format("%.1f", calculated), "mOsm/kg")
            }
        },
        object : Calculator {
            override val id = "fena"
            override val name = "Fractional Excretion of Sodium"
            override val category = "Renal"
            override val description = "FENa from urine/plasma sodium and creatinine"
            override val fields = listOf(
                    CalcField("una", "Urine sodium", "number", "mEq/L", 0.0, 300.0, null, null, null),
                    CalcField("pna", "Plasma sodium", "number", "mEq/L", 90.0, 180.0, null, null, null),
                    CalcField("ucr", "Urine creatinine", "number", null, 0.1, 10000.0, 0.1, null, null),
                    CalcField("pcr", "Plasma creatinine", "number", null, 0.1, 30.0, 0.01, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val una = inputs["una"] ?: 0.0
        val pna = inputs["pna"] ?: 0.0
        val ucr = inputs["ucr"] ?: 0.0
        val pcr = inputs["pcr"] ?: 0.0
        if (pna <= 0.0 || ucr <= 0.0) return CalcResult("N/A", "%", "Invalid serum sodium or urine creatinine")
        val v = ((una * pcr) / (pna * ucr)) * 100.0
        return CalcResult(String.format("%.2f", v), "%")
            }
        },
        object : Calculator {
            override val id = "mdrd"
            override val name = "MDRD GFR"
            override val category = "Renal"
            override val description = "IDMS-traceable MDRD estimated GFR"
            override val fields = listOf(
                    CalcField("creatinine", "Serum creatinine", "number", "mg/dL", 0.1, 30.0, 0.01, null, null),
                    CalcField("age", "Age", "number", "years", 18.0, 120.0, null, null, null),
                    CalcField("sex", "Sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Female"), CalcOption(1.0, "Male"))),
                    CalcField("black", "Black race coefficient", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val creatinine = inputs["creatinine"] ?: 0.0
        val age = inputs["age"] ?: 0.0
        val sex = inputs["sex"] ?: 1.0
        val black = inputs["black"] ?: 0.0
        if (creatinine <= 0.0) return CalcResult("N/A", "mL/min/1.73m²", "Invalid creatinine")
        val v = 175.0 * creatinine.pow(-1.154) * age.pow(-0.203) * (if (sex == 0.0) 0.742 else 1.0) * (if (black == 1.0) 1.212 else 1.0)
        return CalcResult(v.roundToInt().toString(), "mL/min/1.73m²")
            }
        },
        object : Calculator {
            override val id = "schwartz"
            override val name = "Schwartz GFR"
            override val category = "Renal"
            override val description = "Pediatric bedside Schwartz estimated GFR"
            override val fields = listOf(
                    CalcField("height", "Height", "number", "cm", 20.0, 250.0, 0.1, null, null),
                    CalcField("creatinine", "Serum creatinine", "number", "mg/dL", 0.1, 20.0, 0.01, null, null),
                    CalcField("k", "Schwartz constant", "select", null, null, null, null, null, listOf(CalcOption(0.413, "0.413 bedside Schwartz"), CalcOption(0.55, "0.55 child/adolescent female"), CalcOption(0.7, "0.70 adolescent male")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val height = inputs["height"] ?: 0.0
        val creatinine = inputs["creatinine"] ?: 0.0
        val k = inputs["k"] ?: 0.413
        if (creatinine <= 0.0) return CalcResult("N/A", "mL/min/1.73m²", "Invalid creatinine")
        val v = (k * height) / creatinine
        return CalcResult(v.roundToInt().toString(), "mL/min/1.73m²")
            }
        },
        object : Calculator {
            override val id = "mean_arterial_pressure"
            override val name = "Mean Arterial Pressure"
            override val category = "Cardiology"
            override val description = "MAP from systolic and diastolic blood pressure"
            override val fields = listOf(
                    CalcField("sbp", "Systolic BP", "number", "mmHg", 40.0, 300.0, null, null, null),
                    CalcField("dbp", "Diastolic BP", "number", "mmHg", 20.0, 200.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sbp = inputs["sbp"] ?: 0.0
        val dbp = inputs["dbp"] ?: 0.0
        val v = (sbp + 2.0 * dbp) / 3.0
        return CalcResult(v.roundToInt().toString(), "mmHg")
            }
        },
        object : Calculator {
            override val id = "shock_index"
            override val name = "Shock Index"
            override val category = "Critical Care / Emergency"
            override val description = "Heart rate divided by systolic blood pressure"
            override val fields = listOf(
                    CalcField("hr", "Heart rate", "number", "bpm", 20.0, 300.0, null, null, null),
                    CalcField("sbp", "Systolic BP", "number", "mmHg", 40.0, 300.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val hr = inputs["hr"] ?: 0.0
        val sbp = inputs["sbp"] ?: 0.0
        if (sbp <= 0.0) return CalcResult("N/A", "", "Invalid SBP")
        val v = hr / sbp
        return CalcResult(String.format("%.2f", v), "")
            }
        },
        object : Calculator {
            override val id = "parkland"
            override val name = "Parkland Formula"
            override val category = "Critical Care / Emergency"
            override val description = "Initial burn resuscitation crystalloid estimate"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 300.0, 0.1, null, null),
                    CalcField("tbsa", "Burn size", "number", "% TBSA", 0.0, 100.0, 0.1, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val tbsa = inputs["tbsa"] ?: 0.0
        val total = 4.0 * weight * tbsa
        return CalcResult(total.roundToInt().toString(), "mL in first 24 h", "${(total / 2.0).roundToInt()} mL first 8 h, ${(total / 2.0).roundToInt()} mL next 16 h")
            }
        },
        object : Calculator {
            override val id = "bicarbonate_deficit"
            override val name = "Bicarbonate Deficit"
            override val category = "Acid-Base"
            override val description = "Estimated bicarbonate replacement deficit"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 300.0, 0.1, null, null),
                    CalcField("current", "Current bicarbonate", "number", "mEq/L", 0.0, 60.0, 0.1, null, null),
                    CalcField("target", "Target bicarbonate", "number", "mEq/L", 0.0, 60.0, 0.1, 24.0, null),
                    CalcField("volume", "Distribution volume", "select", null, null, null, null, null, listOf(CalcOption(0.5, "0.5 x weight"), CalcOption(0.4, "0.4 x weight"), CalcOption(0.6, "0.6 x weight")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val current = inputs["current"] ?: 0.0
        val target = inputs["target"] ?: 24.0
        val volume = inputs["volume"] ?: 0.5
        val v = maxOf(0.0, (volume * weight * (target - current)).roundToInt().toDouble())
        return CalcResult(v.roundToInt().toString(), "mEq", "Estimate only; reassess with serial blood gases/chemistry.")
            }
        },
        object : Calculator {
            override val id = "heart_score"
            override val name = "HEART Score"
            override val category = "Cardiology"
            override val description = "Major adverse cardiac event risk score for emergency chest pain evaluation"
            override val fields = listOf(
                    CalcField("history", "History", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Slightly suspicious"), CalcOption(1.0, "Moderately suspicious"), CalcOption(2.0, "Highly suspicious"))),
                    CalcField("ecg", "ECG", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Normal"), CalcOption(1.0, "Nonspecific repolarization disturbance"), CalcOption(2.0, "Significant ST depression"))),
                    CalcField("age", "Age", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<45"), CalcOption(1.0, "45-64"), CalcOption(2.0, ">=65"))),
                    CalcField("risk", "Risk factors", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No known risk factors"), CalcOption(1.0, "1-2 risk factors"), CalcOption(2.0, ">=3 risk factors or atherosclerotic disease"))),
                    CalcField("troponin", "Troponin", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Normal"), CalcOption(1.0, "1-3x normal limit"), CalcOption(2.0, ">3x normal limit")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "perc"
            override val name = "PERC Rule"
            override val category = "Pulmonology"
            override val description = "Pulmonary Embolism Rule-out Criteria for very low-risk patients"
            override val fields = listOf(
                    CalcField("age50", "Age >=50", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("hr100", "Heart rate >=100", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("spo2", "O2 saturation <95%", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("leg", "Unilateral leg swelling", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("hemoptysis", "Hemoptysis", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("surgery", "Recent surgery or trauma", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("prior", "Prior PE or DVT", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("hormone", "Hormone use", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(if (sum == 0.0) "PERC negative" else "PERC positive", "", "${sum.toInt()} criteria present")
            }
        },
        object : Calculator {
            override val id = "geneva_pe"
            override val name = "Revised Geneva Score"
            override val category = "Pulmonology"
            override val description = "Objective pulmonary embolism pretest probability score"
            override val fields = listOf(
                    CalcField("age65", "Age >65", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("prior", "Previous DVT or PE", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(3.0, "Yes"))),
                    CalcField("surgery", "Surgery or fracture within 1 month", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("cancer", "Active malignancy", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("leg_pain", "Unilateral lower limb pain", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(3.0, "Yes"))),
                    CalcField("hemoptysis", "Hemoptysis", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(2.0, "Yes"))),
                    CalcField("heart_rate", "Heart rate", "select", null, null, null, null, null, listOf(CalcOption(0.0, "<75"), CalcOption(3.0, "75-94"), CalcOption(5.0, ">=95"))),
                    CalcField("edema", "Pain on palpation and unilateral edema", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(4.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "qsofa"
            override val name = "qSOFA"
            override val category = "Critical Care / Emergency"
            override val description = "Quick sepsis-associated organ dysfunction screen"
            override val fields = listOf(
                    CalcField("rr", "Respiratory rate >=22/min", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("mental", "Altered mentation", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("sbp", "Systolic BP <=100 mmHg", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "sirs"
            override val name = "SIRS Criteria"
            override val category = "Critical Care / Emergency"
            override val description = "Systemic inflammatory response screen"
            override val fields = listOf(
                    CalcField("temp", "Temp >38 C or <36 C", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("hr", "Heart rate >90/min", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("resp", "RR >20/min or PaCO2 <32", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("wbc", "WBC >12k, <4k, or bands >10%", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "centor_mcisaac"
            override val name = "Centor / McIsaac Score"
            override val category = "Infectious Disease"
            override val description = "Strep pharyngitis prediction score"
            override val fields = listOf(
                    CalcField("fever", "Fever history or temp >38 C", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("cough", "Absence of cough", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("nodes", "Tender anterior cervical adenopathy", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("exudate", "Tonsillar swelling or exudate", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age", "Age adjustment", "select", null, null, null, null, null, listOf(CalcOption(1.0, "3-14 years"), CalcOption(0.0, "15-44 years"), CalcOption(-1.0, ">=45 years")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "stop_bang"
            override val name = "STOP-BANG"
            override val category = "Pulmonology"
            override val description = "Obstructive sleep apnea screening score"
            override val fields = listOf(
                    CalcField("snore", "Snoring", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("tired", "Tired/daytime sleepiness", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("observed", "Observed apnea", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("pressure", "Hypertension", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("bmi", "BMI >35", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age", "Age >50", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("neck", "Neck circumference >40 cm", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("sex", "Male sex", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "rcri"
            override val name = "Revised Cardiac Risk Index"
            override val category = "Cardiology"
            override val description = "Preoperative cardiac risk estimate"
            override val explanation = "RCRI assigns one point for each of six predictors associated with major cardiac complications after major noncardiac surgery. It is one component of a stepwise perioperative assessment."
            override val references = listOf(
                "Lee TH, Marcantonio ER, Mangione CM, et al. Derivation and prospective validation of a simple index for prediction of cardiac risk of major noncardiac surgery. Circulation. 1999;100(10):1043-1049.",
                "Thompson A, et al. 2024 AHA/ACC guideline for perioperative cardiovascular management for noncardiac surgery. Circulation. 2024.",
            )
            override val fields = listOf(
                    CalcField("surgery", "High-risk surgery", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("ihd", "Ischemic heart disease", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("chf", "Congestive heart failure", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("stroke", "Cerebrovascular disease", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("insulin", "Diabetes on insulin", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("creatinine", "Creatinine >2 mg/dL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "bisap"
            override val name = "BISAP Score"
            override val category = "Gastroenterology"
            override val description = "Early pancreatitis mortality risk score"
            override val fields = listOf(
                    CalcField("bun", "BUN >25 mg/dL", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("mental", "Impaired mental status", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("sirs", "SIRS present", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("age", "Age >60", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("effusion", "Pleural effusion", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "cage"
            override val name = "CAGE Questions"
            override val category = "Psychiatry"
            override val description = "Alcohol use disorder screening questions"
            override val fields = listOf(
                    CalcField("cut", "Need to Cut down", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("annoyed", "Annoyed by criticism", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("guilty", "Guilty about drinking", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes"))),
                    CalcField("eye", "Eye-opener drink", "select", null, null, null, null, null, listOf(CalcOption(0.0, "No"), CalcOption(1.0, "Yes")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val sum = inputs.values.sum()
        return CalcResult(sum.toInt().toString(), "points")
            }
        },
        object : Calculator {
            override val id = "audit_c"
            override val name = "AUDIT-C"
            override val category = "Psychiatry"
            override val description = "Brief alcohol use screen"
            override val fields = listOf(
                    CalcField("frequency", "How often drink alcohol", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Never"), CalcOption(1.0, "Monthly or less"), CalcOption(2.0, "2-4 times/month"), CalcOption(3.0, "2-3 times/week"), CalcOption(4.0, ">=4 times/week"))),
                    CalcField("quantity", "Typical drinks per drinking day", "select", null, null, null, null, null, listOf(CalcOption(0.0, "1-2"), CalcOption(1.0, "3-4"), CalcOption(2.0, "5-6"), CalcOption(3.0, "7-9"), CalcOption(4.0, ">=10"))),
                    CalcField("binge", "Six or more drinks on one occasion", "select", null, null, null, null, null, listOf(CalcOption(0.0, "Never"), CalcOption(1.0, "Less than monthly"), CalcOption(2.0, "Monthly"), CalcOption(3.0, "Weekly"), CalcOption(4.0, "Daily or almost daily")))
                )
            override val bands = listOf(
                CalcBand(max = 2.0, label = "Scores <3 are consistent with normal alcohol consumption.", color = "green"),
                CalcBand(min = 3.0, max = 3.0, label = "For females: score >=3 is consistent with alcohol misuse. For males: normal alcohol consumption.", color = "orange"),
                CalcBand(min = 4.0, max = 4.0, label = "For females: score >=3 is consistent with alcohol misuse. For males: score >=4 is consistent with alcohol misuse.", color = "orange"),
                CalcBand(min = 5.0, label = "Scores >=5 are consistent with alcohol misuse and possible liver damage.", color = "red"),
            )
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val frequency = inputs["frequency"] ?: 0.0
        val quantity = inputs["quantity"] ?: 0.0
        val binge = inputs["binge"] ?: 0.0
        val score = (frequency + quantity + binge).toInt()
        val onlyQuestionOne = quantity + binge == 0.0 && frequency > 0.0
        val msg = if (score < 3) "Scores <3 are consistent with normal alcohol consumption." else if (score == 3) "For females: score >=3 is consistent with alcohol misuse. For males: normal alcohol consumption." else if (score == 4) "For females: score >=3 is consistent with alcohol misuse. For males: score >=4 is consistent with alcohol misuse." else "Scores >=5 are consistent with alcohol misuse and possible liver damage."
        return CalcResult(score.toString(), "points", "$msg${if (onlyQuestionOne) " Review intake if points only come from question 1." else ""}")
            }
        },
        object : Calculator {
            override val id = "ldl_calculated"
            override val name = "LDL Calculated"
            override val category = "Endocrine / Metabolic"
            override val description = "Friedewald estimated LDL cholesterol"
            override val fields = listOf(
                    CalcField("tc", "Total cholesterol", "number", "mg/dL", 0.0, 1000.0, null, null, null),
                    CalcField("hdl", "HDL cholesterol", "number", "mg/dL", 0.0, 300.0, null, null, null),
                    CalcField("tg", "Triglycerides", "number", "mg/dL", 0.0, 1000.0, null, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val tc = inputs["tc"] ?: 0.0
        val hdl = inputs["hdl"] ?: 0.0
        val tg = inputs["tg"] ?: 0.0
        val v = tc - hdl - tg / 5.0
        return CalcResult(String.format("%.1f", v), "mg/dL", if (tg >= 400.0) "Friedewald estimate is unreliable when triglycerides are >=400 mg/dL." else "Friedewald equation.")
            }
        },
        object : Calculator {
            override val id = "free_water_deficit"
            override val name = "Free Water Deficit"
            override val category = "Endocrine / Metabolic"
            override val description = "Estimated free water deficit in hypernatremia"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 300.0, 0.1, null, null),
                    CalcField("sodium", "Current sodium", "number", "mEq/L", 100.0, 200.0, null, null, null),
                    CalcField("target", "Target sodium", "number", "mEq/L", 120.0, 160.0, null, 140.0, null),
                    CalcField("tbw", "TBW fraction", "select", null, null, null, null, null, listOf(CalcOption(0.6, "0.6 adult male / child"), CalcOption(0.5, "0.5 adult female / older male"), CalcOption(0.45, "0.45 older female")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val sodium = inputs["sodium"] ?: 0.0
        val target = inputs["target"] ?: 140.0
        val tbw = inputs["tbw"] ?: 0.6
        if (target <= 0.0) return CalcResult("N/A", "L", "Invalid target sodium")
        val v = maxOf(0.0, tbw * weight * ((sodium / target) - 1.0))
        return CalcResult(String.format("%.2f", v), "L")
            }
        },
        object : Calculator {
            override val id = "sodium_deficit"
            override val name = "Sodium Deficit"
            override val category = "Endocrine / Metabolic"
            override val description = "Estimated sodium deficit in hyponatremia"
            override val fields = listOf(
                    CalcField("weight", "Weight", "number", "kg", 1.0, 300.0, 0.1, null, null),
                    CalcField("current", "Current sodium", "number", "mEq/L", 90.0, 180.0, null, null, null),
                    CalcField("target", "Target sodium", "number", "mEq/L", 90.0, 180.0, null, 135.0, null),
                    CalcField("tbw", "TBW fraction", "select", null, null, null, null, null, listOf(CalcOption(0.6, "0.6 adult male / child"), CalcOption(0.5, "0.5 adult female / older male"), CalcOption(0.45, "0.45 older female")))
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val weight = inputs["weight"] ?: 0.0
        val current = inputs["current"] ?: 0.0
        val target = inputs["target"] ?: 135.0
        val tbw = inputs["tbw"] ?: 0.6
        val v = maxOf(0.0, (target - current) * weight * tbw)
        return CalcResult(v.roundToInt().toString(), "mEq Na")
            }
        },
        object : Calculator {
            override val id = "fib4"
            override val name = "FIB-4 Index"
            override val category = "Gastroenterology"
            override val description = "Noninvasive estimate of liver fibrosis using age, AST, ALT, and platelet count"
            override val fields = listOf(
                    CalcField("age", "Age", "number", "years", 0.0, 120.0, 1.0, null, null),
                    CalcField("ast", "AST", "number", "U/L", 1.0, 10000.0, 1.0, null, null),
                    CalcField("alt", "ALT", "number", "U/L", 1.0, 25000.0, 1.0, null, null),
                    CalcField("platelets", "Platelet count", "number", "10^3/uL", 1.0, 3200.0, 1.0, null, null)
                )
            override val bands = emptyList<CalcBand>()
            override fun compute(inputs: Map<String, Double>): CalcResult {
                val age = inputs["age"] ?: 0.0
        val ast = inputs["ast"] ?: 0.0
        val alt = inputs["alt"] ?: 0.0
        val platelets = inputs["platelets"] ?: 0.0
        if (platelets <= 0.0 || alt <= 0.0) return CalcResult("N/A", "points", "Invalid ALT or platelet count")
        val score = (age * ast) / (platelets * sqrt(alt))
        val label = if (age <= 35) "Use alternative fibrosis assessment; FIB-4 is less reliable in patients <=35 years old." else if (age < 65) (if (score < 1.3) "Advanced fibrosis excluded." else if (score <= 2.67) "Further investigation needed." else "Advanced fibrosis likely.") else (if (score < 2.0) "Advanced fibrosis excluded." else if (score <= 2.67) "Further investigation needed." else "Advanced fibrosis likely.")
        return CalcResult(String.format("%.2f", score), "points", label)
            }
        },    )

    /** Resolves legacy deep links without exposing obsolete calculator IDs. */
    fun calculatorForId(id: String): Calculator? {
        val canonicalId = if (id == "cha2ds2") "cha2ds2vasc" else id
        return allCalculators.firstOrNull { it.id == canonicalId }
    }
}
