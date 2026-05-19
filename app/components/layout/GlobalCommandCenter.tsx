"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { getBackendUrl } from "@/lib/api";
import { isCalculatorResult, openCalculatorResult } from "@/lib/calculatorLaunch";
import { openFirstAid } from "@/components/firstaid/FirstAidSnippet";
import {
  readReferenceLayerEnabled,
  setReferenceLayerEnabled,
} from "@/components/common/useReferenceLayerEnabled";
import { useDarkMode } from "@/components/common/useDarkMode";

type Panel = "commands" | "calculators" | "labs" | "search" | "help" | null;

const LAB_GROUPS = [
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

interface SearchResult {
  id: string | number;
  title: string;
  subtitle?: string;
  href?: string;
  scope?: string;
  kind?: string;
  firstaid_refs?: FirstAidRef[];
}
interface FirstAidRef {
  heading_id: number;
  title: string;
  page?: number;
  hierarchy?: string;
}

function firstAidHeadingIds(item: SearchResult) {
  const refIds = item.firstaid_refs?.map(ref => Number(ref.heading_id)).filter(id => Number.isFinite(id) && id > 0) || [];
  if (refIds.length) return refIds;
  const raw = `${item.href || ""} ${item.id || ""}`;
  const headingId = Number(raw.match(/firstaid-(\d+)/)?.[1] || raw.match(/heading_id=(\d+)/)?.[1] || (item.scope === "firstaid" ? item.id : ""));
  return Number.isFinite(headingId) && headingId > 0 ? [headingId] : [];
}

function selectedText() {
  if (typeof window === "undefined") return "";
  return String(window.getSelection?.() || "").replace(/\s+/g, " ").trim().slice(0, 180);
}

function isEditableTarget(target: EventTarget | null) {
  const el = target instanceof HTMLElement ? target : null;
  if (!el) return false;
  const tag = el.tagName.toLowerCase();
  return tag === "input" || tag === "textarea" || tag === "select" || el.isContentEditable || !!el.closest("[contenteditable='true']");
}

export default function GlobalCommandCenter() {
  const router = useRouter();
  const [panel, setPanel] = useState<Panel>(null);
  const [query, setQuery] = useState("");
  const [labQuery, setLabQuery] = useState("");
  const [results, setResults] = useState<SearchResult[]>([]);
  const [status, setStatus] = useState("Type a term and press Enter");
  const [calcSlots, setCalcSlots] = useState<{ target: string; label: string }[]>([]);
  const [calcQuery, setCalcQuery] = useState("");
  const [calcResults, setCalcResults] = useState<SearchResult[]>([]);
  const [calcStatus, setCalcStatus] = useState("Search all MDCalc/Lexi calculators");
  const [underlinesOn, setUnderlinesOn] = useState(true);
  const [darkModeOn, setDarkModeOn] = useDarkMode();
  const sequenceRef = useRef("");
  const sequenceTimerRef = useRef<number | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  // Load the shared reference-layer preference from localStorage on mount.
  useEffect(() => {
    setUnderlinesOn(readReferenceLayerEnabled());
  }, []);

  const toggleUnderlines = useCallback((next: boolean) => {
    setUnderlinesOn(next);
    setReferenceLayerEnabled(next);
  }, []);

  function clearSequence() {
    sequenceRef.current = "";
    if (sequenceTimerRef.current) window.clearTimeout(sequenceTimerRef.current);
    sequenceTimerRef.current = null;
  }

  const openRoute = useCallback((href: string, title: string) => {
    window.dispatchEvent(new CustomEvent("TabBar:open", { detail: { href, title } }));
    router.push(href);
    setPanel(null);
  }, [router]);

  const openSearch = useCallback((initial = "") => {
    setQuery(initial);
    setResults([]);
    setStatus(initial ? "Press Enter to search" : "Type a term and press Enter");
    setPanel("search");
  }, []);

  const createAnkiCard = useCallback(() => {
    window.dispatchEvent(new CustomEvent("medos:create-anki-card"));
    setPanel(null);
  }, []);

  const readCalcSlots = useCallback(() => {
    const defaults = ["egfr", "cockcroft", "anion_gap", "aa_gradient", "cha2ds2", "wells_pe", "curb65", "meld", "gcs", "bmi"].map(id => `native:${id}`);
    const targets = window.medosCalc?.readShortcutTargets?.() || (() => {
      try {
        const parsed = JSON.parse(window.localStorage.getItem("medos.calc.shortcuts.v1") || "null");
        return Array.isArray(parsed) ? defaults.map((fallback, i) => typeof parsed[i] === "string" && parsed[i] ? parsed[i] : fallback) : defaults;
      } catch {
        return defaults;
      }
    })();
    setCalcSlots(targets.slice(0, 10).map((target, index) => ({
      target,
      label: window.medosCalc?.targetLabel?.(target) || `Calculator ${index === 9 ? 0 : index + 1}`,
    })));
  }, []);

  const openCalculators = useCallback(() => {
    readCalcSlots();
    setPanel("calculators");
  }, [readCalcSlots]);

  const openCalcResultAndClose = useCallback((item: SearchResult) => {
    setPanel(null);
    openCalculatorResult({ ...item, scope: item.scope || "calc", kind: item.kind || "calculator" });
  }, []);

  const commands = useMemo(() => [
    { id: "search", label: "Global search", keys: "/ or g s", run: () => openSearch(selectedText()) },
    { id: "dashboard", label: "Open dashboard", keys: "g d", run: () => openRoute("/", "Dashboard") },
    { id: "anki", label: "Open Anki", keys: "g n", run: () => openRoute("/anki", "Anki") },
    { id: "anki-card", label: "Add Anki card", keys: "g m", run: createAnkiCard },
    { id: "calculators", label: "Clinical calculators", keys: "g c", run: openCalculators },
    { id: "labs", label: "Labs reference", keys: "g l", run: () => setPanel("labs") },
    { id: "uptodate", label: "Open UpToDate", keys: "g u", run: () => openRoute("/uptodate", "UpToDate") },
    { id: "amboss", label: "Open AMBOSS", keys: "g a", run: () => openRoute("/amboss", "AMBOSS") },
    { id: "qbank", label: "Open Q-Bank", keys: "g q", run: () => openRoute("/qbank", "Q-Bank") },
    { id: "center", label: "Command center", keys: "g k", run: () => setPanel("commands") },
    { id: "help", label: "Shortcut help", keys: "?", run: () => setPanel("help") },
  ], [createAnkiCard, openCalculators, openRoute, openSearch]);

  const runSearch = useCallback(async (term = query) => {
    const q = term.trim();
    if (!q) return;
    setStatus("Searching...");
    try {
      const params = new URLSearchParams({ q, scopes: "all", grouped: "false", limit: "18" });
      const data = await fetch(`${getBackendUrl()}/search?${params}`, { cache: "no-store" }).then(r => r.json());
      const next = Array.isArray(data.results) ? data.results : [];
      setResults(next);
      setStatus(next.length ? `${next.length} results` : "No results");
    } catch {
      setResults([]);
      setStatus("Search backend unavailable");
    }
  }, [query]);

  useEffect(() => {
    const handleOpenSearch = (event: Event) => {
      const detail = (event as CustomEvent<{ query?: string; run?: boolean }>).detail ?? {};
      const q = (detail.query ?? selectedText()).trim();
      openSearch(q);
      if (q && detail.run !== false) void runSearch(q);
    };
    window.addEventListener("medos:open-search", handleOpenSearch);
    return () => window.removeEventListener("medos:open-search", handleOpenSearch);
  }, [openSearch, runSearch]);

  useEffect(() => {
    if (panel === "search" || panel === "commands" || panel === "calculators" || panel === "labs") {
      window.setTimeout(() => inputRef.current?.focus(), 20);
    }
  }, [panel]);

  useEffect(() => {
    readCalcSlots();
    const removeLauncher = () => document.getElementById("medos-calc-launcher")?.remove();
    removeLauncher();
    const sync = () => readCalcSlots();
    window.addEventListener("medos:calc-runtime-ready", sync);
    window.addEventListener("medos:calc-shortcuts-changed", sync);
    const observer = new MutationObserver(removeLauncher);
    observer.observe(document.body, { childList: true, subtree: true });
    return () => {
      window.removeEventListener("medos:calc-runtime-ready", sync);
      window.removeEventListener("medos:calc-shortcuts-changed", sync);
      observer.disconnect();
    };
  }, [readCalcSlots]);

  useEffect(() => {
    if (panel !== "calculators") return;
    const q = calcQuery.trim();
    if (q.length < 2) {
      setCalcResults([]);
      setCalcStatus(q ? "Type at least 2 characters" : "Search all MDCalc/Lexi calculators");
      return;
    }
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      setCalcStatus("Searching calculators...");
      try {
        const params = new URLSearchParams({ q, limit: "8" });
        const data = await fetch(`/api/lexi-calc/list?${params}`, { cache: "no-store", signal: controller.signal }).then(r => r.json());
        const next = Array.isArray(data.results) ? data.results : [];
        setCalcResults(next);
        setCalcStatus(next.length ? `${next.length} calculator matches` : "No calculator matches");
      } catch (err) {
        if ((err as Error).name !== "AbortError") {
          setCalcResults([]);
          setCalcStatus("Calculator search unavailable");
        }
      }
    }, 120);
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [calcQuery, panel]);

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (event.repeat) return;
      if (event.key === "Escape" && panel) {
        event.preventDefault();
        setPanel(null);
        return;
      }
      if (isEditableTarget(event.target)) return;
      if (event.ctrlKey || event.altKey || event.metaKey) return;

      const key = event.key === "?" ? "?" : String(event.key || "").toLowerCase();
      if (key === "/") {
        event.preventDefault();
        openSearch(selectedText());
        return;
      }
      if (key === "?") {
        event.preventDefault();
        setPanel("help");
        return;
      }
      if (sequenceRef.current === "g") {
        event.preventDefault();
        const command = commands.find(c => c.keys.includes(`g ${key}`));
        clearSequence();
        command?.run();
        return;
      }
      if (key === "g") {
        event.preventDefault();
        sequenceRef.current = "g";
        if (sequenceTimerRef.current) window.clearTimeout(sequenceTimerRef.current);
        sequenceTimerRef.current = window.setTimeout(clearSequence, 1200);
      }
    }
    window.addEventListener("keydown", onKeyDown, true);
    return () => {
      window.removeEventListener("keydown", onKeyDown, true);
      clearSequence();
    };
  }, [commands, openSearch, panel]);

  const filteredLabs = LAB_GROUPS.map(group => ({
    ...group,
    items: group.items.filter(([name, range]) => `${name} ${range}`.toLowerCase().includes(labQuery.toLowerCase())),
  })).filter(group => group.items.length);

  return (
    <>
      <style>{`
        #medos-calc-launcher{display:none!important}
        @media (max-width: 768px) { .global-command-launcher { display: none !important; } }
      `}</style>
      <button className="global-command-launcher" type="button" onClick={() => setPanel("commands")} title="Command center" style={launcherStyle}>
        ⌘
      </button>
      {panel && (
        <section style={windowStyle}>
          <div style={titleStyle}>
            <strong>{panel === "calculators" ? "Clinical calculators" : panel === "labs" ? "Labs reference" : panel === "search" ? "Global search" : panel === "help" ? "Shortcut help" : "Command center"}</strong>
            <button onClick={() => setPanel(null)} style={titleButtonStyle}>×</button>
          </div>
          <div style={bodyStyle}>
            {panel === "commands" && (
              <>
                <div style={searchRowStyle}>
                  <input ref={inputRef} value={query} onChange={e => setQuery(e.target.value)} onKeyDown={e => { if (e.key === "Enter") { setPanel("search"); runSearch(query); } }} placeholder="Search MedOS, or choose a command" style={inputStyle} />
                  <button onClick={() => { setPanel("search"); runSearch(query); }} style={primaryButtonStyle}>Search</button>
                </div>
                <div style={gridStyle}>
                  {commands.map(command => (
                    <button key={command.id} onClick={command.run} style={commandButtonStyle}>
                      <span>{command.label}</span><kbd style={kbdStyle}>{command.keys}</kbd>
                    </button>
                  ))}
                </div>
                <div style={settingsPanelStyle}>
                  <div style={settingRowStyle}>
                    <div>
                      <span style={settingLabelStyle}>Dark mode</span>
                      <span style={settingHintStyle}>Use dark surfaces across the MedOS workspace</span>
                    </div>
                    <Switch checked={darkModeOn} onChange={setDarkModeOn} />
                  </div>
                  {/* Reference hover tooltip toggle */}
                  <div style={settingRowStyle}>
                    <div>
                      <span style={settingLabelStyle}>Reference hover tooltips</span>
                      <span style={settingHintStyle}>Highlight medical terms across readers and open quick reference cards</span>
                    </div>
                    <Switch checked={underlinesOn} onChange={toggleUnderlines} />
                  </div>
                </div>
              </>
            )}
            {panel === "search" && (
              <>
                <div style={searchRowStyle}>
                  <input ref={inputRef} value={query} onChange={e => setQuery(e.target.value)} onKeyDown={e => { if (e.key === "Enter") runSearch(); }} placeholder="Search UpToDate, AMBOSS, books, Q-Bank, calculators" style={inputStyle} />
                  <button onClick={() => runSearch()} style={primaryButtonStyle}>Search</button>
                </div>
                <p style={mutedStyle}>{status}</p>
                <div style={{ display: "grid", gap: 6 }}>
                  {results.map((item, index) => (
                    <button
                      key={`${item.href || item.id}:${index}`}
                      onClick={() => {
                        const headingIds = firstAidHeadingIds(item);
                        if (headingIds.length) {
                          setPanel(null);
                          openFirstAid(headingIds[0], headingIds, item.title);
                          return;
                        }
                        if (isCalculatorResult(item)) {
                          setPanel(null);
                          openCalculatorResult(item);
                          return;
                        }
                        if (item.href) openRoute(item.href, item.title);
                      }}
                      style={resultButtonStyle}
                    >
                      <strong>{item.title}</strong>
                      <small>{item.subtitle || item.scope || item.kind}</small>
                    </button>
                  ))}
                </div>
              </>
            )}
            {panel === "calculators" && (
              <>
                <div style={sectionHeaderStyle}>
                  <span>Open any calculator</span>
                  <button onClick={() => openRoute("/calculators", "Calculators")} style={secondaryButtonStyle}>Manage</button>
                </div>
                <div style={searchRowStyle}>
                  <input
                    ref={inputRef}
                    value={calcQuery}
                    onChange={e => setCalcQuery(e.target.value)}
                    onKeyDown={e => {
                      if (e.key === "Enter" && calcResults[0]) openCalcResultAndClose(calcResults[0]);
                    }}
                    placeholder="Search calculators"
                    style={inputStyle}
                  />
                  <button
                    onClick={() => calcResults[0] ? openCalcResultAndClose(calcResults[0]) : undefined}
                    style={primaryButtonStyle}
                  >
                    Open
                  </button>
                </div>
                <p style={mutedStyle}>{calcStatus}</p>
                {calcResults.length > 0 && (
                  <div style={{ display: "grid", gap: 6, marginBottom: 14 }}>
                    {calcResults.map((item, index) => (
                      <button key={`${item.id}:${index}`} onClick={() => openCalcResultAndClose(item)} style={resultButtonStyle}>
                        <strong>{item.title}</strong>
                        <small>{item.subtitle || item.scope || item.kind || "Calculator"}</small>
                      </button>
                    ))}
                  </div>
                )}
                <div style={sectionHeaderStyle}>
                  <span>Calculator shortcuts</span>
                </div>
                <div style={gridStyle}>
                  {calcSlots.map((slot, index) => (
                    <button
                      key={`${slot.target}:${index}`}
                      onClick={() => window.medosCalc?.openTarget?.(slot.target)}
                      style={commandButtonStyle}
                    >
                      <span>{slot.label}</span>
                      <kbd style={kbdStyle}>{index === 9 ? 0 : index + 1}</kbd>
                    </button>
                  ))}
                </div>
                <p style={{ ...mutedStyle, marginTop: 12 }}>
                  Change these 10 slots from the calculator page. The same slots also work with Ctrl+Alt+1 through Ctrl+Alt+0.
                </p>
              </>
            )}
            {panel === "labs" && (
              <>
                <div style={searchRowStyle}>
                  <input ref={inputRef} value={labQuery} onChange={e => setLabQuery(e.target.value)} placeholder="Filter labs" style={inputStyle} />
                  <button onClick={() => navigator.clipboard?.writeText(filteredLabs.flatMap(g => g.items.map(([n, r]) => `${n}: ${r}`)).join("\n"))} style={primaryButtonStyle}>Copy</button>
                </div>
                <div style={{ display: "grid", gap: 10 }}>
                  {filteredLabs.map(group => (
                    <details key={group.name} open style={labGroupStyle}>
                      <summary style={labSummaryStyle}><strong>{group.name}</strong><small>{group.subtitle}</small></summary>
                      <div style={labGridStyle}>
                        {group.items.map(([name, range]) => <div key={name} style={labItemStyle}><span>{name}</span><b>{range}</b></div>)}
                      </div>
                    </details>
                  ))}
                </div>
              </>
            )}
            {panel === "help" && (
              <div style={{ display: "grid", gap: 8 }}>
                {commands.map(command => <div key={command.id} style={helpRowStyle}><kbd style={kbdStyle}>{command.keys}</kbd><span>{command.label}</span></div>)}
                <div style={helpRowStyle}><kbd style={kbdStyle}>Ctrl+Alt+1..0</kbd><span>Calculator shortcut slots</span></div>
              </div>
            )}
          </div>
        </section>
      )}
    </>
  );
}

function Switch({ checked, onChange }: { checked: boolean; onChange: (next: boolean) => void }) {
  return (
    <label style={toggleWrapStyle} title={checked ? "Turn off" : "Turn on"}>
      <input
        type="checkbox"
        checked={checked}
        onChange={event => onChange(event.target.checked)}
        style={{ position: "absolute", opacity: 0, width: 0, height: 0 }}
      />
      <span style={{
        ...toggleTrackStyle,
        background: checked ? "var(--accent)" : "var(--border-strong)",
      }}>
        <span style={{
          ...toggleThumbStyle,
          transform: checked ? "translateX(14px)" : "translateX(0)",
        }} />
      </span>
    </label>
  );
}

const launcherStyle: React.CSSProperties = {
  position: "fixed", right: 18, bottom: 18, zIndex: 10020, width: 42, height: 42,
  border: "1px solid rgba(148,163,184,.55)", borderRadius: 999, background: "rgba(15,23,42,.66)", color: "var(--bg-base)",
  fontSize: 18, fontWeight: 900, cursor: "pointer", boxShadow: "0 14px 34px rgba(15,23,42,.18)", opacity: 0.62,
  backdropFilter: "blur(8px)",
};
const windowStyle: React.CSSProperties = { position: "fixed", right: 24, bottom: 62, zIndex: 10030, width: "min(760px, calc(100vw - 72px))", maxHeight: "calc(100vh - 96px)", background: "var(--bg-base)", border: "1px solid var(--border)", borderRadius: 10, boxShadow: "0 24px 70px rgba(15,23,42,.28)", overflow: "hidden" };
const titleStyle: React.CSSProperties = { height: 44, display: "flex", alignItems: "center", gap: 8, padding: "0 14px", background: "var(--text-primary)", color: "var(--bg-base)" };
const titleButtonStyle: React.CSSProperties = { marginLeft: "auto", width: 30, height: 30, border: 0, background: "transparent", color: "inherit", cursor: "pointer", fontSize: 24 };
const bodyStyle: React.CSSProperties = { padding: 18, overflow: "auto", maxHeight: "calc(100vh - 150px)" };
const searchRowStyle: React.CSSProperties = { display: "grid", gridTemplateColumns: "minmax(0,1fr) auto", gap: 8, marginBottom: 12 };
const inputStyle: React.CSSProperties = { minWidth: 0, padding: "10px 12px", border: "1px solid var(--border)", borderRadius: 7, background: "var(--bg-card)", color: "var(--text-primary)", fontSize: 14 };
const primaryButtonStyle: React.CSSProperties = { padding: "10px 14px", border: "1px solid var(--text-primary)", borderRadius: 7, background: "var(--text-primary)", color: "var(--bg-base)", cursor: "pointer", fontWeight: 800 };
const secondaryButtonStyle: React.CSSProperties = { padding: "7px 10px", border: "1px solid var(--border)", borderRadius: 7, background: "var(--bg-card)", color: "var(--text-secondary)", cursor: "pointer", fontWeight: 800, fontSize: 12 };
const sectionHeaderStyle: React.CSSProperties = { display: "flex", alignItems: "center", justifyContent: "space-between", gap: 10, marginBottom: 10, color: "var(--text-secondary)", fontSize: 12, fontWeight: 800 };
const gridStyle: React.CSSProperties = { display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(240px,1fr))", gap: 8 };
const commandButtonStyle: React.CSSProperties = { display: "flex", alignItems: "center", justifyContent: "space-between", gap: 10, padding: "12px 14px", border: "1px solid var(--border)", borderRadius: 7, background: "var(--bg-card)", color: "var(--text-primary)", cursor: "pointer", textAlign: "left", fontWeight: 800 };
const kbdStyle: React.CSSProperties = { fontSize: 10, color: "var(--text-muted)", border: "1px solid var(--border)", borderRadius: 4, padding: "3px 6px", background: "var(--bg-base)", whiteSpace: "nowrap" };
const mutedStyle: React.CSSProperties = { margin: "0 0 10px", fontSize: 12, color: "var(--text-muted)" };
const resultButtonStyle: React.CSSProperties = { display: "grid", gap: 3, padding: "10px 12px", border: "1px solid var(--border)", borderRadius: 7, background: "var(--bg-card)", color: "var(--text-primary)", cursor: "pointer", textAlign: "left" };
const labGroupStyle: React.CSSProperties = { border: "1px solid var(--border)", borderRadius: 8, background: "var(--bg-card)", overflow: "hidden" };
const labSummaryStyle: React.CSSProperties = { display: "grid", gap: 3, padding: "13px 14px", cursor: "pointer", color: "var(--text-primary)" };
const labGridStyle: React.CSSProperties = { display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(220px,1fr))", gap: 6, padding: "0 12px 12px" };
const labItemStyle: React.CSSProperties = { display: "flex", justifyContent: "space-between", gap: 12, padding: "8px 9px", border: "1px solid var(--border)", borderRadius: 6, background: "var(--bg-base)", fontSize: 12 };
const helpRowStyle: React.CSSProperties = { display: "grid", gridTemplateColumns: "120px minmax(0,1fr)", gap: 10, alignItems: "center", padding: "8px 0", borderBottom: "1px solid var(--border)", color: "var(--text-secondary)", fontSize: 12 };
const settingsPanelStyle: React.CSSProperties = { display: "grid", gap: 0, marginTop: 14, paddingTop: 4, borderTop: "1px solid var(--border)" };
const settingRowStyle: React.CSSProperties = { display: "flex", alignItems: "center", justifyContent: "space-between", gap: 16, padding: "10px 0", borderBottom: "1px solid var(--border)" };
const settingLabelStyle: React.CSSProperties = { display: "block", fontSize: 13, fontWeight: 700, color: "var(--text-primary)", marginBottom: 2 };
const settingHintStyle: React.CSSProperties = { display: "block", fontSize: 11, color: "var(--text-muted)", lineHeight: 1.5 };
const toggleWrapStyle: React.CSSProperties = { position: "relative", display: "inline-flex", alignItems: "center", flexShrink: 0, cursor: "pointer" };
const toggleTrackStyle: React.CSSProperties = { display: "block", width: 32, height: 18, borderRadius: 999, transition: "background 0.18s" };
const toggleThumbStyle: React.CSSProperties = { position: "absolute", top: 3, left: 3, width: 12, height: 12, borderRadius: "50%", background: "#fff", boxShadow: "0 1px 3px rgba(0,0,0,0.25)", transition: "transform 0.18s" };
