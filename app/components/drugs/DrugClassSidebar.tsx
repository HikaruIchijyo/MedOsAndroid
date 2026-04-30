"use client";
import { useMemo, useState } from "react";
import type { DrugClassSummary } from "@/types/drugs";

interface Props {
  classes: DrugClassSummary[];
  selectedClass: string | null;
  loading: boolean;
  onSelectClass: (className: string) => void;
}

export default function DrugClassSidebar({ classes, selectedClass, loading, onSelectClass }: Props) {
  const [filter, setFilter] = useState("");
  const visible = useMemo(() => {
    const q = filter.trim().toLowerCase();
    if (!q) return classes;
    return classes.filter(cls => cls.class_name.toLowerCase().includes(q));
  }, [classes, filter]);

  return (
    <aside style={{
      width: 260,
      minWidth: 260,
      borderRight: "1px solid var(--border)",
      background: "var(--bg-sidebar, var(--bg-card))",
      display: "flex",
      flexDirection: "column",
      overflow: "hidden",
    }}>
      <div style={{ padding: "12px 12px 10px", borderBottom: "1px solid var(--border)" }}>
        <div style={{
          fontSize: 11,
          fontWeight: 800,
          color: "var(--text-secondary)",
          letterSpacing: "0.08em",
          textTransform: "uppercase",
          marginBottom: 8,
        }}>
          Medication Classes
        </div>
        <input
          value={filter}
          onChange={e => setFilter(e.target.value)}
          placeholder="Filter classes..."
          style={{
            width: "100%",
            boxSizing: "border-box",
            padding: "8px 9px",
            border: "1px solid var(--border)",
            borderRadius: 7,
            background: "var(--bg-card)",
            color: "var(--text-primary)",
            fontSize: 12,
            outline: "none",
          }}
        />
      </div>

      <div style={{ flex: 1, overflowY: "auto", padding: "6px 6px 10px" }}>
        {loading && (
          <div style={{ padding: 10, fontSize: 12, color: "var(--text-muted)" }}>
            Loading classes...
          </div>
        )}
        {!loading && visible.map(cls => {
          const active = selectedClass === cls.class_name;
          return (
            <button
              key={cls.class_name}
              type="button"
              onClick={() => onSelectClass(cls.class_name)}
              title={cls.class_name}
              style={{
                width: "100%",
                display: "flex",
                alignItems: "center",
                justifyContent: "space-between",
                gap: 8,
                padding: "7px 8px",
                border: "none",
                borderRadius: 6,
                background: active ? "rgba(14,165,233,0.1)" : "transparent",
                color: active ? "var(--accent)" : "var(--text-secondary)",
                cursor: "pointer",
                textAlign: "left",
              }}
            >
              <span style={{
                minWidth: 0,
                overflow: "hidden",
                textOverflow: "ellipsis",
                whiteSpace: "nowrap",
                fontSize: 12,
                fontWeight: active ? 700 : 600,
              }}>
                {cls.class_name}
              </span>
              <span style={{
                flexShrink: 0,
                fontSize: 10,
                fontFamily: "var(--font-mono)",
                color: active ? "var(--accent)" : "var(--text-muted)",
              }}>
                {cls.count}
              </span>
            </button>
          );
        })}
      </div>
    </aside>
  );
}
