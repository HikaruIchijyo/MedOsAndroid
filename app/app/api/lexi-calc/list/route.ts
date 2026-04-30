import { NextRequest, NextResponse } from "next/server";

export const dynamic = "force-dynamic";

export async function GET(request: NextRequest) {
  const searchParams = request.nextUrl.searchParams;
  const limit = searchParams.get("limit") || "250";
  const q = searchParams.get("q") || "";
  const category = searchParams.get("category") || "";
  const upstream = new URL("http://127.0.0.1:8002/lexi/calc/list");
  upstream.searchParams.set("limit", limit);
  if (q) upstream.searchParams.set("q", q);
  if (category) upstream.searchParams.set("category", category);

  try {
    const response = await fetch(upstream, { cache: "no-store" });
    const data = await response.json();
    return NextResponse.json(data, { status: response.ok ? 200 : response.status });
  } catch {
    return NextResponse.json(
      { configured: true, exists: false, count: 0, results: [] },
      { status: 200 },
    );
  }
}
