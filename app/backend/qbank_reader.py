"""
Q-Bank reader — FastAPI router.

Reads UWorld STEP1, STEP2, and STEP3 SQLite databases:
  uworldSTEP1-2026-march.db  — ~3,600 questions
  uworldSTEP2-2026-march.db  — 4,085 questions
  uworldSTEP3-2026-march.db  — ~2,700 questions

All question content (stem, answer choices, explanation) is read from the
FTS Search_content table which is plaintext — the Questions.question and
Answers.answerText columns are encrypted and are never read.

FTS type mapping:
  type=0  title / subject
  type=1  question stem
  type=2  explanation
  type=3  individual answer choice (one row per choice, in order)

Questions.corrAns  (1-based index of the correct answer choice)
"""
from __future__ import annotations

import os
import random
import re
import sqlite3
import hashlib
import base64
import gzip
import html
import json
from datetime import datetime, timezone
from pathlib import Path
from functools import lru_cache
from typing import Any, Literal, Optional

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import HTMLResponse, Response
from Crypto.Cipher import AES
from Crypto.Util.Padding import unpad
from pydantic import BaseModel, Field

# Per-tester scoping: the session middleware in auth.py sets
# request.state.user_email. We depend on it via require_user, which falls
# back to 'legacy@medos' when the gate is disabled (dev mode).
from auth import require_user

# ─── Config ───────────────────────────────────────────────────────────────────
BASE = Path(__file__).parent
try:
    from config import ROOT
except Exception:
    ROOT = BASE.parent.parent

router = APIRouter(prefix="/qbank", tags=["Q-Bank"])

DB_KEY = Literal["step1", "step2", "step3"]


class ScanRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=120000)
    limit: int = Field(default=80, ge=1, le=250)


class QBankUserState(BaseModel):
    sessions: Optional[list[dict[str, Any]]] = None
    usedIdsByDb: Optional[dict[str, list[int]]] = None
    markedIdsByDb: Optional[dict[str, list[int]]] = None
    trackingPref: Optional[bool] = None


class QBankSessionBody(BaseModel):
    session: dict[str, Any]


class QBankResetRequest(BaseModel):
    db: DB_KEY
    sessions: bool = True
    used_ids: bool = True
    marked_ids: bool = False

_VALID_IDS_CACHE: dict[str, set[int]] = {}
_DEFAULT_CONTENT_PW = "hs;d,hghdk[;ak"
_PAYLOAD_IV = bytes.fromhex("1173696667686f6b6c7a787776626e6d")

_DB_CONFIG: dict[DB_KEY, tuple[str, str, str]] = {
    "step1": ("STEP1_DB_PATH", "STEP1_DIR", "uworldSTEP1-2026-march.db"),
    "step2": ("STEP2_DB_PATH", "STEP2_DIR", "uworldSTEP2-2026-march.db"),
    "step3": ("STEP3_DB_PATH", "STEP3_DIR", "uworldSTEP3-2026-march.db"),
}

_DEFAULT_DB_DIRS: dict[DB_KEY, Path] = {
    "step1": BASE.parent.parent / "data" / "uworld" / "STEP-1-2026-march",
    "step2": BASE.parent.parent / "data" / "uworld" / "STEP2-2026-march",
    "step3": BASE.parent.parent / "data" / "uworld" / "STEP3-2026-march",
}

_ALL_DBS: tuple[DB_KEY, ...] = ("step1", "step2", "step3")
_QBANK_STATE_DB = Path(os.environ.get("QBANK_STATE_DB", str(ROOT / "data" / "qbank_state.sqlite3")))


def _db_path(db: DB_KEY) -> Path:
    path_env, dir_env, default_name = _DB_CONFIG[db]
    raw = os.environ.get(path_env, "").strip()

    if raw:
        p = Path(raw)
    else:
        step_dir = os.environ.get(dir_env, "").strip()
        p = (Path(step_dir) if step_dir else _DEFAULT_DB_DIRS[db]) / default_name
    if not p.exists():
        raise HTTPException(503, f"{db.upper()} database not found: {p}. Configure {path_env} in backend/.env")
    return p


def _bank_dir(db: DB_KEY) -> Path:
    return _db_path(db).parent


def _conn(db: DB_KEY) -> sqlite3.Connection:
    p = _db_path(db)
    c = sqlite3.connect(f"file:{p}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    return c


def _utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


# Identity used to backfill rows that existed before per-user scoping landed.
# Matches auth.LEGACY_USER_EMAIL so dev-mode reads/writes line up with the
# pre-migration data.
_LEGACY_USER_EMAIL = "legacy@medos"


def _has_column(c: sqlite3.Connection, table: str, column: str) -> bool:
    rows = c.execute(f"PRAGMA table_info({table})").fetchall()
    return any(row["name"] == column for row in rows)


def _migrate_qbank_state(c: sqlite3.Connection) -> None:
    """Idempotently bring the qbank_state.sqlite3 schema up to the per-user shape.

    Runs on every backend boot; pragma-checks are cheap and the ALTER/rebuild
    paths are no-ops once a column exists.
    """
    # qbank_sessions: simple ADD COLUMN
    if not _has_column(c, "qbank_sessions", "user_email"):
        c.execute(
            f"ALTER TABLE qbank_sessions ADD COLUMN user_email TEXT NOT NULL DEFAULT '{_LEGACY_USER_EMAIL}'"
        )
    # Always ensure index exists — safe whether column was just added or already present.
    c.execute(
        "CREATE INDEX IF NOT EXISTS idx_qbank_sessions_user_updated "
        "ON qbank_sessions(user_email, updated_at DESC)"
    )

    # qbank_activity: ADD COLUMN; denormalized so /qbank/activity can filter by user
    # without joining through qbank_sessions on every row.
    if not _has_column(c, "qbank_activity", "user_email"):
        c.execute(
            f"ALTER TABLE qbank_activity ADD COLUMN user_email TEXT NOT NULL DEFAULT '{_LEGACY_USER_EMAIL}'"
        )
    # Always ensure index exists.
    c.execute(
        "CREATE INDEX IF NOT EXISTS idx_qbank_activity_user_created "
        "ON qbank_activity(user_email, created_at DESC)"
    )

    # qbank_progress: PRIMARY KEY change requires a table rebuild because
    # SQLite can't ALTER the primary key in place.
    if not _has_column(c, "qbank_progress", "user_email"):
        c.executescript(
            f"""
            CREATE TABLE qbank_progress_new (
                user_email TEXT NOT NULL,
                db TEXT NOT NULL,
                used_ids TEXT NOT NULL DEFAULT '[]',
                marked_ids TEXT NOT NULL DEFAULT '[]',
                updated_at TEXT NOT NULL,
                PRIMARY KEY (user_email, db)
            );
            INSERT INTO qbank_progress_new (user_email, db, used_ids, marked_ids, updated_at)
                SELECT '{_LEGACY_USER_EMAIL}', db, used_ids, marked_ids, updated_at FROM qbank_progress;
            DROP TABLE qbank_progress;
            ALTER TABLE qbank_progress_new RENAME TO qbank_progress;
            """
        )


def _state_conn() -> sqlite3.Connection:
    _QBANK_STATE_DB.parent.mkdir(parents=True, exist_ok=True)
    c = sqlite3.connect(_QBANK_STATE_DB)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA journal_mode=WAL")
    c.execute("PRAGMA synchronous=NORMAL")
    c.executescript(
        """
        -- Fresh installs get the per-user shape directly. Existing installs
        -- are upgraded by _migrate_qbank_state() below.
        CREATE TABLE IF NOT EXISTS qbank_sessions (
            id TEXT PRIMARY KEY,
            db TEXT NOT NULL,
            mode TEXT NOT NULL,
            status TEXT NOT NULL,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL,
            completed_at TEXT,
            question_count INTEGER NOT NULL DEFAULT 0,
            answered_count INTEGER NOT NULL DEFAULT 0,
            score INTEGER,
            payload TEXT NOT NULL,
            user_email TEXT NOT NULL DEFAULT 'legacy@medos'
        );
        CREATE INDEX IF NOT EXISTS idx_qbank_sessions_db_updated
            ON qbank_sessions(db, updated_at DESC);
        CREATE INDEX IF NOT EXISTS idx_qbank_sessions_status
            ON qbank_sessions(status, updated_at DESC);
        -- idx_qbank_sessions_user_updated is created by _migrate_qbank_state
        -- so it can be added safely whether this is a fresh or existing DB.

        CREATE TABLE IF NOT EXISTS qbank_progress (
            user_email TEXT NOT NULL,
            db TEXT NOT NULL,
            used_ids TEXT NOT NULL DEFAULT '[]',
            marked_ids TEXT NOT NULL DEFAULT '[]',
            updated_at TEXT NOT NULL,
            PRIMARY KEY (user_email, db)
        );

        CREATE TABLE IF NOT EXISTS qbank_settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS qbank_activity (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            session_id TEXT NOT NULL,
            db TEXT NOT NULL,
            qid INTEGER,
            question_index INTEGER,
            event TEXT NOT NULL,
            answered_choice INTEGER,
            correct_choice INTEGER,
            elapsed_sec INTEGER,
            remaining_sec INTEGER,
            created_at TEXT NOT NULL,
            payload TEXT NOT NULL,
            user_email TEXT NOT NULL DEFAULT 'legacy@medos'
        );
        CREATE INDEX IF NOT EXISTS idx_qbank_activity_session
            ON qbank_activity(session_id, created_at);
        CREATE INDEX IF NOT EXISTS idx_qbank_activity_db_qid
            ON qbank_activity(db, qid);
        -- idx_qbank_activity_user_created is created by _migrate_qbank_state.
        """
    )
    _migrate_qbank_state(c)
    c.commit()
    return c


def _json_dumps(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def _json_loads(value: str | None, fallback: Any) -> Any:
    if not value:
        return fallback
    try:
        return json.loads(value)
    except Exception:
        return fallback


def _normalize_id_list(value: Any) -> list[int]:
    if not isinstance(value, list):
        return []
    ids: set[int] = set()
    for item in value:
        try:
            qid = int(item)
        except (TypeError, ValueError):
            continue
        if qid > 0:
            ids.add(qid)
    return sorted(ids)


def _normalize_progress_map(value: Any) -> dict[DB_KEY, list[int]]:
    raw = value if isinstance(value, dict) else {}
    return {db: _normalize_id_list(raw.get(db)) for db in _ALL_DBS}


def _session_score(session: dict[str, Any]) -> int | None:
    questions = session.get("questions")
    answers = session.get("answers")
    if not isinstance(questions, list) or not isinstance(answers, dict):
        return None
    score = 0
    for raw_index, raw_answer in answers.items():
        try:
            index = int(raw_index)
            answer = int(raw_answer)
        except (TypeError, ValueError):
            continue
        if 0 <= index < len(questions):
            question = questions[index]
            if isinstance(question, dict) and int(question.get("correct") or 0) - 1 == answer:
                score += 1
    return score


def _session_metadata(session: dict[str, Any]) -> dict[str, Any]:
    session_id = str(session.get("id") or "").strip()
    if not session_id:
        raise ValueError("session.id is required")
    db = str(session.get("db") or "step2")
    if db not in _ALL_DBS:
        raise ValueError("session.db is invalid")
    questions = session.get("questions") if isinstance(session.get("questions"), list) else []
    answers = session.get("answers") if isinstance(session.get("answers"), dict) else {}
    completed_at = session.get("completedAt") if isinstance(session.get("completedAt"), str) else None
    created_at = session.get("createdAt") if isinstance(session.get("createdAt"), str) else _utc_now()
    updated_at = session.get("updatedAt") if isinstance(session.get("updatedAt"), str) else created_at
    mode = str(session.get("mode") or "tutor")
    return {
        "id": session_id,
        "db": db,
        "mode": mode if mode in {"tutor", "exam"} else "tutor",
        "status": "completed" if completed_at else "active",
        "created_at": created_at,
        "updated_at": updated_at,
        "completed_at": completed_at,
        "question_count": len(questions),
        "answered_count": len(answers),
        "score": _session_score(session),
    }


def _upsert_session(c: sqlite3.Connection, session: dict[str, Any], user_email: str) -> None:
    if session.get("transient"):
        return
    meta = _session_metadata(session)
    # Enforce ownership: if a row with this id already exists under a different
    # user, refuse the write rather than silently steal it.
    existing = c.execute(
        "SELECT user_email FROM qbank_sessions WHERE id=?", (meta["id"],)
    ).fetchone()
    if existing and existing["user_email"] and existing["user_email"] != user_email:
        raise ValueError(f"session {meta['id']} already belongs to another user")
    c.execute(
        """
        INSERT INTO qbank_sessions (
            id, db, mode, status, created_at, updated_at, completed_at,
            question_count, answered_count, score, payload, user_email
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(id) DO UPDATE SET
            db=excluded.db,
            mode=excluded.mode,
            status=excluded.status,
            created_at=excluded.created_at,
            updated_at=excluded.updated_at,
            completed_at=excluded.completed_at,
            question_count=excluded.question_count,
            answered_count=excluded.answered_count,
            score=excluded.score,
            payload=excluded.payload,
            user_email=excluded.user_email
        """,
        (
            meta["id"],
            meta["db"],
            meta["mode"],
            meta["status"],
            meta["created_at"],
            meta["updated_at"],
            meta["completed_at"],
            meta["question_count"],
            meta["answered_count"],
            meta["score"],
            _json_dumps(session),
            user_email,
        ),
    )
    _replace_session_activity(c, session, meta["db"], meta["id"], user_email)


def _activity_from_answer_meta(session: dict[str, Any]) -> list[dict[str, Any]]:
    answer_meta = session.get("answerMeta")
    if not isinstance(answer_meta, dict):
        return []
    out: list[dict[str, Any]] = []
    for raw_index, meta in answer_meta.items():
        if not isinstance(meta, dict):
            continue
        try:
            question_index = int(raw_index)
        except (TypeError, ValueError):
            question_index = int(meta.get("questionIndex") or 0)
        out.append({
            "event": "answer",
            "qid": meta.get("qid"),
            "questionIndex": question_index,
            "answeredChoice": meta.get("choiceIndex"),
            "correctChoice": meta.get("correctIndex"),
            "elapsedSec": meta.get("elapsedSec"),
            "remainingSec": meta.get("remainingSec"),
            "createdAt": meta.get("answeredAt") or session.get("updatedAt") or _utc_now(),
        })
    return out


def _replace_session_activity(
    c: sqlite3.Connection,
    session: dict[str, Any],
    db: str,
    session_id: str,
    user_email: str,
) -> None:
    # Scope the delete to this user so we can't accidentally clear another
    # tester's activity if a session_id collision ever sneaks in.
    c.execute(
        "DELETE FROM qbank_activity WHERE session_id=? AND user_email=?",
        (session_id, user_email),
    )
    events = session.get("activity") if isinstance(session.get("activity"), list) else []
    combined = [event for event in events if isinstance(event, dict)] + _activity_from_answer_meta(session)
    seen: set[str] = set()
    rows = []
    for event in combined[-2000:]:
        payload = _json_dumps(event)
        dedupe_key = hashlib.sha1(payload.encode("utf-8", "ignore")).hexdigest()
        if dedupe_key in seen:
            continue
        seen.add(dedupe_key)
        rows.append(
            (
                session_id,
                db,
                _safe_int(event.get("qid")),
                _safe_int(event.get("questionIndex")),
                str(event.get("event") or "activity")[:60],
                _safe_int(event.get("answeredChoice")),
                _safe_int(event.get("correctChoice")),
                _safe_int(event.get("elapsedSec")),
                _safe_int(event.get("remainingSec")),
                str(event.get("createdAt") or _utc_now()),
                payload,
                user_email,
            )
        )
    if rows:
        c.executemany(
            """
            INSERT INTO qbank_activity (
                session_id, db, qid, question_index, event, answered_choice,
                correct_choice, elapsed_sec, remaining_sec, created_at, payload, user_email
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            rows,
        )


def _safe_int(value: Any) -> int | None:
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _save_progress(
    c: sqlite3.Connection,
    user_email: str,
    used_by_db: dict[str, list[int]] | None = None,
    marked_by_db: dict[str, list[int]] | None = None,
) -> None:
    now = _utc_now()
    used = _normalize_progress_map(used_by_db) if used_by_db is not None else None
    marked = _normalize_progress_map(marked_by_db) if marked_by_db is not None else None
    for db in _ALL_DBS:
        current = c.execute(
            "SELECT used_ids, marked_ids FROM qbank_progress WHERE user_email=? AND db=?",
            (user_email, db),
        ).fetchone()
        current_used = _json_loads(current["used_ids"], []) if current else []
        current_marked = _json_loads(current["marked_ids"], []) if current else []
        next_used = used[db] if used is not None else _normalize_id_list(current_used)
        next_marked = marked[db] if marked is not None else _normalize_id_list(current_marked)
        c.execute(
            """
            INSERT INTO qbank_progress (user_email, db, used_ids, marked_ids, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(user_email, db) DO UPDATE SET
                used_ids=excluded.used_ids,
                marked_ids=excluded.marked_ids,
                updated_at=excluded.updated_at
            """,
            (user_email, db, _json_dumps(next_used), _json_dumps(next_marked), now),
        )


def _read_user_state(c: sqlite3.Connection, user_email: str, limit: int = 200) -> dict[str, Any]:
    progress_rows = c.execute(
        "SELECT db, used_ids, marked_ids FROM qbank_progress WHERE user_email=?",
        (user_email,),
    ).fetchall()
    used = {db: [] for db in _ALL_DBS}
    marked = {db: [] for db in _ALL_DBS}
    for row in progress_rows:
        db = row["db"]
        if db in used:
            used[db] = _normalize_id_list(_json_loads(row["used_ids"], []))
            marked[db] = _normalize_id_list(_json_loads(row["marked_ids"], []))
    # trackingPref is a UI preference that stays global — it's per-deploy, not
    # per-tester (testers shouldn't toggle each other's preference, but neither
    # is it sensitive). Keeping it global avoids growing the qbank_settings shape.
    setting = c.execute("SELECT value FROM qbank_settings WHERE key='trackingPref'").fetchone()
    tracking_pref = True if not setting else setting["value"] != "practice"
    session_rows = c.execute(
        "SELECT payload FROM qbank_sessions WHERE user_email=? ORDER BY updated_at DESC LIMIT ?",
        (user_email, limit),
    ).fetchall()
    sessions = []
    for row in session_rows:
        payload = _json_loads(row["payload"], None)
        if isinstance(payload, dict):
            sessions.append(payload)
    return {
        "sessions": sessions,
        "usedIdsByDb": used,
        "markedIdsByDb": marked,
        "trackingPref": tracking_pref,
        "trackingPrefStored": bool(setting),
        "storage": str(_QBANK_STATE_DB),
    }


# ─── Helpers ──────────────────────────────────────────────────────────────────

def _split_media(value: str | None) -> list[str]:
    if not value:
        return []
    seen: set[str] = set()
    out: list[str] = []
    for token in re.split(r"[,;|\s]+", value):
        name = token.strip().strip("\"'")
        if not name or name.lower() in seen:
            continue
        seen.add(name.lower())
        out.append(name)
    return out


def _clean_text(value: str | None) -> str:
    return re.sub(r"\s+", " ", value or "").strip()


def _plain_from_html(value: str | None) -> str:
    if not value:
        return ""
    text = re.sub(r"(?i)<br\s*/?>", "\n", value)
    text = re.sub(r"(?i)</(?:p|div|li|tr|table|ul|ol|h[1-6])>", "\n", text)
    text = re.sub(r"<[^>]+>", " ", text)
    return _clean_text(html.unescape(text))


def _plain_inline_html(value: str | None) -> str:
    if not value:
        return ""
    return _clean_text(html.unescape(re.sub(r"<[^>]+>", " ", value)))


def _salt_min8(value: int | str) -> bytes:
    salt = str(value)
    while len(salt) < 8:
        salt += " "
    return salt.encode("utf-8")


def _decrypt_qbank_html(qid: int, payload: str | None) -> str:
    if not payload:
        return ""
    try:
        key = hashlib.pbkdf2_hmac("sha1", _content_password().encode("utf-8"), _salt_min8(qid), 19, 16)
        raw = AES.new(key, AES.MODE_CBC, _PAYLOAD_IV).decrypt(base64.b64decode(payload))
        try:
            raw = unpad(raw, 16)
        except ValueError:
            pass
        return gzip.decompress(raw).decode("utf-8", "replace")
    except Exception:
        return ""


def _clean_html(value: str | None) -> str:
    if not value:
        return ""
    cleaned = re.sub(r"(?is)<script\b[^>]*>.*?</script>", "", value)
    cleaned = re.sub(r"(?is)<iframe\b[^>]*>.*?</iframe>", "", cleaned)
    cleaned = re.sub(r"\s+on[a-z]+\s*=\s*(['\"]).*?\1", "", cleaned)
    cleaned = re.sub(r"\s+href\s*=\s*(['\"])\s*javascript:[^'\"]*\1", "", cleaned, flags=re.I)
    return cleaned


def _html_media_names(value: str | None) -> list[str]:
    if not value:
        return []
    names: list[str] = []
    for match in re.finditer(
        r"""(?ix)
        (?:src|href)\s*=\s*["']
        (?:
          https?://[^"']+/(?:webmedia|media)/|
          (?:\.\./)*media/
        )?
        (?P<name>[^"'/?#]+\.(?:jpg|jpeg|png|gif|webp|mp4|mp3))
        """,
        value,
    ):
        names.append(match.group("name"))
    return names


def _rewrite_media_links(qid: int, value: str | None) -> str:
    if not value:
        return ""

    def repl(match: re.Match) -> str:
        attr = match.group("attr")
        quote = match.group("quote")
        name = Path(match.group("name")).name
        return f'{attr}={quote}/qbank/media/{qid}/{name}{quote}'

    rewritten = re.sub(
        r"""(?ix)
        (?P<attr>src|href)\s*=\s*(?P<quote>["'])
        (?:
          https?://[^"']+/(?:webmedia|media)/|
          (?:\.\./)*media/
        )?
        (?P<name>[^"'/?#]+\.(?:jpg|jpeg|png|gif|webp|mp4|mp3))
        (?P=quote)
        """,
        repl,
        value,
    )
    return re.sub(
        r"""(?ix)
        (?P<attr>href)\s*=\s*(?P<quote>["'])
        (?P<id>\d{3,8})\.html
        (?P=quote)
        """,
        lambda m: (
            f'{m.group("attr")}={m.group("quote")}/qbank/exhibit/{m.group("id")}'
            f'{m.group("quote")} target="_blank" rel="noopener noreferrer"'
        ),
        rewritten,
    )


def _derive_tags(title: str, subject: str, system: str) -> list[str]:
    tags: list[str] = []
    for raw in (subject, system, title):
        for part in re.split(r"[(),/&;:]+", raw or ""):
            token = _clean_text(part)
            if len(token) < 3:
                continue
            if token.lower() not in {t.lower() for t in tags}:
                tags.append(token)
    return tags[:10]


def _system_group(system: str) -> str:
    return _clean_text(re.sub(r"\s*\([^)]*\)\s*$", "", system or ""))


def _system_detail(system: str) -> str:
    m = re.search(r"\(([^)]*)\)\s*$", system or "")
    return _clean_text(m.group(1) if m else "")


def _fts_query(value: str) -> str:
    terms = re.findall(r"[A-Za-z0-9]+", value)
    if not terms:
        return ""
    return " ".join(f"{term}*" for term in terms[:8])


def _quality(choices: list[str], stem: str, correct: int | None) -> dict:
    nonempty = sum(1 for c in choices if _clean_text(c))
    correct_index = int(correct or 0) - 1
    correct_visible = 0 <= correct_index < len(choices) and bool(_clean_text(choices[correct_index]))
    all_answers_visible = len(choices) >= 2 and nonempty == len(choices)
    valid = bool(_clean_text(stem)) and all_answers_visible and correct_visible
    issues: list[str] = []
    if not _clean_text(stem):
        issues.append("missing_stem")
    if nonempty < 2:
        issues.append("missing_answers")
    elif nonempty != len(choices):
        issues.append("hidden_answer_choice")
    if not correct or int(correct) < 1 or int(correct) > max(1, len(choices)):
        issues.append("invalid_correct_answer")
    elif not correct_visible:
        issues.append("hidden_correct_answer")
    return {"valid": valid, "answer_count": nonempty, "issues": issues}


def _build_question(row: sqlite3.Row, fts_rows: list[sqlite3.Row], answer_rows: list[sqlite3.Row]) -> dict:
    """Assemble a complete question dict from Questions row + rich encrypted HTML."""
    stem_html = _clean_html(_rewrite_media_links(row["id"], _decrypt_qbank_html(row["id"], row["question"])))
    explanation_html = _clean_html(_rewrite_media_links(row["id"], _decrypt_qbank_html(row["id"], row["explanation"])))
    choices_html = [
        _clean_html(_rewrite_media_links(row["id"], _decrypt_qbank_html(row["id"], a["answerText"])))
        for a in answer_rows
    ]

    stem = _plain_from_html(stem_html)
    explanation = _plain_from_html(explanation_html)
    choices = [_plain_from_html(choice) for choice in choices_html]
    fts_choices: list[str] = []

    for f in fts_rows:
        t = f["c2type"]
        if t == 1 and not stem:
            stem = _clean_text(f["c1content"])
        elif t == 2 and not explanation:
            explanation = _clean_text(f["c1content"])
        elif t == 3:
            fts_choices.append(_clean_text(f["c1content"]))
    for i, fallback in enumerate(fts_choices):
        if i >= len(choices):
            choices.append(fallback)
            choices_html.append(html.escape(fallback))
        elif not choices[i] and fallback:
            choices[i] = fallback
            choices_html[i] = html.escape(fallback)
    for i, choice_html in enumerate(choices_html):
        if i < len(choices) and not choices[i] and re.search(r"(?i)<(?:img|video|audio)\b", choice_html):
            choices[i] = "Image answer"

    # q.media = only the declared primary question media (mediaName).
    # Stem-embedded images are intentionally excluded: the frontend exhibit panel
    # already surfaces them via mediaLinksFromHtml(stem_html), and including them
    # here would render the image twice (once inline in the stem, once in the grid).
    q_media_names = _split_media(row["mediaName"])
    deduped_media: list[str] = []
    seen_media: set[str] = set()
    for name in q_media_names:
        key = name.lower()
        if key in seen_media:
            continue
        seen_media.add(key)
        deduped_media.append(name)

    # explanation_media = supplementary media shown AFTER the user answers.
    # We only include otherMedias items that are NOT already embedded inline in
    # explanation_html — those render via the HTML renderer and need no grid entry.
    expl_html_set = set(n.lower() for n in _html_media_names(explanation_html))
    deduped_expl_media: list[str] = []
    seen_expl: set[str] = set()
    for name in _split_media(row["otherMedias"]):
        key = name.lower()
        if key in seen_expl or key in expl_html_set:
            continue
        seen_expl.add(key)
        deduped_expl_media.append(name)
    subject = row["subject_name"] if "subject_name" in row.keys() else ""
    system = row["system_name"] if "system_name" in row.keys() else ""
    tags = _derive_tags(row["title"] or "", subject or "", system or "")
    group = _system_group(system or "")
    detail = _system_detail(system or "")

    # Consecutive question metadata: parentQId == id means this is a series parent;
    # parentQId != id means this must follow its parent in order.
    parent_qid = None
    question_type = None
    if "parentQId" in row.keys():
        raw_parent = row["parentQId"]
        parent_qid = int(raw_parent) if raw_parent else None
    if "questionType" in row.keys():
        question_type = int(row["questionType"]) if row["questionType"] else 1

    return {
        "id":          row["id"],
        "title":       row["title"] or "",
        "stem":        stem,
        "stem_html":   stem_html,
        "choices":     choices,
        "choices_html": choices_html,
        "correct":     row["corrAns"],        # 1-based index
        "explanation": explanation,
        "explanation_html": explanation_html,
        "subject_id":  row["subId"],
        "system_id":   row["sysId"],
        "subject":     subject or "",
        "system":      system or "",
        "system_group": group,
        "system_detail": detail,
        "tags":        tags,
        "parentQId":   parent_qid,
        "questionType": question_type,
        "media": [
            {"name": name, "url": f"/qbank/media/{row['id']}/{name}"}
            for name in deduped_media
        ],
        "explanation_media": [
            {"name": name, "url": f"/qbank/media/{row['id']}/{name}"}
            for name in deduped_expl_media
        ],
        "answer_stats": {
            "taken": row["pplTaken"] if "pplTaken" in row.keys() else None,
            "correct": row["corrTaken"] if "corrTaken" in row.keys() else None,
            "percent_correct": round((float(row["corrTaken"]) / float(row["pplTaken"])) * 100)
            if ("pplTaken" in row.keys() and "corrTaken" in row.keys() and row["pplTaken"]) else None,
        },
        "quality": _quality(choices, stem, row["corrAns"]),
    }


def _fetch_full_question(c: sqlite3.Connection, qid: int) -> dict:
    qrow = c.execute(
        "SELECT q.id, q.question, q.explanation, q.title, q.corrAns, q.subId, q.sysId, q.pplTaken, q.corrTaken, "
        "q.mediaName, q.otherMedias, q.parentQId, q.questionType, q.questionFormatType, "
        "subj.name AS subject_name, sys.name AS system_name "
        "FROM Questions q "
        "LEFT JOIN Subjects subj ON subj.id=q.subId "
        "LEFT JOIN Systems sys ON sys.id=q.sysId "
        "WHERE q.id=?",
        (qid,)
    ).fetchone()
    if not qrow:
        return {}
    fts = c.execute(
        "SELECT c2type, c1content FROM Search_content "
        "WHERE c4contentId=? AND c2type IN (1,2,3) ORDER BY c2type, docid",
        (qid,)
    ).fetchall()
    answers = c.execute(
        "SELECT answerId, answerText FROM Answers WHERE qId=? ORDER BY answerId",
        (qid,),
    ).fetchall()
    return _build_question(qrow, fts, answers)


def _valid_ids(db: DB_KEY) -> set[int]:
    cached = _VALID_IDS_CACHE.get(db)
    if cached is not None:
        return cached
    c = _conn(db)
    try:
        stems: dict[int, str] = {}
        correct: dict[int, int] = {}
        for r in c.execute("SELECT id, question, corrAns FROM Questions"):
            qid = int(r["id"])
            stems[qid] = _plain_from_html(_decrypt_qbank_html(qid, r["question"]))
            correct[qid] = int(r["corrAns"] or 0)
        choices: dict[int, list[str]] = {}
        for r in c.execute(
            "SELECT qId, answerId, answerText FROM Answers ORDER BY qId, answerId"
        ):
            qid = int(r["qId"])
            choice_html = _decrypt_qbank_html(qid, r["answerText"])
            choice_text = _plain_from_html(choice_html)
            if not choice_text and re.search(r"(?i)<(?:img|video|audio)\b", choice_html):
                choice_text = "Image answer"
            choices.setdefault(qid, []).append(choice_text)
        valid = {
            qid for qid, q_choices in choices.items()
            if qid in stems and _quality(q_choices, stems[qid], correct.get(qid)).get("valid")
        }
    finally:
        c.close()
    _VALID_IDS_CACHE[db] = valid
    return valid


def _question_where(
    db: DB_KEY,
    subject_id: Optional[int],
    system_id: Optional[int],
    system_group: str | None,
    q: str | None,
    tag: str | None,
    valid_only: bool,
) -> tuple[str, list]:
    where_parts = []
    params: list = []
    if subject_id is not None:
        where_parts.append("q.subId=?")
        params.append(subject_id)
    if system_id is not None:
        where_parts.append("q.sysId=?")
        params.append(system_id)
    group_query = _clean_text(system_group)
    if group_query:
        where_parts.append("(sys.name=? OR sys.name LIKE ?)")
        params.extend([group_query, f"{group_query} (%"])
    query = _clean_text(q)
    if query:
        fts = _fts_query(query)
        where_parts.append(
            "(q.title LIKE ? OR subj.name LIKE ? OR sys.name LIKE ? OR "
            "q.id IN (SELECT DISTINCT contentId FROM Search WHERE Search MATCH ?))"
        )
        like = f"%{query}%"
        params.extend([like, like, like, fts or query])
    tag_query = _clean_text(tag)
    if tag_query:
        where_parts.append("(q.title LIKE ? OR subj.name LIKE ? OR sys.name LIKE ?)")
        like = f"%{tag_query}%"
        params.extend([like, like, like])
    if valid_only:
        ids = sorted(_valid_ids(db))
        if not ids:
            where_parts.append("1=0")
        else:
            where_parts.append(f"q.id IN ({','.join('?' for _ in ids)})")
            params.extend(ids)
    where = ("WHERE " + " AND ".join(where_parts)) if where_parts else ""
    return where, params


def _parse_exclude_ids(value: str | None) -> list[int]:
    if not value:
        return []
    ids: set[int] = set()
    for item in value.split(","):
        item = item.strip()
        if not item:
            continue
        try:
            qid = int(item)
        except ValueError:
            continue
        if qid > 0:
            ids.add(qid)
    return sorted(ids)


def _append_excluded_ids(where: str, exclude_ids: str | None) -> str:
    ids = _parse_exclude_ids(exclude_ids)
    if not ids:
        return where
    clause = f"q.id NOT IN ({','.join(str(qid) for qid in ids)})"
    if where:
        return f"{where} AND {clause}"
    return f"WHERE {clause}"


def _append_included_ids(where: str, include_ids: str | None) -> str:
    ids = _parse_exclude_ids(include_ids)
    if not include_ids:
        return where
    clause = f"q.id IN ({','.join(str(qid) for qid in ids)})" if ids else "1=0"
    if where:
        return f"{where} AND {clause}"
    return f"WHERE {clause}"


def _question_select(where: str, order: str) -> str:
    return (
        "SELECT q.id, q.question, q.explanation, q.title, q.corrAns, q.subId, q.sysId, q.pplTaken, q.corrTaken, "
        "q.mediaName, q.otherMedias, q.parentQId, q.questionType, q.questionFormatType, "
        "subj.name AS subject_name, sys.name AS system_name "
        "FROM Questions q "
        "LEFT JOIN Subjects subj ON subj.id=q.subId "
        "LEFT JOIN Systems sys ON sys.id=q.sysId "
        f"{where} {order}"
    )


# ─── Endpoints ────────────────────────────────────────────────────────────────

@router.get("/state")
def qbank_state(
    limit: int = Query(default=200, ge=1, le=1000),
    user_email: str = Depends(require_user),
):
    """Return this tester's QBank progress persisted outside browser storage."""
    c = _state_conn()
    try:
        _save_progress(c, user_email)
        c.commit()
        return _read_user_state(c, user_email, limit)
    finally:
        c.close()


@router.put("/state")
def save_qbank_state(
    req: QBankUserState,
    user_email: str = Depends(require_user),
):
    c = _state_conn()
    try:
        _save_progress(c, user_email, req.usedIdsByDb, req.markedIdsByDb)
        if req.trackingPref is not None:
            c.execute(
                """
                INSERT INTO qbank_settings (key, value, updated_at)
                VALUES ('trackingPref', ?, ?)
                ON CONFLICT(key) DO UPDATE SET
                    value=excluded.value,
                    updated_at=excluded.updated_at
                """,
                ("prep" if req.trackingPref else "practice", _utc_now()),
            )
        for session in req.sessions or []:
            try:
                _upsert_session(c, session, user_email)
            except ValueError:
                # Either malformed payload OR session belongs to a different
                # user — both are silently skipped on a bulk save.
                continue
        c.commit()
        return _read_user_state(c, user_email)
    finally:
        c.close()


@router.put("/sessions/{session_id}")
def save_qbank_session(
    session_id: str,
    req: QBankSessionBody,
    user_email: str = Depends(require_user),
):
    session = dict(req.session)
    if not session.get("id"):
        session["id"] = session_id
    if str(session.get("id")) != session_id:
        raise HTTPException(400, "Session ID in path and body do not match")
    c = _state_conn()
    try:
        _upsert_session(c, session, user_email)
        c.commit()
        return {"ok": True, "session_id": session_id}
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from exc
    finally:
        c.close()


@router.delete("/sessions/{session_id}")
def delete_qbank_session(
    session_id: str,
    user_email: str = Depends(require_user),
):
    c = _state_conn()
    try:
        # Only delete rows owned by the caller, even if the id collides.
        c.execute(
            "DELETE FROM qbank_activity WHERE session_id=? AND user_email=?",
            (session_id, user_email),
        )
        c.execute(
            "DELETE FROM qbank_sessions WHERE id=? AND user_email=?",
            (session_id, user_email),
        )
        c.commit()
        return _read_user_state(c, user_email)
    finally:
        c.close()


@router.post("/reset")
def reset_qbank_state(
    req: QBankResetRequest,
    user_email: str = Depends(require_user),
):
    c = _state_conn()
    try:
        now = _utc_now()
        if req.sessions:
            rows = c.execute(
                "SELECT id FROM qbank_sessions WHERE user_email=? AND db=?",
                (user_email, req.db),
            ).fetchall()
            session_ids = [row["id"] for row in rows]
            if session_ids:
                placeholders = ",".join("?" for _ in session_ids)
                c.execute(
                    f"DELETE FROM qbank_activity WHERE session_id IN ({placeholders}) AND user_email=?",
                    session_ids + [user_email],
                )
            c.execute(
                "DELETE FROM qbank_sessions WHERE user_email=? AND db=?",
                (user_email, req.db),
            )
        current = c.execute(
            "SELECT used_ids, marked_ids FROM qbank_progress WHERE user_email=? AND db=?",
            (user_email, req.db),
        ).fetchone()
        used_ids = [] if req.used_ids else _normalize_id_list(_json_loads(current["used_ids"], []) if current else [])
        marked_ids = [] if req.marked_ids else _normalize_id_list(_json_loads(current["marked_ids"], []) if current else [])
        c.execute(
            """
            INSERT INTO qbank_progress (user_email, db, used_ids, marked_ids, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(user_email, db) DO UPDATE SET
                used_ids=excluded.used_ids,
                marked_ids=excluded.marked_ids,
                updated_at=excluded.updated_at
            """,
            (user_email, req.db, _json_dumps(used_ids), _json_dumps(marked_ids), now),
        )
        c.commit()
        return _read_user_state(c, user_email)
    finally:
        c.close()


@router.get("/activity")
def qbank_activity(
    db: Optional[DB_KEY] = Query(default=None),
    session_id: str = Query(default=""),
    limit: int = Query(default=300, ge=1, le=2000),
    user_email: str = Depends(require_user),
):
    c = _state_conn()
    try:
        # user_email is always part of the filter — testers never see each other's activity.
        where: list[str] = ["user_email=?"]
        params: list[Any] = [user_email]
        if db:
            where.append("db=?")
            params.append(db)
        if session_id:
            where.append("session_id=?")
            params.append(session_id)
        clause = "WHERE " + " AND ".join(where)
        rows = c.execute(
            "SELECT session_id, db, qid, question_index, event, answered_choice, "
            "correct_choice, elapsed_sec, remaining_sec, created_at, payload "
            f"FROM qbank_activity {clause} ORDER BY created_at DESC, id DESC LIMIT ?",
            params + [limit],
        ).fetchall()
        return {
            "activity": [
                {
                    "session_id": row["session_id"],
                    "db": row["db"],
                    "qid": row["qid"],
                    "question_index": row["question_index"],
                    "event": row["event"],
                    "answered_choice": row["answered_choice"],
                    "correct_choice": row["correct_choice"],
                    "elapsed_sec": row["elapsed_sec"],
                    "remaining_sec": row["remaining_sec"],
                    "created_at": row["created_at"],
                    "payload": _json_loads(row["payload"], {}),
                }
                for row in rows
            ]
        }
    finally:
        c.close()


@router.get("/subjects")
def subjects(db: DB_KEY = Query(default="step2")):
    c = _conn(db)
    try:
        rows = c.execute(
            "SELECT id, name, count FROM Subjects ORDER BY name"
        ).fetchall()
    finally:
        c.close()
    return [{"id": r["id"], "name": r["name"] or "", "count": r["count"]} for r in rows]


@router.get("/systems")
def systems(
    db: DB_KEY = Query(default="step2"),
    subject_id: Optional[int] = Query(default=None),
    group: str = Query(default=""),
):
    c = _conn(db)
    try:
        group_clean = _clean_text(group)
        if subject_id is not None and group_clean:
            rows = c.execute(
                "SELECT s.id, s.name, ss.count "
                "FROM Systems s "
                "JOIN SubjectsSystems ss ON ss.sysId=s.id "
                "WHERE ss.subId=? AND (s.name=? OR s.name LIKE ?) ORDER BY s.name",
                (subject_id, group_clean, f"{group_clean} (%"),
            ).fetchall()
        elif subject_id is not None:
            rows = c.execute(
                "SELECT s.id, s.name, ss.count "
                "FROM Systems s "
                "JOIN SubjectsSystems ss ON ss.sysId=s.id "
                "WHERE ss.subId=? ORDER BY s.name",
                (subject_id,)
            ).fetchall()
        elif group_clean:
            rows = c.execute(
                "SELECT id, name, count FROM Systems "
                "WHERE name=? OR name LIKE ? ORDER BY name",
                (group_clean, f"{group_clean} (%"),
            ).fetchall()
        else:
            rows = c.execute(
                "SELECT id, name, count FROM Systems ORDER BY name"
            ).fetchall()
    finally:
        c.close()
    return [{"id": r["id"], "name": r["name"] or "", "count": r["count"]} for r in rows]


@router.get("/system-groups")
def system_groups(
    db: DB_KEY = Query(default="step2"),
    subject_id: Optional[int] = Query(default=None),
):
    c = _conn(db)
    try:
        if subject_id is not None:
            rows = c.execute(
                "SELECT s.name, ss.count FROM Systems s "
                "JOIN SubjectsSystems ss ON ss.sysId=s.id "
                "WHERE ss.subId=? ORDER BY s.name",
                (subject_id,),
            ).fetchall()
        else:
            rows = c.execute("SELECT name, count FROM Systems ORDER BY name").fetchall()
    finally:
        c.close()
    counts: dict[str, int] = {}
    for r in rows:
        group = _system_group(r["name"] or "")
        if not group:
            continue
        counts[group] = counts.get(group, 0) + int(r["count"] or 0)
    return [
        {"name": name, "count": count}
        for name, count in sorted(counts.items(), key=lambda item: item[0].lower())
    ]


@router.get("/question/{qid}")
def question(qid: int, db: DB_KEY = Query(default="step2")):
    c = _conn(db)
    try:
        q = _fetch_full_question(c, qid)
    finally:
        c.close()
    if not q:
        raise HTTPException(404, f"Question {qid} not found")
    return q


@router.get("/questions/batch")
def questions_batch(
    ids: str = Query(..., min_length=1, max_length=2000),
    db: DB_KEY = Query(default="step2"),
):
    """Fetch multiple questions by ID in a single request.

    Used by the frontend to bulk-prefetch explanation HTML for completed blocks
    so navigating through review mode doesn't require a per-question round-trip.
    """
    qids: list[int] = []
    seen: set[int] = set()
    for part in ids.split(","):
        part = part.strip()
        if part.isdigit():
            qid = int(part)
            if qid > 0 and qid not in seen:
                seen.add(qid)
                qids.append(qid)
        if len(qids) >= 50:
            break
    c = _conn(db)
    try:
        result = [_fetch_full_question(c, qid) for qid in qids]
    finally:
        c.close()
    return [q for q in result if q]


@router.get("/random")
def random_question(
    db: DB_KEY = Query(default="step2"),
    subject_id: Optional[int] = Query(default=None),
    system_id: Optional[int] = Query(default=None),
    system_group: str = Query(default=""),
    q: str = Query(default=""),
    tag: str = Query(default=""),
    valid_only: bool = Query(default=True),
):
    c = _conn(db)
    try:
        where, params = _question_where(db, subject_id, system_id, system_group, q, tag, valid_only)
        ids = c.execute(
            f"SELECT q.id FROM Questions q "
            "LEFT JOIN Subjects subj ON subj.id=q.subId "
            "LEFT JOIN Systems sys ON sys.id=q.sysId "
            f"{where}", params
        ).fetchall()
        if not ids:
            raise HTTPException(404, "No questions match the selected filters")
        qid = random.choice(ids)["id"]
        q = _fetch_full_question(c, qid)
    finally:
        c.close()
    return q


@router.get("/list")
def question_list(
    db: DB_KEY = Query(default="step2"),
    subject_id: Optional[int] = Query(default=None),
    system_id: Optional[int] = Query(default=None),
    system_group: str = Query(default=""),
    q: str = Query(default=""),
    tag: str = Query(default=""),
    include_ids: str = Query(default=""),
    exclude_ids: str = Query(default=""),
    valid_only: bool = Query(default=True),
    sort: Literal["id", "random", "difficulty", "newest"] = Query(default="id"),
    page: int = Query(default=1, ge=1),
    limit: int = Query(default=20, ge=1, le=100),
):
    c = _conn(db)
    try:
        where, params = _question_where(db, subject_id, system_id, system_group, q, tag, valid_only)
        where = _append_included_ids(where, include_ids)
        where = _append_excluded_ids(where, exclude_ids)

        # Exclude child questions from top-level selection so they don't appear
        # as standalone questions — children are appended right after their parent below.
        # Skip this filter when include_ids is set (explicit ID list from user/dashboard).
        if not _parse_exclude_ids(include_ids):
            child_filter = "(q.parentQId IS NULL OR q.parentQId = 0 OR q.parentQId = q.id)"
            where = f"{where} AND {child_filter}" if where.startswith("WHERE") else f"WHERE {child_filter}"

        total = c.execute(
            "SELECT COUNT(*) FROM Questions q "
            "LEFT JOIN Subjects subj ON subj.id=q.subId "
            "LEFT JOIN Systems sys ON sys.id=q.sysId "
            f"{where}", params
        ).fetchone()[0]

        offset = (page - 1) * limit
        order = {
            "id": "ORDER BY q.id",
            "newest": "ORDER BY q.lastUpdated DESC, q.id DESC",
            "difficulty": "ORDER BY CASE WHEN q.pplTaken THEN (q.corrTaken / q.pplTaken) ELSE 1 END ASC, q.id",
            "random": "ORDER BY RANDOM()",
        }[sort]
        rows = c.execute(_question_select(where, f"{order} LIMIT ? OFFSET ?"), params + [limit, offset]).fetchall()

        def _build_with_fts(r: sqlite3.Row) -> dict:
            fts = c.execute(
                "SELECT c2type, c1content FROM Search_content "
                "WHERE c4contentId=? AND c2type IN (1,2,3) ORDER BY c2type, docid",
                (r["id"],)
            ).fetchall()
            answers = c.execute(
                "SELECT answerId, answerText FROM Answers WHERE qId=? ORDER BY answerId",
                (r["id"],),
            ).fetchall()
            return _build_question(r, fts, answers)

        questions = []
        for r in rows:
            q_dict = _build_with_fts(r)
            questions.append(q_dict)

            # If this is a series parent (parentQId == id), fetch its children
            # in order and append them immediately so they follow the parent.
            qid = r["id"]
            parent_qid = r["parentQId"]
            if parent_qid and int(parent_qid) == qid:
                child_rows = c.execute(
                    _question_select(
                        "WHERE q.parentQId=? AND q.id != ?",
                        "ORDER BY q.id",
                    ),
                    (qid, qid),
                ).fetchall()
                for cr in child_rows:
                    questions.append(_build_with_fts(cr))
    finally:
        c.close()

    return {"total": total, "page": page, "limit": limit, "questions": questions}


@router.get("/tags")
def tags(
    db: DB_KEY = Query(default="step2"),
    q: str = Query(default=""),
    limit: int = Query(default=80, ge=1, le=200),
):
    c = _conn(db)
    try:
        like = f"%{_clean_text(q)}%" if q else "%"
        rows = c.execute(
            "SELECT q.title, subj.name AS subject_name, sys.name AS system_name, COUNT(*) AS count "
            "FROM Questions q "
            "LEFT JOIN Subjects subj ON subj.id=q.subId "
            "LEFT JOIN Systems sys ON sys.id=q.sysId "
            "WHERE q.title LIKE ? OR subj.name LIKE ? OR sys.name LIKE ? "
            "GROUP BY q.title, subj.name, sys.name "
            "ORDER BY count DESC LIMIT ?",
            (like, like, like, limit),
        ).fetchall()
    finally:
        c.close()
    counts: dict[str, int] = {}
    for r in rows:
        for tag in _derive_tags(r["title"] or "", r["subject_name"] or "", r["system_name"] or ""):
            counts[tag] = counts.get(tag, 0) + int(r["count"] or 0)
    return [
        {"tag": tag, "count": count}
        for tag, count in sorted(counts.items(), key=lambda item: (-item[1], item[0].lower()))[:limit]
    ]


@router.get("/stats")
def stats():
    """Return question counts for configured UWorld STEP databases."""
    result = {}
    for db in _ALL_DBS:
        try:
            c = _conn(db)
            count = c.execute("SELECT COUNT(*) FROM Questions").fetchone()[0]
            valid = len(_valid_ids(db))
            c.close()
            result[db] = {"available": True, "count": count, "valid_count": valid}
        except HTTPException:
            result[db] = {"available": False, "count": 0, "valid_count": 0}
    return result


def _content_password() -> str:
    return os.environ.get("UWORLD_CONTENT_PW") or os.environ.get("IMD_CONTENT_PW") or _DEFAULT_CONTENT_PW


def _derive_payload_key(password: str, salt_raw: str) -> bytes:
    salt = salt_raw
    while len(salt) < 8:
        salt += " "
    return hashlib.pbkdf2_hmac("sha1", password.encode("utf-8"), salt.encode("utf-8"), 19, 16)


def _media_type(name: str) -> str:
    suffix = Path(name).suffix.lower()
    if suffix in {".jpg", ".jpeg"}:
        return "image/jpeg"
    if suffix == ".png":
        return "image/png"
    if suffix == ".gif":
        return "image/gif"
    if suffix == ".webp":
        return "image/webp"
    if suffix == ".mp4":
        return "video/mp4"
    return "application/octet-stream"


def _disk_name(p: Path) -> str:
    """Return the actual on-disk filename, preserving its real case.

    Media files are encrypted with a key derived from their filename.
    The HTML may embed a different case (e.g. U28042.PNG vs U28042.png),
    so we resolve the true name from the directory listing before decrypting.
    """
    try:
        actual = next((f.name for f in p.parent.iterdir() if f.name.lower() == p.name.lower()), None)
        return actual or p.name
    except Exception:
        return p.name


def _decrypt_media(name: str, data: bytes) -> bytes:
    if data.startswith((b"\xff\xd8\xff", b"\x89PNG", b"GIF", b"\x00\x00\x00")):
        return data
    if len(data) % 16 != 0:
        return data
    key = _derive_payload_key(_content_password(), name)
    plain = AES.new(key, AES.MODE_CBC, _PAYLOAD_IV).decrypt(data)
    try:
        plain = unpad(plain, 16)
    except ValueError:
        pass
    return plain


@lru_cache(maxsize=4096)
def _exhibit_patterns(exhibit_id: str) -> tuple[re.Pattern[str], re.Pattern[str]]:
    return (
        re.compile(
            rf'(?is)<div\b[^>]*\bid=["\']div_[tT]{re.escape(exhibit_id)}["\'][^>]*>.*?</div>'
        ),
        re.compile(
            rf'(?is)<table\b[^>]*\bid=["\'][^"\']*[tT]{re.escape(exhibit_id)}[^"\']*["\'][^>]*>.*?</table>'
        ),
    )


def _extract_exhibit_fragment(db: DB_KEY, exhibit_id: str, qid: int, payloads: tuple[str, str]) -> tuple[int, str] | None:
    patterns = _exhibit_patterns(exhibit_id)
    for payload in payloads:
        source = _decrypt_qbank_html(qid, payload)
        if f"{exhibit_id}" not in source:
            continue
        for pattern in patterns:
            match = pattern.search(source)
            if match:
                return qid, _clean_html(_rewrite_media_links(qid, match.group(0)))
    return None


@lru_cache(maxsize=4096)
def _exhibit_html_for_qid(db: DB_KEY, exhibit_id: str, qid: int) -> tuple[int, str] | None:
    if not re.fullmatch(r"\d{3,8}", exhibit_id):
        return None
    c = _conn(db)
    try:
        row = c.execute(
            "SELECT id, question, explanation FROM Questions WHERE id=?",
            (qid,),
        ).fetchone()
    finally:
        c.close()
    if not row:
        return None
    return _extract_exhibit_fragment(db, exhibit_id, int(row["id"]), (row["question"], row["explanation"]))


@lru_cache(maxsize=4096)
def _exhibit_html(db: DB_KEY, exhibit_id: str) -> tuple[int, str] | None:
    if not re.fullmatch(r"\d{3,8}", exhibit_id):
        return None
    c = _conn(db)
    try:
        rows = c.execute(
            "SELECT id, question, explanation FROM Questions ORDER BY id"
        ).fetchall()
    finally:
        c.close()
    for row in rows:
        qid = int(row["id"])
        found = _extract_exhibit_fragment(db, exhibit_id, qid, (row["question"], row["explanation"]))
        if found:
            return found
    return None


_VISUAL_STOP_TERMS = {
    "left", "right", "image", "figure", "table", "parameters", "findings",
    "management", "diagnosis", "treatment", "current guidelines", "choice",
    "this patient", "the patient", "these patients", "patients", "patient",
    "this disease", "the disease", "this condition", "the condition",
    "this finding", "the finding", "this disorder", "the disorder",
}

_VISUAL_ABBREVIATION_EXPANSIONS = {
    "pe": "pulmonary embolism",
    "dvt": "deep vein thrombosis",
    "vte": "venous thromboembolism",
}


def _visual_term_ok(term: str) -> bool:
    key = _clean_text(term).strip("()[]{}:;,. ").lower()
    if len(key) < 7 or len(key) > 90:
        return False
    if key in _VISUAL_STOP_TERMS:
        return False
    if re.fullmatch(r"(?:this|the|these|those)\s+\w+(?:\s+\w+)?", key):
        return False
    if re.fullmatch(r"(?:left|right|upper|lower|medial|lateral)(?:\s+\w+)?", key):
        return False
    words = re.findall(r"[a-z0-9]+", key)
    if len(words) == 1 and len(words[0]) < 8:
        return False
    return bool(words)


def _visual_aliases(term: str) -> list[str]:
    base = _clean_text(term).strip()
    candidates = {base}
    lower = base.lower()
    replacements = {
        " infarcts": " infarct",
        " strokes": " stroke",
        " medications": " medication",
        " arteries": " artery",
        " reflexes": " reflex",
    }
    for old, new in replacements.items():
        if lower.endswith(old):
            candidates.add(base[: -len(old)] + new)
    return [candidate for candidate in candidates if _visual_term_ok(candidate)]


def _visual_norm(value: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"[^a-z0-9]+", " ", (value or "").lower())).strip()


def _enrich_visual_index(items: tuple[dict, ...]) -> tuple[dict, ...]:
    out = list(items)
    seen = {
        (item.get("term", "").lower(), item.get("kind", ""), item.get("url", ""), item.get("qid"))
        for item in out
    }
    for abbr, expansion in _VISUAL_ABBREVIATION_EXPANSIONS.items():
        expansion_norm = _visual_norm(expansion)
        for item in items:
            term_norm = _visual_norm(item.get("term", ""))
            title_norm = _visual_norm(item.get("title", ""))
            if term_norm != expansion_norm and title_norm != expansion_norm:
                continue
            alias_item = {**item, "term": abbr.upper()}
            key = (alias_item["term"].lower(), alias_item.get("kind", ""), alias_item.get("url", ""), alias_item.get("qid"))
            if key in seen:
                continue
            seen.add(key)
            out.append(alias_item)
    return tuple(sorted(out, key=lambda item: (-len(item.get("term", "")), item.get("term", "").lower())))


def _visual_index_path(db: DB_KEY) -> Path:
    return BASE / f"qbank_visual_index_{db}.sqlite3"


def _read_visual_index_db(db: DB_KEY) -> tuple[dict, ...]:
    path = _visual_index_path(db)
    if not path.exists():
        return ()
    c = sqlite3.connect(path)
    c.row_factory = sqlite3.Row
    try:
        rows = c.execute("SELECT payload FROM visual_terms ORDER BY length(term) DESC, term").fetchall()
    except sqlite3.OperationalError:
        return ()
    finally:
        c.close()
    out: list[dict] = []
    for row in rows:
        try:
            out.append(json.loads(row["payload"]))
        except Exception:
            continue
    return _enrich_visual_index(tuple(out))


def _write_visual_index_db(db: DB_KEY, items: tuple[dict, ...]) -> None:
    path = _visual_index_path(db)
    c = sqlite3.connect(path)
    try:
        c.execute("DROP TABLE IF EXISTS visual_terms")
        c.execute(
            "CREATE TABLE visual_terms ("
            "term TEXT NOT NULL, term_lc TEXT NOT NULL, kind TEXT NOT NULL, payload TEXT NOT NULL)"
        )
        c.executemany(
            "INSERT INTO visual_terms(term, term_lc, kind, payload) VALUES(?, ?, ?, ?)",
            [
                (
                    item["term"],
                    item["term"].lower(),
                    item.get("kind", ""),
                    json.dumps(item, ensure_ascii=False),
                )
                for item in items
            ],
        )
        c.execute("CREATE INDEX idx_visual_terms_lc ON visual_terms(term_lc)")
        c.commit()
    finally:
        c.close()


@lru_cache(maxsize=4)
def _visual_index(db: DB_KEY) -> tuple[dict, ...]:
    cached = _read_visual_index_db(db)
    if cached:
        return cached

    items: dict[tuple[str, str, str], dict] = {}
    exhibit_ids: set[str] = set()
    exhibit_qids: dict[str, int] = {}
    exhibit_anchor_candidates: list[tuple[str, str]] = []
    c = _conn(db)
    try:
        rows = c.execute("SELECT id, question, explanation FROM Questions ORDER BY id").fetchall()
    finally:
        c.close()

    for row in rows:
        qid = int(row["id"])
        for payload in (row["question"], row["explanation"]):
            source = _decrypt_qbank_html(qid, payload)
            if not source:
                continue

            for match in re.finditer(
                r'(?is)<a\b[^>]*href=["\'](?:\.\./)*media/(?P<name>[^"\']+)["\'][^>]*>(?P<label>.*?)</a>',
                source,
            ):
                name = Path(match.group("name")).name
                label = _plain_inline_html(match.group("label"))
                for alias in _visual_aliases(label):
                    key = (alias.lower(), "image", f"{qid}/{name}")
                    items.setdefault(
                        key,
                        {
                            "term": alias,
                            "title": label,
                            "kind": "image",
                            "qid": qid,
                            "name": name,
                            "url": f"/qbank/media/{qid}/{name}",
                        },
                    )

            for match in re.finditer(
                r'(?is)<a\b[^>]*href=["\'](?P<id>\d{3,8})\.html["\'][^>]*>(?P<label>.*?)</a>',
                source,
            ):
                exhibit_id = match.group("id")
                label = _plain_inline_html(match.group("label"))
                exhibit_anchor_candidates.append((exhibit_id, label))

            for match in re.finditer(
                r'(?is)<div\b[^>]*\bid=["\']div_[tT](?P<id>\d{3,8})["\'][^>]*>(?P<body>.*?)</div>',
                source,
            ):
                exhibit_ids.add(match.group("id"))
                exhibit_qids[match.group("id")] = qid
                title_match = re.search(r"(?is)<strong[^>]*>(.*?)</strong>", match.group("body"))
                title = _plain_inline_html(title_match.group(1) if title_match else match.group("body"))
                exhibit_id = match.group("id")
                for alias in _visual_aliases(title):
                    key = (alias.lower(), "exhibit", exhibit_id)
                    items.setdefault(
                        key,
                        {
                            "term": alias,
                            "title": title,
                            "kind": "exhibit",
                            "qid": qid,
                            "exhibit_id": exhibit_id,
                            "url": f"/qbank/exhibit/{exhibit_id}",
                        },
                    )
    for exhibit_id, label in exhibit_anchor_candidates:
        if exhibit_id not in exhibit_ids:
            continue
        for alias in _visual_aliases(label):
            key = (alias.lower(), "exhibit", exhibit_id)
            items.setdefault(
                key,
                {
                    "term": alias,
                    "title": label,
                    "kind": "exhibit",
                    "qid": exhibit_qids.get(exhibit_id),
                    "exhibit_id": exhibit_id,
                    "url": f"/qbank/exhibit/{exhibit_id}",
                },
            )
    result = _enrich_visual_index(tuple(items.values()))
    _write_visual_index_db(db, result)
    return result


@lru_cache(maxsize=4)
def _visual_index_by_term(db: DB_KEY) -> dict[str, dict]:
    by_term: dict[str, dict] = {}
    for item in _visual_index(db):
        by_term.setdefault((item.get("term") or "").lower(), item)
    return by_term


def _is_visual_boundary(ch: str) -> bool:
    return not (ch.isalnum() or ch in "_+-")


@router.post("/visual-scan")
def visual_scan(req: ScanRequest, db: DB_KEY = Query(default="step2")):
    text = req.text
    lower = text.lower()
    hits: list[dict] = []
    occupied: list[tuple[int, int]] = []
    entries = sorted(_visual_index(db), key=lambda item: (-len(item["term"]), item["term"].lower()))
    for item in entries:
        needle = item["term"].lower()
        start = 0
        while True:
            idx = lower.find(needle, start)
            if idx < 0:
                break
            end = idx + len(needle)
            before_ok = idx == 0 or _is_visual_boundary(lower[idx - 1])
            after_ok = end == len(lower) or _is_visual_boundary(lower[end])
            overlaps = any(idx < e and end > s for s, e in occupied)
            if before_ok and after_ok and not overlaps:
                hits.append({
                    "start": idx,
                    "end": end,
                    "term": item["term"],
                    "source": "qbank",
                    "kind": item.get("kind", ""),
                })
                occupied.append((idx, end))
            start = end
    hits.sort(key=lambda h: (h["start"], -(h["end"] - h["start"])))
    return {"matches": hits[: req.limit]}


@router.get("/visual-tooltip")
def visual_tooltip(
    term: str = Query(..., min_length=1, max_length=120),
    db: DB_KEY = Query(default="step2"),
):
    key = _clean_text(term).lower()
    item = _visual_index_by_term(db).get(key)
    if not item:
        return {"term": term, "source": "qbank", "matches": []}
    media = []
    html_fragment = ""
    separator = "&" if "?" in item["url"] else "?"
    href = f'{item["url"]}{separator}db={db}'
    qid = item.get("qid")
    if item["kind"] == "image":
        media = [{"title": item["title"], "url": href}]
    elif item["kind"] == "exhibit":
        found = _exhibit_html_for_qid(db, item["exhibit_id"], int(qid)) if qid else None
        if not found:
            found = _exhibit_html(db, item["exhibit_id"])
        html_fragment = found[1] if found else ""
        if found and not item.get("qid"):
            item = {**item, "qid": found[0]}
    matches = []
    qid = item.get("qid")
    if item["kind"] == "exhibit":
        matches.append({"id": 0, "title": item["title"], "href": href, "source": "qbank", "kind": "exhibit"})
    if item["kind"] == "image" and qid:
        matches.append({
            "id": int(qid),
            "title": f"Open source question QID {qid}",
            "href": f"/qbank?db={db}&qid={qid}",
            "source": "qbank",
            "kind": "question",
        })
    if item["kind"] == "image":
        matches.append({"id": 0, "title": item["title"], "href": href, "source": "qbank", "kind": "image"})
    if qid:
        source_question = {
            "id": int(qid),
            "title": f"Open source question QID {qid}",
            "href": f"/qbank?db={db}&qid={qid}",
            "source": "qbank",
            "kind": "question",
        }
        if all(match["href"] != source_question["href"] for match in matches):
            matches.append(source_question)
    return {
        "term": term,
        "title": item["title"],
        "source": "qbank",
        "kind": item["kind"],
        "matches": matches,
        "abstract": "UWorld exhibit" if item["kind"] == "exhibit" else "UWorld image",
        "media": media,
        "html": html_fragment,
    }


@router.get("/exhibit/{exhibit_id}", response_class=HTMLResponse)
def exhibit(exhibit_id: str, db: DB_KEY = Query(default="step2")):
    found = _exhibit_html(db, exhibit_id)
    if not found:
        raise HTTPException(404, "Exhibit not found")
    _qid, fragment = found
    return HTMLResponse(
        f"""<!doctype html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>UWorld Exhibit {html.escape(exhibit_id)}</title>
  <style>
    :root {{ color-scheme: light; }}
    body {{
      margin: 0;
      padding: 24px;
      font-family: Arial, Helvetica, sans-serif;
      color: #111827;
      background: #f8fafc;
      font-size: 16px;
      line-height: 1.45;
    }}
    .wrap {{
      max-width: 1040px;
      margin: 0 auto;
      background: white;
      border: 1px solid #dbe3ef;
      border-radius: 8px;
      box-shadow: 0 18px 48px rgba(15, 23, 42, 0.12);
      padding: 18px;
      overflow: auto;
    }}
    table {{ border-collapse: collapse; width: 100%; }}
    td, th {{ border: 1px solid #1f2937; padding: 10px 12px; vertical-align: top; }}
    img {{ max-width: 100%; height: auto; }}
    a {{ color: #2563eb; }}
  </style>
</head>
<body><main class="wrap">{fragment}</main></body>
</html>"""
    )


@router.get("/media/{qid}/{name}")
def media(qid: int, name: str, db: DB_KEY = Query(default="step2")):
    safe = Path(name).name
    if not safe or safe != name:
        raise HTTPException(404, "Media not found")
    p = _bank_dir(db) / "media-E" / safe
    c = _conn(db)
    try:
        row = c.execute(
            "SELECT mediaName, otherMedias, question, explanation FROM Questions WHERE id=?",
            (qid,),
        ).fetchone()
    finally:
        c.close()
    if not row and not p.exists():
        raise HTTPException(404, "Question not found")
    if not p.exists():
        raise HTTPException(404, "Media file missing")
    # Some imported visual indexes reference a valid bank media file through a
    # stale source QID. The file is encrypted by filename, not by question, so a
    # safe existing media filename is enough to serve the preview reliably.
    # Use the actual on-disk filename for key derivation; the HTML may embed a
    # different case (e.g. U28042.PNG) than the stored file (U28042.png).
    data = _decrypt_media(_disk_name(p), p.read_bytes())
    return Response(
        content=data,
        media_type=_media_type(safe),
        headers={"Cache-Control": "no-store"},
    )
