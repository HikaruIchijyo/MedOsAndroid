package com.medos.mobile.data

/**
 * Point-based clinical scores from the desktop calculator runtime, ported so the phone/desktop app
 * exposes the same real calculators. Each field is a Yes/No or a graded choice; the score is the
 * sum of the chosen point values. No threshold is invented here — the bands are the ones shipped
 * with the runtime.
 */

/** A binary criterion. "No" contributes 0; "Yes" contributes [pts]. */
private fun yesNo(key: String, label: String, pts: Double) = CalcField(
    key, label, "",
    options = listOf(CalcOption(0.0, "No", 0.0), CalcOption(pts, if (pts > 0) "Yes (+${pts.pts()})" else "Yes (${pts.pts()})", 1.0)),
)

/** A graded criterion. Points are the option values; a unique index key keeps equal scores distinct. */
private fun choices(key: String, label: String, vararg options: Pair<Double, String>) =
    CalcField(key, label, "", options = options.mapIndexed { i, o -> CalcOption(o.first, o.second, i.toDouble()) })

private fun Double.pts(): String = if (this % 1.0 == 0.0) toLong().toString() else fmt(1)

/** Build a summing score with a band-based interpretation. */
private fun score(title: String, subtitle: String, category: CalcCategory, fields: List<CalcField>, band: (Double) -> String) =
    CalcSpec(title, subtitle, category, fields) { v, _ ->
        val total = v.values.sum()
        CalcOutput(total.pts(), "points", band(total))
    }

internal fun scoreSpecs(): List<CalcSpec> = listOf(
    // ── Cardiac ───────────────────────────────────────────────────────────────────────────────
    score("CHA₂DS₂-VASc", "AF stroke risk", CalcCategory.Cardiology,
        listOf(yesNo("chf", "CHF / LV dysfunction", 1.0), yesNo("htn", "Hypertension", 1.0),
            yesNo("age75", "Age ≥ 75", 2.0), yesNo("dm", "Diabetes mellitus", 1.0),
            yesNo("stroke", "Prior stroke / TIA", 2.0), yesNo("vasc", "Vascular disease", 1.0),
            yesNo("age65", "Age 65–74", 1.0), yesNo("female", "Female sex", 1.0))) { s ->
        when { s < 1 -> "Low — anticoagulation usually not recommended"; s < 2 -> "Intermediate — consider anticoagulation"; else -> "High — anticoagulation generally recommended" }
    },
    score("CHADS2 Score", "AF stroke risk", CalcCategory.Cardiology,
        listOf(yesNo("chf", "Congestive heart failure", 1.0), yesNo("htn", "Hypertension", 1.0),
            yesNo("age", "Age ≥ 75", 1.0), yesNo("dm", "Diabetes mellitus", 1.0),
            yesNo("stroke", "Prior stroke / TIA", 2.0))) { s ->
        when { s < 1 -> "0 — low annual stroke risk"; s < 2 -> "1 — intermediate risk"; else -> "≥2 — higher risk" }
    },
    score("HAS-BLED", "Major bleeding risk", CalcCategory.Cardiology,
        listOf(yesNo("htn", "Uncontrolled hypertension", 1.0), yesNo("renal", "Abnormal renal function", 1.0),
            yesNo("liver", "Abnormal liver function", 1.0), yesNo("stroke", "Prior stroke", 1.0),
            yesNo("bleeding", "Bleeding history or predisposition", 1.0), yesNo("inr", "Labile INR", 1.0),
            yesNo("elderly", "Age > 65", 1.0), yesNo("drugs", "Drugs predisposing to bleeding", 1.0),
            yesNo("alcohol", "Alcohol use", 1.0))) { s ->
        if (s < 3) "0–2 — lower bleeding risk" else "≥3 — high bleeding risk; review modifiable factors"
    },
    score("HEART Score", "Major adverse cardiac event risk", CalcCategory.Cardiology,
        listOf(choices("history", "History", 0.0 to "Slightly suspicious", 1.0 to "Moderately suspicious", 2.0 to "Highly suspicious"),
            choices("ecg", "ECG", 0.0 to "Normal", 1.0 to "Nonspecific repolarization disturbance", 2.0 to "Significant ST depression"),
            choices("age", "Age", 0.0 to "<45", 1.0 to "45–64", 2.0 to "≥65"),
            choices("risk", "Risk factors", 0.0 to "None", 1.0 to "1–2 risk factors", 2.0 to "≥3 or atherosclerotic disease"),
            choices("troponin", "Troponin", 0.0 to "Normal", 1.0 to "1–3× normal limit", 2.0 to ">3× normal limit"))) { s ->
        when { s < 4 -> "0–3 — low risk"; s < 7 -> "4–6 — moderate risk"; else -> "7–10 — high risk" }
    },
    score("Revised Cardiac Risk Index", "Preoperative cardiac risk estimate", CalcCategory.Cardiology,
        listOf(yesNo("surgery", "High-risk surgery", 1.0), yesNo("ihd", "Ischemic heart disease", 1.0),
            yesNo("chf", "Congestive heart failure", 1.0), yesNo("stroke", "Cerebrovascular disease", 1.0),
            yesNo("insulin", "Diabetes on insulin", 1.0), yesNo("creatinine", "Creatinine > 2 mg/dL", 1.0))) { s ->
        when { s < 1 -> "0 — lowest RCRI class"; s < 2 -> "1 — elevated risk"; else -> "≥2 — higher perioperative cardiac risk" }
    },

    // ── Critical care ─────────────────────────────────────────────────────────────────────────
    score("Revised Geneva Score", "Objective PE pretest probability", CalcCategory.CriticalCareEmergency,
        listOf(yesNo("age65", "Age > 65", 1.0), yesNo("prior", "Previous DVT or PE", 3.0),
            yesNo("surgery", "Surgery / fracture within 1 month", 2.0), yesNo("cancer", "Active malignancy", 2.0),
            yesNo("leg_pain", "Unilateral lower limb pain", 3.0), yesNo("hemoptysis", "Hemoptysis", 2.0),
            choices("heart_rate", "Heart rate", 0.0 to "<75", 3.0 to "75–94", 5.0 to "≥95"),
            yesNo("edema", "Pain on palpation and unilateral edema", 4.0))) { s ->
        when { s < 4 -> "Low PE probability"; s < 11 -> "Intermediate PE probability"; else -> "High PE probability" }
    },
    score("qSOFA", "Quick sepsis-associated organ dysfunction screen", CalcCategory.CriticalCareEmergency,
        listOf(yesNo("rr", "Respiratory rate ≥ 22/min", 1.0), yesNo("mental", "Altered mentation", 1.0),
            yesNo("sbp", "Systolic BP ≤ 100 mmHg", 1.0))) { s ->
        if (s < 2) "0–1 — lower qSOFA risk" else "≥2 — higher risk; evaluate for sepsis / organ dysfunction"
    },
    score("SIRS Criteria", "Systemic inflammatory response screen", CalcCategory.CriticalCareEmergency,
        listOf(yesNo("temp", "Temp > 38 °C or < 36 °C", 1.0), yesNo("hr", "Heart rate > 90/min", 1.0),
            yesNo("resp", "RR > 20/min or PaCO₂ < 32", 1.0),
            yesNo("wbc", "WBC > 12k, <4k, or bands > 10%", 1.0))) { s ->
        if (s < 2) "0–1 — SIRS not met" else "≥2 — SIRS met"
    },
    score("Centor / McIsaac Score", "Strep pharyngitis prediction score", CalcCategory.InfectiousDisease,
        listOf(yesNo("fever", "Fever history or temp > 38 °C", 1.0), yesNo("cough", "Absence of cough", 1.0),
            yesNo("nodes", "Tender anterior cervical adenopathy", 1.0),
            yesNo("exudate", "Tonsillar swelling or exudate", 1.0),
            choices("age", "Age adjustment", 1.0 to "3–14 years", 0.0 to "15–44 years", -1.0 to "≥45 years"))) { s ->
        when { s < 2 -> "Low probability"; s < 4 -> "Intermediate probability"; else -> "Higher probability" }
    },
    score("STOP-BANG", "Obstructive sleep apnea screening score", CalcCategory.Pulmonology,
        listOf(yesNo("snore", "Snoring", 1.0), yesNo("tired", "Tired / daytime sleepiness", 1.0),
            yesNo("observed", "Observed apnea", 1.0), yesNo("pressure", "Hypertension", 1.0),
            yesNo("bmi", "BMI > 35", 1.0), yesNo("age", "Age > 50", 1.0),
            yesNo("neck", "Neck circumference > 40 cm", 1.0), yesNo("sex", "Male sex", 1.0))) { s ->
        when { s < 3 -> "0–2 — low OSA risk"; s < 5 -> "3–4 — intermediate OSA risk"; else -> "5–8 — high OSA risk" }
    },
    score("Glasgow Coma Scale", "Eye + Verbal + Motor", CalcCategory.Neurology,
        listOf(choices("eye", "Eye opening", 4.0 to "Spontaneous", 3.0 to "To voice", 2.0 to "To pain", 1.0 to "None"),
            choices("verbal", "Verbal response", 5.0 to "Oriented", 4.0 to "Confused", 3.0 to "Words", 2.0 to "Sounds", 1.0 to "None"),
            choices("motor", "Motor response", 6.0 to "Obeys", 5.0 to "Localizes", 4.0 to "Withdraws", 3.0 to "Flexion", 2.0 to "Extension", 1.0 to "None"))) { s ->
        when { s >= 13 -> "Mild impairment"; s >= 9 -> "Moderate impairment"; else -> "Severe impairment — consider airway protection if ≤8" }
    },
    score("NIH Stroke Scale", "Acute stroke severity", CalcCategory.Neurology,
        listOf(
            choices("loc", "1a. Level of consciousness", 0.0 to "Alert", 1.0 to "Not alert, arousable", 2.0 to "Repeated stimulation", 3.0 to "Coma / unresponsive"),
            choices("loc_questions", "1b. LOC questions", 0.0 to "Both correct", 1.0 to "One correct", 2.0 to "Neither correct"),
            choices("loc_commands", "1c. LOC commands", 0.0 to "Both correct", 1.0 to "One correct", 2.0 to "Neither correct"),
            choices("gaze", "2. Best gaze", 0.0 to "Normal", 1.0 to "Partial gaze palsy", 2.0 to "Forced deviation"),
            choices("visual", "3. Visual fields", 0.0 to "No visual loss", 1.0 to "Partial hemianopia", 2.0 to "Complete hemianopia", 3.0 to "Bilateral hemianopia / blindness"),
            choices("facial", "4. Facial palsy", 0.0 to "Normal", 1.0 to "Minor", 2.0 to "Partial", 3.0 to "Complete"),
            choices("arm_left", "5a. Motor arm — left", 0.0 to "No drift", 1.0 to "Drift", 2.0 to "Some effort against gravity", 3.0 to "No effort against gravity", 4.0 to "No movement"),
            choices("arm_right", "5b. Motor arm — right", 0.0 to "No drift", 1.0 to "Drift", 2.0 to "Some effort against gravity", 3.0 to "No effort against gravity", 4.0 to "No movement"),
            choices("leg_left", "6a. Motor leg — left", 0.0 to "No drift", 1.0 to "Drift", 2.0 to "Some effort against gravity", 3.0 to "No effort against gravity", 4.0 to "No movement"),
            choices("leg_right", "6b. Motor leg — right", 0.0 to "No drift", 1.0 to "Drift", 2.0 to "Some effort against gravity", 3.0 to "No effort against gravity", 4.0 to "No movement"),
            choices("ataxia", "7. Limb ataxia", 0.0 to "Absent", 1.0 to "One limb", 2.0 to "Two limbs"),
            choices("sensory", "8. Sensory", 0.0 to "Normal", 1.0 to "Mild-to-moderate loss", 2.0 to "Severe-to-total loss"),
            choices("language", "9. Best language", 0.0 to "No aphasia", 1.0 to "Mild-to-moderate aphasia", 2.0 to "Severe aphasia", 3.0 to "Mute / global aphasia"),
            choices("dysarthria", "10. Dysarthria", 0.0 to "Normal", 1.0 to "Mild-to-moderate", 2.0 to "Severe"),
            choices("extinction", "11. Extinction / inattention", 0.0 to "None", 1.0 to "Partial inattention", 2.0 to "Profound hemi-inattention"),
        )) { s ->
        when {
            s < 1 -> "0 — no stroke symptoms"
            s < 5 -> "1–4 — minor stroke"
            s < 16 -> "5–15 — moderate stroke"
            s < 21 -> "16–20 — moderate to severe stroke"
            else -> "21–42 — severe stroke"
        }
    },
    score("Wells Score (DVT)", "DVT pre-test probability", CalcCategory.CriticalCareEmergency,
        listOf(yesNo("cancer", "Active cancer", 1.0), yesNo("paralysis", "Paralysis / cast", 1.0),
            yesNo("bedridden", "Bedridden or surgery", 1.0), yesNo("tenderness", "Deep vein tenderness", 1.0),
            yesNo("swelling", "Entire leg swollen", 1.0), yesNo("calf", "Calf swelling > 3 cm", 1.0),
            yesNo("pitting", "Pitting edema", 1.0), yesNo("collateral", "Collateral veins", 1.0),
            yesNo("alt_dx", "Alternative diagnosis as likely", -2.0))) { s ->
        when { s < 1 -> "Low probability"; s < 3 -> "Moderate probability"; else -> "High probability" }
    },
    score("Wells Score (PE)", "PE pre-test probability", CalcCategory.CriticalCareEmergency,
        listOf(yesNo("dvt_sx", "Clinical signs of DVT", 3.0), yesNo("alt_dx", "PE more likely", 3.0),
            yesNo("hr100", "HR > 100", 1.5), yesNo("immob", "Immobilization / surgery", 1.5),
            yesNo("prev_dvt", "Previous DVT / PE", 1.5), yesNo("haemop", "Hemoptysis", 1.0),
            yesNo("cancer", "Active malignancy", 1.0))) { s ->
        when { s < 2 -> "Low probability"; s < 6 -> "Moderate probability"; else -> "High probability" }
    },
    score("CURB-65", "Pneumonia severity", CalcCategory.Pulmonology,
        listOf(yesNo("confusion", "Confusion", 1.0), yesNo("bun", "BUN > 19", 1.0),
            yesNo("rr", "RR ≥ 30", 1.0), yesNo("bp", "Low BP", 1.0), yesNo("age65", "Age ≥ 65", 1.0))) { s ->
        when {
            s < 1 -> "Low severity — outpatient treatment often appropriate"
            s < 3 -> "Moderate severity — consider hospital assessment"
            else -> "Severe pneumonia — consider ICU / urgent care"
        }
    },
    score("SOFA Score", "Sequential organ failure", CalcCategory.CriticalCareEmergency,
        listOf(choices("pf", "PaO₂ / FiO₂", 0.0 to "≥400", 1.0 to "300–399", 2.0 to "200–299", 3.0 to "100–199", 4.0 to "<100"),
            choices("plt", "Platelets", 0.0 to "≥150", 1.0 to "100–149", 2.0 to "50–99", 3.0 to "20–49", 4.0 to "<20"),
            choices("bil", "Bilirubin", 0.0 to "<1.2", 1.0 to "1.2–1.9", 2.0 to "2–5.9", 3.0 to "6–11.9", 4.0 to "≥12"),
            choices("cv", "Cardiovascular", 0.0 to "MAP ≥70", 1.0 to "MAP <70", 2.0 to "Low pressor", 3.0 to "Moderate pressor", 4.0 to "High pressor"),
            choices("gcs", "GCS", 0.0 to "15", 1.0 to "13–14", 2.0 to "10–12", 3.0 to "6–9", 4.0 to "<6"),
            choices("cr", "Creatinine", 0.0 to "<1.2", 1.0 to "1.2–1.9", 2.0 to "2–3.4", 3.0 to "3.5–4.9", 4.0 to ">5"))) { s ->
        when { s < 7 -> "Lower organ failure burden"; s < 11 -> "Moderate organ failure burden"; else -> "High organ failure burden / mortality risk" }
    },
    score("APGAR Score", "Neonatal wellbeing", CalcCategory.ObstetricsNeonatology,
        listOf(choices("activity", "Activity", 0.0 to "Absent", 1.0 to "Some flexion", 2.0 to "Active"),
            choices("pulse", "Pulse", 0.0 to "Absent", 1.0 to "<100", 2.0 to "≥100"),
            choices("grimace", "Grimace", 0.0 to "None", 1.0 to "Grimace", 2.0 to "Cry"),
            choices("appearance", "Color", 0.0 to "Blue / pale", 1.0 to "Blue extremities", 2.0 to "Pink"),
            choices("respiration", "Respiration", 0.0 to "Absent", 1.0 to "Weak", 2.0 to "Strong cry"))) { s ->
        when { s >= 7 -> "Normal transition"; s >= 4 -> "Moderate concern — stimulate / support"; else -> "Severely depressed — resuscitation likely needed" }
    },
    CalcSpec("NEWS2 Score", "Clinical deterioration", CalcCategory.CriticalCareEmergency,
        listOf(choices("rr", "Resp rate", 3.0 to "≤8", 1.0 to "9–11", 0.0 to "12–20", 2.0 to "21–24", 3.0 to "≥25"),
            choices("failure", "Hypercapnic respiratory failure", 0.0 to "No", 1.0 to "Yes"),
            choices("spo2", "SpO2 scale 1", 3.0 to "≤91", 2.0 to "92–93", 1.0 to "94–95", 0.0 to "≥96"),
            choices("spo2_scale2", "SpO2 scale 2", 3.0 to "≤83", 2.0 to "84–85", 1.0 to "86–87", 0.0 to "88–92 or ≥93 on room air",
                1.0 to "93–94 on O₂", 2.0 to "95–96 on O₂", 3.0 to "≥97 on O₂"),
            choices("oxygen", "Room air or supplemental O₂", 0.0 to "Room air", 2.0 to "Supplemental O₂"),
            choices("sbp", "SBP", 3.0 to "≤90", 2.0 to "91–100", 1.0 to "101–110", 0.0 to "111–219", 3.0 to "≥220"),
            choices("pulse", "Pulse", 3.0 to "≤40", 1.0 to "41–50", 0.0 to "51–90", 1.0 to "91–110", 2.0 to "111–130", 3.0 to "≥131"),
            choices("temp", "Temp", 3.0 to "≤35", 1.0 to "35.1–36", 0.0 to "36.1–38", 1.0 to "38.1–39", 2.0 to "≥39.1"),
            choices("acvpu", "ACVPU", 0.0 to "Alert", 3.0 to "Confusion / V / P / U"))) { v, _ ->
        // Exactly one SpO2 scale applies: scale 2 only when hypercapnic respiratory failure is present.
        val scale2 = v["failure"]!! != 0.0
        val s = v["rr"]!! + (if (scale2) v["spo2_scale2"]!! else v["spo2"]!!) +
            v["oxygen"]!! + v["sbp"]!! + v["pulse"]!! + v["temp"]!! + v["acvpu"]!!
        CalcOutput(s.pts(), "points", (if (scale2) "Using SpO2 scale 2 · " else "Using SpO2 scale 1 · ") + when {
            s < 1 -> "low risk — routine observations"
            s < 5 -> "low-medium risk — increase observation frequency"
            s < 7 -> "medium risk — urgent clinical review"
            else -> "high risk — emergency response"
        })
    },
    CalcSpec("APACHE II Score", "Critical illness severity score", CalcCategory.CriticalCareEmergency,
        listOf(
            choices("organ_insufficiency", "Severe organ failure or immunocompromise", 0.0 to "No", 1.0 to "Yes"),
            choices("surgery", "Type of surgery", 0.0 to "Emergency", 1.0 to "Elective", 2.0 to "Nonoperative"),
            CalcField("age", "Age", "60"), CalcField("temperature", "Temperature (°C)", "37"),
            CalcField("map", "Mean arterial pressure (mmHg)", "90"), CalcField("ph", "Arterial pH", "7.40"),
            CalcField("heart_rate", "Heart rate (bpm)", "80"), CalcField("respiratory_rate", "Respiratory rate (/min)", "16"),
            CalcField("sodium", "Sodium (mEq/L)", "140"), CalcField("potassium", "Potassium (mEq/L)", "4.0"),
            CalcField("creatinine", "Creatinine (mg/dL)", "1.0"),
            choices("acute_renal_failure", "Acute renal failure", 0.0 to "No", 1.0 to "Yes"),
            CalcField("hematocrit", "Hematocrit (%)", "40"), CalcField("wbc", "White blood cell count (10³/µL)", "8"),
            CalcField("gcs", "Glasgow Coma Scale", "15"),
            choices("fio2", "FiO₂", 0.0 to "<50% or non-intubated", 1.0 to "≥50%"),
            choices("pao2", "PaO₂ if FiO₂ <50%", 0.0 to ">70", 1.0 to "61–70", 3.0 to "55–60", 4.0 to "<55"),
            choices("aa_grad", "A–a gradient if FiO₂ ≥50%", 0.0 to "<200", 2.0 to "200–349", 3.0 to "350–499", 4.0 to ">499"),
        )) { v, _ ->
        fun pts(x: Double, vararg bands: Pair<Double, Double>) = bands.firstOrNull { x >= it.first }?.second ?: bands.last().second
        val temp = pts(v["temperature"]!!, 41.0 to 4.0, 39.0 to 3.0, 38.5 to 1.0, 36.0 to 0.0, 34.0 to 1.0, 32.0 to 2.0, 30.0 to 3.0, Double.NEGATIVE_INFINITY to 4.0)
        val map = pts(v["map"]!!, 160.0 to 4.0, 130.0 to 3.0, 110.0 to 2.0, 70.0 to 0.0, 50.0 to 2.0, Double.NEGATIVE_INFINITY to 4.0)
        val ph = pts(v["ph"]!!, 7.7 to 4.0, 7.6 to 3.0, 7.5 to 1.0, 7.33 to 0.0, 7.25 to 2.0, 7.15 to 3.0, Double.NEGATIVE_INFINITY to 4.0)
        val hr = pts(v["heart_rate"]!!, 180.0 to 4.0, 140.0 to 3.0, 110.0 to 2.0, 70.0 to 0.0, 55.0 to 2.0, 40.0 to 3.0, Double.NEGATIVE_INFINITY to 4.0)
        val rr = pts(v["respiratory_rate"]!!, 50.0 to 4.0, 35.0 to 3.0, 25.0 to 1.0, 12.0 to 0.0, 10.0 to 1.0, 6.0 to 2.0, Double.NEGATIVE_INFINITY to 4.0)
        val na = pts(v["sodium"]!!, 180.0 to 4.0, 160.0 to 3.0, 155.0 to 2.0, 150.0 to 1.0, 130.0 to 0.0, 120.0 to 2.0, 111.0 to 3.0, Double.NEGATIVE_INFINITY to 4.0)
        val k = pts(v["potassium"]!!, 7.0 to 4.0, 6.0 to 3.0, 5.5 to 1.0, 3.5 to 0.0, 3.0 to 1.0, 2.5 to 2.0, Double.NEGATIVE_INFINITY to 4.0)
        val cr = pts(v["creatinine"]!!, 3.5 to 4.0, 2.0 to 3.0, 1.5 to 2.0, 0.6 to 0.0, Double.NEGATIVE_INFINITY to 2.0)
        val crFinal = if (v["acute_renal_failure"] == 1.0 && v["creatinine"]!! >= 1.5) cr * 2 else cr
        val hct = pts(v["hematocrit"]!!, 60.0 to 4.0, 50.0 to 2.0, 46.0 to 1.0, 30.0 to 0.0, 20.0 to 2.0, Double.NEGATIVE_INFINITY to 4.0)
        val wbc = pts(v["wbc"]!!, 40.0 to 4.0, 20.0 to 2.0, 15.0 to 1.0, 3.0 to 0.0, 1.0 to 2.0, Double.NEGATIVE_INFINITY to 4.0)
        val agePts = pts(v["age"]!!, 75.0 to 6.0, 65.0 to 5.0, 55.0 to 3.0, 45.0 to 2.0, Double.NEGATIVE_INFINITY to 0.0)
        val chronic = if (v["organ_insufficiency"] == 1.0) (if (v["surgery"] == 1.0) 2.0 else 5.0) else 0.0
        val oxygen = if (v["fio2"] == 0.0) v["pao2"]!! else v["aa_grad"]!!
        val total = temp + map + ph + hr + rr + na + k + crFinal + hct + wbc +
            maxOf(0.0, 15 - v["gcs"]!!) + agePts + chronic + oxygen
        CalcOutput(total.pts(), "points", "Physiology ${(total - agePts - chronic).pts()} · age ${agePts.pts()} · chronic health ${chronic.pts()} · " + when {
            total < 10 -> "lower APACHE II severity"
            total < 20 -> "moderate APACHE II severity"
            total < 30 -> "high APACHE II severity"
            else -> "very high APACHE II severity"
        })
    },

    // ── Hepatology ─────────────────────────────────────────────────────────────────────────────
    score("BISAP Score", "Early pancreatitis mortality risk score", CalcCategory.GastroHepatology,
        listOf(yesNo("bun", "BUN > 25 mg/dL", 1.0), yesNo("mental", "Impaired mental status", 1.0),
            yesNo("sirs", "SIRS present", 1.0), yesNo("age", "Age > 60", 1.0),
            yesNo("effusion", "Pleural effusion", 1.0))) { s ->
        if (s < 3) "0–2 — lower mortality risk" else "≥3 — higher mortality risk"
    },
    score("Child-Pugh Score", "Liver disease severity", CalcCategory.GastroHepatology,
        listOf(choices("bilirubin", "Bilirubin", 1.0 to "<2", 2.0 to "2–3", 3.0 to ">3"),
            choices("albumin", "Albumin", 1.0 to ">3.5", 2.0 to "2.8–3.5", 3.0 to "<2.8"),
            choices("pt_inr", "INR", 1.0 to "<1.7", 2.0 to "1.7–2.3", 3.0 to ">2.3"),
            choices("ascites", "Ascites", 1.0 to "None", 2.0 to "Mild", 3.0 to "Severe"),
            choices("encephalopathy", "Encephalopathy", 1.0 to "None", 2.0 to "Grade I–II", 3.0 to "Grade III–IV"))) { s ->
        when { s < 7 -> "Class A — well compensated"; s < 10 -> "Class B — significant dysfunction"; else -> "Class C — decompensated disease" }
    },
    // Published Glasgow-Blatchford components. Haemoglobin bands are sex-specific, so the score is
    // built explicitly rather than by the plain summing helper; the sex field itself carries 0.
    CalcSpec("Glasgow-Blatchford Score", "Upper GI bleeding · need for intervention", CalcCategory.GastroHepatology,
        listOf(
            choices("bun", "Blood urea", 0.0 to "<6.5 mmol/L (<18.2 mg/dL)", 2.0 to "6.5–7.9 (18.2–22.4)",
                3.0 to "8.0–9.9 (22.4–28.0)", 4.0 to "10.0–17.9 (28.0–50.4)", 6.0 to "≥18.0 (≥50.4)"),
            choices("sex", "Sex (haemoglobin bands)", 0.0 to "Female", 1.0 to "Male"),
            CalcField("hb", "Haemoglobin (g/L)", "130"),
            choices("sbp", "Systolic BP", 0.0 to "≥100 mmHg", 1.0 to "90–99 mmHg", 2.0 to "<90 mmHg"),
            choices("pulse", "Pulse", 0.0 to "≤100/min", 1.0 to ">100/min"),
            choices("presentation", "Presentation", 0.0 to "Haematemesis / none", 1.0 to "Melaena", 2.0 to "Syncope"),
            yesNo("liver", "Liver failure / hepatic disease", 2.0),
            yesNo("heart", "Heart failure", 2.0),
        )) { v, _ ->
        val hb = v["hb"]!!
        val hbPts = when {
            v["sex"] == 1.0 -> when { hb >= 130 -> 0.0; hb >= 120 -> 1.0; hb >= 100 -> 3.0; else -> 6.0 }
            else -> when { hb >= 120 -> 0.0; hb >= 110 -> 1.0; hb >= 90 -> 3.0; else -> 6.0 }
        }
        val total = hbPts + v["bun"]!! + v["sbp"]!! + v["pulse"]!! + v["presentation"]!! +
            v["liver"]!! + v["heart"]!!
        CalcOutput(total.pts(), "points", when {
            total <= 0 -> "0 — lowest published GBS band"
            total < 6 -> "1–5 — published intermediate band"
            else -> "≥6 — published higher band"
        })
    },

    // ── Toxicology ──────────────────────────────────────────────────────────────────────────────
    score("CAGE Questions", "Alcohol use disorder screening questions", CalcCategory.Toxicology,
        listOf(yesNo("cut", "Need to Cut down", 1.0), yesNo("annoyed", "Annoyed by criticism", 1.0),
            yesNo("guilty", "Guilty about drinking", 1.0), yesNo("eye", "Eye-opener drink", 1.0))) { s ->
        if (s < 2) "0–1 — screen negative" else "≥2 — screen positive"
    },
    CalcSpec("AUDIT-C", "Brief alcohol use screen", CalcCategory.Toxicology,
        listOf(choices("frequency", "How often drink alcohol", 0.0 to "Never", 1.0 to "Monthly or less", 2.0 to "2–4 times/month", 3.0 to "2–3 times/week", 4.0 to "≥4 times/week"),
            choices("quantity", "Typical drinks per drinking day", 0.0 to "1–2", 1.0 to "3–4", 2.0 to "5–6", 3.0 to "7–9", 4.0 to "≥10"),
            choices("binge", "Six or more drinks on one occasion", 0.0 to "Never", 1.0 to "Less than monthly", 2.0 to "Monthly", 3.0 to "Weekly", 4.0 to "Daily or almost daily"))) { v, _ ->
        val s = v["frequency"]!! + v["quantity"]!! + v["binge"]!!
        val msg = when {
            s < 3 -> "Normal alcohol consumption"
            s == 3.0 -> "Alcohol misuse for females only"
            s == 4.0 -> "Alcohol misuse"
            else -> "Alcohol misuse and possible liver damage"
        }
        val extra = if (v["quantity"]!! + v["binge"]!! == 0.0 && v["frequency"]!! > 0)
            "; review intake if points only come from question 1" else ""
        CalcOutput(s.pts(), "points", msg + extra)
    },

    // ── Hematology / Body metrics ──────────────────────────────────────────────────────────────
    score("4T Score", "Pretest probability of heparin-induced thrombocytopenia", CalcCategory.HematologyCoagulation,
        listOf(choices("thrombocytopenia", "Thrombocytopenia", 0.0 to "Platelet fall <30% or nadir <10", 1.0 to "Fall 30–50% or nadir 10–19", 2.0 to "Fall >50% and nadir ≥20"),
            choices("timing", "Timing of platelet fall", 0.0 to "<4 days without recent heparin", 1.0 to "Unclear or >10 days", 2.0 to "Days 5–10 or ≤1 day with recent exposure"),
            choices("thrombosis", "Thrombosis or sequelae", 0.0 to "None", 1.0 to "Progressive / recurrent thrombosis or skin lesions", 2.0 to "New thrombosis, skin necrosis, or acute systemic reaction"),
            choices("other", "Other causes of thrombocytopenia", 0.0 to "Definite other cause", 1.0 to "Possible other cause", 2.0 to "No apparent other cause"))) { s ->
        when { s < 4 -> "Low probability of HIT"; s < 6 -> "Intermediate probability of HIT"; else -> "High probability of HIT" }
    },
    score("Fracture Index without known BMD", "Estimates fracture risk when BMD is unavailable", CalcCategory.OrthopedicsBone,
        listOf(choices("age", "Age", 0.0 to "<65", 1.0 to "65–69", 2.0 to "70–74", 3.0 to "75–79", 4.0 to "≥80"),
            yesNo("prior", "Prior fracture after age 50", 1.0), yesNo("mother", "Maternal hip fracture", 1.0),
            yesNo("weight", "Weight < 57 kg", 1.0), yesNo("smoker", "Current smoker", 1.0),
            yesNo("arms", "Needs arms to rise from chair", 1.0))) { s ->
        when { s < 2 -> "Lower fracture risk"; s < 4 -> "Intermediate fracture risk"; else -> "Higher fracture risk" }
    },
)
