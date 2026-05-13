"use client";

import { useEffect, useState } from "react";

export const REFERENCE_LAYER_STORAGE_KEY = "referenceLayer.enabled";
export const LEGACY_UNDERLINES_STORAGE_KEY = "medos:underlines";

function parseEnabled(value: string | null) {
  if (value === null) return null;
  return !["0", "false", "off", "no"].includes(value.toLowerCase());
}

export function readReferenceLayerEnabled() {
  if (typeof window === "undefined") return true;
  const modern = parseEnabled(window.localStorage.getItem(REFERENCE_LAYER_STORAGE_KEY));
  if (modern !== null) return modern;
  const legacy = parseEnabled(window.localStorage.getItem(LEGACY_UNDERLINES_STORAGE_KEY));
  return legacy ?? true;
}

export function setReferenceLayerEnabled(enabled: boolean) {
  if (typeof window === "undefined") return;
  window.localStorage.setItem(REFERENCE_LAYER_STORAGE_KEY, enabled ? "true" : "false");
  window.localStorage.setItem(LEGACY_UNDERLINES_STORAGE_KEY, enabled ? "on" : "off");
  window.dispatchEvent(new CustomEvent("medos:reference-layer-changed", { detail: { enabled } }));
  window.dispatchEvent(new CustomEvent("medos:underlines-changed", { detail: { enabled } }));
}

export function useReferenceLayerEnabled() {
  const [enabled, setEnabled] = useState(true);

  useEffect(() => {
    setEnabled(readReferenceLayerEnabled());
    const sync = (event?: Event) => {
      const detail = (event as CustomEvent<{ enabled?: boolean }> | undefined)?.detail;
      setEnabled(typeof detail?.enabled === "boolean" ? detail.enabled : readReferenceLayerEnabled());
    };
    window.addEventListener("storage", sync);
    window.addEventListener("medos:reference-layer-changed", sync);
    window.addEventListener("medos:underlines-changed", sync);
    return () => {
      window.removeEventListener("storage", sync);
      window.removeEventListener("medos:reference-layer-changed", sync);
      window.removeEventListener("medos:underlines-changed", sync);
    };
  }, []);

  return enabled;
}
