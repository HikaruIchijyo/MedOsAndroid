"use client";
import Link from "next/link";
import { useRef, useState, useCallback, useEffect } from "react";
import { getBackendUrl } from "@/lib/api";
import { useRouter } from "next/navigation";
import { useRecent } from "@/lib/useRecent";

/* ─── Types ───────────────────────────────────────────────────────────────── */

interface SearchResult {
  id: string | number;
  title: string;
  subtitle: string;
  href: string;
  scope: string;
  kind: string;
  score: number;
}
interface GlossaryDef {
  term: string;
  expansion: string;
  definition: string;
  source: string;
}
interface FanTile {
  tag: string;
  name: string;
  meta: string;
  href: string;
}
interface ModuleDef {
  id: string;
  label: string;
  stat: string;
  desc: string;
  href: string;
  mc: string;
  icon: React.ReactNode;
  fans: FanTile[];
}
/* ─── Constants ───────────────────────────────────────────────────────────── */

const MODULES: ModuleDef[] = [
  {
    id: "databases", label: "Databases", stat: "29,306 topics",
    desc: "UpToDate · AMBOSS · evidence-graded.",
    href: "/uptodate", mc: "var(--mod-uptodate)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5"/><path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6"/></svg>,
    fans: [
      { tag: "UTD", name: "UpToDate",  meta: "12,400 topics",    href: "/uptodate" },
      { tag: "AMB", name: "AMBOSS",    meta: "8,900 articles",   href: "/amboss" },
      { tag: "DIS", name: "Diseases",  meta: "Reference index",  href: "/diseases" },
    ],
  },
  {
    id: "library", label: "Library", stat: "137 books",
    desc: "137 textbooks indexed for search.",
    href: "/library", mc: "var(--mod-library)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><path d="M4 4h5v16H4z"/><path d="M10 4h4v16h-4z"/><path d="m15 5 4 1-3 15-4-1z"/></svg>,
    fans: [
      { tag: "HPM", name: "Harrison's",  meta: "Internal medicine", href: "/library?book=harrisons" },
      { tag: "FA",  name: "First Aid",   meta: "Step 1 · Step 2",  href: "/library?book=firstaid" },
      { tag: "ALL", name: "Browse all",  meta: "137 titles",       href: "/library" },
    ],
  },
  {
    id: "qbank", label: "Q-Bank", stat: "74% accuracy",
    desc: "Step 1 · 2 CK · 3 · timed mode.",
    href: "/qbank", mc: "var(--mod-qbank)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><circle cx="12" cy="12" r="9"/><path d="M12 8v4M12 16h.01"/></svg>,
    fans: [
      { tag: "S1",  name: "Step 1",     meta: "2,800 questions", href: "/qbank?step=1" },
      { tag: "CK",  name: "Step 2 CK",  meta: "3,400 questions", href: "/qbank?step=2" },
      { tag: "S3",  name: "Step 3",     meta: "2,100 questions", href: "/qbank?step=3" },
    ],
  },
  {
    id: "drugs", label: "Drug Reference", stat: "Dosing · safety",
    desc: "Search drugs, classes, interactions, and warnings.",
    href: "/drugs", mc: "var(--mod-drugs)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><path d="M10.5 4.5 4.5 10.5a4.24 4.24 0 0 0 6 6l6-6a4.24 4.24 0 0 0-6-6Z"/><path d="m8 7 9 9"/><path d="M14.5 13.5 19 18"/></svg>,
    fans: [
      { tag: "DRG", name: "Open Drug Ref", meta: "Search index", href: "/drugs" },
      { tag: "CLS", name: "Drug Classes", meta: "Browse by class", href: "/drugs" },
      { tag: "LEX", name: "Lexicomp", meta: "Calculators", href: "/lexi" },
    ],
  },
  {
    id: "tools", label: "Clinical Tools", stat: "Calc · Lexi · Meds",
    desc: "Calculators, lexicon, and dosing tools.",
    href: "/calculators", mc: "var(--mod-calculators)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><rect x="5" y="3" width="14" height="18" rx="1.5"/><path d="M8 7h8M8 11h3M13 11h3M8 15h3M13 15h3"/></svg>,
    fans: [
      { tag: "MDC", name: "MDCalc",   meta: "820 calculators", href: "/calculators" },
      { tag: "LEX", name: "Lexicomp", meta: "Drug reference",  href: "/lexi" },
      { tag: "DRG", name: "Drug Ref", meta: "Dosing · safety", href: "/drugs" },
    ],
  },
  {
    id: "atlas", label: "3D Atlas", stat: "7 systems",
    desc: "Seven anatomical systems, drillable.",
    href: "/anatomy", mc: "var(--mod-anatomy)",
    icon: <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><path d="M12 3 3 7l9 4 9-4-9-4z"/><path d="m3 12 9 4 9-4"/></svg>,
    fans: [
      { tag: "CV",  name: "Cardiovascular", meta: "Heart · vessels",  href: "/anatomy?system=cardiovascular" },
      { tag: "NS",  name: "Nervous",        meta: "CNS · PNS",        href: "/anatomy?system=nervous" },
      { tag: "MSK", name: "Musculoskeletal",meta: "Bones · muscles",  href: "/anatomy?system=musculoskeletal" },
      { tag: "RES", name: "Respiratory",    meta: "Lungs · airways",  href: "/anatomy?system=respiratory" },
    ],
  },
];

const SCOPE_PILLS = [
  { label: "All",           value: "all" },
  { label: "Databases",     value: "uptodate,amboss,books" },
  { label: "Q-Bank",        value: "qbank" },
  { label: "Clinical Tools",value: "calc,lexi,drugs,anatomy" },
];

const SCOPE_LABEL: Record<string, string> = {
  uptodate: "UTD", amboss: "AMB", books: "BOOK",
  anatomy: "ANAT", calc: "CALC", meds: "MED", drugs: "DRUG", lexi: "LEXI", qbank: "QB",
};

const PULSE_ENTRIES = [
  { tag: "CALC", mc: "var(--mod-calculators)", txt: "CHA₂DS₂-VASc · score 4",                  ts: "now",  href: "/calculators" },
  { tag: "UTD",  mc: "var(--mod-uptodate)",    txt: "Pulmonary embolism — diagnosis",           ts: "3m",   href: "/uptodate" },
  { tag: "QB",   mc: "var(--mod-qbank)",       txt: "Cardiology block · 28/30 correct",         ts: "11m",  href: "/qbank" },
  { tag: "LEXI", mc: "var(--mod-amboss)",      txt: "Apixaban — renal dosing check",            ts: "22m",  href: "/lexi" },
  { tag: "ANAT", mc: "var(--mod-anatomy)",     txt: "Coronary circulation viewed",              ts: "40m",  href: "/anatomy" },
  { tag: "BOOK", mc: "var(--mod-library)",     txt: "Harrison's · Ch 295 saved",               ts: "1h",   href: "/library" },
  { tag: "UTD",  mc: "var(--mod-uptodate)",    txt: "STEMI — reperfusion strategy",             ts: "1h",   href: "/uptodate" },
  { tag: "CALC", mc: "var(--mod-calculators)", txt: "MELD-Na · score 18 · high risk",           ts: "2h",   href: "/calculators" },
  { tag: "AMB",  mc: "var(--mod-amboss)",      txt: "Aortic stenosis — pathophysiology",        ts: "2h",   href: "/amboss" },
  { tag: "QB",   mc: "var(--mod-qbank)",       txt: "Renal block · timed mode started",         ts: "3h",   href: "/qbank" },
  { tag: "BOOK", mc: "var(--mod-library)",     txt: "Robbins · Chapter 12 — Heart",             ts: "3h",   href: "/library" },
  { tag: "UTD",  mc: "var(--mod-uptodate)",    txt: "HFpEF — evidence-based management",        ts: "4h",   href: "/uptodate" },
  { tag: "ANAT", mc: "var(--mod-anatomy)",     txt: "Brachial plexus — 3D reviewed",            ts: "4h",   href: "/anatomy" },
  { tag: "CALC", mc: "var(--mod-calculators)", txt: "Wells score · PE · 7 points",              ts: "5h",   href: "/calculators" },
  { tag: "LEXI", mc: "var(--mod-amboss)",      txt: "Warfarin — amoxicillin interaction",       ts: "6h",   href: "/lexi" },
  { tag: "AMB",  mc: "var(--mod-amboss)",      txt: "Atrial fibrillation — cardioversion",      ts: "7h",   href: "/amboss" },
  { tag: "QB",   mc: "var(--mod-qbank)",       txt: "Pulmonology block · 35/40 complete",       ts: "8h",   href: "/qbank" },
  { tag: "DIS",  mc: "var(--mod-diseases)",    txt: "Systemic lupus — diagnostic criteria",     ts: "9h",   href: "/diseases" },
];

const UTD_PICKS = [
  "Approach to the patient with chest pain",
  "Management of acute decompensated heart failure",
  "Initial evaluation of atrial fibrillation",
  "Diagnostic approach to community-acquired pneumonia",
  "Evaluation of acute kidney injury in adults",
  "Evaluation of syncope in adults",
  "Sepsis syndromes — early management",
  "Diagnosis and management of acute pancreatitis",
  "Approach to upper gastrointestinal bleeding",
  "Initial evaluation of pulmonary embolism",
  "Diabetic ketoacidosis and hyperosmolar state",
  "Approach to thrombocytopenia in adults",
  "Workup of new-onset seizures in adults",
  "Initial management of acute ischemic stroke",
];

const QB_BLOCKS = [
  { label: "Cardiology · 40 Qs · timed",      href: "/qbank?step=2&mode=timed&topic=cardiology" },
  { label: "Pulmonology · 40 Qs · timed",     href: "/qbank?step=2&mode=timed&topic=pulmonology" },
  { label: "Nephrology · 40 Qs · timed",      href: "/qbank?step=2&mode=timed&topic=nephrology" },
  { label: "GI / Hepatology · 40 Qs · timed", href: "/qbank?step=2&mode=timed&topic=gi" },
  { label: "Neurology · 40 Qs · timed",       href: "/qbank?step=2&mode=timed&topic=neurology" },
  { label: "Endocrine / DM · 40 Qs · timed",  href: "/qbank?step=2&mode=timed&topic=endocrine" },
  { label: "Hematology · 40 Qs · timed",      href: "/qbank?step=2&mode=timed&topic=hematology" },
  { label: "Infectious Disease · 40 Qs",      href: "/qbank?step=2&mode=timed&topic=id" },
  { label: "OB/GYN · 40 Qs · timed",          href: "/qbank?step=2&mode=timed&topic=obgyn" },
  { label: "Psychiatry · 40 Qs · timed",      href: "/qbank?step=2&mode=timed&topic=psych" },
  { label: "Biostatistics · 40 Qs",           href: "/qbank?step=2&mode=timed&topic=biostats" },
  { label: "Dermatology · 40 Qs · timed",     href: "/qbank?step=2&mode=timed&topic=derm" },
];

/* ─── Helpers ─────────────────────────────────────────────────────────────── */

let workingSearchBase: string | null = null;

async function fetchWithTimeout(url: string, outerSignal: AbortSignal, timeoutMs = 900) {
  const ctrl = new AbortController();
  const abort = () => ctrl.abort();
  const timer = window.setTimeout(abort, timeoutMs);
  outerSignal.addEventListener("abort", abort, { once: true });
  try {
    return await fetch(url, { signal: ctrl.signal });
  } finally {
    window.clearTimeout(timer);
    outerSignal.removeEventListener("abort", abort);
  }
}

async function fetchSearchJson(params: URLSearchParams, signal: AbortSignal) {
  const bases = workingSearchBase
    ? [workingSearchBase, getBackendUrl(), "http://127.0.0.1:8002", "http://localhost:8002"]
    : [getBackendUrl(), "http://127.0.0.1:8002", "http://localhost:8002"];
  const uniqueBases = Array.from(new Set(bases));
  let lastError: unknown = null;
  for (const base of uniqueBases) {
    try {
      const res = await fetchWithTimeout(`${base}/search?${params}`, signal);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      workingSearchBase = base;
      return await res.json();
    } catch (err) {
      if ((err as Error).name === "AbortError") throw err;
      lastError = err;
    }
  }
  throw lastError instanceof Error ? lastError : new Error("search failed");
}

function greeting() {
  const h = new Date().getHours();
  if (h < 12) return "Good morning";
  if (h < 17) return "Good afternoon";
  return "Good evening";
}

function randomPick<T>(arr: readonly T[]): T { return arr[Math.floor(Math.random() * arr.length)]; }

/* ─── AnalogClock ────────────────────────────────────────────────────────── */

function AnalogClock() {
  const hRef = useRef<HTMLSpanElement>(null);
  const mRef = useRef<HTMLSpanElement>(null);
  const sRef = useRef<HTMLSpanElement>(null);
  const dateRef = useRef<HTMLSpanElement>(null);
  const timeRef = useRef<HTMLSpanElement>(null);

  useEffect(() => {
    const DAYS = ["Sun","Mon","Tue","Wed","Thu","Fri","Sat"];
    const MONTHS = ["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"];
    function tick() {
      const d = new Date();
      if (dateRef.current) dateRef.current.textContent = `${DAYS[d.getDay()]} · ${d.getDate()} ${MONTHS[d.getMonth()]}`;
      if (timeRef.current) timeRef.current.innerHTML = `${String(d.getHours()).padStart(2,"0")}:${String(d.getMinutes()).padStart(2,"0")}<span style="color:#0f766e">:${String(d.getSeconds()).padStart(2,"0")}</span>`;
      const sec = d.getSeconds() + d.getMilliseconds() / 1000;
      const min = d.getMinutes() + sec / 60;
      const hr  = (d.getHours() % 12) + min / 60;
      if (hRef.current) hRef.current.style.transform = `rotate(${hr * 30}deg)`;
      if (mRef.current) mRef.current.style.transform = `rotate(${min * 6}deg)`;
      if (sRef.current) sRef.current.style.transform = `rotate(${sec * 6}deg)`;
    }
    tick();
    const id = setInterval(tick, 1000);
    return () => clearInterval(id);
  }, []);

  return (
    <div className="dash-clock" style={{ display: "flex", alignItems: "center", gap: 14, fontFamily: "var(--font-mono)", fontSize: 10, letterSpacing: "0.18em", textTransform: "uppercase", color: "#5b6b80", lineHeight: 1.7, flexShrink: 0 }}>
      {/* Analog clock face */}
      <div style={{
        width: 64, height: 64, borderRadius: "50%",
        background: "radial-gradient(circle at 30% 30%, #fff 0%, #f3f6fa 70%)",
        border: "1.5px solid var(--border)",
        boxShadow: "inset 0 1px 4px rgba(15,23,42,0.05), 0 2px 8px rgba(15,23,42,0.04)",
        position: "relative", flexShrink: 0,
      }}>
        {[0,30,60,90,120,150,180,210,240,270,300,330].map(deg => (
          <span key={deg} style={{
            position: "absolute", left: "50%", top: [0,90,180,270].includes(deg) ? 3 : 5,
            width: [0,90,180,270].includes(deg) ? 1.5 : 1,
            height: [0,90,180,270].includes(deg) ? 7 : 5,
            background: [0,90,180,270].includes(deg) ? "#2c3a4d" : "#8d99ad",
            transform: `translateX(-50%) rotate(${deg}deg)`,
            transformOrigin: `50% ${[0,90,180,270].includes(deg) ? 29 : 27}px`,
          }} />
        ))}
        <span ref={hRef} style={{ position: "absolute", left: "50%", top: "50%", width: 2.5, height: 18, marginLeft: -1.25, marginTop: -18, background: "#0f172a", borderRadius: 2, transformOrigin: "50% 100%" }} />
        <span ref={mRef} style={{ position: "absolute", left: "50%", top: "50%", width: 2, height: 24, marginLeft: -1, marginTop: -24, background: "#0f172a", borderRadius: 2, transformOrigin: "50% 100%" }} />
        <span ref={sRef} style={{ position: "absolute", left: "50%", top: "50%", width: 1, height: 30, marginLeft: -0.5, marginTop: -30, background: "#dc2626", borderRadius: 2, transformOrigin: "50% 100%", boxShadow: "0 0 4px rgba(220,38,38,0.35)" }} />
        <span style={{ position: "absolute", left: "50%", top: "50%", width: 5, height: 5, borderRadius: "50%", background: "#dc2626", transform: "translate(-50%,-50%)", zIndex: 5, boxShadow: "0 0 0 2px #fff" }} />
      </div>
      <div style={{ textAlign: "right" }}>
        <b style={{ color: "#0f172a", fontWeight: 500 }}><span ref={dateRef} /></b><br />
        <span style={{ fontVariantNumeric: "tabular-nums", fontSize: 13, color: "#0f172a", letterSpacing: "0.04em" }} ref={timeRef} />
      </div>
    </div>
  );
}

/* ─── ModulesGrid ────────────────────────────────────────────────────────── */

function ModulesGrid() {
  const [fanOpen, setFanOpen] = useState<string | null>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const tileRefs = useRef<Map<string, HTMLElement>>(new Map());

  function computePositions(id: string): Array<{ x: number; y: number; rot: number }> {
    const tile = tileRefs.current.get(id);
    const grid = gridRef.current;
    if (!tile || !grid) return [];
    const tr = tile.getBoundingClientRect();
    const gr = grid.getBoundingClientRect();
    const centerX = tr.left + tr.width / 2 - gr.left;
    const isLeft  = centerX < 220;
    const isRight = centerX > gr.width - 220;
    let start = -110, end = 110;
    if (isLeft)  { start = -40; end = 130; }
    if (isRight) { start = -130; end = 40; }
    const mod = MODULES.find(m => m.id === id);
    const n = mod?.fans.length ?? 0;
    return Array.from({ length: n }, (_, i) => {
      const t = n === 1 ? 0.5 : i / (n - 1);
      const deg = start + (end - start) * t;
      const rad = (deg - 90) * Math.PI / 180;
      return { x: Math.cos(rad) * 155, y: Math.sin(rad) * 155, rot: deg * 0.08 };
    });
  }

  const [positions, setPositions] = useState<Record<string, Array<{ x: number; y: number; rot: number }>>>({});

  function open(id: string) {
    const pos = computePositions(id);
    setPositions(prev => ({ ...prev, [id]: pos }));
    setFanOpen(id);
  }
  function close() { setFanOpen(null); }

  useEffect(() => {
    function onKey(e: KeyboardEvent) { if (e.key === "Escape") close(); }
    function onDoc(e: MouseEvent) {
      const grid = gridRef.current;
      if (grid && !grid.contains(e.target as Node)) close();
    }
    document.addEventListener("keydown", onKey);
    document.addEventListener("click",   onDoc);
    return () => { document.removeEventListener("keydown", onKey); document.removeEventListener("click", onDoc); };
  }, []);

  useEffect(() => {
    function onResize() { setFanOpen(null); }
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);

  return (
    <div
      ref={gridRef}
      style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(170px, 1fr))", gap: 12, position: "relative" }}
      className={`dash-modules-grid${fanOpen ? " fanning" : ""}`}
    >
      {MODULES.map(mod => {
        const isOpen = fanOpen === mod.id;
        const pos = positions[mod.id] ?? [];

        return (
          <div
            key={mod.id}
            className="dash-module-card"
            ref={el => { if (el) tileRefs.current.set(mod.id, el); }}
            onClick={e => {
              if ((e.target as HTMLElement).closest(".dash-fan-tile")) return;
              if ((e.target as HTMLElement).closest(".close-fan-btn")) return;
              e.preventDefault();
              if (isOpen) close();
              else open(mod.id);
            }}
            style={{
              position: "relative",
              background: "rgba(255,255,255,0.92)",
              border: `1px solid ${isOpen ? `color-mix(in srgb, ${mod.mc} 60%, var(--border))` : "var(--border)"}`,
              borderRadius: 14,
              padding: "18px 16px 16px",
              cursor: "pointer",
              display: "flex", flexDirection: "column", gap: 6,
              minHeight: 148,
              transition: "transform .25s cubic-bezier(.2,.7,.2,1), border-color .2s, box-shadow .25s, background .2s",
              overflow: "visible",
              zIndex: isOpen ? 30 : 1,
              transform: fanOpen && !isOpen ? "scale(0.985)" : isOpen ? "translateY(-3px)" : undefined,
              opacity: fanOpen && !isOpen ? 0.35 : 1,
              boxShadow: isOpen ? "0 16px 40px rgba(15,23,42,0.10)" : "0 1px 3px rgba(15,23,42,0.04)",
              pointerEvents: fanOpen && !isOpen ? "none" : "auto",
              backdropFilter: "blur(8px)",
              ["--mc" as string]: mod.mc,
            }}
          >
            {/* Top accent bar */}
            <div style={{ position: "absolute", left: 0, top: 0, right: 0, height: 3, background: mod.mc, borderRadius: "14px 14px 0 0", opacity: 0.85 }} />
            {/* Corner glow */}
            <div className="dash-card-glow" style={{ position: "absolute", right: -40, top: -40, width: 120, height: 120, borderRadius: "50%", background: mod.mc, opacity: isOpen ? 0.12 : 0.05, transition: "opacity .3s, transform .3s", transform: isOpen ? "scale(1.2)" : "scale(1)", pointerEvents: "none" }} />

            {/* Icon */}
            <div style={{ width: 38, height: 38, borderRadius: 10, display: "flex", alignItems: "center", justifyContent: "center", background: `color-mix(in srgb, ${mod.mc} 12%, transparent)`, color: mod.mc, transition: "background .25s" }}>
              {mod.icon}
            </div>
            {/* Text */}
            <div style={{ fontFamily: "var(--font-serif)", fontSize: 19, fontWeight: 500, letterSpacing: "-0.01em", color: "#0f172a", marginTop: 6, lineHeight: 1.15 }}>{mod.label}</div>
            <div style={{ fontSize: 12, color: "#5b6b80", lineHeight: 1.45 }}>{mod.desc}</div>
            {/* Meta */}
            <div style={{ marginTop: "auto", paddingTop: 10, borderTop: "1px dashed #e3e9f1", display: "flex", alignItems: "center", justifyContent: "space-between", fontFamily: "var(--font-mono)", fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase", color: "#8d99ad" }}>
              <b style={{ color: "#2c3a4d", fontWeight: 500 }}>{mod.stat}</b>
              <span style={{ color: mod.mc, transition: "transform .2s", transform: isOpen ? "rotate(90deg)" : "none", fontSize: 14 }}>→</span>
            </div>
            {/* Close button */}
            {isOpen && (
              <button
                className="close-fan-btn"
                onClick={e => { e.preventDefault(); e.stopPropagation(); close(); }}
                style={{
                  position: "absolute", top: 8, right: 8,
                  width: 22, height: 22, borderRadius: "50%",
                  background: mod.mc, color: "#fff",
                  border: "none", cursor: "pointer",
                  display: "flex", alignItems: "center", justifyContent: "center",
                  fontSize: 13, lineHeight: 1, boxShadow: "0 2px 6px rgba(15,23,42,0.18)",
                  zIndex: 35,
                }}
              >×</button>
            )}
            {/* Fan tray */}
            <div className="dash-fan-tray" style={{ pointerEvents: isOpen ? "auto" : "none" }}>
              {mod.fans.map((ft, i) => {
                const p = pos[i];
                const transform = p
                  ? `translate(${p.x.toFixed(1)}px, ${p.y.toFixed(1)}px) rotate(${p.rot.toFixed(1)}deg)`
                  : "translate(-50%,0) scale(0.6)";
                return (
                  <Link
                    key={ft.tag}
                    href={ft.href}
                    className={`dash-fan-tile${isOpen ? " open" : ""}`}
                    style={{
                      transitionDelay: isOpen ? `${i * 40 + 30}ms` : "0ms",
                      transform: isOpen ? `translate(-50%,0) ${transform}` : "translate(-50%,0) scale(0.6)",
                      textDecoration: "none",
                    }}
                    onClick={e => e.stopPropagation()}
                  >
                    <span style={{ fontFamily: "var(--font-mono)", fontSize: 8, letterSpacing: "0.18em", textTransform: "uppercase", color: mod.mc, fontWeight: 600 }}>{ft.tag}</span>
                    <span style={{ fontFamily: "var(--font-serif)", fontSize: 13, color: "#0f172a", fontWeight: 500, letterSpacing: "-0.005em", lineHeight: 1.2 }}>{ft.name}</span>
                    <span style={{ fontFamily: "var(--font-mono)", fontSize: 8.5, color: "#5b6b80", letterSpacing: "0.04em" }}>{ft.meta}</span>
                  </Link>
                );
              })}
            </div>
          </div>
        );
      })}
    </div>
  );
}

/* ─── Dashboard ──────────────────────────────────────────────────────────── */

export default function Dashboard() {
  const router     = useRouter();
  const searchRef  = useRef<HTMLInputElement>(null);
  const recentItems = useRecent();

  // Search state
  const [activeScope, setActiveScope] = useState("all");
  const [query,       setQuery]       = useState("");
  const [results,     setResults]     = useState<SearchResult[]>([]);
  const [definition,  setDefinition]  = useState<GlossaryDef | null>(null);
  const [searching,   setSearching]   = useState(false);
  const [suggestion,  setSuggestion]  = useState<string | null>(null);
  const [resultsOpen, setResultsOpen] = useState(false);

  // Daily pick
  const [pickTitle, setPickTitle] = useState(() => randomPick(UTD_PICKS));
  const [qbBlock,   setQbBlock]   = useState(() => randomPick(QB_BLOCKS));

  // Pulse rotation — track generation so fresh entry gets animation
  const [pulseList, setPulseList] = useState(() =>
    PULSE_ENTRIES.slice(0, 5).map((e, i) => ({ ...e, animKey: i }))
  );
  const pulseIdx   = useRef(0);
  const pulseGenRef = useRef(100);

  useEffect(() => { searchRef.current?.focus(); }, []);

  // Search
  useEffect(() => {
    const trimmed = query.trim();
    if (trimmed.length < 1) {
      setResults([]); setSuggestion(null); setDefinition(null); setSearching(false);
      return;
    }
    const ctrl  = new AbortController();
    const timer = setTimeout(async () => {
      setSearching(true);
      try {
        const params = new URLSearchParams({ q: trimmed, scopes: activeScope, grouped: "false" });
        const data = await fetchSearchJson(params, ctrl.signal);
        setResults(data.results || []);
        setSuggestion(data.suggestion || null);
        setDefinition(data.definition || null);
        setResultsOpen(true);
      } catch (err) {
        if ((err as Error).name !== "AbortError") {
          setResults([]); setSuggestion(null); setDefinition(null); setResultsOpen(true);
        }
      } finally {
        if (!ctrl.signal.aborted) setSearching(false);
      }
    }, 80);
    return () => { ctrl.abort(); clearTimeout(timer); };
  }, [query, activeScope]);

  // Pulse rotation — slide newest entry in
  useEffect(() => {
    const id = setInterval(() => {
      pulseIdx.current = (pulseIdx.current + 1) % PULSE_ENTRIES.length;
      pulseGenRef.current++;
      const animKey = pulseGenRef.current;
      const entry = PULSE_ENTRIES[pulseIdx.current];
      setPulseList(prev => [{ ...entry, animKey }, ...prev.slice(0, 4)]);
    }, 4000);
    return () => clearInterval(id);
  }, []);

  const openResult = useCallback((href: string) => {
    setResultsOpen(false);
    router.push(href);
  }, [router]);

  function rerollPick() { setPickTitle(randomPick(UTD_PICKS)); }
  function shuffleQb()   { setQbBlock(randomPick(QB_BLOCKS)); }

  const greet = greeting();

  // ── Tokens (teal accent for dashboard) ────────────────────
  const T = {
    bg:      "#f3f6fa",
    card:    "rgba(255,255,255,0.92)",
    border:  "var(--border)",
    accent:  "#0f766e",
    ink:     "#0f172a",
    ink2:    "#2c3a4d",
    ink3:    "#5b6b80",
    ink4:    "#8d99ad",
    mono:    "var(--font-mono)",
    serif:   "var(--font-serif)",
    sans:    "'Inter', system-ui, sans-serif",
    shadowSm: "0 1px 2px rgba(15,23,42,0.04)",
    shadowMd: "0 8px 24px rgba(15,23,42,0.06)",
  };

  return (
    <>
      {/* ── Scrollable canvas ───────────────────────────────── */}
      <div className="dash-scroll" style={{ position: "absolute", inset: 0, overflow: "auto", background: "#f3f6fa", zIndex: 5 }}>
        <div className="dash-page" style={{
          maxWidth: 1240,
          margin: "0 auto",
          padding: "38px 36px 32px",
          display: "flex",
          flexDirection: "column",
          gap: 24,
          fontFamily: T.sans,
        }}>

          {/* ── 01 · Hero ────────────────────────────────────── */}
          <section>
            {/* Greeting + clock */}
            <div className="dash-hero-row" style={{ display: "flex", alignItems: "flex-end", justifyContent: "space-between", gap: 24, flexWrap: "wrap", marginBottom: 18 }}>
              <div>
                <h1 className="dash-hero-title" style={{ fontFamily: T.serif, fontWeight: 500, fontSize: 38, lineHeight: 1.05, letterSpacing: "-0.02em", color: T.ink }}>
                  {greet}, <em style={{ fontStyle: "italic", color: T.accent, fontWeight: 400 }}>Doctor</em>
                </h1>
                {recentItems.length > 0 && (
                  <div style={{ fontFamily: T.serif, fontStyle: "italic", fontSize: 14, color: T.ink3, marginTop: 6 }}>
                    You were reading{" "}
                    <Link href={recentItems[0].href} style={{ color: T.accent, textDecoration: "none", fontStyle: "italic" }}>
                      {recentItems[0].label}
                    </Link>
                  </div>
                )}
              </div>
              <AnalogClock />
            </div>

            {/* Search */}
            <div className="dash-search" style={{ position: "relative", maxWidth: 760 }}>
              <div className="dash-search-shell" style={{
                display: "flex", alignItems: "center", gap: 12,
                background: "rgba(255,255,255,0.92)",
                border: "1.5px solid var(--border)",
                borderRadius: 12, padding: "14px 16px",
                boxShadow: T.shadowSm,
                transition: "border-color .2s, box-shadow .2s, transform .2s",
              }}
                onFocus={() => {}}
                onBlurCapture={() => {}}
              >
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke={T.ink4} strokeWidth="2" style={{ flexShrink: 0 }}>
                  <circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>
                </svg>
                <input
                  className="dash-search-input"
                  ref={searchRef}
                  type="text"
                  placeholder="Search across UpToDate, AMBOSS, books, drugs, calculators…"
                  value={query}
                  onChange={e => setQuery(e.target.value)}
                  autoComplete="off" autoCorrect="off" autoCapitalize="off" spellCheck={false}
                  style={{
                    flex: 1, border: "none", outline: "none", background: "transparent",
                    fontFamily: T.serif, fontStyle: "italic", fontSize: 18, color: T.ink,
                  }}
                  onFocus={() => { if (query.trim()) setResultsOpen(true); }}
                  onBlur={() => { window.setTimeout(() => setResultsOpen(false), 120); }}
                  onKeyDown={e => {
                    if (e.key === "Escape") { setResultsOpen(false); (e.target as HTMLInputElement).blur(); }
                    if (e.key === "Enter" && results[0]) { e.preventDefault(); openResult(results[0].href); }
                  }}
                />
                <span className="dash-ai-pill" style={{ fontFamily: T.mono, fontSize: 9, letterSpacing: "0.16em", textTransform: "uppercase", color: T.accent, border: "1px solid rgba(15,118,110,0.28)", background: "rgba(15,118,110,0.10)", padding: "3px 8px", borderRadius: 5, flexShrink: 0 }}>AI</span>
                <span className="dash-kbd-hint" style={{ fontFamily: T.mono, fontSize: 9, color: T.ink3, border: "1px solid var(--border)", padding: "2px 6px", borderRadius: 4, background: "#eaf0f7", flexShrink: 0 }}>⌘K</span>
              </div>

              {/* Scope pills */}
              <div className="dash-scope-list" style={{ display: "flex", gap: 6, marginTop: 10, flexWrap: "wrap" }}>
                {SCOPE_PILLS.map(({ label, value }) => {
                  const active = activeScope === value;
                  return (
                    <button key={value} className="dash-scope-pill" type="button" onClick={() => setActiveScope(value)} style={{
                      fontFamily: T.mono, fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase",
                      padding: "4px 10px", borderRadius: 999,
                      border: `1px solid ${active ? T.accent : "var(--border)"}`,
                      background: active ? T.accent : "rgba(255,255,255,0.6)",
                      color: active ? "#fff" : T.ink3,
                      cursor: "pointer", transition: "all .14s",
                    }}>{label}</button>
                  );
                })}
              </div>

              {/* Results dropdown */}
              {resultsOpen && query.trim().length >= 1 && (
                <div style={{
                  position: "absolute", top: "calc(100% + 4px)", left: 0, right: 0, zIndex: 50,
                  background: "rgba(255,255,255,0.98)",
                  border: "1px solid var(--border)", borderRadius: 10,
                  boxShadow: "0 18px 44px rgba(15,23,42,0.12)",
                  overflow: "hidden", backdropFilter: "blur(8px)",
                }}>
                  {/* Definition chip */}
                  {definition && (
                    <div style={{ padding: "10px 14px", background: "rgba(15,118,110,0.06)", borderBottom: "1px solid var(--border)", display: "flex", gap: 8, alignItems: "flex-start" }}>
                      <span style={{ fontFamily: T.mono, fontSize: 8, letterSpacing: "0.16em", textTransform: "uppercase", color: "#fff", background: T.accent, padding: "2px 6px", borderRadius: 3, flexShrink: 0, marginTop: 1 }}>{definition.source}</span>
                      <div style={{ minWidth: 0 }}>
                        <span style={{ fontWeight: 600, fontSize: 13, color: T.ink }}>{definition.term}</span>
                        {definition.expansion && definition.expansion !== definition.term && (
                          <span style={{ fontSize: 13, color: T.ink3, marginLeft: 6 }}>— {definition.expansion}</span>
                        )}
                        {definition.definition && (
                          <div style={{ fontSize: 12, color: T.ink3, marginTop: 2 }}>{definition.definition.slice(0, 200)}</div>
                        )}
                      </div>
                    </div>
                  )}

                  {/* Spell suggestion */}
                  {suggestion && suggestion.toLowerCase() !== query.trim().toLowerCase() && (
                    <button className="dash-result-row" type="button" onMouseDown={e => e.preventDefault()} onClick={() => setQuery(suggestion)} style={{ width: "100%", textAlign: "left", background: "#f3f6fa", border: "none", borderBottom: "1px solid var(--border)", padding: "9px 14px", cursor: "pointer", fontSize: 12, color: T.ink3 }}>
                      Did you mean <strong style={{ color: T.ink }}>{suggestion}</strong>?
                    </button>
                  )}

                  {results.length > 0 ? (
                    <div style={{ maxHeight: 360, overflowY: "auto" }}>
                      {results.map(r => (
                        <button
                          className="dash-result-row"
                          key={`${r.scope}:${r.id}`}
                          type="button"
                          onMouseDown={e => e.preventDefault()}
                          onClick={() => {
                            if (r.scope === "abbrev" && r.subtitle) { setQuery(r.subtitle); searchRef.current?.focus(); }
                            else openResult(r.href);
                          }}
                          style={{ width: "100%", textAlign: "left", border: "none", borderBottom: "1px solid var(--border)", background: "transparent", padding: "10px 14px", cursor: "pointer", display: "flex", gap: 10, alignItems: "flex-start" }}
                          onMouseEnter={e => { (e.currentTarget).style.background = "#f0f8ff"; }}
                          onMouseLeave={e => { (e.currentTarget).style.background = "transparent"; }}
                        >
                          <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.14em", textTransform: "uppercase", color: "#fff", background: T.accent, borderRadius: 999, padding: "3px 6px", flexShrink: 0, marginTop: 1 }}>
                            {SCOPE_LABEL[r.scope] || r.scope}
                          </span>
                          <div style={{ minWidth: 0 }}>
                            <div style={{ fontSize: 13, color: T.ink, fontWeight: 600 }}>{r.title}</div>
                            <div style={{ fontSize: 12, color: T.ink3, marginTop: 1 }}>{r.subtitle}</div>
                          </div>
                        </button>
                      ))}
                    </div>
                  ) : !searching ? (
                    <div style={{ padding: "14px", fontSize: 12, color: T.ink3 }}>No results for &ldquo;{query.trim()}&rdquo;</div>
                  ) : (
                    <div style={{ padding: "14px", fontSize: 12, color: T.ink3 }}>Searching…</div>
                  )}
                </div>
              )}
            </div>
          </section>

          {/* ── 01 · Resources ───────────────────────────────── */}
          <section>
            <div style={{ display: "flex", alignItems: "baseline", justifyContent: "space-between", marginBottom: 10 }}>
              <div style={{ fontFamily: T.mono, fontSize: 10, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", gap: 8 }}>
                <span style={{ color: T.accent }}>01</span> Resources
              </div>
            </div>
            <ModulesGrid />
          </section>

          {/* ── 02 · Today ───────────────────────────────────── */}
          <section>
            <div style={{ display: "flex", alignItems: "baseline", justifyContent: "space-between", marginBottom: 10 }}>
              <div style={{ fontFamily: T.mono, fontSize: 10, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", gap: 8 }}>
                <span style={{ color: T.accent }}>02</span> Today
              </div>
            </div>
            <div className="dash-today-grid" style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 14, alignItems: "stretch" }}>

              {/* Daily Pick widget */}
              <div className="dash-widget-card" style={{ background: T.card, border: "1px solid var(--border)", borderRadius: 14, padding: 18, display: "flex", flexDirection: "column", gap: 12, backdropFilter: "blur(8px)" }}>
                <div style={{ fontFamily: T.mono, fontSize: 9.5, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                  <span>Daily pick</span>
                  <span className="dash-live-dot" />
                </div>
                {/* Date */}
                <div style={{ fontFamily: T.serif, fontSize: 42, fontWeight: 500, lineHeight: 1, letterSpacing: "-0.03em", color: T.ink, display: "flex", alignItems: "baseline", gap: 10 }}>
                  {new Date().getDate()}
                  <span style={{ fontFamily: T.serif, fontStyle: "italic", fontSize: 16, color: T.accent, fontWeight: 400 }}>
                    {["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"][new Date().getMonth()]} · {["Sun","Mon","Tue","Wed","Thu","Fri","Sat"][new Date().getDay()]}
                  </span>
                </div>
                {/* UTD pick card */}
                <Link className="dash-card-link" href={`/uptodate?q=${encodeURIComponent(pickTitle)}`} style={{ textDecoration: "none", display: "block" }}>
                  <div className="dash-pick-card" style={{ borderRadius: 10, padding: "10px 12px", background: "linear-gradient(135deg, rgba(0,133,124,0.10), rgba(0,133,124,0.04))", border: "1px solid var(--border)", display: "flex", flexDirection: "column", gap: 6, cursor: "pointer", transition: "border-color .15s" }}>
                    <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                      <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.18em", textTransform: "uppercase", padding: "2px 7px", borderRadius: 4, color: "#fff", background: "var(--mod-uptodate)" }}>UTD</span>
                      <span style={{ fontFamily: T.mono, fontSize: 9, letterSpacing: "0.16em", textTransform: "uppercase", color: T.ink3 }}>Clinical chapter</span>
                    </div>
                    <div style={{ fontFamily: T.serif, fontSize: 14, fontWeight: 500, color: T.ink, lineHeight: 1.3, letterSpacing: "-0.01em" }}>{pickTitle}</div>
                    <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontFamily: T.mono, fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase", color: "var(--mod-uptodate)", marginTop: 2 }}>
                      <span>Open · 12 min read →</span>
                      <button
                        className="dash-icon-button"
                        onClick={e => { e.preventDefault(); e.stopPropagation(); rerollPick(); }}
                        style={{ background: "none", border: "1px dashed var(--border)", color: T.ink3, padding: "2px 7px", borderRadius: 4, cursor: "pointer", fontFamily: T.mono, fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase" }}
                      >↻</button>
                    </div>
                  </div>
                </Link>
                {/* QB block pick card */}
                <Link className="dash-card-link" href={qbBlock.href} style={{ textDecoration: "none", display: "block" }}>
                  <div className="dash-pick-card" style={{ borderRadius: 10, padding: "10px 12px", background: "linear-gradient(135deg, rgba(239,68,68,0.09), rgba(239,68,68,0.03))", border: "1px solid var(--border)", display: "flex", flexDirection: "column", gap: 6, cursor: "pointer", transition: "border-color .15s" }}>
                    <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                      <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.18em", textTransform: "uppercase", padding: "2px 7px", borderRadius: 4, color: "#fff", background: "var(--mod-qbank)" }}>QB</span>
                      <span style={{ fontFamily: T.mono, fontSize: 9, letterSpacing: "0.16em", textTransform: "uppercase", color: T.ink3 }}>Start random block</span>
                    </div>
                    <div style={{ fontFamily: T.serif, fontSize: 14, fontWeight: 500, color: T.ink, lineHeight: 1.3, letterSpacing: "-0.01em" }}>{qbBlock.label}</div>
                    <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontFamily: T.mono, fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase", color: "var(--mod-qbank)", marginTop: 2 }}>
                      <span>Start timed →</span>
                      <button
                        className="dash-icon-button"
                        onClick={e => { e.preventDefault(); e.stopPropagation(); shuffleQb(); }}
                        style={{ background: "none", border: "1px dashed var(--border)", color: T.ink3, padding: "2px 7px", borderRadius: 4, cursor: "pointer", fontFamily: T.mono, fontSize: 9, letterSpacing: "0.14em", textTransform: "uppercase" }}
                      >↻</button>
                    </div>
                  </div>
                </Link>
              </div>

              {/* Continue Reading widget */}
              <div className="dash-widget-card" style={{ background: T.card, border: "1px solid var(--border)", borderRadius: 14, padding: 18, display: "flex", flexDirection: "column", gap: 12, backdropFilter: "blur(8px)" }}>
                <div style={{ fontFamily: T.mono, fontSize: 9.5, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                  <span>Continue reading</span>
                  <a className="dash-view-all-link" href="#" style={{ fontSize: 9, color: T.ink3, textDecoration: "none", borderBottom: "1px dashed var(--border)" }}>View all</a>
                </div>
                <div style={{ display: "flex", flexDirection: "column", gap: 8, flex: 1 }}>
                  {recentItems.length > 0 ? recentItems.slice(0, 3).map(item => (
                    <Link className="dash-card-link" key={item.href} href={item.href} style={{ textDecoration: "none" }}>
                      <div className="dash-pick-card" style={{ background: "linear-gradient(135deg, rgba(15,118,110,0.08), rgba(99,102,241,0.06))", border: "1px solid #e3e9f1", borderRadius: 10, padding: 12, cursor: "pointer", transition: "transform .2s, border-color .2s" }}>
                        <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.18em", textTransform: "uppercase", padding: "2px 7px", borderRadius: 4, color: "#fff", background: T.accent, display: "inline-block", marginBottom: 6 }}>{item.tag}</span>
                        <div style={{ fontFamily: T.serif, fontSize: 15, fontWeight: 500, color: T.ink, lineHeight: 1.3 }}>{item.label}</div>
                      </div>
                    </Link>
                  )) : (
                    <>
                      {[
                        { tag: "UTD", title: "Management of heart failure with reduced ejection fraction", pct: 64, mc: "var(--mod-uptodate)", href: "/uptodate" },
                        { tag: "BOOK", title: "Harrison's · Chapter 308 — Glomerular diseases", pct: 22, mc: "var(--mod-library)", href: "/library" },
                      ].map(item => (
                        <Link className="dash-card-link" key={item.href} href={item.href} style={{ textDecoration: "none" }}>
                          <div className="dash-pick-card" style={{ background: "linear-gradient(135deg, rgba(15,118,110,0.08), rgba(99,102,241,0.06))", border: "1px solid #e3e9f1", borderRadius: 10, padding: 12, cursor: "pointer" }}>
                            <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.18em", textTransform: "uppercase", padding: "2px 7px", borderRadius: 4, color: "#fff", background: item.mc, display: "inline-block", marginBottom: 6 }}>{item.tag}</span>
                            <div style={{ fontFamily: T.serif, fontSize: 14, fontWeight: 500, color: T.ink, lineHeight: 1.3, marginBottom: 8 }}>{item.title}</div>
                            <div style={{ display: "flex", alignItems: "center", gap: 8, fontFamily: T.mono, fontSize: 9, color: T.ink3, letterSpacing: "0.1em", textTransform: "uppercase" }}>
                              <div className="dash-progress-bar"><div className="dash-progress-fill" style={{ width: `${item.pct}%` }} /></div>
                              <span>{item.pct}%</span>
                            </div>
                          </div>
                        </Link>
                      ))}
                    </>
                  )}
                </div>
              </div>

              {/* Pulse widget */}
              <div className="dash-widget-card dash-pulse-card" style={{ background: T.card, border: "1px solid var(--border)", borderRadius: 14, padding: 18, display: "flex", flexDirection: "column", gap: 12, backdropFilter: "blur(8px)" }}>
                <div style={{ fontFamily: T.mono, fontSize: 9.5, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                  <span>Pulse</span>
                  <span className="dash-live-dot" />
                </div>
                <div style={{ display: "flex", flexDirection: "column", flex: 1 }}>
                  {pulseList.map((entry, i) => (
                    <Link
                      className="dash-pulse-link"
                      key={i === 0 ? entry.animKey : `${entry.txt}-${i}`}
                      href={entry.href}
                      style={{
                        display: "flex", alignItems: "center", gap: 10,
                        padding: "8px 0",
                        borderBottom: i < pulseList.length - 1 ? "1px dashed #e3e9f1" : "none",
                        textDecoration: "none",
                        animation: i === 0 ? "pulse-entry 0.35s ease-out" : undefined,
                      }}
                    >
                      <span style={{ fontFamily: T.mono, fontSize: 8.5, letterSpacing: "0.16em", textTransform: "uppercase", padding: "2px 6px", borderRadius: 4, color: "#fff", background: entry.mc, flexShrink: 0 }}>{entry.tag}</span>
                      <span className="dash-pulse-text" style={{ flex: 1, color: T.ink2, fontFamily: T.serif, fontSize: 14, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{entry.txt}</span>
                      <span style={{ fontFamily: T.mono, fontSize: 9, letterSpacing: "0.1em", color: T.ink4, flexShrink: 0 }}>{entry.ts}</span>
                    </Link>
                  ))}
                </div>
              </div>

            </div>
          </section>

          {/* ── 03 · Quick actions ───────────────────────────── */}
          <section>
            <div style={{ display: "flex", alignItems: "baseline", justifyContent: "space-between", marginBottom: 10 }}>
              <div style={{ fontFamily: T.mono, fontSize: 10, letterSpacing: "0.22em", textTransform: "uppercase", color: T.ink3, display: "flex", alignItems: "center", gap: 8 }}>
                <span style={{ color: T.accent }}>03</span> Quick actions
              </div>
            </div>
            <div className="dash-quick-grid" style={{ display: "grid", gridTemplateColumns: "repeat(4,1fr)", gap: 10 }}>
              {([
                { icon: <><path d="M12 5v14M5 12h14"/></>, label: "New note", sub: "⌘ N", href: "/chat" },
                { icon: <><path d="M12 3c5 0 9 3.4 9 7.6 0 4.2-4 7.6-9 7.6-1.4 0-2.7-.2-3.9-.7L3 20l1.6-4.2C3.6 14.3 3 12.5 3 10.6 3 6.4 7 3 12 3z"/></>, label: "Ask the assistant", sub: "⌘ J", href: "/chat" },
                { icon: <><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></>, label: "Study timer", sub: "Persists across pages", href: "#" },
                { icon: <><path d="M5 3h14v18l-7-4-7 4z"/></>, label: "Bookmarks", sub: "Saved articles", href: "/library" },
              ] as const).map(qa => (
                <Link
                  className="dash-quick-action"
                  key={qa.label}
                  href={qa.href}
                  style={{
                    background: "rgba(255,255,255,0.78)", border: "1px solid var(--border)",
                    borderRadius: 10, padding: "12px 14px",
                    display: "flex", alignItems: "center", gap: 10,
                    cursor: "pointer", textDecoration: "none", color: "inherit",
                    transition: "all .18s",
                  }}
                  onMouseEnter={e => {
                    const el = e.currentTarget as HTMLElement;
                    el.style.background = "#fff"; el.style.borderColor = T.accent;
                    el.style.transform = "translateY(-1px)"; el.style.boxShadow = "0 4px 14px rgba(15,23,42,0.06)";
                  }}
                  onMouseLeave={e => {
                    const el = e.currentTarget as HTMLElement;
                    el.style.background = "rgba(255,255,255,0.78)"; el.style.borderColor = "var(--border)";
                    el.style.transform = ""; el.style.boxShadow = "";
                  }}
                >
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke={T.accent} strokeWidth="1.7" style={{ flexShrink: 0 }}>
                    {qa.icon}
                  </svg>
                  <div>
                    <div style={{ fontFamily: T.serif, fontSize: 14, fontWeight: 500, color: T.ink, lineHeight: 1.2 }}>{qa.label}</div>
                    <div style={{ fontFamily: T.mono, fontSize: 9, letterSpacing: "0.12em", textTransform: "uppercase", color: T.ink4, marginTop: 2 }}>{qa.sub}</div>
                  </div>
                </Link>
              ))}
            </div>
          </section>

        </div>
      </div>
    </>
  );
}
