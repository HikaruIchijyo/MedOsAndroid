"use client";
import { useEffect, useState } from "react";

export interface RecentEntry {
  tag: string;
  label: string;
  href: string;
  ts: number;
}

const KEY = "medos:recent";
const MAX = 6;

export function useRecent(): RecentEntry[] {
  const [items, setItems] = useState<RecentEntry[]>([]);

  useEffect(() => {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) setItems(JSON.parse(raw));
    } catch {
      // ignore
    }
  }, []);

  return items;
}

export function recordRecent(entry: Omit<RecentEntry, "ts">) {
  if (typeof window === "undefined") return;
  try {
    const raw = localStorage.getItem(KEY);
    const existing: RecentEntry[] = raw ? JSON.parse(raw) : [];
    const filtered = existing.filter(e => e.href !== entry.href);
    const updated = [{ ...entry, ts: Date.now() }, ...filtered].slice(0, MAX);
    localStorage.setItem(KEY, JSON.stringify(updated));
  } catch {
    // ignore
  }
}
