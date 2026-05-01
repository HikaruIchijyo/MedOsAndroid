"use client";
import { useState } from "react";
import type { DrugProfile, DrugQuickInfo } from "@/types/drugs";
import DrugSectionTab, { DrugSectionContent } from "./DrugSectionTab";
import DoseCalculator from "./DoseCalculator";

interface Props {
  drug: DrugProfile;
  onClose: () => void;
  onAddToCompare: (drug: DrugQuickInfo) => void;
  isInCompareList: boolean;
}

const TABS = [
  { key: "dosing",        label: "Dosing" },
  { key: "adverse",       label: "Adverse FX" },
  { key: "interactions",  label: "Interactions" },
  { key: "pharmacology",  label: "Pharmacology" },
  { key: "monitoring",    label: "Monitoring" },
  { key: "supplies",      label: "Supplies" },
];

export default function DrugDetailModal({ drug, onClose, onAddToCompare, isInCompareList }: Props) {
  const [activeTab, setActiveTab] = useState("dosing");
  const [bbwExpanded, setBbwExpanded] = useState(false);
  const [doseOpen, setDoseOpen] = useState(false);

  const bbwSection = drug.sections.black_box_warning;
  const bbwText    = bbwSection?.text || drug.quick_info.bbw_snippet || "";

  const toQuickInfo = (): DrugQuickInfo => ({
    drug_id:          drug.drug_id,
    generic_name:     drug.generic_name,
    brand_names:      drug.brand_names.join(", "),
    drug_class:       drug.drug_class.join(" | "),
    dose_snippet:     drug.quick_info.dose_snippet,
    bbw_snippet:      drug.quick_info.bbw_snippet,
    regulatory_status: drug.regulatory_status,
    has_black_box:    drug.has_black_box,
    href:             `/drugs?id=${drug.drug_id}`,
  });

  return (
    <div className="drug-detail-modal" style={{
      display: "flex", flexDirection: "column", height: "100%",
      background: "var(--bg-card)", borderLeft: "1px solid var(--border)",
      overflow: "hidden",
    }}>
      {/* ── Header ── */}
      <div style={{
        padding: "14px 16px 12px", borderBottom: "1px solid var(--border)",
        background: "var(--bg-panel, var(--bg-card))",
      }}>
        <div style={{ display: "flex", alignItems: "flex-start", justifyContent: "space-between", gap: 10 }}>
          <div style={{ flex: 1, minWidth: 0 }}>
            <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="18" height="18"
                   style={{ color: "var(--accent)", flexShrink: 0 }}>
                <rect x="3" y="10" width="18" height="11" rx="2"/>
                <path d="M8 10V6a4 4 0 0 1 8 0v4"/>
                <line x1="12" y1="14" x2="12" y2="17"/>
              </svg>
              <h2 style={{ margin: 0, fontSize: 18, fontWeight: 700, color: "var(--text-primary)" }}>
                {drug.generic_name}
              </h2>
              <span style={{
                fontSize: 9, fontWeight: 700, padding: "2px 6px", borderRadius: 4,
                background: "rgba(99,102,241,0.1)", color: "#818cf8",
              }}>{drug.regulatory_status}</span>
              {drug.is_generic_available && (
                <span style={{
                  fontSize: 9, fontWeight: 700, padding: "2px 6px", borderRadius: 4,
                  background: "rgba(34,197,94,0.1)", color: "var(--green, #22c55e)",
                }}>Generic ✓</span>
              )}
            </div>

            {drug.brand_names.length > 0 && (
              <div style={{ fontSize: 12, color: "var(--text-muted)", marginTop: 4 }}>
                {drug.brand_names.slice(0, 5).join(" · ")}
              </div>
            )}

            {drug.drug_class.length > 0 && (
              <div style={{ display: "flex", gap: 4, flexWrap: "wrap", marginTop: 6 }}>
                {drug.drug_class.slice(0, 3).map((cls, i) => (
                  <span key={i} style={{
                    fontSize: 10, fontWeight: 600, padding: "2px 7px", borderRadius: 4,
                    background: "rgba(245,158,11,0.1)", color: "#d97706",
                  }}>{cls}</span>
                ))}
              </div>
            )}
          </div>

          {/* Action buttons */}
          <div style={{ display: "flex", gap: 6, flexShrink: 0 }}>
            <button
              onClick={() => setDoseOpen(v => !v)}
              style={{
                fontSize: 11, fontWeight: 700, padding: "5px 8px",
                background: doseOpen ? "var(--accent)" : "rgba(14,165,233,0.08)",
                color: doseOpen ? "#fff" : "var(--accent)",
                border: "1px solid rgba(14,165,233,0.3)", borderRadius: 6, cursor: "pointer",
              }}
            >Calculate Dose</button>
            {drug.utd_topic_id && (
              <a
                href={`/uptodate?t=${drug.utd_topic_id}`}
                style={{
                  fontSize: 11, fontWeight: 600, padding: "5px 8px",
                  background: "rgba(0,133,124,0.1)", color: "#00857c",
                  border: "1px solid rgba(0,133,124,0.25)", borderRadius: 6, cursor: "pointer",
                  textDecoration: "none",
                }}
              >UTD</a>
            )}
            {drug.related_links.filter(link => link.source !== "utd").slice(0, 2).map(link => (
              <a
                key={`${link.source}:${link.href}`}
                href={link.href}
                style={{
                  fontSize: 11, fontWeight: 600, padding: "5px 8px",
                  background: "rgba(99,102,241,0.08)", color: "#818cf8",
                  border: "1px solid rgba(99,102,241,0.22)", borderRadius: 6, cursor: "pointer",
                  textDecoration: "none",
                }}
              >{link.source.toUpperCase()}</a>
            ))}
            <button
              onClick={() => onAddToCompare(toQuickInfo())}
              style={{
                fontSize: 11, fontWeight: 600, padding: "5px 8px",
                background: isInCompareList ? "var(--accent)" : "transparent",
                color: isInCompareList ? "#fff" : "var(--text-muted)",
                border: `1px solid ${isInCompareList ? "var(--accent)" : "var(--border)"}`,
                borderRadius: 6, cursor: "pointer",
              }}
            >{isInCompareList ? "✓ In Compare" : "+ Compare"}</button>
            <button
              onClick={onClose}
              style={{
                fontSize: 14, fontWeight: 700, padding: "5px 8px",
                background: "transparent", color: "var(--text-muted)",
                border: "1px solid var(--border)", borderRadius: 6, cursor: "pointer",
              }}
            >✕</button>
          </div>
        </div>
        {doseOpen && (
          <div style={{ marginTop: 10 }}>
            <DoseCalculator
              drugId={drug.drug_id}
              initialOpen
              hideTrigger
              onClose={() => setDoseOpen(false)}
            />
          </div>
        )}
      </div>

      {/* ── BBW Banner (always above tabs) ── */}
      {drug.has_black_box && bbwText && (
        <div className="drug-bbw-banner" style={{ margin: "10px 14px 0" }}>
          <div className="bbw-label">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" width="12" height="12">
              <path d="m10.29 3.86-8.71 15.07a1 1 0 0 0 .88 1.5h17.42a1 1 0 0 0 .88-1.5L11.71 3.86a1 1 0 0 0-1.42 0z"/>
              <line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/>
            </svg>
            Black Box Warning
          </div>
          <div style={{ fontSize: 12, color: "var(--text-secondary)", lineHeight: 1.6 }}>
            {bbwExpanded
              ? (bbwSection ? <DrugSectionContent section={bbwSection} /> : bbwText)
              : <>{bbwText.slice(0, 280)}{bbwText.length > 280 ? "…" : ""}</>
            }
          </div>
          {bbwText.length > 280 && (
            <button
              onClick={() => setBbwExpanded(e => !e)}
              style={{
                marginTop: 6, fontSize: 11, fontWeight: 600,
                color: "var(--red, #ef4444)", background: "none", border: "none",
                cursor: "pointer", padding: 0,
              }}
            >{bbwExpanded ? "Show less ▲" : "Show more ▾"}</button>
          )}
        </div>
      )}

      {/* ── Tabs ── */}
      <div style={{
        display: "flex", gap: 0, borderBottom: "1px solid var(--border)",
        overflowX: "auto", flexShrink: 0, padding: "0 14px", marginTop: 10,
      }}>
        {TABS.map(tab => (
          <button
            key={tab.key}
            onClick={() => setActiveTab(tab.key)}
            style={{
              padding: "7px 14px", fontSize: 12, fontWeight: 600,
              background: "none", border: "none", cursor: "pointer",
              color: activeTab === tab.key ? "var(--accent)" : "var(--text-muted)",
              borderBottom: activeTab === tab.key ? "2px solid var(--accent)" : "2px solid transparent",
              whiteSpace: "nowrap", transition: "color 0.12s",
            }}
          >{tab.label}</button>
        ))}
      </div>

      {/* ── Tab content (scrollable) ── */}
      <div style={{ flex: 1, overflowY: "auto", padding: "14px 16px" }}>
        {activeTab === "dosing" && (
          <div>
            <DrugSectionTab section={drug.sections.adult_dosing}       label="Adult Dosing" />
            <DrugSectionTab section={drug.sections.adult_dosing_elderly} label="Elderly Dosing" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.pediatric_dosing}   label="Pediatric Dosing" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.renal_dosing}       label="Renal Dosing" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.hepatic_dosing}     label="Hepatic Dosing" defaultExpanded={false} />
          </div>
        )}

        {activeTab === "adverse" && (
          <div>
            <DrugSectionTab section={drug.sections.adverse_effects} />
          </div>
        )}

        {activeTab === "interactions" && (
          <div>
            <div style={{ marginBottom: 12 }}>
              <div className="severity-contraindicated drug-section-badge" style={{ marginBottom: 8, padding: "3px 10px", borderRadius: 6, fontSize: 10, fontWeight: 800 }}>
                ⛔ Contraindicated
              </div>
              <DrugSectionTab section={drug.sections.interactions_contraindicated} />
            </div>
            <div style={{ marginBottom: 12 }}>
              <div className="severity-major drug-section-badge" style={{ marginBottom: 8, padding: "3px 10px", borderRadius: 6, fontSize: 10, fontWeight: 800 }}>
                ⚠ Major
              </div>
              <DrugSectionTab section={drug.sections.interactions_major} />
            </div>
            <div>
              <div className="severity-moderate drug-section-badge" style={{ marginBottom: 8, padding: "3px 10px", borderRadius: 6, fontSize: 10, fontWeight: 800 }}>
                ℹ Moderate
              </div>
              <DrugSectionTab section={drug.sections.interactions_moderate} />
            </div>
          </div>
        )}

        {activeTab === "pharmacology" && (
          <div>
            <DrugSectionTab section={drug.sections.mechanism}        label="Mechanism of Action" />
            <DrugSectionTab section={drug.sections.pharmacokinetics} label="Pharmacokinetics" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.absorption}       label="Absorption" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.distribution}     label="Distribution" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.metabolism}       label="Metabolism" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.excretion}        label="Excretion" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.half_life}        label="Half-Life" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.pregnancy}        label="Pregnancy" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.breast_feeding}   label="Breast Feeding" defaultExpanded={false} />
          </div>
        )}

        {activeTab === "monitoring" && (
          <div>
            <DrugSectionTab section={drug.sections.monitoring}     />
            <DrugSectionTab section={drug.sections.contraindications} label="Contraindications" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.precautions}       label="Warnings / Precautions" defaultExpanded={false} />
          </div>
        )}

        {activeTab === "supplies" && (
          <div>
            <DrugSectionTab section={drug.sections.how_supplied}         label="How Supplied" />
            <DrugSectionTab section={drug.sections.administration}       label="Administration" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.indications}          label="Indications" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.toxicology_effects}   label="Toxicology: Effects" defaultExpanded={false} />
            <DrugSectionTab section={drug.sections.toxicology_treatment} label="Toxicology: Treatment" defaultExpanded={false} />

            {drug.icd_codes.length > 0 && (
              <div style={{ marginTop: 12 }}>
                <div style={{ fontSize: 11, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase",
                               letterSpacing: "0.06em", marginBottom: 6 }}>ICD Codes</div>
                <div style={{ display: "flex", flexWrap: "wrap", gap: 4 }}>
                  {drug.icd_codes.map((c, i) => (
                    <span key={i} style={{
                      fontSize: 11, padding: "2px 7px", borderRadius: 4, fontFamily: "monospace",
                      background: "rgba(99,102,241,0.08)", color: "#818cf8",
                    }}>{c.icd10 || c.icd9}</span>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
