"use client";
import { useState } from "react";
import { getBackendUrl } from "@/lib/api";
import type { DoseCalculation } from "@/types/drugs";

interface Props {
  drugId: number;
  initialOpen?: boolean;
  hideTrigger?: boolean;
  onClose?: () => void;
}

const confidenceColors = {
  high:   "var(--green, #22c55e)",
  medium: "var(--amber, #f59e0b)",
  low:    "var(--red, #ef4444)",
};

export default function DoseCalculator({ drugId, initialOpen = false, hideTrigger = false, onClose }: Props) {
  const [open, setOpen]             = useState(initialOpen);
  const [weight, setWeight]         = useState("");
  const [crcl, setCrcl]             = useState("");
  const [indication, setIndication] = useState("");
  const [result, setResult]         = useState<DoseCalculation | null>(null);
  const [loading, setLoading]       = useState(false);
  const [error, setError]           = useState<string | null>(null);

  const calculate = async () => {
    if (!weight || isNaN(parseFloat(weight))) return;
    setLoading(true);
    setError(null);
    setResult(null);
    try {
      const params = new URLSearchParams({ drug_id: String(drugId), weight_kg: weight });
      if (crcl) params.set("crcl", crcl);
      if (indication) params.set("indication", indication);
      const res = await fetch(`${getBackendUrl()}/drugs/calculate-dose?${params}`);
      if (!res.ok) {
        const e = await res.json();
        setError(e.detail || "Calculation failed");
        return;
      }
      setResult(await res.json());
    } catch { setError("Request failed"); } finally { setLoading(false); }
  };

  const close = () => {
    setOpen(false);
    onClose?.();
  };

  if (!open && !hideTrigger) {
    return (
      <button
        onClick={() => setOpen(true)}
        style={{
          display: "flex", alignItems: "center", gap: 6, padding: "6px 12px",
          fontSize: 12, fontWeight: 600, color: "var(--accent, #0ea5e9)",
          background: "rgba(14,165,233,0.08)", border: "1px dashed rgba(14,165,233,0.3)",
          borderRadius: 6, cursor: "pointer", marginTop: 12,
        }}
      >
        ⚗ Calculate Dose ▸
      </button>
    );
  }

  if (!open) return null;

  return (
    <div style={{
      marginTop: 12, padding: 14, borderRadius: 8,
      border: "1px solid var(--border)", background: "var(--bg-card)",
    }}>
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 12 }}>
        <span style={{ fontSize: 13, fontWeight: 700, color: "var(--text-primary)" }}>⚗ Dose Calculator</span>
        <button onClick={close} style={{
          background: "none", border: "none", cursor: "pointer",
          fontSize: 16, color: "var(--text-muted)",
        }}>✕</button>
      </div>

      <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 8, marginBottom: 10 }}>
        <label style={{ fontSize: 12 }}>
          <div style={{ color: "var(--text-muted)", marginBottom: 3 }}>Weight (kg) *</div>
          <input
            type="number" value={weight} onChange={e => setWeight(e.target.value)}
            placeholder="e.g. 70"
            style={inputStyle}
          />
        </label>
        <label style={{ fontSize: 12 }}>
          <div style={{ color: "var(--text-muted)", marginBottom: 3 }}>CrCl (mL/min)</div>
          <input
            type="number" value={crcl} onChange={e => setCrcl(e.target.value)}
            placeholder="blank = normal"
            style={inputStyle}
          />
        </label>
      </div>
      <label style={{ fontSize: 12, display: "block", marginBottom: 10 }}>
        <div style={{ color: "var(--text-muted)", marginBottom: 3 }}>Indication (optional)</div>
        <input
          type="text" value={indication} onChange={e => setIndication(e.target.value)}
          placeholder="e.g. Hypertension"
          style={{ ...inputStyle, width: "100%", boxSizing: "border-box" as const }}
        />
      </label>

      <button
        onClick={calculate} disabled={loading || !weight}
        style={{
          padding: "7px 18px", fontSize: 12, fontWeight: 700,
          background: loading ? "var(--border)" : "var(--accent)", color: "#fff",
          border: "none", borderRadius: 6, cursor: loading ? "default" : "pointer",
        }}
      >
        {loading ? "Calculating…" : "Calculate ▸"}
      </button>

      {error && (
        <div style={{ marginTop: 10, fontSize: 12, color: "var(--red, #ef4444)" }}>
          {error}
        </div>
      )}

      {result && (
        <div style={{ marginTop: 14, paddingTop: 12, borderTop: "1px solid var(--border)" }}>
          <div style={{ fontSize: 14, fontWeight: 700, color: "var(--text-primary)", marginBottom: 8 }}>
            {result.calculated.weight_adjusted || result.calculated.base_dose_text}
          </div>
          {result.calculated.frequency && (
            <div style={{ fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
              Frequency: {result.calculated.frequency}
            </div>
          )}
          {result.calculated.route && (
            <div style={{ fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
              Route: {result.calculated.route}
            </div>
          )}
          {result.calculated.renal_note && (
            <div style={{
              fontSize: 12, padding: "6px 10px", borderRadius: 6, marginBottom: 8,
              background: "rgba(245,158,11,0.08)", color: "#d97706", lineHeight: 1.5,
            }}>
              ⚠ Renal: {result.calculated.renal_note}
            </div>
          )}
          <div style={{ display: "flex", alignItems: "center", gap: 6, marginBottom: 8 }}>
            <span style={{ fontSize: 11, color: "var(--text-muted)" }}>Confidence:</span>
            <span style={{
              width: 8, height: 8, borderRadius: "50%",
              background: confidenceColors[result.calculated.confidence],
              display: "inline-block",
            }} />
            <span style={{
              fontSize: 11, fontWeight: 600,
              color: confidenceColors[result.calculated.confidence],
              textTransform: "capitalize",
            }}>{result.calculated.confidence}</span>
          </div>
          <div style={{
            fontSize: 11, color: "var(--text-muted)", fontStyle: "italic",
            lineHeight: 1.6, padding: "8px 10px", borderRadius: 6,
            background: "rgba(0,0,0,0.04)", borderLeft: "2px solid var(--border)",
          }}>
            ⚠ {result.disclaimer}
          </div>
        </div>
      )}
    </div>
  );
}

const inputStyle: React.CSSProperties = {
  padding: "6px 10px", fontSize: 12, width: "100%",
  background: "var(--bg-card)", border: "1px solid var(--border)",
  borderRadius: 6, color: "var(--text-primary)", outline: "none",
  boxSizing: "border-box",
};
