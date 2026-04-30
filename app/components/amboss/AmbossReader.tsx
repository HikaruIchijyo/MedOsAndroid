"use client";
import { useState, useEffect, useRef, useCallback } from "react";
import { Search, ChevronRight, ChevronDown, X, BookOpen, ArrowLeft } from "lucide-react";
import { getBackendUrl } from "@/lib/api";
import { useSearchParams } from "next/navigation";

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
        style={{
          width: "100%", textAlign: "left",
          border: "none", cursor: "pointer", padding: "5px 8px",
          borderRadius: 5,
          background: isSelected ? "rgba(13,191,143,0.12)" : "transparent",
          color: isSelected ? "#0DBF8F" : "var(--text-secondary)",
          display: "flex", alignItems: "center", gap: 6, fontSize: 13,
        }}
      >
        {isLeaf ? (
          <BookOpen size={11} style={{ flexShrink: 0, opacity: 0.6 }} />
        ) : open ? (
          <ChevronDown size={11} style={{ flexShrink: 0 }} />
        ) : (
          <ChevronRight size={11} style={{ flexShrink: 0 }} />
        )}
        <span style={{ flex: 1, lineHeight: 1.4 }}>{node.name}</span>
      </button>
      {open && children && (
        <div style={{ paddingLeft: 14 }}>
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
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const debounceRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  // Ref-based mutex: prevents stale-closure race where searchParams update (from
  // replaceState being intercepted by Next.js App Router) fires the effect with
  // the old article.id before setArticle commits, causing the article to revert.
  const activeDocIdRef = useRef<number | null>(null);

  const loadArticle = useCallback((docId: number, title: string) => {
    if (!docId) return;
    activeDocIdRef.current = docId;
    setLoading(true);
    setShowSuggestions(false);
    const art: Article = { id: docId, title };
    setArticle(art);
    setHistory(prev => [...prev.slice(-19), art]);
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

  return (
    <div style={{ flex: 1, display: "flex", height: "100%", overflow: "hidden" }}>
      {/* ── Left panel: TOC + Search ───────────────────────────────── */}
      <div style={{
        width: 260, flexShrink: 0,
        borderRight: "1px solid var(--border)",
        display: "flex", flexDirection: "column",
        background: "var(--bg-base)",
      }}>
        {/* Header */}
        <div style={{
          padding: "14px 16px 12px",
          borderBottom: "1px solid var(--border)",
          background: "var(--bg-card)",
        }}>
          <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 10 }}>
            <div style={{
              width: 28, height: 28, borderRadius: 7,
              background: "rgba(13,191,143,0.15)",
              border: "1px solid rgba(13,191,143,0.3)",
              display: "flex", alignItems: "center", justifyContent: "center",
            }}>
              <BookOpen size={13} color="#0DBF8F" />
            </div>
            <div>
              <div style={{ fontSize: 13, fontWeight: 700, color: "var(--text-primary)" }}>AMBOSS</div>
              <div style={{ fontSize: 10, color: "var(--text-muted)" }}>6,930 clinical articles</div>
            </div>
          </div>

          {/* Search box */}
          <form onSubmit={handleSearch} style={{ position: "relative" }}>
            <Search size={13} color="var(--text-muted)" style={{
              position: "absolute", left: 10, top: "50%", transform: "translateY(-50%)",
            }} />
            <input
              value={search}
              onChange={e => handleSearchChange(e.target.value)}
              onFocus={() => suggestions.length > 0 && setShowSuggestions(true)}
              placeholder="Search articles..."
              style={{ width: "100%", padding: "7px 28px 7px 30px", fontSize: 12 }}
            />
            {search && (
              <button type="button" onClick={() => { setSearch(""); setSuggestions([]); setShowSuggestions(false); }}
                style={{ position: "absolute", right: 8, top: "50%", transform: "translateY(-50%)", background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex" }}>
                <X size={12} />
              </button>
            )}

            {/* Autocomplete dropdown */}
            {showSuggestions && suggestions.length > 0 && (
              <div style={{
                position: "absolute", top: "calc(100% + 4px)", left: 0, right: 0,
                background: "var(--bg-card)", border: "1px solid var(--border)",
                borderRadius: 8, boxShadow: "0 8px 24px rgba(0,0,0,0.3)",
                zIndex: 50, maxHeight: 280, overflowY: "auto",
              }}>
                {suggestions.map(s => (
                  <button
                    key={s.id}
                    type="button"
                    onClick={() => { setSearch(s.title); loadArticle(s.id, s.title); }}
                    style={{
                      width: "100%", textAlign: "left", padding: "8px 12px",
                      background: "none", border: "none", cursor: "pointer",
                      fontSize: 12, color: "var(--text-secondary)", borderBottom: "1px solid var(--border)",
                    }}
                    onMouseEnter={e => (e.currentTarget.style.background = "var(--bg-card-hover)")}
                    onMouseLeave={e => (e.currentTarget.style.background = "none")}
                  >
                    {s.title}
                  </button>
                ))}
              </div>
            )}
          </form>
        </div>

        {/* TOC tree */}
        <div style={{ flex: 1, overflow: "auto", padding: "8px 8px" }}>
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
      <div style={{ flex: 1, display: "flex", flexDirection: "column", overflow: "hidden" }}>
        {loading && (
          <div style={{
            position: "absolute", top: 0, left: 0, right: 0,
            height: 2, background: "#0DBF8F",
            animation: "amboss-progress 1.2s ease-in-out infinite",
            zIndex: 20,
          }} />
        )}

        {article ? (
          <>
            {/* Article toolbar */}
            <div style={{
              padding: "10px 16px", borderBottom: "1px solid var(--border)",
              background: "var(--bg-card)", display: "flex", alignItems: "center", gap: 10,
              flexShrink: 0,
            }}>
              <button
                onClick={() => setArticle(null)}
                style={{ background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex" }}
              >
                <ArrowLeft size={15} />
              </button>
              <span style={{ fontSize: 13, fontWeight: 600, color: "var(--text-primary)", flex: 1 }}>
                {article.title}
              </span>
              <span style={{ fontSize: 10, color: "var(--text-muted)", background: "rgba(13,191,143,0.1)", padding: "2px 8px", borderRadius: 10, border: "1px solid rgba(13,191,143,0.2)" }}>
                AMBOSS
              </span>
            </div>

            <iframe
              key={article.id}
              ref={iframeRef}
              // Load from the backend so relative URLs inside the decrypted
              // article (images/fonts/late base64-decoded assets) resolve
              // against localhost:8000 rather than about:srcdoc.
              src={`${getBackendUrl()}/amboss/article/${article.id}`}
              sandbox="allow-scripts allow-same-origin"
              onLoad={() => setLoading(false)}
              style={{ flex: 1, border: "none", background: "#fff" }}
              title={article.title}
            />
          </>
        ) : (
          /* Welcome / placeholder */
          <div style={{
            flex: 1, display: "flex", flexDirection: "column",
            alignItems: "center", justifyContent: "center",
            color: "var(--text-muted)", gap: 12,
          }}>
            <div style={{
              width: 64, height: 64, borderRadius: 16,
              background: "rgba(13,191,143,0.1)", border: "1px solid rgba(13,191,143,0.2)",
              display: "flex", alignItems: "center", justifyContent: "center",
            }}>
              <BookOpen size={28} color="#0DBF8F" />
            </div>
            <div style={{ textAlign: "center" }}>
              <p style={{ fontSize: 15, fontWeight: 600, color: "var(--text-primary)", marginBottom: 4 }}>
                AMBOSS Clinical Knowledge
              </p>
              <p style={{ fontSize: 13 }}>Search or browse the TOC to open an article</p>
            </div>
          </div>
        )}
      </div>

      <style>{`
        @keyframes amboss-progress {
          0%   { transform: translateX(-100%); }
          100% { transform: translateX(100vw); }
        }
      `}</style>
    </div>
  );
}
