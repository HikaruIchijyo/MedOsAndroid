import { Suspense } from "react";
import AnatomyAtlas from "@/components/anatomy/AnatomyAtlas";

export default function AnatomyPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <AnatomyAtlas />
      </Suspense>
    </div>
  );
}
