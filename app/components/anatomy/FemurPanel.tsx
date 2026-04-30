"use client";
import { useState, useEffect, useCallback } from "react";
import { X, ArrowLeft, ZoomIn, ChevronRight } from "lucide-react";
import { getBackendUrl } from "@/lib/api";

// ── Types ─────────────────────────────────────────────────────────────────────

interface Treatment {
  id: string;
  label: string;
  skill_level: 1 | 2 | 3;
  equipment_level: 1 | 2 | 3;
  main_indications: string;
  approach_slug: string | null;
  content_slug: string | null;
}

interface Variant {
  id: string;
  label: string;
  description: string;
}

interface Group {
  id: string;
  label: string;
  ao_code: string;
  description: string;
  complexity: 1 | 2 | 3;
  variants: Variant[];
  treatments: Treatment[];
}

interface Segment {
  id: string;
  label: string;
  ao_code: string;
  color: string;
  description: string;
  approaches_slug: string | null;
  preparation_slug: string | null;
  further_reading_slug: string | null;
  groups: Group[];
}

interface AoSection {
  id: string;
  heading: string;
  html: string;
  figures: { file: string; caption: string }[];
}

interface AoPage {
  title: string;
  sections: AoSection[];
}

type View =
  | { type: "segments" }
  | { type: "fractures"; segment: Segment }
  | { type: "treatments"; segment: Segment; group: Group; variant: Variant }
  | { type: "detail"; segment: Segment; group: Group; variant: Variant; treatment: Treatment };

// ── Skill / Equipment dots ────────────────────────────────────────────────────

function LevelDots({ level, color }: { level: 1 | 2 | 3; color: string }) {
  return (
    <div style={{ display: "flex", gap: 3 }}>
      {[1, 2, 3].map(i => (
        <div key={i} style={{
          width: 8, height: 8, borderRadius: "50%",
          background: i <= level ? color : "var(--border)",
          border: `1px solid ${i <= level ? color : "var(--border)"}`,
        }} />
      ))}
    </div>
  );
}

// ── Femur SVG ─────────────────────────────────────────────────────────────────

function FemurSVG({ onSelect, activeId }: { onSelect: (id: "proximal" | "shaft" | "distal") => void; activeId?: string }) {
  const zones = [
    {
      id: "proximal" as const,
      // Femoral head + neck + greater trochanter area
      d: "M 80,15 C 95,15 108,25 112,40 C 116,55 108,65 100,70 L 105,115 L 65,115 L 70,70 C 62,65 54,55 58,40 C 62,25 65,15 80,15 Z",
      color: "#f59e0b",
    },
    {
      id: "shaft" as const,
      // Long straight femoral shaft
      d: "M 65,120 L 60,270 L 100,270 L 95,120 Z",
      color: "#3b82f6",
    },
    {
      id: "distal" as const,
      // Distal femur / condyles — wider at bottom
      d: "M 60,274 L 50,295 C 45,310 42,325 48,340 L 72,345 L 88,345 L 112,345 C 118,325 115,310 110,295 L 100,274 Z",
      color: "#22c55e",
    },
  ];

  const labels = [
    { id: "proximal", x: 130, y: 70, text: "Proximal" },
    { id: "shaft", x: 115, y: 195, text: "Shaft" },
    { id: "distal", x: 120, y: 315, text: "Distal" },
  ];

  return (
    <svg viewBox="0 0 200 360" width={72} height={155} style={{ overflow: "visible", flexShrink: 0 }}>
      {zones.map(z => (
        <path key={z.id} d={z.d}
          fill={activeId === z.id ? z.color : `${z.color}30`}
          stroke={z.color} strokeWidth={activeId === z.id ? 2.5 : 1.5}
          style={{ cursor: "pointer", transition: "fill 0.15s" }}
          onClick={() => onSelect(z.id)}
          onMouseEnter={e => { (e.target as SVGPathElement).style.fill = `${z.color}70`; }}
          onMouseLeave={e => { (e.target as SVGPathElement).style.fill = activeId === z.id ? z.color : `${z.color}30`; }}
        />
      ))}
      {labels.map(l => (
        <text key={l.id} x={l.x} y={l.y} fontSize={9} fill="var(--text-muted)"
          style={{ userSelect: "none", pointerEvents: "none" }}>{l.text}</text>
      ))}
    </svg>
  );
}

// ── Figure zoom modal ─────────────────────────────────────────────────────────

function FigureZoom({ src, caption, onClose }: { src: string; caption: string; onClose: () => void }) {
  return (
    <div onClick={onClose} style={{ position: "fixed", inset: 0, zIndex: 9999, background: "rgba(0,0,0,0.85)", display: "flex", alignItems: "center", justifyContent: "center" }}>
      <div onClick={e => e.stopPropagation()} style={{ maxWidth: "90vw", maxHeight: "90vh", textAlign: "center" }}>
        <img src={src} alt={caption} style={{ maxWidth: "100%", maxHeight: "80vh", borderRadius: 8 }} />
        {caption && <p style={{ color: "#fff", fontSize: 12, marginTop: 8, opacity: 0.8 }}>{caption}</p>}
        <button onClick={onClose} style={{ marginTop: 12, padding: "6px 18px", background: "rgba(255,255,255,0.15)", border: "1px solid rgba(255,255,255,0.3)", borderRadius: 4, color: "#fff", cursor: "pointer", fontSize: 12 }}>Close</button>
      </div>
    </div>
  );
}

// ── Scraped content renderer — continuous scroll, image+text side-by-side ────

const SKIP_CAPTIONS = ["ao milestones", "new content", "newsletter", "course", "login", "register"];

function ScrapedContent({ slug, color }: { slug: string; color: string }) {
  const [page, setPage] = useState<AoPage | null>(null);
  const [children, setChildren] = useState<{ slug: string; title: string }[]>([]);
  const [loading, setLoading] = useState(true);
  const [childSlug, setChildSlug] = useState<string | null>(null);
  const [zoom, setZoom] = useState<{ src: string; caption: string } | null>(null);

  useEffect(() => {
    setLoading(true);
    setPage(null);
    setChildren([]);
    setChildSlug(null);
    fetch(`${getBackendUrl()}/ao/page?slug=${encodeURIComponent(slug)}`)
      .then(r => r.ok ? r.json() : null)
      .then((d: AoPage | null) => {
        setPage(d);
        // Fetch children when page is missing OR is a nav page (all sections empty)
        const needsChildren = !d || d.sections.length === 0 || d.sections.every(s => !s.html.trim());
        if (needsChildren) {
          fetch(`${getBackendUrl()}/ao/children?slug=${encodeURIComponent(slug)}`)
            .then(r => r.ok ? r.json() : { children: [] })
            .then(c => { setChildren(c.children ?? []); setLoading(false); })
            .catch(() => setLoading(false));
        } else {
          setLoading(false);
        }
      })
      .catch(() => setLoading(false));
  }, [slug]);

  const figUrl = (s: string, fig: string) =>
    `${getBackendUrl()}/ao/figure?slug=${encodeURIComponent(s)}&fig=${encodeURIComponent(fig)}`;

  const isSkipFig = (caption: string) =>
    SKIP_CAPTIONS.some(k => caption.toLowerCase().includes(k));

  if (childSlug) {
    return (
      <div>
        <button onClick={() => setChildSlug(null)} style={{ display: "flex", alignItems: "center", gap: 5, fontSize: 11, color: "var(--text-muted)", background: "none", border: "none", cursor: "pointer", padding: "0 0 12px", fontWeight: 600 }}>
          <ArrowLeft size={12} /> Back to list
        </button>
        <ScrapedContent slug={childSlug} color={color} />
      </div>
    );
  }

  if (loading) return <div style={{ padding: 32, textAlign: "center", fontSize: 11, color: "var(--text-muted)" }}>Loading…</div>;

  if (children.length > 0) {
    return (
      <div>
        <p style={{ fontSize: 10, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.07em", marginBottom: 10 }}>Select an approach</p>
        {children.map(c => (
          <div key={c.slug} onClick={() => setChildSlug(c.slug)}
            style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "10px 12px", marginBottom: 6, borderRadius: 8, border: "1px solid var(--border)", background: "var(--bg-card)", cursor: "pointer" }}
            onMouseEnter={e => { (e.currentTarget as HTMLElement).style.borderColor = color; }}
            onMouseLeave={e => { (e.currentTarget as HTMLElement).style.borderColor = "var(--border)"; }}>
            <span style={{ fontSize: 12, fontWeight: 600, color: "var(--text-primary)" }}>{c.title}</span>
            <ChevronRight size={13} color={color} />
          </div>
        ))}
      </div>
    );
  }

  if (!page) return <div style={{ padding: 32, textAlign: "center", fontSize: 12, color: "var(--text-muted)" }}>Content not yet available.</div>;

  const allFigs = page.sections.flatMap(s => s.figures.filter(f => !isSkipFig(f.caption)));
  const allFigsInLastOnly = page.sections.length > 1 &&
    page.sections.slice(0, -1).every(s => s.figures.length === 0) &&
    page.sections[page.sections.length - 1].figures.length > 0;

  const getFigsForSection = (sIdx: number, totalSections: number) => {
    if (!allFigsInLastOnly) return page.sections[sIdx].figures.filter(f => !isSkipFig(f.caption));
    const perSection = Math.ceil(allFigs.length / totalSections);
    return allFigs.slice(sIdx * perSection, sIdx * perSection + perSection);
  };

  const contentSections = page.sections.filter(s => s.heading || s.html);

  return (
    <div>
      {contentSections.map((section, sIdx) => {
        const figs = getFigsForSection(page.sections.indexOf(section), contentSections.length);
        const hasContent = section.html || figs.length > 0;
        if (!hasContent && !section.heading) return null;

        return (
          <div key={section.id} style={{
            marginBottom: 0,
            borderBottom: sIdx < contentSections.length - 1 ? "1px solid var(--border)" : "none",
            paddingBottom: 16, paddingTop: sIdx === 0 ? 0 : 16,
          }}>
            {section.heading && (
              <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 10 }}>
                <div style={{ width: 18, height: 18, borderRadius: "50%", background: color, display: "flex", alignItems: "center", justifyContent: "center", flexShrink: 0 }}>
                  <span style={{ fontSize: 9, fontWeight: 800, color: "#fff" }}>{sIdx + 1}</span>
                </div>
                <span style={{ fontSize: 12, fontWeight: 700, color: "var(--text-primary)" }}>{section.heading}</span>
              </div>
            )}

            {figs.length > 0 ? (
              <div>
                {figs.map((fig, fIdx) => (
                  <div key={fIdx} style={{ display: "flex", gap: 10, marginBottom: fIdx < figs.length - 1 ? 12 : 0 }}>
                    <div style={{ flexShrink: 0, width: 130, position: "relative" }}
                      onClick={() => setZoom({ src: figUrl(slug, fig.file), caption: fig.caption })}>
                      <img src={figUrl(slug, fig.file)} alt={fig.caption}
                        style={{ width: "100%", borderRadius: 6, display: "block", cursor: "zoom-in", border: "1px solid var(--border)" }} />
                      <button style={{ position: "absolute", top: 4, right: 4, background: "rgba(0,0,0,0.55)", border: "none", borderRadius: 3, padding: "2px 4px", cursor: "pointer", color: "#fff", display: "flex" }}>
                        <ZoomIn size={9} />
                      </button>
                    </div>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      {fIdx === 0 && section.html ? (
                        <div className="ao-prose" style={{ fontSize: 11, lineHeight: 1.65, color: "var(--text-primary)" }}
                          dangerouslySetInnerHTML={{ __html: section.html }} />
                      ) : (
                        fig.caption && <p style={{ fontSize: 10, color: "var(--text-muted)", lineHeight: 1.45, margin: 0, fontStyle: "italic" }}>{fig.caption}</p>
                      )}
                    </div>
                  </div>
                ))}
                {figs[0]?.caption && section.html && (
                  <p style={{ fontSize: 10, color: "var(--text-muted)", marginTop: 5, lineHeight: 1.4, fontStyle: "italic" }}>{figs[0].caption}</p>
                )}
              </div>
            ) : (
              section.html && (
                <div className="ao-prose" style={{ fontSize: 11, lineHeight: 1.65, color: "var(--text-primary)" }}
                  dangerouslySetInnerHTML={{ __html: section.html }} />
              )
            )}
          </div>
        );
      })}

      {zoom && <FigureZoom src={zoom.src} caption={zoom.caption} onClose={() => setZoom(null)} />}
    </div>
  );
}

// ── Panel header ──────────────────────────────────────────────────────────────

function PanelHeader({ onBack, onClose, children }: {
  onBack?: () => void; onClose: () => void; children: React.ReactNode;
}) {
  return (
    <div style={{ display: "flex", alignItems: "center", gap: 8, padding: "10px 12px", borderBottom: "1px solid var(--border)", background: "var(--bg-card)", flexShrink: 0 }}>
      {onBack && (
        <button onClick={onBack} style={{ background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex", padding: 0, flexShrink: 0 }}>
          <ArrowLeft size={14} />
        </button>
      )}
      <div style={{ flex: 1, minWidth: 0 }}>{children}</div>
      <button onClick={onClose} style={{ background: "none", border: "none", cursor: "pointer", color: "var(--text-muted)", display: "flex", flexShrink: 0 }}>
        <X size={14} />
      </button>
    </div>
  );
}

// ── Main FemurPanel ───────────────────────────────────────────────────────────

export default function FemurPanel({ onFocusSegment, onClose }: { onFocusSegment: (meshHint: string) => void; onClose: () => void }) {
  const [data, setData] = useState<{ segments: Segment[] } | null>(null);
  const [view, setView] = useState<View>({ type: "segments" });

  useEffect(() => {
    fetch(`${getBackendUrl()}/ao/bone/femur`)
      .then(r => r.ok ? r.json() : null)
      .then((d: { segments: Segment[] } | null) => setData(d))
      .catch(() => {});
  }, []);

  const goSegment = useCallback((seg: Segment) => {
    setView({ type: "fractures", segment: seg });
    onFocusSegment("Femur");
  }, [onFocusSegment]);

  if (!data) {
    return (
      <div style={{ width: 400, borderLeft: "1px solid var(--border)", background: "var(--bg-sidebar)", display: "flex", flexDirection: "column", height: "100%" }}>
        <PanelHeader onClose={onClose}>
          <span style={{ fontSize: 13, fontWeight: 700 }}>🦴 Femur</span>
        </PanelHeader>
        <div style={{ flex: 1, display: "flex", alignItems: "center", justifyContent: "center", fontSize: 12, color: "var(--text-muted)" }}>Loading…</div>
      </div>
    );
  }

  // ── VIEW: Segments ──────────────────────────────────────────────────────────
  if (view.type === "segments") {
    return (
      <div style={{ width: 400, borderLeft: "1px solid var(--border)", background: "var(--bg-sidebar)", display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
        <PanelHeader onClose={onClose}>
          <span style={{ fontSize: 13, fontWeight: 700, color: "var(--text-primary)" }}>Femur — AO/OTA Classification</span>
        </PanelHeader>

        <div style={{ flex: 1, overflowY: "auto" }}>
          <div style={{ padding: "16px 16px 10px", display: "flex", gap: 14, alignItems: "flex-start", borderBottom: "1px solid var(--border)" }}>
            <FemurSVG onSelect={id => { const seg = data.segments.find(s => s.id === id); if (seg) goSegment(seg); }} />
            <div style={{ flex: 1 }}>
              <p style={{ fontSize: 11, fontWeight: 700, color: "var(--text-primary)", marginBottom: 4 }}>Select a segment</p>
              <p style={{ fontSize: 11, color: "var(--text-muted)", lineHeight: 1.55 }}>
                Choose proximal femur, femoral shaft, or distal femur to browse fracture types, AO/OTA codes, and evidence-based treatment options.
              </p>
              <div style={{ display: "flex", gap: 4, marginTop: 10, flexWrap: "wrap" }}>
                {data.segments.map(seg => (
                  <button key={seg.id} onClick={() => goSegment(seg)} style={{
                    fontSize: 10, fontWeight: 700, padding: "3px 8px", borderRadius: 4,
                    background: `${seg.color}18`, border: `1px solid ${seg.color}50`,
                    color: seg.color, cursor: "pointer",
                  }}>{seg.ao_code} · {seg.label}</button>
                ))}
              </div>
            </div>
          </div>

          {data.segments.map(seg => (
            <div key={seg.id} onClick={() => goSegment(seg)} style={{
              display: "flex", alignItems: "center", gap: 14, padding: "14px 16px",
              borderBottom: "1px solid var(--border)", cursor: "pointer",
            }}
              onMouseEnter={e => { (e.currentTarget as HTMLElement).style.background = "var(--bg-card-hover)"; }}
              onMouseLeave={e => { (e.currentTarget as HTMLElement).style.background = "transparent"; }}>
              <div style={{ width: 5, alignSelf: "stretch", borderRadius: 3, background: seg.color, flexShrink: 0 }} />
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 4 }}>
                  <span style={{ fontFamily: "var(--font-mono)", fontSize: 10, fontWeight: 800, background: seg.color, color: "#fff", padding: "1px 7px", borderRadius: 4 }}>{seg.ao_code}</span>
                  <span style={{ fontSize: 13, fontWeight: 700, color: "var(--text-primary)" }}>{seg.label}</span>
                </div>
                <p style={{ fontSize: 11, color: "var(--text-muted)", margin: 0 }}>{seg.description}</p>
              </div>
              <ChevronRight size={15} color="var(--text-muted)" />
            </div>
          ))}
        </div>
      </div>
    );
  }

  // ── VIEW: Fractures (classification) ────────────────────────────────────────
  if (view.type === "fractures") {
    const { segment: seg } = view;
    const COMPLEXITY_LABEL = ["", "Simple", "Moderate", "Complex"];

    return (
      <div style={{ width: 400, borderLeft: "1px solid var(--border)", background: "var(--bg-sidebar)", display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
        <PanelHeader onBack={() => setView({ type: "segments" })} onClose={onClose}>
          <div style={{ display: "flex", alignItems: "center", gap: 7 }}>
            <span style={{ fontFamily: "var(--font-mono)", fontSize: 10, fontWeight: 800, background: seg.color, color: "#fff", padding: "1px 7px", borderRadius: 4 }}>{seg.ao_code}</span>
            <span style={{ fontSize: 12, fontWeight: 700, color: "var(--text-primary)" }}>{seg.label}</span>
          </div>
        </PanelHeader>

        <div style={{ padding: "10px 16px", borderBottom: "1px solid var(--border)", background: "var(--bg-card)", display: "flex", alignItems: "center", gap: 12, flexShrink: 0 }}>
          <FemurSVG activeId={seg.id}
            onSelect={id => { const s = data.segments.find(x => x.id === id); if (s) setView({ type: "fractures", segment: s }); }} />
          <div>
            <p style={{ fontSize: 10, color: "var(--text-muted)", fontWeight: 700, textTransform: "uppercase", letterSpacing: "0.06em", marginBottom: 4 }}>Choose fracture type</p>
            <p style={{ fontSize: 11, color: "var(--text-secondary)", lineHeight: 1.5 }}>Select a fracture pattern to view treatment options and surgical approaches.</p>
          </div>
        </div>

        <div style={{ flex: 1, overflowY: "auto", padding: "10px 12px" }}>
          {seg.groups.map(group => (
            <div key={group.id} style={{ marginBottom: 10 }}>
              <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 6 }}>
                <div style={{ height: 1, flex: 1, background: "var(--border)" }} />
                <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
                  <span style={{ fontFamily: "var(--font-mono)", fontSize: 9, fontWeight: 700, color: seg.color, border: `1px solid ${seg.color}`, padding: "1px 5px", borderRadius: 3 }}>{group.ao_code}</span>
                  <span style={{ fontSize: 10, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.06em" }}>{group.label}</span>
                  <LevelDots level={group.complexity} color={seg.color} />
                  <span style={{ fontSize: 9, color: "var(--text-muted)" }}>{COMPLEXITY_LABEL[group.complexity]}</span>
                </div>
                <div style={{ height: 1, flex: 1, background: "var(--border)" }} />
              </div>

              {group.variants.map(v => (
                <div key={v.id}
                  onClick={() => setView({ type: "treatments", segment: seg, group, variant: v })}
                  style={{
                    display: "flex", alignItems: "flex-start", gap: 10,
                    padding: "11px 12px", marginBottom: 6, borderRadius: 8, cursor: "pointer",
                    border: "1px solid var(--border)", background: "var(--bg-card)",
                  }}
                  onMouseEnter={e => { (e.currentTarget as HTMLElement).style.borderColor = seg.color; (e.currentTarget as HTMLElement).style.background = `${seg.color}08`; }}
                  onMouseLeave={e => { (e.currentTarget as HTMLElement).style.borderColor = "var(--border)"; (e.currentTarget as HTMLElement).style.background = "var(--bg-card)"; }}>
                  <span style={{ fontFamily: "var(--font-mono)", fontSize: 9, fontWeight: 800, color: "#fff", background: seg.color, padding: "2px 6px", borderRadius: 4, flexShrink: 0, marginTop: 1 }}>{v.id}</span>
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <p style={{ fontSize: 12, fontWeight: 700, color: "var(--text-primary)", marginBottom: 3 }}>{v.label}</p>
                    <p style={{ fontSize: 11, color: "var(--text-muted)", lineHeight: 1.45, margin: 0 }}>{v.description}</p>
                  </div>
                  <div style={{ display: "flex", flexDirection: "column", alignItems: "flex-end", gap: 4, flexShrink: 0 }}>
                    <span style={{ fontSize: 9, color: seg.color, fontWeight: 700 }}>{group.treatments?.length ?? 0} tx</span>
                    <ChevronRight size={13} color={seg.color} />
                  </div>
                </div>
              ))}
            </div>
          ))}

          <div style={{ marginTop: 6, padding: "10px 12px", borderRadius: 8, border: "1px solid var(--border)", background: "var(--bg-card)" }}>
            <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.07em", marginBottom: 8 }}>References for this segment</p>
            <div style={{ display: "flex", gap: 5, flexWrap: "wrap" }}>
              {seg.approaches_slug && (
                <button onClick={() => setView({ type: "detail", segment: seg, group: seg.groups[0], variant: seg.groups[0].variants[0], treatment: { id: "approach", label: "Surgical Approaches", skill_level: 1, equipment_level: 1, main_indications: "", approach_slug: seg.approaches_slug, content_slug: seg.approaches_slug } })}
                  style={{ fontSize: 10, padding: "3px 9px", borderRadius: 4, border: "1px solid var(--border)", background: "var(--bg-base)", color: "var(--text-secondary)", cursor: "pointer", fontWeight: 600 }}>
                  Approaches
                </button>
              )}
              {seg.preparation_slug && (
                <button onClick={() => setView({ type: "detail", segment: seg, group: seg.groups[0], variant: seg.groups[0].variants[0], treatment: { id: "prep", label: "Patient Preparation", skill_level: 1, equipment_level: 1, main_indications: "", approach_slug: seg.preparation_slug, content_slug: seg.preparation_slug } })}
                  style={{ fontSize: 10, padding: "3px 9px", borderRadius: 4, border: "1px solid var(--border)", background: "var(--bg-base)", color: "var(--text-secondary)", cursor: "pointer", fontWeight: 600 }}>
                  Preparation
                </button>
              )}
              {seg.further_reading_slug && (
                <button onClick={() => setView({ type: "detail", segment: seg, group: seg.groups[0], variant: seg.groups[0].variants[0], treatment: { id: "fr", label: "Further Reading", skill_level: 1, equipment_level: 1, main_indications: "", approach_slug: seg.further_reading_slug, content_slug: seg.further_reading_slug } })}
                  style={{ fontSize: 10, padding: "3px 9px", borderRadius: 4, border: "1px solid var(--border)", background: "var(--bg-base)", color: "var(--text-secondary)", cursor: "pointer", fontWeight: 600 }}>
                  Further Reading
                </button>
              )}
            </div>
          </div>
        </div>
      </div>
    );
  }

  // ── VIEW: Treatment options ─────────────────────────────────────────────────
  if (view.type === "treatments") {
    const { segment: seg, group, variant } = view;

    return (
      <div style={{ width: 400, borderLeft: "1px solid var(--border)", background: "var(--bg-sidebar)", display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
        <PanelHeader onBack={() => setView({ type: "fractures", segment: seg })} onClose={onClose}>
          <div>
            <div style={{ display: "flex", alignItems: "center", gap: 6, marginBottom: 1 }}>
              <span style={{ fontFamily: "var(--font-mono)", fontSize: 9, fontWeight: 800, background: seg.color, color: "#fff", padding: "1px 6px", borderRadius: 3 }}>{variant.id}</span>
              <span style={{ fontSize: 12, fontWeight: 700, color: "var(--text-primary)" }}>{variant.label}</span>
            </div>
            <p style={{ fontSize: 10, color: "var(--text-muted)", margin: 0, lineHeight: 1.4 }}>{seg.label} · {group.label}</p>
          </div>
        </PanelHeader>

        <div style={{ padding: "10px 16px", borderBottom: "1px solid var(--border)", background: `${seg.color}08`, flexShrink: 0 }}>
          <p style={{ fontSize: 11, color: "var(--text-secondary)", lineHeight: 1.55, margin: 0 }}>{variant.description}</p>
          <div style={{ display: "flex", alignItems: "center", gap: 6, marginTop: 6 }}>
            <LevelDots level={group.complexity} color={seg.color} />
            <span style={{ fontSize: 9, color: "var(--text-muted)", fontFamily: "var(--font-mono)" }}>{group.label}</span>
          </div>
        </div>

        <div style={{ flex: 1, overflowY: "auto", padding: "12px 12px" }}>
          <p style={{ fontSize: 10, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.07em", marginBottom: 10 }}>Choose treatment</p>

          {(group.treatments ?? []).map(tx => (
            <div key={tx.id}
              onClick={() => setView({ type: "detail", segment: seg, group, variant, treatment: tx })}
              style={{ marginBottom: 10, borderRadius: 10, border: "1px solid var(--border)", background: "var(--bg-card)", cursor: "pointer", overflow: "hidden" }}
              onMouseEnter={e => { (e.currentTarget as HTMLElement).style.borderColor = seg.color; }}
              onMouseLeave={e => { (e.currentTarget as HTMLElement).style.borderColor = "var(--border)"; }}>
              <div style={{ padding: "12px 14px 10px", borderBottom: "1px solid var(--border)" }}>
                <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 6 }}>
                  <span style={{ fontSize: 13, fontWeight: 700, color: "var(--text-primary)" }}>{tx.label}</span>
                  <ChevronRight size={14} color={seg.color} />
                </div>
                <div style={{ display: "flex", gap: 16 }}>
                  <div>
                    <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Skill level</p>
                    <LevelDots level={tx.skill_level} color={seg.color} />
                  </div>
                  <div>
                    <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Equipment</p>
                    <LevelDots level={tx.equipment_level} color={seg.color} />
                  </div>
                </div>
              </div>
              <div style={{ padding: "9px 14px" }}>
                <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Main indications</p>
                <p style={{ fontSize: 11, color: "var(--text-secondary)", lineHeight: 1.5, margin: 0 }}>{tx.main_indications}</p>
              </div>
            </div>
          ))}
        </div>
      </div>
    );
  }

  // ── VIEW: Treatment detail ──────────────────────────────────────────────────
  if (view.type === "detail") {
    const { segment: seg, group, variant, treatment: tx } = view;
    const backView: View = { type: "treatments", segment: seg, group, variant };

    return (
      <div style={{ width: 400, borderLeft: "1px solid var(--border)", background: "var(--bg-sidebar)", display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
        <PanelHeader onBack={() => setView(backView)} onClose={onClose}>
          <div>
            <span style={{ fontSize: 12, fontWeight: 700, color: "var(--text-primary)" }}>{tx.label}</span>
            <p style={{ fontSize: 10, color: "var(--text-muted)", margin: 0, marginTop: 1 }}>
              {variant.id} · {seg.label}
            </p>
          </div>
        </PanelHeader>

        {tx.skill_level > 0 && (
          <div style={{ padding: "8px 16px", borderBottom: "1px solid var(--border)", background: `${seg.color}08`, display: "flex", gap: 20, flexShrink: 0 }}>
            <div>
              <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Skill level</p>
              <LevelDots level={tx.skill_level} color={seg.color} />
            </div>
            <div>
              <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Equipment</p>
              <LevelDots level={tx.equipment_level} color={seg.color} />
            </div>
            <div style={{ flex: 1, minWidth: 0 }}>
              <p style={{ fontSize: 9, fontWeight: 700, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: "0.05em", marginBottom: 4 }}>Indications</p>
              <p style={{ fontSize: 10, color: "var(--text-secondary)", margin: 0, lineHeight: 1.4 }}>{tx.main_indications}</p>
            </div>
          </div>
        )}

        <div style={{ flex: 1, overflowY: "auto", padding: "14px 16px" }}>
          {tx.content_slug ? (
            <ScrapedContent slug={tx.content_slug} color={seg.color} />
          ) : (
            <div style={{ padding: 20, fontSize: 12, color: "var(--text-muted)", textAlign: "center" }}>
              Detailed content not yet available for this treatment.
            </div>
          )}
        </div>
      </div>
    );
  }

  return null;
}
