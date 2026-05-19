"use client";
import { useState, useEffect, useRef, useCallback } from "react";
import { Search, ChevronRight, ChevronDown, X, BookOpen, ArrowLeft, Menu } from "lucide-react";
import { getBackendUrl } from "@/lib/api";
import { useSearchParams } from "next/navigation";
import { recordRecent } from "@/lib/useRecent";
import { useDarkMode } from "@/components/common/useDarkMode";

interface TocNode {
  id: number;
  name: string;
  docId: number;
  section: string;
  leaf: number;
}

interface Article {
  id: number;
  title: string;
}

// ─── TOC Tree ─────────────────────────────────────────────────────────────────

function TocNode({
  node,
  selectedId,
  onSelect,
}: {
  node: TocNode;
  selectedId: number | null;
  onSelect: (docId: number, title: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const [children, setChildren] = useState<TocNode[] | null>(null);
  // leaf=0 means it IS an article (has docId), leaf=1 means folder/category
  const isLeaf = node.leaf === 0 && node.docId > 0;
  const isSelected = isLeaf && node.docId === selectedId;

  async function toggle() {
    if (isLeaf) {
      onSelect(node.docId, node.name);
      return;
    }
    if (!open) {
      if (!children) {
        const res = await fetch(`${getBackendUrl()}/amboss/toc/${node.id}`);
        const data: TocNode[] = await res.json();
        setChildren(data);
      }
      setOpen(true);
    } else {
      setOpen(false);
    }
  }

  return (
    <div>
      <button
        onClick={toggle}
        className="amboss-toc-node"
        style={{
          width: "100%", textAlign: "left",
          border: "none", cursor: "pointer",
          padding: "10px 12px",
          borderRadius: 8,
          background: isSelected ? "rgba(13,191,143,0.12)" : "transparent",
          color: isSelected ? "#0DBF8F" : "var(--text-secondary)",
          display: "flex", alignItems: "center", gap: 8,
          fontSize: 15, lineHeight: 1.4,
          transition: "background 0.15s",
        }}
      >
        {isLeaf ? (
          <BookOpen size={14} style={{ flexShrink: 0, opacity: 0.6 }} />
        ) : open ? (
          <ChevronDown size={14} style={{ flexShrink: 0 }} />
        ) : (
          <ChevronRight size={14} style={{ flexShrink: 0 }} />
        )}
        <span style={{ flex: 1, lineHeight: 1.4 }}>{node.name}</span>
      </button>
      {open && children && (
        <div style={{ paddingLeft: 16 }}>
          {children.map(ch => (
            <TocNode key={ch.id} node={ch} selectedId={selectedId} onSelect={onSelect} />
          ))}
        </div>
      )}
    </div>
  );
}

// ─── Main Component ───────────────────────────────────────────────────────────

export default function AmbossReader() {
  const searchParams = useSearchParams();
  const [specialties, setSpecialties] = useState<TocNode[]>([]);
  const [search, setSearch]           = useState("");
  const [suggestions, setSuggestions] = useState<{ id: number; title: string }[]>([]);
  const [showSuggestions, setShowSuggestions]  = useState(false);
  const [article, setArticle]         = useState<Article | null>(null);
  const [loading, setLoading]         = useState(false);
  const [history, setHistory]         = useState<Article[]>([]);
  const [tocOpen, setTocOpen]         = useState(false);
  const [darkModeOn]                  = useDarkMode();
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const debounceRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const tocPanelRef = useRef<HTMLDivElement>(null);
  // Ref-based mutex: prevents stale-closure race where searchParams update (from
  // replaceState being intercepted by Next.js App Router) fires the effect with
  // the old article.id before setArticle commits, causing the article to revert.
  const activeDocIdRef = useRef<number | null>(null);

  const loadArticle = useCallback((docId: number, title: string) => {
    if (!docId) return;
    activeDocIdRef.current = docId;
    setLoading(true);
    setShowSuggestions(false);
    setTocOpen(false); // close drawer on mobile after selecting
    const art: Article = { id: docId, title };
    setArticle(art);
    setHistory(prev => [...prev.slice(-19), art]);
    recordRecent({
      tag: "AMB",
      label: title || `AMBOSS article #${docId}`,
      href: `/amboss?doc=${docId}`,
      source: "amboss",
      kind: "article",
    });
    window.history.replaceState({ docId }, title || "", `/amboss?doc=${docId}`);
  }, []);

  useEffect(() => {
    fetch(`${getBackendUrl()}/amboss/specialties`)
      .then(r => r.json())
      .then(setSpecialties)
      .catch(console.error);
  }, []);

  // Report current article to backend so the extension syncs automatically
  useEffect(() => {
    if (!article?.title) return;
    fetch(`${getBackendUrl()}/session/state`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        current_term: article.title,
        current_source: "amboss",
        current_id: String(article.id),
        current_title: article.title,
        qbank_active: false,
      }),
    }).catch(() => {});
  }, [article?.id]);

  // Listen for iframe navigation messages from decrypted articles.
  // Two shapes are accepted:
  //   { type:'amboss_navigate', id:<docId> }           — legacy/explicit
  //   { type:'amboss_navigate', lcid:'xo0EVS' }        — new, resolved via backend
  useEffect(() => {
    async function onMessage(e: MessageEvent) {
      const d = e.data;
      if (!d || d.type !== "amboss_navigate") return;
      if (d.id) {
        loadArticle(Number(d.id), "");
        return;
      }
      if (d.lcid) {
        try {
          const r = await fetch(`${getBackendUrl()}/amboss/resolve/${encodeURIComponent(d.lcid)}`);
          if (!r.ok) return;
          const j = await r.json();
          if (j?.id) loadArticle(Number(j.id), j.title || "");
        } catch { /* no-op */ }
      }
    }
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [loadArticle]);

  // Load from URL param only on initial mount — never re-run on searchParams change.
  // Re-running on searchParams causes the article to revert: Next.js App Router
  // intercepts replaceState in a separate render cycle from setArticle, so the effect
  // briefly sees the new searchParams with the old article.id and calls loadArticle again.
  useEffect(() => {
    const initial = Number(searchParams.get("doc") || "");
    if (initial) loadArticle(initial, "");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Close TOC when clicking outside on mobile
  useEffect(() => {
    if (!tocOpen) return;
    function handleClickOutside(e: MouseEvent | TouchEvent) {
      if (tocPanelRef.current && !tocPanelRef.current.contains(e.target as Node)) {
        setTocOpen(false);
      }
    }
    document.addEventListener("mousedown", handleClickOutside);
    document.addEventListener("touchstart", handleClickOutside);
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.removeEventListener("touchstart", handleClickOutside);
    };
  }, [tocOpen]);

  function handleSearchChange(v: string) {
    setSearch(v);
    if (debounceRef.current) clearTimeout(debounceRef.current);
    if (!v.trim()) { setSuggestions([]); setShowSuggestions(false); return; }
    debounceRef.current = setTimeout(async () => {
      const r = await fetch(`${getBackendUrl()}/amboss/autocomplete?q=${encodeURIComponent(v)}`);
      const d = await r.json();
      setSuggestions(d);
      setShowSuggestions(true);
    }, 200);
  }

  async function handleSearch(e: React.FormEvent) {
    e.preventDefault();
    if (!search.trim()) return;
    const r = await fetch(`${getBackendUrl()}/amboss/search?q=${encodeURIComponent(search)}`);
    const d = await r.json();
    setSuggestions(d);
    setShowSuggestions(true);
  }

  // Go back: clear article, show TOC (on mobile this re-shows the list view)
  function handleBack() {
    setArticle(null);
    window.history.replaceState(null, "", "/amboss");
  }

  const articleTheme = darkModeOn ? "dark" : "light";

  return (
    <div className="amboss-reader-shell">
      {/* ── Backdrop overlay when TOC drawer is open on mobile ── */}
      <div
        className={`amboss-toc-backdrop ${tocOpen ? "amboss-toc-backdrop-open" : ""}`}
        onClick={() => setTocOpen(false)}
      />

      {/* ── Left panel: TOC + Search ───────────────────────────── */}
      <div
        ref={tocPanelRef}
        className={`amboss-toc-panel ${tocOpen ? "amboss-toc-panel-open" : ""} ${article ? "amboss-toc-panel-has-article" : ""}`}
      >
        {/* Header */}
        <div className="amboss-toc-header">
          <div style={{ display: "flex", alignItems: "center", gap: 10, marginBottom: 12 }}>
            <div className="amboss-toc-icon">
              <BookOpen size={15} color="#0DBF8F" />
            </div>
            <div style={{ flex: 1 }}>
              <div style={{ fontSize: 15, fontWeight: 700, color: "var(--text-primary)" }}>AMBOSS</div>
              <div style={{ fontSize: 11, color: "var(--text-muted)" }}>6,930 clinical articles</div>
            </div>
            {/* Close button visible on mobile */}
            <button
              className="amboss-toc-close"
              onClick={() => setTocOpen(false)}
              aria-label="Close navigation"
            >
              <X size={18} />
            </button>
          </div>

          {/* Search box */}
          <form onSubmit={handleSearch} style={{ position: "relative" }}>
            <Search size={15} color="var(--text-muted)" style={{
              position: "absolute", left: 12, top: "50%", transform: "translateY(-50%)",
            }} />
            <input
              value={search}
              onChange={e => handleSearchChange(e.target.value)}
              onFocus={() => suggestions.length > 0 && setShowSuggestions(true)}
              placeholder="Search articles..."
              className="amboss-search-input"
            />
            {search && (
              <button type="button" onClick={() => { setSearch(""); setSuggestions([]); setShowSuggestions(false); }}
                style={{ position: "absolute", right: 10, top: "50%", transform: "translateY(-50%)", background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex" }}>
                <X size={14} />
              </button>
            )}

            {/* Autocomplete dropdown */}
            {showSuggestions && suggestions.length > 0 && (
              <div className="amboss-autocomplete-dropdown">
                {suggestions.map(s => (
                  <button
                    key={s.id}
                    type="button"
                    onClick={() => { setSearch(s.title); loadArticle(s.id, s.title); }}
                    className="amboss-autocomplete-item"
                  >
                    <BookOpen size={12} style={{ flexShrink: 0, opacity: 0.5 }} />
                    {s.title}
                  </button>
                ))}
              </div>
            )}
          </form>
        </div>

        {/* TOC tree */}
        <div className="amboss-toc-tree">
          {specialties.map(sp => (
            <TocNode
              key={sp.id} node={sp}
              selectedId={article?.id ?? null}
              onSelect={(docId, title) => loadArticle(docId, title)}
            />
          ))}
        </div>
      </div>

      {/* ── Article viewer ──────────────────────────────────────────── */}
      <div className="amboss-article-main">
        {loading && (
          <div className="amboss-loading-bar" />
        )}

        {article ? (
          <>
            {/* Article toolbar */}
            <div className="amboss-article-toolbar">
              <button
                className="amboss-toolbar-btn amboss-back-btn"
                onClick={handleBack}
                aria-label="Back to articles"
              >
                <ArrowLeft size={18} />
              </button>
              <span className="amboss-toolbar-title">
                {article.title}
              </span>
              <span className="amboss-toolbar-badge">
                AMBOSS
              </span>
              {/* TOC toggle button — visible on mobile only */}
              <button
                className="amboss-toolbar-btn amboss-toc-toggle"
                onClick={() => setTocOpen(!tocOpen)}
                aria-label="Toggle navigation"
              >
                <Menu size={18} />
              </button>
            </div>

            <div className="amboss-article-content">
              <iframe
                key={`${article.id}-${articleTheme}`}
                ref={iframeRef}
                // Load from the backend so relative URLs inside the decrypted
                // article (images/fonts/late base64-decoded assets) resolve
                // against localhost:8000 rather than about:srcdoc.
                src={`${getBackendUrl()}/amboss/article/${article.id}?theme=${articleTheme}`}
                sandbox="allow-scripts allow-same-origin"
                onLoad={() => setLoading(false)}
                className="amboss-article-iframe"
                style={{ background: darkModeOn ? "#0f172a" : "#ffffff" }}
                title={article.title}
              />
            </div>
          </>
        ) : (
          /* List / Welcome state — on mobile this is the primary view */
          <div className="amboss-welcome-state">
            {/* Mobile header with search */}
            <div className="amboss-mobile-header">
              <div className="amboss-toc-icon" style={{ width: 36, height: 36, borderRadius: 10 }}>
                <BookOpen size={18} color="#0DBF8F" />
              </div>
              <div>
                <div style={{ fontSize: 17, fontWeight: 700, color: "var(--text-primary)" }}>AMBOSS</div>
                <div style={{ fontSize: 12, color: "var(--text-muted)" }}>6,930 clinical articles</div>
              </div>
            </div>

            {/* Mobile search bar */}
            <div className="amboss-mobile-search">
              <form onSubmit={handleSearch} style={{ position: "relative" }}>
                <Search size={16} color="var(--text-muted)" style={{
                  position: "absolute", left: 14, top: "50%", transform: "translateY(-50%)",
                }} />
                <input
                  value={search}
                  onChange={e => handleSearchChange(e.target.value)}
                  onFocus={() => suggestions.length > 0 && setShowSuggestions(true)}
                  placeholder="Search articles..."
                  className="amboss-search-input amboss-search-input-mobile"
                />
                {search && (
                  <button type="button" onClick={() => { setSearch(""); setSuggestions([]); setShowSuggestions(false); }}
                    style={{ position: "absolute", right: 12, top: "50%", transform: "translateY(-50%)", background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex" }}>
                    <X size={16} />
                  </button>
                )}
                {showSuggestions && suggestions.length > 0 && (
                  <div className="amboss-autocomplete-dropdown">
                    {suggestions.map(s => (
                      <button
                        key={s.id}
                        type="button"
                        onClick={() => { setSearch(s.title); loadArticle(s.id, s.title); }}
                        className="amboss-autocomplete-item"
                      >
                        <BookOpen size={12} style={{ flexShrink: 0, opacity: 0.5 }} />
                        {s.title}
                      </button>
                    ))}
                  </div>
                )}
              </form>
            </div>

            {/* Mobile: browsable specialty list */}
            <div className="amboss-mobile-toc">
              {specialties.map(sp => (
                <TocNode
                  key={sp.id} node={sp}
                  selectedId={null}
                  onSelect={(docId, title) => loadArticle(docId, title)}
                />
              ))}
            </div>

            {/* Desktop: centered welcome */}
            <div className="amboss-welcome-center">
              <div className="amboss-welcome-icon">
                <BookOpen size={32} color="#0DBF8F" />
              </div>
              <div style={{ textAlign: "center" }}>
                <p style={{ fontSize: 17, fontWeight: 600, color: "var(--text-primary)", marginBottom: 6 }}>
                  AMBOSS Clinical Knowledge
                </p>
                <p style={{ fontSize: 14, color: "var(--text-muted)" }}>Search or browse the TOC to open an article</p>
              </div>
            </div>
          </div>
        )}
      </div>

      <style>{`
        @keyframes amboss-progress {
          0%   { transform: translateX(-100%); }
          100% { transform: translateX(100vw); }
        }
        @keyframes amboss-slide-in {
          from { transform: translateX(-100%); }
          to   { transform: translateX(0); }
        }
        @keyframes amboss-fade-in {
          from { opacity: 0; }
          to   { opacity: 1; }
        }
      `}</style>
    </div>
  );
}
