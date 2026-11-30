package com.example.myapplication.data

/**
 * MedOS ACLS — reference panels (phone port of lib/acls/reference.ts).
 * 2025 AHA Guidelines wording.
 */

enum class CauseGroup { H, T }

data class ReversibleCause(
    val id: String,
    val label: String,
    val group: CauseGroup,
    val hint: String,
    val action: String,
    /** Shown only for the pediatric algorithm (peds H's include hypoglycemia). */
    val pediatricOnly: Boolean = false,
)

object AclsReference {
    val REVERSIBLE_CAUSES: List<ReversibleCause> = listOf(
        ReversibleCause("hypovolemia", "Hypovolemia", CauseGroup.H,
            "Flat neck veins, rapid narrow-complex PEA, hemorrhage history",
            "Rapid crystalloid bolus; control bleeding; blood products for hemorrhage"),
        ReversibleCause("hypoxia", "Hypoxia", CauseGroup.H,
            "Airway problem, cyanosis, bradycardic arrest",
            "Confirm airway, 100% O₂, effective ventilation, check ETT position"),
        ReversibleCause("hydrogen", "Hydrogen ion (acidosis)", CauseGroup.H,
            "Prolonged downtime, DKA, renal failure, salicylates",
            "Effective CPR + ventilation; consider bicarbonate for severe documented acidosis"),
        ReversibleCause("hypokalemia", "Hypo-/Hyperkalemia", CauseGroup.H,
            "Renal failure, dialysis, wide QRS/peaked T (hyper); U waves (hypo)",
            "HyperK: calcium chloride/gluconate + insulin/dextrose + bicarb. HypoK: K⁺ + Mg²⁺ replacement"),
        ReversibleCause("hypoglycemia", "Hypoglycemia", CauseGroup.H,
            "Infants/children, insulin-treated adults, sepsis, liver disease, toxic ingestion — check glucose early",
            "Dextrose IV/IO (adult 25 g D50; child D10 5 mL/kg); recheck glucose"),
        ReversibleCause("hypothermia", "Hypothermia", CauseGroup.H,
            "Exposure, drowning, core temp < 35 °C",
            "Active internal rewarming; continue resuscitation until warm (≥ 32 °C)"),
        ReversibleCause("tension", "Tension pneumothorax", CauseGroup.T,
            "Trauma, ventilated patient, unilateral silent chest, tracheal deviation",
            "Immediate needle decompression (2nd ICS midclavicular or 4th/5th ICS anterior axillary) → finger/tube thoracostomy"),
        ReversibleCause("tamponade", "Tamponade (cardiac)", CauseGroup.T,
            "Distended neck veins, narrow-complex PEA, dialysis/malignancy/trauma",
            "POCUS to confirm; emergency pericardiocentesis"),
        ReversibleCause("toxins", "Toxins", CauseGroup.T,
            "Overdose history, wide QRS (TCA), bradycardia (BB/CCB), opioids",
            "Antidote: naloxone (opioid), bicarb (TCA), lipid emulsion (local anesthetic), glucagon/Ca²⁺ (BB/CCB)"),
        ReversibleCause("thrombosis-pulm", "Thrombosis — pulmonary", CauseGroup.T,
            "Sudden arrest with hypoxia, immobilization, RV strain on POCUS",
            "Consider thrombolysis during CPR; prolonged CPR (60–90 min) after lytics"),
        ReversibleCause("thrombosis-cor", "Thrombosis — coronary", CauseGroup.T,
            "Preceding chest pain, known CAD, VF arrest",
            "Post-ROSC 12-lead; emergent coronary angiography; consider ECPR"),
    )

    data class RefRow(val head: String? = null, val text: String)
    data class RefSection(val id: String, val title: String, val rows: List<RefRow>)

    val REFERENCE_SECTIONS: List<RefSection> = listOf(
        RefSection("cpr-quality", "High-Quality CPR", listOf(
            RefRow(text = "Push hard — at least 2 in (5 cm), no more than 2.4 in (6 cm)"),
            RefRow(text = "Push fast — 100–120/min; allow complete chest recoil"),
            RefRow(text = "Minimize interruptions — chest-compression fraction > 80%; pauses < 10 s"),
            RefRow(text = "Avoid excessive ventilation"),
            RefRow(text = "Change compressor every 2 minutes, or sooner if fatigued"),
            RefRow(text = "No advanced airway → 30:2 compression-ventilation ratio"),
            RefRow(text = "Advanced airway → 1 breath every 6 s (10/min) with continuous compressions"),
            RefRow(head = "Capnography", text = "Continuous waveform ETCO₂ — if < 10 mm Hg or falling, improve compressions; abrupt sustained rise ≥ 40 suggests ROSC"),
            RefRow(head = "Feedback", text = "Use audiovisual CPR feedback devices where available (2025: recommended to optimize quality)"),
        )),
        RefSection("shock-energy", "Shock Energy for Defibrillation", listOf(
            RefRow(head = "Biphasic", text = "Manufacturer recommendation (e.g. initial 120–200 J); if unknown, use maximum available. Second and subsequent doses equivalent or higher."),
            RefRow(head = "Monophasic", text = "360 J"),
            RefRow(head = "Refractory VF (2025)", text = "Change pad vector (anterior-posterior) or double sequential external defibrillation (DSED) may be considered where equipment and training allow"),
        )),
        RefSection("drugs", "Drug Therapy — Cardiac Arrest", listOf(
            RefRow(head = "Epinephrine IV/IO", text = "1 mg every 3–5 minutes. Nonshockable rhythm: give as soon as feasible. Flush 20 mL after each peripheral dose."),
            RefRow(head = "Amiodarone IV/IO", text = "First dose 300 mg bolus · second dose 150 mg. For shock-refractory VF/pVT."),
            RefRow(head = "Lidocaine IV/IO", text = "First dose 1–1.5 mg/kg · second dose 0.5–0.75 mg/kg (max cumulative 3 mg/kg). Alternative to amiodarone."),
            RefRow(head = "Magnesium IV/IO", text = "1–2 g for torsades de pointes with long QT — not routine in arrest."),
            RefRow(head = "Not routine", text = "Calcium, sodium bicarbonate, and vasopressin are NOT recommended routinely — reserve for specific indications (hyperK, TCA overdose, etc.)"),
        )),
        RefSection("airway", "Advanced Airway", listOf(
            RefRow(text = "Endotracheal intubation or supraglottic airway — by experienced providers, minimizing compression pauses"),
            RefRow(text = "Waveform capnography to confirm and monitor tube placement"),
            RefRow(text = "Once placed: 1 breath every 6 seconds (10/min) with continuous chest compressions"),
            RefRow(text = "Bag-mask ventilation is an acceptable alternative during short resuscitations"),
        )),
        RefSection("rosc", "Return of Spontaneous Circulation", listOf(
            RefRow(text = "Pulse and blood pressure"),
            RefRow(text = "Abrupt sustained increase in ETCO₂ (typically ≥ 40 mm Hg)"),
            RefRow(text = "Spontaneous arterial pressure waves with intra-arterial monitoring"),
        )),
        RefSection("peds-cpr", "High-Quality CPR — Pediatric", listOf(
            RefRow(text = "Push hard — at least ⅓ of the AP chest diameter"),
            RefRow(text = "Push fast — 100–120/min; allow complete chest recoil"),
            RefRow(text = "Minimize interruptions; change compressor every 2 min or sooner if fatigued"),
            RefRow(head = "Ratios (no advanced airway)", text = "15:2 with 2 rescuers (prepuberty) · 30:2 with 2 rescuers (postpuberty onset) · 30:2 with 1 rescuer (any age)"),
            RefRow(head = "Advanced airway", text = "Continuous compressions; give a breath every 2–3 seconds (20–30/min)"),
            RefRow(head = "Monitoring", text = "ETCO₂ and, when available, invasive diastolic blood pressure"),
        )),
        RefSection("peds-shock", "Shock Energy — Pediatric", listOf(
            RefRow(head = "First shock", text = "2 J/kg"),
            RefRow(head = "Second shock", text = "4 J/kg"),
            RefRow(head = "Subsequent", text = "≥ 4 J/kg — maximum 10 J/kg or adult dose"),
        )),
        RefSection("peds-drugs", "Drug Therapy — Pediatric Arrest", listOf(
            RefRow(head = "Epinephrine IV/IO", text = "0.01 mg/kg (0.1 mg/mL concentration), max single dose 1 mg. Every 3–5 minutes."),
            RefRow(head = "Amiodarone IV/IO", text = "5 mg/kg bolus (max 300 mg). May repeat up to 3 total doses (max 150 mg subsequent)."),
            RefRow(head = "Lidocaine IV/IO", text = "1 mg/kg — alternative to amiodarone."),
        )),
        RefSection("cardioversion", "Synchronized Cardioversion — Energy", listOf(
            RefRow(head = "2025 energy", text = "Use the device's recommended energy level to maximize first-shock success; if unknown, use the maximum setting."),
            RefRow(head = "Classic initial doses", text = "Narrow regular 50–100 J · narrow irregular 120–200 J biphasic (200 J monophasic) · wide regular 100 J · wide irregular — defibrillation dose (unsynchronized)"),
            RefRow(head = "Adenosine", text = "6 mg rapid IV push + NS flush → second dose 12 mg (regular rhythms only)"),
        )),
    )

    fun sectionsFor(algoId: String): List<RefSection> {
        val ids = when (algoId) {
            "cardiac-arrest" -> setOf("cpr-quality", "shock-energy", "drugs", "airway", "rosc")
            "pediatric-cardiac-arrest" -> setOf("peds-cpr", "peds-shock", "peds-drugs", "rosc")
            "bradycardia" -> setOf("drugs", "rosc")
            "tachycardia" -> setOf("cardioversion", "drugs")
            "post-arrest" -> setOf("rosc", "cpr-quality")
            else -> emptySet()
        }
        return REFERENCE_SECTIONS.filter { it.id in ids }
    }
}
