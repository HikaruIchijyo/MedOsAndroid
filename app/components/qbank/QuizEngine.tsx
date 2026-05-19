"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertTriangle, BarChart3, BookOpen, Check, ChevronLeft, ChevronRight,
  Calculator, Clock3, ExternalLink, Flag, FlaskConical, Highlighter, History,
  Database, GripVertical, Image as ImageIcon, Images, ListFilter, Lock, PanelRightOpen, Pause, Play,
  RotateCcw, Search, Shuffle, Sparkles, Trash2, X, ZoomIn, ZoomOut,
} from "lucide-react";
import { ReferenceLayer } from "@/components/common/ReferenceLayer";
import { getBackendUrl } from "@/lib/api";
import { useSearchParams } from "next/navigation";
import { recordRecent } from "@/lib/useRecent";
import { usePinchZoom, useSwipeGesture } from "@/lib/useTouchGestures";

type DB = "step1" | "step2" | "step3";
type Mode = "home" | "browse" | "quiz" | "results";
type TestMode = "tutor" | "exam";
type SortMode = "random" | "id" | "difficulty" | "newest";
const QBANK_STATE_API = "/api/qbank";

interface Subject { id: number; name: string; count: number }
interface System { id: number; name: string; count: number }
interface SystemGroup { name: string; count: number }
interface MediaItem { name: string; url: string }
interface QBankStats { available: boolean; count: number; valid_count: number }
interface Question {
  id: number;
  title: string;
  stem: string;
  stem_html?: string;
  choices: string[];
  choices_html?: string[];
  correct: number;
  explanation: string;
  explanation_html?: string;
  subject_id: number;
  system_id: number;
  subject: string;
  system: string;
  system_group: string;
  system_detail: string;
  tags: string[];
  media: MediaItem[];
  answer_stats?: { taken?: number; correct?: number; percent_correct?: number | null };
  quality?: { valid: boolean; answer_count: number; issues: string[] };
  parentQId?: number | null;
  questionType?: number | null;
  explanation_media?: MediaItem[];
}
interface TagHit { tag: string; count: number }
interface ToolSearchHit { id: string | number; title: string; subtitle: string; href: string; scope: string; kind: string; score: number }
type ToolTab = "search" | "labs" | "images" | "article";
interface LabValue { name: string; conventional: string; si: string }
interface LabGroup { title: string; subtitle: string; values: LabValue[] }
type ExamLabTabId = "serum" | "csf" | "blood" | "urine";
interface ExamLabRow { kind?: "section"; name: string; conventional?: string; si?: string; indent?: boolean }
interface ExamLabTab { id: ExamLabTabId; label: string; heading: string; rows: ExamLabRow[] }
interface ArticleFrame {
  title: string;
  url: string;
  nativeUrl: string;
  source: "amboss" | "utd" | "article";
}
interface Session {
  id: string;
  db: DB;
  createdAt: string;
  updatedAt: string;
  completedAt?: string;
  transient?: boolean;
  mode: TestMode;
  trackedPrep?: boolean;
  filters: { subject: string; systemGroup: string; system: string; query: string; tag: string; sort: SortMode };
  questions: Question[];
  current: number;
  answers: Record<number, number>;
  revealed: Record<number, boolean>;
  marked?: Record<number, boolean>;
  eliminated?: Record<number, Record<number, boolean>>;
  notes?: Record<number, string>;
  answerMeta?: Record<number, AnswerMeta>;
  activity?: SessionActivity[];
  parentSessionId?: string;
  blockLabel?: string;
  timeRemainingSec?: number;
  examTimeRemainingSec?: number;
  timerSavedAt?: string;
  examPaused?: boolean;
  examLocked?: boolean;
}
type UsedQbankProgress = Record<DB, number[]>;

interface AnswerMeta {
  qid: number;
  questionIndex: number;
  choiceIndex: number;
  correctIndex: number;
  answeredAt: string;
  elapsedSec: number;
  remainingSec?: number;
  mode: TestMode;
}

interface SessionActivity {
  event: "start" | "answer" | "reveal" | "mark" | "unmark" | "finish" | "regenerate" | "resume";
  qid?: number;
  questionIndex?: number;
  answeredChoice?: number;
  correctChoice?: number;
  elapsedSec?: number;
  remainingSec?: number;
  createdAt: string;
  detail?: string;
}

interface QBankBackendState {
  sessions?: Session[];
  usedIdsByDb?: UsedQbankProgress;
  markedIdsByDb?: UsedQbankProgress;
  trackingPref?: boolean;
  trackingPrefStored?: boolean;
  storage?: string;
}

const DB_LABELS: Record<DB, string> = { step1: "UWorld STEP 1", step2: "UWorld STEP 2", step3: "UWorld STEP 3" };
const DB_OPTIONS: DB[] = ["step1", "step2", "step3"];
const STORAGE_KEY = "medos.qbank.sessions.v2";
const USED_QIDS_KEY = "medos.qbank.usedQuestionIds.v1";
const TRACKING_PREF_KEY = "medos.qbank.prepTracking.v1";
const MARKED_QIDS_KEY = "medos.qbank.markedQuestionIds.v1";
const EXAM_TIMERS_KEY = "medos.qbank.examTimers.v1";
const letters = ["A", "B", "C", "D", "E", "F", "G", "H"];
const EXAM_BLOCK_SECONDS = 60 * 60;

const TOPIC_QUERY: Record<string, string> = {
  cardiology: "Cardiovascular",
  cardio: "Cardiovascular",
  pulmonology: "Pulmonary",
  pulmonary: "Pulmonary",
  nephrology: "Renal",
  renal: "Renal",
  gi: "Gastrointestinal",
  gastroenterology: "Gastrointestinal",
  hepatology: "Hepatology",
  neurology: "Neurology",
  neuro: "Neurology",
  endocrine: "Endocrine",
  endocrinology: "Endocrine",
  hematology: "Hematology",
  heme: "Hematology",
  id: "Infectious",
  infectious: "Infectious",
  obgyn: "Obstetrics",
  obstetrics: "Obstetrics",
  gynecology: "Gynecology",
  psych: "Psychiatry",
  psychiatry: "Psychiatry",
  biostats: "Biostatistics",
  biostatistics: "Biostatistics",
  derm: "Dermatology",
  dermatology: "Dermatology",
};

const shell: React.CSSProperties = { flex: 1, overflow: "hidden", display: "flex", flexDirection: "column", background: "var(--bg-base)" };
const page: React.CSSProperties = { flex: 1, overflow: "auto", padding: "24px 28px" };
const row: React.CSSProperties = { display: "flex", alignItems: "center", gap: 10 };
const LAB_GROUPS: LabGroup[] = [
  {
    title: "Serum",
    subtitle: "Chemistry, liver, lipids, iron, endocrine, immunoglobulins",
    values: [
      { name: "Sodium (Na+)", conventional: "136-146 mEq/L", si: "136-146 mmol/L" },
      { name: "Potassium (K+)", conventional: "3.5-5.0 mEq/L", si: "3.5-5.0 mmol/L" },
      { name: "Chloride (Cl-)", conventional: "95-105 mEq/L", si: "95-105 mmol/L" },
      { name: "Bicarbonate (HCO3-)", conventional: "22-28 mEq/L", si: "22-28 mmol/L" },
      { name: "Urea nitrogen", conventional: "7-18 mg/dL", si: "2.5-6.4 mmol/L" },
      { name: "Creatinine", conventional: "0.6-1.2 mg/dL", si: "53-106 umol/L" },
      { name: "Glucose, fasting", conventional: "70-100 mg/dL", si: "3.8-5.6 mmol/L" },
      { name: "Glucose, random", conventional: "<140 mg/dL", si: "<7.77 mmol/L" },
      { name: "Calcium", conventional: "8.4-10.2 mg/dL", si: "2.1-2.6 mmol/L" },
      { name: "Magnesium", conventional: "1.5-2.0 mg/dL", si: "0.75-1.0 mmol/L" },
      { name: "Phosphorus", conventional: "3.0-4.5 mg/dL", si: "1.0-1.5 mmol/L" },
      { name: "ALT", conventional: "10-40 U/L", si: "10-40 U/L" },
      { name: "AST", conventional: "12-38 U/L", si: "12-38 U/L" },
      { name: "Alkaline phosphatase", conventional: "25-100 U/L", si: "25-100 U/L" },
      { name: "Bilirubin, total / direct", conventional: "0.1-1.0 / 0.0-0.3 mg/dL", si: "2-17 / 0-5 umol/L" },
      { name: "Albumin", conventional: "3.5-5.5 g/dL", si: "35-55 g/L" },
      { name: "Total cholesterol", conventional: "Normal <200 mg/dL; high >240 mg/dL", si: "<5.2; >6.2 mmol/L" },
      { name: "HDL / LDL", conventional: "40-60 / <160 mg/dL", si: "1.0-1.6 / <4.2 mmol/L" },
      { name: "Triglycerides", conventional: "Normal <150; borderline 151-199 mg/dL", si: "<1.70; 1.71-2.25 mmol/L" },
      { name: "Ferritin, male / female", conventional: "20-250 / 10-120 ng/mL", si: "20-250 / 10-120 ug/L" },
      { name: "Iron, male / female", conventional: "65-175 / 50-170 ug/dL", si: "11.6-31.3 / 9.0-30.4 umol/L" },
      { name: "TSH", conventional: "0.4-4.0 uU/mL", si: "0.4-4.0 mIU/L" },
      { name: "Free T4", conventional: "0.9-1.7 ng/dL", si: "12.0-21.9 pmol/L" },
      { name: "Intact PTH", conventional: "10-60 pg/mL", si: "10-60 ng/L" },
      { name: "IgA / IgG / IgM", conventional: "76-390 / 650-1500 / 50-300 mg/dL", si: "0.76-3.90 / 6.5-15.0 / 0.5-3.0 g/L" },
    ],
  },
  {
    title: "Blood Gases & CSF",
    subtitle: "Arterial blood on room air plus cerebrospinal fluid",
    values: [
      { name: "Po2", conventional: "75-105 mm Hg", si: "10.0-14.0 kPa" },
      { name: "Pco2", conventional: "33-45 mm Hg", si: "4.4-5.9 kPa" },
      { name: "pH", conventional: "7.35-7.45", si: "[H+] 36-44 nmol/L" },
      { name: "CSF cell count", conventional: "0-5/mm3", si: "0-5 x 10^6/L" },
      { name: "CSF chloride", conventional: "118-132 mEq/L", si: "118-132 mmol/L" },
      { name: "CSF glucose", conventional: "40-70 mg/dL", si: "2.2-3.9 mmol/L" },
      { name: "CSF pressure", conventional: "70-180 mm H2O", si: "70-180 mm H2O" },
      { name: "CSF protein, total", conventional: "<40 mg/dL", si: "<0.40 g/L" },
    ],
  },
  {
    title: "Hematologic & Coagulation",
    subtitle: "CBC, differential, red cell indices, coagulation",
    values: [
      { name: "Hematocrit, male / female", conventional: "41%-53% / 36%-46%", si: "0.41-0.53 / 0.36-0.46" },
      { name: "Hemoglobin, male / female", conventional: "13.5-17.5 / 12.0-16.0 g/dL", si: "135-175 / 120-160 g/L" },
      { name: "MCV", conventional: "80-100 um3", si: "80-100 fL" },
      { name: "MCH", conventional: "25-35 pg/cell", si: "0.39-0.54 fmol/cell" },
      { name: "MCHC", conventional: "31%-36% Hb/cell", si: "4.8-5.6 mmol Hb/L" },
      { name: "Leukocyte count (WBC)", conventional: "4500-11,000/mm3", si: "4.5-11.0 x 10^9/L" },
      { name: "Neutrophils, segmented / bands", conventional: "54%-62% / 3%-5%", si: "0.54-0.62 / 0.03-0.05" },
      { name: "Lymphocytes / monocytes", conventional: "25%-33% / 3%-7%", si: "0.25-0.33 / 0.03-0.07" },
      { name: "Eosinophils / basophils", conventional: "1%-3% / 0%-0.75%", si: "0.01-0.03 / 0.00-0.0075" },
      { name: "Platelet count", conventional: "150,000-400,000/mm3", si: "150-400 x 10^9/L" },
      { name: "PTT/aPTT", conventional: "25-40 seconds", si: "25-40 seconds" },
      { name: "PT", conventional: "11-15 seconds", si: "11-15 seconds" },
      { name: "D-dimer", conventional: "<=250 ng/mL", si: "<=1.4 nmol/L" },
      { name: "Reticulocyte count", conventional: "0.5%-1.5%", si: "0.005-0.015" },
      { name: "RBC, male / female", conventional: "4.3-5.9 / 3.5-5.5 million/mm3", si: "4.3-5.9 / 3.5-5.5 x 10^12/L" },
      { name: "ESR, male / female", conventional: "0-15 / 0-20 mm/h", si: "0-15 / 0-20 mm/h" },
      { name: "CD4+ T-lymphocyte count", conventional: ">=500/mm3", si: ">=0.5 x 10^9/L" },
      { name: "Hemoglobin A1c", conventional: "<=6%", si: "<=42 mmol/mol" },
    ],
  },
  {
    title: "Urine & Body Measures",
    subtitle: "Urine studies and BMI",
    values: [
      { name: "Urine calcium", conventional: "100-300 mg/24 h", si: "2.5-7.5 mmol/24 h" },
      { name: "Urine osmolality", conventional: "50-1200 mOsmol/kg H2O", si: "50-1200 mOsmol/kg H2O" },
      { name: "Urine oxalate", conventional: "8-40 ug/mL", si: "90-445 umol/L" },
      { name: "Urine proteins, total", conventional: "<150 mg/24 h", si: "<0.15 g/24 h" },
      { name: "BMI, adult", conventional: "19-25 kg/m2", si: "19-25 kg/m2" },
    ],
  },
];

const EXAM_LAB_TABS: ExamLabTab[] = [
  {
    id: "serum",
    label: "Serum",
    heading: "Serum",
    rows: [
      { name: "Alanine aminotransferase (ALT)", conventional: "10–40 U/L", si: "10–40 U/L" },
      { name: "Aspartate aminotransferase (AST)", conventional: "12–38 U/L", si: "12–38 U/L" },
      { name: "Alkaline phosphatase", conventional: "25–100 U/L", si: "25–100 U/L" },
      { name: "Amylase", conventional: "25–125 U/L", si: "25–125 U/L" },
      { name: "Bilirubin, total // direct", conventional: "0.1–1.0 mg/dL // 0.0–0.3 mg/dL", si: "2–17 µmol/L // 0–5 µmol/L" },
      { name: "Calcium", conventional: "8.4–10.2 mg/dL", si: "2.1–2.6 mmol/L" },
      { kind: "section", name: "Cholesterol" },
      { name: "Total", conventional: "Normal: <200 mg/dL // High: >240 mg/dL", si: "<5.2 mmol/L // >6.2 mmol/L", indent: true },
      { name: "HDL", conventional: "40–60 mg/dL", si: "1.0–1.6 mmol/L", indent: true },
      { name: "LDL", conventional: "<160 mg/dL", si: "<4.2 mmol/L", indent: true },
      { name: "Triglycerides", conventional: "Normal: <150 mg/dL // Borderline: 151–199 mg/dL", si: "<1.70 mmol/L // 1.71–2.25 mmol/L" },
      { name: "Cortisol", conventional: "0800 h: 5–23 µg/dL // 1600 h: 3–15 µg/dL\n2000 h: <50% of 0800 h", si: "138–635 nmol/L // 82–413 nmol/L\nFraction of 0800 h: <0.50" },
      { name: "Creatine kinase", conventional: "Male: 25–90 U/L\nFemale: 10–70 U/L", si: "25–90 U/L\n10–70 U/L" },
      { name: "Creatinine", conventional: "0.6–1.2 mg/dL", si: "53–106 µmol/L" },
      { name: "Urea nitrogen", conventional: "7–18 mg/dL", si: "2.5–6.4 mmol/L" },
      { name: "Creatinine clearance", conventional: "Male: 97–137 mL/min\nFemale: 88–128 mL/min", si: "97–137 mL/min\n88–128 mL/min" },
      { kind: "section", name: "Electrolytes, serum" },
      { name: "Sodium (Na+)", conventional: "136–146 mEq/L", si: "136–146 mmol/L", indent: true },
      { name: "Potassium (K+)", conventional: "3.5–5.0 mEq/L", si: "3.5–5.0 mmol/L", indent: true },
      { name: "Chloride (Cl−)", conventional: "95–105 mEq/L", si: "95–105 mmol/L", indent: true },
      { name: "Bicarbonate (HCO3−)", conventional: "22–28 mEq/L", si: "22–28 mmol/L", indent: true },
      { name: "Magnesium (Mg2+)", conventional: "1.5–2.0 mg/dL", si: "0.75–1.0 mmol/L", indent: true },
      { name: "Ferritin", conventional: "Male: 20–250 ng/mL\nFemale: 10–120 ng/mL", si: "20–250 µg/L\n10–120 µg/L" },
      { name: "Follicle-stimulating hormone", conventional: "Male: 4–25 mIU/mL\nFemale: premenopause 4–30 mIU/mL\nmidcycle peak 10–90 mIU/mL\npostmenopause 40–250 mIU/mL", si: "4–25 U/L\n4–30 U/L\n10–90 U/L\n40–250 U/L" },
      { name: "Glucose", conventional: "Fasting: 70–100 mg/dL\nRandom, non-fasting: <140 mg/dL", si: "3.8–5.6 mmol/L\n<7.77 mmol/L" },
      { name: "Growth hormone - arginine stimulation", conventional: "Fasting: <5 ng/mL\nProvocative stimuli: >7 ng/mL", si: "<5 µg/L\n>7 µg/L" },
      { name: "Iron", conventional: "Male: 65–175 µg/dL\nFemale: 50–170 µg/dL", si: "11.6–31.3 µmol/L\n9.0–30.4 µmol/L" },
      { name: "Total iron-binding capacity", conventional: "250–400 µg/dL", si: "44.8–71.6 µmol/L" },
      { name: "Transferrin", conventional: "200–360 mg/dL", si: "2.0–3.6 g/L" },
      { name: "Lactate dehydrogenase", conventional: "45–200 U/L", si: "45–200 U/L" },
      { name: "Lipase", conventional: "13–60 U/L", si: "13–60 U/L" },
      { name: "Luteinizing hormone", conventional: "Male: 6–23 mIU/mL\nFemale: follicular phase 5–30 mIU/mL\nmidcycle 75–150 mIU/mL\npostmenopause 30–200 mIU/mL", si: "6–23 U/L\n5–30 IU/L\n75–150 IU/L\n30–200 IU/L" },
      { name: "Osmolality", conventional: "275–295 mOsmol/kg H2O", si: "275–295 mOsmol/kg H2O" },
      { name: "Intact parathyroid hormone (PTH)", conventional: "10–60 pg/mL", si: "10–60 ng/L" },
      { name: "Phosphorus (inorganic)", conventional: "3.0–4.5 mg/dL", si: "1.0–1.5 mmol/L" },
      { name: "Prolactin (hPRL)", conventional: "Male: <17 ng/mL\nFemale: <25 ng/mL", si: "<17 µg/L\n<25 µg/L" },
      { kind: "section", name: "Proteins" },
      { name: "Total", conventional: "6.0–7.8 g/dL", si: "60–78 g/L", indent: true },
      { name: "Albumin", conventional: "3.5–5.5 g/dL", si: "35–55 g/L", indent: true },
      { name: "Globulin", conventional: "2.3–3.5 g/dL", si: "23–35 g/L", indent: true },
      { name: "Troponin I", conventional: "≤0.04 ng/mL", si: "≤0.04 µg/L" },
      { name: "TSH", conventional: "0.4–4.0 μU/mL", si: "0.4–4.0 mIU/L" },
      { name: "Thyroidal iodine (123I) uptake", conventional: "8%–30% of administered dose/24 h", si: "0.08–0.30/24 h" },
      { name: "Thyroxine (T4)", conventional: "5–12 µg/dL", si: "64–155 nmol/L" },
      { name: "Free T4", conventional: "0.9–1.7 ng/dL", si: "12.0–21.9 pmol/L" },
      { name: "Triiodothyronine (T3) (RIA)", conventional: "100–200 ng/dL", si: "1.5–3.1 nmol/L" },
      { name: "Triiodothyronine (T3) resin uptake", conventional: "25%–35%", si: "0.25–0.35" },
      { name: "Uric acid", conventional: "3.0–8.2 mg/dL", si: "0.18–0.48 mmol/L" },
      { kind: "section", name: "Immunoglobulins" },
      { name: "IgA", conventional: "76–390 mg/dL", si: "0.76–3.90 g/L", indent: true },
      { name: "IgE", conventional: "0–380 IU/mL", si: "0–380 kIU/L", indent: true },
      { name: "IgG", conventional: "650–1500 mg/dL", si: "6.5–15.0 g/L", indent: true },
      { name: "IgM", conventional: "50–300 mg/dL", si: "0.5–3.0 g/L", indent: true },
      { kind: "section", name: "Gases, arterial blood (room air)" },
      { name: "pH", conventional: "7.35–7.45", si: "[H+] 36–44 nmol/L", indent: true },
      { name: "Pco2", conventional: "33–45 mm Hg", si: "4.4–5.9 kPa", indent: true },
      { name: "Po2", conventional: "75–105 mm Hg", si: "10.0–14.0 kPa", indent: true },
    ],
  },
  {
    id: "csf",
    label: "Cerebrospinal",
    heading: "Cerebrospinal Fluid",
    rows: [
      { name: "Cell count", conventional: "0–5/mm3", si: "0–5 x 106/L" },
      { name: "Chloride", conventional: "118–132 mEq/L", si: "118–132 mmol/L" },
      { name: "Gamma globulin", conventional: "3%–12% total proteins", si: "0.03–0.12" },
      { name: "Glucose", conventional: "40–70 mg/dL", si: "2.2–3.9 mmol/L" },
      { name: "Pressure", conventional: "70–180 mm H2O", si: "70–180 mm H2O" },
      { name: "Proteins, total", conventional: "<40 mg/dL", si: "<0.40 g/L" },
    ],
  },
  {
    id: "blood",
    label: "Blood",
    heading: "Hematologic",
    rows: [
      { name: "Erythrocyte count (RBC)", conventional: "Male: 4.3–5.9 million/mm3\nFemale: 3.5–5.5 million/mm3", si: "4.3–5.9 x 1012/L\n3.5–5.5 x 1012/L" },
      { name: "Erythrocyte sedimentation rate (Westergren)", conventional: "Male: 0–15 mm/h\nFemale: 0–20 mm/h", si: "0–15 mm/h\n0–20 mm/h" },
      { name: "Hematocrit", conventional: "Male: 41%–53%\nFemale: 36%–46%", si: "0.41–0.53\n0.36–0.46" },
      { name: "Hemoglobin, blood", conventional: "Male: 13.5–17.5 g/dL\nFemale: 12.0–16.0 g/dL", si: "135–175 g/L\n120–160 g/L" },
      { name: "Hemoglobin A1c", conventional: "≤6%", si: "≤42 mmol/mol" },
      { name: "Leukocyte count (WBC)", conventional: "4500–11,000/mm3", si: "4.5–11.0 x 109/L" },
      { name: "Neutrophils, segmented", conventional: "54%–62%", si: "0.54–0.62" },
      { name: "Neutrophils, bands", conventional: "3%–5%", si: "0.03–0.05" },
      { name: "Eosinophils", conventional: "1%–3%", si: "0.01–0.03" },
      { name: "Basophils", conventional: "0%–0.75%", si: "0.00–0.0075" },
      { name: "Lymphocytes", conventional: "25%–33%", si: "0.25–0.33" },
      { name: "Monocytes", conventional: "3%–7%", si: "0.03–0.07" },
      { name: "CD4+ T-lymphocyte count", conventional: "≥500/mm3", si: "≥0.5 x 109/L" },
      { name: "Platelet count", conventional: "150,000–400,000/mm3", si: "150–400 x 109/L" },
      { name: "Reticulocyte count", conventional: "0.5%–1.5%", si: "0.005–0.015" },
      { name: "D-Dimer", conventional: "≤250 ng/mL", si: "≤1.4 nmol/L" },
      { name: "Partial thromboplastin time (aPTT) (activated)", conventional: "25–40 seconds", si: "25–40 seconds" },
      { name: "Prothrombin time (PT)", conventional: "11–15 seconds", si: "11–15 seconds" },
      { name: "Mean corpuscular hemoglobin (MCH)", conventional: "25–35 pg/cell", si: "0.39–0.54 fmol/cell" },
      { name: "Mean corpuscular hemoglobin concentration (MCHC)", conventional: "31%–36% Hb/cell", si: "4.8–5.6 mmol Hb/L" },
      { name: "Mean corpuscular volume (MCV)", conventional: "80–100 µm3", si: "80–100 fL" },
      { kind: "section", name: "Volume" },
      { name: "Plasma", conventional: "Male: 25–43 mL/kg\nFemale: 28–45 mL/kg", si: "0.025–0.043 L/kg\n0.028–0.045 L/kg", indent: true },
      { name: "Red cell", conventional: "Male: 20–36 mL/kg\nFemale: 19–31 mL/kg", si: "0.020–0.036 L/kg\n0.019–0.031 L/kg", indent: true },
    ],
  },
  {
    id: "urine",
    label: "Urine/BMI",
    heading: "Urine",
    rows: [
      { name: "Calcium", conventional: "100–300 mg/24 h", si: "2.5–7.5 mmol/24 h" },
      { name: "Osmolality", conventional: "50–1200 mOsmol/kg H2O", si: "50–1200 mOsmol/kg H2O" },
      { name: "Oxalate", conventional: "8–40 µg/mL", si: "90–445 µmol/L" },
      { name: "Proteins, total", conventional: "<150 mg/24 h", si: "<0.15 g/24 h" },
      { name: "17-Hydroxycorticosteroids", conventional: "Male: 3.0–10.0 mg/24 h\nFemale: 2.0–8.0 mg/24 h", si: "8.2–27.6 µmol/24 h\n5.5–22.0 µmol/24 h" },
      { name: "17-Ketosteroids, total", conventional: "Male: 8–20 mg/24 h\nFemale: 6–15 mg/24 h", si: "28–70 µmol/24 h\n21–52 µmol/24 h" },
      { kind: "section", name: "Body Mass Index (BMI)" },
      { name: "Adult", conventional: "19–25 kg/m2", si: "", indent: true },
    ],
  },
];

function isReferenceSession(session: Session) {
  return session.questions.length === 1 && /^QID \d+$/i.test(session.filters.query || "");
}

function hasChoicesHtml(question: Question) {
  return Array.isArray(question.choices_html) && question.choices_html.length === question.choices.length;
}

function shouldPersistExplanationHtml(session: Session, index: number) {
  return Boolean(session.mode === "tutor" && (session.completedAt || session.revealed[index] || session.answers[index] !== undefined));
}

function normalizeExamRemaining(seconds: number | undefined) {
  return clampNumber(Math.floor(seconds ?? EXAM_BLOCK_SECONDS), 0, EXAM_BLOCK_SECONDS);
}

function loadExamTimerSnapshot(sessionId: string | undefined) {
  if (typeof window === "undefined" || !sessionId) return undefined;
  try {
    const timers = JSON.parse(window.localStorage.getItem(EXAM_TIMERS_KEY) || "{}") as Record<string, unknown>;
    const value = Number(timers[sessionId]);
    return Number.isFinite(value) ? normalizeExamRemaining(value) : undefined;
  } catch {
    return undefined;
  }
}

function saveExamTimerSnapshot(session: Session) {
  if (typeof window === "undefined" || !session.id || session.completedAt) return;
  const value = session.timeRemainingSec ?? session.examTimeRemainingSec;
  if (typeof value !== "number" || !Number.isFinite(value)) return;
  try {
    const timers = JSON.parse(window.localStorage.getItem(EXAM_TIMERS_KEY) || "{}") as Record<string, number>;
    timers[session.id] = normalizeExamRemaining(value);
    window.localStorage.setItem(EXAM_TIMERS_KEY, JSON.stringify(timers));
  } catch {
    // Session storage remains the primary persistence path.
  }
}

function stripQuestionExplanation(question: Question): Question {
  return { ...question, explanation: "", explanation_html: undefined, explanation_media: undefined };
}

function questionsForMode(questions: Question[], mode: TestMode): Question[] {
  return mode === "exam" ? questions.map(stripQuestionExplanation) : questions;
}

function normalizeSession(session: Session): Session {
  const rawMode = typeof session.mode === "string" ? session.mode.toLowerCase() : "";
  const normalizedMode: TestMode = rawMode === "exam" || rawMode === "timed" ? "exam" : "tutor";
  const rawExamRemaining = session.timeRemainingSec ?? session.examTimeRemainingSec ?? loadExamTimerSnapshot(session.id);
  const hasExamTimer = !session.completedAt && (normalizedMode === "exam" || typeof rawExamRemaining === "number");
  const examPaused = normalizedMode === "exam" && !session.completedAt && Boolean(session.examPaused);
  const normalizedRemaining = hasExamTimer ? normalizeExamRemaining(rawExamRemaining) : undefined;
  const normalizedQuestions = questionsForMode(session.questions || [], normalizedMode);
  return {
    ...session,
    mode: normalizedMode,
    questions: normalizedQuestions,
    trackedPrep: session.trackedPrep ?? true,
    marked: session.marked || {},
    eliminated: session.eliminated || {},
    notes: session.notes || {},
    answerMeta: session.answerMeta || {},
    activity: Array.isArray(session.activity) ? session.activity.slice(-1000) : [],
    timeRemainingSec: normalizedRemaining ?? session.timeRemainingSec,
    examTimeRemainingSec: normalizedRemaining ?? session.examTimeRemainingSec,
    timerSavedAt: hasExamTimer ? (session.timerSavedAt || session.updatedAt || session.createdAt) : session.timerSavedAt,
    examPaused,
    examLocked: normalizedMode === "exam" && !session.completedAt && !examPaused && Boolean(session.examLocked),
  };
}

function sessionElapsedSec(session: Session, at = new Date().toISOString()) {
  const started = Date.parse(session.createdAt || at);
  const now = Date.parse(at);
  if (!Number.isFinite(started) || !Number.isFinite(now) || now < started) return 0;
  return Math.round((now - started) / 1000);
}

function appendSessionActivity(session: Session, event: SessionActivity): Session {
  return {
    ...session,
    activity: [...(session.activity || []), event].slice(-1000),
  };
}

function withExamTimerState(session: Session, state: Partial<Pick<Session, "mode" | "examPaused" | "examLocked" | "timeRemainingSec">> = {}) {
  const now = new Date().toISOString();
  const remaining = state.timeRemainingSec ?? session.timeRemainingSec ?? session.examTimeRemainingSec ?? loadExamTimerSnapshot(session.id);
  const nextPaused = Boolean(state.examPaused);
  const normalizedRemaining = normalizeExamRemaining(remaining);
  return normalizeSession({
    ...session,
    ...state,
    mode: state.mode ?? session.mode,
    updatedAt: now,
    timeRemainingSec: normalizedRemaining,
    examTimeRemainingSec: normalizedRemaining,
    timerSavedAt: now,
    examPaused: nextPaused,
    examLocked: nextPaused ? false : Boolean(state.examLocked),
  });
}

function initialExamFields(mode: TestMode, now: string): Pick<Session, "timeRemainingSec" | "examTimeRemainingSec" | "timerSavedAt" | "examPaused" | "examLocked"> {
  return mode === "exam"
    ? { timeRemainingSec: EXAM_BLOCK_SECONDS, examTimeRemainingSec: EXAM_BLOCK_SECONDS, timerSavedAt: now, examPaused: false, examLocked: false }
    : { timeRemainingSec: undefined, examTimeRemainingSec: undefined, timerSavedAt: undefined, examPaused: false, examLocked: false };
}

function formatExamTime(seconds: number | undefined) {
  const safe = normalizeExamRemaining(seconds);
  const minutes = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(minutes).padStart(2, "0")}:${String(secs).padStart(2, "0")}`;
}

function formatShortDate(value: string | undefined) {
  if (!value) return "Never";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "Unknown";
  return date.toLocaleString(undefined, { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });
}

function summarizeFilters(session: Session) {
  const bits = [DB_LABELS[session.db], session.mode === "exam" ? "Exam" : "Tutor"];
  const remaining = session.timeRemainingSec ?? session.examTimeRemainingSec;
  if (session.mode === "tutor" && typeof remaining === "number") bits.push(`Exam timer ${formatExamTime(remaining)}`);
  if (session.trackedPrep === false) bits.push("Practice only");
  if (session.filters.query) bits.push(`"${session.filters.query}"`);
  if (session.filters.tag) bits.push(session.filters.tag);
  if (session.filters.systemGroup) bits.push(session.filters.systemGroup);
  return bits.join(" / ");
}

function dbFromStepParam(step: string | null, fallback: DB = "step2"): DB {
  const value = (step || "").toLowerCase();
  if (value === "1" || value === "step1" || value === "s1") return "step1";
  if (value === "2" || value === "step2" || value === "ck" || value === "s2") return "step2";
  if (value === "3" || value === "step3" || value === "s3") return "step3";
  return fallback;
}

function emptyUsedQbankProgress(): UsedQbankProgress {
  return { step1: [], step2: [], step3: [] };
}

function normalizeUsedQbankProgress(value: unknown): UsedQbankProgress {
  const input = value && typeof value === "object" ? value as Partial<Record<DB, unknown>> : {};
  const next = emptyUsedQbankProgress();
  DB_OPTIONS.forEach(item => {
    const raw = input[item];
    if (!Array.isArray(raw)) return;
    next[item] = Array.from(new Set(raw.map(Number).filter(qid => Number.isInteger(qid) && qid > 0))).sort((a, b) => a - b);
  });
  return next;
}

function loadUsedQuestionIds(): UsedQbankProgress {
  if (typeof window === "undefined") return emptyUsedQbankProgress();
  try {
    return normalizeUsedQbankProgress(JSON.parse(window.localStorage.getItem(USED_QIDS_KEY) || "null"));
  } catch {
    return emptyUsedQbankProgress();
  }
}

function setLocalStorageSafely(key: string, value: string) {
  if (typeof window === "undefined") return false;
  try {
    window.localStorage.setItem(key, value);
    return true;
  } catch {
    try {
      window.localStorage.removeItem(key);
      window.localStorage.setItem(key, value);
      return true;
    } catch {
      return false;
    }
  }
}

function saveUsedQuestionIds(progress: UsedQbankProgress) {
  setLocalStorageSafely(USED_QIDS_KEY, JSON.stringify(normalizeUsedQbankProgress(progress)));
}

function loadMarkedQuestionIds(): UsedQbankProgress {
  if (typeof window === "undefined") return emptyUsedQbankProgress();
  try {
    return normalizeUsedQbankProgress(JSON.parse(window.localStorage.getItem(MARKED_QIDS_KEY) || "null"));
  } catch {
    return emptyUsedQbankProgress();
  }
}

function saveMarkedQuestionIds(progress: UsedQbankProgress) {
  setLocalStorageSafely(MARKED_QIDS_KEY, JSON.stringify(normalizeUsedQbankProgress(progress)));
}

function loadTrackingPreference() {
  if (typeof window === "undefined") return true;
  return window.localStorage.getItem(TRACKING_PREF_KEY) !== "practice";
}

function saveTrackingPreference(track: boolean) {
  setLocalStorageSafely(TRACKING_PREF_KEY, track ? "prep" : "practice");
}

function loadSessions(): Session[] {
  if (typeof window === "undefined") return [];
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    const sessions = (raw ? JSON.parse(raw) as Session[] : []).map(normalizeSession);
    const kept = sessions.filter(session => !session.transient && !isReferenceSession(session));
    if (kept.length !== sessions.length || JSON.stringify(kept) !== raw) saveSessions(kept);
    return kept;
  } catch {
    return [];
  }
}

function compactQuestionForStorage(question: Question, keepExplanationHtml = false): Question {
  return {
    ...question,
    stem_html: question.stem_html ? question.stem_html.slice(0, 6000) : undefined,
    choices_html: question.choices_html?.map(h => (h || "").slice(0, 800)),
    explanation_html: keepExplanationHtml && question.explanation_html ? question.explanation_html.slice(0, 60000) : undefined,
    explanation_media: keepExplanationHtml ? (question.explanation_media || []).slice(0, 20) : undefined,
    stem: (question.stem || "").slice(0, 8000),
    explanation: (question.explanation || "").slice(0, 14000),
    choices: question.choices.map(choice => (choice || "").slice(0, 2400)),
    media: (question.media || []).slice(0, 10),
    tags: (question.tags || []).slice(0, 16),
  };
}

function compactSessionForStorage(session: Session): Session {
  return {
    ...session,
    questions: session.questions.map((question, index) =>
      compactQuestionForStorage(question, shouldPersistExplanationHtml(session, index))
    ),
  };
}

function markedMapForQuestions(questions: Question[], markedIds: number[]) {
  if (!markedIds.length) return {};
  const markedSet = new Set(markedIds);
  return Object.fromEntries(
    questions
      .map((question, index) => [index, markedSet.has(question.id)] as const)
      .filter(([, isMarked]) => isMarked)
  );
}

function saveSessions(sessions: Session[]) {
  if (typeof window === "undefined") return;
  const normalSessions = sessions.filter(session => !session.transient && !isReferenceSession(session));
  const storageCandidates = [
    normalSessions.slice(0, 12).map(compactSessionForStorage),
    normalSessions.filter(session => !session.completedAt).slice(0, 6).map(compactSessionForStorage),
    normalSessions.slice(0, 3).map(compactSessionForStorage),
    normalSessions.slice(0, 1).map(compactSessionForStorage),
  ];
  for (const candidate of storageCandidates) {
    if (setLocalStorageSafely(STORAGE_KEY, JSON.stringify(candidate))) return;
  }
  window.localStorage.removeItem(STORAGE_KEY);
}

function mergeSessions(primary: Session[], secondary: Session[]) {
  const byId = new Map<string, Session>();
  [...primary, ...secondary]
    .filter(session => session && !session.transient && !isReferenceSession(session))
    .map(normalizeSession)
    .forEach(session => {
      const existing = byId.get(session.id);
      if (!existing || Date.parse(session.updatedAt || session.createdAt) >= Date.parse(existing.updatedAt || existing.createdAt)) {
        byId.set(session.id, session);
      }
    });
  return Array.from(byId.values())
    .sort((a, b) => Date.parse(b.updatedAt || b.createdAt) - Date.parse(a.updatedAt || a.createdAt));
}

function unionProgress(...items: UsedQbankProgress[]) {
  const next = emptyUsedQbankProgress();
  DB_OPTIONS.forEach(db => {
    next[db] = Array.from(new Set(items.flatMap(item => item[db] || []))).sort((a, b) => a - b);
  });
  return next;
}

function qbankStateFetch(path: string, init: RequestInit = {}) {
  return fetch(`${QBANK_STATE_API}${path}`, { ...init, credentials: "include" });
}

function persistSessionToBackend(session: Session) {
  if (typeof window === "undefined" || session.transient || isReferenceSession(session)) return;
  qbankStateFetch(`/sessions/${encodeURIComponent(session.id)}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ session: compactSessionForStorage(normalizeSession(session)) }),
  }).catch(() => {});
}

function persistProgressToBackend(usedIdsByDb: UsedQbankProgress, markedIdsByDb: UsedQbankProgress, trackingPref: boolean) {
  if (typeof window === "undefined") return;
  qbankStateFetch("/state", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ usedIdsByDb, markedIdsByDb, trackingPref }),
  }).catch(() => {});
}

function persistFullStateToBackend(sessions: Session[], usedIdsByDb: UsedQbankProgress, markedIdsByDb: UsedQbankProgress, trackingPref: boolean) {
  if (typeof window === "undefined") return;
  qbankStateFetch("/state", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      sessions: sessions.filter(session => !session.transient && !isReferenceSession(session)).map(compactSessionForStorage),
      usedIdsByDb,
      markedIdsByDb,
      trackingPref,
    }),
  }).catch(() => {});
}

function pct(session: Session) {
  const total = Object.keys(session.answers).length;
  if (!total) return 0;
  const right = Object.entries(session.answers).filter(([i, a]) => session.questions[+i]?.correct - 1 === a).length;
  return Math.round((right / total) * 100);
}

function clampNumber(value: number, min: number, max: number) {
  return Math.max(min, Math.min(max, value));
}

function withoutNumberKey<T>(record: Record<number, T> | undefined, key: number) {
  const next = { ...(record || {}) };
  delete next[key];
  return next;
}

function calculateSimpleExpression(expression: string) {
  const clean = expression.trim();
  if (!clean || !/^[0-9+\-*/().\s]+$/.test(clean)) return "Error";
  try {
    const result = Function(`"use strict"; return (${clean})`)() as unknown;
    if (typeof result !== "number" || !Number.isFinite(result)) return "Error";
    return String(Math.round(result * 1000000) / 1000000);
  } catch {
    return "Error";
  }
}

function percentCorrectFor(question: Question) {
  const value = question.answer_stats?.percent_correct;
  return typeof value === "number" && Number.isFinite(value) ? clampNumber(Math.round(value), 1, 99) : 50;
}

function seriesInfo(questions: Question[], index: number): { part: number; total: number } | null {
  const q = questions[index];
  if (!q?.parentQId) return null;
  const parentId = q.parentQId;
  // A parent question has parentQId === id; a child has a different parentQId.
  // Collect all members of this series from the block, sorted by id.
  const members = questions
    .filter(x => x.parentQId === parentId || x.id === parentId)
    .sort((a, b) => a.id - b.id);
  if (members.length < 2) return null;
  const part = members.findIndex(x => x.id === q.id) + 1;
  return { part, total: members.length };
}

function questionWeightedCredit(question: Question, selected?: number) {
  const peerRate = percentCorrectFor(question) / 100;
  const correct = selected === question.correct - 1;
  if (selected === undefined) return -peerRate;
  return correct ? 1 + (1 - peerRate) : -peerRate;
}

function weightedPerformance(session: Session) {
  let raw = 0;
  let min = 0;
  let max = 0;
  let right = 0;
  let hardCorrect = 0;
  let easyMiss = 0;
  let unanswered = 0;

  session.questions.forEach((question, index) => {
    const peerRate = percentCorrectFor(question) / 100;
    min -= peerRate;
    max += 1 + (1 - peerRate);
    const selected = session.answers[index];
    const correct = selected === question.correct - 1;
    raw += questionWeightedCredit(question, selected);
    if (selected === undefined) unanswered += 1;
    if (correct) {
      right += 1;
      if (peerRate < 0.5) hardCorrect += 1;
    } else if (peerRate >= 0.7) {
      easyMiss += 1;
    }
  });

  const normalized = max === min ? 0 : Math.round(clampNumber(((raw - min) / (max - min)) * 100, 0, 100));
  return {
    normalized,
    raw: Math.round(raw * 10) / 10,
    max: Math.round(max * 10) / 10,
    right,
    hardCorrect,
    easyMiss,
    unanswered,
  };
}

function testModeFromParam(mode: string | null): TestMode {
  const value = (mode || "").toLowerCase();
  return value === "timed" || value === "exam" ? "exam" : "tutor";
}

function queryFromTopicParam(topic: string | null) {
  const value = (topic || "").trim();
  if (!value) return "";
  const key = value.toLowerCase().replace(/[^a-z0-9]+/g, "");
  return TOPIC_QUERY[key] || value.replace(/[-_]+/g, " ");
}

function qbankHtml(value: string | undefined, backend: string, db: DB) {
  if (!value) return "";
  return value.replace(
    /(src|href)=(["'])\/qbank\/media\/([^"']+)\2/g,
    (_match, attr, quote, path) => `${attr}=${quote}${backend}/qbank/media/${path}?db=${db}&_v=3${quote}`
  ).replace(
    /(href)=(["'])\/qbank\/exhibit\/([^"']+)\2/g,
    (_match, attr, quote, path) => `${attr}=${quote}${backend}/qbank/exhibit/${path}?db=${db}${quote}`
  );
}

function stripExamAnnotations(html: string) {
  return html
    .replace(/\sclass=(["'])([^"']*)\1/g, (_match, quote: string, className: string) => {
      const kept = className
        .split(/\s+/)
        .filter(Boolean)
        .filter(name => (
          name !== "medos-hover-link" &&
          name !== "medos-amboss-link" &&
          name !== "qbank-exhibit-cue" &&
          !name.startsWith("medos-hover-") &&
          !name.startsWith("medos-ext-ref")
        ));
      return kept.length ? ` class=${quote}${kept.join(" ")}${quote}` : "";
    })
    .replace(/\sdata-(?:term|source|kind|exhibit-cue|medos-[a-z-]+)=(["'])[^"']*\1/gi, "");
}

function qbankExamHtml(value: string | undefined, backend: string, db: DB) {
  return stripExamAnnotations(qbankHtml(value, backend, db));
}

function addExhibitCuesToHtml(html: string, enabled: boolean) {
  if (!enabled || !html || html.includes("qbank-exhibit-cue")) return html;
  let replaced = false;
  return html.split(/(<[^>]+>)/g).map(part => {
    if (replaced || part.startsWith("<")) return part;
    const cuePattern = /\b(exhibit|figure|image)\b/i.test(part)
      ? /\b(exhibit|figure|image)\b/i
      : /\b(ECG|EKG|radiograph|x-ray)\b/i;
    const next = part.replace(cuePattern, match => {
      replaced = true;
      return `<a href="#qbank-exhibit" class="qbank-exhibit-cue" data-exhibit-cue="1">${match}</a>`;
    });
    return next;
  }).join("");
}

function qbankStemHtml(value: string | undefined, backend: string, db: DB, hasMedia: boolean) {
  return addExhibitCuesToHtml(qbankHtml(value, backend, db), hasMedia);
}

function qbankExamStemHtml(value: string | undefined, backend: string, db: DB) {
  return qbankExamHtml(value, backend, db);
}

function escapeHtml(value: string) {
  return value
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function qbankExamPlainStemHtml(value: string | undefined) {
  return escapeHtml(value || "Question stem unavailable.").replace(/\n/g, "<br />");
}

function mediaLinksFromHtml(value: string | undefined, backend: string, db: DB) {
  if (!value) return [] as { src: string; label: string }[];
  const html = qbankHtml(value, backend, db);
  const out: { src: string; label: string }[] = [];
  for (const match of html.matchAll(/<a\b[^>]*href=["']([^"']*\/qbank\/media\/[^"']+)["'][^>]*>([\s\S]*?)<\/a>|<img\b[^>]*src=["']([^"']*\/qbank\/media\/[^"']+)["'][^>]*(?:alt=["']([^"']*)["'])?[^>]*>/gi)) {
    const src = match[1] || match[3] || "";
    const rawLabel = (match[2] || match[4] || "").replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").trim();
    const fallback = decodeURIComponent(src.split("/").pop()?.split("?")[0] || "media");
    const label = rawLabel || fallback;
    if (src && !out.some(item => item.src === src)) out.push({ src, label });
  }
  for (const match of html.matchAll(/(?:src|href)=["']([^"']*\/qbank\/media\/[^"']+)["']/g)) {
    const src = match[1];
    const label = decodeURIComponent(src.split("/").pop()?.split("?")[0] || "media");
    if (!out.some(item => item.src === src)) out.push({ src, label });
  }
  return out;
}

export default function QuizEngine() {
  const backend = getBackendUrl();
  const searchParams = useSearchParams();
  const initialDeepLinkLoadedRef = useRef(false);
  const activeRef = useRef<Session | null>(null);
  const qbankGestureRef = useRef<HTMLDivElement>(null);
  const [mode, setMode] = useState<Mode>("home");
  const [db, setDb] = useState<DB>("step2");
  const [stats, setStats] = useState<Record<DB, QBankStats> | null>(null);
  const [subjects, setSubjects] = useState<Subject[]>([]);
  const [systems, setSystems] = useState<System[]>([]);
  const [systemGroups, setSystemGroups] = useState<SystemGroup[]>([]);
  const [tags, setTags] = useState<TagHit[]>([]);
  const [subjectFilter, setSubjectFilter] = useState("");
  const [systemGroupFilter, setSystemGroupFilter] = useState("");
  const [systemFilter, setSystemFilter] = useState("");
  const [query, setQuery] = useState("");
  const [tag, setTag] = useState("");
  const [batchSize, setBatchSize] = useState(40);
  const [testMode, setTestMode] = useState<TestMode>("tutor");
  const [sort, setSort] = useState<SortMode>("random");
  const [browse, setBrowse] = useState<Question[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [sessions, setSessions] = useState<Session[]>([]);
  const [usedIdsByDb, setUsedIdsByDb] = useState<UsedQbankProgress>(() => emptyUsedQbankProgress());
  const [markedIdsByDb, setMarkedIdsByDb] = useState<UsedQbankProgress>(() => emptyUsedQbankProgress());
  const [trackPrepProgress, setTrackPrepProgress] = useState(true);
  const [persistentStorage, setPersistentStorage] = useState("");
  const [memoryReady, setMemoryReady] = useState(false);
  const [markedOnly, setMarkedOnly] = useState(false);
  const [active, setActive] = useState<Session | null>(null);
  const [showNavigator, setShowNavigator] = useState(false);
  const [mediaPreview, setMediaPreview] = useState<{ src: string; x: number; y: number } | null>(null);
  const [mediaViewer, setMediaViewer] = useState<string | null>(null);
  const [mediaZoom, setMediaZoom] = useState(1);
  const [toolOpen, setToolOpen] = useState(true);
  const [toolTab, setToolTab] = useState<ToolTab>("search");
  const [toolWidth, setToolWidth] = useState(420);
  const [selectedText, setSelectedText] = useState("");
  const [searchTerm, setSearchTerm] = useState("");
  const [toolResults, setToolResults] = useState<ToolSearchHit[]>([]);
  const [toolLoading, setToolLoading] = useState(false);
  const [articleFrame, setArticleFrame] = useState<ArticleFrame | null>(null);
  const [examLabsOpen, setExamLabsOpen] = useState(false);
  const [examNotesOpen, setExamNotesOpen] = useState(false);
  const [examDrawerContent, setExamDrawerContent] = useState<"labs" | "notes" | null>(null);
  const [examLabTab, setExamLabTab] = useState<ExamLabTabId>("serum");
  const [examLabSearch, setExamLabSearch] = useState("");
  const [examLabShowSi, setExamLabShowSi] = useState(false);
  const [examDark, setExamDark] = useState(false);
  const [examFontScale, setExamFontScale] = useState(1);
  const [examNavigatorOpen, setExamNavigatorOpen] = useState(true);
  const [examCalculatorOpen, setExamCalculatorOpen] = useState(false);
  const [examPaused, setExamPaused] = useState(false);
  const [examLocked, setExamLocked] = useState(false);
  const [examStatusOpen, setExamStatusOpen] = useState(false);
  const [calcExpression, setCalcExpression] = useState("0");
  const [openLabGroups, setOpenLabGroups] = useState<Record<string, boolean>>({
    Serum: true,
    "Blood Gases & CSF": true,
    "Hematologic & Coagulation": true,
    "Urine & Body Measures": false,
  });

  useEffect(() => {
    let cancelled = false;
    const localSessions = loadSessions();
    const localUsed = loadUsedQuestionIds();
    const localMarked = loadMarkedQuestionIds();
    const localTracking = loadTrackingPreference();
    setSessions(localSessions);
    setUsedIdsByDb(localUsed);
    setMarkedIdsByDb(localMarked);
    setTrackPrepProgress(localTracking);

    qbankStateFetch("/state")
      .then(r => r.ok ? r.json() : null)
      .then((state: QBankBackendState | null) => {
        if (cancelled || !state) return;
        const backendSessions = (state.sessions || []).map(normalizeSession);
        const mergedSessions = mergeSessions(backendSessions, localSessions);
        const mergedUsed = unionProgress(normalizeUsedQbankProgress(state.usedIdsByDb), localUsed);
        const mergedMarked = unionProgress(normalizeUsedQbankProgress(state.markedIdsByDb), localMarked);
        const tracking = state.trackingPrefStored ? Boolean(state.trackingPref) : localTracking;
        setSessions(mergedSessions);
        setUsedIdsByDb(mergedUsed);
        setMarkedIdsByDb(mergedMarked);
        setTrackPrepProgress(tracking);
        setPersistentStorage(state.storage || "");
        setMemoryReady(true);
        saveSessions(mergedSessions);
        saveUsedQuestionIds(mergedUsed);
        saveMarkedQuestionIds(mergedMarked);
        saveTrackingPreference(tracking);
        persistFullStateToBackend(mergedSessions, mergedUsed, mergedMarked, tracking);
      })
      .catch(() => {
        if (!cancelled) setMemoryReady(false);
      });
    return () => { cancelled = true; };
  }, []);

  useEffect(() => {
    activeRef.current = active;
  }, [active]);

  useEffect(() => {
    const examActive = mode === "quiz" && active?.mode === "exam";
    document.body.classList.toggle("qbank-exam-active", Boolean(examActive));
    return () => document.body.classList.remove("qbank-exam-active");
  }, [active?.completedAt, active?.mode, mode]);

  useEffect(() => {
    const onSelection = () => {
      const text = window.getSelection()?.toString().replace(/\s+/g, " ").trim() || "";
      if (text && text.length <= 180) {
        setSelectedText(text);
        setSearchTerm(text);
      }
    };
    document.addEventListener("mouseup", onSelection);
    document.addEventListener("keyup", onSelection);
    return () => {
      document.removeEventListener("mouseup", onSelection);
      document.removeEventListener("keyup", onSelection);
    };
  }, []);

  useEffect(() => {
    fetch(`${backend}/qbank/stats`).then(r => r.json()).then(setStats).catch(console.error);
  }, [backend]);

  // Report current question to backend so the extension can auto-load the topic
  useEffect(() => {
    if (!active) return;
    const q = active.questions[active.current];
    if (!q) return;
    const term = q.title || q.subject || "";
    if (!term) return;
    recordRecent({
      tag: "QB",
      label: q.title || `${q.subject || q.system || "UWorld"} question #${q.id}`,
      href: `/qbank?db=${active.db}`,
      source: "qbank",
      kind: "qbank",
      detail: `${active.db.toUpperCase()} · Question ${active.current + 1}/${active.questions.length}`,
    });
    fetch(`${backend}/session/state`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        current_term: term,
        current_source: "qbank",
        current_id: String(q.id),
        current_title: q.title || "",
        qbank_active: true,
        db: active.db,
      }),
    }).catch(() => {});
  }, [backend, active?.id, active?.current]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    fetch(`${backend}/qbank/subjects?db=${db}`).then(r => r.json()).then(setSubjects).catch(console.error);
    fetch(`${backend}/qbank/tags?db=${db}&limit=48`).then(r => r.json()).then(setTags).catch(console.error);
  }, [backend, db]);

  useEffect(() => {
    const params = new URLSearchParams({ db });
    if (subjectFilter) params.set("subject_id", subjectFilter);
    fetch(`${backend}/qbank/system-groups?${params}`).then(r => r.json()).then(setSystemGroups).catch(console.error);
    setSystemGroupFilter("");
    setSystemFilter("");
  }, [backend, db, subjectFilter]);

  useEffect(() => {
    const params = new URLSearchParams({ db });
    if (subjectFilter) params.set("subject_id", subjectFilter);
    if (systemGroupFilter) params.set("group", systemGroupFilter);
    fetch(`${backend}/qbank/systems?${params}`).then(r => r.json()).then(setSystems).catch(console.error);
    setSystemFilter("");
  }, [backend, db, subjectFilter, systemGroupFilter]);

  const filteredParams = useCallback((limit = batchSize, overrides: Partial<{ query: string; tag: string }> = {}) => {
    const effectiveQuery = overrides.query ?? query;
    const effectiveTag = overrides.tag ?? tag;
    const params = new URLSearchParams({ db, limit: String(limit), page: "1", valid_only: "true", sort });
    if (subjectFilter) params.set("subject_id", subjectFilter);
    if (systemGroupFilter) params.set("system_group", systemGroupFilter);
    if (systemFilter) params.set("system_id", systemFilter);
    if (effectiveQuery.trim()) params.set("q", effectiveQuery.trim());
    if (effectiveTag) params.set("tag", effectiveTag);
    if (markedOnly) {
      const markedIds = markedIdsByDb[db] || [];
      if (markedIds.length) params.set("include_ids", markedIds.join(","));
      else params.set("include_ids", "-1");
    }
    return params;
  }, [batchSize, db, markedIdsByDb, markedOnly, query, sort, subjectFilter, systemFilter, systemGroupFilter, tag]);

  const applyActiveSession = useCallback((session: Session | null) => {
    const normalized = session ? normalizeSession(session) : null;
    activeRef.current = normalized;
    setActive(normalized);
    const examOverlayActive = normalized?.mode === "exam" && !normalized.completedAt;
    setExamPaused(Boolean(examOverlayActive && normalized.examPaused));
    setExamLocked(Boolean(examOverlayActive && normalized.examLocked));
  }, []);

  const persistActive = useCallback((next: Session) => {
    const normalized = normalizeSession(next);
    applyActiveSession(normalized);
    saveExamTimerSnapshot(normalized);
    const nextSessions = [normalized, ...sessions.filter(s => s.id !== normalized.id)];
    saveSessions(nextSessions);
    setSessions(nextSessions);
    persistSessionToBackend(normalized);
  }, [applyActiveSession, sessions]);

  // Re-hydrate rich HTML for questions loaded from storage. Stems, choices, and
  // revealed explanations are checked independently so a saved rich stem never
  // prevents a missing explanation from being restored.
  useEffect(() => {
    if (!active || (mode !== "quiz" && mode !== "results")) return;
    const q = active.questions[active.current];
    if (!q) return;
    const missingStemHtml = !q.stem_html || !hasChoicesHtml(q);
    const missingExplanationHtml = shouldPersistExplanationHtml(active, active.current) && !q.explanation_html;
    if (!missingStemHtml && !missingExplanationHtml) return;

    let cancelled = false;
    let retryTimer: ReturnType<typeof setTimeout> | null = null;
    let attempt = 0;
    const delays = [0, 1500, 3000, 6000];

    const doFetch = () => {
      fetch(`${backend}/qbank/question/${q.id}?db=${active.db}`)
        .then(r => r.ok ? r.json() : null)
        .then((fresh: Question | null) => {
          if (cancelled) return;
          if (!fresh) {
            attempt++;
            if (attempt < delays.length) retryTimer = setTimeout(doFetch, delays[attempt]);
            return;
          }
          const current = activeRef.current;
          if (!current) return;
          const keepExplanationHtml = shouldPersistExplanationHtml(current, current.current);
          const updatedQuestions = current.questions.map((existing, i) =>
            i === current.current && existing.id === q.id ? {
              ...existing,
              stem_html: fresh.stem_html || existing.stem_html,
              choices_html: fresh.choices_html?.length ? fresh.choices_html : existing.choices_html,
              explanation_html: keepExplanationHtml ? fresh.explanation_html || existing.explanation_html : undefined,
            } : existing
          );
          const previousQuestion = current.questions[current.current];
          const updatedQuestion = updatedQuestions[current.current];
          if (
            !updatedQuestion ||
            (previousQuestion.stem_html === updatedQuestion.stem_html &&
              previousQuestion.choices_html === updatedQuestion.choices_html &&
              previousQuestion.explanation_html === updatedQuestion.explanation_html)
          ) return;
          const updatedSession = normalizeSession({ ...current, questions: updatedQuestions, updatedAt: new Date().toISOString() });
          if (updatedSession.transient) applyActiveSession(updatedSession);
          else persistActive(updatedSession);
        })
        .catch(() => {
          if (cancelled) return;
          attempt++;
          if (attempt < delays.length) retryTimer = setTimeout(doFetch, delays[attempt]);
        });
    };

    doFetch();
    return () => {
      cancelled = true;
      if (retryTimer) clearTimeout(retryTimer);
    };
  }, [active, applyActiveSession, backend, mode, persistActive]);

  // Bulk-prefetch all missing explanation_html when a completed block is opened.
  // Runs once per session open (keyed on active.id + completedAt), fetches up to
  // 20 questions at a time via the batch endpoint, then applies results live so
  // the user never sees "Loading formatted explanation…" while navigating.
  useEffect(() => {
    if (!active?.completedAt || active.mode !== "tutor") return;
    if (mode !== "quiz" && mode !== "results") return;
    const missingQids = active.questions
      .filter(q => !q.explanation_html)
      .map(q => q.id);
    if (!missingQids.length) return;

    const sessionId = active.id;
    const db = active.db;
    let cancelled = false;
    const CHUNK = 20;

    (async () => {
      for (let i = 0; i < missingQids.length && !cancelled; i += CHUNK) {
        const chunk = missingQids.slice(i, i + CHUNK);
        const snapshot = activeRef.current;
        if (!snapshot || snapshot.id !== sessionId) break;
        try {
          const r = await fetch(`${backend}/qbank/questions/batch?ids=${chunk.join(",")}&db=${db}`);
          if (!r.ok || cancelled) continue;
          const freshList: Question[] = await r.json();
          if (cancelled) break;
          const c = activeRef.current;
          if (!c || c.id !== sessionId) break;
          const freshById = new Map(freshList.map(q => [q.id, q]));
          const updatedQs = c.questions.map(q => {
            const fresh = freshById.get(q.id);
            if (!fresh || q.explanation_html) return q;
            return { ...q, explanation_html: fresh.explanation_html || undefined, explanation_media: fresh.explanation_media };
          });
          applyActiveSession(normalizeSession({ ...c, questions: updatedQs }));
        } catch {
          // non-critical background prefetch — ignore errors
        }
      }
      // Persist once at the end so next open is instant (no re-fetch needed)
      if (!cancelled) {
        const c = activeRef.current;
        if (c?.id === sessionId && c.completedAt) persistSessionToBackend(normalizeSession(c));
      }
    })();
    return () => { cancelled = true; };
  }, [active?.id, active?.completedAt, mode]); // eslint-disable-line react-hooks/exhaustive-deps

  const flushActiveSessionSnapshot = useCallback(() => {
    const current = activeRef.current;
    if (!current || current.transient) return;
    const now = new Date().toISOString();
    const snapshot = normalizeSession({
      ...current,
      updatedAt: now,
      timerSavedAt: typeof (current.timeRemainingSec ?? current.examTimeRemainingSec) === "number" ? now : current.timerSavedAt,
    });
    saveExamTimerSnapshot(snapshot);
    saveSessions([snapshot, ...loadSessions().filter(session => session.id !== snapshot.id)]);
    persistSessionToBackend(snapshot);
  }, []);

  useEffect(() => {
    const flush = () => flushActiveSessionSnapshot();
    const flushWhenHidden = () => {
      if (document.visibilityState === "hidden") flushActiveSessionSnapshot();
    };
    window.addEventListener("pagehide", flush);
    window.addEventListener("beforeunload", flush);
    document.addEventListener("visibilitychange", flushWhenHidden);
    return () => {
      window.removeEventListener("pagehide", flush);
      window.removeEventListener("beforeunload", flush);
      document.removeEventListener("visibilitychange", flushWhenHidden);
    };
  }, [flushActiveSessionSnapshot]);

  const setPrepProgressTracking = useCallback((track: boolean) => {
    setTrackPrepProgress(track);
    saveTrackingPreference(track);
    persistProgressToBackend(usedIdsByDb, markedIdsByDb, track);
  }, [markedIdsByDb, usedIdsByDb]);

  const recordUsedQuestions = useCallback((targetDb: DB, questions: Question[]) => {
    const ids = questions.map(question => question.id).filter(qid => Number.isInteger(qid) && qid > 0);
    if (!ids.length) return;
    setUsedIdsByDb(previous => {
      const merged = Array.from(new Set([...(previous[targetDb] || []), ...ids])).sort((a, b) => a - b);
      if (merged.length === (previous[targetDb] || []).length) return previous;
      const next = { ...previous, [targetDb]: merged };
      saveUsedQuestionIds(next);
      persistProgressToBackend(next, markedIdsByDb, trackPrepProgress);
      return next;
    });
  }, [markedIdsByDb, trackPrepProgress]);

  const setQuestionMarkedForRevision = useCallback((targetDb: DB, qid: number, marked: boolean) => {
    if (!Number.isInteger(qid) || qid <= 0) return;
    setMarkedIdsByDb(previous => {
      const current = previous[targetDb] || [];
      const nextIds = marked
        ? Array.from(new Set([...current, qid])).sort((a, b) => a - b)
        : current.filter(item => item !== qid);
      if (nextIds.length === current.length && nextIds.every((item, index) => item === current[index])) return previous;
      const next = { ...previous, [targetDb]: nextIds };
      saveMarkedQuestionIds(next);
      persistProgressToBackend(usedIdsByDb, next, trackPrepProgress);
      return next;
    });
  }, [trackPrepProgress, usedIdsByDb]);

  const resetCurrentQbankProgress = useCallback(() => {
    const label = DB_LABELS[db];
    const confirmed = window.confirm(
      `Reset ${label} prep progress?\n\nThis clears the used-QID tally and deletes saved test blocks for ${label} from permanent Q-bank memory. Marked questions are kept.`
    );
    if (!confirmed) return;
    const nextSessions = loadSessions().filter(session => session.db !== db);
    saveSessions(nextSessions);
    setSessions(nextSessions);
    setUsedIdsByDb(previous => {
      const next = { ...previous, [db]: [] };
      saveUsedQuestionIds(next);
      return next;
    });
    if (active?.db === db) {
      applyActiveSession(null);
      setMode("home");
    }
    qbankStateFetch("/reset", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ db, sessions: true, used_ids: true, marked_ids: false }),
    })
      .then(r => r.ok ? r.json() : null)
      .then((state: QBankBackendState | null) => {
        if (!state) return;
        const nextBackendSessions = (state.sessions || []).map(normalizeSession);
        setSessions(nextBackendSessions);
        setUsedIdsByDb(normalizeUsedQbankProgress(state.usedIdsByDb));
        setMarkedIdsByDb(normalizeUsedQbankProgress(state.markedIdsByDb));
        saveSessions(nextBackendSessions);
        saveUsedQuestionIds(normalizeUsedQbankProgress(state.usedIdsByDb));
        saveMarkedQuestionIds(normalizeUsedQbankProgress(state.markedIdsByDb));
      })
      .catch(() => {});
  }, [active?.db, applyActiveSession, db]);

  const loadBrowse = useCallback(async (overrides: Partial<{ query: string; tag: string }> = {}) => {
    setLoading(true);
    try {
      const params = filteredParams(60, overrides);
      if (params.get("sort") === "random") params.set("sort", "id");
      const data = await fetch(`${backend}/qbank/list?${params}`).then(r => r.json());
      setBrowse(data.questions || []);
      setTotal(data.total || 0);
      setMode("browse");
    } finally {
      setLoading(false);
    }
  }, [backend, filteredParams]);

  const startSession = useCallback(async (single?: Question) => {
    setLoading(true);
    try {
      let questions = single ? [single] : [];
      let found = 1;
      const shouldTrackBlock = !single && trackPrepProgress;
      if (!single) {
        if (markedOnly && !(markedIdsByDb[db] || []).length) {
          alert(`No marked questions saved for ${DB_LABELS[db]} yet.`);
          return;
        }
        const params = filteredParams(batchSize);
        const usedIds = usedIdsByDb[db] || [];
        if (shouldTrackBlock && usedIds.length) params.set("exclude_ids", usedIds.join(","));
        const data = await fetch(`${backend}/qbank/list?${params}`).then(r => {
          if (!r.ok) throw new Error(`HTTP ${r.status}`);
          return r.json();
        });
        questions = data.questions || [];
        found = data.total || questions.length;
      }
      if (!questions.length) {
        alert(markedOnly
          ? "No marked questions match those filters."
          : shouldTrackBlock
          ? "No unused questions remain for those filters. Switch to Practice only or reset this Q-bank's progress."
          : "No valid questions found for those filters.");
        return;
      }
      const now = new Date().toISOString();
      const session: Session = {
        id: `${Date.now()}`,
        db,
        createdAt: now,
        updatedAt: now,
        mode: testMode,
        trackedPrep: shouldTrackBlock,
        filters: { subject: subjectFilter, systemGroup: systemGroupFilter, system: systemFilter, query, tag, sort },
        questions,
        current: 0,
        answers: {},
        revealed: {},
        marked: markedMapForQuestions(questions, markedIdsByDb[db] || []),
        eliminated: {},
        notes: {},
        activity: [{
          event: "start",
          createdAt: now,
          detail: `${questions.length} question ${testMode} block`,
        }],
        ...initialExamFields(testMode, now),
      };
      setTotal(found);
      if (shouldTrackBlock) recordUsedQuestions(db, questions);
      persistActive(session);
      if (testMode === "exam") {
        setExamLabsOpen(false);
        setExamNotesOpen(false);
        setExamCalculatorOpen(false);
        setExamNavigatorOpen(true);
        setExamPaused(false);
        setExamLocked(false);
        setExamStatusOpen(false);
      }
      setMode("quiz");
    } catch (error) {
      console.error(error);
      alert("Could not start the block. Check that the Q-bank backend is running, then try again.");
    } finally {
      setLoading(false);
    }
  }, [backend, batchSize, db, filteredParams, markedIdsByDb, markedOnly, persistActive, query, recordUsedQuestions, sort, subjectFilter, systemFilter, systemGroupFilter, tag, testMode, trackPrepProgress, usedIdsByDb]);

  useEffect(() => {
    if (initialDeepLinkLoadedRef.current) return;
    const qid = Number(searchParams.get("qid") || "");
    if (!qid) return;
    const requestedDb = searchParams.get("db");
    const urlDb: DB = requestedDb === "step1" || requestedDb === "step3" ? requestedDb : "step2";
    initialDeepLinkLoadedRef.current = true;
    setDb(urlDb);
    setLoading(true);
    fetch(`${backend}/qbank/question/${qid}?db=${urlDb}`)
      .then(r => {
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        return r.json();
      })
      .then((question: Question) => {
        const now = new Date().toISOString();
        const session: Session = {
          id: `${Date.now()}`,
          db: urlDb,
          createdAt: now,
          updatedAt: now,
          transient: true,
          mode: testMode,
          trackedPrep: false,
          filters: { subject: "", systemGroup: "", system: "", query: `QID ${qid}`, tag: "", sort: "id" },
          questions: [question],
          current: 0,
          answers: {},
          revealed: {},
          marked: markedMapForQuestions([question], markedIdsByDb[urlDb] || []),
          eliminated: {},
          notes: {},
          ...initialExamFields(testMode, now),
        };
        setTotal(1);
        applyActiveSession(session);
        if (testMode === "exam") {
          setExamLabsOpen(false);
          setExamNotesOpen(false);
          setExamCalculatorOpen(false);
          setExamStatusOpen(false);
        }
        setMode("quiz");
      })
      .catch(console.error)
      .finally(() => setLoading(false));
  }, [applyActiveSession, backend, markedIdsByDb, searchParams, testMode]);

  useEffect(() => {
    if (initialDeepLinkLoadedRef.current) return;
    if (searchParams.get("qid")) return;

    const requestedDb = searchParams.get("db");
    const stepDb = dbFromStepParam(searchParams.get("step"), requestedDb === "step1" || requestedDb === "step3" ? requestedDb : "step2");
    const topicQuery = queryFromTopicParam(searchParams.get("topic"));
    const urlMode = testModeFromParam(searchParams.get("mode"));
    const shouldStart = Boolean(topicQuery || searchParams.get("mode") || searchParams.get("start") === "1");
    const rawLimit = Number(searchParams.get("count") || searchParams.get("limit") || "40");
    const urlLimit = Number.isFinite(rawLimit) ? Math.max(1, Math.min(100, rawLimit)) : 40;

    setDb(stepDb);
    setTestMode(urlMode);
    setBatchSize(urlLimit);
    if (topicQuery) setQuery(topicQuery);
    if (!shouldStart) return;

    initialDeepLinkLoadedRef.current = true;
    setSort("random");
    setSubjectFilter("");
    setSystemGroupFilter("");
    setSystemFilter("");
    setTag("");
    setLoading(true);

    const params = new URLSearchParams({
      db: stepDb,
      limit: String(urlLimit),
      page: "1",
      valid_only: "true",
      sort: "random",
    });
    if (topicQuery) params.set("q", topicQuery);
    const usedIds = usedIdsByDb[stepDb] || [];
    if (trackPrepProgress && usedIds.length) params.set("exclude_ids", usedIds.join(","));

    fetch(`${backend}/qbank/list?${params}`)
      .then(r => {
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        return r.json();
      })
      .then((data: { total?: number; questions?: Question[] }) => {
        const questions = data.questions || [];
        if (!questions.length) {
          alert(trackPrepProgress
            ? "No unused questions remain for that dashboard block. Switch to Practice only or reset this Q-bank's progress."
            : "No valid questions found for that dashboard block.");
          return;
        }
        const now = new Date().toISOString();
        const session: Session = {
          id: `${Date.now()}`,
          db: stepDb,
          createdAt: now,
          updatedAt: now,
          mode: urlMode,
          trackedPrep: trackPrepProgress,
          filters: { subject: "", systemGroup: "", system: "", query: topicQuery, tag: "", sort: "random" },
          questions,
          current: 0,
          answers: {},
          revealed: {},
          marked: markedMapForQuestions(questions, markedIdsByDb[stepDb] || []),
          eliminated: {},
          notes: {},
          activity: [{
            event: "start",
            createdAt: now,
            detail: `${questions.length} question ${urlMode} block from dashboard`,
          }],
          ...initialExamFields(urlMode, now),
        };
        setTotal(data.total || questions.length);
        if (trackPrepProgress) recordUsedQuestions(stepDb, questions);
        persistActive(session);
        if (urlMode === "exam") {
          setExamLabsOpen(false);
          setExamNotesOpen(false);
          setExamCalculatorOpen(false);
          setExamNavigatorOpen(true);
          setExamPaused(false);
          setExamLocked(false);
          setExamStatusOpen(false);
        }
        setMode("quiz");
        window.history.replaceState({ qbankBlock: true }, "Q-Bank", `/qbank?db=${stepDb}`);
      })
      .catch(console.error)
      .finally(() => setLoading(false));
  }, [backend, markedIdsByDb, persistActive, recordUsedQuestions, searchParams, trackPrepProgress, usedIdsByDb]);

  const updateSession = (recipe: (session: Session) => Session) => {
    const current = activeRef.current || active;
    if (!current) return;
    const next = recipe({ ...current, updatedAt: new Date().toISOString() });
    if (next.transient) {
      applyActiveSession(next);
      return;
    }
    persistActive(next);
  };

  const finishSession = useCallback((target: Session | null = active) => {
    if (!target) return;
    const now = new Date().toISOString();
    const finished = appendSessionActivity(
      { ...target, completedAt: now, updatedAt: now, timerSavedAt: now, examPaused: false, examLocked: false },
      {
        event: "finish",
        elapsedSec: sessionElapsedSec(target, now),
        remainingSec: target.timeRemainingSec ?? target.examTimeRemainingSec,
        createdAt: now,
        detail: `${Object.keys(target.answers).length}/${target.questions.length} answered`,
      }
    );
    if (finished.transient) applyActiveSession(finished);
    else persistActive(finished);
    setMode("results");
  }, [active, applyActiveSession, persistActive]);

  useEffect(() => {
    if (mode !== "quiz" || active?.mode !== "exam" || active.completedAt || active.examPaused || examPaused) return;
    const timer = window.setInterval(() => {
      const current = activeRef.current;
      if (!current || current.id !== active.id || current.mode !== "exam" || current.completedAt || current.examPaused) return;
      const remaining = normalizeExamRemaining((current.timeRemainingSec ?? current.examTimeRemainingSec ?? EXAM_BLOCK_SECONDS) - 1);
      const now = new Date().toISOString();
      const baseNext: Session = {
        ...current,
        timeRemainingSec: remaining,
        examTimeRemainingSec: remaining,
        timerSavedAt: now,
        updatedAt: now,
        completedAt: remaining === 0 ? now : current.completedAt,
        examPaused: false,
      };
      const next = remaining === 0
        ? appendSessionActivity(baseNext, {
            event: "finish",
            elapsedSec: sessionElapsedSec(current, now),
            remainingSec: 0,
            createdAt: now,
            detail: "Timer expired",
          })
        : baseNext;
      if (next.transient) applyActiveSession(next);
      else persistActive(next);
      if (remaining === 0) setMode("results");
    }, 1000);
    return () => window.clearInterval(timer);
  }, [active?.completedAt, active?.examPaused, active?.id, active?.mode, applyActiveSession, examPaused, mode, persistActive]);

  const mediaFromEvent = (target: EventTarget | null) => {
    if (!(target instanceof HTMLElement)) return "";
    const link = target.closest("a[href*='/qbank/media/']") as HTMLAnchorElement | null;
    const image = target.closest("img[src*='/qbank/media/']") as HTMLImageElement | null;
    return link?.href || image?.src || "";
  };

  const showMediaPreview = (e: React.MouseEvent<HTMLElement>) => {
    const src = mediaFromEvent(e.target);
    if (!src || !/\.(png|jpe?g|gif|webp)(\?|$)/i.test(src)) return;
    setMediaPreview({ src, x: e.clientX, y: e.clientY });
  };

  const openInlineMedia = (e: React.MouseEvent<HTMLElement>) => {
    const src = mediaFromEvent(e.target);
    if (!src) return;
    e.preventDefault();
    setMediaViewer(src);
    setMediaZoom(1);
    setMediaPreview(null);
  };

  const applyHighlight = (color = "rgba(250, 204, 21, .42)") => {
    const selection = window.getSelection();
    if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return;
    const range = selection.getRangeAt(0);
    const mark = document.createElement("mark");
    mark.className = "qbank-user-highlight";
    mark.style.background = color;
    mark.style.borderRadius = "3px";
    mark.style.padding = "0 2px";
    try {
      range.surroundContents(mark);
      selection.removeAllRanges();
    } catch {
      const text = range.extractContents();
      mark.appendChild(text);
      range.insertNode(mark);
      selection.removeAllRanges();
    }
  };

  const runToolSearch = useCallback(async (term = searchTerm || selectedText) => {
    const clean = term.trim();
    if (!clean) return;
    setToolOpen(true);
    setToolTab("search");
    setSearchTerm(clean);
    setToolLoading(true);
    try {
      const data = await fetch(`${backend}/dashboard/search?q=${encodeURIComponent(clean)}&scopes=firstaid,uptodate,amboss,meds,lexi,calc&limit=18`).then(r => r.json());
      setToolResults(data.results || []);
    } finally {
      setToolLoading(false);
    }
  }, [backend, searchTerm, selectedText]);

  const expandToolForArticle = useCallback(() => {
    if (typeof window === "undefined") return;
    const target = Math.round(Math.min(920, Math.max(620, window.innerWidth * 0.42)));
    setToolWidth(width => Math.max(width, target));
    setToolOpen(true);
  }, []);

  const openResultInPanel = (hit: ToolSearchHit) => {
    if (hit.scope === "firstaid" || hit.href.startsWith("#firstaid-")) {
      const headingId = Number(String(hit.id || hit.href).match(/\d+/)?.[0] || "");
      if (Number.isFinite(headingId) && headingId > 0) {
        window.dispatchEvent(new CustomEvent("medos:open-firstaid", { detail: { heading_id: headingId, query: hit.title } }));
      }
      return;
    }
    if (hit.href.startsWith("/amboss?doc=")) {
      const id = hit.href.split("doc=")[1]?.split("&")[0];
      setArticleFrame({ title: hit.title, url: `${backend}/amboss/article/${id}`, nativeUrl: `/amboss?doc=${id}`, source: "amboss" });
      expandToolForArticle();
      setToolTab("article");
      return;
    }
    if (hit.href.startsWith("/uptodate?t=")) {
      const id = hit.href.split("t=")[1]?.split("&")[0];
      setArticleFrame({ title: hit.title, url: `${backend}/utd/topic/${id}/html`, nativeUrl: `/uptodate?t=${id}`, source: "utd" });
      expandToolForArticle();
      setToolTab("article");
      return;
    }
    window.open(hit.href, "_blank", "noopener,noreferrer");
  };

  const openHoverMatchInPanel = useCallback((match: { title: string; href: string; source?: string; kind?: string }) => {
    const href = match.href || "";
    if (match.source === "firstaid" || href.startsWith("#firstaid-")) {
      const headingId = Number(href.match(/firstaid-(\d+)/)?.[1] || href.match(/heading_id=(\d+)/)?.[1] || "");
      if (!Number.isFinite(headingId) || headingId <= 0) return false;
      window.dispatchEvent(new CustomEvent("medos:open-firstaid", { detail: { heading_id: headingId, query: match.title } }));
      return true;
    }
    if (href.startsWith("/amboss?doc=")) {
      const id = href.split("doc=")[1]?.split("&")[0];
      if (!id) return false;
      setArticleFrame({ title: match.title, url: `${backend}/amboss/article/${id}`, nativeUrl: `/amboss?doc=${id}`, source: "amboss" });
      expandToolForArticle();
      setToolTab("article");
      return true;
    }
    if (href.startsWith("/uptodate?t=")) {
      const id = href.split("t=")[1]?.split("&")[0];
      if (!id) return false;
      setArticleFrame({
        title: match.title.replace(/^Open UpToDate topic$/i, "UpToDate topic"),
        url: `${backend}/utd/topic/${id}/html`,
        nativeUrl: `/uptodate?t=${id}`,
        source: "utd",
      });
      expandToolForArticle();
      setToolTab("article");
      return true;
    }
    if (href.startsWith("/qbank?")) {
      const params = new URLSearchParams(href.split("?")[1] || "");
      const qid = Number(params.get("qid") || "");
      const requestedDb = params.get("db");
      const targetDb: DB = requestedDb === "step1" || requestedDb === "step2" || requestedDb === "step3" ? requestedDb : db;
      if (!qid) return false;
      setLoading(true);
      void fetch(`${backend}/qbank/question/${qid}?db=${targetDb}`)
        .then(r => {
          if (!r.ok) throw new Error(`HTTP ${r.status}`);
          return r.json();
        })
        .then((question: Question) => {
          const now = new Date().toISOString();
          const session: Session = {
            id: `${Date.now()}`,
            db: targetDb,
            createdAt: now,
            updatedAt: now,
            transient: true,
            mode: testMode,
            filters: { subject: "", systemGroup: "", system: "", query: `QID ${qid}`, tag: "", sort: "id" },
            questions: [question],
            current: 0,
            answers: {},
            revealed: {},
            marked: markedMapForQuestions([question], markedIdsByDb[targetDb] || []),
            eliminated: {},
            notes: {},
            ...initialExamFields(testMode, now),
          };
          setDb(targetDb);
          setTotal(1);
          applyActiveSession(session);
          setMode("quiz");
        })
        .catch(console.error)
        .finally(() => setLoading(false));
      return true;
    }
    return false;
  }, [applyActiveSession, backend, db, expandToolForArticle, markedIdsByDb, testMode]);

  const resizeTool = (e: React.PointerEvent<HTMLDivElement>) => {
    e.preventDefault();
    const startX = e.clientX;
    const startWidth = toolWidth;
    e.currentTarget.setPointerCapture?.(e.pointerId);
    document.body.classList.add("qbank-resizing");
    const move = (ev: PointerEvent) => {
      const maxWidth = Math.max(520, Math.min(1120, window.innerWidth - 420));
      setToolWidth(Math.min(maxWidth, Math.max(360, startWidth - (ev.clientX - startX))));
    };
    const up = () => {
      document.body.classList.remove("qbank-resizing");
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
      window.removeEventListener("pointercancel", up);
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
    window.addEventListener("pointercancel", up);
  };

  const appendCalculatorToken = (token: string) => {
    setCalcExpression(value => {
      if (token === "M+" || token === "MR" || token === "MC") return value;
      if (token === "C") return "0";
      if (token === "DEL") return value.length > 1 ? value.slice(0, -1) : "0";
      if (token === "±") return value.startsWith("-") ? value.slice(1) || "0" : `-${value}`;
      if (token === "√x") {
        const number = Number(value);
        return Number.isFinite(number) && number >= 0 ? String(Math.round(Math.sqrt(number) * 1000000) / 1000000) : "Error";
      }
      if (token === "1/x") {
        const number = Number(value);
        return Number.isFinite(number) && number !== 0 ? String(Math.round((1 / number) * 1000000) / 1000000) : "Error";
      }
      if (token === "=") return calculateSimpleExpression(value);
      if (value === "0" || value === "Error") return token;
      return `${value}${token}`;
    });
  };

  const deleteSavedSession = useCallback((session: Session) => {
    const confirmed = window.confirm(`Delete this saved ${session.mode} block?\n\nThe source questions remain in the bank, but this block's answers, notes, timer, and activity log will be removed.`);
    if (!confirmed) return;
    const nextSessions = sessions.filter(item => item.id !== session.id);
    setSessions(nextSessions);
    saveSessions(nextSessions);
    if (active?.id === session.id) {
      applyActiveSession(null);
      setMode("home");
    }
    qbankStateFetch(`/sessions/${encodeURIComponent(session.id)}`, { method: "DELETE" })
      .then(r => r.ok ? r.json() : null)
      .then((state: QBankBackendState | null) => {
        if (!state?.sessions) return;
        const backendSessions = state.sessions.map(normalizeSession);
        setSessions(backendSessions);
        saveSessions(backendSessions);
      })
      .catch(() => {});
  }, [active?.id, applyActiveSession, sessions]);

  const startQuestionIdBlock = useCallback(async (targetDb: DB, ids: number[], label: string) => {
    const validIds = Array.from(new Set(ids.filter(qid => Number.isInteger(qid) && qid > 0)));
    if (!validIds.length) {
      alert(`No ${label.toLowerCase()} available for ${DB_LABELS[targetDb]}.`);
      return;
    }
    setLoading(true);
    try {
      const selectedIds = [...validIds].sort(() => Math.random() - 0.5).slice(0, Math.min(batchSize, 100));
      const params = new URLSearchParams({
        db: targetDb,
        limit: String(selectedIds.length),
        page: "1",
        valid_only: "true",
        sort: "id",
        include_ids: selectedIds.join(","),
      });
      const data = await fetch(`${backend}/qbank/list?${params}`).then(r => {
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        return r.json();
      });
      const questions = data.questions || [];
      if (!questions.length) {
        alert(`No valid ${label.toLowerCase()} could be loaded.`);
        return;
      }
      const now = new Date().toISOString();
      const session: Session = {
        id: `${Date.now()}`,
        db: targetDb,
        createdAt: now,
        updatedAt: now,
        mode: testMode,
        trackedPrep: false,
        blockLabel: label,
        filters: { subject: "", systemGroup: "", system: "", query: label, tag: "", sort: "id" },
        questions,
        current: 0,
        answers: {},
        revealed: {},
        marked: markedMapForQuestions(questions, markedIdsByDb[targetDb] || []),
        eliminated: {},
        notes: {},
        activity: [{ event: "start", createdAt: now, detail: label }],
        ...initialExamFields(testMode, now),
      };
      setDb(targetDb);
      setTotal(questions.length);
      persistActive(session);
      setMode("quiz");
    } catch (error) {
      console.error(error);
      alert(`Could not start ${label.toLowerCase()}.`);
    } finally {
      setLoading(false);
    }
  }, [backend, batchSize, markedIdsByDb, persistActive, testMode]);

  const regenerateSession = useCallback(async (source: Session) => {
    setLoading(true);
    try {
      const limit = Math.max(1, Math.min(100, source.questions.length || batchSize));
      const params = new URLSearchParams({
        db: source.db,
        limit: String(limit),
        page: "1",
        valid_only: "true",
        sort: source.filters.sort || "random",
      });
      if (source.filters.subject) params.set("subject_id", source.filters.subject);
      if (source.filters.systemGroup) params.set("system_group", source.filters.systemGroup);
      if (source.filters.system) params.set("system_id", source.filters.system);
      if (source.filters.query) params.set("q", source.filters.query);
      if (source.filters.tag) params.set("tag", source.filters.tag);
      if (source.trackedPrep) {
        const usedIds = usedIdsByDb[source.db] || [];
        if (usedIds.length) params.set("exclude_ids", usedIds.join(","));
      }
      const data = await fetch(`${backend}/qbank/list?${params}`).then(r => {
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        return r.json();
      });
      const questions = data.questions || [];
      if (!questions.length) {
        alert("No replacement questions match that saved block. Try Practice only or reset progress.");
        return;
      }
      const now = new Date().toISOString();
      const session: Session = {
        id: `${Date.now()}`,
        db: source.db,
        createdAt: now,
        updatedAt: now,
        mode: source.mode,
        trackedPrep: source.trackedPrep,
        parentSessionId: source.id,
        blockLabel: `Regenerated ${source.questions.length}-question block`,
        filters: source.filters,
        questions,
        current: 0,
        answers: {},
        revealed: {},
        marked: markedMapForQuestions(questions, markedIdsByDb[source.db] || []),
        eliminated: {},
        notes: {},
        activity: [{ event: "regenerate", createdAt: now, detail: `Regenerated from block ${source.id}` }],
        ...initialExamFields(source.mode, now),
      };
      if (source.trackedPrep) recordUsedQuestions(source.db, questions);
      setDb(source.db);
      setTestMode(source.mode);
      setTotal(data.total || questions.length);
      persistActive(session);
      setMode("quiz");
    } catch (error) {
      console.error(error);
      alert("Could not regenerate that block.");
    } finally {
      setLoading(false);
    }
  }, [backend, batchSize, markedIdsByDb, persistActive, recordUsedQuestions, usedIdsByDb]);

  const q = active?.questions[active.current];
  const answered = active && active.answers[active.current] !== undefined;
  const score = useMemo(() => active ? Object.entries(active.answers).filter(([i, a]) => active.questions[+i]?.correct - 1 === a).length : 0, [active]);
  const qMediaLinks = useMemo(() => {
    if (!q || !active) return [];
    const descriptor = q.title || q.system_detail || q.tags.find(t => t !== q.subject && t !== q.system_group) || q.system || q.subject || `Question ${q.id}`;
    const labelFor = (source: string, index: number, filename: string, hint?: string) => {
      const type = /\.(mp3|wav|m4a)(\?|$)/i.test(filename) ? "Audio" : /\.(mp4|webm)(\?|$)/i.test(filename) ? "Video" : "Image";
      const specific = hint && !/\.(png|jpe?g|gif|webp|mp4|webm|mp3|wav|m4a)$/i.test(hint) ? hint : descriptor;
      return `${type} ${index + 1}: ${specific} (${source})`;
    };
    const answered = shouldPersistExplanationHtml(active, active.current);
    const rawLinks = [
      // q.media = only declared question media (e.g. heart-sound audio).
      // Stem-embedded images are intentionally omitted — they must not appear
      // in the exhibit panel before answering (UWorld hides them until explanation).
      ...q.media.map((m, i) => ({ src: `${backend}${m.url}?db=${active.db}`, label: labelFor("question media", i, m.name), filename: m.name })),
      // After answering: show explanation HTML links and supplementary media.
      ...(answered ? mediaLinksFromHtml(q.explanation_html, backend, active.db).map((m, i) => ({ ...m, label: labelFor("explanation", i, m.label, m.label), filename: m.label })) : []),
      ...(answered ? (q.explanation_media || []).map((m, i) => ({ src: `${backend}${m.url}?db=${active.db}`, label: labelFor("explanation media", i, m.name), filename: m.name })) : []),
    ];
    const links = rawLinks.map((item, index) => ({ ...item, label: item.label.replace(/^(Image|Video|Audio) \d+:/, `$1 ${index + 1}:`) }));
    return links.filter((item, index) => links.findIndex(other => other.src === item.src) === index);
  }, [active, backend, q]);
  const activeExamLabTab = useMemo(
    () => EXAM_LAB_TABS.find(tab => tab.id === examLabTab) || EXAM_LAB_TABS[0],
    [examLabTab],
  );
  const visibleExamLabRows = useMemo(() => {
    const term = examLabSearch.trim().toLowerCase();
    if (!term) return activeExamLabTab.rows;
    return activeExamLabTab.rows.filter(item => {
      const haystack = [item.name, item.conventional || "", item.si || ""].join(" ").toLowerCase();
      return haystack.includes(term);
    });
  }, [activeExamLabTab, examLabSearch]);

  const moveQuestionBy = (delta: number) => {
    updateSession(session => {
      const nextCurrent = Math.max(0, Math.min(session.questions.length - 1, session.current + delta));
      return nextCurrent === session.current ? session : { ...session, current: nextCurrent };
    });
  };

  const qbankTouchOverlayOpen = showNavigator || examStatusOpen || examLabsOpen || examNotesOpen || examCalculatorOpen || Boolean(mediaViewer);
  const qbankTouchIgnoreSelector = [
    ".qbank-tool-shell",
    ".qbank-tutor-navigator-popover",
    ".qbank-exam-status-popover",
    ".qbank-exam-drawer",
    ".qbank-exam-calculator",
    ".medos-amboss-tooltip",
    ".definition-tooltip",
    "[data-touch-ignore]",
  ].join(",");

  useSwipeGesture(qbankGestureRef, {
    disabled: mode !== "quiz" || !active || qbankTouchOverlayOpen,
    effectKey: `${mode}:${active?.mode || "none"}:${active?.id || "none"}`,
    minDistancePx: 76,
    maxCrossAxisPx: 84,
    ignoreSelector: qbankTouchIgnoreSelector,
    onSwipeLeft: () => moveQuestionBy(1),
    onSwipeRight: () => moveQuestionBy(-1),
  });

  usePinchZoom(qbankGestureRef, {
    value: examFontScale,
    min: 0.62,
    max: 1.36,
    step: 0.02,
    onChange: setExamFontScale,
    disabled: mode !== "quiz" || active?.mode !== "exam" || qbankTouchOverlayOpen,
    effectKey: `${mode}:${active?.mode || "none"}:${active?.id || "none"}`,
    ignoreSelector: qbankTouchIgnoreSelector,
  });

  useEffect(() => {
    if (examLabsOpen) {
      setExamDrawerContent("labs");
      return;
    }
    if (examNotesOpen) {
      setExamDrawerContent("notes");
      return;
    }
    const timer = window.setTimeout(() => setExamDrawerContent(null), 360);
    return () => window.clearTimeout(timer);
  }, [examLabsOpen, examNotesOpen]);

  if (mode === "quiz" && active && q && active.mode === "exam") {
    const selected = active.answers[active.current];
    const remaining = active.timeRemainingSec ?? active.examTimeRemainingSec ?? EXAM_BLOCK_SECONDS;
    const isLowTime = remaining <= 5 * 60;
    const isMarked = Boolean(active.marked?.[active.current]);
    const currentNotes = active.notes?.[active.current] || "";
    const eliminatedForCurrent = active.eliminated?.[active.current] || {};
    const examReview = Boolean(active.completedAt);
    const examDrawerOpen = examLabsOpen || examNotesOpen;
    const examDrawerMode = examLabsOpen ? "labs" : examNotesOpen ? "notes" : examDrawerContent;
    const mediaScale = Math.min(examFontScale, 1);
    const examShellStyle = {
      "--exam-font-scale": String(examFontScale),
      "--exam-media-max-height": `${Math.round(260 * mediaScale)}px`,
      "--exam-media-max-width": `${Math.round(560 * mediaScale)}px`,
    } as React.CSSProperties;
    const answeredCount = Object.keys(active.answers).length;
    const unansweredCount = Math.max(0, active.questions.length - answeredCount);
    const firstExhibitSrc = q.media[0]
      ? `${backend}${q.media[0].url}?db=${active.db}`
      : mediaLinksFromHtml(q.stem_html, backend, active.db)[0]?.src;
    const openExamStemMedia = (event: React.MouseEvent<HTMLElement>) => {
      const target = event.target as HTMLElement | null;
      if (target?.closest("[data-exhibit-cue]")) {
        event.preventDefault();
        if (firstExhibitSrc) {
          setMediaViewer(firstExhibitSrc);
          setMediaZoom(1);
        }
        return;
      }
      openInlineMedia(event);
    };
    const confirmEndBlock = () => {
      if (window.confirm("End this block and submit your current answers?")) finishSession(active);
    };
    const toggleExamMark = () => {
      const nextMarked = !isMarked;
      setQuestionMarkedForRevision(active.db, q.id, nextMarked);
      updateSession(s => appendSessionActivity(
        { ...s, marked: { ...(s.marked || {}), [s.current]: nextMarked } },
        {
          event: nextMarked ? "mark" : "unmark",
          qid: q.id,
          questionIndex: s.current,
          elapsedSec: sessionElapsedSec(s),
          remainingSec: s.timeRemainingSec ?? s.examTimeRemainingSec,
          createdAt: new Date().toISOString(),
        }
      ));
    };
    const chooseExamAnswer = (choiceIndex: number) => {
      if (examReview) return;
      updateSession(s => {
        const now = new Date().toISOString();
        const question = s.questions[s.current];
        const remainingSec = s.timeRemainingSec ?? s.examTimeRemainingSec;
        const answerMeta: AnswerMeta = {
          qid: question.id,
          questionIndex: s.current,
          choiceIndex,
          correctIndex: question.correct - 1,
          answeredAt: now,
          elapsedSec: sessionElapsedSec(s, now),
          remainingSec,
          mode: s.mode,
        };
        return appendSessionActivity({
          ...s,
          answers: { ...s.answers, [s.current]: choiceIndex },
          answerMeta: { ...(s.answerMeta || {}), [s.current]: answerMeta },
          eliminated: {
            ...(s.eliminated || {}),
            [s.current]: withoutNumberKey(s.eliminated?.[s.current], choiceIndex),
          },
        }, {
          event: "answer",
          qid: question.id,
          questionIndex: s.current,
          answeredChoice: choiceIndex,
          correctChoice: question.correct - 1,
          elapsedSec: answerMeta.elapsedSec,
          remainingSec,
          createdAt: now,
        });
      });
    };
    const toggleExamElimination = (choiceIndex: number) => {
      if (examReview) return;
      updateSession(s => {
        const currentEliminated = s.eliminated?.[s.current] || {};
        const shouldEliminate = !currentEliminated[choiceIndex];
        const nextEliminated = shouldEliminate
          ? { ...currentEliminated, [choiceIndex]: true }
          : withoutNumberKey(currentEliminated, choiceIndex);
        const nextAnswers = shouldEliminate && s.answers[s.current] === choiceIndex
          ? withoutNumberKey(s.answers, s.current)
          : s.answers;
        return {
          ...s,
          answers: nextAnswers,
          eliminated: { ...(s.eliminated || {}), [s.current]: nextEliminated },
        };
      });
    };

    return (
      <div
        ref={qbankGestureRef}
        className={`qbank-exam-shell touch-gesture-surface ${examDark ? "qbank-exam-dark" : ""}`}
        style={examShellStyle}
      >
        <header className="qbank-exam-topbar">
          <div className="qbank-exam-left-status">
            <button className="qbank-exam-item-counter" onClick={() => setExamStatusOpen(v => !v)}>
              <span>{active.current + 1}/{active.questions.length}</span>
            </button>
            <button
              className={`qbank-exam-mark-toggle ${isMarked ? "is-marked" : ""}`}
              onClick={toggleExamMark}
              aria-label="Mark item"
              title="Mark item"
            >
              <span className="qbank-webfred-checkbox" />
              <Flag size={24} />
            </button>
          </div>

          <div className="qbank-exam-nav-actions">
            <button className="qbank-webfred-nav-button" onClick={() => updateSession(s => ({ ...s, current: Math.max(0, s.current - 1) }))} disabled={active.current === 0} aria-label="Previous item" title="Previous item">
              <span className="qbank-webfred-arrow is-prev" aria-hidden="true" />
            </button>
            <button className="qbank-webfred-nav-button is-next" onClick={() => updateSession(s => ({ ...s, current: Math.min(s.questions.length - 1, s.current + 1) }))} disabled={active.current === active.questions.length - 1} aria-label="Next item" title="Next item">
              <span className="qbank-webfred-arrow is-next" aria-hidden="true" />
            </button>
          </div>

          <div className="qbank-exam-tool-strip">
            <button
              className={`qbank-webfred-tool ${examLabsOpen ? "is-active" : ""}`}
              onClick={() => { setExamLabsOpen(v => !v); setExamNotesOpen(false); }}
              aria-label="Lab Values"
              title="Lab Values"
            >
              <FlaskConical size={32} />
            </button>
            <button
              className={`qbank-webfred-tool ${examNotesOpen ? "is-active" : ""}`}
              onClick={() => { setExamNotesOpen(v => !v); setExamLabsOpen(false); }}
              aria-label="Notes"
              title="Notes"
            >
              <BookOpen size={31} />
            </button>
            <button
              className={`qbank-webfred-tool ${examCalculatorOpen ? "is-active" : ""}`}
              onClick={() => setExamCalculatorOpen(v => !v)}
              aria-label="Calculator"
              title="Calculator"
            >
              <Calculator size={32} />
            </button>
            <button
              className={`qbank-webfred-tool qbank-webfred-reverse ${examDark ? "is-active" : ""}`}
              onClick={() => setExamDark(v => !v)}
              aria-label="Reverse Color"
              title="Reverse Color"
            >
              <span className="qbank-reverse-icon" />
            </button>
            <div className="qbank-webfred-font-slider" title="Text zoom">
              <span>A</span>
              <input
                aria-label="Text zoom"
                type="range"
                min="0.62"
                max="1.36"
                step="0.074"
                value={examFontScale}
                onChange={event => setExamFontScale(Number(event.target.value))}
                list="qbank-exam-font-stops"
              />
              <span>A</span>
              <datalist id="qbank-exam-font-stops">
                <option value="0.62" />
                <option value="0.768" />
                <option value="0.916" />
                <option value="1.064" />
                <option value="1.212" />
                <option value="1.36" />
              </datalist>
            </div>
          </div>
        </header>

        {examStatusOpen && (
          <div className="qbank-exam-status-popover">
            <header>
              <strong>Block Status</strong>
              <button onClick={() => setExamStatusOpen(false)} title="Close"><X size={16} /></button>
            </header>
            <div className="qbank-exam-status-summary">
              <span><b>{answeredCount}</b> answered</span>
              <span><b>{unansweredCount}</b> unanswered</span>
              <span><b>{active.questions.length}</b> total</span>
            </div>
            <div className="qbank-exam-status-grid">
              {active.questions.map((item, i) => {
                const itemAnswered = active.answers[i] !== undefined;
                const itemMarked = Boolean(active.marked?.[i]);
                return (
                  <button
                    key={`status-${item.id}`}
                    className={`${itemAnswered ? "is-answered" : "is-unanswered"} ${itemMarked ? "is-marked" : ""} ${i === active.current ? "is-current" : ""}`}
                    onClick={() => {
                      updateSession(s => ({ ...s, current: i }));
                      setExamStatusOpen(false);
                    }}
                  >
                    {i + 1}
                    {itemMarked && <Flag size={11} />}
                  </button>
                );
              })}
            </div>
          </div>
        )}

        <div className={`qbank-exam-main ${examDrawerOpen ? "has-drawer" : ""}`}>
          {examNavigatorOpen && (
            <aside className="qbank-exam-nav-panel">
              <div className="qbank-exam-item-grid">
                {active.questions.map((item, i) => {
                  const itemAnswered = active.answers[i] !== undefined;
                  const itemMarked = Boolean(active.marked?.[i]);
                  const className = [
                    "qbank-exam-item",
                    i === active.current ? "is-current" : "",
                    itemAnswered ? "is-answered" : "",
                    itemMarked ? "is-marked" : "",
                  ].filter(Boolean).join(" ");
                  return (
                    <button key={item.id} className={className} onClick={() => updateSession(s => ({ ...s, current: i }))}>
                      <span className="qbank-exam-nav-dot">{itemAnswered ? "" : "•"}</span>
                      <span className="qbank-exam-nav-num">{i + 1}</span>
                      {itemMarked && <Flag className="qbank-exam-nav-flag" size={12} />}
                    </button>
                  );
                })}
              </div>
            </aside>
          )}

          <main key={`${active.id}-${active.current}`} className="qbank-exam-question-card">
            <div className="qbank-exam-question-meta">
              <span>Question ID {q.id}</span>
              <span>{q.subject || "Subject"} / {q.system || "System"}</span>
              {(() => { const si = seriesInfo(active.questions, active.current); return si ? <span className="qbank-exam-mark-chip" title="This question is part of a consecutive case series">Case {si.part}/{si.total}</span> : null; })()}
              {isMarked && <span className="qbank-exam-mark-chip"><Flag size={12} /> Marked</span>}
            </div>

            <section className="qbank-exam-stem">
              {q.stem_html ? (
                <div
                  className="qbank-exam-html"
                  onMouseMove={showMediaPreview}
                  onMouseLeave={() => setMediaPreview(null)}
                  onClick={openExamStemMedia}
                  dangerouslySetInnerHTML={{ __html: qbankExamStemHtml(q.stem_html, backend, active.db) }}
                />
              ) : (
                <p
                  onClick={openExamStemMedia}
                  dangerouslySetInnerHTML={{ __html: qbankExamPlainStemHtml(q.stem) }}
                />
              )}
              {!!q.media.length && (
                <div className="qbank-exam-media-grid">
                  {q.media.map(m => (
                    <figure key={m.name}>
                      {/\.(mp3|wav|m4a)$/i.test(m.name) ? (
                        <audio controls src={`${backend}${m.url}?db=${active.db}`} />
                      ) : /\.(mp4|webm)$/i.test(m.name) ? (
                        <video controls src={`${backend}${m.url}?db=${active.db}`} />
                      ) : (
                        <img
                          src={`${backend}${m.url}?db=${active.db}`}
                          alt={m.name}
                          onClick={() => {
                            setMediaViewer(`${backend}${m.url}?db=${active.db}`);
                            setMediaZoom(1);
                          }}
                        />
                      )}
                      <figcaption>{m.name}</figcaption>
                    </figure>
                  ))}
                </div>
              )}
            </section>

            <section className="qbank-exam-choices" aria-label="Answer choices">
              {q.choices.map((choice, i) => {
                const choiceHtml = q.choices_html?.[i];
                const isSelected = selected === i;
                const isEliminated = Boolean(eliminatedForCurrent[i]);
                return (
                  <div
                    key={`${q.id}-exam-${i}`}
                    className={`qbank-exam-choice ${isSelected ? "is-selected" : ""} ${isEliminated ? "is-eliminated" : ""}`}
                    role="button"
                    tabIndex={0}
                    onClick={() => chooseExamAnswer(i)}
                    onContextMenu={event => {
                      event.preventDefault();
                      toggleExamElimination(i);
                    }}
                    onKeyDown={event => {
                      if (!examReview && (event.key === "Enter" || event.key === " ")) {
                        event.preventDefault();
                        chooseExamAnswer(i);
                      }
                    }}
                    title="Left click to answer. Right click to strike out."
                  >
                    <span className="qbank-exam-radio">{isSelected && <Check size={13} />}</span>
                    <span className="qbank-exam-letter">{letters[i]}</span>
                    {choiceHtml ? (
                      <span className="qbank-exam-choice-content" dangerouslySetInnerHTML={{ __html: qbankExamHtml(choiceHtml, backend, active.db) }} />
                    ) : (
                      <span className="qbank-exam-choice-content">{choice || "Unavailable answer choice"}</span>
                    )}
                  </div>
                );
              })}
            </section>

          </main>

          <aside className={`qbank-exam-drawer ${examDrawerOpen ? "is-open" : "is-closed"}`} aria-hidden={!examDrawerOpen}>
              <div className="qbank-exam-drawer-header">
                <strong>{examDrawerMode === "labs" ? "Lab Values" : "Notes"}</strong>
                <button className="qbank-exam-icon-button" onClick={() => { setExamLabsOpen(false); setExamNotesOpen(false); }} title="Close"><X size={16} /></button>
              </div>
              {examDrawerMode === "labs" && (
                <>
                  <div className="qbank-exam-lab-controls">
                    <input
                      type="search"
                      placeholder="Search"
                      aria-label="Search lab values"
                      value={examLabSearch}
                      onChange={event => setExamLabSearch(event.target.value)}
                    />
                    <label>
                      <input
                        type="checkbox"
                        checked={examLabShowSi}
                        onChange={event => setExamLabShowSi(event.target.checked)}
                      />
                      SI Reference Intervals
                    </label>
                  </div>
                  <div className="qbank-exam-lab-tabs" aria-label="Lab value sections">
                    {EXAM_LAB_TABS.map(tab => (
                      <button
                        key={tab.id}
                        className={tab.id === examLabTab ? "is-active" : ""}
                        onClick={() => setExamLabTab(tab.id)}
                      >
                        {tab.label}
                      </button>
                    ))}
                  </div>
                  <div className="qbank-exam-labs">
                    <div key={`${activeExamLabTab.id}-${examLabShowSi ? "si" : "conventional"}`} className={`qbank-exam-lab-table ${examLabShowSi ? "is-si" : ""}`}>
                      <div className="qbank-exam-lab-head">
                        <span>{activeExamLabTab.heading}</span>
                        <span>Reference Range</span>
                        {examLabShowSi && <span>SI Reference</span>}
                      </div>
                      {visibleExamLabRows.map((value, index) => {
                        if (value.kind === "section") {
                          return (
                            <div key={`${activeExamLabTab.id}-section-${value.name}-${index}`} className="qbank-exam-lab-section-row">
                              <strong>{value.name}</strong>
                              <span />
                              {examLabShowSi && <span />}
                            </div>
                          );
                        }
                        return (
                          <div
                            key={`${activeExamLabTab.id}-${value.name}-${index}`}
                            className={`qbank-exam-lab-row ${value.indent ? "is-indented" : ""}`}
                          >
                            <strong>{value.name}</strong>
                            <span>{value.conventional}</span>
                            {examLabShowSi && <span>{value.si}</span>}
                          </div>
                        );
                      })}
                      {!visibleExamLabRows.length && (
                        <div className="qbank-exam-lab-empty">No lab values match “{examLabSearch.trim()}”.</div>
                      )}
                    </div>
                  </div>
                </>
              )}
              {examDrawerMode === "notes" && (
                <textarea
                  className="qbank-exam-notes"
                  value={currentNotes}
                  onChange={e => {
                    const value = e.target.value;
                    updateSession(s => ({ ...s, notes: { ...(s.notes || {}), [s.current]: value } }));
                  }}
                  placeholder="Scratch notes for this block..."
                />
              )}
          </aside>
        </div>

        <footer className="qbank-exam-footer">
          <div className={`qbank-exam-time-panel ${isLowTime && !examReview ? "is-low" : ""}`}>
            <span>Block Time Remaining:</span><strong>{examReview ? "Review" : formatExamTime(remaining)}</strong>
          </div>
          <div className="qbank-exam-footer-actions">
            {!examReview && (
              <button className="qbank-exam-pause-footer" onClick={() => updateSession(s => withExamTimerState(s, { examPaused: true, examLocked: false }))} aria-label="Pause block" title="Pause block">
                <Pause size={23} />
              </button>
            )}
            {!examReview && (
              <button className="qbank-exam-lock-footer" onClick={() => updateSession(s => withExamTimerState(s, { examPaused: false, examLocked: true }))} aria-label="Lock exam" title="Lock exam">
                <Lock size={23} />
              </button>
            )}
          </div>
          {!examReview && (
            <button className="qbank-exam-end-footer" onClick={confirmEndBlock} aria-label="End block" title="End block">
              <X size={26} />
            </button>
          )}
        </footer>

        {examCalculatorOpen && (
          <div className="qbank-exam-calculator">
            <div className="qbank-exam-calc-display">{calcExpression}</div>
            <div className="qbank-exam-calc-grid">
              {["M+", "MR", "MC", "C", "±", "√x", "1/x", "/", "7", "8", "9", "*", "4", "5", "6", "-", "1", "2", "3", "+", "0", ".", "="].map(token => (
                <button key={token} onClick={() => appendCalculatorToken(token)} className={token === "=" ? "is-equals" : ""}>{token}</button>
              ))}
            </div>
          </div>
        )}

        {(examPaused || examLocked) && (
          <div className="qbank-exam-shield">
            <section>
              {examPaused ? <Pause size={34} /> : <Lock size={34} />}
              <h2>{examPaused ? "Block Paused" : "Exam Locked"}</h2>
              <p>{examPaused ? "The block timer is paused. Resume when ready." : "Question content is hidden. The block timer continues to run."}</p>
              <div className="qbank-exam-shield-time">{formatExamTime(remaining)}</div>
              <div className="qbank-exam-pause-actions">
                <button className="qbank-exam-footer-button qbank-exam-proceed" onClick={() => updateSession(s => withExamTimerState(s, { examPaused: false, examLocked: false }))}>
                  {examPaused ? "Resume Block" : "Return to Exam"}
                </button>
                {examPaused && (
                  <button className="qbank-exam-footer-button" onClick={() => {
                    updateSession(s => withExamTimerState(s, { mode: "tutor", timeRemainingSec: remaining, examPaused: false, examLocked: false }));
                  }}>
                    Enter Tutor Mode
                  </button>
                )}
                {examPaused && (
                  <button className="qbank-exam-footer-button" onClick={() => {
                    updateSession(s => withExamTimerState(s, { examPaused: true, examLocked: false }));
                    setMode("home");
                  }}>
                    Exit To Q-Bank Home
                  </button>
                )}
              </div>
            </section>
          </div>
        )}

        {mediaPreview && (
          <div style={{ position: "fixed", zIndex: 80, left: Math.min(mediaPreview.x + 18, window.innerWidth - 360), top: Math.min(mediaPreview.y + 18, window.innerHeight - 280), pointerEvents: "none", background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 8, boxShadow: "var(--shadow-lg)", padding: 6 }}>
            <img src={mediaPreview.src} alt="" style={{ display: "block", maxWidth: 340, maxHeight: 260, objectFit: "contain" }} />
          </div>
        )}
        {mediaViewer && (
          <div onClick={() => setMediaViewer(null)} style={{ position: "fixed", inset: 0, zIndex: 90, background: "rgba(15,23,42,.72)", display: "flex", alignItems: "center", justifyContent: "center", padding: 24 }}>
            <div style={{ position: "fixed", top: 18, right: 18, display: "flex", gap: 8, zIndex: 1 }}>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(z => Math.max(0.6, +(z - 0.2).toFixed(2))); }} style={{ background: "var(--bg-card)" }} title="Zoom out"><ZoomOut size={16} /></button>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(1); }} style={{ background: "var(--bg-card)" }} title="Reset zoom"><RotateCcw size={16} /></button>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(z => Math.min(3, +(z + 0.2).toFixed(2))); }} style={{ background: "var(--bg-card)" }} title="Zoom in"><ZoomIn size={16} /></button>
              <button className="btn-ghost" onClick={() => setMediaViewer(null)} style={{ background: "var(--bg-card)" }}><X size={16} /> Close</button>
            </div>
            {/\.(mp4|webm)(\?|$)/i.test(mediaViewer) ? (
              <video controls autoPlay src={mediaViewer} style={{ maxWidth: "96vw", maxHeight: "90vh", background: "#000" }} onClick={e => e.stopPropagation()} />
            ) : /\.(mp3|wav|m4a)(\?|$)/i.test(mediaViewer) ? (
              <audio controls autoPlay src={mediaViewer} style={{ width: "min(680px, 90vw)" }} onClick={e => e.stopPropagation()} />
            ) : (
              <img src={mediaViewer} alt="" style={{ maxWidth: "96vw", maxHeight: "90vh", objectFit: "contain", background: "#fff", borderRadius: 8, transform: `scale(${mediaZoom})`, transformOrigin: "center", transition: "transform .14s ease" }} onClick={e => e.stopPropagation()} />
            )}
          </div>
        )}
      </div>
    );
  }

  if (mode === "quiz" && active && q) {
    const selected = active.answers[active.current];
    const canShowTutorExplanation = active.mode === "tutor";
    const showAnswer = canShowTutorExplanation && answered;
    const explanationPending = canShowTutorExplanation && shouldPersistExplanationHtml(active, active.current) && !q.explanation_html;
    const itemPeerPercent = percentCorrectFor(q);
    const itemCredit = selected === undefined ? null : questionWeightedCredit(q, selected);
    const preservedExamRemaining = active.timeRemainingSec ?? active.examTimeRemainingSec ?? loadExamTimerSnapshot(active.id);
    return (
      <div ref={qbankGestureRef} className="qbank-tutor-shell touch-gesture-surface" style={shell}>
        <div style={{ ...row, padding: "12px 18px", background: "var(--bg-card)", borderBottom: "1px solid var(--border)", justifyContent: "space-between" }}>
          <div style={row}>
            <button className="btn-ghost" onClick={() => setMode("home")} title="Back"><ChevronLeft size={16} /></button>
            <div>
              <div style={{ fontSize: 13, fontWeight: 700 }}>
                {DB_LABELS[active.db]} / Question {active.current + 1} of {active.questions.length}
                {(() => { const si = seriesInfo(active.questions, active.current); return si ? <span style={{ marginLeft: 8, fontSize: 11, fontWeight: 600, color: "var(--accent)", background: "var(--accent-bg, #eff6ff)", borderRadius: 4, padding: "1px 6px" }}>Case {si.part}/{si.total}</span> : null; })()}
              </div>
              <div style={{ fontSize: 11, color: "var(--text-muted)" }}>{q.subject} / {q.system}</div>
            </div>
          </div>
          <div style={row}>
            {active.mode === "tutor" ? (
              <button
                className="tag tag-blue qbank-mode-chip-button"
                onClick={() => {
                  updateSession(s => withExamTimerState(s, {
                    mode: "exam",
                    timeRemainingSec: preservedExamRemaining,
                    examPaused: false,
                    examLocked: false,
                  }));
                  setExamLabsOpen(false);
                  setExamNotesOpen(false);
                  setExamCalculatorOpen(false);
                  setExamNavigatorOpen(true);
                  setExamPaused(false);
                  setExamLocked(false);
                  setExamStatusOpen(false);
                }}
                title="Enter exam mode"
              >
                Tutor
              </button>
            ) : (
              <span className="tag tag-blue">Exam</span>
            )}
            <span className="tag tag-gray">{score}/{Object.keys(active.answers).length}</span>
            <button
              className="btn-ghost qbank-mobile-tools-button"
              onClick={() => setToolOpen(true)}
              title="Open study tools"
            >
              <PanelRightOpen size={14} /> Tools
            </button>
            <button className="btn-ghost" onClick={() => setShowNavigator(v => !v)} title="Question navigator">
              <ListFilter size={14} /> {active.current + 1}/{active.questions.length}
            </button>
          </div>
        </div>

        <div style={{ height: 6, background: "#e8eef8" }}>
          <div style={{ height: "100%", width: `${((active.current + 1) / active.questions.length) * 100}%`, background: "var(--accent)" }} />
        </div>

        {showNavigator && (
          <div className="card qbank-tutor-navigator-popover" style={{ position: "fixed", zIndex: 30, right: 18, top: 62, width: 306, padding: 14, boxShadow: "var(--shadow-lg)" }}>
            <div style={{ ...row, justifyContent: "space-between", marginBottom: 10 }}>
              <span style={{ fontSize: 12, color: "var(--text-muted)" }}>Navigator</span>
              <button className="btn-ghost" onClick={() => setShowNavigator(false)} title="Close" style={{ padding: 4 }}><X size={14} /></button>
            </div>
            <div style={{ display: "grid", gridTemplateColumns: "repeat(5, 1fr)", gap: 6 }}>
              {active.questions.map((item, i) => {
                const done = active.answers[i] !== undefined;
                const good = done && active.answers[i] === item.correct - 1;
                return (
                  <button key={item.id} onClick={() => { updateSession(s => ({ ...s, current: i })); setShowNavigator(false); }} title={`Question ${i + 1}`} style={{ height: 38, borderRadius: 6, border: "1px solid var(--border)", background: i === active.current ? "var(--accent)" : done ? (good ? "var(--green)" : "var(--red)") : "#fff", color: i === active.current || done ? "#fff" : "var(--text-secondary)", fontWeight: 700, cursor: "pointer" }}>{i + 1}</button>
                );
              })}
            </div>
          </div>
        )}

        <div style={page}>
          <div className={`qbank-tutor-layout ${toolOpen ? "has-tool" : "is-rail"}`} style={{ width: "100%", maxWidth: "none", display: "grid", gridTemplateColumns: toolOpen ? `minmax(520px, 1fr) ${toolWidth}px` : "minmax(0, 1fr) 48px", gap: 14 }}>
            <main>
              <div style={{ ...row, flexWrap: "wrap", marginBottom: 12 }}>
                <span className="tag tag-amber">QID {q.id}</span>
                {q.tags.slice(0, 4).map(t => (
                  <button
                    key={t}
                    className="tag tag-blue"
                    onClick={() => {
                      setTag(t);
                      setQuery(t);
                      void loadBrowse({ query: t, tag: t });
                    }}
                    title={`Use tag: ${t}`}
                    style={{ cursor: "pointer" }}
                  >
                    {t}
                  </button>
                ))}
                {q.quality && !q.quality.valid && <span className="tag tag-red"><AlertTriangle size={10} /> Data issue</span>}
              </div>

              <section className="card" style={{ padding: 22, marginBottom: 14 }}>
                {q.stem_html ? (
                  <ReferenceLayer
                    className="qbank-rich-html qbank-question-html"
                    html={qbankStemHtml(q.stem_html, backend, active.db, q.media.length > 0)}
                    onOpenMatch={openHoverMatchInPanel}
                    db={active.db}
                  />
                ) : (
                  <div style={{ fontSize: 18, lineHeight: 1.75, color: "var(--text-primary)" }}>{q.stem || "Question stem unavailable."}</div>
                )}
                {!!q.media.length && (
                  <div style={{ marginTop: 18, display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(220px, 1fr))", gap: 12 }}>
                    {q.media.map(m => (
                      <figure key={m.name} style={{ border: "1px solid var(--border)", borderRadius: 8, background: "var(--bg-card)", padding: 8 }}>
                        {/\.(mp3|wav|m4a)$/i.test(m.name) ? (
                          <audio controls src={`${backend}${m.url}?db=${active.db}`} style={{ width: "100%" }} />
                        ) : /\.(mp4|webm)$/i.test(m.name) ? (
                          <video controls src={`${backend}${m.url}?db=${active.db}`} style={{ width: "100%", maxHeight: 360, display: "block" }} />
                        ) : (
                          <img src={`${backend}${m.url}?db=${active.db}`} alt={m.name} style={{ width: "100%", maxHeight: 360, objectFit: "contain", display: "block" }} />
                        )}
                        <figcaption style={{ marginTop: 6, color: "var(--text-muted)", fontSize: 11 }}><ImageIcon size={11} /> {m.name}</figcaption>
                      </figure>
                    ))}
                  </div>
                )}
              </section>

              <div style={{ display: "grid", gap: 10, marginBottom: 14 }}>
                {q.choices.map((choice, i) => {
                  const choiceHtml = q.choices_html?.[i];
                  const isSelected = selected === i;
                  const isCorrect = q.correct - 1 === i;
                  const marked = showAnswer || (canShowTutorExplanation && active.completedAt);
                  const border = marked && isCorrect ? "var(--green)" : marked && isSelected ? "var(--red)" : isSelected ? "var(--accent)" : "var(--border)";
                  const bg = marked && isCorrect ? "rgba(16,185,129,.16)" : marked && isSelected ? "rgba(239,68,68,.16)" : isSelected ? "rgba(14,165,233,.14)" : "var(--bg-card)";
                  return (
                    <button
                      key={`${q.id}-${i}`}
                      onClick={() => {
                        if (answered) return;
                        updateSession(s => {
                          const now = new Date().toISOString();
                          const question = s.questions[s.current];
                          const remainingSec = s.timeRemainingSec ?? s.examTimeRemainingSec;
                          const answerMeta: AnswerMeta = {
                            qid: question.id,
                            questionIndex: s.current,
                            choiceIndex: i,
                            correctIndex: question.correct - 1,
                            answeredAt: now,
                            elapsedSec: sessionElapsedSec(s, now),
                            remainingSec,
                            mode: s.mode,
                          };
                          return appendSessionActivity({
                            ...s,
                            answers: { ...s.answers, [s.current]: i },
                            revealed: s.mode === "tutor" ? { ...s.revealed, [s.current]: true } : s.revealed,
                            answerMeta: { ...(s.answerMeta || {}), [s.current]: answerMeta },
                          }, {
                            event: "answer",
                            qid: question.id,
                            questionIndex: s.current,
                            answeredChoice: i,
                            correctChoice: question.correct - 1,
                            elapsedSec: answerMeta.elapsedSec,
                            remainingSec,
                            createdAt: now,
                          });
                        });
                      }}
                      className="qbank-tutor-choice"
                      style={{ minHeight: 58, padding: "14px 16px", borderRadius: 8, border: `1px solid ${border}`, background: bg, color: "var(--text-primary)", display: "flex", gap: 12, alignItems: "center", textAlign: "left", cursor: answered ? "default" : "pointer" }}
                    >
                      <span style={{ width: 30, height: 30, borderRadius: 999, display: "inline-flex", alignItems: "center", justifyContent: "center", background: marked || isSelected ? border : "var(--bg-subtle)", border: `1px solid ${border}`, color: marked && (isCorrect || isSelected) ? "#fff" : "var(--text-secondary)", fontWeight: 800, flexShrink: 0 }}>
                        {marked && isCorrect ? <Check size={15} /> : marked && isSelected ? <X size={15} /> : letters[i]}
                      </span>
                      {choiceHtml ? (
                        <ReferenceLayer
                          as="span"
                          className="qbank-rich-html qbank-choice-html"
                          html={qbankHtml(choiceHtml, backend, active.db)}
                          onOpenMatch={openHoverMatchInPanel}
                          db={active.db}
                        />
                      ) : (
                        <span style={{ fontSize: 16, lineHeight: 1.45, color: choice ? "var(--text-primary)" : "var(--red-dim)" }}>{choice || "Unavailable answer choice"}</span>
                      )}
                    </button>
                  );
                })}
              </div>

              {canShowTutorExplanation && (active.revealed[active.current] || active.completedAt) && (
                <div className="animate-slide-up" style={{ marginBottom: 16 }}>
                  <div className={`qbank-feedback-banner ${selected === q.correct - 1 ? "is-correct" : "is-incorrect"}`}>
                    <div className="qbank-feedback-result">
                      {selected === q.correct - 1 ? (
                        <><strong>Correct.</strong> You selected {letters[q.correct - 1]}</>
                      ) : (
                        <><strong>Incorrect.</strong> Correct answer is <b>{letters[q.correct - 1]}</b></>
                      )}
                    </div>
                    <div className="qbank-feedback-metrics">
                      <span><b>{itemPeerPercent}%</b> answered correctly</span>
                      <span><b>{itemCredit != null && itemCredit > 0 ? "+" : ""}{itemCredit?.toFixed(2)}</b> weighted credit</span>
                      <span><b>{itemPeerPercent < 50 ? "Hard" : itemPeerPercent > 75 ? "High-yield miss risk" : "Moderate"}</b> peer difficulty</span>
                    </div>
                  </div>
                  <section className="card" style={{ padding: 18, borderColor: "rgba(14,165,233,.35)" }}>
                  <div style={{ ...row, marginBottom: 10, color: "var(--accent-strong)", fontWeight: 800 }}><BookOpen size={16} /> Explanation</div>
                  {q.explanation_html ? (
                    <ReferenceLayer
                      className="qbank-rich-html qbank-explanation-html"
                      onMouseMove={showMediaPreview}
                      onMouseLeave={() => setMediaPreview(null)}
                      onClick={openInlineMedia}
                      html={qbankHtml(q.explanation_html, backend, active.db)}
                      onOpenMatch={openHoverMatchInPanel}
                      db={active.db}
                    />
                  ) : q.explanation ? (
                    <>
                      {explanationPending && (
                        <div style={{ fontSize: 12, color: "var(--text-muted)", marginBottom: 8 }}>
                          Loading formatted references...
                        </div>
                      )}
                      <p style={{ fontSize: 15, lineHeight: 1.75, color: "var(--text-secondary)" }}>{q.explanation}</p>
                    </>
                  ) : explanationPending ? (
                    <p style={{ fontSize: 15, lineHeight: 1.75, color: "var(--text-secondary)" }}>Loading formatted explanation...</p>
                  ) : (
                    <p style={{ fontSize: 15, lineHeight: 1.75, color: "var(--text-secondary)" }}>{q.explanation}</p>
                  )}
                  {!!q.explanation_media?.length && (
                    <div style={{ marginTop: 18, display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(220px, 1fr))", gap: 12 }}>
                      {q.explanation_media.map(m => (
                        <figure key={m.name} style={{ border: "1px solid var(--border)", borderRadius: 8, background: "var(--bg-card)", padding: 8 }}>
                          {/\.(mp3|wav|m4a)$/i.test(m.name) ? (
                            <audio controls src={`${backend}${m.url}?db=${active.db}`} style={{ width: "100%" }} />
                          ) : /\.(mp4|webm)$/i.test(m.name) ? (
                            <video controls src={`${backend}${m.url}?db=${active.db}`} style={{ width: "100%", maxHeight: 360, display: "block" }} />
                          ) : (
                            <img src={`${backend}${m.url}?db=${active.db}`} alt={m.name} style={{ width: "100%", maxHeight: 360, objectFit: "contain", display: "block" }} />
                          )}
                          <figcaption style={{ marginTop: 6, color: "var(--text-muted)", fontSize: 11 }}><ImageIcon size={11} /> {m.name}</figcaption>
                        </figure>
                      ))}
                    </div>
                  )}
                  </section>
                </div>
              )}

              <div style={{ ...row, flexWrap: "wrap" }}>
                <button className="btn-ghost" onClick={() => updateSession(s => ({ ...s, current: Math.max(0, s.current - 1) }))} disabled={active.current === 0}><ChevronLeft size={14} /> Previous</button>
                {canShowTutorExplanation && answered && !active.revealed[active.current] && <button className="btn-ghost" onClick={() => updateSession(s => {
                  const question = s.questions[s.current];
                  return appendSessionActivity(
                    { ...s, revealed: { ...s.revealed, [s.current]: true } },
                    {
                      event: "reveal",
                      qid: question.id,
                      questionIndex: s.current,
                      elapsedSec: sessionElapsedSec(s),
                      remainingSec: s.timeRemainingSec ?? s.examTimeRemainingSec,
                      createdAt: new Date().toISOString(),
                    }
                  );
                })}>Show Explanation</button>}
                {active.current < active.questions.length - 1 ? (
                  <button className="btn-primary" disabled={!answered && active.mode === "exam"} onClick={() => updateSession(s => ({ ...s, current: Math.min(s.questions.length - 1, s.current + 1) }))}>Next <ChevronRight size={14} /></button>
                ) : (
                  <button className="btn-primary" onClick={() => finishSession(active)}><Check size={14} /> Finish</button>
                )}
                <button className="btn-ghost" style={{ marginLeft: "auto" }} onClick={() => setMode("home")}><History size={14} /> Save & Exit</button>
              </div>
            </main>
            <aside className={`qbank-tool-shell ${toolTab === "article" ? "qbank-tool-shell-article" : ""}`}>
              {toolOpen ? (
                <>
                  <div className="qbank-tool-resizer" onPointerDown={resizeTool} title="Drag to resize sidebar">
                    <GripVertical size={16} />
                  </div>
                  <div className="qbank-tool-header">
                    <button className="btn-ghost" onClick={() => setToolOpen(false)} title="Collapse panel" style={{ padding: 6 }}><PanelRightOpen size={15} /></button>
                    <button className={toolTab === "search" ? "btn-primary" : "btn-ghost"} onClick={() => setToolTab("search")} title="Search selected text"><Search size={14} /></button>
                    <button className={toolTab === "labs" ? "btn-primary" : "btn-ghost"} onClick={() => setToolTab("labs")} title="Lab values"><FlaskConical size={14} /></button>
                    <button className={toolTab === "images" ? "btn-primary" : "btn-ghost"} onClick={() => setToolTab("images")} title="Question media"><Images size={14} /></button>
                    <button className={toolTab === "article" ? "btn-primary" : "btn-ghost"} onClick={() => setToolTab("article")} title="Article viewer"><BookOpen size={14} /></button>
                  </div>
                  {toolTab !== "article" && (
                    <>
                      <div className="qbank-tool-actions">
                        <button className="btn-ghost" onClick={() => applyHighlight()} disabled={!selectedText}><Highlighter size={14} /> Highlight</button>
                        <button className="btn-ghost" onClick={() => runToolSearch()} disabled={!searchTerm && !selectedText}><Search size={14} /> Search</button>
                      </div>
                      {selectedText && <div className="qbank-selection-chip">Selected: {selectedText}</div>}
                    </>
                  )}
                  <div className={`qbank-tool-body ${toolTab === "article" ? "qbank-tool-body-article" : ""}`}>
                    {toolTab === "search" && (
                      <div>
                        <div style={{ display: "flex", gap: 8, marginBottom: 10 }}>
                          <input value={searchTerm} onChange={e => setSearchTerm(e.target.value)} onKeyDown={e => { if (e.key === "Enter") void runToolSearch(); }} placeholder="Search MedOS..." style={{ flex: 1 }} />
                          <button className="btn-primary" onClick={() => runToolSearch()} disabled={toolLoading}>{toolLoading ? <span className="loader" style={{ width: 14, height: 14 }} /> : <Search size={14} />}</button>
                        </div>
                        <div className="qbank-tool-results">
                          {toolResults.map(hit => (
                            <button key={`${hit.scope}-${hit.kind}-${hit.id}`} onClick={() => openResultInPanel(hit)} className="qbank-tool-result">
                              <span className="qbank-tool-result-kind">{hit.scope.toUpperCase()}</span>
                              <strong>{hit.title}</strong>
                              <span className="qbank-tool-result-subtitle">{hit.kind}{hit.subtitle ? ` / ${hit.subtitle}` : ""}</span>
                              <span className="qbank-tool-result-action">Open in sidebar</span>
                            </button>
                          ))}
                          {!toolResults.length && <p style={{ color: "var(--text-muted)", fontSize: 13 }}>Select text like “Pertussis”, then search to read MedOS results here.</p>}
                        </div>
                      </div>
                    )}
                    {toolTab === "labs" && (
                      <div className="qbank-lab-groups">
                        {LAB_GROUPS.map(group => (
                          <div key={group.title} className="qbank-lab-group">
                            <button
                              className="qbank-lab-group-header"
                              onClick={() => setOpenLabGroups(prev => ({ ...prev, [group.title]: !prev[group.title] }))}
                            >
                              <span>
                                <strong>{group.title}</strong>
                                <em>{group.subtitle}</em>
                              </span>
                              <ChevronRight className={openLabGroups[group.title] ? "qbank-lab-chevron-open" : ""} size={16} />
                            </button>
                            {openLabGroups[group.title] && (
                              <div className="qbank-lab-table">
                                <div className="qbank-lab-table-head"><span>Test</span><span>Reference range</span><span>SI</span></div>
                                {group.values.map(value => (
                                  <div key={`${group.title}-${value.name}`} className="qbank-lab-row">
                                    <strong>{value.name}</strong><span>{value.conventional}</span><em>{value.si}</em>
                                  </div>
                                ))}
                              </div>
                            )}
                          </div>
                        ))}
                      </div>
                    )}
                    {toolTab === "images" && (
                      <div style={{ display: "grid", gap: 10 }}>
                        {qMediaLinks.map(item => (
                          <button key={item.src} className="qbank-media-tile" onClick={() => { setMediaViewer(item.src); setMediaZoom(1); }}>
                            {/\.(mp3|wav|m4a)(\?|$)/i.test(item.src) ? <audio controls src={item.src} /> : /\.(mp4|webm)(\?|$)/i.test(item.src) ? <video src={item.src} /> : <img src={item.src} alt={item.label} />}
                            <span>{item.label}</span>
                          </button>
                        ))}
                        {!qMediaLinks.length && <p style={{ color: "var(--text-muted)", fontSize: 13 }}>No visible media for this stage of the question.</p>}
                      </div>
                    )}
                    {toolTab === "article" && (
                      articleFrame ? (
                        <div className="qbank-article-panel">
                          <div className="qbank-article-panel-header">
                            <span className={`qbank-article-source is-${articleFrame.source}`}>
                              {articleFrame.source === "amboss" ? "AMBOSS" : articleFrame.source === "utd" ? "UTD" : "ARTICLE"}
                            </span>
                            <strong>{articleFrame.title}</strong>
                            <button className="btn-ghost qbank-article-go" onClick={() => window.open(articleFrame.nativeUrl, "_blank", "noopener,noreferrer")} title="Go to native reader"><ExternalLink size={13} /><span>Go</span></button>
                          </div>
                          <iframe src={articleFrame.url} title={articleFrame.title} />
                        </div>
                      ) : <p style={{ color: "var(--text-muted)", fontSize: 13 }}>Open a search result to read it here.</p>
                    )}
                  </div>
                </>
              ) : (
                <div className="qbank-tool-rail">
                  <button className="btn-primary" onClick={() => setToolOpen(true)} title="Open tools"><PanelRightOpen size={16} /></button>
                  <button className="btn-ghost" onClick={() => { setToolOpen(true); setToolTab("search"); }} title="Search"><Search size={15} /></button>
                  <button className="btn-ghost" onClick={() => { setToolOpen(true); setToolTab("labs"); }} title="Labs"><FlaskConical size={15} /></button>
                  <button className="btn-ghost" onClick={() => { setToolOpen(true); setToolTab("images"); }} title="Images"><Images size={15} /></button>
                </div>
              )}
            </aside>
          </div>
        </div>
        {mediaPreview && (
          <div style={{ position: "fixed", zIndex: 40, left: Math.min(mediaPreview.x + 18, window.innerWidth - 360), top: Math.min(mediaPreview.y + 18, window.innerHeight - 280), pointerEvents: "none", background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 8, boxShadow: "var(--shadow-lg)", padding: 6 }}>
            <img src={mediaPreview.src} alt="" style={{ display: "block", maxWidth: 340, maxHeight: 260, objectFit: "contain" }} />
          </div>
        )}
        {mediaViewer && (
          <div onClick={() => setMediaViewer(null)} style={{ position: "fixed", inset: 0, zIndex: 50, background: "rgba(15,23,42,.72)", display: "flex", alignItems: "center", justifyContent: "center", padding: 24 }}>
            <div style={{ position: "fixed", top: 18, right: 18, display: "flex", gap: 8, zIndex: 1 }}>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(z => Math.max(0.6, +(z - 0.2).toFixed(2))); }} style={{ background: "var(--bg-card)" }} title="Zoom out"><ZoomOut size={16} /></button>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(1); }} style={{ background: "var(--bg-card)" }} title="Reset zoom"><RotateCcw size={16} /></button>
              <button className="btn-ghost" onClick={e => { e.stopPropagation(); setMediaZoom(z => Math.min(3, +(z + 0.2).toFixed(2))); }} style={{ background: "var(--bg-card)" }} title="Zoom in"><ZoomIn size={16} /></button>
              <button className="btn-ghost" onClick={() => setMediaViewer(null)} style={{ background: "var(--bg-card)" }}><X size={16} /> Close</button>
            </div>
            {/\.(mp4|webm)(\?|$)/i.test(mediaViewer) ? (
              <video controls autoPlay src={mediaViewer} style={{ maxWidth: "96vw", maxHeight: "90vh", background: "#000" }} onClick={e => e.stopPropagation()} />
            ) : /\.(mp3|wav|m4a)(\?|$)/i.test(mediaViewer) ? (
              <audio controls autoPlay src={mediaViewer} style={{ width: "min(680px, 90vw)" }} onClick={e => e.stopPropagation()} />
            ) : (
              <img src={mediaViewer} alt="" style={{ maxWidth: "96vw", maxHeight: "90vh", objectFit: "contain", background: "#fff", borderRadius: 8, transform: `scale(${mediaZoom})`, transformOrigin: "center", transition: "transform .14s ease" }} onClick={e => e.stopPropagation()} />
            )}
          </div>
        )}
      </div>
    );
  }

  if (mode === "results" && active) {
    const resultPct = pct(active);
    const weighted = weightedPerformance(active);
    return (
      <div style={shell}>
        <div style={{ ...page, display: "flex", justifyContent: "center", alignItems: "flex-start" }}>
          <section className="qbank-results-card">
            <BarChart3 size={44} color={weighted.normalized >= 70 ? "var(--green)" : "var(--amber)"} style={{ margin: "0 auto 12px" }} />
            <h2 style={{ fontSize: 24, marginBottom: 6 }}>Test Complete</h2>
            <p style={{ color: "var(--text-muted)", marginBottom: 18 }}>{score} of {active.questions.length} correct / raw {resultPct}%</p>
            <div className="qbank-results-score" style={{ "--score": String(weighted.normalized) } as React.CSSProperties}>{weighted.normalized}<span>difficulty-adjusted</span></div>
            <div style={{ height: 10, background: "#e8eef8", borderRadius: 999, overflow: "hidden", marginBottom: 20 }}><div style={{ height: "100%", width: `${weighted.normalized}%`, background: weighted.normalized >= 70 ? "var(--green)" : weighted.normalized >= 50 ? "var(--amber)" : "var(--red)" }} /></div>
            <div className="qbank-results-grid">
              <span><b>{weighted.raw}</b> weighted points</span>
              <span><b>{weighted.hardCorrect}</b> hard wins</span>
              <span><b>{weighted.easyMiss}</b> easy misses</span>
              <span><b>{weighted.unanswered}</b> omitted</span>
            </div>
            <p className="qbank-results-note">Scoring weights each item by peer performance: correct hard questions earn more credit, while missing questions most users answered correctly costs more.</p>
            <div style={{ ...row, justifyContent: "center" }}>
              <button className="btn-primary" onClick={() => { setMode("quiz"); updateSession(s => ({ ...s, current: 0 })); }}><BookOpen size={14} /> Review</button>
              <button className="btn-ghost" onClick={() => setMode("home")}><RotateCcw size={14} /> New Test</button>
            </div>
          </section>
        </div>
      </div>
    );
  }

  const homeStats = stats?.[db];
  const activeSessions = sessions.filter(s => !s.completedAt && s.db === db);
  const completedSessions = sessions.filter(s => s.completedAt && s.db === db);
  const usedCount = usedIdsByDb[db]?.length || 0;
  const cleanCount = homeStats?.valid_count || 0;
  const unusedCount = cleanCount ? Math.max(0, cleanCount - usedCount) : 0;
  const usedPercent = cleanCount ? clampNumber(Math.round((usedCount / cleanCount) * 100), 0, 100) : 0;
  const unusedLabel = homeStats ? unusedCount.toLocaleString() : "...";
  const cleanLabel = homeStats ? cleanCount.toLocaleString() : "...";
  const answeredTotal = completedSessions.reduce((sum, session) => sum + Object.keys(session.answers).length, 0);
  const correctTotal = completedSessions.reduce((sum, session) => (
    sum + Object.entries(session.answers).filter(([i, answer]) => session.questions[+i]?.correct - 1 === answer).length
  ), 0);
  const accuracy = answeredTotal ? Math.round((correctTotal / answeredTotal) * 100) : 0;
  const incorrectIds = Array.from(new Set(completedSessions.flatMap(session =>
    Object.entries(session.answers)
      .filter(([i, answer]) => session.questions[+i] && session.questions[+i].correct - 1 !== answer)
      .map(([i]) => session.questions[+i].id)
  )));
  const latestSession = [...activeSessions, ...completedSessions]
    .sort((a, b) => Date.parse(b.updatedAt || b.createdAt) - Date.parse(a.updatedAt || a.createdAt))[0];
  const markedCount = (markedIdsByDb[db] || []).length;

  return (
    <div style={shell}>
      <div className="qbank-home-header">
        <div className="qbank-home-title">
          <h1 style={{ fontSize: 18, fontWeight: 800 }}>Q-Bank Workstation</h1>
          <p style={{ fontSize: 12, color: "var(--text-muted)" }}>
            {homeStats ? `${homeStats.valid_count.toLocaleString()} clean questions / ${homeStats.count.toLocaleString()} total in ${DB_LABELS[db]}` : "Loading bank..."}
            {" · "}
            {memoryReady ? "saved in app memory" : "browser cache fallback"}
          </p>
        </div>
        <div className="qbank-home-controls">
          <div className="qbank-step-tabs">
            {DB_OPTIONS.map(item => (
              <button key={item} className={`qbank-step-button ${db === item ? "is-active" : ""}`} onClick={() => { setDb(item); setSubjectFilter(""); setSystemGroupFilter(""); setSystemFilter(""); setTag(""); }}>{DB_LABELS[item]}</button>
            ))}
          </div>
          <div className="qbank-progress-panel">
            <div>
              <Database size={15} />
              <span><strong>{unusedLabel}</strong> unused / {cleanLabel}</span>
            </div>
            <button onClick={resetCurrentQbankProgress} title={`Reset ${DB_LABELS[db]} progress`}>
              <RotateCcw size={13} /> Reset
            </button>
          </div>
        </div>
      </div>

      <div style={page}>
        <div className="qbank-home-grid">
          <section>
            <div className="qbank-builder-card qbank-builder-v2">
              <div className="qbank-builder-hero">
                <span className="qbank-builder-mark"><ListFilter size={18} /></span>
                <div>
                  <h2>Build a block</h2>
                  <p>{testMode === "exam" ? "NBME-style timed session, no explanations during the block." : "Tutor block with explanations and reference tools after each answer."}</p>
                </div>
                <div className="qbank-builder-hero-actions">
                  <span className={`qbank-builder-pill ${testMode === "exam" ? "is-exam" : ""}`}>{testMode === "exam" ? "Exam" : "Tutor"}</span>
                  <button className="qbank-hero-start" onClick={() => startSession()} disabled={loading}>
                    {loading ? <span className="loader" style={{ width: 13, height: 13 }} /> : <Play size={14} />} Start
                  </button>
                </div>
              </div>

              <label className="qbank-builder-searchbox">
                <span><Search size={16} /> Search focus</span>
                <input value={query} onChange={e => setQuery(e.target.value)} placeholder="diagnosis, drug, symptom, QID topic" />
              </label>

              <div className={`qbank-tracking-card ${trackPrepProgress ? "is-prep" : "is-practice"}`}>
                <div className="qbank-tracking-copy">
                  <span className="qbank-mini-label"><Database size={14} /> QID tracking</span>
                  <strong>{trackPrepProgress ? "Prep tracking" : "Practice only"}</strong>
                  <p>{trackPrepProgress ? "Random and filtered blocks use unused questions first, then log QIDs for long-term prep." : "Use the same Q-bank for learning or testing UI without logging QIDs or shrinking the unused pool."}</p>
                  <div className="qbank-used-meter" aria-hidden="true"><span style={{ width: `${usedPercent}%` }} /></div>
                </div>
                <div className="qbank-tracking-actions">
                  <button className={trackPrepProgress ? "is-active" : ""} onClick={() => setPrepProgressTracking(true)}>
                    Prep
                    <small>{homeStats ? `${unusedLabel} unused` : "Loading"}</small>
                  </button>
                  <button className={!trackPrepProgress ? "is-active" : ""} onClick={() => setPrepProgressTracking(false)}>
                    Practice
                    <small>No QID log</small>
                  </button>
                </div>
              </div>

              <div className="qbank-build-section">
                <div className="qbank-build-section-title">
                  <strong>Content scope</strong>
                  <em>Start broad, then narrow by system when needed.</em>
                </div>
                <div className="qbank-select-grid">
                  <label className="qbank-select-field">
                    <span>Subject</span>
                    <select value={subjectFilter} onChange={e => setSubjectFilter(e.target.value)}>
                      <option value="">All Subjects</option>
                      {subjects.map(s => <option key={s.id} value={s.id}>{s.name} ({s.count})</option>)}
                    </select>
                  </label>
                  <label className="qbank-select-field">
                    <span>System group</span>
                    <select value={systemGroupFilter} onChange={e => setSystemGroupFilter(e.target.value)}>
                      <option value="">All System Groups</option>
                      {systemGroups.map(s => <option key={s.name} value={s.name}>{s.name} ({s.count})</option>)}
                    </select>
                  </label>
                  <label className="qbank-select-field is-wide">
                    <span>Subsystem</span>
                    <select value={systemFilter} onChange={e => setSystemFilter(e.target.value)}>
                      <option value="">{systemGroupFilter ? `All ${systemGroupFilter}` : "All Subsystems"}</option>
                      {systems.map(s => <option key={s.id} value={s.id}>{s.name} ({s.count})</option>)}
                    </select>
                  </label>
                </div>
                <button
                  className={`qbank-marked-filter ${markedOnly ? "is-active" : ""}`}
                  onClick={() => setMarkedOnly(v => !v)}
                  type="button"
                >
                  <Flag size={15} />
                  <span><b>Marked questions only</b><em>{(markedIdsByDb[db] || []).length} saved for {DB_LABELS[db]}</em></span>
                </button>
              </div>

              <div className="qbank-build-section">
                <div className="qbank-build-section-title">
                  <strong>Block setup</strong>
                  <em>{batchSize} questions / {testMode === "exam" ? "60-minute countdown" : "self-paced review"}</em>
                </div>
                <div className="qbank-build-split">
                  <div>
                    <span className="qbank-mini-label">Length</span>
                    <div className="qbank-size-picker">
                      {[10, 20, 40, 60].map(n => <button key={n} className={batchSize === n ? "is-active" : ""} onClick={() => setBatchSize(n)}>{n}</button>)}
                    </div>
                  </div>
                  <div>
                    <span className="qbank-mini-label">Mode</span>
                    <div className="qbank-mode-cards">
                      <button className={testMode === "tutor" ? "is-active" : ""} onClick={() => setTestMode("tutor")}>
                        <Sparkles size={15} />
                        <span><b>Tutor</b><em>Explain as you go</em></span>
                      </button>
                      <button className={testMode === "exam" ? "is-active" : ""} onClick={() => setTestMode("exam")}>
                        <Clock3 size={15} />
                        <span><b>Exam</b><em>Timed WebFred feel</em></span>
                      </button>
                    </div>
                  </div>
                </div>
              </div>

              <div className="qbank-launch-row">
                <label className="qbank-select-field">
                  <span>Order</span>
                  <select value={sort} onChange={e => setSort(e.target.value as SortMode)}>
                    <option value="random">Random</option>
                    <option value="difficulty">Hardest first</option>
                    <option value="newest">Newest</option>
                    <option value="id">QID order</option>
                  </select>
                </label>
                <button className="qbank-browse-button" onClick={() => loadBrowse()} disabled={loading}><Search size={15} /> Browse</button>
                <button className="qbank-start-button qbank-start-inline" onClick={() => startSession()} disabled={loading}>
                  {loading ? <span className="loader" style={{ width: 14, height: 14 }} /> : <Play size={15} />} Start
                </button>
              </div>

              <div className="qbank-launch-summary">
                <span>{DB_LABELS[db]}</span>
                <span>{batchSize} questions</span>
                <span>{testMode === "exam" ? "Exam mode" : "Tutor mode"}</span>
                <span>{trackPrepProgress ? "Unused QIDs only" : "Practice only"}</span>
                {markedOnly && <span>Marked only</span>}
              </div>
            </div>

            <div className="qbank-tags-card">
              <div style={{ ...row, marginBottom: 12 }}><Flag size={15} color="var(--amber)" /><strong>Search Tags</strong></div>
              <div style={{ ...row, flexWrap: "wrap" }}>
                {tags.slice(0, 28).map(t => (
                  <button
                    key={t.tag}
                    className={tag === t.tag ? "btn-primary" : "btn-ghost"}
                    onClick={() => {
                      const next = tag === t.tag ? "" : t.tag;
                      setTag(next);
                      setQuery(next);
                      void loadBrowse({ query: next, tag: next });
                    }}
                    title={`Browse ${t.count} tagged questions`}
                  >
                    {t.tag}
                  </button>
                ))}
              </div>
            </div>
          </section>

          <section>
            {mode === "browse" ? (
              <div className="qbank-list-card">
                <div style={{ ...row, justifyContent: "space-between", marginBottom: 14 }}>
                  <strong>Browse Questions</strong>
                  <span style={{ fontSize: 12, color: "var(--text-muted)" }}>{total.toLocaleString()} matching clean questions</span>
                </div>
                <div style={{ display: "grid", gap: 10 }}>
                  {browse.map(item => (
                    <button key={item.id} className="qbank-browser-row" onClick={() => startSession(item)}>
                      <div style={{ ...row, justifyContent: "space-between", marginBottom: 6 }}>
                        <strong>{item.title || `Question ${item.id}`}</strong>
                        <span className="tag tag-blue">QID {item.id}</span>
                      </div>
                      <p style={{ fontSize: 13, color: "var(--text-secondary)", lineHeight: 1.55, marginBottom: 8 }}>{item.stem.slice(0, 220)}{item.stem.length > 220 ? "..." : ""}</p>
                      <div style={{ ...row, flexWrap: "wrap" }}>
                        <span className="tag tag-gray">{item.subject}</span>
                        {item.media.length > 0 && <span className="tag tag-amber"><ImageIcon size={10} /> {item.media.length}</span>}
                        {item.answer_stats?.percent_correct != null && <span className="tag tag-green">{item.answer_stats.percent_correct}% correct</span>}
                      </div>
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <div style={{ display: "grid", gap: 14 }}>
                <div className="qbank-list-card qbank-memory-card">
                  <div style={{ ...row, justifyContent: "space-between", marginBottom: 12 }}>
                    <div style={{ ...row }}><Database size={16} color="var(--accent)" /><strong>Permanent Memory</strong></div>
                    <span className={memoryReady ? "tag tag-green" : "tag tag-amber"}>{memoryReady ? "Synced" : "Fallback"}</span>
                  </div>
                  <div className="qbank-stat-grid">
                    <span><b>{completedSessions.length}</b><em>completed blocks</em></span>
                    <span><b>{answeredTotal}</b><em>answered</em></span>
                    <span><b>{accuracy}%</b><em>accuracy</em></span>
                    <span><b>{markedCount}</b><em>marked</em></span>
                  </div>
                  <p className="qbank-memory-note">Last activity: {formatShortDate(latestSession?.updatedAt || latestSession?.createdAt)}{persistentStorage ? ` / ${persistentStorage}` : ""}</p>
                </div>

                <div className="qbank-list-card">
                  <div style={{ ...row, marginBottom: 12 }}><Sparkles size={16} color="var(--accent)" /><strong>Focused Review</strong></div>
                  <div className="qbank-review-actions">
                    <button onClick={() => startQuestionIdBlock(db, markedIdsByDb[db] || [], "Marked review")} disabled={!markedCount || loading}>
                      <Flag size={14} />
                      <span><b>Marked</b><em>{markedCount} QIDs</em></span>
                    </button>
                    <button onClick={() => startQuestionIdBlock(db, incorrectIds, "Incorrects review")} disabled={!incorrectIds.length || loading}>
                      <RotateCcw size={14} />
                      <span><b>Incorrects</b><em>{incorrectIds.length} QIDs</em></span>
                    </button>
                  </div>
                </div>

                <div className="qbank-list-card">
                  <div style={{ ...row, marginBottom: 12 }}><History size={16} color="var(--accent)" /><strong>Continue Tests</strong></div>
                  {activeSessions.length ? activeSessions.slice(0, 5).map(s => (
                    <div key={s.id} className="qbank-session-row qbank-session-card">
                      <button className="qbank-session-main" onClick={() => { applyActiveSession(s); setMode("quiz"); }}>
                        <div style={{ ...row, justifyContent: "space-between" }}><strong>{s.blockLabel || `${s.questions.length} questions`}</strong><span>{Object.keys(s.answers).length}/{s.questions.length}</span></div>
                        <p style={{ fontSize: 12, color: "var(--text-muted)", marginTop: 4 }}>{summarizeFilters(s)}</p>
                        <small>Updated {formatShortDate(s.updatedAt)}</small>
                      </button>
                      <div className="qbank-session-actions">
                        <button onClick={() => regenerateSession(s)} title="Regenerate same block filters"><RotateCcw size={13} /></button>
                        <button onClick={() => deleteSavedSession(s)} title="Delete this block"><Trash2 size={13} /></button>
                      </div>
                    </div>
                  )) : <p style={{ color: "var(--text-muted)", fontSize: 13 }}>No in-progress tests yet.</p>}
                </div>
                <div className="qbank-list-card">
                  <div style={{ ...row, marginBottom: 12 }}><BarChart3 size={16} color="var(--green)" /><strong>History</strong></div>
                  {completedSessions.length ? completedSessions.slice(0, 8).map(s => (
                    <div key={s.id} className="qbank-session-row qbank-session-card">
                      <button className="qbank-session-main" onClick={() => { applyActiveSession(s); setMode("results"); }}>
                        <div style={{ ...row, justifyContent: "space-between" }}><strong>{weightedPerformance(s).normalized}% adjusted</strong><span>{pct(s)}% raw / {s.questions.length} Qs</span></div>
                        <p style={{ fontSize: 12, color: "var(--text-muted)", marginTop: 4 }}>{summarizeFilters(s)}</p>
                        <small>Completed {formatShortDate(s.completedAt)}</small>
                      </button>
                      <div className="qbank-session-actions">
                        <button onClick={() => regenerateSession(s)} title="Regenerate same block filters"><RotateCcw size={13} /></button>
                        <button onClick={() => deleteSavedSession(s)} title="Delete this block"><Trash2 size={13} /></button>
                      </div>
                    </div>
                  )) : <p style={{ color: "var(--text-muted)", fontSize: 13 }}>Completed test history will appear here.</p>}
                </div>
                <div className="qbank-clean-card">
                  <div style={{ ...row, marginBottom: 8 }}><Shuffle size={16} color="var(--accent)" /><strong>Clean Bank Mode</strong></div>
                  <p style={{ fontSize: 13, color: "var(--text-secondary)", lineHeight: 1.65 }}>Questions with invisible or incomplete answer choices are filtered out automatically. Media attached to questions is shown inline, and derived tags make the bank searchable by subject, system, and concept.</p>
                </div>
              </div>
            )}
          </section>
        </div>
      </div>
    </div>
  );
}
