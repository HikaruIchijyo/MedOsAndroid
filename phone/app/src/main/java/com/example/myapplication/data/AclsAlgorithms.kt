package com.example.myapplication.data

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.ui.graphics.Color

/**
 * MedOS ACLS — algorithm content (phone port of lib/acls/algorithms.ts).
 *
 * Node graphs follow the 2025 AHA Guidelines for CPR and ECC (current
 * standard through 2026). Wording is guideline-standard phrasing; step
 * numbers mirror the printed AHA charts so the walk view and the map view
 * stay cross-referenced.
 *
 * NOT a medical device — a reference / training aid for trained providers.
 */
object AclsAlgorithms {

    /* Shared med chips ------------------------------------------------ */

    private val EPI = MedDose(
        name = "Epinephrine",
        dose = "1 mg IV/IO — repeat every 3–5 min",
        counter = CounterKey.EPI,
        detail = "1 mg (10 mL of 0.1 mg/mL) IV/IO push, flush with 20 mL. Repeat every 3–5 minutes. " +
            "For nonshockable rhythms give as soon as feasible — earlier epinephrine in asystole/PEA " +
            "is associated with improved ROSC and survival. Follow each peripheral dose with a fluid flush and elevate the limb.",
    )

    private val AMIO = MedDose(
        name = "Amiodarone",
        dose = "300 mg IV/IO bolus → 2nd dose 150 mg",
        counter = CounterKey.AMIO,
        detail = "First dose 300 mg IV/IO bolus (diluted in 20–30 mL D5W). Second dose 150 mg after 3–5 min if VF/pVT persists. " +
            "For shock-refractory VF/pVT after the 3rd shock. Do not combine with lidocaine — choose one agent.",
    )

    private val LIDO = MedDose(
        name = "Lidocaine",
        dose = "1–1.5 mg/kg → 2nd dose 0.5–0.75 mg/kg",
        counter = CounterKey.LIDO,
        detail = "First dose 1–1.5 mg/kg IV/IO. Second dose 0.5–0.75 mg/kg after 5–10 min (maximum cumulative 3 mg/kg). " +
            "Alternative to amiodarone for shock-refractory VF/pVT.",
    )

    private val MAG = MedDose(
        name = "Magnesium",
        dose = "1–2 g IV/IO (torsades)",
        counter = CounterKey.MAG,
        detail = "1–2 g IV/IO diluted in 10 mL D5W over 5–20 min — only for torsades de pointes with prolonged QT. " +
            "Not recommended routinely in cardiac arrest.",
    )

    private val ATROPINE = MedDose(
        name = "Atropine",
        dose = "1 mg IV — repeat q3–5 min, max 3 mg",
        counter = CounterKey.ATROPINE,
        detail = "1 mg IV bolus, may repeat every 3–5 minutes to a maximum total of 3 mg. " +
            "Likely ineffective in high-grade (Mobitz II / third-degree) block with wide QRS — move to pacing/chronotropes early. " +
            "Avoid relying on atropine in cardiac transplant patients (denervated heart).",
    )

    private val DOPAMINE = MedDose(
        name = "Dopamine gtt",
        dose = "5–20 mcg/kg/min, titrate",
        detail = "Infusion 5–20 mcg/kg/min IV; titrate to heart rate and blood pressure. Taper slowly.",
    )

    private val EPI_GTT = MedDose(
        name = "Epinephrine gtt",
        dose = "2–10 mcg/min, titrate",
        detail = "Infusion 2–10 mcg/min IV; titrate to patient response. Bridge to pacing when available.",
    )

    private val ADENOSINE = MedDose(
        name = "Adenosine",
        dose = "6 mg rapid IV push → 12 mg",
        counter = CounterKey.ADENOSINE,
        detail = "First dose 6 mg rapid IV push via large (antecubital) vein followed by immediate 20 mL NS flush; " +
            "second dose 12 mg if required. Use only for regular rhythms (narrow, or wide AND regular + monomorphic). " +
            "Warn the patient about transient chest pressure / impending-doom sensation.",
    )

    /* ── 1 · Adult Cardiac Arrest ───────────────────────────────────── */

    private val cardiacArrest = Algorithm(
        id = "cardiac-arrest",
        title = "Adult Cardiac Arrest",
        short = "Cardiac Arrest",
        guideline = "AHA Guidelines 2025 · Adult ACLS",
        codeMode = true,
        entry = "start",
        accent = Color(0xFFE11D48),
        icon = Icons.Filled.Favorite,
        blurb = "VF/pVT · Asystole · PEA — CPR cycles, shocks, epinephrine timing",
        mapCols = listOf("Shockable — VF/pVT", "Nonshockable — Asystole/PEA"),
        nodes = mapOf(
            "start" to AlgoNode(
                id = "start", kind = NodeKind.ACTION, num = 1, title = "Start CPR",
                bullets = listOf(
                    line(b("Push hard and fast"), t(" — begin high-quality compressions immediately")),
                    line(t("Give oxygen — bag-mask ventilation")),
                    line(t("Attach monitor / defibrillator")),
                ),
                detail = "Compress 2–2.4 in (5–6 cm) at 100–120/min with full recoil; minimize interruptions (target chest-compression " +
                    "fraction > 80%). Rotate compressors every 2 minutes. 30:2 with bag-mask; avoid excessive ventilation.",
                primaryLabel = "CPR started — check rhythm",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                next = "rhythm1",
                map = MapHint(0, 0, span = 2),
            ),
            "rhythm1" to AlgoNode(
                id = "rhythm1", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — VF / pVT", sub = "Shockable", to = "vf", log = "Rhythm: VF/pVT (shockable)", tone = Tone.DANGER),
                    NodeChoice("No — Asystole / PEA", sub = "Nonshockable", to = "asystole", log = "Rhythm: asystole/PEA (nonshockable)", tone = Tone.NEUTRAL),
                ),
                detail = "Pause compressions < 10 seconds for the rhythm check. VF = chaotic fibrillation, no organized QRS. " +
                    "pVT = organized wide-complex tachycardia without a pulse. PEA = organized rhythm without a pulse. " +
                    "If in doubt between fine VF and asystole, resume CPR — do not delay compressions.",
                map = MapHint(0, 1, span = 2),
            ),
            "vf" to AlgoNode(
                id = "vf", kind = NodeKind.ACTION, num = 2, title = "VF / pVT",
                bullets = listOf(line(t("Shockable rhythm confirmed — charge the defibrillator while CPR continues"))),
                primaryLabel = "Continue to shock",
                next = "shock1",
                map = MapHint(0, 2),
            ),
            "shock1" to AlgoNode(
                id = "shock1", kind = NodeKind.ACTION, num = 3, title = "Shock",
                bullets = listOf(
                    line(b("Biphasic:"), t(" manufacturer recommendation (120–200 J); if unknown, use maximum available")),
                    line(b("Monophasic:"), t(" 360 J")),
                    line(t("Resume CPR immediately after the shock — do not pause for a rhythm check")),
                ),
                detail = "Charge during compressions, clear only to deliver. Second and subsequent doses should be equivalent or " +
                    "higher. Restart compressions the moment the shock is delivered.",
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockMinEnergyJ = 120.0,
                shockMaxEnergyJ = 200.0,
                next = "cpr4",
                map = MapHint(0, 3),
            ),
            "cpr4" to AlgoNode(
                id = "cpr4", kind = NodeKind.LOOP, num = 4, title = "CPR 2 min",
                bullets = listOf(
                    line(b("IV/IO access")),
                    line(t("High-quality compressions — rotate compressor")),
                ),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm2",
                map = MapHint(0, 4),
            ),
            "rhythm2" to AlgoNode(
                id = "rhythm2", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — still VF/pVT", sub = "Shock again", to = "shock5", log = "Rhythm: shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Check for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 5),
            ),
            "shock5" to AlgoNode(
                id = "shock5", kind = NodeKind.ACTION, num = 5, title = "Shock",
                bullets = listOf(line(t("Equivalent or higher energy than the previous shock"))),
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockAtLeastPreviousEnergy = true,
                next = "cpr6",
                map = MapHint(0, 6),
            ),
            "cpr6" to AlgoNode(
                id = "cpr6", kind = NodeKind.LOOP, num = 6, title = "CPR 2 min",
                bullets = listOf(
                    line(b("Epinephrine every 3–5 min")),
                    line(t("Consider advanced airway, waveform capnography")),
                ),
                meds = listOf(EPI),
                detail = "With an advanced airway: continuous compressions + 1 breath every 6 seconds (10/min). " +
                    "Waveform capnography confirms tube placement and tracks CPR quality — if ETCO₂ is low or falling, improve compressions.",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm3",
                map = MapHint(0, 7),
            ),
            "rhythm3" to AlgoNode(
                id = "rhythm3", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — still VF/pVT", sub = "Shock again", to = "shock7", log = "Rhythm: shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Check for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 8),
            ),
            "shock7" to AlgoNode(
                id = "shock7", kind = NodeKind.ACTION, num = 7, title = "Shock",
                bullets = listOf(line(t("Refractory VF/pVT — consider changing pad vector; DSED may be considered where two defibrillators are available"))),
                detail = "2025 guidance: for VF refractory to standard defibrillation, a change in pad orientation (anterior-posterior) " +
                    "or double sequential external defibrillation (DSED) may be considered.",
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockAtLeastPreviousEnergy = true,
                next = "cpr8",
                map = MapHint(0, 9),
            ),
            "cpr8" to AlgoNode(
                id = "cpr8", kind = NodeKind.LOOP, num = 8, title = "CPR 2 min",
                bullets = listOf(
                    line(b("Amiodarone"), t(" or "), b("lidocaine")),
                    line(t("Treat reversible causes — H's & T's")),
                ),
                meds = listOf(AMIO, LIDO, MAG, EPI),
                detail = "Antiarrhythmic for shock-refractory VF/pVT (typically after the 3rd shock). Keep epinephrine on its 3–5 min " +
                    "schedule. Actively work the H's & T's checklist — open the Causes panel and mark what you have excluded.",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm2",
                map = MapHint(0, 10),
                goto = GotoRef("Loops to rhythm check → 5", "rhythm2"),
            ),

            /* Nonshockable branch */
            "asystole" to AlgoNode(
                id = "asystole", kind = NodeKind.ACTION, num = 9, title = "Asystole / PEA",
                bullets = listOf(
                    line(b("Epinephrine ASAP"), t(" — as soon as feasible")),
                    line(t("Confirm asystole in more than one lead; check gain and connections")),
                ),
                meds = listOf(EPI),
                detail = "Early epinephrine in nonshockable arrest improves ROSC and survival — do not wait for the next cycle boundary. " +
                    "True asystole must be distinguished from fine VF and lead disconnection.",
                primaryLabel = "Continue — CPR 2 min",
                next = "cpr10",
                map = MapHint(1, 2),
            ),
            "cpr10" to AlgoNode(
                id = "cpr10", kind = NodeKind.LOOP, num = 10, title = "CPR 2 min",
                bullets = listOf(
                    line(b("IV/IO access")),
                    line(b("Epinephrine every 3–5 min")),
                    line(t("Consider advanced airway, capnography")),
                ),
                meds = listOf(EPI),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm10",
                map = MapHint(1, 3, span = 2),
            ),
            "rhythm10" to AlgoNode(
                id = "rhythm10", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — now shockable", sub = "Go to shock", to = "shock5", log = "Rhythm: converted to shockable", tone = Tone.DANGER),
                    NodeChoice("No", to = "cpr11", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(1, 5),
                goto = GotoRef("Yes → Go to 5", "shock5"),
            ),
            "cpr11" to AlgoNode(
                id = "cpr11", kind = NodeKind.LOOP, num = 11, title = "CPR 2 min",
                bullets = listOf(
                    line(t("Treat reversible causes — H's & T's")),
                    line(t("Continue epinephrine every 3–5 min")),
                ),
                meds = listOf(EPI),
                detail = "PEA is a 'why' rhythm — survival depends on finding the cause. Narrow-complex PEA suggests a mechanical cause " +
                    "(tamponade, tension pneumothorax, PE, hypovolemia); wide-complex suggests metabolic (hyperkalemia, toxins).",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm11",
                map = MapHint(1, 6),
            ),
            "rhythm11" to AlgoNode(
                id = "rhythm11", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — now shockable", sub = "Go to shock", to = "shock5", log = "Rhythm: converted to shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Assess for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(1, 7),
                goto = GotoRef("Yes → Go to 5 or 7", "shock5"),
            ),

            /* Convergence */
            "rosc-check" to AlgoNode(
                id = "rosc-check", kind = NodeKind.DECISION, num = 12, title = "ROSC assessment",
                question = "Signs of return of spontaneous circulation?",
                bullets = listOf(
                    line(t("Pulse and blood pressure")),
                    line(t("Abrupt sustained rise in ETCO₂ (typically ≥ 40 mm Hg)")),
                    line(t("Spontaneous arterial waveform on intra-arterial monitoring")),
                ),
                choices = listOf(
                    NodeChoice("ROSC achieved", sub = "→ Post-Cardiac Arrest Care", to = "rosc", log = "ROSC achieved", tone = Tone.SAFE),
                    NodeChoice("No ROSC — continue", sub = "Back to CPR (step 10)", to = "cpr10", log = "No ROSC — resuscitation continues", tone = Tone.NEUTRAL),
                ),
                detail = "If no ROSC: continue cycles and consider the appropriateness of continued resuscitation — team consensus, " +
                    "downtime, ETCO₂ persistently < 10 mm Hg after 20 min of good CPR, and reversible-cause status all inform the decision. " +
                    "Consider ECPR (extracorporeal CPR) in selected patients with a reversible cause where a program exists.",
                map = MapHint(0, 11, span = 2),
            ),
            "rosc" to AlgoNode(
                id = "rosc", kind = NodeKind.OUTCOME, title = "Post-Cardiac Arrest Care",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                bullets = listOf(
                    line(t("Manage airway; SpO₂ 90–98% (PaO₂ 60–105), PaCO₂ 35–45 mm Hg")),
                    line(t("Maintain MAP ≥ 65 mm Hg — vasopressors and/or fluids")),
                    line(t("12-lead ECG — emergent cath if STEMI")),
                    line(t("Temperature control; EEG if not following commands")),
                ),
                detail = "Open the Post-Cardiac Arrest Care algorithm for the full walkthrough.",
                map = MapHint(0, 12, span = 2),
            ),
        ),
    )

    /* ── 2 · Adult Bradycardia (with pulse) ─────────────────────────── */

    private val bradycardia = Algorithm(
        id = "bradycardia",
        title = "Adult Bradycardia With a Pulse",
        short = "Bradycardia",
        guideline = "AHA Guidelines 2025 · Adult ACLS",
        codeMode = false,
        entry = "b1",
        accent = Color(0xFF6366F1),
        icon = Icons.Filled.TrendingDown,
        blurb = "HR < 50 with a pulse — atropine, pacing, chronotropic infusions",
        nodes = mapOf(
            "b1" to AlgoNode(
                id = "b1", kind = NodeKind.ACTION, num = 1, title = "Recognize bradycardia",
                bullets = listOf(
                    line(b("HR typically < 50/min"), t(" if bradyarrhythmia")),
                    line(t("Assess appropriateness for the clinical condition")),
                ),
                detail = "Common causes: myocardial ischemia/infarction; drugs/toxicologic (calcium-channel blockers, β-blockers, " +
                    "digoxin); hypoxia; electrolyte abnormality (e.g. hyperkalemia). Treat the cause in parallel with the rhythm.",
                primaryLabel = "Assessed — check for compromise",
                next = "b2",
                map = MapHint(0, 0),
            ),
            "b2" to AlgoNode(
                id = "b2", kind = NodeKind.DECISION, title = "Cardiopulmonary compromise?",
                question = "Bradyarrhythmia causing any of: hypotension · acutely altered mental status · signs of shock · ischemic chest discomfort · acute heart failure?",
                choices = listOf(
                    NodeChoice("No", sub = "Identify causes · observe", to = "b3", log = "Bradycardia: no cardiopulmonary compromise", tone = Tone.SAFE),
                    NodeChoice("Yes — compromise", sub = "Assessment and support", to = "b4", log = "Bradycardia: cardiopulmonary compromise", tone = Tone.DANGER),
                ),
                map = MapHint(0, 1),
            ),
            "b3" to AlgoNode(
                id = "b3", kind = NodeKind.OUTCOME, title = "Identify causes · observe",
                bullets = listOf(
                    line(t("Identify and treat underlying causes")),
                    line(t("Support ABCs · consider oxygen")),
                    line(t("Obtain 12-lead ECG")),
                    line(t("Observe — reassess if symptoms develop")),
                ),
                detail = "Common causes: myocardial ischemia/infarction; drugs (CCB, β-blocker, digoxin); hypoxia; electrolyte " +
                    "abnormality (e.g. hyperkalemia).",
                map = MapHint(1, 1),
            ),
            "b4" to AlgoNode(
                id = "b4", kind = NodeKind.ACTION, num = 2, title = "Assessment and support",
                bullets = listOf(
                    line(t("Maintain patent airway and provide oxygen")),
                    line(t("Assist breathing with positive-pressure ventilation as necessary")),
                    line(t("Attach cardiorespiratory monitor · monitor pulse")),
                    line(t("IV access · 12-lead ECG if it does not delay therapy")),
                ),
                primaryLabel = "Supported — does it persist?",
                next = "b5",
                map = MapHint(0, 2),
            ),
            "b5" to AlgoNode(
                id = "b5", kind = NodeKind.DECISION, title = "Persistence check",
                question = "Does bradycardia persist with cardiopulmonary compromise?",
                choices = listOf(
                    NodeChoice("No — improved", sub = "Identify causes · observe", to = "b3", log = "Bradycardia improved — observation", tone = Tone.SAFE),
                    NodeChoice("Yes — persists", sub = "Atropine", to = "b6", log = "Bradycardia persists with compromise", tone = Tone.DANGER),
                ),
                map = MapHint(0, 3),
            ),
            "b6" to AlgoNode(
                id = "b6", kind = NodeKind.ACTION, num = 3, title = "Atropine → pacing / infusion",
                bullets = listOf(
                    line(b("Atropine 1 mg IV bolus"), t(" — repeat every 3–5 min · maximum 3 mg")),
                    line(t("If atropine ineffective:")),
                    line(b("Transcutaneous pacing"), t(" — and/or")),
                    line(b("Dopamine"), t(" 5–20 mcg/kg/min — or "), b("epinephrine"), t(" 2–10 mcg/min")),
                ),
                meds = listOf(ATROPINE, DOPAMINE, EPI_GTT),
                detail = "Do not delay pacing for atropine in high-grade AV block (Mobitz II / third-degree, wide QRS) — atropine is " +
                    "unlikely to work at or below the His bundle. For TCP: confirm electrical AND mechanical capture (femoral " +
                    "pulse), set rate ~60–80/min and output 10–20 mA above capture threshold; sedate/analgese the conscious patient.",
                primaryLabel = "Treatment started",
                next = "b7",
                map = MapHint(0, 4),
            ),
            "b7" to AlgoNode(
                id = "b7", kind = NodeKind.OUTCOME, title = "Consider",
                bullets = listOf(
                    line(t("Expert consultation (cardiology)")),
                    line(t("Transvenous pacing")),
                    line(t("If arrest develops — switch to the Cardiac Arrest algorithm")),
                ),
                map = MapHint(0, 5),
            ),
        ),
    )

    /* ── 3 · Adult Tachycardia (with pulse) ─────────────────────────── */

    private val tachycardia = Algorithm(
        id = "tachycardia",
        title = "Adult Tachyarrhythmia With a Pulse",
        short = "Tachycardia",
        guideline = "AHA Guidelines 2025 · Adult ACLS",
        codeMode = false,
        entry = "t1",
        accent = Color(0xFFF59E0B),
        icon = Icons.Filled.TrendingUp,
        blurb = "HR ≥ 150 with a pulse — cardioversion, adenosine, antiarrhythmics",
        nodes = mapOf(
            "t1" to AlgoNode(
                id = "t1", kind = NodeKind.ACTION, num = 1, title = "Assess & support",
                bullets = listOf(
                    line(b("HR typically ≥ 150/min"), t(" if tachyarrhythmia")),
                    line(t("Assess appropriateness for clinical condition — rule out sinus tachycardia from fever, pain, hypovolemia, sepsis")),
                    line(t("Maintain airway; oxygen if hypoxemic")),
                    line(t("Cardiac monitor · blood pressure · oximetry · IV access")),
                    line(t("12-lead ECG if available — don't delay cardioversion if unstable")),
                ),
                primaryLabel = "Assessed — evaluate stability",
                next = "t2",
                map = MapHint(0, 0),
            ),
            "t2" to AlgoNode(
                id = "t2", kind = NodeKind.DECISION, title = "Stability check",
                question = "Persistent tachyarrhythmia causing any of: hypotension · acutely altered mental status · signs of shock · ischemic chest discomfort · acute heart failure?",
                choices = listOf(
                    NodeChoice("Yes — unstable", sub = "Synchronized cardioversion", to = "t3", log = "Tachycardia: unstable", tone = Tone.DANGER),
                    NodeChoice("No — stable", sub = "Assess QRS width", to = "t4", log = "Tachycardia: stable", tone = Tone.SAFE),
                ),
                map = MapHint(0, 1),
            ),
            "t3" to AlgoNode(
                id = "t3", kind = NodeKind.ACTION, num = 2, title = "Synchronized cardioversion",
                bullets = listOf(
                    line(b("Sedate whenever feasible"), t(" — but do not delay cardioversion in decompensation")),
                    line(b("Energy:"), t(" use the device's recommended level to maximize first-shock success; if unknown, use maximum available (2025)")),
                    line(t("If regular narrow complex, consider adenosine while preparing")),
                ),
                meds = listOf(ADENOSINE),
                detail = "Press SYNC before every shock (it resets after each delivery on most devices). If the device won't sync on a " +
                    "very fast polymorphic rhythm, treat as VF with an unsynchronized high-energy shock. If cardioversion fails, " +
                    "increase energy stepwise and consider an antiarrhythmic infusion and expert consultation. " +
                    "Classic initial energies: narrow regular 50–100 J · narrow irregular 120–200 J biphasic · wide regular 100 J · wide irregular — defibrillation dose (unsynchronized).",
                primaryLabel = "Cardioversion delivered",
                next = "t7",
                map = MapHint(1, 1),
            ),
            "t4" to AlgoNode(
                id = "t4", kind = NodeKind.DECISION, title = "QRS width",
                question = "Is the QRS wide — ≥ 0.12 second?",
                choices = listOf(
                    NodeChoice("Yes — wide QRS", sub = "VT until proven otherwise", to = "t5", log = "Wide-complex tachycardia", tone = Tone.DANGER),
                    NodeChoice("No — narrow QRS", sub = "SVT pathway", to = "t6", log = "Narrow-complex tachycardia", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 2),
            ),
            "t5" to AlgoNode(
                id = "t5", kind = NodeKind.ACTION, num = 3, title = "Stable wide-QRS",
                bullets = listOf(
                    line(t("Consider "), b("adenosine"), t(" only if regular AND monomorphic")),
                    line(t("Consider "), b("antiarrhythmic infusion")),
                    line(t("Consider "), b("expert consultation")),
                ),
                meds = listOf(
                    ADENOSINE,
                    MedDose(
                        name = "Procainamide gtt", dose = "20–50 mg/min · max 17 mg/kg",
                        detail = "20–50 mg/min until arrhythmia suppressed, hypotension, QRS widens > 50%, or max 17 mg/kg. Maintenance 1–4 mg/min. Avoid in prolonged QT or CHF.",
                    ),
                    MedDose(
                        name = "Amiodarone gtt", dose = "150 mg over 10 min",
                        detail = "First dose 150 mg over 10 minutes; repeat as needed if VT recurs. Maintenance 1 mg/min for the first 6 hours.",
                    ),
                ),
                detail = "Treat undifferentiated regular wide-complex tachycardia as VT. Never give AV-nodal blockers " +
                    "(verapamil/diltiazem/β-blockers) to a wide, irregular, very fast rhythm — pre-excited AF can degenerate to VF.",
                primaryLabel = "Therapy chosen",
                next = "t7",
                map = MapHint(0, 3),
            ),
            "t6" to AlgoNode(
                id = "t6", kind = NodeKind.ACTION, num = 4, title = "Stable narrow-QRS",
                bullets = listOf(
                    line(b("Vagal maneuvers"), t(" — modified Valsalva ~40 mm Hg 15 s with leg raise")),
                    line(b("Adenosine"), t(" if regular — 6 mg → 12 mg rapid push")),
                    line(b("β-blocker or calcium-channel blocker")),
                    line(t("Consider expert consultation")),
                ),
                meds = listOf(
                    ADENOSINE,
                    MedDose(
                        name = "Diltiazem", dose = "15–20 mg (0.25 mg/kg) IV over 2 min",
                        detail = "0.25 mg/kg IV over 2 min; may repeat 0.35 mg/kg after 15 min. Then 5–15 mg/h infusion. Avoid in hypotension or reduced EF.",
                    ),
                    MedDose(
                        name = "Metoprolol", dose = "5 mg IV q5 min × 3",
                        detail = "5 mg slow IV push over 1–2 min, repeat every 5 minutes to a total of 15 mg as tolerated.",
                    ),
                ),
                detail = "Adenosine both converts AVNRT/AVRT and unmasks atrial flutter. Record a continuous rhythm strip during " +
                    "administration. For AF/flutter, the goal is rate control (CCB/β-blocker) — cardioversion decisions depend on " +
                    "anticoagulation status and duration.",
                primaryLabel = "Therapy chosen",
                next = "t7",
                map = MapHint(0, 4),
            ),
            "t7" to AlgoNode(
                id = "t7", kind = NodeKind.OUTCOME, title = "Reassess",
                bullets = listOf(
                    line(t("Reassess rhythm, perfusion, and symptoms after each intervention")),
                    line(t("If the patient becomes unstable — synchronized cardioversion")),
                    line(t("If pulse is lost — switch to the Cardiac Arrest algorithm")),
                    line(t("If refractory: address underlying cause; increase energy for the next cardioversion; add an antiarrhythmic; expert consultation")),
                ),
                map = MapHint(0, 5),
            ),
        ),
    )

    /* ── 4 · Post-Cardiac Arrest Care ───────────────────────────────── */

    private val postArrest = Algorithm(
        id = "post-arrest",
        title = "Adult Post–Cardiac Arrest Care",
        short = "Post-Arrest",
        guideline = "AHA Guidelines 2025 · Adult ACLS",
        codeMode = false,
        entry = "p1",
        accent = Color(0xFF10B981),
        icon = Icons.Filled.LocalHospital,
        blurb = "After ROSC — oxygenation, hemodynamics, cath decisions, temperature control",
        nodes = mapOf(
            "p1" to AlgoNode(
                id = "p1", kind = NodeKind.ACTION, num = 1, title = "Initial stabilization after ROSC",
                bullets = listOf(
                    line(b("Manage airway:"), t(" assess; place or exchange an advanced airway as necessary; confirm placement (waveform capnography)")),
                    line(b("Oxygenation:"), t(" 100% FiO₂ until SpO₂/PaO₂ can be measured reliably, then titrate to SpO₂ 90–98% (PaO₂ 60–105 mm Hg)")),
                    line(b("Ventilation:"), t(" target PaCO₂ 35–45 mm Hg (unless severe acidemia)")),
                    line(b("Hemodynamics:"), t(" target MAP ≥ 65 mm Hg — vasopressors and/or fluid resuscitation")),
                ),
                detail = "Resuscitation is ongoing during the post-ROSC phase and many of these activities occur concurrently. " +
                    "Even brief hypotension after ROSC worsens neurological outcome — treat aggressively.",
                primaryLabel = "Stabilized — early diagnostic testing",
                next = "p2",
                map = MapHint(0, 0),
            ),
            "p2" to AlgoNode(
                id = "p2", kind = NodeKind.ACTION, num = 2, title = "Early diagnostic testing",
                bullets = listOf(
                    line(t("Obtain a 12-lead ECG — assess for ischemia or arrhythmia")),
                    line(t("Consider CT head / chest / abdomen–pelvis for cause of arrest or resuscitation injuries")),
                    line(t("Point-of-care ultrasound or echocardiography may identify significant diagnoses")),
                    line(t("Labs: ABG, lactate, electrolytes incl. K⁺/Mg²⁺, troponin, glucose")),
                ),
                primaryLabel = "Testing done — treat etiologies",
                next = "p3",
                map = MapHint(0, 1),
            ),
            "p3" to AlgoNode(
                id = "p3", kind = NodeKind.DECISION, title = "Emergency cardiac intervention?",
                question = "Persistent ST-segment elevation · cardiogenic shock · recurrent/refractory ventricular arrhythmias · severe myocardial ischemia?",
                choices = listOf(
                    NodeChoice("Yes", sub = "Angiography ± mechanical support", to = "p4", log = "Emergency cardiac intervention indicated", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Continue management", to = "p5", log = "No emergency cardiac intervention indication", tone = Tone.NEUTRAL),
                ),
                detail = "Treat arrest etiologies and complications. Consider emergency coronary angiography and/or mechanical " +
                    "circulatory support for the indications above.",
                map = MapHint(0, 2),
            ),
            "p4" to AlgoNode(
                id = "p4", kind = NodeKind.ACTION, title = "Emergency cardiac intervention",
                bullets = listOf(
                    line(t("Activate the cath lab — emergency coronary angiography ± PCI")),
                    line(t("Consider mechanical circulatory support")),
                    line(t("Continue neuroprotective care in parallel")),
                ),
                primaryLabel = "Continue to neuro assessment",
                next = "p5",
                map = MapHint(1, 2),
            ),
            "p5" to AlgoNode(
                id = "p5", kind = NodeKind.DECISION, title = "Neurological assessment",
                question = "Off sedation and neuromuscular blockade (if able) — does the patient follow commands?",
                choices = listOf(
                    NodeChoice("No / unsure", sub = "Temperature control + EEG", to = "p6", log = "Not following commands — comatose pathway", tone = Tone.DANGER),
                    NodeChoice("Yes — follows commands", sub = "Ongoing critical care", to = "p7", log = "Following commands", tone = Tone.SAFE),
                ),
                map = MapHint(0, 3),
            ),
            "p6" to AlgoNode(
                id = "p6", kind = NodeKind.ACTION, num = 3, title = "Comatose pathway",
                bullets = listOf(
                    line(b("Temperature control:"), t(" deliberate strategy with goal 32–37.5 °C, started as soon as possible; actively prevent fever")),
                    line(b("EEG:"), t(" evaluate for clinical seizure; obtain EEG in patients not following commands")),
                    line(t("Coronary angiography when appropriate")),
                    line(b("Prognostication:"), t(" multimodal, appropriately timed — ≥ 72 h from ROSC or achieving normothermia")),
                ),
                detail = "No single early finding is sufficient for prognosis — use a delayed, multimodal approach and avoid " +
                    "premature pessimism in the first days.",
                primaryLabel = "Comatose care running",
                next = "p7",
                map = MapHint(0, 4),
            ),
            "p7" to AlgoNode(
                id = "p7", kind = NodeKind.OUTCOME, title = "Ongoing critical care",
                bullets = listOf(
                    line(t("Target PaO₂ 60–105 mm Hg · PaCO₂ 35–45 mm Hg (unless severe acidemia) · MAP ≥ 65 mm Hg")),
                    line(t("Avoid hypoglycemia (< 70 mg/dL) and hyperglycemia (> 180 mg/dL)")),
                    line(t("Consider antibiotics · coronary angiography when appropriate")),
                    line(t("ICU admission — treat the precipitating cause; early cardiology/neurology involvement")),
                ),
                map = MapHint(0, 5),
            ),
        ),
    )

    /* ── 5 · Pediatric Cardiac Arrest (AHA/AAP 2025) ────────────────── */

    private val PED_EPI = MedDose(
        name = "Epinephrine",
        dose = "0.01 mg/kg IV/IO (max 1 mg) — every 3–5 min",
        counter = CounterKey.EPI,
        detail = "0.01 mg/kg (0.1 mg/mL concentration) IV/IO, maximum single dose 1 mg. Repeat every 3–5 minutes. " +
            "Set the patient weight (WT chip in the timer bar) to see the computed dose.",
        dosePerKg = 0.01, doseMaxMg = 1.0,
    )

    private val PED_AMIO = MedDose(
        name = "Amiodarone",
        dose = "5 mg/kg IV/IO bolus (max 300 mg)",
        counter = CounterKey.AMIO,
        detail = "5 mg/kg bolus (max 300 mg). May repeat up to 3 total doses (max 150 mg for subsequent doses) for " +
            "refractory VF/pVT. Choose amiodarone OR lidocaine — not both.",
        dosePerKg = 5.0, doseMaxMg = 300.0,
    )

    private val PED_LIDO = MedDose(
        name = "Lidocaine",
        dose = "1 mg/kg IV/IO",
        counter = CounterKey.LIDO,
        detail = "1 mg/kg IV/IO bolus. Alternative to amiodarone for shock-refractory VF/pVT.",
        dosePerKg = 1.0,
    )

    private val pediatricArrest = Algorithm(
        id = "pediatric-cardiac-arrest",
        title = "Pediatric Cardiac Arrest",
        short = "Peds Arrest",
        guideline = "AHA/AAP Guidelines 2025 · PALS",
        codeMode = true,
        entry = "start",
        accent = Color(0xFFF472B6),
        icon = Icons.Filled.ChildCare,
        blurb = "Weight-based dosing · 2→4 J/kg shocks · 15:2 ratios — set patient weight for computed doses",
        mapCols = listOf("Shockable — VF/pVT", "Nonshockable — Asystole/PEA"),
        nodes = mapOf(
            "start" to AlgoNode(
                id = "start", kind = NodeKind.ACTION, num = 1, title = "Start CPR",
                bullets = listOf(
                    line(b("Push hard and fast"), t(" — ≥ ⅓ AP chest diameter at 100–120/min")),
                    line(t("Begin bag-mask ventilation and give oxygen")),
                    line(t("Attach monitor / defibrillator")),
                ),
                detail = "Compression-ventilation ratios: 15:2 with 2 rescuers (prepuberty); 30:2 with 2 rescuers " +
                    "(postpuberty onset); 30:2 with 1 rescuer at any age. Full recoil, rotate compressor every 2 minutes, " +
                    "minimize interruptions. Monitor ETCO₂ and, when available, invasive diastolic BP.",
                primaryLabel = "CPR started — check rhythm",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                next = "rhythm1",
                map = MapHint(0, 0, span = 2),
            ),
            "rhythm1" to AlgoNode(
                id = "rhythm1", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — VF / pVT", sub = "Shockable", to = "vf", log = "Rhythm: VF/pVT (shockable)", tone = Tone.DANGER),
                    NodeChoice("No — Asystole / PEA", sub = "Nonshockable", to = "asystole", log = "Rhythm: asystole/PEA (nonshockable)", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 1, span = 2),
            ),
            "vf" to AlgoNode(
                id = "vf", kind = NodeKind.ACTION, num = 2, title = "VF / pVT",
                bullets = listOf(line(t("Shockable rhythm confirmed — charge the defibrillator while CPR continues"))),
                primaryLabel = "Continue to shock",
                next = "shock1",
                map = MapHint(0, 2),
            ),
            "shock1" to AlgoNode(
                id = "shock1", kind = NodeKind.ACTION, num = 3, title = "Shock ASAP",
                bullets = listOf(
                    line(b("First shock: 2 J/kg")),
                    line(t("Resume CPR immediately after the shock")),
                ),
                detail = "Energy sequence: first shock 2 J/kg, second 4 J/kg, subsequent ≥ 4 J/kg to a maximum of " +
                    "10 J/kg or the adult dose.",
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockEnergyJPerKg = 2.0,
                next = "cpr4",
                map = MapHint(0, 3),
            ),
            "cpr4" to AlgoNode(
                id = "cpr4", kind = NodeKind.LOOP, num = 4, title = "CPR 2 min",
                bullets = listOf(
                    line(b("IV/IO access")),
                    line(t("High-quality compressions — rotate compressor")),
                ),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm2",
                map = MapHint(0, 4),
            ),
            "rhythm2" to AlgoNode(
                id = "rhythm2", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — still VF/pVT", sub = "Shock again", to = "shock5", log = "Rhythm: shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Check for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 5),
            ),
            "shock5" to AlgoNode(
                id = "shock5", kind = NodeKind.ACTION, num = 5, title = "Shock ASAP",
                bullets = listOf(line(b("Second shock: 4 J/kg"))),
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockEnergyJPerKg = 4.0,
                next = "cpr6",
                map = MapHint(0, 6),
            ),
            "cpr6" to AlgoNode(
                id = "cpr6", kind = NodeKind.LOOP, num = 6, title = "CPR 2 min",
                bullets = listOf(
                    line(b("Epinephrine 0.01 mg/kg every 3–5 min"), t(" (max 1 mg)")),
                    line(t("Consider advanced airway and capnography")),
                ),
                meds = listOf(PED_EPI),
                detail = "With an advanced airway in place: continuous compressions and give a breath every 2–3 seconds " +
                    "(20–30 breaths/min).",
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm3",
                map = MapHint(0, 7),
            ),
            "rhythm3" to AlgoNode(
                id = "rhythm3", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — still VF/pVT", sub = "Shock again", to = "shock7", log = "Rhythm: shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Check for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 8),
            ),
            "shock7" to AlgoNode(
                id = "shock7", kind = NodeKind.ACTION, num = 7, title = "Shock ASAP",
                bullets = listOf(line(b("Subsequent shocks: ≥ 4 J/kg"), t(" — maximum 10 J/kg or adult dose"))),
                primaryLabel = "⚡ Shock delivered",
                primaryEvent = "shock",
                shockEnergyJPerKg = 4.0,
                next = "cpr8",
                map = MapHint(0, 9),
            ),
            "cpr8" to AlgoNode(
                id = "cpr8", kind = NodeKind.LOOP, num = 8, title = "CPR 2 min",
                bullets = listOf(
                    line(b("Amiodarone"), t(" or "), b("lidocaine")),
                    line(t("Treat reversible causes — H's & T's (incl. hypoglycemia)")),
                ),
                meds = listOf(PED_AMIO, PED_LIDO, PED_EPI),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm2",
                map = MapHint(0, 10),
                goto = GotoRef("Loops to rhythm check → 5", "rhythm2"),
            ),
            "asystole" to AlgoNode(
                id = "asystole", kind = NodeKind.ACTION, num = 9, title = "Asystole / PEA",
                bullets = listOf(
                    line(b("Epinephrine ASAP"), t(" — 0.01 mg/kg (max 1 mg)")),
                ),
                meds = listOf(PED_EPI),
                primaryLabel = "Continue — CPR 2 min",
                next = "cpr10",
                map = MapHint(1, 2),
            ),
            "cpr10" to AlgoNode(
                id = "cpr10", kind = NodeKind.LOOP, num = 10, title = "CPR 2 min",
                bullets = listOf(
                    line(b("IV/IO access")),
                    line(b("Epinephrine every 3–5 min"), t(" — 0.01 mg/kg (max 1 mg)")),
                    line(t("Consider advanced airway and capnography")),
                ),
                meds = listOf(PED_EPI),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm10",
                map = MapHint(1, 3, span = 2),
            ),
            "rhythm10" to AlgoNode(
                id = "rhythm10", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — now shockable", sub = "Go to shock", to = "shock5", log = "Rhythm: converted to shockable", tone = Tone.DANGER),
                    NodeChoice("No", to = "cpr11", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(1, 5),
                goto = GotoRef("Yes → Go to 5", "shock5"),
            ),
            "cpr11" to AlgoNode(
                id = "cpr11", kind = NodeKind.LOOP, num = 11, title = "CPR 2 min",
                bullets = listOf(
                    line(t("Treat reversible causes — H's & T's (incl. hypoglycemia)")),
                    line(t("Continue epinephrine every 3–5 min")),
                ),
                meds = listOf(PED_EPI),
                onEnter = listOf(NodeEffectType.START_CPR_CYCLE),
                primaryLabel = "2 min done — rhythm check",
                next = "rhythm11",
                map = MapHint(1, 6),
            ),
            "rhythm11" to AlgoNode(
                id = "rhythm11", kind = NodeKind.DECISION, title = "Rhythm check",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                isRhythmCheck = true,
                question = "Is the rhythm shockable?",
                choices = listOf(
                    NodeChoice("Yes — now shockable", sub = "Go to shock", to = "shock5", log = "Rhythm: converted to shockable", tone = Tone.DANGER),
                    NodeChoice("No", sub = "Assess for ROSC", to = "rosc-check", log = "Rhythm: nonshockable", tone = Tone.NEUTRAL),
                ),
                map = MapHint(1, 7),
                goto = GotoRef("Yes → Go to 5", "shock5"),
            ),
            "rosc-check" to AlgoNode(
                id = "rosc-check", kind = NodeKind.DECISION, num = 12, title = "ROSC assessment",
                question = "Signs of return of spontaneous circulation?",
                bullets = listOf(
                    line(t("Pulse and blood pressure")),
                    line(t("Abrupt sustained rise in ETCO₂")),
                ),
                choices = listOf(
                    NodeChoice("ROSC achieved", sub = "→ Post–cardiac arrest care", to = "rosc", log = "ROSC achieved", tone = Tone.SAFE),
                    NodeChoice("No ROSC — continue", sub = "Back to CPR (step 10)", to = "cpr10", log = "No ROSC — resuscitation continues", tone = Tone.NEUTRAL),
                ),
                map = MapHint(0, 11, span = 2),
            ),
            "rosc" to AlgoNode(
                id = "rosc", kind = NodeKind.OUTCOME, title = "Post–Cardiac Arrest Care",
                onEnter = listOf(NodeEffectType.STOP_CPR_CYCLE),
                bullets = listOf(
                    line(t("Follow the post–cardiac arrest care checklist")),
                    line(t("Manage airway, oxygenation, ventilation, and hemodynamics for age")),
                    line(t("Treat the precipitating cause; PICU admission")),
                ),
                map = MapHint(0, 12, span = 2),
            ),
        ),
    )

    /* ── Registry ───────────────────────────────────────────────────── */

    val all: List<Algorithm> = listOf(cardiacArrest, pediatricArrest, bradycardia, tachycardia, postArrest)

    fun byId(id: String): Algorithm? = all.firstOrNull { it.id == id }
}
