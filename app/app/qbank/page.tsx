import { Suspense } from "react";
import QuizEngine from "@/components/qbank/QuizEngine";

export default function QBankPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <QuizEngine />
      </Suspense>
    </div>
  );
}
