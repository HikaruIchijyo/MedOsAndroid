"use client";
/**
 * DefinitionTooltip — hover-to-define, AMBOSS-extension style.
 *
 * Usage:
 *   <DefinitionTooltip term="CHF">
 *     <span>CHF</span>
 *   </DefinitionTooltip>
 *
 * Or in article markup, wrap recognized abbreviations server-side with
 *   <span data-medos-term="CHF">CHF</span>
 * and attach via useDefinitionTooltips() hook (see below).
 *
 * Keyboard: Alt+D on selected text opens the tooltip for the selection.
 * Mobile: long-press (300 ms) triggers a static popover.
 */
import { useState, useRef, useCallback, useEffect, type ReactNode } from "react";
import { getBackendUrl } from "@/lib/api";

interface GlossaryRow {
  term:       string;
  expansion:  string;
  definition: string;
  source:     string;
  source_id?: string;
}

interface Props {
  term:     string;
  children: ReactNode;
}

const DELAY_MS      = 200;
const TOUCH_DELAY_MS = 300;
const CACHE_SIZE    = 200;
const UNDERLINES_KEY = "medos:underlines";

const _cache = new Map<string, GlossaryRow | null>();

// Module-level enabled flag — updated via custom event so all mounted instances react instantly
let _underlinesEnabled = true;
let _underlinesListenerAttached = false;

function initUnderlinesState() {
  if (typeof window === "undefined") return;
  _underlinesEnabled = window.localStorage.getItem(UNDERLINES_KEY) !== "off";
  if (!_underlinesListenerAttached) {
    window.addEventListener("medos:underlines-changed", (e) => {
      _underlinesEnabled = (e as CustomEvent<{ enabled: boolean }>).detail.enabled;
    });
    _underlinesListenerAttached = true;
  }
}

// Source color tokens — match the extension's content_styles.css palette
const SOURCE_COLORS: Record<string, { line: string; badge: string; badgeBg: string; badgeBorder: string; text: string }> = {
  amboss:     { line: "#4da3ff", badge: "AMB",  badgeBg: "#eaf4ff", badgeBorder: "#a9cff9", text: "#1e5f9f" },
  utd:        { line: "#48a868", badge: "UTD",  badgeBg: "#effaf1", badgeBorder: "#a7d9af", text: "#226937" },
  qbank:      { line: "#d9a300", badge: "UW",   badgeBg: "#fff8dc", badgeBorder: "#f0d78e", text: "#7b5600" },
  cliniccons: { line: "#f28c28", badge: "ALG",  badgeBg: "#fff2e8", badgeBorder: "#f2bc94", text: "#8c3d12" },
  drug:       { line: "#6b7280", badge: "DRUG", badgeBg: "#f3f4f6", badgeBorder: "#d1d5db", text: "#374151" },
  reference:  { line: "#7c8aa5", badge: "REF",  badgeBg: "#edf1f7", badgeBorder: "#d3dce9", text: "#3b4a60" },
};

function sourceTokens(source: string) {
  return SOURCE_COLORS[source?.toLowerCase()] ?? SOURCE_COLORS.reference;
}

function clampPopoverPosition(x: number, y: number, width = 340, height = 220) {
  if (typeof window === "undefined") return { left: x, top: y };
  const gutter = 12;
  const left = Math.max(gutter, Math.min(x, window.innerWidth - width - gutter));
  const top = Math.max(gutter, Math.min(y, window.innerHeight - height - gutter));
  return { left, top };
}

function isNarrowTouchViewport() {
  if (typeof window === "undefined") return false;
  return window.matchMedia("(max-width: 640px), (pointer: coarse)").matches;
}

async function fetchDefinition(term: string): Promise<GlossaryRow | null> {
  const key = term.toLowerCase();
  if (_cache.has(key)) return _cache.get(key)!;
  try {
    const r = await fetch(
      `${getBackendUrl()}/glossary/lookup?term=${encodeURIComponent(term)}`,
      { cache: "force-cache" }
    );
    if (!r.ok) {
      if (_cache.size < CACHE_SIZE) _cache.set(key, null);
      return null;
    }
    const data: GlossaryRow = await r.json();
    if (_cache.size < CACHE_SIZE) _cache.set(key, data);
    return data;
  } catch {
    return null;
  }
}

export default function DefinitionTooltip({ term, children }: Props) {
  const [def,     setDef]     = useState<GlossaryRow | null>(null);
  const [open,    setOpen]    = useState(false);
  const [pos,     setPos]     = useState<{ top: number; left: number }>({ top: 0, left: 0 });
  const [enabled, setEnabled] = useState(() => { initUnderlinesState(); return _underlinesEnabled; });
  const timerRef              = useRef<ReturnType<typeof setTimeout>>(null);
  const touchTimerRef         = useRef<ReturnType<typeof setTimeout>>(null);
  const tok                   = sourceTokens(def?.source ?? "reference");

  // Stay in sync when the toggle changes anywhere on the page
  useEffect(() => {
    const handler = (e: Event) => {
      const on = (e as CustomEvent<{ enabled: boolean }>).detail.enabled;
      setEnabled(on);
      if (!on) setOpen(false);
    };
    window.addEventListener("medos:underlines-changed", handler);
    return () => window.removeEventListener("medos:underlines-changed", handler);
  }, []);

  const show = useCallback(async (x: number, y: number) => {
    const data = await fetchDefinition(term);
    if (!data) return;
    setDef(data);
    setPos(clampPopoverPosition(x, y));
    setOpen(true);
  }, [term]);

  const handleMouseEnter = useCallback((e: React.MouseEvent) => {
    if (!enabled) return;
    const { clientX, clientY } = e;
    timerRef.current = setTimeout(() => show(clientX, clientY), DELAY_MS);
  }, [enabled, show]);

  const handleMouseLeave = useCallback(() => {
    if (timerRef.current) clearTimeout(timerRef.current);
    setOpen(false);
  }, []);

  const handleTouchStart = useCallback((e: React.TouchEvent) => {
    if (!enabled) return;
    if (touchTimerRef.current) clearTimeout(touchTimerRef.current);
    const touch = e.touches[0];
    if (!touch) return;
    const target = e.currentTarget as HTMLElement;
    touchTimerRef.current = setTimeout(() => {
      const rect = target.getBoundingClientRect();
      const x = rect.left + rect.width / 2;
      const y = rect.bottom + 12;
      show(touch.clientX || x, touch.clientY || y);
    }, TOUCH_DELAY_MS);
  }, [enabled, show]);

  const handleTouchEnd = useCallback(() => {
    if (touchTimerRef.current) clearTimeout(touchTimerRef.current);
  }, []);

  if (!term) return <>{children}</>;

  return (
    <>
      <span
        onMouseEnter={handleMouseEnter}
        onMouseLeave={handleMouseLeave}
        onTouchStart={handleTouchStart}
        onTouchEnd={handleTouchEnd}
        onTouchCancel={handleTouchEnd}
        style={{
          textDecorationLine: enabled ? "underline" : "none",
          textDecorationStyle: "solid",
          textDecorationThickness: 2,
          textDecorationColor: tok.line,
          textUnderlineOffset: "0.14em",
          cursor: enabled ? "help" : "inherit",
          position: "relative",
        }}
      >
        {children}
      </span>

      {open && def && enabled && (
        <DefinitionPopover def={def} pos={pos} onClose={() => setOpen(false)} />
      )}
    </>
  );
}

/* ── Popover ─────────────────────────────────────────────────────────────── */

function DefinitionPopover({
  def,
  pos,
  onClose,
}: {
  def: GlossaryRow;
  pos: { top: number; left: number };
  onClose: () => void;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const tok = sourceTokens(def.source);
  const isSheet = isNarrowTouchViewport();

  useEffect(() => {
    const handler = (e: MouseEvent | TouchEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) onClose();
    };
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") onClose(); };
    document.addEventListener("mousedown", handler);
    document.addEventListener("touchstart", handler, { passive: true });
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", handler);
      document.removeEventListener("touchstart", handler);
      document.removeEventListener("keydown", onKey);
    };
  }, [onClose]);

  const style: React.CSSProperties = {
    position: "fixed",
    ...(isSheet
      ? { left: 12, right: 12, bottom: 12, width: "auto", maxHeight: "70dvh", overflowY: "auto" }
      : { ...clampPopoverPosition(pos.left, pos.top + 18), width: 340 }),
    zIndex: 9999,
    background: "rgba(255,255,255,0.98)",
    border: "1px solid #cfd8e6",
    borderRadius: isSheet ? "14px 14px 0 0" : 10,
    boxShadow: "0 18px 48px rgba(15,23,42,0.18)",
    backdropFilter: "blur(10px)",
    padding: isSheet ? "16px 16px calc(18px + env(safe-area-inset-bottom))" : "12px 14px",
    pointerEvents: "auto",
    fontFamily: "system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif",
  };

  const sourceLink = def.source_id
    ? (def.source === "amboss" ? `/amboss?doc=${def.source_id}` : def.source === "utd" ? `/uptodate?t=${def.source_id}` : null)
    : null;

  return (
    <div ref={ref} style={style}>
      {/* Source brand row */}
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 7 }}>
        <span style={{
          fontSize: 10, fontWeight: 900, letterSpacing: "0.16em",
          textTransform: "uppercase", color: tok.text,
        }}>
          {tok.badge}
        </span>
        <span style={{
          fontSize: 9, fontWeight: 900, letterSpacing: "0.1em",
          textTransform: "uppercase",
          color: tok.text,
          background: tok.badgeBg,
          border: `1px solid ${tok.badgeBorder}`,
          borderRadius: 5, padding: "2px 6px",
        }}>
          {def.source}
        </span>
      </div>

      {/* Term + expansion */}
      <div style={{ marginBottom: def.definition ? 7 : 0 }}>
        <span style={{ fontWeight: 800, fontSize: 16, color: "#111827", lineHeight: 1.2 }}>
          {def.term}
        </span>
        {def.expansion && def.expansion !== def.term && (
          <span style={{ fontSize: 12, color: "#64748b", marginLeft: 8 }}>
            — {def.expansion}
          </span>
        )}
      </div>

      {def.definition && (
        <p style={{ fontSize: 13, color: "#475569", margin: "0 0 0", lineHeight: 1.55 }}>
          {def.definition.slice(0, 340)}
        </p>
      )}

      {sourceLink && (
        <div style={{ marginTop: 11, paddingTop: 11, borderTop: "1px solid #e2e8f0" }}>
          <a
            href={sourceLink}
          style={{
              display: "inline-flex", width: "100%", minHeight: 44, textAlign: "center",
              alignItems: "center", justifyContent: "center",
              padding: "8px 10px",
              background: tok.badgeBg,
              border: `1px solid ${tok.badgeBorder}`,
              borderRadius: 7,
              color: tok.text,
              fontWeight: 800, fontSize: 11, letterSpacing: "0.08em",
              textTransform: "uppercase", textDecoration: "none",
            }}
          >
            Open full article →
          </a>
        </div>
      )}
    </div>
  );
}

/* ── Hook: attach tooltips to article markup ─────────────────────────────── */

/**
 * Call inside any rendered article component that contains server-marked
 * <span data-medos-term="..."> elements.
 */
export function useDefinitionTooltips(containerRef: React.RefObject<HTMLElement | null>) {
  const [enabled, setEnabled] = useState(() => { initUnderlinesState(); return _underlinesEnabled; });

  useEffect(() => {
    const handler = (e: Event) => setEnabled((e as CustomEvent<{ enabled: boolean }>).detail.enabled);
    window.addEventListener("medos:underlines-changed", handler);
    return () => window.removeEventListener("medos:underlines-changed", handler);
  }, []);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const spans = container.querySelectorAll<HTMLElement>("[data-medos-term]");
    const cleanups: (() => void)[] = [];

    spans.forEach(el => {
      const term = el.dataset.medosTerm || "";
      if (!term) return;

      // Apply or clear underline styling based on current enabled state
      if (enabled) {
        el.style.textDecorationLine = "underline";
        el.style.textDecorationStyle = "solid";
        el.style.textDecorationThickness = "2px";
        el.style.textUnderlineOffset = "0.14em";
        el.style.cursor = "help";
      } else {
        el.style.textDecorationLine = "none";
        el.style.cursor = "";
        return; // don't attach hover listeners when disabled
      }

      let timer: ReturnType<typeof setTimeout>;
      let touchTimer: ReturnType<typeof setTimeout>;
      let closeTimer: ReturnType<typeof setTimeout>;
      let popover: HTMLElement | null = null;

      const removePopover = () => {
        clearTimeout(closeTimer);
        popover?.remove();
        popover = null;
      };

      const sourceLinkFor = (defn: GlossaryRow) =>
        defn.source_id
          ? (defn.source === "amboss" ? `/amboss?doc=${defn.source_id}` : defn.source === "utd" ? `/uptodate?t=${defn.source_id}` : null)
          : null;

      const placePopover = (x: number, y: number) => {
        if (!popover) return;
        if (isNarrowTouchViewport()) {
          popover.style.left = "12px";
          popover.style.right = "12px";
          popover.style.bottom = "12px";
          popover.style.top = "auto";
          popover.style.width = "auto";
          popover.style.maxHeight = "70dvh";
          popover.style.overflowY = "auto";
          popover.style.borderRadius = "14px 14px 0 0";
          popover.style.padding = "16px 16px calc(18px + env(safe-area-inset-bottom))";
          return;
        }
        const next = clampPopoverPosition(x, y, 340, 220);
        popover.style.top = `${next.top}px`;
        popover.style.left = `${next.left}px`;
      };

      const openPopover = async (x: number, y: number) => {
        if (!_underlinesEnabled) return;
        const def = await fetchDefinition(term);
        if (!def) return;

        removePopover();
        const tok = sourceTokens(def.source);
        const sourceLink = sourceLinkFor(def);
        popover = document.createElement("div");
        popover.style.cssText = `
          position:fixed; z-index:9999;
          width:340px;
          background:rgba(255,255,255,0.98);
          border:1px solid #cfd8e6;
          border-radius:10px;
          box-shadow:0 18px 48px rgba(15,23,42,0.18);
          padding:12px 14px;
          pointer-events:auto;
          font-family:system-ui,-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;
          font-size:13px; color:#1e293b;
        `;
        popover.innerHTML = `
          <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:7px">
            <span style="font-size:10px;font-weight:900;letter-spacing:0.16em;text-transform:uppercase;color:${tok.text}">${tok.badge}</span>
            <span style="font-size:9px;font-weight:900;text-transform:uppercase;color:${tok.text};background:${tok.badgeBg};border:1px solid ${tok.badgeBorder};border-radius:4px;padding:2px 6px">${def.source}</span>
          </div>
          <strong style="font-size:15px;color:#111827;line-height:1.2">${def.term}</strong>
          ${def.expansion && def.expansion !== def.term ? `<span style="font-size:12px;color:#64748b;margin-left:7px">— ${def.expansion}</span>` : ""}
          ${def.definition ? `<p style="margin:6px 0 0;color:#475569;line-height:1.5;font-size:12px">${def.definition.slice(0, 280)}</p>` : ""}
          ${sourceLink ? `<div style="margin-top:11px;padding-top:11px;border-top:1px solid #e2e8f0"><a href="${sourceLink}" style="display:flex;align-items:center;justify-content:center;min-height:44px;width:100%;text-align:center;padding:8px 10px;background:${tok.badgeBg};border:1px solid ${tok.badgeBorder};border-radius:7px;color:${tok.text};font-weight:800;font-size:11px;letter-spacing:0.08em;text-transform:uppercase;text-decoration:none">Open full article →</a></div>` : ""}
        `;
        popover.addEventListener("mouseenter", () => clearTimeout(closeTimer));
        popover.addEventListener("mouseleave", () => { closeTimer = setTimeout(removePopover, 120); });
        document.body.appendChild(popover);
        placePopover(x, y);
      };

      const onEnter = async (e: MouseEvent) => {
        if (!_underlinesEnabled) return;
        clearTimeout(timer);
        timer = setTimeout(() => openPopover(e.clientX, e.clientY + 14), DELAY_MS);
      };

      const onLeave = (e: MouseEvent) => {
        if (popover && e.relatedTarget instanceof Node && popover.contains(e.relatedTarget)) return;
        clearTimeout(timer);
        closeTimer = setTimeout(removePopover, 160);
      };

      const onTouchStart = (e: TouchEvent) => {
        if (!_underlinesEnabled) return;
        clearTimeout(touchTimer);
        const touch = e.touches[0];
        const rect = el.getBoundingClientRect();
        touchTimer = setTimeout(() => openPopover(touch?.clientX ?? rect.left, (touch?.clientY ?? rect.bottom) + 12), TOUCH_DELAY_MS);
      };

      const onTouchEnd = () => clearTimeout(touchTimer);

      const onDocumentPointer = (e: MouseEvent | TouchEvent) => {
        if (!popover) return;
        const target = e.target as Node;
        if (popover.contains(target) || el.contains(target)) return;
        removePopover();
      };

      el.addEventListener("mouseenter", onEnter);
      el.addEventListener("mouseleave", onLeave);
      el.addEventListener("touchstart", onTouchStart, { passive: true });
      el.addEventListener("touchend", onTouchEnd);
      el.addEventListener("touchcancel", onTouchEnd);
      document.addEventListener("mousedown", onDocumentPointer);
      document.addEventListener("touchstart", onDocumentPointer, { passive: true });

      cleanups.push(() => {
        clearTimeout(timer);
        clearTimeout(touchTimer);
        clearTimeout(closeTimer);
        removePopover();
        el.removeEventListener("mouseenter", onEnter);
        el.removeEventListener("mouseleave", onLeave);
        el.removeEventListener("touchstart", onTouchStart);
        el.removeEventListener("touchend", onTouchEnd);
        el.removeEventListener("touchcancel", onTouchEnd);
        document.removeEventListener("mousedown", onDocumentPointer);
        document.removeEventListener("touchstart", onDocumentPointer);
      });
    });

    return () => cleanups.forEach(fn => fn());
  }, [containerRef, enabled]);
}
