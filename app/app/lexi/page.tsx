import { Suspense } from "react";
import LexiView from "@/components/lexi/LexiView";

export default function LexiPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <LexiView />
      </Suspense>
    </div>
  );
}

