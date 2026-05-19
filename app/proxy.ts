/**
 * Next.js 16 Proxy (formerly Middleware).
 *
 * Optimistic cookie check: redirect un-signed-in visitors to /login. The
 * backend still validates the cookie signature on every API call, so this
 * proxy is a UX shortcut, not a security boundary.
 *
 * Gate toggle — single knob, backend-driven:
 *   MEDOS_ACCESS_CODE is set   →  gate ON:  /login is the entry point,
 *                                            all routes require a valid cookie.
 *   MEDOS_ACCESS_CODE is empty →  gate OFF: proxy is a no-op, vanilla app,
 *                                            no login page, no auth chip.
 *
 * Skipped paths (when gate is on):
 *   /login                  the form itself
 *   /api/auth/*             login + logout endpoints
 *   /api/me                 the topbar identity chip relies on this returning
 *                           {authenticated:false} so we don't redirect it
 *   /_next/*, /favicon.ico  Next.js internals + static
 */

import { NextResponse } from "next/server";
import type { NextRequest } from "next/server";

const COOKIE_NAME = process.env.MEDOS_COOKIE_NAME ?? "medos_session";
// Gate is on only when the access code is configured — same condition the
// backend uses (auth.py: GATE_ENABLED = bool(ACCESS_CODE) and bool(SESSION_SECRET)).
// Remove or blank MEDOS_ACCESS_CODE in your env to get the vanilla app back.
// Gate mirrors backend auth.py: GATE_ENABLED = bool(SESSION_SECRET)
const GATE_ENABLED = !!(process.env.MEDOS_SESSION_SECRET?.trim());

// Paths that must remain reachable when unauthenticated. Anything not on this
// list is gated.
const PUBLIC_PREFIXES = [
  "/login",
  "/api/auth",
  "/api/me",
  "/api/health",
  "/_next",
  "/favicon",
];

function isPublic(pathname: string): boolean {
  return PUBLIC_PREFIXES.some((p) => pathname === p || pathname.startsWith(p + "/"));
}

export function proxy(request: NextRequest) {
  if (!GATE_ENABLED) {
    // Vanilla mode: auth is fully off.
    // If someone somehow navigates to /login, redirect them home so the
    // login form never appears in the vanilla app.
    if (request.nextUrl.pathname.startsWith("/login")) {
      const home = request.nextUrl.clone();
      home.pathname = "/";
      home.search = "";
      return NextResponse.redirect(home);
    }
    return NextResponse.next();
  }

  const { pathname, search } = request.nextUrl;
  if (isPublic(pathname)) return NextResponse.next();

  const cookie = request.cookies.get(COOKIE_NAME);
  if (cookie?.value) return NextResponse.next();

  // Bounce to /login, preserving the original destination so the page can
  // send the user back there after a successful sign-in.
  const loginUrl = request.nextUrl.clone();
  loginUrl.pathname = "/login";
  loginUrl.search = `?next=${encodeURIComponent(pathname + search)}`;
  return NextResponse.redirect(loginUrl);
}

// Run on every path except Next.js asset routes. Image optimisation and
// static files are noisy and don't need the redirect logic.
export const config = {
  matcher: [
    "/((?!_next/static|_next/image|favicon.ico).*)",
  ],
};
