"use client";
/**
 * Virtualized PDF viewer with collapsible Table-of-Contents sidebar.
 *
 * TOC is extracted from the PDF's embedded outline (bookmarks) via
 * pdfjs-dist's `doc.getOutline()`. Clicking a heading jumps to that page.
 */

import { useEffect, useRef, useState, useMemo, useCallback } from "react";
import type * as PdfjsType from "pdfjs-dist";
import { ChevronRight, ChevronDown, BookOpen, PanelLeftClose, PanelLeft } from "lucide-react";
import { useDoubleTap, usePinchZoom } from "@/lib/useTouchGestures";

interface Props {
  url: string;
  initialPage?: number;
}

// PDF.js outline item shape
interface OutlineItem {
  title: string;
  dest: string | unknown[] | null;
  items: OutlineItem[];
  bold?: boolean;
  italic?: boolean;
}

const RENDER_AHEAD  = 2;
const PAGE_GAP      = 12;
const MIN_SCALE     = 0.5;
const DEFAULT_SCALE = 1.5;
const MAX_SCALE     = 4;
const TOC_WIDTH     = 260;

// ── TOC tree node ───────────────────────────────────────────────────────────

function TocEntry({
  item,
  depth,
  onNavigate,
}: {
  item: OutlineItem;
  depth: number;
  onNavigate: (dest: string | unknown[] | null) => void;
}) {
  const [open, setOpen] = useState(depth === 0);
  const hasChildren = item.items && item.items.length > 0;
  const activate = () => {
    if (hasChildren) setOpen(o => !o);
    onNavigate(item.dest);
  };

  return (
    <div>
      <div
        role="button"
        tabIndex={0}
        onClick={activate}
        onKeyDown={event => {
          if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            activate();
          }
        }}
        style={{
          display: "flex", alignItems: "flex-start", gap: 4,
          padding: `4px 8px 4px ${8 + depth * 14}px`,
          cursor: "pointer", borderRadius: 4,
          color: "#c8c8c8", fontSize: 11,
          lineHeight: 1.45,
          transition: "background 0.1s",
        }}
        onMouseEnter={e => (e.currentTarget.style.background = "rgba(255,255,255,0.07)")}
        onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
      >
        <span style={{ flexShrink: 0, marginTop: 1, color: "#666", width: 12 }}>
          {hasChildren
            ? (open ? <ChevronDown size={10} /> : <ChevronRight size={10} />)
            : null}
        </span>
        <span style={{
          flex: 1,
          fontWeight: item.bold ? 700 : (depth === 0 ? 600 : 400),
          fontStyle: item.italic ? "italic" : "normal",
          opacity: depth === 0 ? 1 : 0.85,
          wordBreak: "break-word",
        }}>
          {item.title}
        </span>
      </div>
      {open && hasChildren && (
        <div>
          {item.items.map((child, i) => (
            <TocEntry key={i} item={child} depth={depth + 1} onNavigate={onNavigate} />
          ))}
        </div>
      )}
    </div>
  );
}

// ── Main component ──────────────────────────────────────────────────────────

export default function PdfViewer({ url, initialPage = 1 }: Props) {
  const [pdfLib, setPdfLib]       = useState<typeof PdfjsType | null>(null);
  const [doc, setDoc]             = useState<PdfjsType.PDFDocumentProxy | null>(null);
  const [numPages, setNumPages]   = useState(0);
  const [currentPage, setCurrentPage] = useState(initialPage);
  const [scale, setScale]         = useState(DEFAULT_SCALE);
  const [inputPage, setInputPage] = useState(String(initialPage));
  const [error, setError]         = useState<string | null>(null);
  const [loading, setLoading]     = useState(true);
  const [outline, setOutline]     = useState<OutlineItem[]>([]);
  const [tocOpen, setTocOpen]     = useState(true);

  const containerRef  = useRef<HTMLDivElement>(null);
  const pageRefs      = useRef<(HTMLDivElement | null)[]>([]);
  const renderingRef  = useRef<Set<number>>(new Set());
  const initialJumpRef = useRef("");

  const setClampedScale = useCallback((next: number) => {
    setScale(Math.min(MAX_SCALE, Math.max(MIN_SCALE, next)));
  }, []);

  const toggleTouchZoom = useCallback(() => {
    setScale(current => current < 2.1 ? 2.2 : DEFAULT_SCALE);
  }, []);

  usePinchZoom(containerRef, {
    value: scale,
    min: MIN_SCALE,
    max: MAX_SCALE,
    onChange: setClampedScale,
    ignoreSelector: ".pdf-toolbar",
  });

  useDoubleTap(containerRef, toggleTouchZoom, {
    ignoreSelector: ".pdf-toolbar",
  });

  // ── 1. Load pdfjs-dist ───────────────────────────────────────────────────
  useEffect(() => {
    let cancelled = false;
    import("pdfjs-dist").then(lib => {
      if (cancelled) return;
      lib.GlobalWorkerOptions.workerSrc = "/pdf.worker.min.mjs";
      setPdfLib(lib);
    });
    return () => { cancelled = true; };
  }, []);

  // ── 2. Load document ─────────────────────────────────────────────────────
  const loadTask = useMemo(() => {
    if (!pdfLib || !url) return null;
    return pdfLib.getDocument({ url, rangeChunkSize: 65536 });
  }, [pdfLib, url]);

  useEffect(() => {
    if (!loadTask) return;
    let cancelled = false;
    setLoading(true);
    setError(null);
    setDoc(null);
    setOutline([]);
    pageRefs.current = [];
    renderingRef.current.clear();

    loadTask.promise
      .then(async d => {
        if (cancelled) { d.destroy(); return; }
        setDoc(d);
        setNumPages(d.numPages);
        setLoading(false);

        // Extract outline (table of contents)
        try {
          const raw = await d.getOutline();
          if (raw && raw.length > 0) setOutline(raw as OutlineItem[]);
        } catch {
          // No outline — that's fine, TOC panel will just be empty
        }
      })
      .catch(err => {
        if (cancelled) return;
        setError(err?.message ?? "Failed to load PDF");
        setLoading(false);
      });

    return () => {
      cancelled = true;
      loadTask.destroy?.();
    };
  }, [loadTask]);

  // ── 3. Render a page ─────────────────────────────────────────────────────
  const renderPage = useCallback(async (pageNum: number) => {
    if (!doc || renderingRef.current.has(pageNum)) return;
    const container = pageRefs.current[pageNum - 1];
    if (!container) return;

    renderingRef.current.add(pageNum);
    try {
      const page     = await doc.getPage(pageNum);
      const viewport = page.getViewport({ scale });

      let canvas = container.querySelector("canvas") as HTMLCanvasElement | null;
      if (!canvas) {
        canvas = document.createElement("canvas");
        canvas.style.display = "block";
        canvas.style.width   = "100%";
        container.appendChild(canvas);
      }

      if (canvas.dataset.scale === String(scale) && canvas.width > 0) {
        renderingRef.current.delete(pageNum);
        page.cleanup();
        return;
      }

      canvas.width  = viewport.width;
      canvas.height = viewport.height;
      canvas.dataset.scale = String(scale);

      const ctx = canvas.getContext("2d");
      if (!ctx) { renderingRef.current.delete(pageNum); page.cleanup(); return; }

      await page.render({ canvasContext: ctx, viewport, canvas }).promise;
      page.cleanup();
    } catch {
      // silently skip
    } finally {
      renderingRef.current.delete(pageNum);
    }
  }, [doc, scale]);

  // ── 4. IntersectionObserver ──────────────────────────────────────────────
  useEffect(() => {
    if (!doc || numPages === 0) return;
    const observer = new IntersectionObserver(
      entries => {
        entries.forEach(entry => {
          if (!entry.isIntersecting) return;
          const idx = pageRefs.current.indexOf(entry.target as HTMLDivElement);
          if (idx < 0) return;
          const pageNum = idx + 1;
          setCurrentPage(pageNum);
          setInputPage(String(pageNum));
          for (let p = Math.max(1, pageNum - 1); p <= Math.min(numPages, pageNum + RENDER_AHEAD); p++) {
            renderPage(p);
          }
        });
      },
      { root: containerRef.current, rootMargin: "200px 0px", threshold: 0.01 }
    );
    pageRefs.current.forEach(el => { if (el) observer.observe(el); });
    return () => observer.disconnect();
  }, [doc, numPages, renderPage]);

  // Re-render visible pages on zoom change
  useEffect(() => {
    if (!doc) return;
    pageRefs.current.forEach(el => {
      const canvas = el?.querySelector("canvas") as HTMLCanvasElement | null;
      if (canvas) canvas.dataset.scale = "";
    });
    const container = containerRef.current;
    if (!container) return;
    pageRefs.current.forEach((el, idx) => {
      if (!el) return;
      const rect  = el.getBoundingClientRect();
      const cRect = container.getBoundingClientRect();
      if (rect.top < cRect.bottom + 400 && rect.bottom > cRect.top - 400) renderPage(idx + 1);
    });
  }, [scale, doc, renderPage]);

  // ── 5. Page navigation ───────────────────────────────────────────────────
  const goToPage = useCallback((n: number) => {
    const target = Math.max(1, Math.min(numPages, n));
    pageRefs.current[target - 1]?.scrollIntoView({ behavior: "smooth", block: "start" });
    setCurrentPage(target);
    setInputPage(String(target));
  }, [numPages]);

  useEffect(() => {
    if (!doc || numPages === 0) return;
    const target = Math.max(1, Math.min(numPages, initialPage || 1));
    const jumpKey = `${url}:${target}`;
    if (initialJumpRef.current === jumpKey) return;
    initialJumpRef.current = jumpKey;
    setCurrentPage(target);
    setInputPage(String(target));
    const timer = window.setTimeout(() => {
      for (let p = Math.max(1, target - 1); p <= Math.min(numPages, target + RENDER_AHEAD); p++) {
        void renderPage(p);
      }
      pageRefs.current[target - 1]?.scrollIntoView({ behavior: "auto", block: "start" });
    }, 0);
    return () => window.clearTimeout(timer);
  }, [doc, initialPage, numPages, renderPage, url]);

  // ── 6. Navigate to a TOC destination ────────────────────────────────────
  const navigateToDest = useCallback(async (dest: string | unknown[] | null) => {
    if (!doc || dest === null) return;
    try {
      let resolved: unknown[] | null = null;
      if (typeof dest === "string") {
        resolved = await doc.getDestination(dest);
      } else if (Array.isArray(dest)) {
        resolved = dest;
      }
      if (!resolved || resolved.length === 0) return;
      const ref = resolved[0] as { num: number; gen: number };
      const pageIndex = await doc.getPageIndex(ref);
      goToPage(pageIndex + 1);
    } catch {
      // destination resolution failed — ignore
    }
  }, [doc, goToPage]);

  // ── Render ────────────────────────────────────────────────────────────────
  if (error) return (
    <div style={{ flex: 1, display: "flex", alignItems: "center", justifyContent: "center",
      flexDirection: "column", gap: 12, color: "var(--text-muted)",
      fontFamily: "var(--font-mono)", fontSize: 11 }}>
      <span style={{ color: "var(--red)" }}>PDF load error</span>
      <span style={{ maxWidth: 400, textAlign: "center", opacity: 0.7 }}>{error}</span>
    </div>
  );

  const showToc = tocOpen && outline.length > 0;

  return (
    <div className="pdf-viewer-shell" style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%",
      overflow: "hidden", background: "#3a3a3a" }}>

      {/* ── Toolbar ── */}
      <div className="pdf-toolbar" style={{
        display: "flex", alignItems: "center", gap: 10, padding: "6px 16px",
        background: "#2d2d2d", borderBottom: "1px solid rgba(255,255,255,0.08)",
        flexShrink: 0, fontFamily: "var(--font-mono)", fontSize: 11, color: "#c8c8c8",
      }}>
        {/* TOC toggle — only shown when outline exists */}
        {outline.length > 0 && (
          <button
            onClick={() => setTocOpen(v => !v)}
            title={tocOpen ? "Hide contents" : "Show contents"}
            style={{ ...toolBtn, display: "flex", alignItems: "center", gap: 5 }}
          >
            {tocOpen ? <PanelLeftClose size={13} /> : <PanelLeft size={13} />}
          </button>
        )}

        {/* Page navigation */}
        <button onClick={() => goToPage(currentPage - 1)} disabled={currentPage <= 1} style={toolBtn}>‹</button>
        <span style={{ display: "flex", alignItems: "center", gap: 5 }}>
          <input
            value={inputPage}
            onChange={e => setInputPage(e.target.value)}
            onKeyDown={e => {
              if (e.key === "Enter") { const n = parseInt(inputPage); if (!isNaN(n)) goToPage(n); }
            }}
            style={{
              width: 40, textAlign: "center",
              background: "rgba(255,255,255,0.08)", border: "1px solid rgba(255,255,255,0.15)",
              borderRadius: 3, color: "#e0e0e0", fontFamily: "inherit", fontSize: 11,
              padding: "2px 4px", outline: "none",
            }}
          />
          <span style={{ opacity: 0.5 }}>/ {numPages || "…"}</span>
        </span>
        <button onClick={() => goToPage(currentPage + 1)} disabled={currentPage >= numPages} style={toolBtn}>›</button>

        <span style={{ flex: 1 }} />

        {/* Zoom */}
        <button onClick={() => setScale(s => Math.max(MIN_SCALE, s - 0.25))} style={toolBtn}>−</button>
        <span style={{ minWidth: 40, textAlign: "center" }}>{Math.round(scale * 100)}%</span>
        <button onClick={() => setScale(s => Math.min(MAX_SCALE, s + 0.25))} style={toolBtn}>+</button>
        <button onClick={() => setScale(DEFAULT_SCALE)}
          style={{ ...toolBtn, fontSize: 9, letterSpacing: "0.1em" }}>RESET</button>

        {loading && <span style={{ opacity: 0.5, marginLeft: 8 }}>loading…</span>}
      </div>

      {/* ── Body: TOC sidebar + page area ── */}
      <div style={{ flex: 1, display: "flex", overflow: "hidden" }}>

        {/* TOC sidebar */}
        <div style={{
          width: showToc ? TOC_WIDTH : 0,
          minWidth: showToc ? TOC_WIDTH : 0,
          transition: "width 0.2s, min-width 0.2s",
          overflow: "hidden",
          background: "#252525",
          borderRight: showToc ? "1px solid rgba(255,255,255,0.08)" : "none",
          flexShrink: 0,
          display: "flex",
          flexDirection: "column",
        }}>
          {showToc && (
            <>
              {/* TOC header */}
              <div style={{
                padding: "10px 12px 8px",
                borderBottom: "1px solid rgba(255,255,255,0.07)",
                display: "flex", alignItems: "center", gap: 7, flexShrink: 0,
              }}>
                <BookOpen size={12} color="#888" />
                <span style={{
                  fontSize: 10, fontWeight: 700, color: "#777",
                  textTransform: "uppercase", letterSpacing: "0.08em",
                  fontFamily: "var(--font-mono)",
                }}>
                  Contents
                </span>
              </div>

              {/* TOC scroll area */}
              <div style={{ flex: 1, overflowY: "auto", padding: "6px 4px 16px" }}>
                {outline.map((item, i) => (
                  <TocEntry key={i} item={item} depth={0} onNavigate={navigateToDest} />
                ))}
              </div>
            </>
          )}
        </div>

        {/* Page scroll area */}
        <div
          ref={containerRef}
          className="pdf-touch-stage"
          style={{
            flex: 1, overflowY: "auto", overflowX: "auto",
            padding: `${PAGE_GAP}px`,
            display: "flex", flexDirection: "column",
            alignItems: "center", gap: `${PAGE_GAP}px`,
            WebkitOverflowScrolling: "touch",
            overscrollBehavior: "contain",
            touchAction: "pan-x pan-y",
          }}
        >
          {numPages > 0
            ? Array.from({ length: numPages }, (_, i) => (
                <div
                  key={i}
                  ref={el => { pageRefs.current[i] = el; }}
                  data-page={i + 1}
                  style={{
                    background: "#fff",
                    boxShadow: "0 4px 24px rgba(0,0,0,0.4)",
                    flexShrink: 0,
                    minHeight: Math.round(600 * scale * 1.414),
                    width: "fit-content",
                  }}
                />
              ))
            : loading
              ? <div style={{ color: "#888", fontFamily: "var(--font-mono)", fontSize: 11, marginTop: 40 }}>
                  Loading PDF…
                </div>
              : null
          }
        </div>
      </div>
    </div>
  );
}

const toolBtn: React.CSSProperties = {
  background: "rgba(255,255,255,0.07)",
  border: "1px solid rgba(255,255,255,0.12)",
  borderRadius: 4,
  color: "#d0d0d0",
  cursor: "pointer",
  fontFamily: "inherit",
  fontSize: 14,
  lineHeight: 1,
  padding: "3px 8px",
};
