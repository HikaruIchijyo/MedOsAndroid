"use client";

import { useEffect, useState } from "react";

export const DARK_MODE_STORAGE_KEY = "medos.theme";

type Theme = "light" | "dark";

function isDarkValue(value: string | null): boolean {
  if (!value) return false;
  return value.toLowerCase() === "dark";
}

export function readDarkMode(): boolean {
  if (typeof window === "undefined") return false;
  return isDarkValue(window.localStorage.getItem(DARK_MODE_STORAGE_KEY));
}

export function setDarkMode(enabled: boolean): void {
  if (typeof window === "undefined") return;
  const next: Theme = enabled ? "dark" : "light";
  window.localStorage.setItem(DARK_MODE_STORAGE_KEY, next);
  document.documentElement.setAttribute("data-theme", next);
  window.dispatchEvent(new CustomEvent("medos:theme-changed", { detail: { dark: enabled } }));
}

export function useDarkMode(): [boolean, (next: boolean) => void] {
  const [dark, setDark] = useState(() => readDarkMode());

  useEffect(() => {
    setDark(readDarkMode());
    const sync = (event?: Event) => {
      if (event instanceof StorageEvent && event.key && event.key !== DARK_MODE_STORAGE_KEY) return;
      const detail = (event as CustomEvent<{ dark?: boolean }> | undefined)?.detail;
      setDark(typeof detail?.dark === "boolean" ? detail.dark : readDarkMode());
    };
    window.addEventListener("storage", sync);
    window.addEventListener("medos:theme-changed", sync);
    return () => {
      window.removeEventListener("storage", sync);
      window.removeEventListener("medos:theme-changed", sync);
    };
  }, []);

  const toggle = (next: boolean) => setDarkMode(next);
  return [dark, toggle];
}
