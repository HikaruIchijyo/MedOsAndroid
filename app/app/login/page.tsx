"use client";

/**
 * /login — shared-password gate for the tester deploy.
 *
 * Visitors enter the access code (shared via DM) plus a display name. The
 * backend signs both into an HttpOnly session cookie. Server-side `proxy.ts`
 * redirects unauthenticated visitors here before they reach any other route.
 *
 * No real auth — anyone with the code can pick any display name. For a
 * trusted-friends tester pool this is intentional, and it gives us a stable
 * per-user key so QBank progress doesn't blend together.
 */

import { useState, useTransition } from "react";
import { useRouter, useSearchParams } from "next/navigation";

export default function LoginPage() {
  const router = useRouter();
  const search = useSearchParams();
  const next = search.get("next") || "/";

  const [accessCode, setAccessCode] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [pending, startTransition] = useTransition();

  async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError(null);

    const name = displayName.trim();
    const code = accessCode.trim();
    if (!name || !code) {
      setError("Both fields are required.");
      return;
    }

    try {
      const res = await fetch("/api/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        credentials: "include",
        body: JSON.stringify({ access_code: code, display_name: name }),
      });

      if (!res.ok) {
        // 401 = wrong code, 400 = bad name (empty slug)
        const body = (await res.json().catch(() => ({}))) as { detail?: string };
        if (res.status === 401) {
          setError("That access code wasn't recognised.");
        } else {
          setError(body.detail || `Login failed (${res.status}).`);
        }
        return;
      }

      // Land on the page they originally tried to visit (or home).
      const safeNext = next.startsWith("/") && !next.startsWith("//") ? next : "/";
      startTransition(() => {
        router.replace(safeNext);
        router.refresh();
      });
    } catch (err) {
      setError("Couldn't reach the server. Try again in a moment.");
    }
  }

  return (
    <main className="min-h-screen flex items-center justify-center bg-slate-50 px-4">
      <form
        onSubmit={handleSubmit}
        className="w-full max-w-sm space-y-4 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm"
      >
        <header className="space-y-1">
          <div className="text-xs font-medium uppercase tracking-wider text-slate-500">
            MedOS · Tester preview
          </div>
          <h1 className="text-xl font-semibold text-slate-900">Sign in</h1>
          <p className="text-sm text-slate-600">
            Enter the access code shared with you and pick a display name
            (your QBank progress is tied to this name).
          </p>
        </header>

        <label className="block space-y-1">
          <span className="block text-sm font-medium text-slate-700">Display name</span>
          <input
            type="text"
            name="display_name"
            autoComplete="nickname"
            value={displayName}
            onChange={(e) => setDisplayName(e.target.value)}
            maxLength={80}
            required
            placeholder="e.g. Alice"
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm shadow-sm focus:border-blue-500 focus:outline-none focus:ring-1 focus:ring-blue-500"
          />
        </label>

        <label className="block space-y-1">
          <span className="block text-sm font-medium text-slate-700">Access code</span>
          <input
            type="password"
            name="access_code"
            autoComplete="current-password"
            value={accessCode}
            onChange={(e) => setAccessCode(e.target.value)}
            required
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm shadow-sm focus:border-blue-500 focus:outline-none focus:ring-1 focus:ring-blue-500"
          />
        </label>

        {error && (
          <div
            role="alert"
            className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-sm text-rose-800"
          >
            {error}
          </div>
        )}

        <button
          type="submit"
          disabled={pending}
          className="w-full rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white shadow-sm hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60"
        >
          {pending ? "Signing in…" : "Continue"}
        </button>

        <p className="text-xs text-slate-500">
          By signing in you confirm you were invited to this tester deploy.
          Don't share the URL or the access code outside the test group.
        </p>
      </form>
    </main>
  );
}
