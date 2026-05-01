"use client";
import { useState, useEffect } from "react";
import { getBackendUrl } from "@/lib/api";

interface HealthData {
  rag: boolean;
  chunks: number;
  nvidia_model: string | null;
  gemini: boolean;
  books: number;
  diseases: number;
  corpora: { utd: boolean; amboss: boolean; cliniccons?: boolean; harrisons?: boolean };
  models_available: string[];
}

export default function StatusBar() {
  const [health, setHealth] = useState<HealthData | null>(null);
  const [online, setOnline] = useState<boolean | null>(null);

  useEffect(() => {
    let cancelled = false;
    async function poll() {
      try {
        const r = await fetch(`${getBackendUrl()}/health`, { cache: "no-store" });
        if (!r.ok) throw new Error("not ok");
        const d: HealthData = await r.json();
        if (!cancelled) {
          setHealth(d);
          setOnline(true);
          window.dispatchEvent(new CustomEvent("medos:backend-health", { detail: { online: true } }));
        }
      } catch {
        if (!cancelled) {
          setHealth(null);
          setOnline(false);
          window.dispatchEvent(new CustomEvent("medos:backend-health", { detail: { online: false } }));
        }
      }
    }
    poll();
    const id = setInterval(poll, 30_000);
    return () => { cancelled = true; clearInterval(id); };
  }, []);

  const modelLabel = health?.nvidia_model
    ? health.nvidia_model.split("/").pop() ?? health.nvidia_model
    : health?.gemini ? "gemini-1.5-flash" : "no model";

  const corpusFlags = health ? [
    health.corpora.utd && "UTD",
    health.corpora.amboss && "AMBOSS",
    (health.corpora.cliniccons || health.corpora.harrisons) && "Cliniccons",
  ].filter(Boolean) : [];

  return (
    <div className="app-statusbar" style={{
      gridRow: 3,
      gridColumn: 2,
      display: "flex",
      alignItems: "center",
      justifyContent: "space-between",
      padding: "0 20px",
      borderTop: "1px solid var(--border)",
      background: "rgba(244,247,251,0.85)",
      backdropFilter: "blur(8px)",
      WebkitBackdropFilter: "blur(8px)",
      fontFamily: "var(--font-mono)",
      fontSize: 9,
      letterSpacing: "0.18em",
      textTransform: "uppercase",
      color: "var(--text-muted)",
      zIndex: 9,
    }}>
      <style>{`@media(max-width:640px){.app-statusbar{display:none!important}}`}</style>
      <div className="app-statusbar-primary" style={{ display: "flex", alignItems: "center", gap: 8 }}>
        <span style={{
          display: "inline-block",
          width: 5, height: 5,
          borderRadius: "50%",
          background: online === null ? "var(--amber)" : online ? "var(--accent)" : "var(--red)",
          boxShadow: online ? "0 0 5px var(--accent)" : "none",
          flexShrink: 0,
          transition: "background .4s",
        }} />
        {online === null ? "connecting…" : online ? "backend online" : "backend offline"}

        {online && health && (
          <>
            <span style={{ color: "var(--border-strong)" }}>·</span>
            {health.rag ? "RAG ready" : "RAG offline"}

            {health.chunks > 0 && (
              <>
                <span style={{ color: "var(--border-strong)" }}>·</span>
                {health.chunks.toLocaleString()} chunks
              </>
            )}

            {corpusFlags.length > 0 && (
              <>
                <span style={{ color: "var(--border-strong)" }}>·</span>
                {corpusFlags.join(" · ")}
              </>
            )}
          </>
        )}
      </div>

      <div className="app-statusbar-secondary" style={{ display: "flex", alignItems: "center", gap: 8 }}>
        {online && health ? (
          <>
            {modelLabel}
            {health.books > 0 && (
              <>
                <span style={{ color: "var(--border-strong)" }}>·</span>
                {health.books} {health.books === 1 ? "book" : "books"}
              </>
            )}
            {health.diseases > 0 && (
              <>
                <span style={{ color: "var(--border-strong)" }}>·</span>
                {health.diseases} diseases
              </>
            )}
          </>
        ) : (
          <span style={{ opacity: 0.5 }}>offline mode</span>
        )}
      </div>
    </div>
  );
}
