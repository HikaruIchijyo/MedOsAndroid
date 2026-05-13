"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Copy, ExternalLink, Maximize2, Minimize2, X } from "lucide-react";
import { getBackendUrl } from "@/lib/api";

interface FirstAidSnippetPayload {
  heading_id: number;
  title: string;
  hierarchy: string;
  page: number;
  page_end: number;
  edition: string;
  image_url: string;
  href: string;
  body_text?: string;
}

interface OpenFirstAidDetail {
  heading_id?: number | string;
  heading_ids?: Array<number | string>;
  query?: string;
}

export function openFirstAid(headingId: number | string, headingIds?: Array<number | string>, query?: string) {
  if (typeof window === "undefined") return;
  window.dispatchEvent(new CustomEvent("medos:open-firstaid", { detail: { heading_id: headingId, heading_ids: headingIds, query } }));
}

function compactCrumb(hierarchy: string, title: string) {
  const parts = (hierarchy || "").split(">").map(part => part.trim()).filter(Boolean);
  if (!parts.length) return title;
  return parts.slice(-3).join(" / ");
}

function cleanHighlightLabel(value: string) {
  return value.replace(/^first aid:\s*/i, "").trim();
}

export default function FirstAidSnippet() {
  const [open, setOpen] = useState(false);
  const [zoomed, setZoomed] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [snippet, setSnippet] = useState<FirstAidSnippetPayload | null>(null);
  const [snippets, setSnippets] = useState<FirstAidSnippetPayload[]>([]);
  const [activeIndex, setActiveIndex] = useState(0);
  const [highlightLabel, setHighlightLabel] = useState("");
  const panelRef = useRef<HTMLDivElement | null>(null);
  const requestIdRef = useRef(0);
  const backend = getBackendUrl();

  const close = useCallback(() => {
    setOpen(false);
    setZoomed(false);
    setError("");
    setActiveIndex(0);
  }, []);

  const loadSnippets = useCallback(async (headingIds: number[]) => {
    const requestId = requestIdRef.current + 1;
    requestIdRef.current = requestId;
    setOpen(true);
    setLoading(true);
    setError("");
    setZoomed(false);
    setActiveIndex(0);
    try {
      const uniqueIds = Array.from(new Set(headingIds.filter(id => Number.isFinite(id) && id > 0))).slice(0, 6);
      const data = await Promise.all(uniqueIds.map(async headingId => {
        const res = await fetch(`${backend}/firstaid/snippet?heading_id=${headingId}`);
        if (!res.ok) throw new Error(`First Aid snippet failed: ${res.status}`);
        return await res.json() as FirstAidSnippetPayload;
      }));
      if (requestId !== requestIdRef.current) return;
      setSnippets(data);
      setSnippet(data[0] || null);
    } catch (err) {
      if (requestId !== requestIdRef.current) return;
      setError(err instanceof Error ? err.message : "Could not load First Aid snippet");
      setSnippet(null);
      setSnippets([]);
    } finally {
      if (requestId === requestIdRef.current) setLoading(false);
    }
  }, [backend]);

  useEffect(() => {
    const handler = (event: Event) => {
      const detail = (event as CustomEvent<OpenFirstAidDetail>).detail || {};
      const ids = Array.isArray(detail.heading_ids) && detail.heading_ids.length
        ? detail.heading_ids.map(id => Number(id))
        : [Number(detail.heading_id || "")];
      if (!ids.some(id => Number.isFinite(id) && id > 0)) return;
      setHighlightLabel(cleanHighlightLabel(detail.query || ""));
      void loadSnippets(ids);
    };
    window.addEventListener("medos:open-firstaid", handler);
    return () => window.removeEventListener("medos:open-firstaid", handler);
  }, [loadSnippets]);

  useEffect(() => {
    if (!open) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") close();
      if ((event.key === "+" || event.key === "=") && !event.metaKey && !event.ctrlKey) setZoomed(true);
      if (event.key === "-" && !event.metaKey && !event.ctrlKey) setZoomed(false);
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [close, open]);

  const copyText = useCallback(() => {
    const text = (snippets.length ? snippets : snippet ? [snippet] : [])
      .map(item => `${item.title} (p. ${item.page})\n${item.body_text || ""}`.trim())
      .filter(Boolean)
      .join("\n\n");
    if (!text) return;
    void navigator.clipboard?.writeText(text);
  }, [snippet, snippets]);

  if (!open) return null;

  const visibleSnippets = (snippets.length ? snippets : snippet ? [snippet] : []).filter((item, index, arr) => (
    arr.findIndex(other => other.page === item.page) === index
  ));
  const activeSnippet = visibleSnippets[Math.min(activeIndex, Math.max(visibleSnippets.length - 1, 0))] || snippet;
  const fullHref = activeSnippet?.href || (activeSnippet ? `/library?path=USMLE%2FFirst%20Aid%20for%20the%20USMLE%20Step%201%202026.pdf&page=${activeSnippet.page}` : "/library");
  const highlightQuery = cleanHighlightLabel(highlightLabel || snippet?.title || "");
  const highlightParam = encodeURIComponent(highlightQuery);
  const pageLabel = activeSnippet
    ? `${visibleSnippets.length > 1 ? `${Math.min(activeIndex + 1, visibleSnippets.length)}/${visibleSnippets.length} · ` : ""}p. ${activeSnippet.page}${activeSnippet.page_end && activeSnippet.page_end !== activeSnippet.page ? `-${activeSnippet.page_end}` : ""}`
    : "";

  return (
    <div
      className="firstaid-snippet-backdrop"
      role="dialog"
      aria-modal="true"
      onMouseDown={event => {
        if (panelRef.current && !panelRef.current.contains(event.target as Node)) close();
      }}
    >
      <div ref={panelRef} className={`firstaid-snippet-panel ${zoomed ? "is-zoomed" : ""}`}>
        <header className="firstaid-snippet-header">
          <div>
            <span className="firstaid-snippet-crumb">
              {snippet ? compactCrumb(snippet.hierarchy, snippet.title) : "First Aid"}
            </span>
            <strong>{snippet?.title || "First Aid"}{pageLabel ? <em>{pageLabel}</em> : null}</strong>
          </div>
          <div className="firstaid-snippet-header-actions">
            <span className="firstaid-snippet-edition">FA {snippet?.edition || "2026"}</span>
            <button type="button" onClick={copyText} disabled={!snippet?.body_text} title="Copy text" aria-label="Copy text">
              <Copy size={16} />
            </button>
            <a href={fullHref} onClick={close} title="Open full page" aria-label="Open full page">
              <ExternalLink size={16} />
            </a>
            <button type="button" onClick={() => setZoomed(value => !value)} title={zoomed ? "Fit snippet" : "Zoom snippet"} aria-label={zoomed ? "Fit snippet" : "Zoom snippet"}>
              {zoomed ? <Minimize2 size={16} /> : <Maximize2 size={16} />}
            </button>
            <button type="button" onClick={close} title="Close" aria-label="Close">
              <X size={16} />
            </button>
          </div>
        </header>

        <div className="firstaid-snippet-body">
          {loading ? (
            <div className="firstaid-snippet-state">Loading First Aid...</div>
          ) : error ? (
            <div className="firstaid-snippet-state is-error">{error}</div>
          ) : snippet ? (
            <div className="firstaid-snippet-stack">
              {visibleSnippets.map((item, index) => {
                const imageMode = index === 0 ? "page" : "region";
                const imageSrc = `${backend}/firstaid/snippet/image?heading_id=${item.heading_id}&zoom=${zoomed ? 3 : 2}&mode=${imageMode}${highlightParam ? `&highlight=${highlightParam}` : ""}`;
                return (
                  <section key={item.heading_id} className={`firstaid-snippet-card ${index === 0 ? "is-primary" : "is-secondary"}`}>
                    {visibleSnippets.length > 1 && (
                      <header>
                        <span>{index + 1}</span>
                        <strong>{item.title}</strong>
                        <em>p. {item.page}</em>
                      </header>
                    )}
                    <button
                      type="button"
                      className="firstaid-snippet-image-button"
                      onClick={() => {
                        setSnippet(item);
                        setActiveIndex(index);
                        setZoomed(value => !value);
                      }}
                      title="Toggle zoom"
                      onDoubleClick={event => {
                        event.preventDefault();
                        setSnippet(item);
                        setActiveIndex(index);
                        setZoomed(value => !value);
                      }}
                    >
                      <img src={imageSrc} alt={`${item.title} from First Aid page ${item.page}`} />
                    </button>
                  </section>
                );
              })}
            </div>
          ) : null}
        </div>

      </div>
    </div>
  );
}
