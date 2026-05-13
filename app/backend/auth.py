"""
MedOS shared-password tester gate.

Why this exists
---------------
For the 1-month tester deploy we don't want testers managing accounts or doing
2FA. Everyone shares one access code. The /login page also asks for a display
name; that name (slugged) becomes the per-user identity used to scope QBank
state. This isn't real auth — anyone with the access code can pick any name —
but it's enough to keep one tester's QBank progress out of another's view.

What's in the cookie
--------------------
An `itsdangerous`-signed JSON blob:

    {"name": "Alice Chen", "slug": "alice-chen", "email": "alice-chen@testers.medos", "iat": <unix>}

Cookie attrs: HttpOnly, Secure (in prod), SameSite=Lax, Path=/, configurable TTL.

What the middleware does
------------------------
For every request:
  - If the cookie is valid, populate `request.state.user_email` and
    `request.state.user_name`.
  - Otherwise leave them as None.

Routes opt in via the `require_user` FastAPI dependency.

Public, unauthenticated routes
------------------------------
  /health, /auth/login, /auth/logout, /me-public, /docs, /openapi.json
  static reference mounts under /amboss-static, /utd-static, /static
  (the static mounts are decided at nginx level — backend doesn't gate them)
"""
from __future__ import annotations

import os
import re
import time
import unicodedata
from typing import Optional

from fastapi import Cookie, HTTPException, Request, Response, status
from itsdangerous import BadSignature, SignatureExpired, URLSafeTimedSerializer
from pydantic import BaseModel, Field, field_validator

# ─── Config (read once at import; reload on process restart) ──────────────
_DEFAULT_COOKIE = "medos_session"
_DEFAULT_TTL_DAYS = 30

ACCESS_CODE: str = os.getenv("MEDOS_ACCESS_CODE", "").strip()
SESSION_SECRET: str = os.getenv("MEDOS_SESSION_SECRET", "").strip()
COOKIE_NAME: str = os.getenv("MEDOS_COOKIE_NAME", _DEFAULT_COOKIE).strip() or _DEFAULT_COOKIE
COOKIE_TTL_DAYS: int = int(os.getenv("MEDOS_COOKIE_TTL_DAYS", str(_DEFAULT_TTL_DAYS)) or _DEFAULT_TTL_DAYS)
TRUST_PROXY: bool = os.getenv("MEDOS_TRUST_PROXY", "false").strip().lower() in {"1", "true", "yes"}

# The tester pseudo-domain used to build a synthetic email from the slug.
# Picked so it's obviously not a real address and won't collide with anything.
PSEUDO_EMAIL_DOMAIN = "testers.medos"

# When the gate is disabled entirely (no access code set), every request
# resolves to this identity. Useful for local dev where the .env is empty.
LEGACY_USER_EMAIL = "legacy@medos"
LEGACY_USER_NAME = "Local"

GATE_ENABLED: bool = bool(ACCESS_CODE) and bool(SESSION_SECRET)

# Salts isolate this signer from any other itsdangerous usage in the app.
_SIGNER = URLSafeTimedSerializer(
    secret_key=SESSION_SECRET or "dev-only-no-secret",
    salt="medos.session.v1",
)

_SLUG_STRIP = re.compile(r"[^a-z0-9]+")


# ─── Models ────────────────────────────────────────────────────────────────
class LoginRequest(BaseModel):
    access_code: str = Field(min_length=1, max_length=200)
    display_name: str = Field(min_length=1, max_length=80)

    @field_validator("display_name")
    @classmethod
    def _trim_name(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("display name cannot be empty")
        return v


class MeResponse(BaseModel):
    authenticated: bool
    name: Optional[str] = None
    email: Optional[str] = None
    gate_enabled: bool


# ─── Helpers ───────────────────────────────────────────────────────────────
def slugify(name: str) -> str:
    """Stable, lowercase, ASCII-safe slug for use as a user key.

    'Alice Chen!'      → 'alice-chen'
    'José García'      → 'jose-garcia'
    ' '*200            → '' (caller must reject)
    """
    norm = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode("ascii")
    norm = _SLUG_STRIP.sub("-", norm.lower()).strip("-")
    return norm[:40]


def email_for_slug(slug: str) -> str:
    return f"{slug}@{PSEUDO_EMAIL_DOMAIN}"


def make_cookie_value(name: str) -> str:
    slug = slugify(name)
    if not slug:
        raise ValueError("display name produces an empty slug")
    payload = {
        "name": name.strip(),
        "slug": slug,
        "email": email_for_slug(slug),
        "iat": int(time.time()),
    }
    return _SIGNER.dumps(payload)


def read_cookie_value(raw: str | None) -> dict | None:
    if not raw:
        return None
    try:
        return _SIGNER.loads(raw, max_age=COOKIE_TTL_DAYS * 86400)
    except SignatureExpired:
        return None
    except BadSignature:
        return None


def set_session_cookie(response: Response, name: str) -> dict:
    """Sign + set the cookie. Returns the unsigned payload (for the API response)."""
    value = make_cookie_value(name)
    response.set_cookie(
        key=COOKIE_NAME,
        value=value,
        max_age=COOKIE_TTL_DAYS * 86400,
        httponly=True,
        secure=TRUST_PROXY,  # Funnel terminates TLS → Secure must be on in prod
        samesite="lax",
        path="/",
    )
    # Decode once so the caller has the identity to return / log.
    return read_cookie_value(value) or {}


def clear_session_cookie(response: Response) -> None:
    response.delete_cookie(
        key=COOKIE_NAME,
        path="/",
        secure=TRUST_PROXY,
        httponly=True,
        samesite="lax",
    )


def constant_time_eq(a: str, b: str) -> bool:
    """Avoid leaking the access code via timing. hmac.compare_digest works on str."""
    import hmac
    return hmac.compare_digest(a.encode("utf-8"), b.encode("utf-8"))


# ─── ASGI middleware: populates request.state.user_{email,name} ────────────
#
# We attach as a starlette BaseHTTPMiddleware so FastAPI's dependency-injection
# can read request.state without each route having to fish through cookies.
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.types import ASGIApp


class SessionMiddleware(BaseHTTPMiddleware):
    """Sets request.state.user_email / user_name based on the signed cookie.

    Does not enforce auth — that's the route's job via require_user.
    """

    def __init__(self, app: ASGIApp) -> None:
        super().__init__(app)

    async def dispatch(self, request: Request, call_next):
        request.state.user_email = None
        request.state.user_name = None
        request.state.gate_enabled = GATE_ENABLED

        if not GATE_ENABLED:
            # Dev mode: treat every request as the legacy local user.
            request.state.user_email = LEGACY_USER_EMAIL
            request.state.user_name = LEGACY_USER_NAME
            return await call_next(request)

        cookie = request.cookies.get(COOKIE_NAME)
        payload = read_cookie_value(cookie)
        if payload:
            request.state.user_email = payload.get("email") or LEGACY_USER_EMAIL
            request.state.user_name = payload.get("name") or "Anonymous"

        return await call_next(request)


# ─── FastAPI dependencies ──────────────────────────────────────────────────
def require_user(request: Request) -> str:
    """Use as a FastAPI dependency on routes that need a real user identity.

    Returns the user_email string. Raises 401 if the gate is on and the
    cookie is missing/invalid.
    """
    email = getattr(request.state, "user_email", None)
    if not email:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="auth required",
        )
    return email


def current_user_optional(request: Request) -> Optional[str]:
    """Same as require_user but returns None instead of raising."""
    return getattr(request.state, "user_email", None)
