(function () {
  const runtimeVersion = "20260429-single-station-v5";
  if (window.__medosCalcRuntimeVersion === runtimeVersion) return;
  if (window.__medosCalcRuntimeAbort) {
    try { window.__medosCalcRuntimeAbort.abort(); } catch {}
  }
  window.__medosCalcRuntimeAbort = new AbortController();
  const runtimeSignal = window.__medosCalcRuntimeAbort.signal;
  window.__medosCalcRuntime = true;
  window.__medosCalcRuntimeVersion = runtimeVersion;
  const stateKey = "medos.activeCalculator.v1";
  const lexiFavoriteKey = "medos.calc.lexiFavorites";
  const shortcutKey = "medos.calc.shortcuts.v1";
  let lexiCatalog = [];
  let lexiLoaded = false;

  const defs = {
    bmi: {
      name: "BMI",
      desc: "Body Mass Index",
      fields: [
        { id: "weight", label: "Weight", unit: "kg", type: "number" },
        { id: "height", label: "Height", unit: "cm", type: "number" },
      ],
      compute: v => [round(v.weight / Math.pow(v.height / 100, 2), 1), "kg/m²"],
      bands: [[null, 18.5, "Underweight"], [18.5, 25, "Normal"], [25, 30, "Overweight"], [30, null, "Obese"]],
    },
    ibw: {
      name: "Ideal Body Weight",
      desc: "Devine formula",
      fields: [
        { id: "height", label: "Height", unit: "cm", type: "number" },
        { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
      ],
      compute: v => {
        const inches = v.height / 2.54;
        const base = v.sex === 1 ? 50 : 45.5;
        return [round(Math.max(base + 2.3 * (inches - 60), base), 1), "kg"];
      },
    },
    bsa: {
      name: "Body Surface Area",
      desc: "Mosteller formula",
      fields: [
        { id: "weight", label: "Weight", unit: "kg", type: "number" },
        { id: "height", label: "Height", unit: "cm", type: "number" },
      ],
      compute: v => [round(Math.sqrt((v.height * v.weight) / 3600), 2), "m²"],
    },
    egfr: {
      name: "eGFR (CKD-EPI)",
      desc: "2021 CKD-EPI",
      fields: [
        { id: "creatinine", label: "Serum Creatinine", unit: "mg/dL", type: "number" },
        { id: "age", label: "Age", unit: "years", type: "number" },
        { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
      ],
      compute: v => {
        const k = v.sex === 1 ? 0.9 : 0.7;
        const a = v.sex === 1 ? -0.302 : -0.241;
        const x = v.creatinine / k;
        return [Math.round(142 * Math.pow(Math.min(x, 1), a) * Math.pow(Math.max(x, 1), -1.2) * Math.pow(0.9938, v.age)), "mL/min/1.73m²"];
      },
      bands: [[90, null, "G1 - normal kidney function"], [60, 90, "G2 - mildly decreased"], [45, 60, "G3a - mild to moderate decrease"], [30, 45, "G3b - moderate to severe decrease"], [15, 30, "G4 - severely decreased"], [null, 15, "G5 - kidney failure"]],
    },
    cockcroft: {
      name: "Creatinine Clearance",
      desc: "Cockcroft-Gault",
      fields: [
        { id: "creatinine", label: "Serum Creatinine", unit: "mg/dL", type: "number" },
        { id: "age", label: "Age", unit: "years", type: "number" },
        { id: "weight", label: "Weight", unit: "kg", type: "number" },
        { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
      ],
      compute: v => [Math.round(((140 - v.age) * v.weight / (72 * v.creatinine)) * (v.sex === 0 ? 0.85 : 1)), "mL/min"],
    },
    anion_gap: {
      name: "Anion Gap",
      desc: "Albumin-corrected anion gap",
      fields: [
        { id: "na", label: "Sodium", unit: "mEq/L", type: "number" },
        { id: "cl", label: "Chloride", unit: "mEq/L", type: "number" },
        { id: "bicarb", label: "HCO₃", unit: "mEq/L", type: "number" },
        { id: "albumin", label: "Albumin", unit: "g/dL", type: "number", value: 4 },
      ],
      compute: v => {
        const raw = v.na - (v.cl + v.bicarb);
        const corrected = raw + 2.5 * (4 - (v.albumin || 4));
        return [round(corrected, 1), "mEq/L", "Raw AG " + round(raw, 1)];
      },
      bands: [[null, 12, "Normal anion gap"], [12, null, "Elevated anion gap - consider unmeasured anions / high-gap metabolic acidosis"]],
    },
    winters: {
      name: "Winter's Formula",
      desc: "Expected pCO₂ for metabolic acidosis",
      fields: [{ id: "bicarb", label: "Serum HCO₃", unit: "mEq/L", type: "number" }],
      compute: v => [Math.round(1.5 * v.bicarb + 6) + "–" + Math.round(1.5 * v.bicarb + 10), "mmHg"],
    },
    aa_gradient: {
      name: "A-a Gradient",
      desc: "Alveolar-arterial oxygen gradient",
      fields: [
        { id: "fio2", label: "FiO₂", unit: "%", type: "number", value: 21 },
        { id: "paco2", label: "PaCO₂", unit: "mmHg", type: "number" },
        { id: "pao2", label: "PaO₂", unit: "mmHg", type: "number" },
      ],
      compute: v => [round((v.fio2 / 100) * (760 - 47) - (v.paco2 / 0.8) - v.pao2, 1), "mmHg"],
      bands: [[null, 15, "Normal on room air"], [15, null, "Elevated — suggests V/Q mismatch, diffusion impairment, or shunt"]],
    },
    qtc: {
      name: "Corrected QT (QTc)",
      desc: "Bazett formula",
      fields: [
        { id: "qt", label: "QT interval", unit: "ms", type: "number" },
        { id: "rr", label: "RR interval", unit: "ms", type: "number" },
      ],
      compute: v => [Math.round(v.qt / Math.sqrt(v.rr / 1000)), "ms"],
      bands: [[null, 440, "Normal range for men"], [440, 460, "Borderline prolonged"], [460, null, "Prolonged — higher torsades risk"]],
    },
    meld: {
      name: "MELD Score",
      desc: "Model for End-Stage Liver Disease",
      fields: [
        { id: "creatinine", label: "Creatinine", unit: "mg/dL", type: "number" },
        { id: "bilirubin", label: "Bilirubin", unit: "mg/dL", type: "number" },
        { id: "inr", label: "INR", type: "number" },
        { id: "dialysis", label: "On dialysis", type: "select", options: [["0", "No"], ["1", "Yes"]] },
      ],
      compute: v => {
        const cr = v.dialysis ? 4 : Math.max(1, Math.min(v.creatinine, 4));
        const bil = Math.max(1, v.bilirubin);
        return [Math.round(3.78 * Math.log(bil) + 11.2 * Math.log(v.inr) + 9.57 * Math.log(cr) + 6.43), "points"];
      },
      bands: [[null, 10, "<10 — low short-term mortality"], [10, 20, "10–19 — about 6% 90-day mortality"], [20, 30, "20–29 — about 20% 90-day mortality"], [30, null, "≥30 — high 90-day mortality risk"]],
    },
    anc: {
      name: "Absolute Neutrophil Count",
      desc: "Calculates ANC from WBC and neutrophil percentages",
      fields: [
        { id: "wbc", label: "WBC count", unit: "10^3/uL", type: "number" },
        { id: "neutrophils", label: "Segmented neutrophils", unit: "%", type: "number" },
        { id: "bands", label: "Bands", unit: "%", type: "number", value: 0, optional: true },
      ],
      compute: v => [Math.round(v.wbc * 1000 * (((v.neutrophils || 0) + (v.bands || 0)) / 100)), "cells/uL"],
      bands: [[1500, null, "Normal or not neutropenic"], [1000, 1500, "Mild neutropenia"], [500, 1000, "Moderate neutropenia"], [null, 500, "Severe neutropenia"]],
    },
    acetaminophen_toxicity: {
      name: "Acetaminophen Toxicity Assessment",
      desc: "Screens timed acetaminophen level against treatment thresholds",
      fields: [
        { id: "dose", label: "Estimated ingestion dose", unit: "mg/kg", type: "number" },
        { id: "hours", label: "Hours since ingestion", unit: "hours", type: "number" },
        { id: "level", label: "Acetaminophen concentration", unit: "mcg/mL", type: "number" },
      ],
      compute: v => {
        const threshold = v.hours >= 4 ? 150 * Math.pow(0.5, (v.hours - 4) / 4) : 150;
        const treat = (v.hours >= 4 && v.level >= threshold) || v.dose >= 150;
        return [treat ? "Treat / toxic risk" : "Below treatment line", "", "Nomogram threshold at " + v.hours + " h: " + Math.round(threshold) + " mcg/mL"];
      },
    },
    als_adult: {
      name: "Advanced Life Support: Adult",
      desc: "Adult resuscitation medication support",
      fields: [
        { id: "weight", label: "Weight", unit: "kg", type: "number" },
        { id: "scenario", label: "Scenario", type: "select", options: [["0", "Cardiac arrest"], ["1", "Bradycardia"], ["2", "Narrow-complex tachycardia"], ["3", "Anaphylaxis IM epinephrine"]] },
      ],
      compute: v => {
        const lines = [
          "Epinephrine 1 mg IV/IO every 3-5 min",
          "Atropine 1 mg IV every 3-5 min, max 3 mg; consider pacing/pressor infusion",
          "Adenosine 6 mg rapid IV, then 12 mg if needed",
          "Epinephrine IM 0.3-0.5 mg adult dose; weight entered " + v.weight + " kg",
        ];
        return [lines[v.scenario] || lines[0], "", "Verify against local ACLS protocol and patient context."];
      },
    },
  };

  addScore("cha2ds2", "CHA₂DS₂-VASc", "AF stroke risk", [
    ["chf", "CHF / LV dysfunction", 1], ["htn", "Hypertension", 1], ["age75", "Age ≥ 75", 2],
    ["dm", "Diabetes mellitus", 1], ["stroke", "Prior stroke / TIA", 2], ["vasc", "Vascular disease", 1],
    ["age65", "Age 65–74", 1], ["female", "Female sex", 1],
  ], [[null, 1, "Low — anticoagulation usually not recommended"], [1, 2, "Intermediate — consider anticoagulation"], [2, null, "High — anticoagulation generally recommended"]]);
  addScore("gcs", "Glasgow Coma Scale", "Eye + Verbal + Motor", [
    ["eye", "Eye opening", [[4, "Spontaneous"], [3, "To voice"], [2, "To pain"], [1, "None"]]],
    ["verbal", "Verbal response", [[5, "Oriented"], [4, "Confused"], [3, "Words"], [2, "Sounds"], [1, "None"]]],
    ["motor", "Motor response", [[6, "Obeys"], [5, "Localizes"], [4, "Withdraws"], [3, "Flexion"], [2, "Extension"], [1, "None"]]],
  ], [[13, null, "Mild impairment"], [9, 13, "Moderate impairment"], [null, 9, "Severe impairment — consider airway protection if ≤8"]]);
  addScore("nihss", "NIH Stroke Scale", "Acute stroke severity", [
    ["loc", "1a. Level of consciousness", [[0, "Alert"], [1, "Not alert, arousable"], [2, "Repeated stimulation"], [3, "Coma / unresponsive"]]],
    ["loc_questions", "1b. LOC questions", [[0, "Both correct"], [1, "One correct"], [2, "Neither correct"]]],
    ["loc_commands", "1c. LOC commands", [[0, "Both correct"], [1, "One correct"], [2, "Neither correct"]]],
    ["gaze", "2. Best gaze", [[0, "Normal"], [1, "Partial gaze palsy"], [2, "Forced deviation"]]],
    ["visual", "3. Visual fields", [[0, "No visual loss"], [1, "Partial hemianopia"], [2, "Complete hemianopia"], [3, "Bilateral hemianopia / blindness"]]],
    ["facial", "4. Facial palsy", [[0, "Normal"], [1, "Minor"], [2, "Partial"], [3, "Complete"]]],
    ["arm_left", "5a. Motor arm - left", [[0, "No drift"], [1, "Drift"], [2, "Some effort against gravity"], [3, "No effort against gravity"], [4, "No movement"]]],
    ["arm_right", "5b. Motor arm - right", [[0, "No drift"], [1, "Drift"], [2, "Some effort against gravity"], [3, "No effort against gravity"], [4, "No movement"]]],
    ["leg_left", "6a. Motor leg - left", [[0, "No drift"], [1, "Drift"], [2, "Some effort against gravity"], [3, "No effort against gravity"], [4, "No movement"]]],
    ["leg_right", "6b. Motor leg - right", [[0, "No drift"], [1, "Drift"], [2, "Some effort against gravity"], [3, "No effort against gravity"], [4, "No movement"]]],
    ["ataxia", "7. Limb ataxia", [[0, "Absent"], [1, "One limb"], [2, "Two limbs"]]],
    ["sensory", "8. Sensory", [[0, "Normal"], [1, "Mild-to-moderate loss"], [2, "Severe-to-total loss"]]],
    ["language", "9. Best language", [[0, "No aphasia"], [1, "Mild-to-moderate aphasia"], [2, "Severe aphasia"], [3, "Mute/global aphasia"]]],
    ["dysarthria", "10. Dysarthria", [[0, "Normal"], [1, "Mild-to-moderate"], [2, "Severe"]]],
    ["extinction", "11. Extinction / inattention", [[0, "None"], [1, "Partial inattention"], [2, "Profound hemi-inattention"]]],
  ], [[null, 1, "0 — no stroke symptoms"], [1, 5, "1-4 — minor stroke"], [5, 16, "5-15 — moderate stroke"], [16, 21, "16-20 — moderate to severe stroke"], [21, null, "21-42 — severe stroke"]]);
  addScore("wells_dvt", "Wells Score (DVT)", "DVT pre-test probability", [
    ["cancer", "Active cancer", 1], ["paralysis", "Paralysis / cast", 1], ["bedridden", "Bedridden or surgery", 1],
    ["tenderness", "Deep vein tenderness", 1], ["swelling", "Entire leg swollen", 1], ["calf", "Calf swelling >3 cm", 1],
    ["pitting", "Pitting edema", 1], ["collateral", "Collateral veins", 1], ["alt_dx", "Alternative diagnosis as likely", -2],
  ], [[null, 1, "Low probability"], [1, 3, "Moderate probability"], [3, null, "High probability"]]);
  addScore("wells_pe", "Wells Score (PE)", "PE pre-test probability", [
    ["dvt_sx", "Clinical signs of DVT", 3], ["alt_dx", "PE more likely", 3], ["hr100", "HR > 100", 1.5],
    ["immob", "Immobilization / surgery", 1.5], ["prev_dvt", "Previous DVT / PE", 1.5], ["haemop", "Hemoptysis", 1],
    ["cancer", "Active malignancy", 1],
  ], [[null, 2, "Low probability"], [2, 6, "Moderate probability"], [6, null, "High probability"]]);
  addScore("curb65", "CURB-65", "Pneumonia severity", [
    ["confusion", "Confusion", 1], ["bun", "BUN > 19", 1], ["rr", "RR ≥ 30", 1], ["bp", "Low BP", 1], ["age65", "Age ≥ 65", 1],
  ], [[null, 1, "Low severity — outpatient treatment often appropriate"], [1, 3, "Moderate severity — consider hospital assessment"], [3, null, "Severe pneumonia — consider ICU / urgent care"]]);
  addScore("child_pugh", "Child-Pugh Score", "Liver disease severity", [
    ["bilirubin", "Bilirubin", [[1, "<2"], [2, "2–3"], [3, ">3"]]],
    ["albumin", "Albumin", [[1, ">3.5"], [2, "2.8–3.5"], [3, "<2.8"]]],
    ["pt_inr", "INR", [[1, "<1.7"], [2, "1.7–2.3"], [3, ">2.3"]]],
    ["ascites", "Ascites", [[1, "None"], [2, "Mild"], [3, "Severe"]]],
    ["encephalopathy", "Encephalopathy", [[1, "None"], [2, "Grade I–II"], [3, "Grade III–IV"]]],
  ], [[null, 7, "Class A — well compensated"], [7, 10, "Class B — significant dysfunction"], [10, null, "Class C — decompensated disease"]]);
  addScore("sofa", "SOFA Score", "Sequential organ failure", [
    ["pf", "PaO₂/FiO₂", [[0, "≥400"], [1, "300–399"], [2, "200–299"], [3, "100–199"], [4, "<100"]]],
    ["plt", "Platelets", [[0, "≥150"], [1, "100–149"], [2, "50–99"], [3, "20–49"], [4, "<20"]]],
    ["bil", "Bilirubin", [[0, "<1.2"], [1, "1.2–1.9"], [2, "2–5.9"], [3, "6–11.9"], [4, "≥12"]]],
    ["cv", "Cardiovascular", [[0, "MAP ≥70"], [1, "MAP <70"], [2, "Low pressor"], [3, "Moderate pressor"], [4, "High pressor"]]],
    ["gcs", "GCS", [[0, "15"], [1, "13–14"], [2, "10–12"], [3, "6–9"], [4, "<6"]]],
    ["cr", "Creatinine", [[0, "<1.2"], [1, "1.2–1.9"], [2, "2–3.4"], [3, "3.5–4.9"], [4, ">5"]]],
  ], [[null, 7, "Lower organ failure burden"], [7, 11, "Moderate organ failure burden"], [11, null, "High organ failure burden / mortality risk"]]);
  addScore("apgar", "APGAR Score", "Neonatal wellbeing", [
    ["activity", "Activity", [[0, "Absent"], [1, "Some flexion"], [2, "Active"]]],
    ["pulse", "Pulse", [[0, "Absent"], [1, "<100"], [2, "≥100"]]],
    ["grimace", "Grimace", [[0, "None"], [1, "Grimace"], [2, "Cry"]]],
    ["appearance", "Color", [[0, "Blue/pale"], [1, "Blue extremities"], [2, "Pink"]]],
    ["respiration", "Respiration", [[0, "Absent"], [1, "Weak"], [2, "Strong cry"]]],
  ], [[7, null, "Normal transition"], [4, 7, "Moderate concern — stimulate/support"], [null, 4, "Severely depressed — resuscitation likely needed"]]);
  addScore("news2", "NEWS2 Score", "Clinical deterioration", [
    ["rr", "Resp rate", [[3, "≤8"], [1, "9–11"], [0, "12–20"], [2, "21–24"], [3, "≥25"]]],
    ["spo2", "SpO₂", [[3, "≤91"], [2, "92–93"], [1, "94–95"], [0, "≥96"]]],
    ["sbp", "SBP", [[3, "≤90"], [2, "91–100"], [1, "101–110"], [0, "111–219"], [3, "≥220"]]],
    ["pulse", "Pulse", [[3, "≤40"], [1, "41–50"], [0, "51–90"], [1, "91–110"], [2, "111–130"], [3, "≥131"]]],
    ["temp", "Temp", [[3, "≤35"], [1, "35.1–36"], [0, "36.1–38"], [1, "38.1–39"], [2, "≥39.1"]]],
    ["acvpu", "ACVPU", [[0, "Alert"], [3, "Confusion / V / P / U"]]],
  ], [[null, 1, "Low risk — routine observations"], [1, 5, "Low-medium risk — increase observation frequency"], [5, 7, "Medium risk — urgent clinical review"], [7, null, "High risk — emergency response"]]);
  addScore("four_t", "4T Score", "Pretest probability of heparin-induced thrombocytopenia", [
    ["thrombocytopenia", "Thrombocytopenia", [[0, "Platelet fall <30% or nadir <10"], [1, "Fall 30-50% or nadir 10-19"], [2, "Fall >50% and nadir >=20"]]],
    ["timing", "Timing of platelet fall", [[0, "<4 days without recent heparin"], [1, "Unclear or >10 days"], [2, "Days 5-10 or <=1 day with recent exposure"]]],
    ["thrombosis", "Thrombosis or sequelae", [[0, "None"], [1, "Progressive/recurrent thrombosis or skin lesions"], [2, "New thrombosis, skin necrosis, or acute systemic reaction"]]],
    ["other", "Other causes of thrombocytopenia", [[0, "Definite other cause"], [1, "Possible other cause"], [2, "No apparent other cause"]]],
  ], [[null, 4, "Low probability of HIT"], [4, 6, "Intermediate probability of HIT"], [6, null, "High probability of HIT"]]);
  addScore("apache2", "APACHE II Score", "Critical illness severity score", [
    ["temperature", "Temperature", [[0, "36-38.4 C"], [1, "34-35.9 or 38.5-38.9"], [2, "32-33.9"], [3, "30-31.9 or 39-40.9"], [4, "<30 or >=41"]]],
    ["map", "Mean arterial pressure", [[0, "70-109"], [2, "50-69 or 110-129"], [3, "130-159"], [4, "<50 or >=160"]]],
    ["heart", "Heart rate", [[0, "70-109"], [2, "55-69 or 110-139"], [3, "40-54 or 140-179"], [4, "<40 or >=180"]]],
    ["resp", "Respiratory rate", [[0, "12-24"], [1, "10-11"], [2, "6-9 or 25-34"], [3, "35-49"], [4, "<6 or >=50"]]],
    ["oxygenation", "Oxygenation abnormality", [[0, "None/mild"], [1, "Mild"], [2, "Moderate"], [3, "Severe"], [4, "Very severe"]]],
    ["arterial_ph", "Arterial pH", [[0, "7.33-7.49"], [1, "7.50-7.59"], [2, "7.25-7.32"], [3, "7.15-7.24 or 7.60-7.69"], [4, "<7.15 or >=7.70"]]],
    ["sodium", "Serum sodium", [[0, "130-149"], [1, "150-154"], [2, "120-129 or 155-159"], [3, "111-119 or 160-179"], [4, "<111 or >=180"]]],
    ["potassium", "Serum potassium", [[0, "3.5-5.4"], [1, "3.0-3.4 or 5.5-5.9"], [2, "2.5-2.9"], [3, "6.0-6.9"], [4, "<2.5 or >=7.0"]]],
    ["creatinine", "Creatinine / renal failure", [[0, "0.6-1.4"], [2, "1.5-1.9"], [3, "2.0-3.4"], [4, "<0.6 or >=3.5"]]],
    ["hematocrit", "Hematocrit", [[0, "30-45.9"], [1, "46-49.9"], [2, "20-29.9 or 50-59.9"], [4, "<20 or >=60"]]],
    ["wbc", "WBC", [[0, "3-14.9"], [1, "15-19.9"], [2, "1-2.9 or 20-39.9"], [4, "<1 or >=40"]]],
    ["gcs_deficit", "GCS deficit", [[0, "GCS 15"], [3, "GCS 12"], [6, "GCS 9"], [9, "GCS 6"], [12, "GCS 3"]]],
    ["age", "Age points", [[0, "<45"], [2, "45-54"], [3, "55-64"], [5, "65-74"], [6, ">=75"]]],
    ["chronic", "Severe chronic organ insufficiency/immunocompromised", [[0, "No"], [2, "Elective postoperative"], [5, "Nonoperative or emergency postoperative"]]],
  ], [[null, 10, "Lower APACHE II severity"], [10, 20, "Moderate APACHE II severity"], [20, 30, "High APACHE II severity"], [30, null, "Very high APACHE II severity"]]);
  addScore("fracture_index_no_bmd", "Fracture Index without known BMD", "Estimates fracture risk when BMD is unavailable", [
    ["age", "Age", [[0, "<65"], [1, "65-69"], [2, "70-74"], [3, "75-79"], [4, ">=80"]]],
    ["prior", "Prior fracture after age 50", 1],
    ["mother", "Maternal hip fracture", 1],
    ["weight", "Weight <57 kg", 1],
    ["smoker", "Current smoker", 1],
    ["arms", "Needs arms to rise from chair", 1],
  ], [[null, 2, "Lower fracture risk"], [2, 4, "Intermediate fracture risk"], [4, null, "Higher fracture risk"]]);

  const shortcuts = [
    ["1", "egfr", "eGFR"], ["2", "cockcroft", "CrCl"], ["3", "anion_gap", "Anion gap"],
    ["4", "aa_gradient", "A-a"], ["5", "cha2ds2", "CHA2DS2"], ["6", "wells_pe", "Wells PE"],
    ["7", "curb65", "CURB-65"], ["8", "meld", "MELD"], ["9", "gcs", "GCS"], ["0", "bmi", "BMI"],
  ];
  const defaultShortcutTargets = shortcuts.map(([, id]) => "native:" + id);
  const appCommands = [
    { key: "F", sequence: "S", label: "Global search selected text", combo: "Ctrl+Alt+F or /", action: () => openGlobalSearch(selectedText()) },
    { key: "K", sequence: "K", label: "Command center", combo: "Ctrl+Alt+K or g k", action: () => openCommandCenter() },
    { key: "L", sequence: "L", label: "Labs reference", combo: "Ctrl+Alt+L or g l", action: () => openLabsWindow() },
    { key: "U", sequence: "U", label: "Open UpToDate", combo: "Ctrl+Alt+U or g u", action: () => navigateTo("/uptodate", "UpToDate") },
    { key: "A", sequence: "A", label: "Open AMBOSS", combo: "Ctrl+Alt+A or g a", action: () => navigateTo("/amboss", "AMBOSS") },
    { key: "Q", sequence: "Q", label: "Open Q-Bank", combo: "Ctrl+Alt+Q or g q", action: () => navigateTo("/qbank", "Q-Bank") },
    { key: "M", sequence: "C", label: "Medical calculators", combo: "Ctrl+Alt+M or g c", action: () => toggleCalcLauncher() },
    { key: "?", sequence: "?", label: "Shortcut help", combo: "Ctrl+Alt+/ or ?", action: () => openShortcutHelp() },
  ];
  const labGroups = [
    {
      name: "Serum",
      subtitle: "Chemistry, liver, lipids, iron, endocrine, immunoglobulins",
      items: [
        ["Sodium", "135-145 mEq/L"], ["Potassium", "3.5-5.0 mEq/L"], ["Chloride", "98-106 mEq/L"],
        ["Bicarbonate", "22-28 mEq/L"], ["BUN", "7-20 mg/dL"], ["Creatinine", "0.6-1.3 mg/dL"],
        ["Glucose fasting", "70-99 mg/dL"], ["Calcium", "8.5-10.5 mg/dL"], ["Magnesium", "1.7-2.2 mg/dL"],
        ["AST", "10-40 U/L"], ["ALT", "7-56 U/L"], ["Alkaline phosphatase", "44-147 U/L"],
        ["Total bilirubin", "0.1-1.2 mg/dL"], ["Albumin", "3.5-5.0 g/dL"], ["TSH", "0.4-4.0 mIU/L"],
      ],
    },
    {
      name: "Blood Gases & CSF",
      subtitle: "Arterial blood on room air plus cerebrospinal fluid",
      items: [
        ["Arterial pH", "7.35-7.45"], ["PaCO2", "35-45 mm Hg"], ["PaO2", "80-100 mm Hg"],
        ["HCO3", "22-28 mEq/L"], ["O2 saturation", "95-100%"], ["CSF opening pressure", "70-180 mm H2O"],
        ["CSF WBC", "0-5/uL"], ["CSF protein", "15-45 mg/dL"], ["CSF glucose", "40-70 mg/dL"],
      ],
    },
    {
      name: "Hematologic & Coagulation",
      subtitle: "CBC, differential, red cell indices, coagulation",
      items: [
        ["Hemoglobin male", "13.5-17.5 g/dL"], ["Hemoglobin female", "12.0-15.5 g/dL"],
        ["WBC", "4.0-11.0 x10^3/uL"], ["Platelets", "150-400 x10^3/uL"], ["MCV", "80-100 fL"],
        ["ANC", ">1500/uL"], ["PT", "11-13.5 sec"], ["INR", "0.8-1.1"], ["aPTT", "25-35 sec"],
        ["Fibrinogen", "200-400 mg/dL"], ["D-dimer", "<500 ng/mL FEU"],
      ],
    },
    {
      name: "Urine & Body Measures",
      subtitle: "Urine studies and BMI",
      items: [
        ["Urine specific gravity", "1.003-1.030"], ["Urine osmolality", "50-1200 mOsm/kg"],
        ["Urine sodium", "variable, often 20-40 mEq/L"], ["Urine protein", "<150 mg/day"],
        ["Albumin/creatinine ratio", "<30 mg/g"], ["FeNa prerenal", "<1%"], ["BMI normal", "18.5-24.9 kg/m2"],
      ],
    },
  ];
  const shiftedDigitKeys = {
    ")": "0",
    "!": "1",
    "@": "2",
    "#": "3",
    "$": "4",
    "%": "5",
    "^": "6",
    "&": "7",
    "*": "8",
    "(": "9",
  };

  const nativeAliases = [
    ["bmi", ["body mass index", "bmi"]],
    ["ibw", ["ideal body weight adult", "ideal body weight"]],
    ["bsa", ["body surface area", "bsa"]],
    ["anc", ["absolute neutrophil", "anc"]],
    ["four_t", ["4t score", "4t"]],
    ["acetaminophen_toxicity", ["acetaminophen toxicity", "acetaminophen toxicity assessment"]],
    ["als_adult", ["advanced life support adult", "advanced life support"]],
    ["apache2", ["apache ii", "apache 2"]],
    ["fracture_index_no_bmd", ["fracture index without known bone mineral density"]],
    ["egfr", ["egfr", "glomerular filtration", "ckd epi"]],
    ["cockcroft", ["cockcroft", "creatinine clearance"]],
    ["anion_gap", ["anion gap", "anion gap in hypoalbumin"]],
    ["winters", ["winter", "expected pco2"]],
    ["aa_gradient", ["a a gradient", "alveolar arterial"]],
    ["qtc", ["corrected qt", "qtc", "qt interval"]],
    ["meld", ["meld score"]],
    ["cha2ds2", ["cha2ds2", "cha2ds2 vasc", "chads vasc"]],
    ["gcs", ["glasgow coma", "gcs"]],
    ["nihss", ["nih stroke", "nihss", "nih stroke scale", "nih stroke score"]],
    ["wells_dvt", ["wells dvt", "deep vein thrombosis"]],
    ["wells_pe", ["wells pe", "pulmonary embolism"]],
    ["curb65", ["curb 65", "curb65"]],
    ["child_pugh", ["child pugh"]],
    ["sofa", ["sofa score", "sequential organ"]],
    ["apgar", ["apgar"]],
    ["news2", ["news2", "national early warning"]],
  ];

  function addScore(id, name, desc, rows, bands) {
    defs[id] = {
      name, desc,
      fields: rows.map(([fid, label, points]) => ({
        id: fid,
        label,
        type: "select",
        options: Array.isArray(points)
          ? points.map(([v, l]) => [String(v), String(v) + " — " + l])
          : [["0", "No"], [String(points), "Yes"]],
      })),
      compute: v => [round(Object.keys(v).reduce((s, k) => s + Number(v[k] || 0), 0), 1), "points"],
      bands,
    };
  }

  function round(n, places) {
    const p = Math.pow(10, places || 0);
    return Math.round(n * p) / p;
  }

  function values(panel) {
    const out = {};
    panel.querySelectorAll("[data-calc-field]").forEach(el => {
      out[el.dataset.calcField] = el.value === "" ? null : Number(el.value);
    });
    return out;
  }

  function readState() {
    try {
      return JSON.parse(sessionStorage.getItem(stateKey) || "null");
    } catch {
      return null;
    }
  }

  function writeState(id, panel) {
    try {
      sessionStorage.setItem(stateKey, JSON.stringify({
        kind: "native",
        id,
        values: values(panel),
        min: panel.classList.contains("is-min"),
        max: panel.classList.contains("is-max"),
      }));
    } catch {}
  }

  function clearState() {
    try {
      sessionStorage.removeItem(stateKey);
    } catch {}
  }

  function backendUrl() {
    const host = window.location.hostname === "localhost" ? "127.0.0.1" : window.location.hostname;
    return "http://" + host + ":8002";
  }

  function norm(s) {
    return String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, " ").replace(/\s+/g, " ").trim();
  }

  function nativeForLexi(item) {
    const title = norm(item.title);
    if (title.includes("for age")) return "";
    if (title.includes("gehan") || title.includes("du bois")) return "";
    if (title.includes("delta")) return "";
    if (title.includes("fracture index") && !title.includes("without")) return "";
    if (title.includes("framingham") && title.includes("stroke")) return "";
    if (title.includes("meldna")) return "";
    if (title.includes("cockcroft") && title.includes("with ibw")) return "";
    if (title.includes("apache ii") && title.includes("by diagnosis")) return "";
    if (title.includes("acc aha")) return "";
    const haystack = norm([item.title, item.subtitle, ...(item.categories || [])].join(" "));
    const hit = nativeAliases.find(([, aliases]) => aliases.some(alias => haystack.includes(norm(alias))));
    return hit ? hit[0] : "";
  }

  function lexiTemplateFor(item) {
    const title = item.title || "Lexi calculator";
    const key = "lexi_" + String(item.id || norm(title)).replace(/[^a-z0-9_]/gi, "_");
    const category = item.category || "Lexi calculator";
    const description = item.description || "Executable Lexi worksheet";
    const titleNorm = norm(title);
    const bySum = (name, fields, note) => ({
      name, desc: description,
      fields: fields.map((label, index) => ({ id: "f" + index, label, type: "select", options: [["0", "No"], ["1", "Yes"]] })),
      compute: v => [Object.keys(v).reduce((s, k) => s + Number(v[k] || 0), 0), "points", note || ""],
    });
    let def;
    if (titleNorm.includes("calcium correction")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "calcium", label: "Measured calcium", unit: titleNorm.includes("si units") ? "mmol/L" : "mg/dL", type: "number" },
          { id: "albumin", label: "Albumin", unit: titleNorm.includes("si units") ? "g/L" : "g/dL", type: "number" },
        ],
        compute: v => titleNorm.includes("si units")
          ? [round(v.calcium + 0.02 * (40 - v.albumin), 2), "mmol/L", "Corrected Ca = Ca + 0.02 x (40 - albumin g/L)"]
          : [round(v.calcium + 0.8 * (4 - v.albumin), 2), "mg/dL", "Corrected Ca = Ca + 0.8 x (4 - albumin g/dL)"],
      };
    } else if (titleNorm.includes("anion gap") && (titleNorm.includes("delta delta") || titleNorm.includes("delta ratio") || titleNorm.includes("delta gradient"))) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "na", label: "Sodium", unit: "mEq/L", type: "number" },
          { id: "cl", label: "Chloride", unit: "mEq/L", type: "number" },
          { id: "bicarb", label: "HCO3", unit: "mEq/L", type: "number" },
        ],
        compute: v => {
          const ag = v.na - v.cl - v.bicarb;
          const deltaAg = ag - 12;
          const deltaBicarb = 24 - v.bicarb;
          return titleNorm.includes("ratio")
            ? [round(deltaAg / deltaBicarb, 2), "ratio", "AG " + round(ag, 1) + "; delta AG " + round(deltaAg, 1)]
            : [round(deltaAg - deltaBicarb, 1), "mEq/L", "AG " + round(ag, 1) + "; delta-delta gradient"];
        },
      };
    } else if (titleNorm.includes("fractional excretion of sodium")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "una", label: "Urine sodium", type: "number" }, { id: "pna", label: "Plasma sodium", type: "number" },
          { id: "ucr", label: "Urine creatinine", type: "number" }, { id: "pcr", label: "Plasma creatinine", type: "number" },
        ],
        compute: v => [round(((v.una * v.pcr) / (v.pna * v.ucr)) * 100, 2), "%", "FENa = (UNa x PCr)/(PNa x UCr) x 100"],
      };
    } else if (titleNorm.includes("osmolal") || titleNorm.includes("osmolality")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "sodium", label: "Sodium", unit: "mEq/L", type: "number" }, { id: "glucose", label: "Glucose", unit: "mg/dL", type: "number" },
          { id: "bun", label: "BUN", unit: "mg/dL", type: "number" }, { id: "ethanol", label: "Ethanol", unit: "mg/dL", type: "number", value: 0, optional: true },
          { id: "measured", label: "Measured osmolality", unit: "mOsm/kg", type: "number", value: 0, optional: true },
        ],
        compute: v => {
          const calc = 2 * v.sodium + v.glucose / 18 + v.bun / 2.8 + (v.ethanol || 0) / 3.7;
          return v.measured ? [round(v.measured - calc, 1), "mOsm/kg gap", "Calculated osmolality " + round(calc, 1)] : [round(calc, 1), "mOsm/kg", "Calculated serum osmolality"];
        },
      };
    } else if (titleNorm.includes("sodium correction")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "sodium", label: "Measured sodium", unit: "mEq/L", type: "number" },
          { id: "glucose", label: "Glucose", unit: "mg/dL", type: "number" },
          { id: "factor", label: "Correction factor", type: "select", options: [["1.6", "1.6 mEq/L"], ["2.4", "2.4 mEq/L"]] },
        ],
        compute: v => [round(v.sodium + v.factor * ((v.glucose - 100) / 100), 1), "mEq/L", "Corrected sodium in hyperglycemia"],
      };
    } else if (titleNorm.includes("sodium deficit")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "current", label: "Current sodium", unit: "mEq/L", type: "number" },
          { id: "target", label: "Target sodium", unit: "mEq/L", type: "number", value: 135 },
          { id: "tbw", label: "TBW fraction", type: "select", options: [["0.6", "0.6 adult male / child"], ["0.5", "0.5 adult female / older male"], ["0.45", "0.45 older female"]] },
        ],
        compute: v => [round((v.target - v.current) * v.weight * v.tbw, 0), "mEq Na", "Na deficit = TBW x (target Na - current Na)"],
      };
    } else if (titleNorm.includes("water deficit") || titleNorm.includes("hypernatremia")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "sodium", label: "Current sodium", unit: "mEq/L", type: "number" },
          { id: "target", label: "Target sodium", unit: "mEq/L", type: "number", value: 140 },
          { id: "tbw", label: "TBW fraction", type: "select", options: [["0.6", "0.6 adult male / child"], ["0.5", "0.5 adult female / older male"], ["0.45", "0.45 older female"]] },
        ],
        compute: v => [round(v.tbw * v.weight * ((v.sodium / v.target) - 1), 2), "L free water", "Water deficit = TBW x weight x ((Na/target Na)-1)"],
      };
    } else if (titleNorm.includes("hyponatremia correction infusate rate")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "current", label: "Current sodium", unit: "mEq/L", type: "number" },
          { id: "infusate", label: "Infusate sodium", unit: "mEq/L", type: "number", value: 513 },
          { id: "rate", label: "Infusion rate", unit: "mL/hr", type: "number" },
          { id: "tbw", label: "TBW fraction", type: "select", options: [["0.6", "0.6"], ["0.5", "0.5"], ["0.45", "0.45"]] },
        ],
        compute: v => [round(((v.infusate - v.current) / (v.tbw * v.weight + 1)) * (v.rate / 1000), 2), "mEq/L/hr", "Adrogue-Madias estimate"],
      };
    } else if (titleNorm.includes("du bois")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
        ],
        compute: v => [round(0.007184 * Math.pow(v.height, 0.725) * Math.pow(v.weight, 0.425), 2), "m²", "BSA = 0.007184 x height^0.725 x weight^0.425"],
      };
    } else if (titleNorm.includes("gehan")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
        ],
        compute: v => [round(0.0235 * Math.pow(v.height, 0.42246) * Math.pow(v.weight, 0.51456), 2), "m²", "Gehan and George BSA formula"],
      };
    } else if (titleNorm.includes("adjusted body weight")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "actual", label: "Actual body weight", unit: "kg", type: "number" },
          { id: "ideal", label: "Ideal body weight", unit: "kg", type: "number" },
          { id: "factor", label: "Correction factor", type: "select", options: [["0.4", "0.4 common dosing factor"], ["0.3", "0.3"], ["0.5", "0.5"]] },
        ],
        compute: v => [round(v.ideal + v.factor * (v.actual - v.ideal), 1), "kg", "AdjBW = IBW + factor x (actual - IBW)"],
      };
    } else if ((titleNorm.includes("ideal body weight") || titleNorm.includes("dosing weight")) && !titleNorm.includes("pediatric")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "actual", label: "Actual body weight", unit: "kg", type: "number", value: 0, optional: true },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const inches = v.height / 2.54;
          const ibw = (v.sex === 1 ? 50 : 45.5) + 2.3 * Math.max(0, inches - 60);
          return [round(ibw, 1), "kg IBW", v.actual ? "Actual body weight is " + round((v.actual / ibw) * 100, 0) + "% of IBW" : "Devine adult IBW"];
        },
      };
    } else if (titleNorm.includes("basal energy")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => [round(v.sex === 1 ? 88.362 + 13.397 * v.weight + 4.799 * v.height - 5.677 * v.age : 447.593 + 9.247 * v.weight + 3.098 * v.height - 4.33 * v.age, 0), "kcal/day", "Harris-Benedict basal energy estimate"],
      };
    } else if (titleNorm.includes("lean body weight")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const bmi = v.weight / Math.pow(v.height / 100, 2);
          const lbw = v.sex === 1 ? (9270 * v.weight) / (6680 + 216 * bmi) : (9270 * v.weight) / (8780 + 244 * bmi);
          return [round(lbw, 1), "kg", "Janmahasatian lean body weight estimate"];
        },
      };
    } else if (titleNorm.includes("maintenance fluid")) {
      def = {
        name: title, desc: description,
        fields: [{ id: "weight", label: "Weight", unit: "kg", type: "number" }],
        compute: v => {
          const hourly = v.weight <= 10 ? 4 * v.weight : v.weight <= 20 ? 40 + 2 * (v.weight - 10) : 60 + v.weight - 20;
          return [round(hourly, 0), "mL/hr", round(hourly * 24, 0) + " mL/day by 4-2-1 rule"];
        },
      };
    } else if (titleNorm.includes("cockcroft") && titleNorm.includes("with ibw")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "creatinine", label: "Serum creatinine", unit: titleNorm.includes("si units") ? "umol/L" : "mg/dL", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const cr = titleNorm.includes("si units") ? v.creatinine / 88.4 : v.creatinine;
          const ibw = (v.sex === 1 ? 50 : 45.5) + 2.3 * Math.max(0, v.height / 2.54 - 60);
          return [round(((140 - v.age) * ibw * (v.sex === 0 ? 0.85 : 1)) / (72 * cr), 0), "mL/min", "IBW " + round(ibw, 1) + " kg used"];
        },
      };
    } else if (titleNorm.includes("cystatin c") && !titleNorm.includes("w cystatin")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "cystatin", label: "Cystatin C", unit: "mg/L", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const x = v.cystatin / 0.8;
          return [round(133 * Math.pow(Math.min(x, 1), -0.499) * Math.pow(Math.max(x, 1), -1.328) * Math.pow(0.996, v.age) * (v.sex === 0 ? 0.932 : 1), 0), "mL/min/1.73m²", "CKD-EPI 2012 cystatin C equation"];
        },
      };
    } else if (titleNorm.includes("w cystatin")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "creatinine", label: "Serum creatinine", unit: "mg/dL", type: "number" },
          { id: "cystatin", label: "Cystatin C", unit: "mg/L", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const k = v.sex === 1 ? 0.9 : 0.7;
          const a = v.sex === 1 ? -0.219 : -0.248;
          const scr = v.creatinine / k;
          const scys = v.cystatin / 0.8;
          return [round(135 * Math.pow(Math.min(scr, 1), a) * Math.pow(Math.max(scr, 1), -0.544) * Math.pow(Math.min(scys, 1), -0.323) * Math.pow(Math.max(scys, 1), -0.778) * Math.pow(0.9961, v.age) * (v.sex === 0 ? 0.963 : 1), 0), "mL/min/1.73m²", "CKD-EPI 2021 creatinine-cystatin C equation"];
        },
      };
    } else if ((titleNorm.includes("ckd epi") || titleNorm.includes("glomerular filtration rate by ckd")) && !titleNorm.includes("cystatin")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "creatinine", label: "Serum creatinine", unit: "mg/dL", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => {
          const k = v.sex === 1 ? 0.9 : 0.7;
          const a = v.sex === 1 ? -0.302 : -0.241;
          const x = v.creatinine / k;
          return [round(142 * Math.pow(Math.min(x, 1), a) * Math.pow(Math.max(x, 1), -1.2) * Math.pow(0.9938, v.age) * (v.sex === 0 ? 1.012 : 1), 0), "mL/min/1.73m²", "2021 CKD-EPI creatinine equation"];
        },
      };
    } else if (titleNorm.includes("mdrd")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "creatinine", label: "Serum creatinine", unit: "mg/dL", type: "number" },
          { id: "age", label: "Age", unit: "years", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
          { id: "black", label: "Black race coefficient", type: "select", options: [["0", "No"], ["1", "Yes"]] },
        ],
        compute: v => [round(175 * Math.pow(v.creatinine, -1.154) * Math.pow(v.age, -0.203) * (v.sex === 0 ? 0.742 : 1) * (v.black ? 1.212 : 1), 0), "mL/min/1.73m²", "MDRD IDMS-traceable equation"],
      };
    } else if (titleNorm.includes("schwartz")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "height", label: "Height", unit: "cm", type: "number" },
          { id: "creatinine", label: "Serum creatinine", unit: "mg/dL", type: "number" },
          { id: "k", label: "Schwartz constant", type: "select", options: [["0.413", "0.413 bedside Schwartz"], ["0.55", "0.55"], ["0.7", "0.70"]] },
        ],
        compute: v => [round((v.k * v.height) / v.creatinine, 0), "mL/min/1.73m²", "Schwartz eGFR = k x height / SCr"],
      };
    } else if (titleNorm.includes("fractional excretion of urate")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "uurate", label: "Urine urate", type: "number" }, { id: "purate", label: "Plasma urate", type: "number" },
          { id: "ucr", label: "Urine creatinine", type: "number" }, { id: "pcr", label: "Plasma creatinine", type: "number" },
        ],
        compute: v => [round(((v.uurate * v.pcr) / (v.purate * v.ucr)) * 100, 2), "%", "FE urate"],
      };
    } else if (titleNorm.includes("transtubular potassium gradient")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "urineK", label: "Urine potassium", type: "number" }, { id: "serumK", label: "Serum potassium", type: "number" },
          { id: "urineOsm", label: "Urine osmolality", type: "number" }, { id: "serumOsm", label: "Serum osmolality", type: "number" },
        ],
        compute: v => [round((v.urineK / v.serumK) / (v.urineOsm / v.serumOsm), 1), "", "TTKG"],
      };
    } else if (titleNorm.includes("henderson")) {
      def = {
        name: title, desc: description,
        fields: [{ id: "bicarb", label: "Bicarbonate", unit: "mEq/L", type: "number" }, { id: "pco2", label: "pCO2", unit: "mmHg", type: "number" }],
        compute: v => [round(6.1 + Math.log10(v.bicarb / (0.03 * v.pco2)), 2), "pH", "Henderson-Hasselbalch"],
      };
    } else if (titleNorm.includes("phenytoin") && titleNorm.includes("free")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "total", label: "Total phenytoin", unit: "mcg/mL", type: "number" },
          { id: "albumin", label: "Albumin", unit: "g/dL", type: "number" },
          { id: "renal", label: "Renal failure/uremia", type: "select", options: [["0", "No"], ["1", "Yes"]] },
        ],
        compute: v => [round(v.total / ((v.renal ? 0.1 : 0.2) * v.albumin + 0.1), 1), "mcg/mL corrected total", "Sheiner-Tozer correction"],
      };
    } else if (titleNorm.includes("protein excretion")) {
      def = {
        name: title, desc: description,
        fields: [{ id: "protein", label: "Urine protein", unit: "mg/dL", type: "number" }, { id: "creatinine", label: "Urine creatinine", unit: "mg/dL", type: "number" }],
        compute: v => [round((v.protein / v.creatinine) * 1000, 0), "mg/g creatinine", "Spot urine protein/creatinine estimate"],
      };
    } else if (titleNorm.includes("temperature")) {
      def = {
        name: title, desc: description,
        fields: [{ id: "value", label: "Temperature", type: "number" }, { id: "direction", label: "Convert", type: "select", options: [["0", "C to F"], ["1", "F to C"]] }],
        compute: v => v.direction === 0 ? [round((v.value * 9) / 5 + 32, 1), "°F"] : [round(((v.value - 32) * 5) / 9, 1), "°C"],
      };
    } else if (titleNorm === "unit conversions length") {
      def = { name: title, desc: description, fields: [{ id: "cm", label: "Centimeters", unit: "cm", type: "number" }], compute: v => [round(v.cm / 2.54, 2), "inches"] };
    } else if (titleNorm === "unit conversions weight") {
      def = { name: title, desc: description, fields: [{ id: "kg", label: "Kilograms", unit: "kg", type: "number" }], compute: v => [round(v.kg * 2.20462, 2), "lb"] };
    } else if (titleNorm.includes("dose") || titleNorm.includes("infusion") || titleNorm.includes("drip") || titleNorm.includes("dosing") || category.includes("Dosing")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "weight", label: "Weight", unit: "kg", type: "number" },
          { id: "dose", label: "Ordered dose", unit: "mcg/kg/min", type: "number" },
          { id: "concentration", label: "Concentration", unit: "mg/mL", type: "number" },
        ],
        compute: v => [round((v.dose * v.weight * 60) / (v.concentration * 1000), 2), "mL/hr", "Rate for mcg/kg/min order with mg/mL concentration. Adjust units before use."],
      };
    } else if (titleNorm.includes("growth") || titleNorm.includes("percentile") || titleNorm.includes("cdc") || titleNorm.includes("who")) {
      def = {
        name: title, desc: description,
        fields: [
          { id: "age", label: "Age", unit: "months", type: "number" },
          { id: "measurement", label: "Measurement", type: "number" },
          { id: "sex", label: "Sex", type: "select", options: [["0", "Female"], ["1", "Male"]] },
        ],
        compute: v => [String(v.measurement) + " at " + String(v.age) + " months", "", "Growth percentile lookup tables are not embedded; value is captured for note export."],
      };
    } else if (titleNorm.includes("chads2")) {
      def = bySum(title, ["CHF", "Hypertension", "Age >=75", "Diabetes", "Prior stroke/TIA"], "CHADS2 stroke risk score; prior stroke/TIA counts as 2 in the full score.");
    } else if (titleNorm.includes("has bled")) {
      def = bySum(title, ["Hypertension", "Abnormal renal/liver function", "Stroke", "Bleeding", "Labile INR", "Elderly", "Drugs/alcohol"], "Higher scores indicate higher bleeding risk.");
    } else {
      def = {
        name: title, desc: description,
        fields: [
          { id: "primary", label: "Primary value", type: "number" },
          { id: "secondary", label: "Secondary value", type: "number", value: 0, optional: true },
        ],
        compute: v => [round((v.primary || 0) + (v.secondary || 0), 2), "recorded value", "Lexi payload formula is not decoded; this worksheet captures values and exports a note."],
      };
    }
    def.id = key;
    return [key, def];
  }

  function readLexiFavorites() {
    try {
      return new Set(JSON.parse(localStorage.getItem(lexiFavoriteKey) || "[]"));
    } catch {
      return new Set();
    }
  }

  function writeLexiFavorites(favorites) {
    try {
      localStorage.setItem(lexiFavoriteKey, JSON.stringify([...favorites]));
    } catch {}
  }

  function readShortcutTargets() {
    try {
      const parsed = JSON.parse(localStorage.getItem(shortcutKey) || "null");
      if (Array.isArray(parsed)) {
        return defaultShortcutTargets.map((fallback, i) => {
          const value = parsed[i];
          if (typeof value !== "string" || !value) return fallback;
          return value.includes(":") ? value : "native:" + value;
        });
      }
    } catch {}
    return [...defaultShortcutTargets];
  }

  function writeShortcutTargets(targets) {
    try {
      localStorage.setItem(shortcutKey, JSON.stringify(targets.slice(0, 10)));
    } catch {}
  }

  function targetLabel(target) {
    const [kind, id] = String(target || "").split(":");
    if (kind === "native" && defs[id]) return defs[id].name;
    if (kind === "lexi") {
      const item = lexiCatalog.find(calc => String(calc.id) === String(id));
      return item ? item.title : "Lexi calculator";
    }
    return "Calculator";
  }

  function openTarget(target) {
    const [kind, id] = String(target || "").split(":");
    if (kind === "native" && defs[id]) {
      open(id);
      return;
    }
    if (kind === "lexi") {
      const item = lexiCatalog.find(calc => String(calc.id) === String(id));
      if (item) {
        openLexi(item);
        return;
      }
      if (!lexiLoaded) {
        loadLexiCatalog().then(list => {
          const loadedItem = list.find(calc => String(calc.id) === String(id));
          if (loadedItem) openLexi(loadedItem);
        });
      }
    }
  }

  function publishCalcApi() {
    window.medosCalc = {
      openTarget,
      readShortcutTargets,
      targetLabel,
      refreshShortcuts: () => {
        renderShortcutGrid();
        renderShortcutEditor();
      },
    };
    window.dispatchEvent(new CustomEvent("medos:calc-runtime-ready"));
  }

  function selectedText() {
    const selection = window.getSelection ? String(window.getSelection()) : "";
    return selection.replace(/\s+/g, " ").trim().slice(0, 160);
  }

  function navigateTo(href, title) {
    window.dispatchEvent(new CustomEvent("TabBar:open", { detail: { href, title } }));
  }

  function toggleCalcLauncher() {
    document.getElementById("medos-calc-launcher")?.remove();
  }

  function closeUtilityWindow(id) {
    const panel = document.getElementById(id);
    if (panel) panel.remove();
  }

  function makeUtilityWindow(id, title, bodyHtml, wide) {
    closeUtilityWindow(id);
    const panel = document.createElement("section");
    panel.id = id;
    panel.className = "mcalc-utility-window" + (wide ? " is-wide" : "");
    panel.innerHTML = `
      <div class="mcalc-titlebar">
        <strong>${escapeHtml(title)}</strong>
        <button type="button" data-mcalc-util-min title="Minimize">_</button>
        <button type="button" data-mcalc-util-close title="Close">×</button>
      </div>
      <div class="mcalc-utility-body">${bodyHtml}</div>`;
    document.body.appendChild(panel);
    panel.querySelector("[data-mcalc-util-close]").onclick = () => panel.remove();
    panel.querySelector("[data-mcalc-util-min]").onclick = () => panel.classList.toggle("is-min");
    return panel;
  }

  function commandButton(label, combo, action) {
    return `<button type="button" data-mcalc-command="${escapeHtml(label)}"><span>${escapeHtml(label)}</span><kbd>${escapeHtml(combo)}</kbd></button>`;
  }

  function openCommandCenter() {
    const panel = makeUtilityWindow("medos-command-center", "Command center", `
      <div class="mcalc-command-search">
        <input data-mcalc-command-query type="search" placeholder="Search MedOS, or type a topic">
        <button type="button" data-mcalc-command-search>Search</button>
      </div>
      <div class="mcalc-command-grid">
        ${appCommands.map(c => commandButton(c.label, c.combo, c.key)).join("")}
      </div>`, true);
    const input = panel.querySelector("[data-mcalc-command-query]");
    const runSearch = () => openGlobalSearch(input.value.trim() || selectedText());
    input.focus();
    panel.querySelector("[data-mcalc-command-search]").onclick = runSearch;
    input.addEventListener("keydown", event => {
      if (event.key === "Enter") runSearch();
      if (event.key === "Escape") panel.remove();
    });
    panel.querySelectorAll("[data-mcalc-command]").forEach((button, index) => {
      button.addEventListener("click", () => appCommands[index]?.action());
    });
  }

  function openShortcutHelp() {
    makeUtilityWindow("medos-shortcut-help", "MedOS shortcuts", `
      <div class="mcalc-help-grid">
        ${appCommands.map(c => `<div><kbd>${escapeHtml(c.combo)}</kbd><span>${escapeHtml(c.label)}</span></div>`).join("")}
        <div><kbd>Ctrl+Alt+1..0</kbd><span>Open one of the 10 calculator shortcut slots</span></div>
        <div><kbd>Alt+Shift+1..0</kbd><span>Alternate calculator shortcut combo</span></div>
      </div>`, false);
  }

  async function fetchGlobalSearch(q) {
    const params = new URLSearchParams({ q, scopes: "all", grouped: "false", limit: "18" });
    let res = await fetch(backendUrl() + "/search?" + params.toString(), { cache: "no-store" });
    if (!res.ok && window.location.hostname !== "127.0.0.1") {
      res = await fetch("http://127.0.0.1:8002/search?" + params.toString(), { cache: "no-store" });
    }
    if (!res.ok) throw new Error("search failed");
    return res.json();
  }

  function resultHref(item) {
    return item && item.href ? String(item.href) : "";
  }

  function renderSearchResults(panel, data) {
    const list = panel.querySelector("[data-mcalc-global-results]");
    const status = panel.querySelector("[data-mcalc-global-status]");
    const results = Array.isArray(data?.results) ? data.results : [];
    status.textContent = results.length ? `${results.length} results` : "No results";
    list.innerHTML = results.map((item, index) => `
      <button type="button" data-mcalc-global-result="${index}">
        <strong>${escapeHtml(item.title || "Untitled")}</strong>
        <small>${escapeHtml(item.subtitle || item.scope || item.kind || "")}</small>
      </button>`).join("");
    list.querySelectorAll("[data-mcalc-global-result]").forEach((button, index) => {
      button.addEventListener("click", () => {
        const href = resultHref(results[index]);
        if (href) navigateTo(href, results[index].title);
        panel.remove();
      });
    });
  }

  function openGlobalSearch(initial) {
    const panel = makeUtilityWindow("medos-global-search", "Global search", `
      <div class="mcalc-command-search">
        <input data-mcalc-global-query type="search" placeholder="Search UpToDate, AMBOSS, books, Q-Bank, calculators">
        <button type="button" data-mcalc-global-run>Search</button>
      </div>
      <div data-mcalc-global-status class="mcalc-global-status">Type a term and press Enter</div>
      <div data-mcalc-global-results class="mcalc-global-results"></div>`, true);
    const input = panel.querySelector("[data-mcalc-global-query]");
    const run = async () => {
      const q = input.value.trim();
      if (!q) return;
      panel.querySelector("[data-mcalc-global-status]").textContent = "Searching...";
      try {
        renderSearchResults(panel, await fetchGlobalSearch(q));
      } catch {
        panel.querySelector("[data-mcalc-global-status]").textContent = "Search backend unavailable";
      }
    };
    input.value = initial || "";
    panel.querySelector("[data-mcalc-global-run]").onclick = run;
    input.addEventListener("keydown", event => {
      if (event.key === "Enter") run();
      if (event.key === "Escape") panel.remove();
    });
    input.focus();
    input.select();
    if (input.value.trim()) run();
  }

  function openLabsWindow() {
    const panel = makeUtilityWindow("medos-labs-window", "Labs reference", `
      <div class="mcalc-labs-toolbar">
        <input data-mcalc-labs-search type="search" placeholder="Filter labs">
        <button type="button" data-mcalc-labs-copy>Copy visible</button>
      </div>
      <div class="mcalc-lab-groups">
        ${labGroups.map((group, groupIndex) => `
          <details class="mcalc-lab-group" open>
            <summary><strong>${escapeHtml(group.name)}</strong><small>${escapeHtml(group.subtitle)}</small></summary>
            <div>
              ${group.items.map(([name, range], itemIndex) => `
                <button type="button" data-lab-row="${groupIndex}:${itemIndex}" data-lab-text="${escapeHtml((name + " " + range).toLowerCase())}">
                  <span>${escapeHtml(name)}</span><b>${escapeHtml(range)}</b>
                </button>`).join("")}
            </div>
          </details>`).join("")}
      </div>`, true);
    const input = panel.querySelector("[data-mcalc-labs-search]");
    const filter = () => {
      const q = norm(input.value);
      panel.querySelectorAll("[data-lab-row]").forEach(row => {
        const text = norm(row.getAttribute("data-lab-text") || "");
        row.style.display = !q || q.split(" ").every(token => text.includes(token)) ? "" : "none";
      });
    };
    input.addEventListener("input", filter);
    input.addEventListener("keydown", event => {
      if (event.key === "Escape") panel.remove();
    });
    panel.querySelector("[data-mcalc-labs-copy]").onclick = () => {
      const visible = [...panel.querySelectorAll("[data-lab-row]")]
        .filter(row => row.style.display !== "none")
        .map(row => `${row.querySelector("span")?.textContent}: ${row.querySelector("b")?.textContent}`)
        .join("\n");
      navigator.clipboard?.writeText(visible);
    };
    input.focus();
  }

  function appCommandFromEvent(event) {
    return null;
  }

  function isEditableTarget(target) {
    const el = target && target.nodeType === 1 ? target : null;
    if (!el) return false;
    const tag = String(el.tagName || "").toLowerCase();
    return tag === "input" || tag === "textarea" || tag === "select" || el.isContentEditable || !!el.closest("[contenteditable='true']");
  }

  let pendingSequence = "";
  let pendingSequenceTimer = 0;

  function clearPendingSequence() {
    pendingSequence = "";
    if (pendingSequenceTimer) window.clearTimeout(pendingSequenceTimer);
    pendingSequenceTimer = 0;
  }

  function runShortcutAction(event, action) {
    event.preventDefault();
    event.stopPropagation();
    if (event.stopImmediatePropagation) event.stopImmediatePropagation();
    action();
  }

  function handleSequenceShortcut(event) {
    return false;
  }

  function shortcutIndexFromEvent(event) {
    const hasShortcutModifier = event.altKey && (event.ctrlKey || event.shiftKey || event.metaKey);
    if (!hasShortcutModifier) return -1;

    let digit = "";
    if (/^Digit[0-9]$/.test(event.code || "")) digit = event.code.slice(5);
    else if (/^Numpad[0-9]$/.test(event.code || "")) digit = event.code.slice(6);
    else if (/^[0-9]$/.test(event.key || "")) digit = event.key;
    else digit = shiftedDigitKeys[event.key] || "";

    if (!digit) return -1;
    const index = digit === "0" ? 9 : Number(digit) - 1;
    return index >= 0 && index < 10 ? index : -1;
  }

  function handleGlobalShortcut(event) {
    if (event.repeat) return;
    if (handleSequenceShortcut(event)) return;
    const command = appCommandFromEvent(event);
    if (command) {
      runShortcutAction(event, command.action);
      return;
    }
    const index = shortcutIndexFromEvent(event);
    if (index < 0) return;
    runShortcutAction(event, () => openTarget(readShortcutTargets()[index] || defaultShortcutTargets[index]));
  }

  async function loadLexiCatalog() {
    if (lexiLoaded) return lexiCatalog;
    const status = document.querySelector("[data-mcalc-lexi-status]");
    if (status) status.textContent = "Loading Lexi calculators...";
    try {
      let res = await fetch("/api/lexi-calc/list?limit=250", { cache: "no-store" });
      if (!res.ok) res = await fetch(backendUrl() + "/lexi/calc/list?limit=250", { cache: "no-store" });
      const data = await res.json();
      lexiCatalog = Array.isArray(data.results) ? data.results : [];
    } catch {
      lexiCatalog = [];
    }
    lexiLoaded = true;
    renderShortcutGrid();
    renderShortcutEditor();
    renderLexiCatalog();
    const active = readState();
    if (active && active.kind === "lexi") restoreLexi(active);
    return lexiCatalog;
  }

  function renderFields(def, initialValues) {
    return def.fields.map(f => {
      const label = escapeHtml(f.label + (f.unit ? " (" + f.unit + ")" : ""));
      const current = initialValues && initialValues[f.id] != null ? initialValues[f.id] : (f.value || "");
      if (f.type === "select") {
        return `<label class="mcalc-field"><span>${label}</span><select data-calc-field="${f.id}">${f.options.map(o => `<option value="${o[0]}"${String(current) === String(o[0]) ? " selected" : ""}>${escapeHtml(o[1])}</option>`).join("")}</select></label>`;
      }
      return `<label class="mcalc-field"><span>${label}</span><input data-calc-field="${f.id}" type="number" step="any" value="${escapeHtml(current)}" placeholder="required"></label>`;
    }).join("");
  }

  function open(id, options) {
    const def = defs[id];
    if (!def) return;
    const restored = options && options.state ? options.state : {};
    let panel = document.getElementById("medos-calc-compose");
    if (panel) panel.remove();
    panel = document.createElement("section");
    panel.id = "medos-calc-compose";
    panel.className = "mcalc-window";
    panel.innerHTML = `
      <div class="mcalc-titlebar">
        <strong>${escapeHtml(def.name)}</strong>
        <button type="button" data-mcalc-min title="Minimize">_</button>
        <button type="button" data-mcalc-max title="Expand">□</button>
        <button type="button" data-mcalc-close title="Close">×</button>
      </div>
      <div class="mcalc-body">
        <p>${escapeHtml(def.desc || "")}</p>
        ${renderFields(def, restored.values || {})}
        <div class="mcalc-result"><span data-mcalc-value>Enter values</span><small data-mcalc-unit></small><em data-mcalc-note></em><button type="button" data-mcalc-copy>Copy note</button></div>
      </div>`;
    document.body.appendChild(panel);
    if (restored.min) panel.classList.add("is-min");
    if (restored.max) panel.classList.add("is-max");
    update(panel, def);
    writeState(id, panel);
    panel.querySelectorAll("[data-calc-field]").forEach(el => {
      const handle = () => {
        update(panel, def);
        writeState(id, panel);
      };
      el.addEventListener("input", handle);
      el.addEventListener("change", handle);
    });
    panel.querySelector("[data-mcalc-close]").onclick = () => {
      panel.remove();
      clearState();
    };
    panel.querySelector("[data-mcalc-min]").onclick = () => {
      panel.classList.toggle("is-min");
      writeState(id, panel);
    };
    panel.querySelector("[data-mcalc-max]").onclick = () => {
      panel.classList.toggle("is-max");
      writeState(id, panel);
    };
    panel.querySelector("[data-mcalc-copy]").onclick = () => copyNativeNote(panel, def);
  }

  function openLexi(item, options) {
    const nativeId = nativeForLexi(item);
    if (nativeId && defs[nativeId]) {
      open(nativeId, options);
      return;
    }
    const [id, def] = lexiTemplateFor(item);
    defs[id] = def;
    open(id, options);
  }

  function writeLexiState(item, panel) {
    try {
      sessionStorage.setItem(stateKey, JSON.stringify({
        kind: "lexi",
        id: item.id,
        title: item.title,
        category: item.category,
        categories: item.categories || [],
        subtitle: item.subtitle || "",
        min: panel.classList.contains("is-min"),
        max: panel.classList.contains("is-max"),
      }));
    } catch {}
  }

  function restoreLexi(active) {
    const item = lexiCatalog.find(calc => String(calc.id) === String(active.id)) || active;
    openLexi(item, { state: active });
  }

  function update(panel, def) {
    const v = values(panel);
    const needed = def.fields.filter(f => f.type !== "select" && !f.optional).every(f => Number.isFinite(v[f.id]) && v[f.id] > 0);
    if (!needed) return;
    try {
      const [value, unit, note] = def.compute(v);
      panel.querySelector("[data-mcalc-value]").textContent = value;
      panel.querySelector("[data-mcalc-unit]").textContent = unit || "";
      const interpretation = interpretationFor(def, value);
      panel.querySelector("[data-mcalc-note]").textContent = [note, interpretation].filter(Boolean).join(" · ");
    } catch {}
  }

  function fieldNoteValue(def, field, value) {
    if (value == null || value === "" || !Number.isFinite(Number(value))) return "not entered";
    if (field.type === "select") {
      const option = (field.options || []).find(o => Number(o[0]) === Number(value));
      return option ? option[1] : String(value);
    }
    return String(value) + (field.unit ? " " + field.unit : "");
  }

  function nativeNoteText(panel, def) {
    const v = values(panel);
    const value = panel.querySelector("[data-mcalc-value]").textContent.trim();
    const unit = panel.querySelector("[data-mcalc-unit]").textContent.trim();
    const note = panel.querySelector("[data-mcalc-note]").textContent.trim();
    const lines = [
      def.name,
      ...def.fields.map(field => field.label + ": " + fieldNoteValue(def, field, v[field.id])),
      "Result: " + [value, unit].filter(Boolean).join(" "),
    ];
    if (note) lines.push("Interpretation: " + note);
    return lines.join("\n");
  }

  async function copyNativeNote(panel, def) {
    const needed = def.fields.filter(f => f.type !== "select" && !f.optional).every(f => {
      const el = panel.querySelector(`[data-calc-field="${f.id}"]`);
      return el && el.value !== "";
    });
    if (!needed) return;
    await copyText(nativeNoteText(panel, def));
    const button = panel.querySelector("[data-mcalc-copy]");
    if (!button) return;
    button.textContent = "Copied";
    window.setTimeout(() => { button.textContent = "Copy note"; }, 1200);
  }

  async function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      return;
    }
    const textarea = document.createElement("textarea");
    textarea.value = text;
    textarea.style.position = "fixed";
    textarea.style.left = "-9999px";
    document.body.appendChild(textarea);
    textarea.focus();
    textarea.select();
    document.execCommand("copy");
    textarea.remove();
  }

  function interpretationFor(def, value) {
    const numeric = Number(value);
    if (!def.bands || !Number.isFinite(numeric)) return "";
    const band = def.bands.find(([min, max]) => (min == null || numeric >= min) && (max == null || numeric < max));
    return band ? band[2] : "";
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, ch => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch]));
  }

  function createLauncher() {
    if (document.getElementById("medos-calc-launcher")) return;
    const launcher = document.createElement("aside");
    launcher.id = "medos-calc-launcher";
    launcher.className = "mcalc-launcher";
    launcher.innerHTML = `
      <button type="button" class="mcalc-launcher-main" title="Clinical calculators">Calc</button>
      <div class="mcalc-launcher-menu" aria-label="Calculator shortcuts">
        <div class="mcalc-shortcut-grid" data-mcalc-shortcuts></div>
        <details class="mcalc-shortcut-editor">
          <summary>Customize shortcuts</summary>
          <div data-mcalc-shortcut-editor></div>
        </details>
        <div class="mcalc-lexi-browser">
          <input data-mcalc-lexi-search type="search" placeholder="Search all Lexi calculators">
          <div data-mcalc-lexi-status>Loading Lexi calculators...</div>
          <div data-mcalc-lexi-list></div>
        </div>
      </div>`;
    document.body.appendChild(launcher);
    launcher.querySelector(".mcalc-launcher-main").addEventListener("click", () => launcher.classList.toggle("is-open"));
    launcher.querySelector("[data-mcalc-lexi-search]").addEventListener("input", renderLexiCatalog);
    launcher.querySelector("[data-mcalc-shortcut-editor]").addEventListener("change", event => {
      const select = event.target.closest("[data-mcalc-shortcut-select]");
      if (!select) return;
      const index = Number(select.getAttribute("data-mcalc-shortcut-select"));
      const targets = readShortcutTargets();
      targets[index] = select.value;
      writeShortcutTargets(targets);
      renderShortcutGrid();
      window.dispatchEvent(new CustomEvent("medos:calc-shortcuts-changed"));
    });
    renderShortcutGrid();
    renderShortcutEditor();
    loadLexiCatalog();
  }

  function renderShortcutGrid() {
    const grid = document.querySelector("[data-mcalc-shortcuts]");
    if (!grid) return;
    const targets = readShortcutTargets();
    grid.innerHTML = shortcuts.map(([key], i) => {
      const target = targets[i] || defaultShortcutTargets[i];
      return `<button type="button" data-mcalc-shortcut="${i}" title="Ctrl+Alt+${key} or Alt+Shift+${key}">${key}<span>${escapeHtml(targetLabel(target))}</span></button>`;
    }).join("");
  }

  function renderShortcutEditor() {
    const editor = document.querySelector("[data-mcalc-shortcut-editor]");
    if (!editor) return;
    const targets = readShortcutTargets();
    const favorites = readLexiFavorites();
    const nativeOptions = Object.keys(defs)
      .sort((a, b) => defs[a].name.localeCompare(defs[b].name))
      .map(id => `<option value="native:${escapeHtml(id)}">${escapeHtml(defs[id].name)}</option>`)
      .join("");
    const lexiOptions = lexiCatalog
      .slice()
      .sort((a, b) => {
        const af = favorites.has(String(a.id)) ? 0 : 1;
        const bf = favorites.has(String(b.id)) ? 0 : 1;
        return af - bf || String(a.title).localeCompare(String(b.title));
      })
      .map(item => `<option value="lexi:${escapeHtml(item.id)}">${escapeHtml(item.title)}</option>`)
      .join("");

    editor.innerHTML = shortcuts.map(([key], i) => {
      const target = targets[i] || defaultShortcutTargets[i];
      return `<label><span>${key}</span><select data-mcalc-shortcut-select="${i}">
        <optgroup label="Native calculators">${nativeOptions}</optgroup>
        <optgroup label="Lexi database">${lexiOptions}</optgroup>
      </select></label>`;
    }).join("");
    editor.querySelectorAll("[data-mcalc-shortcut-select]").forEach((select, i) => {
      select.value = targets[i] || defaultShortcutTargets[i];
    });
  }

  function renderLexiCatalog() {
    const list = document.querySelector("[data-mcalc-lexi-list]");
    const status = document.querySelector("[data-mcalc-lexi-status]");
    const input = document.querySelector("[data-mcalc-lexi-search]");
    if (!list || !status) return;

    const q = norm(input ? input.value : "");
    const favorites = readLexiFavorites();
    const filtered = lexiCatalog
      .filter(item => {
        if (!q) return true;
        const text = norm([item.title, item.subtitle, ...(item.categories || [])].join(" "));
        return q.split(" ").every(token => text.includes(token));
      })
      .sort((a, b) => {
        const af = favorites.has(String(a.id)) ? 0 : 1;
        const bf = favorites.has(String(b.id)) ? 0 : 1;
        return af - bf || String(a.title).localeCompare(String(b.title));
      });

    status.textContent = lexiLoaded
      ? filtered.length + " of " + lexiCatalog.length + " Lexi calculators"
      : "Loading Lexi calculators...";
    list.innerHTML = filtered.map(item => {
      const nativeId = nativeForLexi(item);
      const fav = favorites.has(String(item.id));
      return `<div class="mcalc-lexi-row">
        <button type="button" data-medos-lexi-calc="${escapeHtml(item.id)}">
          <strong>${escapeHtml(item.title)}</strong>
          <small>${escapeHtml(nativeId ? "Native calculator available" : (item.subtitle || item.category || "Lexi calculator"))}</small>
        </button>
        <button type="button" class="mcalc-lexi-star${fav ? " is-fav" : ""}" data-mcalc-lexi-fav="${escapeHtml(item.id)}" title="${fav ? "Remove favorite" : "Add favorite"}">★</button>
      </div>`;
    }).join("");
  }

  function applyPageFilters() {
    const category = document.querySelector("[data-mcalc-page-category]");
    const search = document.querySelector("[data-mcalc-page-search]");
    const cards = document.querySelectorAll("[data-mcalc-page-card]");
    if (!category || !cards.length) return;

    const selected = category.value || "All";
    const q = norm(search ? search.value : "");
    cards.forEach(card => {
      const cardCategory = card.getAttribute("data-mcalc-page-category-value") || "";
      const text = norm(card.getAttribute("data-mcalc-page-search-text") || card.textContent || "");
      const categoryMatch = selected === "All" || cardCategory.split("|||").includes(selected);
      const searchMatch = !q || q.split(" ").every(token => text.includes(token));
      card.style.display = categoryMatch && searchMatch ? "" : "none";
    });
  }

  document.addEventListener("click", event => {
    if (event.target.closest("[data-medos-favorite-button]")) return;

    const shortcutTarget = event.target.closest("[data-mcalc-shortcut]");
    if (shortcutTarget) {
      const index = Number(shortcutTarget.getAttribute("data-mcalc-shortcut"));
      const target = readShortcutTargets()[index] || defaultShortcutTargets[index];
      openTarget(target);
      event.preventDefault();
      event.stopPropagation();
      return;
    }

    const lexiFav = event.target.closest("[data-mcalc-lexi-fav]");
    if (lexiFav) {
      const id = String(lexiFav.getAttribute("data-mcalc-lexi-fav"));
      const favorites = readLexiFavorites();
      if (favorites.has(id)) favorites.delete(id); else favorites.add(id);
      writeLexiFavorites(favorites);
      renderLexiCatalog();
      renderShortcutEditor();
      window.dispatchEvent(new CustomEvent("medos:calc-favorites-changed"));
      event.preventDefault();
      event.stopPropagation();
      return;
    }

    const lexiTarget = event.target.closest("[data-medos-lexi-calc]");
    if (lexiTarget) {
      const id = String(lexiTarget.getAttribute("data-medos-lexi-calc"));
      const item = lexiCatalog.find(calc => String(calc.id) === id) || {
        id,
        title: lexiTarget.getAttribute("data-medos-lexi-title") || "Lexi calculator",
        subtitle: lexiTarget.getAttribute("data-medos-lexi-subtitle") || "Lexi calculator",
        category: lexiTarget.getAttribute("data-medos-lexi-category") || "Lexi calculator",
        description: lexiTarget.getAttribute("data-medos-lexi-description") || "",
        categories: [],
      };
      openLexi(item);
      event.preventDefault();
      event.stopPropagation();
      return;
    }

    const target = event.target.closest("[data-medos-calc]");
    if (!target) return;
    const id = target.getAttribute("data-medos-calc");
    if (!defs[id]) return;
    event.preventDefault();
    event.stopPropagation();
    open(id);
  }, { capture: true, signal: runtimeSignal });

  document.addEventListener("input", event => {
    if (event.target.closest("[data-mcalc-page-search]")) applyPageFilters();
  }, { capture: true, signal: runtimeSignal });

  document.addEventListener("change", event => {
    if (event.target.closest("[data-mcalc-page-category]")) applyPageFilters();
  }, { capture: true, signal: runtimeSignal });

  window.addEventListener("keydown", handleGlobalShortcut, { capture: true, signal: runtimeSignal });

  window.addEventListener("medos:calc-shortcuts-changed", () => {
    renderShortcutGrid();
    renderShortcutEditor();
  }, { signal: runtimeSignal });

  window.addEventListener("medos:calc-favorites-changed", () => {
    renderLexiCatalog();
    renderShortcutEditor();
  }, { signal: runtimeSignal });

  function boot() {
    document.getElementById("medos-calc-launcher")?.remove();
    publishCalcApi();
    applyPageFilters();
    const active = readState();
    if (active && active.kind === "lexi") loadLexiCatalog();
    else if (active && defs[active.id]) open(active.id, { state: active });
  }

  const style = document.createElement("style");
  style.textContent = `
    .mcalc-window{position:fixed;right:22px;bottom:0;z-index:9999;width:min(520px,calc(100vw - 92px));max-height:calc(100vh - 64px);background:var(--bg-base,#f8fafc);border:1px solid var(--border,#d8dee8);border-radius:10px 10px 0 0;box-shadow:0 24px 70px rgba(15,23,42,.28);overflow:hidden;font-family:inherit}
    .mcalc-window.is-max{right:18px;bottom:18px;width:min(920px,calc(100vw - 92px));height:min(760px,calc(100vh - 58px));border-radius:10px}
    .mcalc-titlebar{height:44px;background:var(--text-primary,#172033);color:var(--bg-base,#fff);display:flex;align-items:center;gap:8px;padding:0 12px}
    .mcalc-titlebar strong{flex:1;min-width:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;font-size:13px}
    .mcalc-titlebar button{width:28px;height:28px;border:0;background:transparent;color:inherit;border-radius:6px;cursor:pointer;font-size:16px}
    .mcalc-titlebar button:hover{background:rgba(255,255,255,.12)}
    .mcalc-body{padding:16px 18px;overflow:auto;max-height:calc(100vh - 112px)}
    .mcalc-window.is-min{width:min(360px,calc(100vw - 92px));height:42px}
    .mcalc-window.is-min .mcalc-body{display:none}
    .mcalc-field{display:block;margin:0 0 12px}
    .mcalc-field span{display:block;font-size:12px;color:var(--text-secondary,#48566a);margin-bottom:5px}
    .mcalc-field input,.mcalc-field select{width:100%;box-sizing:border-box;padding:8px 10px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);font-size:13px}
    .mcalc-result{margin-top:14px;padding:14px 16px;border:1px solid var(--border,#d8dee8);border-radius:8px;background:var(--bg-card,#fff)}
    .mcalc-result span{font-size:28px;font-weight:800;color:var(--text-primary,#172033)}
    .mcalc-result small{margin-left:8px;color:var(--text-secondary,#48566a)}
    .mcalc-result em{display:block;margin-top:6px;font-size:12px;color:var(--text-muted,#667085);font-style:normal}
    .mcalc-result button{margin-top:12px;padding:7px 10px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);color:var(--text-secondary,#48566a);font-size:12px;font-weight:700;cursor:pointer}
    .mcalc-result button:hover{background:rgba(59,130,246,.08);border-color:rgba(59,130,246,.35)}
    .mcalc-launcher{display:none;position:fixed;left:18px;bottom:18px;z-index:9998;font-family:inherit}
    .mcalc-launcher-main{height:38px;padding:0 14px;border:1px solid var(--border,#d8dee8);border-radius:8px;background:var(--text-primary,#172033);color:var(--bg-base,#fff);font-size:12px;font-weight:800;box-shadow:0 14px 34px rgba(15,23,42,.2);cursor:pointer}
    .mcalc-launcher-menu{position:absolute;left:0;bottom:48px;width:min(520px,calc(100vw - 36px));display:none;gap:8px;padding:8px;border:1px solid var(--border,#d8dee8);border-radius:8px;background:var(--bg-base,#f8fafc);box-shadow:0 18px 46px rgba(15,23,42,.22)}
    .mcalc-launcher:hover .mcalc-launcher-menu,.mcalc-launcher:focus-within .mcalc-launcher-menu,.mcalc-launcher.is-open .mcalc-launcher-menu{display:block}
    .mcalc-shortcut-grid{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:6px;margin-bottom:8px}
    .mcalc-shortcut-grid button{display:flex;align-items:center;gap:7px;min-width:0;padding:7px 8px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);color:var(--text-primary,#172033);font-size:12px;cursor:pointer;text-align:left}
    .mcalc-shortcut-grid button:hover,.mcalc-lexi-row button:hover{background:rgba(59,130,246,.08);border-color:rgba(59,130,246,.35)}
    .mcalc-shortcut-grid button::first-letter{font-weight:800}
    .mcalc-shortcut-grid span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .mcalc-shortcut-editor{border-top:1px solid var(--border,#d8dee8);padding:7px 0;margin-top:2px}
    .mcalc-shortcut-editor summary{cursor:pointer;font-size:11px;font-weight:800;color:var(--text-secondary,#48566a);list-style:none}
    .mcalc-shortcut-editor summary::-webkit-details-marker{display:none}
    .mcalc-shortcut-editor [data-mcalc-shortcut-editor]{display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-top:8px}
    .mcalc-shortcut-editor label{display:grid;grid-template-columns:24px minmax(0,1fr);align-items:center;gap:5px}
    .mcalc-shortcut-editor label span{font-size:11px;font-weight:800;color:var(--text-muted,#667085)}
    .mcalc-shortcut-editor select{min-width:0;width:100%;box-sizing:border-box;padding:6px 7px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);font-size:11px}
    .mcalc-lexi-browser{border-top:1px solid var(--border,#d8dee8);padding-top:8px}
    .mcalc-lexi-browser input{width:100%;box-sizing:border-box;padding:8px 10px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);font-size:12px;margin-bottom:6px}
    .mcalc-lexi-browser [data-mcalc-lexi-status]{font-size:11px;color:var(--text-muted,#667085);margin:0 0 6px}
    .mcalc-lexi-browser [data-mcalc-lexi-list]{max-height:min(360px,calc(100vh - 260px));overflow:auto;display:grid;gap:5px}
    .mcalc-lexi-row{display:grid;grid-template-columns:minmax(0,1fr) 32px;gap:5px}
    .mcalc-lexi-row button{min-width:0;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);color:var(--text-primary,#172033);cursor:pointer}
    .mcalc-lexi-row button:first-child{padding:7px 8px;text-align:left}
    .mcalc-lexi-row strong{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px}
    .mcalc-lexi-row small{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:10px;color:var(--text-muted,#667085);margin-top:2px}
    .mcalc-lexi-star{display:grid;place-items:center;color:var(--text-muted,#667085);font-size:13px}
    .mcalc-lexi-star.is-fav{color:var(--amber,#d97706)}
    .mcalc-lexi-detail h3{font-size:18px;margin:6px 0;color:var(--text-primary,#172033)}
    .mcalc-lexi-detail p{font-size:13px;color:var(--text-secondary,#48566a);line-height:1.45}
    .mcalc-lexi-detail div:not(.mcalc-lexi-kicker){display:flex;flex-wrap:wrap;gap:6px;margin:10px 0}
    .mcalc-lexi-detail span{font-size:11px;padding:4px 7px;border:1px solid var(--border,#d8dee8);border-radius:999px;background:var(--bg-card,#fff);color:var(--text-secondary,#48566a)}
    .mcalc-lexi-detail section{margin-top:12px;padding:12px;border:1px solid var(--border,#d8dee8);border-radius:8px;background:var(--bg-card,#fff);font-size:12px;line-height:1.5;color:var(--text-muted,#667085)}
    .mcalc-lexi-kicker{text-transform:uppercase;letter-spacing:.06em;font-size:10px;font-weight:800;color:var(--accent,#2563eb)}
    .mcalc-utility-window{position:fixed;right:24px;bottom:18px;z-index:10000;width:min(560px,calc(100vw - 70px));max-height:calc(100vh - 70px);background:var(--bg-base,#f8fafc);border:1px solid var(--border,#d8dee8);border-radius:10px;box-shadow:0 24px 70px rgba(15,23,42,.28);overflow:hidden;font-family:inherit}
    .mcalc-utility-window.is-wide{width:min(760px,calc(100vw - 70px))}
    .mcalc-utility-window.is-min{height:44px}
    .mcalc-utility-window.is-min .mcalc-utility-body{display:none}
    .mcalc-utility-body{padding:16px 18px;overflow:auto;max-height:calc(100vh - 124px)}
    .mcalc-command-search{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;margin-bottom:12px}
    .mcalc-command-search input,.mcalc-labs-toolbar input{width:100%;box-sizing:border-box;padding:9px 11px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-card,#fff);font-size:13px;color:var(--text-primary,#172033)}
    .mcalc-command-search button,.mcalc-labs-toolbar button{padding:9px 12px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--text-primary,#172033);color:var(--bg-base,#fff);font-size:12px;font-weight:800;cursor:pointer}
    .mcalc-command-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}
    .mcalc-command-grid button,.mcalc-global-results button{display:flex;align-items:center;justify-content:space-between;gap:10px;min-width:0;padding:10px 12px;border:1px solid var(--border,#d8dee8);border-radius:7px;background:var(--bg-card,#fff);color:var(--text-primary,#172033);cursor:pointer;text-align:left}
    .mcalc-command-grid button:hover,.mcalc-global-results button:hover,.mcalc-lab-group button:hover{background:rgba(59,130,246,.08);border-color:rgba(59,130,246,.35)}
    .mcalc-command-grid span{font-size:12px;font-weight:700}
    .mcalc-command-grid kbd,.mcalc-help-grid kbd{font-size:10px;color:var(--text-muted,#667085);border:1px solid var(--border,#d8dee8);border-radius:4px;padding:2px 5px;background:var(--bg-base,#f8fafc);white-space:nowrap}
    .mcalc-help-grid{display:grid;gap:8px}
    .mcalc-help-grid div{display:grid;grid-template-columns:112px minmax(0,1fr);align-items:center;gap:10px;padding:8px 0;border-bottom:1px solid var(--border,#d8dee8);font-size:12px;color:var(--text-secondary,#48566a)}
    .mcalc-global-status{font-size:11px;color:var(--text-muted,#667085);margin-bottom:8px}
    .mcalc-global-results{display:grid;gap:6px}
    .mcalc-global-results button{display:block}
    .mcalc-global-results strong{display:block;font-size:13px;color:var(--text-primary,#172033);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .mcalc-global-results small{display:block;font-size:11px;color:var(--text-muted,#667085);margin-top:2px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .mcalc-labs-toolbar{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;margin-bottom:12px}
    .mcalc-lab-groups{display:grid;gap:10px}
    .mcalc-lab-group{border:1px solid var(--border,#d8dee8);border-radius:8px;background:var(--bg-card,#fff);overflow:hidden}
    .mcalc-lab-group summary{cursor:pointer;list-style:none;padding:13px 14px;display:grid;grid-template-columns:minmax(0,1fr) 18px;gap:8px;align-items:center}
    .mcalc-lab-group summary::-webkit-details-marker{display:none}
    .mcalc-lab-group summary::after{content:'›';font-size:24px;line-height:1;color:var(--text-primary,#172033);transform:rotate(90deg)}
    .mcalc-lab-group:not([open]) summary::after{transform:none}
    .mcalc-lab-group summary strong{font-size:15px;color:var(--text-primary,#172033)}
    .mcalc-lab-group summary small{display:block;font-size:12px;color:var(--text-muted,#667085);font-weight:400;margin-top:3px}
    .mcalc-lab-group div{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px;padding:0 12px 12px}
    .mcalc-lab-group button{display:flex;justify-content:space-between;gap:10px;padding:8px 9px;border:1px solid var(--border,#d8dee8);border-radius:6px;background:var(--bg-base,#f8fafc);cursor:pointer;text-align:left}
    .mcalc-lab-group span{font-size:12px;color:var(--text-primary,#172033);font-weight:700}
    .mcalc-lab-group b{font-size:11px;color:var(--text-secondary,#48566a);font-weight:600;text-align:right}
    @media (max-width:720px){.mcalc-command-grid,.mcalc-lab-group div{grid-template-columns:1fr}.mcalc-utility-window,.mcalc-utility-window.is-wide{right:12px;left:12px;width:auto}.mcalc-help-grid div{grid-template-columns:1fr}}
  `;
  document.head.appendChild(style);
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", boot, { once: true, signal: runtimeSignal });
  else boot();
})();
