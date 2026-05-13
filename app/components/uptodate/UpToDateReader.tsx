"use client";
import { useState, useCallback, useEffect, useRef } from "react";
import TOCPanel from "./TOCPanel";
import ArticleViewer from "./ArticleViewer";
import GraphicDrawer from "./GraphicDrawer";
import { PanelLeftClose, PanelLeft } from "lucide-react";
import { getBackendUrl } from "@/lib/api";
import { useSearchParams } from "next/navigation";
import { recordRecent } from "@/lib/useRecent";

export interface RelatedTopic {
  id: number;
  title: string;
  subtype: string;
}

export interface RelatedGraphic {
  id: number;
  title: string;
  label: string;
  subtype: string;
}

export interface UTDTopic {
  topic_id: number;
  title: string;
  toc_path: string[];
  content_url: string;
  outline_html?: string;
  related_topics?: RelatedTopic[];
  related_graphics?: RelatedGraphic[];
}

interface UTDSearchHit {
  topic_id: number;
  title: string;
}

const QUERY_STOP_WORDS = new Set([
  "a", "an", "and", "in", "of", "or", "the", "to", "with",
  "adult", "adults", "patient", "patients",
]);

const SEARCH_STOP_WORDS = new Set([
  ...QUERY_STOP_WORDS,
  "approach", "diagnosis", "diagnostic", "evaluation", "initial",
  "management", "new", "onset", "workup",
]);

function topicTokens(value: string, stopWords = QUERY_STOP_WORDS) {
  return value
    .toLowerCase()
    .match(/[a-z0-9]+/g)
    ?.filter(token => token.length > 2 && !stopWords.has(token)) || [];
}

function topicSearchQueries(value: string) {
  const cleaned = value.replace(/[–—:]/g, " ").replace(/\s+/g, " ").trim();
  const keywords = topicTokens(cleaned, SEARCH_STOP_WORDS);
  const queries = [cleaned];
  if (keywords.length) {
    queries.push(keywords.join(" "));
    if (keywords.length > 3) queries.push(keywords.slice(-3).join(" "));
    if (keywords.length > 2) queries.push(keywords.slice(-2).join(" "));
  }
  return Array.from(new Set(queries.filter(q => q.length >= 2)));
}

function scoreTopicHit(query: string, hit: UTDSearchHit) {
  const title = hit.title.toLowerCase();
  const queryLower = query.toLowerCase();
  const tokens = topicTokens(query);
  let score = 0;
  if (title.includes(queryLower)) score += 100;
  for (const token of tokens) {
    if (title.includes(token)) score += 18;
  }
  for (const cue of ["approach", "diagnosis", "evaluation", "initial", "management"]) {
    if (queryLower.includes(cue) && title.includes(cue)) score += 16;
  }
  if (/^calculator:/i.test(hit.title)) score -= 80;
  return score - hit.title.length * 0.02;
}

export default function UpToDateReader() {
  const searchParams = useSearchParams();
  const [currentTopic, setCurrentTopic] = useState<UTDTopic | null>(null);
  const [loading, setLoading] = useState(false);
  const [tocOpen, setTocOpen] = useState(true);
  const [isPhone, setIsPhone] = useState(false);
  const [graphicId, setGraphicId] = useState<number | null>(null);

  // Ref-based mutex: prevents concurrent/duplicate loads regardless of render timing.
  // Using a ref (not state) so guard checks are always against the latest value,
  // even before React commits a new render cycle.
  const activeTopicIdRef = useRef<number | null>(null);

  const loadTopic = useCallback(async (topicId: number) => {
    if (activeTopicIdRef.current === topicId) return;
    activeTopicIdRef.current = topicId;
    setLoading(true);
    try {
      const r = await fetch(`${getBackendUrl()}/utd/topic/${topicId}`);
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const meta = await r.json();
      const contentUrl = `${getBackendUrl()}${meta.content_url}`;
      const data: UTDTopic = { ...meta, content_url: contentUrl };
      setCurrentTopic(data);
      recordRecent({
        tag: "UTD",
        label: data.title,
        href: `/uptodate?t=${topicId}`,
        source: "uptodate",
        kind: "article",
      });
      if (typeof window !== "undefined" && window.matchMedia("(max-width: 640px)").matches) {
        setTocOpen(false);
      }
      window.history.replaceState({ topicId }, data.title, `/uptodate?t=${topicId}`);
      const key = "utd_history";
      const prev: { id: number; title: string }[] = JSON.parse(
        localStorage.getItem(key) || "[]"
      );
      const deduped = prev.filter(h => h.id !== topicId);
      deduped.unshift({ id: topicId, title: data.title });
      localStorage.setItem(key, JSON.stringify(deduped.slice(0, 20)));
    } catch (e) {
      console.error("Failed to load topic:", e);
      activeTopicIdRef.current = null;
    } finally {
      setLoading(false);
    }
  }, []);

  // Report current topic to backend so the extension syncs automatically
  useEffect(() => {
    if (!currentTopic?.title) return;
    fetch(`${getBackendUrl()}/session/state`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        current_term: currentTopic.title,
        current_source: "utd",
        current_id: String(currentTopic.topic_id),
        current_title: currentTopic.title,
        qbank_active: false,
      }),
    }).catch(() => {});
  }, [currentTopic?.topic_id]);

  useEffect(() => {
    const query = window.matchMedia("(max-width: 640px)");
    const sync = () => {
      setIsPhone(query.matches);
      if (query.matches) setTocOpen(false);
      else setTocOpen(true);
    };
    sync();
    query.addEventListener("change", sync);
    return () => query.removeEventListener("change", sync);
  }, []);

  const resolveTopicQuery = useCallback(async (query: string) => {
    const seen = new Set<number>();
    const hits: UTDSearchHit[] = [];
    for (const candidate of topicSearchQueries(query)) {
      const r = await fetch(`${getBackendUrl()}/utd/search?q=${encodeURIComponent(candidate)}&limit=80`);
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const data = await r.json() as UTDSearchHit[];
      for (const hit of data) {
        const topicId = Number(hit.topic_id || "");
        if (!topicId || seen.has(topicId)) continue;
        seen.add(topicId);
        hits.push(hit);
      }
      if (hits.length >= 20) break;
    }
    hits.sort((a, b) => scoreTopicHit(query, b) - scoreTopicHit(query, a));
    return Number(hits[0]?.topic_id || "");
  }, []);

  // Load from URL param only on initial mount — never re-run on searchParams change.
  // Re-running on searchParams causes an infinite loop in Next.js App Router because
  // history.replaceState is intercepted and schedules a searchParams update in a
  // separate render cycle from setCurrentTopic, making the guard check see stale state.
  useEffect(() => {
    const initial = Number(searchParams.get("t") || "");
    const initialGraphic = Number(searchParams.get("g") || "");
    const initialQuery = (searchParams.get("q") || "").trim();
    if (initialGraphic) setGraphicId(initialGraphic);
    if (initial) {
      loadTopic(initial);
      return;
    }
    if (initialQuery.length >= 2) {
      setLoading(true);
      resolveTopicQuery(initialQuery)
        .then(async topicId => {
          if (topicId) await loadTopic(topicId);
        })
        .catch(e => {
          console.error("Failed to resolve topic query:", e);
          activeTopicIdRef.current = null;
        })
        .finally(() => setLoading(false));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <div className="utd-reader-shell" style={{ flex: 1, display: "flex", height: "100%", overflow: "hidden", position: "relative" }}>

      {/* Left TOC panel */}
      <div className={`utd-toc-drawer ${tocOpen ? "is-open" : ""}`} style={{
        width: isPhone ? undefined : (tocOpen ? 260 : 0),
        minWidth: isPhone ? undefined : (tocOpen ? 260 : 0),
        transition: isPhone ? undefined : "width 0.2s, min-width 0.2s",
        overflow: "hidden",
        borderRight: (!isPhone && tocOpen) ? "1px solid var(--border)" : "none",
        background: "var(--bg-sidebar)",
        flexShrink: 0,
        display: "flex",
        flexDirection: "column",
      }}>
        {(tocOpen || isPhone) && (
          <TOCPanel onSelectTopic={loadTopic} currentTopicId={currentTopic?.topic_id ?? null} onClose={isPhone ? () => setTocOpen(false) : undefined} />
        )}
      </div>
      <button
        className="utd-mobile-scrim"
        type="button"
        aria-label="Close topic browser"
        onClick={() => setTocOpen(false)}
      />

      {/* Centre: article + sidebar */}
      <div className="utd-reader-content" style={{ flex: 1, display: "flex", flexDirection: "column", overflow: "hidden", minWidth: 0 }}>
        {/* Toolbar */}
        <div className="utd-reader-toolbar" style={{
          display: "flex", alignItems: "center", gap: 8,
          padding: "7px 14px", borderBottom: "1px solid var(--border)",
          background: "var(--bg-card)", flexShrink: 0,
        }}>
          <button
            onClick={() => setTocOpen(v => !v)}
            title={tocOpen ? "Hide contents" : "Show contents"}
            style={{ background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", padding: 4, display: "flex" }}
          >
            {tocOpen ? <PanelLeftClose size={15} /> : <PanelLeft size={15} />}
            <span className="utd-mobile-topics-label">Topics</span>
          </button>

          {currentTopic && (
            <>
              <div style={{ width: 1, height: 18, background: "var(--border)" }} />
              <div style={{ display: "flex", alignItems: "center", gap: 4, flex: 1, minWidth: 0, overflow: "hidden" }}>
                {currentTopic.toc_path.map((seg, i) => (
                  <span key={i} style={{ display: "flex", alignItems: "center", gap: 4, minWidth: 0 }}>
                    {i > 0 && <span style={{ color: "var(--text-muted)", fontSize: 11 }}>/</span>}
                    <span style={{
                      fontSize: 11,
                      color: i === currentTopic.toc_path.length - 1 ? "var(--text-secondary)" : "var(--text-muted)",
                      whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis",
                      maxWidth: 160,
                    }}>{seg}</span>
                  </span>
                ))}
              </div>
            </>
          )}
          {!currentTopic && isPhone && (
            <span className="utd-mobile-toolbar-title">Find a topic</span>
          )}
        </div>

        <ArticleViewer
          topic={currentTopic}
          loading={loading}
          onTopicLink={loadTopic}
          onGraphicLink={setGraphicId}
        />
      </div>

      {/* Graphic drawer */}
      {graphicId !== null && (
        <GraphicDrawer graphicId={graphicId} onClose={() => setGraphicId(null)} />
      )}
    </div>
  );
}
