import { Suspense } from "react";
import UpToDateReader from "@/components/uptodate/UpToDateReader";

export default function UpToDatePage() {
  return (
    <div style={{ flex: 1, display: "flex", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <UpToDateReader />
      </Suspense>
    </div>
  );
}
