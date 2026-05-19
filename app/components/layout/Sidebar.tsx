"use client";
import Link from "next/link";
import { usePathname, useSearchParams } from "next/navigation";
import { useState, useEffect } from "react";
import { recordRecent } from "@/lib/useRecent";
import { useAuth } from "@/lib/useAuth";

const NAV = [
  {
    href: "/",
    label: "Home",
    tag: "Home",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M3 12 12 4 21 12"/><path d="M5 10v10h14V10"/>
      </svg>
    ),
  },
  {
    href: "/chat",
    label: "Assistant",
    tag: "Chat",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M12 3c5 0 9 3.4 9 7.6 0 4.2-4 7.6-9 7.6-1.4 0-2.7-.2-3.9-.7L3 20l1.6-4.2C3.6 14.3 3 12.5 3 10.6 3 6.4 7 3 12 3z"/>
      </svg>
    ),
  },
  {
    href: "/diseases",
    label: "Diseases",
    tag: "DB",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M22 12h-4l-3 9L9 3l-3 9H2"/>
      </svg>
    ),
  },
  {
    href: "/library",
    label: "Bookshelf",
    tag: "Book",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M4 4h5v16H4z"/><path d="M10 4h4v16h-4z"/><path d="m15 5 4 1-3 15-4-1z"/>
      </svg>
    ),
  },
  {
    href: "/drugs",
    label: "Drug Ref",
    tag: "Drug Ref",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M10.5 4.5 4.5 10.5a4.24 4.24 0 0 0 6 6l6-6a4.24 4.24 0 0 0-6-6Z"/>
        <path d="m8 7 9 9"/>
        <path d="M14.5 13.5 19 18"/>
      </svg>
    ),
  },
  {
    href: "/uptodate",
    label: "Databases",
    tag: "UTD",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <ellipse cx="12" cy="5" rx="8" ry="3"/>
        <path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5"/>
        <path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6"/>
      </svg>
    ),
  },
  {
    href: "/calculators",
    label: "Calculators",
    tag: "Calc",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <rect x="5" y="3" width="14" height="18" rx="1.5"/>
        <path d="M8 7h8M8 11h3M13 11h3M8 15h3M13 15h3"/>
      </svg>
    ),
  },
  {
    href: "/anatomy",
    label: "3D Atlas",
    tag: "Anat",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M12 3 3 7l9 4 9-4-9-4z"/><path d="m3 12 9 4 9-4"/>
      </svg>
    ),
  },
  {
    href: "/anatomy?ortho=1",
    label: "Ortho",
    tag: "Ortho",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M9 3c0 2.5 2 4 3 6s1 4-1 6M15 3c0 2.5-2 4-3 6s-1 4 1 6M7 21h10"/>
      </svg>
    ),
  },
  {
    href: "/qbank",
    label: "Q-Bank",
    tag: "QBank",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <circle cx="12" cy="12" r="9"/>
        <path d="M12 8v4M12 16h.01"/>
      </svg>
    ),
  },
  {
    href: "/amboss",
    label: "AMBOSS",
    tag: "AMBOSS",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <path d="M12 3 3 7l9 4 9-4-9-4z"/><path d="m3 12 9 4 9-4"/><path d="m3 17 9 4 9-4"/>
      </svg>
    ),
  },
  {
    href: "/anki",
    label: "Anki",
    tag: "Anki",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <rect x="3" y="5" width="18" height="13" rx="2"/>
        <path d="M7 9h10M7 13h6"/>
      </svg>
    ),
  },
  {
    href: "/admin",
    label: "Admin",
    tag: "Admin",
    icon: (
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" width="16" height="16">
        <circle cx="12" cy="8" r="4"/><path d="M4 20c0-4 3.6-7 8-7s8 3 8 7"/>
      </svg>
    ),
  },
];

export default function Sidebar() {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const [online, setOnline] = useState<boolean | null>(null);
  const { isAdmin } = useAuth();

  // Only admins see the /admin link; all other nav items are visible to everyone.
  const visibleNav = NAV.filter(item => item.href !== "/admin" || isAdmin);

  useEffect(() => {
    const handler = (event: Event) => {
      const detail = (event as CustomEvent<{ online?: boolean }>).detail;
      setOnline(typeof detail?.online === "boolean" ? detail.online : false);
    };
    window.addEventListener("medos:backend-health", handler);
    return () => window.removeEventListener("medos:backend-health", handler);
  }, []);

  return (
    <aside className="app-sidebar" style={{
      gridRow: "1 / span 3",
      gridColumn: "1",
      borderRight: "1px solid var(--border)",
      display: "flex",
      flexDirection: "column",
      alignItems: "center",
      padding: "10px 0 10px",
      gap: 2,
      background: "var(--chrome-bg)",
      backdropFilter: "blur(8px)",
      WebkitBackdropFilter: "blur(8px)",
      zIndex: 10,
    }}>
      {/* Brand mark */}
      <div className="app-sidebar-brand" style={{
        width: 30,
        height: 30,
        display: "flex",
        alignItems: "center",
        justifyContent: "center",
        fontFamily: "var(--font-serif)",
        fontWeight: 500,
        fontSize: 18,
        color: "var(--text-primary)",
        border: "1px solid var(--text-primary)",
        borderRadius: 2,
        marginBottom: 12,
        flexShrink: 0,
        userSelect: "none",
      }}>
        M
      </div>

      {visibleNav.map(({ href, label, tag, icon }) => {
        const hrefPath = href.split("?")[0];
        const hrefQuery = new URLSearchParams(href.includes("?") ? href.split("?")[1] : "");
        const hrefHasOrtho = hrefQuery.get("ortho") === "1";
        const active =
          (hrefHasOrtho
            ? pathname === hrefPath && searchParams.get("ortho") === "1"
            : hrefPath === "/anatomy"
              ? pathname === "/anatomy" && searchParams.get("ortho") !== "1"
              : pathname === href || (href !== "/" && pathname.startsWith(hrefPath)));
        return (
          <Link
            key={href}
            className="app-sidebar-link"
            href={href}
            title={label}
            onClick={() => {
              if (href !== "/") recordRecent({ tag, label, href });
            }}
            style={{
              width: 44,
              height: 44,
              display: "flex",
              alignItems: "center",
              justifyContent: "center",
              color: active ? "var(--accent)" : "var(--text-muted)",
              borderRadius: 4,
              cursor: "pointer",
              position: "relative",
              transition: "color .15s, background .15s",
              textDecoration: "none",
              background: "transparent",
            }}
            onMouseEnter={e => {
              if (!active) {
                (e.currentTarget as HTMLElement).style.color = "var(--text-primary)";
                (e.currentTarget as HTMLElement).style.background = "var(--bg-card-hover)";
              }
            }}
            onMouseLeave={e => {
              if (!active) {
                (e.currentTarget as HTMLElement).style.color = "var(--text-muted)";
                (e.currentTarget as HTMLElement).style.background = "transparent";
              }
            }}
          >
            {active && (
              <span style={{
                position: "absolute",
                left: -0.5,
                top: 8,
                bottom: 8,
                width: 2,
                background: "var(--accent)",
                borderRadius: "0 2px 2px 0",
              }} />
            )}
            {icon}
            {/* Tooltip */}
            <span style={{
              position: "absolute",
              left: 42,
              top: "50%",
              transform: "translateY(-50%)",
              background: "var(--text-primary)",
              color: "var(--bg-base)",
              padding: "3px 8px",
              borderRadius: 3,
              fontFamily: "var(--font-mono)",
              fontSize: 9,
              letterSpacing: "0.12em",
              textTransform: "uppercase",
              whiteSpace: "nowrap",
              opacity: 0,
              pointerEvents: "none",
              transition: "opacity .12s",
              zIndex: 100,
            }}
            className="rail-tip"
            >
              {label}
            </span>
          </Link>
        );
      })}

      <div className="app-sidebar-spacer" style={{ flex: 1 }} />

      {/* Online dot */}
      <div
        className="app-sidebar-health"
        title={online === null ? "Connecting…" : online ? "Backend online" : "Backend offline"}
        style={{
          width: 5,
          height: 5,
          borderRadius: "50%",
          background: online === null ? "var(--amber)" : online ? "var(--green)" : "var(--red)",
          boxShadow: online ? "0 0 6px var(--green)" : "none",
          marginBottom: 6,
        }}
      />
    </aside>
  );
}
