import { Suspense } from "react";
import DiseaseReference from "@/components/diseases/DiseaseReference";

export default function DiseasesPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <DiseaseReference />
      </Suspense>
    </div>
  );
}
