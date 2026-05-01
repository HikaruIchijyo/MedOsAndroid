"use client";
import { useEffect, useState } from "react";
import { X, ImageOff, Loader2 } from "lucide-react";
import { getBackendUrl } from "@/lib/api";

interface Props {
  graphicId: number;
  onClose: () => void;
}

interface GraphicMeta {
  title?: string;
  caption?: string;
  legendText?: string;
  type?: string;
  imageHtml?: string;
}

export default function GraphicDrawer({ graphicId, onClose }: Props) {
  const [imgSrc, setImgSrc] = useState<string | null>(null);
  const [meta, setMeta] = useState<GraphicMeta | null>(null);
  const [loadState, setLoadState] = useState<"loading" | "ok" | "error">("loading");

  // Close on Escape
  useEffect(() => {
    function handleKey(e: KeyboardEvent) {
      if (e.key === "Escape") onClose();
    }
    document.addEventListener("keydown", handleKey);
    return () => document.removeEventListener("keydown", handleKey);
  }, [onClose]);

  useEffect(() => {
    setImgSrc(null);
    setMeta(null);
    setLoadState("loading");

    const base = getBackendUrl();
    const imageUrl = `${base}/utd/graphic/${graphicId}`;
    const metaUrl = `${base}/utd/graphic/${graphicId}/meta`;
    const thumbUrl = `${base}/utd/thumb/${graphicId}`;

    let cancelled = false;

    async function load() {
      // Fetch decrypted graphic metadata first. Many UpToDate "graphics" are
      // actually HTML tables in `imageHtml`, not binary image blobs.
      let metaData: GraphicMeta | null = null;
      try {
        const metaResp = await fetch(metaUrl);
        if (metaResp.ok) {
          metaData = await metaResp.json();
          if (!cancelled && metaData) setMeta(metaData);
        }
      } catch {
        /* no-op */
      }

      // Try full graphic first
      const imgResp = await fetch(imageUrl).catch(() => null);
      if (cancelled) return;

      if (imgResp && imgResp.ok) {
        const blob = await imgResp.blob();
        if (!cancelled) {
          setImgSrc(URL.createObjectURL(blob));
          setLoadState("ok");
        }
        return;
      }

      if (metaData?.imageHtml) {
        if (!cancelled) setLoadState("ok");
        return;
      }

      // Fall back to thumbnail (always unencrypted)
      const thumbResp = await fetch(thumbUrl).catch(() => null);
      if (cancelled) return;

      if (thumbResp && thumbResp.ok) {
        const blob = await thumbResp.blob();
        if (!cancelled) {
          setImgSrc(URL.createObjectURL(blob));
          setLoadState("ok");
        }
        return;
      }

      if (!cancelled) setLoadState("error");
    }

    load();
    return () => {
      cancelled = true;
      // Revoke object URL if we created one
      setImgSrc(prev => {
        if (prev && prev.startsWith("blob:")) URL.revokeObjectURL(prev);
        return null;
      });
    };
  }, [graphicId]);

  const label = meta?.title || meta?.caption || `Figure / Table #${graphicId}`;
  const caption = meta?.caption || meta?.legendText;

  return (
    <>
      {/* Backdrop */}
      <div
        className="utd-graphic-backdrop"
        onClick={onClose}
        style={{
          position: "fixed", inset: 0,
          background: "rgba(0,0,0,0.45)",
          zIndex: 30,
        }}
      />

      {/* Drawer */}
      <div className="utd-graphic-drawer" style={{
        position: "fixed", top: 0, right: 0, bottom: 0, width: "min(440px, 100vw)",
        background: "var(--bg-card)",
        borderLeft: "1px solid var(--border)",
        boxShadow: "-4px 0 24px rgba(0,0,0,0.15)",
        zIndex: 40,
        display: "flex", flexDirection: "column",
      }}>
        {/* Header */}
        <div style={{
          padding: "14px 16px", borderBottom: "1px solid var(--border)",
          display: "flex", justifyContent: "space-between", alignItems: "flex-start",
          flexShrink: 0, gap: 8,
        }}>
          <span style={{
            fontSize: 13, fontWeight: 600, color: "var(--text-primary)",
            lineHeight: 1.4, flex: 1,
          }}>
            {label}
          </span>
          <button
            onClick={onClose}
            style={{
              background: "none", border: "1px solid var(--border)",
              borderRadius: 6, cursor: "pointer", padding: "4px 6px",
              color: "var(--text-muted)", flexShrink: 0,
            }}
          >
            <X size={14} />
          </button>
        </div>

        {/* Image area */}
        <div style={{
          flex: 1, overflow: "auto",
          display: "flex", flexDirection: "column",
          alignItems: "center",
          padding: loadState === "ok" ? "16px 12px" : 24,
          gap: 12,
        }}>
          {loadState === "loading" && (
            <div style={{
              flex: 1, display: "flex", flexDirection: "column",
              alignItems: "center", justifyContent: "center", gap: 10,
            }}>
              <Loader2 size={28} color="var(--text-muted)"
                style={{ animation: "spin 1s linear infinite" }} />
              <span style={{ fontSize: 13, color: "var(--text-muted)" }}>
                Decrypting graphic…
              </span>
            </div>
          )}

          {loadState === "error" && (
            <div style={{
              flex: 1, display: "flex", flexDirection: "column",
              alignItems: "center", justifyContent: "center", gap: 12,
            }}>
              <div style={{
                width: 64, height: 64, borderRadius: 14,
                background: "rgba(99,102,241,0.08)",
                border: "1px solid rgba(99,102,241,0.15)",
                display: "flex", alignItems: "center", justifyContent: "center",
              }}>
                <ImageOff size={28} color="#6366f1" />
              </div>
              <p style={{ fontSize: 13, color: "var(--text-muted)", textAlign: "center" }}>
                Graphic could not be loaded.
                <br />
                <span style={{ fontSize: 11 }}>
                  Ensure UTD_PASSWORD is set in backend/.env
                </span>
              </p>
            </div>
          )}

          {loadState === "ok" && imgSrc && (
            <>
              <img
                src={imgSrc}
                alt={label}
                style={{
                  maxWidth: "100%", maxHeight: "70vh",
                  borderRadius: 6,
                  boxShadow: "0 2px 12px rgba(0,0,0,0.1)",
                  objectFit: "contain",
                }}
              />
              {caption && (
                <p style={{
                  fontSize: 12, color: "var(--text-muted)",
                  lineHeight: 1.6, textAlign: "left",
                  alignSelf: "stretch",
                  borderTop: "1px solid var(--border)",
                  paddingTop: 10, margin: 0,
                }}>
                  {caption}
                </p>
              )}
            </>
          )}

          {loadState === "ok" && !imgSrc && meta?.imageHtml && (
            <div
              className="utd-graphic-html"
              style={{
                alignSelf: "stretch",
                border: "1px solid var(--border)",
                borderRadius: 8,
                background: "#fff",
                padding: 12,
                overflowX: "auto",
              }}
              dangerouslySetInnerHTML={{ __html: meta.imageHtml }}
            />
          )}
        </div>
      </div>

      <style>{`
        @keyframes spin {
          from { transform: rotate(0deg); }
          to   { transform: rotate(360deg); }
        }
        .utd-graphic-html img {
          max-width: 100%;
          height: auto;
        }
        .utd-graphic-html table {
          width: 100%;
          border-collapse: collapse;
          font-size: 12px;
          line-height: 1.45;
        }
        .utd-graphic-html th,
        .utd-graphic-html td {
          border: 1px solid var(--border);
          padding: 8px 10px;
          vertical-align: top;
        }
        .utd-graphic-html .ttl {
          font-size: 14px;
          font-weight: 600;
          color: var(--text-primary);
          margin-bottom: 12px;
        }
        .utd-graphic-html .graphic_footnotes {
          margin-top: 12px;
          padding-top: 12px;
          border-top: 1px solid var(--border);
          color: var(--text-muted);
          font-size: 11px;
          line-height: 1.55;
        }
      `}</style>
    </>
  );
}
