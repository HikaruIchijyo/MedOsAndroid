/**
 * Next.js 16 Proxy (formerly Middleware).
 *
 * Optimistic cookie check: redirect un-signed-in visitors to /login. The
 * backend still validates the cookie signature on every API call, so this
 * proxy is a UX shortcut, not a security boundary.
 *
 * Skipped paths:
 *   /login                  the form itself
 *   /api/auth/*             login + logout endpoints
 *   /api/me                 the topbar identity chip relies on this returning
 *                           {authenticated:false} so we don't redirect it
 *   /_next/*, /favicon.ico  Next.js internals + static
 *
 * If MEDOS_DISABLE_AUTH_GATE=true is set (used during local `next dev` when
 * you don't want to bother typing the access code), we skip entirely.
 */

import { NextResponse } from "next/server";
import type { NextRequest } from "next/server";

const COOKIE_NAME = process.env.MEDOS_COOKIE_NAME ?? "medos_session";
const GATE_DISABLED = process.env.MEDOS_DISABLE_AUTH_GATE === "true";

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
  if (GATE_DISABLED) return NextResponse.next();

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
