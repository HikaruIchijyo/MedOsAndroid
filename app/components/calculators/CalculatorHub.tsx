"use client";
import { useState, useMemo, useEffect } from "react";
import { Calculator, Copy, Database, Keyboard, Maximize2, Minimize2, Search, Star, X, ChevronRight } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { getBackendUrl } from "@/lib/api";

// ─── Types ────────────────────────────────────────────────────────────────────

interface Field {
  id: string;
  label: string;
  type: "number" | "select";
  unit?: string;
  options?: { value: number; label: string }[];
  min?: number;
  max?: number;
  step?: number;
  default?: number;
  required?: boolean;
  hint?: string;
}

interface ResultBand {
  min?: number;
  max?: number;
  label: string;
  color: "green" | "amber" | "red" | "blue" | "purple";
}

interface CalcDef {
  id: string;
  name: string;
  category: string;
  description: string;
  fields: Field[];
  compute: (vals: Record<string, number>) => { value: number | string; unit?: string; label?: string };
  bands?: ResultBand[];
  reference?: string;
}

interface LexiCalc {
  id: string;
  title: string;
  category: string;
  categories: string[];
  subtitle: string;
  description?: string;
}

type CalcWindowMode = "dock" | "expanded" | "minimized";

interface CombinedCalc {
  key: string;
  title: string;
  category: string;
  categories: string[];
  description: string;
  native?: CalcDef;
  lexi?: LexiCalc;
}

type ShortcutTarget = string;

function scoreBand(v: number, bands: ResultBand[]): ResultBand | undefined {
  return bands.find(b =>
    (b.min === undefined || v >= b.min) &&
    (b.max === undefined || v < b.max)
  );
}

// ─── Calculators ─────────────────────────────────────────────────────────────

const CALCULATORS: CalcDef[] = [
  {
    id: "bmi", name: "BMI", category: "Body Metrics",
    description: "Body Mass Index — weight (kg) / height² (m²)",
    fields: [
      { id: "weight", label: "Weight", type: "number", unit: "kg", min: 1, max: 500, step: 0.1, required: true },
      { id: "height", label: "Height", type: "number", unit: "cm", min: 50, max: 250, step: 0.1, required: true },
    ],
    compute: ({ weight, height }) => ({ value: +(weight / Math.pow(height / 100, 2)).toFixed(1), unit: "kg/m²" }),
    bands: [
      { max: 18.5, label: "Underweight", color: "blue" },
      { min: 18.5, max: 25, label: "Normal", color: "green" },
      { min: 25, max: 30, label: "Overweight", color: "amber" },
      { min: 30, label: "Obese", color: "red" },
    ],
  },
  {
    id: "ibw", name: "Ideal Body Weight", category: "Body Metrics",
    description: "Devine formula for adult drug dosing",
    fields: [
      { id: "height", label: "Height", type: "number", unit: "cm", min: 100, max: 250, required: true },
      { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
    ],
    compute: ({ height, sex }) => {
      const in_ = height / 2.54;
      const base = sex === 1 ? 50 : 45.5;
      return { value: +Math.max(base + 2.3 * (in_ - 60), base).toFixed(1), unit: "kg" };
    },
  },
  {
    id: "bsa", name: "Body Surface Area", category: "Body Metrics",
    description: "Mosteller formula — chemotherapy / paediatric dosing",
    fields: [
      { id: "weight", label: "Weight", type: "number", unit: "kg", min: 1, max: 500, step: 0.1, required: true },
      { id: "height", label: "Height", type: "number", unit: "cm", min: 50, max: 250, step: 0.1, required: true },
    ],
    compute: ({ weight, height }) => ({ value: +Math.sqrt((height * weight) / 3600).toFixed(2), unit: "m²" }),
  },
  {
    id: "egfr", name: "eGFR (CKD-EPI)", category: "Renal",
    description: "2021 CKD-EPI — kidney function staging & drug adjustment",
    fields: [
      { id: "creatinine", label: "Serum Creatinine", type: "number", unit: "mg/dL", min: 0.1, max: 30, step: 0.01, required: true },
      { id: "age", label: "Age", type: "number", unit: "years", min: 18, max: 120, required: true },
      { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
    ],
    compute: ({ creatinine: cr, age, sex }) => {
      const k = sex === 1 ? 0.9 : 0.7;
      const a = sex === 1 ? -0.302 : -0.241;
      const kappa = cr / k;
      const egfr = 142 * Math.pow(Math.min(kappa,1), a) * Math.pow(Math.max(kappa,1), -1.2) * Math.pow(0.9938, age);
      return { value: +egfr.toFixed(0), unit: "mL/min/1.73m²" };
    },
    bands: [
      { min: 90, label: "G1 — Normal", color: "green" },
      { min: 60, max: 90, label: "G2 — Mildly decreased", color: "green" },
      { min: 45, max: 60, label: "G3a — Mild–moderate", color: "amber" },
      { min: 30, max: 45, label: "G3b — Moderate–severe", color: "amber" },
      { min: 15, max: 30, label: "G4 — Severely decreased", color: "red" },
      { max: 15, label: "G5 — Kidney failure", color: "red" },
    ],
  },
  {
    id: "cockcroft", name: "Creatinine Clearance", category: "Renal",
    description: "Cockcroft-Gault — for drug dosing adjustments",
    fields: [
      { id: "creatinine", label: "Serum Creatinine", type: "number", unit: "mg/dL", min: 0.1, max: 30, step: 0.01, required: true },
      { id: "age", label: "Age", type: "number", unit: "years", min: 18, max: 120, required: true },
      { id: "weight", label: "Weight", type: "number", unit: "kg", min: 1, max: 500, step: 0.1, required: true },
      { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
    ],
    compute: ({ creatinine, age, weight, sex }) => {
      let cl = ((140 - age) * weight) / (72 * creatinine);
      if (sex === 0) cl *= 0.85;
      return { value: +cl.toFixed(0), unit: "mL/min" };
    },
  },
  {
    id: "anion_gap", name: "Anion Gap", category: "Acid-Base",
    description: "Na⁺ − (Cl⁻ + HCO₃⁻) with albumin correction",
    fields: [
      { id: "na",      label: "Sodium (Na⁺)",   type: "number", unit: "mEq/L", min: 100, max: 180, required: true },
      { id: "cl",      label: "Chloride (Cl⁻)", type: "number", unit: "mEq/L", min: 50,  max: 150, required: true },
      { id: "bicarb",  label: "HCO₃⁻",          type: "number", unit: "mEq/L", min: 1,   max: 60,  required: true },
      { id: "albumin", label: "Albumin (optional)", type: "number", unit: "g/dL", min: 0, max: 6, step: 0.1, default: 4 },
    ],
    compute: ({ na, cl, bicarb, albumin = 4 }) => {
      const ag = na - (cl + bicarb);
      const corr = ag + 2.5 * (4 - albumin);
      return { value: +corr.toFixed(1), unit: "mEq/L", label: `Raw AG = ${ag.toFixed(1)}, Corrected = ${corr.toFixed(1)}` };
    },
    bands: [
      { max: 12, label: "Normal (3–11 mEq/L)", color: "green" },
      { min: 12, label: "Elevated — consider MUDPILES", color: "red" },
    ],
  },
  {
    id: "anc", name: "Absolute Neutrophil Count", category: "Hematology / Coagulation",
    description: "Calculates ANC from WBC count and neutrophil percentages",
    fields: [
      { id: "wbc", label: "WBC count", type: "number", unit: "10^3/uL", min: 0, max: 500, step: 0.1, required: true },
      { id: "neutrophils", label: "Segmented neutrophils", type: "number", unit: "%", min: 0, max: 100, step: 1, required: true },
      { id: "bands", label: "Bands", type: "number", unit: "%", min: 0, max: 100, step: 1, default: 0 },
    ],
    compute: ({ wbc, neutrophils, bands = 0 }) => ({ value: Math.round(wbc * 1000 * ((neutrophils + bands) / 100)), unit: "cells/uL" }),
    bands: [
      { min: 1500, label: "Normal or not neutropenic", color: "green" },
      { min: 1000, max: 1500, label: "Mild neutropenia", color: "amber" },
      { min: 500, max: 1000, label: "Moderate neutropenia", color: "amber" },
      { max: 500, label: "Severe neutropenia", color: "red" },
    ],
  },
  {
    id: "four_t", name: "4T Score", category: "Hematology / Coagulation",
    description: "Pretest probability score for heparin-induced thrombocytopenia",
    fields: [
      { id: "thrombocytopenia", label: "Thrombocytopenia", type: "select", options: [
        {value:0,label:"0 — Platelet fall <30% or nadir <10"},
        {value:1,label:"1 — Fall 30-50% or nadir 10-19"},
        {value:2,label:"2 — Fall >50% and nadir >=20"},
      ]},
      { id: "timing", label: "Timing of platelet fall", type: "select", options: [
        {value:0,label:"0 — <4 days without recent heparin"},
        {value:1,label:"1 — Unclear or >10 days"},
        {value:2,label:"2 — Days 5-10 or <=1 day with recent exposure"},
      ]},
      { id: "thrombosis", label: "Thrombosis or sequelae", type: "select", options: [
        {value:0,label:"0 — None"},
        {value:1,label:"1 — Progressive/recurrent thrombosis or skin lesions"},
        {value:2,label:"2 — New thrombosis, skin necrosis, or acute systemic reaction"},
      ]},
      { id: "other", label: "Other causes of thrombocytopenia", type: "select", options: [
        {value:0,label:"0 — Definite other cause"},
        {value:1,label:"1 — Possible other cause"},
        {value:2,label:"2 — No apparent other cause"},
      ]},
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 4, label: "Low probability of HIT", color: "green" },
      { min: 4, max: 6, label: "Intermediate probability of HIT", color: "amber" },
      { min: 6, label: "High probability of HIT", color: "red" },
    ],
  },
  {
    id: "winters", name: "Winter's Formula", category: "Acid-Base",
    description: "Expected pCO₂ for metabolic acidosis",
    fields: [{ id: "bicarb", label: "Serum HCO₃⁻", type: "number", unit: "mEq/L", min: 1, max: 40, required: true }],
    compute: ({ bicarb }) => {
      const low  = +(1.5 * bicarb + 6).toFixed(0);
      const high = +(1.5 * bicarb + 10).toFixed(0);
      return { value: `${low}–${high}`, unit: "mmHg (expected pCO₂)" };
    },
  },
  {
    id: "aa_gradient", name: "A-a Gradient", category: "Acid-Base",
    description: "Alveolar-arterial O₂ gradient — detects lung pathology",
    fields: [
      { id: "fio2",  label: "FiO₂", type: "number", unit: "%",    min: 21, max: 100, default: 21, required: true },
      { id: "paco2", label: "PaCO₂", type: "number", unit: "mmHg", min: 10, max: 100, required: true },
      { id: "pao2",  label: "PaO₂",  type: "number", unit: "mmHg", min: 10, max: 700, required: true },
    ],
    compute: ({ fio2, paco2, pao2 }) => {
      const pao2_alv = ((fio2 / 100) * (760 - 47)) - (paco2 / 0.8);
      return { value: +(pao2_alv - pao2).toFixed(1), unit: "mmHg" };
    },
    bands: [
      { max: 15, label: "Normal (< 15 mmHg on room air)", color: "green" },
      { min: 15, label: "Elevated — intrinsic lung disease or shunt", color: "red" },
    ],
  },
  {
    id: "cha2ds2", name: "CHA₂DS₂-VASc", category: "Cardiology",
    description: "Stroke risk in non-valvular atrial fibrillation",
    fields: [
      { id: "chf",    label: "CHF / LV dysfunction",      type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "htn",    label: "Hypertension",               type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "age75",  label: "Age ≥ 75",                   type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "dm",     label: "Diabetes mellitus",          type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "stroke", label: "Prior stroke / TIA / TE",    type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "vasc",   label: "Vascular disease",           type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "age65",  label: "Age 65–74",                  type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "female", label: "Female sex",                 type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 1, label: "Low — anticoagulation not recommended", color: "green" },
      { min: 1, max: 2, label: "Consider anticoagulation", color: "amber" },
      { min: 2, label: "High — anticoagulation recommended", color: "red" },
    ],
    reference: "Lip GY et al. Chest 2010",
  },
  {
    id: "qtc", name: "Corrected QT (QTc)", category: "Cardiology",
    description: "Bazett formula — QT corrected for heart rate",
    fields: [
      { id: "qt", label: "QT interval", type: "number", unit: "ms",  min: 100, max: 800, required: true },
      { id: "rr", label: "RR interval", type: "number", unit: "ms",  min: 200, max: 2000, required: true, hint: "= 60000 ÷ HR" },
    ],
    compute: ({ qt, rr }) => ({ value: +(qt / Math.sqrt(rr / 1000)).toFixed(0), unit: "ms" }),
    bands: [
      { max: 440, label: "Normal (men <440 ms)", color: "green" },
      { min: 440, max: 460, label: "Borderline", color: "amber" },
      { min: 460, label: "Prolonged — torsades risk", color: "red" },
    ],
  },
  {
    id: "timi_stemi", name: "TIMI Score (STEMI)", category: "Cardiology",
    description: "30-day mortality in ST-elevation MI",
    fields: [
      { id: "age75",    label: "Age ≥ 75",                     type: "select", options: [{value:0,label:"No"},{value:3,label:"Yes"}] },
      { id: "age65",    label: "Age 65–74",                    type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "htn_dm",   label: "HTN, DM, or angina",          type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "sbp",      label: "SBP < 100 mmHg",              type: "select", options: [{value:0,label:"No"},{value:3,label:"Yes"}] },
      { id: "hr100",    label: "HR > 100 bpm",                type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "killip",   label: "Killip class II–IV",          type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "weight",   label: "Weight < 67 kg",              type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "anterior", label: "Anterior STE or LBBB",        type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "time",     label: "Time to treatment > 4 h",     type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 3, label: "Low mortality (≤3%)", color: "green" },
      { min: 3, max: 5, label: "Moderate risk (4–8%)", color: "amber" },
      { min: 5, label: "High risk (>8%)", color: "red" },
    ],
  },
  {
    id: "gcs", name: "Glasgow Coma Scale", category: "Neurology",
    description: "Consciousness assessment — Eye + Verbal + Motor",
    fields: [
      { id: "eye", label: "Eye Opening", type: "select", options: [
        {value:4,label:"4 — Spontaneous"},{value:3,label:"3 — To voice"},
        {value:2,label:"2 — To pain"},{value:1,label:"1 — None"},
      ]},
      { id: "verbal", label: "Verbal Response", type: "select", options: [
        {value:5,label:"5 — Oriented"},{value:4,label:"4 — Confused"},
        {value:3,label:"3 — Inappropriate words"},{value:2,label:"2 — Sounds"},{value:1,label:"1 — None"},
      ]},
      { id: "motor", label: "Motor Response", type: "select", options: [
        {value:6,label:"6 — Obeys commands"},{value:5,label:"5 — Localises pain"},
        {value:4,label:"4 — Withdraws"},{value:3,label:"3 — Abnormal flexion"},
        {value:2,label:"2 — Extension"},{value:1,label:"1 — None"},
      ]},
    ],
    compute: ({ eye, verbal, motor }) => ({ value: eye + verbal + motor, unit: "/ 15" }),
    bands: [
      { min: 13, label: "Mild (13–15)", color: "green" },
      { min: 9, max: 13, label: "Moderate (9–12)", color: "amber" },
      { max: 9, label: "Severe (≤8) — consider intubation", color: "red" },
    ],
  },
  {
    id: "nihss", name: "NIH Stroke Scale", category: "Neurology",
    description: "NIHSS neurologic deficit score for acute stroke severity",
    fields: [
      { id: "loc", label: "1a. Level of consciousness", type: "select", options: [
        {value:0,label:"0 — Alert"},{value:1,label:"1 — Not alert, arousable"},
        {value:2,label:"2 — Requires repeated stimulation"},{value:3,label:"3 — Coma / unresponsive"},
      ]},
      { id: "loc_questions", label: "1b. LOC questions", type: "select", options: [
        {value:0,label:"0 — Both correct"},{value:1,label:"1 — One correct"},{value:2,label:"2 — Neither correct"},
      ]},
      { id: "loc_commands", label: "1c. LOC commands", type: "select", options: [
        {value:0,label:"0 — Both correct"},{value:1,label:"1 — One correct"},{value:2,label:"2 — Neither correct"},
      ]},
      { id: "gaze", label: "2. Best gaze", type: "select", options: [
        {value:0,label:"0 — Normal"},{value:1,label:"1 — Partial gaze palsy"},{value:2,label:"2 — Forced deviation"},
      ]},
      { id: "visual", label: "3. Visual fields", type: "select", options: [
        {value:0,label:"0 — No visual loss"},{value:1,label:"1 — Partial hemianopia"},
        {value:2,label:"2 — Complete hemianopia"},{value:3,label:"3 — Bilateral hemianopia / blindness"},
      ]},
      { id: "facial", label: "4. Facial palsy", type: "select", options: [
        {value:0,label:"0 — Normal"},{value:1,label:"1 — Minor"},{value:2,label:"2 — Partial"},{value:3,label:"3 — Complete"},
      ]},
      { id: "arm_left", label: "5a. Motor arm — left", type: "select", options: [
        {value:0,label:"0 — No drift"},{value:1,label:"1 — Drift"},{value:2,label:"2 — Some effort against gravity"},
        {value:3,label:"3 — No effort against gravity"},{value:4,label:"4 — No movement"},
      ]},
      { id: "arm_right", label: "5b. Motor arm — right", type: "select", options: [
        {value:0,label:"0 — No drift"},{value:1,label:"1 — Drift"},{value:2,label:"2 — Some effort against gravity"},
        {value:3,label:"3 — No effort against gravity"},{value:4,label:"4 — No movement"},
      ]},
      { id: "leg_left", label: "6a. Motor leg — left", type: "select", options: [
        {value:0,label:"0 — No drift"},{value:1,label:"1 — Drift"},{value:2,label:"2 — Some effort against gravity"},
        {value:3,label:"3 — No effort against gravity"},{value:4,label:"4 — No movement"},
      ]},
      { id: "leg_right", label: "6b. Motor leg — right", type: "select", options: [
        {value:0,label:"0 — No drift"},{value:1,label:"1 — Drift"},{value:2,label:"2 — Some effort against gravity"},
        {value:3,label:"3 — No effort against gravity"},{value:4,label:"4 — No movement"},
      ]},
      { id: "ataxia", label: "7. Limb ataxia", type: "select", options: [
        {value:0,label:"0 — Absent"},{value:1,label:"1 — Present in one limb"},{value:2,label:"2 — Present in two limbs"},
      ]},
      { id: "sensory", label: "8. Sensory", type: "select", options: [
        {value:0,label:"0 — Normal"},{value:1,label:"1 — Mild-to-moderate loss"},{value:2,label:"2 — Severe-to-total loss"},
      ]},
      { id: "language", label: "9. Best language", type: "select", options: [
        {value:0,label:"0 — No aphasia"},{value:1,label:"1 — Mild-to-moderate aphasia"},
        {value:2,label:"2 — Severe aphasia"},{value:3,label:"3 — Mute/global aphasia"},
      ]},
      { id: "dysarthria", label: "10. Dysarthria", type: "select", options: [
        {value:0,label:"0 — Normal"},{value:1,label:"1 — Mild-to-moderate"},{value:2,label:"2 — Severe"},
      ]},
      { id: "extinction", label: "11. Extinction / inattention", type: "select", options: [
        {value:0,label:"0 — None"},{value:1,label:"1 — Visual/tactile/auditory/spatial/personal inattention"},
        {value:2,label:"2 — Profound hemi-inattention or extinction"},
      ]},
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "/ 42" }),
    bands: [
      { max: 1, label: "0 — no stroke symptoms", color: "green" },
      { min: 1, max: 5, label: "1–4 — minor stroke", color: "green" },
      { min: 5, max: 16, label: "5–15 — moderate stroke", color: "amber" },
      { min: 16, max: 21, label: "16–20 — moderate to severe stroke", color: "red" },
      { min: 21, label: "21–42 — severe stroke", color: "red" },
    ],
    reference: "NIH Stroke Scale",
  },
  {
    id: "wells_dvt", name: "Wells Score (DVT)", category: "Haematology / Vascular",
    description: "Pre-test probability for deep vein thrombosis",
    fields: [
      { id: "cancer",    label: "Active cancer",                             type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "paralysis", label: "Paralysis / paresis / recent cast",         type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "bedridden", label: "Bedridden >3d or surgery within 12 wk",    type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "tenderness",label: "Localised tenderness along deep veins",     type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "swelling",  label: "Entire leg swollen",                        type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "calf",      label: "Calf swelling >3 cm (symptomatic side)",   type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "pitting",   label: "Pitting oedema (symptomatic leg only)",     type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "collateral",label: "Non-varicose collateral superficial veins", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "alt_dx",    label: "Alternative diagnosis as likely or more",   type: "select", options: [{value:0,label:"No"},{value:-2,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 1, label: "Low (~3%)", color: "green" },
      { min: 1, max: 3, label: "Moderate (~17%)", color: "amber" },
      { min: 3, label: "High (~75%)", color: "red" },
    ],
  },
  {
    id: "wells_pe", name: "Wells Score (PE)", category: "Pulmonology",
    description: "Pre-test probability for pulmonary embolism",
    fields: [
      { id: "dvt_sx",   label: "Clinical signs of DVT",                      type: "select", options: [{value:0,label:"No"},{value:3,label:"Yes"}] },
      { id: "alt_dx",   label: "PE more likely than alternative dx",         type: "select", options: [{value:0,label:"No"},{value:3,label:"Yes"}] },
      { id: "hr100",    label: "HR > 100 bpm",                               type: "select", options: [{value:0,label:"No"},{value:1.5,label:"Yes"}] },
      { id: "immob",    label: "Immobilisation ≥3d or surgery in 4 wk",     type: "select", options: [{value:0,label:"No"},{value:1.5,label:"Yes"}] },
      { id: "prev_dvt", label: "Previous DVT / PE",                         type: "select", options: [{value:0,label:"No"},{value:1.5,label:"Yes"}] },
      { id: "haemop",   label: "Haemoptysis",                                type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "cancer",   label: "Active malignancy",                         type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 2, label: "Low (~2%)", color: "green" },
      { min: 2, max: 6, label: "Moderate (~18%)", color: "amber" },
      { min: 6, label: "High (~65%)", color: "red" },
    ],
  },
  {
    id: "curb65", name: "CURB-65", category: "Pulmonology",
    description: "Severity scoring for community-acquired pneumonia",
    fields: [
      { id: "confusion", label: "Confusion (new)",       type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "bun",       label: "BUN > 19 mg/dL",        type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "rr",        label: "RR ≥ 30/min",           type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "bp",        label: "SBP < 90 or DBP ≤ 60",  type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "age65",     label: "Age ≥ 65",              type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 1, label: "Low — outpatient", color: "green" },
      { min: 1, max: 3, label: "Moderate — hospital", color: "amber" },
      { min: 3, label: "Severe — consider ICU", color: "red" },
    ],
  },
  {
    id: "child_pugh", name: "Child-Pugh Score", category: "Gastroenterology",
    description: "Liver disease severity and surgical risk",
    fields: [
      { id: "bilirubin",      label: "Bilirubin (mg/dL)", type: "select", options: [{value:1,label:"<2"},{value:2,label:"2–3"},{value:3,label:">3"}] },
      { id: "albumin",        label: "Albumin (g/dL)",    type: "select", options: [{value:1,label:">3.5"},{value:2,label:"2.8–3.5"},{value:3,label:"<2.8"}] },
      { id: "pt_inr",         label: "INR",               type: "select", options: [{value:1,label:"<1.7"},{value:2,label:"1.7–2.3"},{value:3,label:">2.3"}] },
      { id: "ascites",        label: "Ascites",           type: "select", options: [{value:1,label:"None"},{value:2,label:"Mild–moderate"},{value:3,label:"Severe"}] },
      { id: "encephalopathy", label: "Encephalopathy",    type: "select", options: [{value:1,label:"None"},{value:2,label:"Grade I–II"},{value:3,label:"Grade III–IV"}] },
    ],
    compute: (v) => {
      const s = Object.values(v).reduce((a,b)=>a+b,0);
      const cls = s <= 6 ? "A" : s <= 9 ? "B" : "C";
      return { value: s, unit: `pts (Class ${cls})` };
    },
    bands: [
      { max: 7,  label: "Class A (5–6) — well compensated, 100% 1-yr survival", color: "green" },
      { min: 7,  max: 10, label: "Class B (7–9) — significant dysfunction, 81%", color: "amber" },
      { min: 10, label: "Class C (10–15) — decompensated, 45%", color: "red" },
    ],
  },
  {
    id: "meld", name: "MELD Score", category: "Gastroenterology",
    description: "Model for End-Stage Liver Disease — transplant priority",
    fields: [
      { id: "creatinine", label: "Creatinine", type: "number", unit: "mg/dL", min: 0.1, max: 30, step: 0.01, required: true },
      { id: "bilirubin",  label: "Bilirubin",  type: "number", unit: "mg/dL", min: 0.1, max: 50, step: 0.01, required: true },
      { id: "inr",        label: "INR",         type: "number", unit: "",      min: 0.5, max: 20, step: 0.01, required: true },
      { id: "dialysis",   label: "On dialysis", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: ({ creatinine, bilirubin, inr, dialysis }) => {
      const cr  = dialysis ? 4.0 : Math.max(1, Math.min(creatinine, 4));
      const bil = Math.max(1, bilirubin);
      const meld = 3.78 * Math.log(bil) + 11.2 * Math.log(inr) + 9.57 * Math.log(cr) + 6.43;
      return { value: +Math.round(meld), unit: "points" };
    },
    bands: [
      { max: 10, label: "< 10 — ~2% 90-day mortality",   color: "green" },
      { min: 10, max: 20, label: "10–19 — ~6%",          color: "amber" },
      { min: 20, max: 30, label: "20–29 — ~20%",         color: "amber" },
      { min: 30, label: "≥ 30 — ~53% mortality",         color: "red" },
    ],
  },
  {
    id: "sofa", name: "SOFA Score", category: "Critical Care",
    description: "Sequential Organ Failure Assessment — ICU mortality predictor",
    fields: [
      { id: "pf",   label: "PaO₂/FiO₂ ratio",  type: "select", options: [{value:0,label:"0 — ≥400"},{value:1,label:"1 — 300–399"},{value:2,label:"2 — 200–299"},{value:3,label:"3 — 100–199 (MV)"},{value:4,label:"4 — <100 (MV)"}] },
      { id: "plt",  label: "Platelets ×10³/μL", type: "select", options: [{value:0,label:"0 — ≥150"},{value:1,label:"1 — 100–149"},{value:2,label:"2 — 50–99"},{value:3,label:"3 — 20–49"},{value:4,label:"4 — <20"}] },
      { id: "bil",  label: "Bilirubin mg/dL",   type: "select", options: [{value:0,label:"0 — <1.2"},{value:1,label:"1 — 1.2–1.9"},{value:2,label:"2 — 2.0–5.9"},{value:3,label:"3 — 6.0–11.9"},{value:4,label:"4 — ≥12"}] },
      { id: "cv",   label: "Cardiovascular",    type: "select", options: [{value:0,label:"0 — MAP≥70"},{value:1,label:"1 — MAP<70"},{value:2,label:"2 — Dopamine≤5 or dobutamine"},{value:3,label:"3 — Dopamine5–15"},{value:4,label:"4 — Dopamine>15"}] },
      { id: "gcs",  label: "GCS",               type: "select", options: [{value:0,label:"0 — 15"},{value:1,label:"1 — 13–14"},{value:2,label:"2 — 10–12"},{value:3,label:"3 — 6–9"},{value:4,label:"4 — <6"}] },
      { id: "cr",   label: "Creatinine mg/dL",  type: "select", options: [{value:0,label:"0 — <1.2"},{value:1,label:"1 — 1.2–1.9"},{value:2,label:"2 — 2.0–3.4"},{value:3,label:"3 — 3.5–4.9"},{value:4,label:"4 — >5.0"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 7,  label: "< 7 — mortality < 10%",  color: "green" },
      { min: 7,  max: 11, label: "7–10 — 15–20%", color: "amber" },
      { min: 11, label: "≥ 11 — >40%",             color: "red" },
    ],
  },
  {
    id: "apache2", name: "APACHE II Score", category: "Critical Care",
    description: "Critical illness severity score using acute physiology, age, and chronic health points",
    fields: [
      { id: "temp", label: "Temperature", type: "select", options: [{value:0,label:"36-38.4 C"},{value:1,label:"34-35.9 or 38.5-38.9"},{value:3,label:"32-33.9 or 39-40.9"},{value:4,label:"<32 or >=41"}] },
      { id: "map", label: "Mean arterial pressure", type: "select", options: [{value:0,label:"70-109"},{value:2,label:"50-69 or 110-129"},{value:3,label:"130-159"},{value:4,label:"<50 or >=160"}] },
      { id: "hr", label: "Heart rate", type: "select", options: [{value:0,label:"70-109"},{value:2,label:"55-69 or 110-139"},{value:3,label:"40-54 or 140-179"},{value:4,label:"<40 or >=180"}] },
      { id: "rr", label: "Respiratory rate", type: "select", options: [{value:0,label:"12-24"},{value:1,label:"10-11 or 25-34"},{value:2,label:"6-9"},{value:3,label:"35-49"},{value:4,label:"<6 or >=50"}] },
      { id: "oxygen", label: "Oxygenation points", type: "select", options: [{value:0,label:"0 points"},{value:1,label:"1 point"},{value:2,label:"2 points"},{value:3,label:"3 points"},{value:4,label:"4 points"}] },
      { id: "ph", label: "Arterial pH / bicarbonate points", type: "select", options: [{value:0,label:"0 points"},{value:1,label:"1 point"},{value:2,label:"2 points"},{value:3,label:"3 points"},{value:4,label:"4 points"}] },
      { id: "na", label: "Sodium points", type: "select", options: [{value:0,label:"0 points"},{value:1,label:"1 point"},{value:2,label:"2 points"},{value:3,label:"3 points"},{value:4,label:"4 points"}] },
      { id: "k", label: "Potassium points", type: "select", options: [{value:0,label:"0 points"},{value:1,label:"1 point"},{value:2,label:"2 points"},{value:3,label:"3 points"},{value:4,label:"4 points"}] },
      { id: "creatinine", label: "Creatinine points", type: "select", options: [{value:0,label:"0 points"},{value:2,label:"2 points"},{value:3,label:"3 points"},{value:4,label:"4 points"}] },
      { id: "hct", label: "Hematocrit points", type: "select", options: [{value:0,label:"0 points"},{value:2,label:"2 points"},{value:4,label:"4 points"}] },
      { id: "wbc", label: "WBC points", type: "select", options: [{value:0,label:"0 points"},{value:1,label:"1 point"},{value:2,label:"2 points"},{value:4,label:"4 points"}] },
      { id: "gcs", label: "GCS penalty", type: "select", options: Array.from({length: 13}, (_, i) => ({value:i,label:`${i} points`})) },
      { id: "age", label: "Age points", type: "select", options: [{value:0,label:"<=44"},{value:2,label:"45-54"},{value:3,label:"55-64"},{value:5,label:"65-74"},{value:6,label:">=75"}] },
      { id: "chronic", label: "Chronic health points", type: "select", options: [{value:0,label:"0 — none"},{value:2,label:"2 — elective postop severe organ insufficiency/immunocompromised"},{value:5,label:"5 — nonoperative or emergency postop"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 10, label: "Lower acute illness severity", color: "green" },
      { min: 10, max: 20, label: "Moderate acute illness severity", color: "amber" },
      { min: 20, label: "High acute illness severity / mortality risk", color: "red" },
    ],
  },
  {
    id: "apgar", name: "APGAR Score", category: "Obstetrics / Neonatology",
    description: "Neonatal wellbeing at 1 and 5 minutes",
    fields: [
      { id: "activity",    label: "Activity (Tone)",   type: "select", options: [{value:0,label:"0 — Absent"},{value:1,label:"1 — Some flexion"},{value:2,label:"2 — Active"}] },
      { id: "pulse",       label: "Pulse",             type: "select", options: [{value:0,label:"0 — Absent"},{value:1,label:"1 — <100"},{value:2,label:"2 — ≥100"}] },
      { id: "grimace",     label: "Grimace (Reflex)",  type: "select", options: [{value:0,label:"0 — None"},{value:1,label:"1 — Grimace"},{value:2,label:"2 — Cry"}] },
      { id: "appearance",  label: "Colour",            type: "select", options: [{value:0,label:"0 — Blue/pale"},{value:1,label:"1 — Blue extremities"},{value:2,label:"2 — Pink"}] },
      { id: "respiration", label: "Respiration",       type: "select", options: [{value:0,label:"0 — Absent"},{value:1,label:"1 — Weak/irregular"},{value:2,label:"2 — Strong cry"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "/ 10" }),
    bands: [
      { min: 7,  label: "Normal (7–10)", color: "green" },
      { min: 4,  max: 7,  label: "Moderate concern (4–6) — stimulate, O₂", color: "amber" },
      { max: 4,  label: "Severely depressed (0–3) — resuscitation", color: "red" },
    ],
  },
  {
    id: "glasgow_blatchford", name: "Glasgow-Blatchford Score", category: "Gastroenterology",
    description: "Upper GI bleed risk — need for intervention",
    fields: [
      { id: "bun",     label: "BUN (mg/dL)",       type: "select", options: [{value:0,label:"<18.2"},{value:2,label:"18.2–22.3"},{value:3,label:"22.4–27.9"},{value:4,label:"28–70"},{value:6,label:"≥70"}] },
      { id: "hgb",     label: "Hgb — Male (g/dL)", type: "select", options: [{value:0,label:"≥13"},{value:1,label:"12–12.9"},{value:3,label:"10–11.9"},{value:6,label:"<10"}] },
      { id: "sbp",     label: "SBP (mmHg)",         type: "select", options: [{value:0,label:"≥110"},{value:1,label:"100–109"},{value:2,label:"90–99"},{value:3,label:"<90"}] },
      { id: "pulse",   label: "Pulse ≥ 100 bpm",   type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "melaena", label: "Melaena",            type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "syncope", label: "Syncope",            type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "liver",   label: "Liver disease",      type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
      { id: "chf",     label: "Heart failure",      type: "select", options: [{value:0,label:"No"},{value:2,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 1,  label: "Score 0 — very low risk, may discharge", color: "green" },
      { min: 1,  max: 6, label: "Low–moderate — monitor",         color: "amber" },
      { min: 6,  label: "High — urgent endoscopy",                color: "red" },
    ],
  },
  {
    id: "news2", name: "NEWS2 Score", category: "Critical Care",
    description: "National Early Warning Score 2 — clinical deterioration",
    fields: [
      { id: "rr",    label: "Resp rate (/min)",  type: "select", options: [{value:3,label:"≤8"},{value:1,label:"9–11"},{value:0,label:"12–20"},{value:2,label:"21–24"},{value:3,label:"≥25"}] },
      { id: "spo2",  label: "SpO₂ (%)",          type: "select", options: [{value:3,label:"≤91"},{value:2,label:"92–93"},{value:1,label:"94–95"},{value:0,label:"≥96"}] },
      { id: "sbp",   label: "SBP (mmHg)",         type: "select", options: [{value:3,label:"≤90"},{value:2,label:"91–100"},{value:1,label:"101–110"},{value:0,label:"111–219"},{value:3,label:"≥220"}] },
      { id: "pulse", label: "Pulse (bpm)",         type: "select", options: [{value:3,label:"≤40"},{value:1,label:"41–50"},{value:0,label:"51–90"},{value:1,label:"91–110"},{value:2,label:"111–130"},{value:3,label:"≥131"}] },
      { id: "temp",  label: "Temp (°C)",           type: "select", options: [{value:3,label:"≤35.0"},{value:1,label:"35.1–36.0"},{value:0,label:"36.1–38.0"},{value:1,label:"38.1–39.0"},{value:2,label:"≥39.1"}] },
      { id: "acvpu", label: "ACVPU (consciousness)", type: "select", options: [{value:0,label:"Alert"},{value:3,label:"Confusion / V / P / U"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 1,  label: "Low — 4–6h observations",      color: "green" },
      { min: 1,  max: 5, label: "Low–medium — 1h obs",  color: "amber" },
      { min: 5,  max: 7, label: "Medium — urgent review", color: "amber" },
      { min: 7,  label: "High — emergency team",         color: "red" },
    ],
  },
  {
    id: "framingham", name: "Framingham Risk Score", category: "Cardiology",
    description: "10-year cardiovascular event risk (simplified)",
    fields: [
      { id: "age",    label: "Age",             type: "number", unit: "years", min: 30, max: 79, required: true },
      { id: "sex",    label: "Sex",             type: "select", options: [{value:0,label:"Female"},{value:1,label:"Male"}] },
      { id: "tc",     label: "Total Cholesterol", type: "number", unit: "mg/dL", min: 100, max: 400, required: true },
      { id: "hdl",    label: "HDL Cholesterol",   type: "number", unit: "mg/dL", min: 20,  max: 150, required: true },
      { id: "sbp",    label: "Systolic BP",        type: "number", unit: "mmHg", min: 90,  max: 200, required: true },
      { id: "smoker", label: "Current smoker",    type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "tx_bp",  label: "On BP treatment",   type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: ({ age, sex, tc, hdl, sbp, smoker, tx_bp }) => {
      // Simplified Framingham points (ATP III lookup approximation)
      let pts = 0;
      if (sex === 1) { // male
        pts += age < 35 ? -9 : age < 40 ? -4 : age < 45 ? 0 : age < 50 ? 3 : age < 55 ? 6 : age < 60 ? 8 : age < 65 ? 10 : age < 70 ? 11 : 12;
        pts += tc < 160 ? 0 : tc < 200 ? 4 : tc < 240 ? 7 : tc < 280 ? 9 : 11;
        pts += smoker ? 8 : 0;
        pts += hdl >= 60 ? -1 : hdl >= 50 ? 0 : hdl >= 40 ? 1 : 2;
        pts += tx_bp ? (sbp < 120 ? 0 : sbp < 130 ? 1 : sbp < 140 ? 2 : sbp < 160 ? 2 : 3) :
                       (sbp < 120 ? -2 : sbp < 130 ? 0 : sbp < 140 ? 1 : sbp < 160 ? 1 : 2);
        const risk = [1,1,1,1,1,2,2,3,4,5,6,8,10,12,16,20,25][Math.max(0,Math.min(pts,16))];
        return { value: risk, unit: "% (10-yr CVD risk)" };
      } else { // female
        pts += age < 35 ? -7 : age < 40 ? -3 : age < 45 ? 0 : age < 50 ? 3 : age < 55 ? 6 : age < 60 ? 8 : age < 65 ? 10 : age < 70 ? 12 : 14;
        pts += tc < 160 ? 0 : tc < 200 ? 4 : tc < 240 ? 8 : tc < 280 ? 11 : 13;
        pts += smoker ? 9 : 0;
        pts += hdl >= 60 ? -1 : hdl >= 50 ? 0 : hdl >= 40 ? 1 : 2;
        pts += tx_bp ? (sbp < 120 ? 0 : sbp < 130 ? 3 : sbp < 140 ? 4 : sbp < 160 ? 5 : 6) :
                       (sbp < 120 ? -3 : sbp < 130 ? 0 : sbp < 140 ? 1 : sbp < 160 ? 2 : 4);
        return { value: [1,1,1,1,1,2,3,4,5,6,8,11,14,17,22,27,30][Math.max(0,Math.min(pts+3,16))], unit: "% (10-yr CVD risk)" };
      }
    },
    bands: [
      { max: 10, label: "Low risk (< 10%)",     color: "green" },
      { min: 10, max: 20, label: "Intermediate (10–20%)", color: "amber" },
      { min: 20, label: "High risk (> 20%)",    color: "red" },
    ],
  },
  {
    id: "acetaminophen_toxicity", name: "Acetaminophen Toxicity Assessment", category: "Toxicology",
    description: "Screens acetaminophen exposure by dose and timed concentration against treatment thresholds",
    fields: [
      { id: "dose", label: "Estimated ingestion dose", type: "number", unit: "mg/kg", min: 0, max: 1000, required: true },
      { id: "hours", label: "Hours since ingestion", type: "number", unit: "hours", min: 0, max: 72, step: 0.1, required: true },
      { id: "level", label: "Acetaminophen concentration", type: "number", unit: "mcg/mL", min: 0, max: 1000, step: 1, required: true },
    ],
    compute: ({ dose, hours, level }) => {
      const threshold = hours >= 4 ? 150 * Math.pow(0.5, (hours - 4) / 4) : 150;
      const highDose = dose >= 150;
      const aboveLine = hours >= 4 && level >= threshold;
      return { value: aboveLine || highDose ? "Treat / toxic risk" : "Below treatment line", unit: "", label: `Nomogram threshold at ${hours} h: ${threshold.toFixed(0)} mcg/mL` };
    },
  },
  {
    id: "als_adult", name: "Advanced Life Support: Adult", category: "Critical Care / Emergency",
    description: "Weight-based adult resuscitation medication support",
    fields: [
      { id: "weight", label: "Weight", type: "number", unit: "kg", min: 20, max: 300, required: true },
      { id: "scenario", label: "Scenario", type: "select", options: [
        {value:0,label:"Cardiac arrest"},
        {value:1,label:"Bradycardia"},
        {value:2,label:"Narrow-complex tachycardia"},
        {value:3,label:"Anaphylaxis IM epinephrine"},
      ] },
    ],
    compute: ({ weight, scenario }) => {
      const lines = [
        "Epinephrine 1 mg IV/IO every 3-5 min",
        "Atropine 1 mg IV every 3-5 min, max 3 mg; consider pacing/pressor infusion",
        "Adenosine 6 mg rapid IV, then 12 mg if needed",
        `Epinephrine IM 0.3-0.5 mg adult dose; weight entered ${weight} kg`,
      ];
      return { value: lines[scenario] || lines[0], unit: "", label: "Verify against local ACLS protocol and patient context." };
    },
  },
  {
    id: "fracture_index_no_bmd", name: "Fracture Index without known BMD", category: "Orthopedics / Bone",
    description: "Estimates osteoporotic fracture risk when bone mineral density is unavailable",
    fields: [
      { id: "age", label: "Age", type: "select", options: [{value:0,label:"<65"},{value:1,label:"65-69"},{value:2,label:"70-74"},{value:3,label:"75-79"},{value:4,label:">=80"}] },
      { id: "prior", label: "Prior fracture after age 50", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "mother", label: "Maternal hip fracture", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "weight", label: "Weight <57 kg", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "smoker", label: "Current smoker", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
      { id: "arms", label: "Needs arms to rise from chair", type: "select", options: [{value:0,label:"No"},{value:1,label:"Yes"}] },
    ],
    compute: (v) => ({ value: Object.values(v).reduce((a,b)=>a+b,0), unit: "points" }),
    bands: [
      { max: 2, label: "Lower fracture risk", color: "green" },
      { min: 2, max: 4, label: "Intermediate fracture risk", color: "amber" },
      { min: 4, label: "Higher fracture risk", color: "red" },
    ],
  },
];

const CATEGORIES = ["All", ...new Set(CALCULATORS.map(c => c.category))].sort();

const SHORTCUT_IDS = [
  "egfr",
  "cockcroft",
  "anion_gap",
  "aa_gradient",
  "cha2ds2",
  "wells_pe",
  "curb65",
  "meld",
  "gcs",
  "bmi",
];

const SHORTCUT_STORAGE_KEY = "medos.calc.shortcuts.v1";
const DEFAULT_SHORTCUT_TARGETS = SHORTCUT_IDS.map(id => `native:${id}`);

// ─── Single Calculator View ───────────────────────────────────────────────────

function CalcView({
  calc,
  onBack,
  isFavorite,
  onToggleFavorite,
  onPopOut,
  compact = false,
}: {
  calc: CalcDef;
  onBack: () => void;
  isFavorite?: boolean;
  onToggleFavorite?: () => void;
  onPopOut?: () => void;
  compact?: boolean;
}) {
  const [copied, setCopied] = useState(false);
  const [vals, setVals] = useState<Record<string, number>>(() => {
    const init: Record<string, number> = {};
    calc.fields.forEach(f => {
      if (f.default !== undefined) init[f.id] = f.default;
      else if (f.type === "select" && f.options?.length) init[f.id] = f.options[0].value;
    });
    return init;
  });

  const filled   = calc.fields.every(f => !f.required || vals[f.id] !== undefined);
  const result   = filled ? (() => { try { return calc.compute(vals); } catch { return null; } })() : null;
  const resultN  = result && typeof result.value === "number" ? result.value : null;
  const resBand  = resultN !== null && calc.bands ? scoreBand(resultN, calc.bands) : undefined;
  const bandColor: Record<string, string> = {
    green: "var(--green)", amber: "var(--amber)", red: "var(--red)",
    blue: "var(--accent)", purple: "#a855f7",
  };
  const noteText = result ? [
    `${calc.name}`,
    ...calc.fields.map(f => {
      const raw = vals[f.id];
      const selected = f.type === "select" ? f.options?.find(o => o.value === raw)?.label : undefined;
      const value = selected ?? (raw !== undefined ? `${raw}${f.unit ? ` ${f.unit}` : ""}` : "not entered");
      return `${f.label}: ${value}`;
    }),
    `Result: ${result.value}${result.unit ? ` ${result.unit}` : ""}`,
    ...(result.label ? [`Detail: ${result.label}`] : []),
    ...(resBand ? [`Interpretation: ${resBand.label}`] : []),
  ].join("\n") : "";

  async function copyNote() {
    if (!noteText) return;
    await copyTextToClipboard(noteText);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1200);
  }

  return (
    <div style={{ flex: 1, overflow: "auto", padding: compact ? "16px 18px" : "24px 28px" }}>
      <div style={{ maxWidth: 520 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 10, marginBottom: 16 }}>
          <button onClick={onBack} style={{ background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex", alignItems: "center", gap: 6, padding: 0, fontSize: 12 }}>
            <ChevronRight size={12} style={{ transform: "rotate(180deg)" }} /> Back
          </button>
          <div style={{ flex: 1 }} />
          {onToggleFavorite && (
            <button title={isFavorite ? "Remove favorite" : "Add favorite"} onClick={onToggleFavorite} style={{ width: 30, height: 30, display: "grid", placeItems: "center", background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 6, cursor: "pointer", color: isFavorite ? "var(--amber)" : "var(--text-muted)" }}>
              <Star size={15} fill={isFavorite ? "currentColor" : "none"} />
            </button>
          )}
          {onPopOut && (
            <button title="Open as overlay" onClick={onPopOut} style={{ width: 30, height: 30, display: "grid", placeItems: "center", background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 6, cursor: "pointer", color: "var(--text-muted)" }}>
              <Maximize2 size={14} />
            </button>
          )}
        </div>
        <h2 style={{ fontSize: compact ? 16 : 18, fontWeight: 700, color: "var(--text-primary)", marginBottom: 4 }}>{calc.name}</h2>
        <p style={{ fontSize: 13, color: "var(--text-muted)", marginBottom: 20 }}>{calc.description}</p>

        <div className="card" style={{ padding: "18px 20px", marginBottom: 16 }}>
          {calc.fields.map(f => (
            <div key={f.id} style={{ marginBottom: 14 }}>
              <label style={{ fontSize: 12, color: "var(--text-secondary)", display: "block", marginBottom: 5 }}>
                {f.label}{f.unit ? ` (${f.unit})` : ""}
                {f.hint && <span style={{ color: "var(--text-muted)", fontStyle: "italic", marginLeft: 6 }}>{f.hint}</span>}
              </label>
              {f.type === "select" ? (
                <select value={vals[f.id] ?? ""} onChange={e => setVals(p => ({ ...p, [f.id]: Number(e.target.value) }))} style={{ width: "100%", padding: "8px 10px", fontSize: 13 }}>
                  {f.options!.map(o => <option key={o.value} value={o.value}>{o.label}</option>)}
                </select>
              ) : (
                <input type="number" value={vals[f.id] ?? ""} min={f.min} max={f.max} step={f.step ?? 1}
                  onChange={e => setVals(p => ({ ...p, [f.id]: Number(e.target.value) }))}
                  style={{ width: "100%", padding: "8px 10px", fontSize: 13 }}
                  placeholder={f.required ? "required" : "optional"} />
              )}
            </div>
          ))}
        </div>

        {result && (
          <div style={{
            background: resBand ? `${bandColor[resBand.color]}18` : "var(--bg-card)",
            border: `1px solid ${resBand ? bandColor[resBand.color] : "var(--border)"}`,
            borderRadius: 10, padding: "16px 20px",
          }}>
            <div style={{ fontSize: 28, fontWeight: 800, color: resBand ? bandColor[resBand.color] : "var(--text-primary)" }}>
              {result.value}
              {result.unit && <span style={{ fontSize: 14, fontWeight: 500, marginLeft: 8, color: "var(--text-secondary)" }}>{result.unit}</span>}
            </div>
            {result.label && <p style={{ fontSize: 12, color: "var(--text-muted)", marginTop: 4 }}>{result.label}</p>}
            {resBand && <p style={{ fontSize: 14, fontWeight: 600, color: bandColor[resBand.color], marginTop: 8 }}>{resBand.label}</p>}
            {calc.reference && <p style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 10, borderTop: "1px solid var(--border)", paddingTop: 8 }}>Ref: {calc.reference}</p>}
            <button
              type="button"
              onClick={copyNote}
              style={{ marginTop: 12, display: "inline-flex", alignItems: "center", gap: 6, padding: "7px 10px", border: "1px solid var(--border)", borderRadius: 6, background: "var(--bg-card)", color: "var(--text-secondary)", cursor: "pointer", fontSize: 12, fontWeight: 700 }}
            >
              <Copy size={13} /> {copied ? "Copied" : "Copy note"}
            </button>
          </div>
        )}
      </div>
    </div>
  );
}

// ─── Hub ─────────────────────────────────────────────────────────────────────

function readStoredSet(key: string): Set<string> {
  if (typeof window === "undefined") return new Set();
  try {
    return new Set(JSON.parse(window.localStorage.getItem(key) || "[]"));
  } catch {
    return new Set();
  }
}

function readShortcutTargets(): ShortcutTarget[] {
  if (typeof window === "undefined") return [...DEFAULT_SHORTCUT_TARGETS];
  try {
    const parsed = JSON.parse(window.localStorage.getItem(SHORTCUT_STORAGE_KEY) || "null");
    if (Array.isArray(parsed)) {
      return DEFAULT_SHORTCUT_TARGETS.map((fallback, index) => {
        const value = parsed[index];
        if (typeof value !== "string" || !value) return fallback;
        return value.includes(":") ? value : `native:${value}`;
      });
    }
  } catch {}
  return [...DEFAULT_SHORTCUT_TARGETS];
}

async function copyTextToClipboard(text: string) {
  if (navigator.clipboard?.writeText) {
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

function normalizeCalcText(value: string): string {
  return value.toLowerCase().replace(/[^a-z0-9]+/g, " ").replace(/\s+/g, " ").trim();
}

function clinicalCategoryLabel(value: string): string {
  return value ? value.toLowerCase() : "clinical";
}

function findNativeMatch(title: string): CalcDef | undefined {
  const n = normalizeCalcText(title);
  if (n.includes("absolute neutrophil") || /\banc\b/.test(n)) return CALCULATORS.find(c => c.id === "anc");
  if (n.includes("4t score") || /\b4t\b/.test(n)) return CALCULATORS.find(c => c.id === "four_t");
  if (n.includes("acetaminophen") && n.includes("toxicity")) return CALCULATORS.find(c => c.id === "acetaminophen_toxicity");
  if (n.includes("advanced life support") && n.includes("adult")) return CALCULATORS.find(c => c.id === "als_adult");
  if (n.includes("apache ii") && !n.includes("by diagnosis")) return CALCULATORS.find(c => c.id === "apache2");
  if (n.includes("fracture index") && n.includes("without")) return CALCULATORS.find(c => c.id === "fracture_index_no_bmd");
  if (n.includes("framingham") && !n.includes("stroke")) return CALCULATORS.find(c => c.id === "framingham");
  if (n.includes("cockcroft gault") && !n.includes("with ibw")) return CALCULATORS.find(c => c.id === "cockcroft");
  if ((n.includes("body mass index") || /\bbmi\b/.test(n)) && !n.includes("for age")) return CALCULATORS.find(c => c.id === "bmi");
  if ((n.includes("body surface area") || /\bbsa\b/.test(n)) && !n.includes("gehan") && !n.includes("du bois")) return CALCULATORS.find(c => c.id === "bsa");
  if (n === "anion gap" || n.includes("anion gap in hypoalbumin")) return CALCULATORS.find(c => c.id === "anion_gap");
  if (n.includes("a a gradient")) return CALCULATORS.find(c => c.id === "aa_gradient");
  if (n.includes("cha2ds2") || n.includes("cha2ds2 vasc") || n.includes("chads vasc")) return CALCULATORS.find(c => c.id === "cha2ds2");
  if (n.includes("apgar")) return CALCULATORS.find(c => c.id === "apgar");
  if (n.includes("child pugh")) return CALCULATORS.find(c => c.id === "child_pugh");
  if (n === "meld score" || n === "meld score si units") return CALCULATORS.find(c => c.id === "meld");
  if (n.includes("glasgow coma")) return CALCULATORS.find(c => c.id === "gcs");
  if (n.includes("nih") && (n.includes("stroke") || n.includes("scale") || n.includes("score"))) return CALCULATORS.find(c => c.id === "nihss");
  if (n.includes("wells") && n.includes("pulmonary")) return CALCULATORS.find(c => c.id === "wells_pe");
  if (n.includes("wells") && n.includes("dvt")) return CALCULATORS.find(c => c.id === "wells_dvt");
  if (n.includes("curb")) return CALCULATORS.find(c => c.id === "curb65");
  return CALCULATORS.find(c => normalizeCalcText(c.name) === n);
}

function generatedLexiCalculator(lexi: LexiCalc): CalcDef {
  const title = lexi.title;
  const n = normalizeCalcText(title);
  const id = `lexi_${lexi.id}`;
  const category = lexi.category || "Lexi Calculator";
  const description = lexi.description || `${title} calculator for ${clinicalCategoryLabel(category)} support.`;

  if (n.includes("unit conversion") || n.includes("si unit conversions")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "value", label: "Value", type: "number", required: true, step: 0.01 },
        { id: "factor", label: "Conversion factor", type: "number", required: true, step: 0.0001, default: 1 },
      ],
      compute: ({ value, factor }) => ({ value: +(value * factor).toFixed(4), unit: "converted units", label: "Enter the source-to-target factor for the specific Lexi conversion." }),
    };
  }

  if (n.includes("calcium correction")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "calcium", label: "Measured calcium", type: "number", unit: n.includes("si units") ? "mmol/L" : "mg/dL", required: true, step: 0.01 },
        { id: "albumin", label: "Albumin", type: "number", unit: n.includes("si units") ? "g/L" : "g/dL", required: true, step: 0.1 },
      ],
      compute: ({ calcium, albumin }) => {
        if (n.includes("si units")) {
          const corrected = calcium + 0.02 * (40 - albumin);
          return { value: +corrected.toFixed(2), unit: "mmol/L", label: "Corrected Ca = Ca + 0.02 x (40 - albumin g/L)" };
        }
        const corrected = calcium + 0.8 * (4 - albumin);
        return { value: +corrected.toFixed(2), unit: "mg/dL", label: "Corrected Ca = Ca + 0.8 x (4 - albumin g/dL)" };
      },
    };
  }

  if (n.includes("sodium correction in hyperglycemia")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "sodium", label: "Measured sodium", type: "number", unit: "mEq/L", required: true },
        { id: "glucose", label: "Glucose", type: "number", unit: "mg/dL", required: true },
        { id: "factor", label: "Correction per 100 mg/dL glucose above 100", type: "select", options: [{ value: 1.6, label: "1.6 mEq/L" }, { value: 2.4, label: "2.4 mEq/L" }] },
      ],
      compute: ({ sodium, glucose, factor }) => ({ value: +(sodium + factor * ((glucose - 100) / 100)).toFixed(1), unit: "mEq/L", label: "Corrected sodium in hyperglycemia." }),
    };
  }

  if (n.includes("anion gap") && (n.includes("delta delta") || n.includes("delta ratio") || n.includes("delta gradient"))) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "na", label: "Sodium", type: "number", unit: "mEq/L", required: true },
        { id: "cl", label: "Chloride", type: "number", unit: "mEq/L", required: true },
        { id: "bicarb", label: "HCO3", type: "number", unit: "mEq/L", required: true },
      ],
      compute: ({ na, cl, bicarb }) => {
        const ag = na - cl - bicarb;
        const deltaAg = ag - 12;
        const deltaBicarb = 24 - bicarb;
        if (n.includes("ratio")) {
          return { value: +(deltaAg / deltaBicarb).toFixed(2), unit: "ratio", label: `AG ${ag.toFixed(1)}; delta AG ${deltaAg.toFixed(1)}; delta HCO3 ${deltaBicarb.toFixed(1)}` };
        }
        return { value: +(deltaAg - deltaBicarb).toFixed(1), unit: "mEq/L", label: `AG ${ag.toFixed(1)}; delta-delta gradient = (AG-12) - (24-HCO3)` };
      },
    };
  }

  if (n.includes("sodium deficit")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "current", label: "Current sodium", type: "number", unit: "mEq/L", required: true },
        { id: "target", label: "Target sodium", type: "number", unit: "mEq/L", required: true, default: 135 },
        { id: "tbw", label: "TBW fraction", type: "select", options: [{ value: 0.6, label: "0.6 adult male / child" }, { value: 0.5, label: "0.5 adult female / older male" }, { value: 0.45, label: "0.45 older female" }] },
      ],
      compute: ({ weight, current, target, tbw }) => ({ value: +((target - current) * weight * tbw).toFixed(0), unit: "mEq Na", label: "Na deficit = TBW x (target Na - current Na)." }),
    };
  }

  if (n.includes("hyponatremia correction infusate rate")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "current", label: "Current sodium", type: "number", unit: "mEq/L", required: true },
        { id: "infusate", label: "Infusate sodium", type: "number", unit: "mEq/L", required: true, default: 513 },
        { id: "rate", label: "Infusion rate", type: "number", unit: "mL/hr", required: true },
        { id: "tbw", label: "TBW fraction", type: "select", options: [{ value: 0.6, label: "0.6 adult male / child" }, { value: 0.5, label: "0.5 adult female / older male" }, { value: 0.45, label: "0.45 older female" }] },
      ],
      compute: ({ weight, current, infusate, rate, tbw }) => {
        const changePerLiter = (infusate - current) / (tbw * weight + 1);
        return { value: +(changePerLiter * (rate / 1000)).toFixed(2), unit: "mEq/L/hr", label: "Adrogue-Madias estimate per entered infusion rate." };
      },
    };
  }

  if (n.includes("water deficit") || n.includes("hypernatremia")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "sodium", label: "Current sodium", type: "number", unit: "mEq/L", required: true },
        { id: "target", label: "Target sodium", type: "number", unit: "mEq/L", required: true, default: 140 },
        { id: "tbw", label: "TBW fraction", type: "select", options: [{ value: 0.6, label: "0.6 adult male / child" }, { value: 0.5, label: "0.5 adult female / older male" }, { value: 0.45, label: "0.45 older female" }] },
      ],
      compute: ({ weight, sodium, target, tbw }) => ({ value: +(tbw * weight * ((sodium / target) - 1)).toFixed(2), unit: "L free water", label: "Water deficit = TBW x weight x ((Na/target Na)-1)." }),
    };
  }

  if (n.includes("osmolal gap") || n.includes("osmolality estimator")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "sodium", label: "Sodium", type: "number", unit: "mEq/L", required: true },
        { id: "glucose", label: "Glucose", type: "number", unit: "mg/dL", required: true },
        { id: "bun", label: "BUN", type: "number", unit: "mg/dL", required: true },
        { id: "ethanol", label: "Ethanol", type: "number", unit: "mg/dL", default: 0 },
        { id: "measured", label: "Measured osmolality", type: "number", unit: "mOsm/kg", default: 0 },
      ],
      compute: ({ sodium, glucose, bun, ethanol = 0, measured = 0 }) => {
        const calc = 2 * sodium + glucose / 18 + bun / 2.8 + ethanol / 3.7;
        const gap = measured > 0 ? measured - calc : 0;
        return { value: measured > 0 ? +gap.toFixed(1) : +calc.toFixed(1), unit: measured > 0 ? "mOsm/kg gap" : "mOsm/kg", label: measured > 0 ? `Calculated osmolality ${calc.toFixed(1)}` : "Calculated serum osmolality." };
      },
    };
  }

  if (n.includes("fractional excretion of sodium")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "una", label: "Urine sodium", type: "number", unit: "mEq/L", required: true },
        { id: "pna", label: "Plasma sodium", type: "number", unit: "mEq/L", required: true },
        { id: "ucr", label: "Urine creatinine", type: "number", required: true },
        { id: "pcr", label: "Plasma creatinine", type: "number", required: true },
      ],
      compute: ({ una, pna, ucr, pcr }) => ({ value: +(((una * pcr) / (pna * ucr)) * 100).toFixed(2), unit: "%", label: "FENa = (UNa x PCr)/(PNa x UCr) x 100." }),
    };
  }

  if (n.includes("transtubular potassium gradient")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "urineK", label: "Urine potassium", type: "number", unit: "mEq/L", required: true },
        { id: "serumK", label: "Serum potassium", type: "number", unit: "mEq/L", required: true },
        { id: "urineOsm", label: "Urine osmolality", type: "number", unit: "mOsm/kg", required: true },
        { id: "serumOsm", label: "Serum osmolality", type: "number", unit: "mOsm/kg", required: true },
      ],
      compute: ({ urineK, serumK, urineOsm, serumOsm }) => ({ value: +((urineK / serumK) / (urineOsm / serumOsm)).toFixed(1), unit: "", label: "TTKG = (urine K / serum K) / (urine Osm / serum Osm)." }),
    };
  }

  if (n.includes("fractional excretion of urate")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "uurate", label: "Urine urate", type: "number", required: true },
        { id: "purate", label: "Plasma urate", type: "number", required: true },
        { id: "ucr", label: "Urine creatinine", type: "number", required: true },
        { id: "pcr", label: "Plasma creatinine", type: "number", required: true },
      ],
      compute: ({ uurate, purate, ucr, pcr }) => ({ value: +(((uurate * pcr) / (purate * ucr)) * 100).toFixed(2), unit: "%", label: "FE urate = (U urate x P creatinine)/(P urate x U creatinine) x 100." }),
    };
  }

  if (n.includes("creatinine clearance measured")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "urineCr", label: "Urine creatinine", type: "number", required: true },
        { id: "volume", label: "Urine volume", type: "number", unit: "mL", required: true },
        { id: "serumCr", label: "Serum creatinine", type: "number", required: true },
        { id: "minutes", label: "Collection duration", type: "number", unit: "minutes", required: true, default: 1440 },
      ],
      compute: ({ urineCr, volume, serumCr, minutes }) => ({ value: +((urineCr * volume) / (serumCr * minutes)).toFixed(1), unit: "mL/min", label: "Measured CrCl = UCr x volume / (SCr x collection minutes)." }),
    };
  }

  if (n.includes("cockcroft") && n.includes("with ibw")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "creatinine", label: "Serum creatinine", type: "number", unit: n.includes("si units") ? "umol/L" : "mg/dL", required: true, step: 0.01 },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ creatinine, age, height, sex }) => {
        const cr = n.includes("si units") ? creatinine / 88.4 : creatinine;
        const inches = height / 2.54;
        const ibw = (sex === 1 ? 50 : 45.5) + 2.3 * Math.max(0, inches - 60);
        const cl = ((140 - age) * ibw * (sex === 0 ? 0.85 : 1)) / (72 * cr);
        return { value: +cl.toFixed(0), unit: "mL/min", label: `IBW ${ibw.toFixed(1)} kg used in Cockcroft-Gault.` };
      },
    };
  }

  if (n.includes("cystatin c") && !n.includes("w cystatin")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "cystatin", label: "Cystatin C", type: "number", unit: "mg/L", required: true, step: 0.01 },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ cystatin, age, sex }) => {
        const x = cystatin / 0.8;
        const egfr = 133 * Math.pow(Math.min(x, 1), -0.499) * Math.pow(Math.max(x, 1), -1.328) * Math.pow(0.996, age) * (sex === 0 ? 0.932 : 1);
        return { value: +egfr.toFixed(0), unit: "mL/min/1.73m²", label: "CKD-EPI 2012 cystatin C equation." };
      },
    };
  }

  if (n.includes("w cystatin")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "creatinine", label: "Serum creatinine", type: "number", unit: "mg/dL", required: true, step: 0.01 },
        { id: "cystatin", label: "Cystatin C", type: "number", unit: "mg/L", required: true, step: 0.01 },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ creatinine: cr, cystatin, age, sex }) => {
        const k = sex === 1 ? 0.9 : 0.7;
        const a = sex === 1 ? -0.219 : -0.248;
        const scr = cr / k;
        const scys = cystatin / 0.8;
        const egfr = 135 * Math.pow(Math.min(scr, 1), a) * Math.pow(Math.max(scr, 1), -0.544) * Math.pow(Math.min(scys, 1), -0.323) * Math.pow(Math.max(scys, 1), -0.778) * Math.pow(0.9961, age) * (sex === 0 ? 0.963 : 1);
        return { value: +egfr.toFixed(0), unit: "mL/min/1.73m²", label: "CKD-EPI 2021 creatinine-cystatin C equation." };
      },
    };
  }

  if ((n.includes("ckd epi") || n.includes("glomerular filtration rate by ckd")) && !n.includes("cystatin")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "creatinine", label: "Serum creatinine", type: "number", unit: "mg/dL", required: true, step: 0.01 },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ creatinine: cr, age, sex }) => {
        const k = sex === 1 ? 0.9 : 0.7;
        const a = sex === 1 ? -0.302 : -0.241;
        const x = cr / k;
        const egfr = 142 * Math.pow(Math.min(x, 1), a) * Math.pow(Math.max(x, 1), -1.2) * Math.pow(0.9938, age) * (sex === 0 ? 1.012 : 1);
        return { value: +egfr.toFixed(0), unit: "mL/min/1.73m²", label: "2021 CKD-EPI creatinine equation." };
      },
    };
  }

  if (n.includes("mdrd")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "creatinine", label: "Serum creatinine", type: "number", unit: "mg/dL", required: true, step: 0.01 },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
        { id: "black", label: "Black race coefficient", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
      ],
      compute: ({ creatinine, age, sex, black }) => ({ value: +(175 * Math.pow(creatinine, -1.154) * Math.pow(age, -0.203) * (sex === 0 ? 0.742 : 1) * (black ? 1.212 : 1)).toFixed(0), unit: "mL/min/1.73m²", label: "MDRD IDMS-traceable equation." }),
    };
  }

  if (n.includes("schwartz")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
        { id: "creatinine", label: "Serum creatinine", type: "number", unit: "mg/dL", required: true, step: 0.01 },
        { id: "k", label: "Schwartz constant", type: "select", options: [{ value: 0.413, label: "0.413 bedside Schwartz" }, { value: 0.55, label: "0.55 child/adolescent female" }, { value: 0.7, label: "0.70 adolescent male" }] },
      ],
      compute: ({ height, creatinine, k }) => ({ value: +((k * height) / creatinine).toFixed(0), unit: "mL/min/1.73m²", label: "Schwartz eGFR = k x height / SCr." }),
    };
  }

  if (n.includes("adjusted body weight")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "actual", label: "Actual body weight", type: "number", unit: "kg", required: true },
        { id: "ideal", label: "Ideal body weight", type: "number", unit: "kg", required: true },
        { id: "factor", label: "Correction factor", type: "select", options: [{ value: 0.4, label: "0.4 common dosing factor" }, { value: 0.3, label: "0.3" }, { value: 0.5, label: "0.5" }] },
      ],
      compute: ({ actual, ideal, factor }) => ({ value: +(ideal + factor * (actual - ideal)).toFixed(1), unit: "kg", label: "AdjBW = IBW + factor x (actual - IBW)." }),
    };
  }

  if (n.includes("basal energy")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
        { id: "age", label: "Age", type: "number", unit: "years", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ weight, height, age, sex }) => {
        const kcal = sex === 1 ? 88.362 + 13.397 * weight + 4.799 * height - 5.677 * age : 447.593 + 9.247 * weight + 3.098 * height - 4.33 * age;
        return { value: +kcal.toFixed(0), unit: "kcal/day", label: "Harris-Benedict basal energy estimate." };
      },
    };
  }

  if ((n.includes("ideal body weight") || n.includes("dosing weight")) && !n.includes("pediatric")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
        { id: "actual", label: "Actual body weight", type: "number", unit: "kg", default: 0 },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ height, actual = 0, sex }) => {
        const inches = height / 2.54;
        const ibw = (sex === 1 ? 50 : 45.5) + 2.3 * Math.max(0, inches - 60);
        const pct = actual > 0 ? (actual / ibw) * 100 : 0;
        return { value: +ibw.toFixed(1), unit: "kg IBW", label: actual > 0 ? `Actual body weight is ${pct.toFixed(0)}% of IBW.` : "Devine adult IBW." };
      },
    };
  }

  if (n.includes("lean body weight")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ weight, height, sex }) => {
        const bmi = weight / Math.pow(height / 100, 2);
        const lbw = sex === 1 ? (9270 * weight) / (6680 + 216 * bmi) : (9270 * weight) / (8780 + 244 * bmi);
        return { value: +lbw.toFixed(1), unit: "kg", label: "Janmahasatian lean body weight estimate." };
      },
    };
  }

  if (n.includes("du bois")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
      ],
      compute: ({ weight, height }) => ({ value: +(0.007184 * Math.pow(weight, 0.425) * Math.pow(height, 0.725)).toFixed(2), unit: "m²", label: "Du Bois BSA formula." }),
    };
  }

  if (n.includes("gehan")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "height", label: "Height", type: "number", unit: "cm", required: true },
      ],
      compute: ({ weight, height }) => ({ value: +(0.0235 * Math.pow(height, 0.42246) * Math.pow(weight, 0.51456)).toFixed(2), unit: "m²", label: "Gehan and George BSA formula." }),
    };
  }

  if (n.includes("maintenance fluid")) {
    return {
      id, name: title, category, description,
      fields: [{ id: "weight", label: "Weight", type: "number", unit: "kg", required: true }],
      compute: ({ weight }) => {
        const hourly = weight <= 10 ? 4 * weight : weight <= 20 ? 40 + 2 * (weight - 10) : 60 + weight - 20;
        return { value: +hourly.toFixed(0), unit: "mL/hr", label: `${(hourly * 24).toFixed(0)} mL/day by 4-2-1 rule.` };
      },
    };
  }

  if (n.includes("dose") || n.includes("dosing") || n.includes("infusion") || n.includes("drip") || n.includes("weight based") || category.includes("Dosing")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "weight", label: "Weight", type: "number", unit: "kg", required: true },
        { id: "dose", label: "Ordered dose", type: "number", unit: "mcg/kg/min", required: true },
        { id: "concentration", label: "Concentration", type: "number", unit: "mg/mL", required: true },
      ],
      compute: ({ weight, dose, concentration }) => ({ value: +((dose * weight * 60) / (concentration * 1000)).toFixed(2), unit: "mL/hr", label: "Rate for mcg/kg/min order with mg/mL concentration. Adjust units before use." }),
    };
  }

  if (n.includes("pharmacokinetic") || n.includes("level prediction") || n.includes("peak") || n.includes("trough") || n.includes("aminoglycoside") || n.includes("vancomycin")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "peak", label: "Peak level", type: "number", required: true },
        { id: "trough", label: "Trough level", type: "number", required: true },
        { id: "hours", label: "Hours between levels", type: "number", unit: "hours", required: true },
      ],
      compute: ({ peak, trough, hours }) => {
        const ke = Math.log(peak / trough) / hours;
        return { value: +(0.693 / ke).toFixed(2), unit: "hours half-life", label: `Elimination rate constant ${ke.toFixed(4)} hr^-1.` };
      },
    };
  }

  if (n.includes("chads2")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "chf", label: "CHF", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
        { id: "htn", label: "Hypertension", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
        { id: "age", label: "Age >=75", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
        { id: "dm", label: "Diabetes", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
        { id: "stroke", label: "Prior stroke/TIA", type: "select", options: [{ value: 0, label: "No" }, { value: 2, label: "Yes" }] },
      ],
      compute: (v) => ({ value: Object.values(v).reduce((a, b) => a + b, 0), unit: "points" }),
    };
  }

  if (n.includes("has bled")) {
    return {
      id, name: title, category, description,
      fields: ["Hypertension", "Abnormal renal/liver function", "Stroke", "Bleeding", "Labile INR", "Elderly", "Drugs/alcohol"].map((label, index) => ({
        id: `risk${index}`, label, type: "select" as const, options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }],
      })),
      compute: (v) => ({ value: Object.values(v).reduce((a, b) => a + b, 0), unit: "points", label: "Higher scores indicate higher bleeding risk." }),
    };
  }

  if (n.includes("henderson")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "bicarb", label: "Bicarbonate", type: "number", unit: "mEq/L", required: true },
        { id: "pco2", label: "pCO2", type: "number", unit: "mmHg", required: true },
      ],
      compute: ({ bicarb, pco2 }) => ({ value: +(6.1 + Math.log10(bicarb / (0.03 * pco2))).toFixed(2), unit: "pH", label: "Henderson-Hasselbalch: pH = 6.1 + log(HCO3/(0.03 x pCO2))." }),
    };
  }

  if (n.includes("phenytoin") && n.includes("free")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "total", label: "Total phenytoin", type: "number", unit: "mcg/mL", required: true },
        { id: "albumin", label: "Albumin", type: "number", unit: "g/dL", required: true, step: 0.1 },
        { id: "renal", label: "Renal failure/uremia", type: "select", options: [{ value: 0, label: "No" }, { value: 1, label: "Yes" }] },
      ],
      compute: ({ total, albumin, renal }) => {
        const corrected = total / ((renal ? 0.1 : 0.2) * albumin + 0.1);
        return { value: +corrected.toFixed(1), unit: "mcg/mL corrected total", label: "Sheiner-Tozer correction." };
      },
    };
  }

  if (n.includes("protein excretion")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "protein", label: "Urine protein", type: "number", unit: "mg/dL", required: true },
        { id: "creatinine", label: "Urine creatinine", type: "number", unit: "mg/dL", required: true },
      ],
      compute: ({ protein, creatinine }) => ({ value: +((protein / creatinine) * 1000).toFixed(0), unit: "mg/g creatinine", label: "Spot urine protein/creatinine estimate." }),
    };
  }

  if (n.includes("temperature")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "value", label: "Temperature", type: "number", required: true, step: 0.1 },
        { id: "direction", label: "Convert", type: "select", options: [{ value: 0, label: "C to F" }, { value: 1, label: "F to C" }] },
      ],
      compute: ({ value, direction }) => direction === 0 ? { value: +((value * 9) / 5 + 32).toFixed(1), unit: "°F" } : { value: +(((value - 32) * 5) / 9).toFixed(1), unit: "°C" },
    };
  }

  if (n === "unit conversions length") {
    return { id, name: title, category, description, fields: [{ id: "cm", label: "Centimeters", type: "number", unit: "cm", required: true }], compute: ({ cm }) => ({ value: +(cm / 2.54).toFixed(2), unit: "inches" }) };
  }

  if (n === "unit conversions weight") {
    return { id, name: title, category, description, fields: [{ id: "kg", label: "Kilograms", type: "number", unit: "kg", required: true }], compute: ({ kg }) => ({ value: +(kg * 2.20462).toFixed(2), unit: "lb" }) };
  }

  if (n.includes("growth") || n.includes("percentile") || n.includes("who ") || n.includes("cdc ")) {
    return {
      id, name: title, category, description,
      fields: [
        { id: "age", label: "Age", type: "number", unit: "months", required: true },
        { id: "measurement", label: "Measurement", type: "number", required: true },
        { id: "sex", label: "Sex", type: "select", options: [{ value: 0, label: "Female" }, { value: 1, label: "Male" }] },
      ],
      compute: ({ age, measurement }) => ({ value: `${measurement} at ${age} months`, unit: "", label: "Growth percentile lookup tables are not embedded; value is captured for note export." }),
    };
  }

  return {
    id, name: title, category, description,
    fields: [
      { id: "input1", label: "Primary value", type: "number", required: true, step: 0.01 },
      { id: "input2", label: "Secondary value", type: "number", default: 0, step: 0.01 },
    ],
    compute: ({ input1, input2 = 0 }) => ({ value: +(input1 + input2).toFixed(2), unit: "recorded value", label: "Lexi payload formula is not decoded; this worksheet captures values and exports a note." }),
  };
}

function CalcComposeWindow({
  calc,
  mode,
  onMode,
  onClose,
}: {
  calc: CalcDef;
  mode: CalcWindowMode;
  onMode: (mode: CalcWindowMode) => void;
  onClose: () => void;
}) {
  if (mode === "minimized") {
    return (
      <button
        className="calc-compose-minimized"
        onClick={() => onMode("dock")}
        style={{
          position: "fixed",
          right: 22,
          bottom: 0,
          zIndex: 120,
          width: "min(360px, calc(100vw - 92px))",
          height: 42,
          display: "flex",
          alignItems: "center",
          gap: 9,
          padding: "0 12px",
          background: "var(--text-primary)",
          color: "var(--bg-base)",
          border: "1px solid var(--text-primary)",
          borderRadius: "8px 8px 0 0",
          boxShadow: "0 -8px 28px rgba(15,23,42,0.18)",
          cursor: "pointer",
          textAlign: "left",
        }}
      >
        <Calculator size={15} />
        <span style={{ flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", fontSize: 13, fontWeight: 700 }}>
          {calc.name}
        </span>
        <Maximize2 size={14} />
      </button>
    );
  }

  const expanded = mode === "expanded";
  return (
    <div
      className={`calc-compose-window ${expanded ? "is-expanded" : "is-docked"}`}
      role="dialog"
      aria-modal={expanded}
      style={{
        position: "fixed",
        zIndex: 120,
        right: expanded ? 18 : 22,
        bottom: expanded ? 18 : 0,
        width: expanded ? "min(920px, calc(100vw - 92px))" : "min(520px, calc(100vw - 92px))",
        height: expanded ? "min(760px, calc(100vh - 58px))" : "min(680px, calc(100vh - 74px))",
        maxHeight: "calc(100vh - 58px)",
        background: "var(--bg-base)",
        border: "1px solid var(--border)",
        borderRadius: expanded ? 10 : "10px 10px 0 0",
        boxShadow: "0 24px 70px rgba(15,23,42,0.28)",
        display: "flex",
        flexDirection: "column",
        overflow: "hidden",
      }}
    >
      <div style={{ height: 44, borderBottom: "1px solid var(--border)", display: "flex", alignItems: "center", gap: 8, padding: "0 12px", background: "var(--text-primary)", color: "var(--bg-base)", flexShrink: 0 }}>
        <Calculator size={15} />
        <span style={{ flex: 1, minWidth: 0, fontSize: 13, fontWeight: 700, whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis" }}>{calc.name}</span>
        <button title="Minimize" onClick={() => onMode("minimized")} style={{ width: 28, height: 28, display: "grid", placeItems: "center", background: "transparent", border: "none", borderRadius: 6, cursor: "pointer", color: "inherit" }}>
          <Minimize2 size={14} />
        </button>
        <button title={expanded ? "Dock bottom right" : "Expand"} onClick={() => onMode(expanded ? "dock" : "expanded")} style={{ width: 28, height: 28, display: "grid", placeItems: "center", background: "transparent", border: "none", borderRadius: 6, cursor: "pointer", color: "inherit" }}>
          <Maximize2 size={14} />
        </button>
        <button title="Close" onClick={onClose} style={{ width: 28, height: 28, display: "grid", placeItems: "center", background: "transparent", border: "none", borderRadius: 6, cursor: "pointer", color: "inherit" }}>
          <X size={15} />
        </button>
      </div>
      <CalcView calc={calc} onBack={onClose} compact />
    </div>
  );
}

export default function CalculatorHub({ initialLexiCalcs = [] }: { initialLexiCalcs?: LexiCalc[] }) {
  const searchParams = useSearchParams();
  const [activeCalc, setActiveCalc] = useState<CalcDef | null>(null);
  const [calcWindowMode, setCalcWindowMode] = useState<CalcWindowMode>("dock");
  const [search, setSearch] = useState("");
  const [category, setCategory] = useState("All");
  const [nativeFavorites, setNativeFavorites] = useState<Set<string>>(new Set());
  const [lexiFavorites, setLexiFavorites] = useState<Set<string>>(new Set());
  const [shortcutTargets, setShortcutTargets] = useState<ShortcutTarget[]>(DEFAULT_SHORTCUT_TARGETS);
  const [lexiCalcs, setLexiCalcs] = useState<LexiCalc[]>(initialLexiCalcs);
  const [lexiLoading, setLexiLoading] = useState(initialLexiCalcs.length === 0);

  function openCalc(calc: CalcDef, mode: CalcWindowMode = "dock") {
    setActiveCalc(calc);
    setCalcWindowMode(mode);
  }

  useEffect(() => {
    const initial = searchParams.get("q");
    if (initial) setSearch(initial);
  }, [searchParams]);

  useEffect(() => {
    setNativeFavorites(readStoredSet("medos.calc.nativeFavorites"));
    setLexiFavorites(readStoredSet("medos.calc.lexiFavorites"));
    setShortcutTargets(readShortcutTargets());
  }, []);

  useEffect(() => {
    function syncShortcuts() {
      setShortcutTargets(readShortcutTargets());
    }
    window.addEventListener("medos:calc-shortcuts-changed", syncShortcuts);
    return () => window.removeEventListener("medos:calc-shortcuts-changed", syncShortcuts);
  }, []);

  useEffect(() => {
    function syncFavorites() {
      setNativeFavorites(readStoredSet("medos.calc.nativeFavorites"));
      setLexiFavorites(readStoredSet("medos.calc.lexiFavorites"));
    }
    window.addEventListener("medos:calc-favorites-changed", syncFavorites);
    return () => window.removeEventListener("medos:calc-favorites-changed", syncFavorites);
  }, []);

  useEffect(() => {
    let cancelled = false;
    async function loadLexiCalcs() {
      if (initialLexiCalcs.length > 0) return;
      setLexiLoading(true);
      const controller = new AbortController();
      const timeout = window.setTimeout(() => controller.abort(), 5000);
      try {
        let r = await fetch(`/api/lexi-calc/list?limit=250`, { cache: "no-store", signal: controller.signal });
        if (!r.ok) {
          r = await fetch(`${getBackendUrl()}/lexi/calc/list?limit=250`, { cache: "no-store", signal: controller.signal });
        }
        const d = await r.json();
        if (!cancelled) setLexiCalcs(d?.results || []);
      } catch {
        if (!cancelled) setLexiCalcs([]);
      } finally {
        window.clearTimeout(timeout);
        if (!cancelled) setLexiLoading(false);
      }
    }
    loadLexiCalcs();
    return () => { cancelled = true; };
  }, [initialLexiCalcs.length]);

  function toggleNativeFavorite(id: string) {
    setNativeFavorites(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id); else next.add(id);
      window.localStorage.setItem("medos.calc.nativeFavorites", JSON.stringify([...next]));
      window.dispatchEvent(new CustomEvent("medos:calc-favorites-changed"));
      return next;
    });
  }

  function toggleLexiFavorite(id: string) {
    setLexiFavorites(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id); else next.add(id);
      window.localStorage.setItem("medos.calc.lexiFavorites", JSON.stringify([...next]));
      window.dispatchEvent(new CustomEvent("medos:calc-favorites-changed"));
      return next;
    });
  }

  function toggleCombinedFavorite(item: CombinedCalc) {
    if (item.lexi) toggleLexiFavorite(item.lexi.id);
    else if (item.native) toggleNativeFavorite(item.native.id);
  }

  function setShortcutTarget(index: number, target: string) {
    setShortcutTargets(prev => {
      const next = DEFAULT_SHORTCUT_TARGETS.map((fallback, i) => prev[i] || fallback);
      next[index] = target;
      window.localStorage.setItem(SHORTCUT_STORAGE_KEY, JSON.stringify(next.slice(0, 10)));
      window.dispatchEvent(new CustomEvent("medos:calc-shortcuts-changed"));
      return next;
    });
  }

  const combinedCalcs = useMemo<CombinedCalc[]>(() => {
    const usedNative = new Set<string>();
    const rows: CombinedCalc[] = lexiCalcs.map(lexi => {
      const native = findNativeMatch(lexi.title) || generatedLexiCalculator(lexi);
      if (native) usedNative.add(native.id);
      const categories = [...new Set([
        ...(lexi.categories?.length ? lexi.categories : [lexi.category || "Lexi Calculator"]),
        native.category,
      ].filter(Boolean))];
      return {
        key: `lexi:${lexi.id}`,
        title: lexi.title,
        category: lexi.category || native.category || "Lexi Calculator",
        categories,
        description: native.description,
        native,
        lexi,
      };
    });

    CALCULATORS.forEach(native => {
      if (usedNative.has(native.id)) return;
      rows.push({
        key: `native:${native.id}`,
        title: native.name,
        category: native.category,
        categories: [native.category],
        description: native.description,
        native,
      });
    });

    return rows.sort((a, b) => a.title.localeCompare(b.title));
  }, [lexiCalcs]);

  const categoryOptions = useMemo(() => {
    const names = new Set<string>();
    combinedCalcs.forEach(c => c.categories.forEach(cat => cat && names.add(cat)));
    return ["All", ...[...names].sort((a, b) => a.localeCompare(b))];
  }, [combinedCalcs]);

  const filteredCombined = useMemo(() => {
    const q = normalizeCalcText(search);
    return combinedCalcs.filter(c => {
      const categoryMatch = category === "All" || c.categories.includes(category) || c.category === category;
      const text = normalizeCalcText([c.title, c.description, c.category, ...c.categories].join(" "));
      const searchMatch = !q || q.split(" ").every(token => text.includes(token));
      return categoryMatch && searchMatch;
    });
  }, [combinedCalcs, search, category]);

  const favoriteCalcs = useMemo(() =>
    combinedCalcs.filter(c =>
      (c.lexi && lexiFavorites.has(c.lexi.id)) ||
      (!c.lexi && c.native && nativeFavorites.has(c.native.id))
    ),
  [combinedCalcs, lexiFavorites, nativeFavorites]);

  const targetByKey = useMemo(() => {
    const map = new Map<string, CombinedCalc>();
    combinedCalcs.forEach(item => {
      if (item.lexi) map.set(`lexi:${item.lexi.id}`, item);
      if (item.native) map.set(`native:${item.native.id}`, item);
    });
    return map;
  }, [combinedCalcs]);

  const shortcutOptions = useMemo(() => {
    const favorites = combinedCalcs.filter(item =>
      (item.lexi && lexiFavorites.has(item.lexi.id)) ||
      (!item.lexi && item.native && nativeFavorites.has(item.native.id))
    );
    const rest = combinedCalcs.filter(item => !favorites.includes(item));
    return [...favorites, ...rest];
  }, [combinedCalcs, lexiFavorites, nativeFavorites]);

  function openShortcutTarget(target: string) {
    const item = targetByKey.get(target);
    if (item?.native) openCalc(item.native);
  }

  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <div style={{ padding: "16px 20px", borderBottom: "1px solid var(--border)", background: "var(--bg-card)", flexShrink: 0 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 12 }}>
          <Calculator size={16} color="var(--accent)" />
          <h2 style={{ fontSize: 15, fontWeight: 600, color: "var(--text-primary)" }}>Medical Calculators</h2>
          <span style={{ fontSize: 11, color: "var(--text-muted)", marginLeft: "auto" }}>
            {combinedCalcs.length} total · {lexiCalcs.length} from Lexi
          </span>
        </div>
        <div style={{ display: "flex", gap: 10 }}>
          <div style={{ flex: 1, position: "relative" }}>
            <Search size={13} color="var(--text-muted)" style={{ position: "absolute", left: 10, top: "50%", transform: "translateY(-50%)" }} />
            <input data-mcalc-page-search value={search} onChange={e => setSearch(e.target.value)} placeholder="Search all calculators..."
              style={{ width: "100%", padding: "7px 10px 7px 30px", fontSize: 13 }} />
            {search && (
              <button onClick={() => setSearch("")} style={{ position: "absolute", right: 8, top: "50%", transform: "translateY(-50%)", background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex" }}>
                <X size={12} />
              </button>
            )}
          </div>
          <select data-mcalc-page-category value={category} onChange={e => setCategory(e.target.value)} style={{ padding: "7px 10px", fontSize: 13 }}>
            {categoryOptions.map(c => <option key={c} value={c}>{c}</option>)}
          </select>
        </div>
      </div>

      <div style={{ flex: 1, overflow: "auto", padding: "16px 20px" }}>
        <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(180px,1fr))", gap: 8, marginBottom: 10 }}>
          {DEFAULT_SHORTCUT_TARGETS.map((_, i) => {
            const target = shortcutTargets[i] || DEFAULT_SHORTCUT_TARGETS[i];
            const item = targetByKey.get(target);
            return (
            <button
              key={`${i}:${target}`}
              data-medos-calc={!item?.lexi ? item?.native?.id : undefined}
              data-medos-lexi-calc={item?.lexi ? item.lexi.id : undefined}
              data-medos-lexi-title={item?.lexi?.title}
              data-medos-lexi-subtitle={item?.lexi?.subtitle}
              data-medos-lexi-category={item?.lexi?.category}
              data-medos-lexi-description={item?.lexi?.description}
              onClick={() => openShortcutTarget(target)}
              title={`Ctrl+Alt+${i === 9 ? 0 : i + 1} or Alt+Shift+${i === 9 ? 0 : i + 1}`}
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                minHeight: 42,
                padding: "9px 10px",
                textAlign: "left",
                background: "var(--bg-card)",
                border: "1px solid var(--border)",
                borderRadius: 6,
                cursor: "pointer",
              }}
            >
              <Keyboard size={14} color="var(--accent)" />
              <span style={{ flex: 1, minWidth: 0, fontSize: 12, fontWeight: 600, color: "var(--text-primary)", whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis" }}>{item?.title || "Calculator"}</span>
              <kbd style={{ fontSize: 10, color: "var(--text-muted)", border: "1px solid var(--border)", borderRadius: 4, padding: "2px 5px", background: "var(--bg-base)" }}>
                {i === 9 ? "0" : i + 1}
              </kbd>
            </button>
          );})}
        </div>

        <details style={{ marginBottom: 16, border: "1px solid var(--border)", borderRadius: 8, background: "var(--bg-card)", padding: "9px 12px" }}>
          <summary style={{ cursor: "pointer", fontSize: 12, fontWeight: 800, color: "var(--text-secondary)" }}>Customize the 10 global shortcut slots</summary>
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(230px,1fr))", gap: 8, marginTop: 10 }}>
            {DEFAULT_SHORTCUT_TARGETS.map((_, i) => (
              <label key={i} style={{ display: "grid", gridTemplateColumns: "28px minmax(0,1fr)", alignItems: "center", gap: 6 }}>
                <kbd style={{ fontSize: 10, color: "var(--text-muted)", border: "1px solid var(--border)", borderRadius: 4, padding: "3px 6px", background: "var(--bg-base)", textAlign: "center" }}>{i === 9 ? "0" : i + 1}</kbd>
                <select
                  value={shortcutTargets[i] || DEFAULT_SHORTCUT_TARGETS[i]}
                  onChange={e => setShortcutTarget(i, e.target.value)}
                  style={{ width: "100%", minWidth: 0, padding: "7px 9px", fontSize: 12 }}
                >
                  {shortcutOptions.map(item => {
                    const value = item.lexi ? `lexi:${item.lexi.id}` : `native:${item.native?.id}`;
                    return <option key={value} value={value}>{item.title}</option>;
                  })}
                </select>
              </label>
            ))}
          </div>
        </details>

        {favoriteCalcs.length > 0 && (
          <div style={{ marginBottom: 16 }}>
            <div style={{ display: "flex", alignItems: "center", gap: 6, marginBottom: 8, color: "var(--text-secondary)", fontSize: 12, fontWeight: 700 }}>
              <Star size={13} fill="currentColor" color="var(--amber)" /> Favorites
            </div>
            <div style={{ display: "flex", flexWrap: "wrap", gap: 8 }}>
              {favoriteCalcs.map(item => (
                <button
                  key={item.key}
                  data-medos-calc={!item.lexi ? item.native?.id : undefined}
                  data-medos-lexi-calc={item.lexi ? item.lexi.id : undefined}
                  data-medos-lexi-title={item.lexi?.title}
                  data-medos-lexi-subtitle={item.lexi?.subtitle}
                  data-medos-lexi-category={item.lexi?.category}
                  data-medos-lexi-description={item.lexi?.description}
                  onClick={() => item.native && openCalc(item.native)}
                  style={{ padding: "7px 10px", border: "1px solid var(--border)", borderRadius: 6, background: "var(--bg-card)", cursor: "pointer", fontSize: 12 }}
                >
                  {item.title}
                </button>
              ))}
            </div>
          </div>
        )}

        {lexiLoading ? (
          <p style={{ fontSize: 14, color: "var(--text-muted)", textAlign: "center", marginTop: 40 }}>Loading calculators from Lexi database...</p>
        ) : filteredCombined.length === 0 ? (
          <p style={{ fontSize: 14, color: "var(--text-muted)", textAlign: "center", marginTop: 40 }}>
            No calculators found for &ldquo;{search}&rdquo;
          </p>
        ) : (
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill,minmax(250px,1fr))", gap: 10 }}>
            {filteredCombined.map(item => {
              const isFavorite = item.lexi ? lexiFavorites.has(item.lexi.id) : !!item.native && nativeFavorites.has(item.native.id);
              return (
                <div
                  key={item.key}
                  data-mcalc-page-card="combined"
                  data-mcalc-page-category-value={item.categories.join("|||")}
                  data-mcalc-page-search-text={`${item.title} ${item.description} ${item.category} ${item.categories.join(" ")}`}
                  data-medos-calc={!item.lexi ? item.native?.id : undefined}
                  data-medos-lexi-calc={item.lexi ? item.lexi.id : undefined}
                  data-medos-lexi-title={item.lexi?.title}
                  data-medos-lexi-subtitle={item.lexi?.subtitle}
                  data-medos-lexi-category={item.lexi?.category}
                  data-medos-lexi-description={item.lexi?.description}
                  role="button"
                  tabIndex={0}
                  onClick={() => item.native && openCalc(item.native)}
                  onKeyDown={e => {
                    if (!item.native) return;
                    if (e.key === "Enter" || e.key === " ") {
                      e.preventDefault();
                      openCalc(item.native);
                    }
                  }}
                  style={{
                    background: "var(--bg-card)",
                    border: "1px solid var(--border)",
                    borderRadius: 8,
                    padding: "14px 16px",
                    cursor: "pointer",
                  }}
                >
                  <div style={{ display: "flex", gap: 8, alignItems: "flex-start", marginBottom: 6 }}>
                    {item.native ? <Calculator size={15} color="var(--accent)" style={{ marginTop: 1, flexShrink: 0 }} /> : <Database size={15} color="var(--accent)" style={{ marginTop: 1, flexShrink: 0 }} />}
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontSize: 14, fontWeight: 700, color: "var(--text-primary)", lineHeight: 1.25 }}>{item.title}</div>
                      <div style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 3 }}>
                        {item.native ? "Executable calculator" : "Lexi database entry"}
                      </div>
                    </div>
                    <button
                      data-medos-favorite-button="true"
                      title={isFavorite ? "Remove favorite" : "Add favorite"}
                      onClick={e => {
                        e.stopPropagation();
                        toggleCombinedFavorite(item);
                      }}
                      style={{ width: 26, height: 26, display: "grid", placeItems: "center", background: "transparent", border: "none", cursor: "pointer", color: isFavorite ? "var(--amber)" : "var(--text-muted)" }}
                    >
                      <Star size={14} fill={isFavorite ? "currentColor" : "none"} />
                    </button>
                  </div>
                  <span className="tag tag-gray" style={{ fontSize: 10, marginBottom: 6 }}>{item.category}</span>
                  <p style={{ fontSize: 12, color: "var(--text-muted)", lineHeight: 1.45, marginTop: 6 }}>{item.description}</p>
                </div>
              );
            })}
          </div>
        )}
      </div>
      {activeCalc && (
        <CalcComposeWindow
          calc={activeCalc}
          mode={calcWindowMode}
          onMode={setCalcWindowMode}
          onClose={() => setActiveCalc(null)}
        />
      )}
    </div>
  );
}
