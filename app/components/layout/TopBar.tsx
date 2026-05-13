"use client";
import { useState, useEffect } from "react";
import Link from "next/link";
import SignedInChip from "@/components/auth/SignedInChip";

export default function TopBar() {
  const [timeStr, setTimeStr] = useState("");

  useEffect(() => {
    const fmt = () => {
      const d = new Date();
      const day = d.toLocaleDateString("en-US", { weekday: "short" });
      const date = d.toLocaleDateString("en-US", { day: "2-digit", month: "short" });
      const time = d.toLocaleTimeString("en-US", { hour: "2-digit", minute: "2-digit", hour12: false });
      return `${day} ${date} · ${time}`;
    };
    setTimeStr(fmt());
    const id = setInterval(() => setTimeStr(fmt()), 30_000);
    return () => clearInterval(id);
  }, []);

  return (
    <div className="app-topbar" style={{
      gridRow: 1,
      gridColumn: 2,
      display: "flex",
      alignItems: "center",
      justifyContent: "space-between",
      padding: "0 20px",
      borderBottom: "1px solid var(--border)",
      background: "rgba(244,247,251,0.85)",
      backdropFilter: "blur(8px)",
      WebkitBackdropFilter: "blur(8px)",
      fontFamily: "var(--font-mono)",
      fontSize: 10,
      letterSpacing: "0.16em",
      textTransform: "uppercase",
      color: "var(--text-muted)",
      zIndex: 9,
    }}>
      <div className="app-topbar-brand">
        <b style={{ color: "var(--text-primary)", fontWeight: 500 }}>MedOS</b>
        <span style={{ margin: "0 10px", color: "var(--text-muted)" }}>·</span>
        workstation
      </div>

      <div className="app-topbar-actions" style={{ display: "flex", alignItems: "center", gap: 14 }}>
        <SignedInChip />
        <span className="app-topbar-time" style={{ display: "flex", alignItems: "center", gap: 6 }}>
          <i style={{
            display: "inline-block",
            width: 5, height: 5,
            borderRadius: "50%",
            background: "var(--accent)",
            flexShrink: 0,
          }} />
          {timeStr}
        </span>
        <Link href="/library" className="app-topbar-link" style={{ color: "var(--text-muted)", textDecoration: "none" }}
          onMouseEnter={e => (e.currentTarget.style.color = "var(--text-primary)")}
          onMouseLeave={e => (e.currentTarget.style.color = "var(--text-muted)")}>
          Library
        </Link>
        <Link href="/drugs" className="app-topbar-link" style={{ color: "var(--text-muted)", textDecoration: "none" }}
          onMouseEnter={e => (e.currentTarget.style.color = "var(--text-primary)")}
          onMouseLeave={e => (e.currentTarget.style.color = "var(--text-muted)")}>
          Drug Ref
        </Link>
        <a href="#" className="app-topbar-link" style={{ color: "var(--text-muted)", textDecoration: "none" }}
          onMouseEnter={e => (e.currentTarget.style.color = "var(--text-primary)")}
          onMouseLeave={e => (e.currentTarget.style.color = "var(--text-muted)")}>
          Settings
        </a>
        <span className="app-topbar-kbd" title="Open command center with g then k" style={{
          border: "1px solid var(--border)",
          padding: "2px 5px",
          borderRadius: 3,
          background: "var(--bg-card)",
          fontSize: 9,
        }}>g k</span>
      </div>
    </div>
  );
}
