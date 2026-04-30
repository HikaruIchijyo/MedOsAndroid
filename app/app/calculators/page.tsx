import { Suspense } from "react";
import CalculatorHub from "@/components/calculators/CalculatorHub";

async function getInitialLexiCalcs() {
  try {
    const response = await fetch("http://127.0.0.1:8002/lexi/calc/list?limit=250", {
      cache: "no-store",
    });
    if (!response.ok) return [];
    const data = await response.json();
    return Array.isArray(data?.results) ? data.results : [];
  } catch {
    return [];
  }
}

export default async function CalculatorsPage() {
  const initialLexiCalcs = await getInitialLexiCalcs();

  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <CalculatorHub initialLexiCalcs={initialLexiCalcs} />
      </Suspense>
    </div>
  );
}
