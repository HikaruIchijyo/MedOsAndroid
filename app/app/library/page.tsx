import BookLibrary from "@/components/library/BookLibrary";
import { Suspense } from "react";

export default function LibraryPage() {
  return (
    <div style={{ flex: 1, display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <Suspense fallback={<div>Loading...</div>}>
        <BookLibrary />
      </Suspense>
    </div>
  );
}
