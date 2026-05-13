import { Suspense } from "react";
import CalculatorHub from "@/components/calculators/CalculatorHub";

export default function CalculatorsPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <CalculatorHub />
      </Suspense>
    </div>
  );
}
