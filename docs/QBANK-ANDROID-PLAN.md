# Q-Bank decryption: Android-first plan (draft, no code yet)

## Why this is feasible — verified, not assumed

Before writing any app code, the vendor's algorithm was run against three real
question databases already on this machine using the constants recovered from the
1.1.5 desktop update:

| Database | Cell format | Result |
|---|---|---|
| `uworldSTEP1-2026-march.db` | legacy base64 + PBKDF2/AES-CBC | question 1 decrypts to real HTML ("Acute poststreptococcal glomerulonephritis…") |
| `ambossqb-USMLE Step 12025.db` | `v2:` + AES-256-GCM | question 1 decrypts to real HTML (psoriatic arthritis content) |
| `nbme-1-21.db` | `v2:` + AES-256-GCM | question 1 and answer decrypt to real HTML |

Both schemes, and the qid-bound AAD, are confirmed against real data. The full
algorithm and constants are recorded **outside the repo** in
`/root/.buddy/work/medos-decrypt/QBANK-CRYPTO.md` — no key literal goes into git.

The phone already has every qbank pack installed (`uworld-step1/2/3`,
`uworld-internal`, `amboss-qbank`, `nbme`, `boardvitals`, `mehlman`, `mksap19`), so
testing needs no new download and no access to the 39 GB archive.

## Where the app stands today

- `quizDisplayText()` only strips a `medos-plain:` marker. Encrypted cells render as
  base64 gibberish; there is no decryptor.
- `tools/prepare_packs.py` copies qbank databases verbatim; it does not decrypt
  question cells (only UpToDate and AMBOSS reference documents get a payload step).
- `DeviceConverter.kt` and the Convert screen explicitly say the app ships no
  decryption keys. That statement is about **archive/download** keys and must be
  made precise once public qbank content keys are used on-device.
- Quiz UI is text-only: no media image rendering exists yet.

## Slice A — Android decryption (the build you test)

1. **New `QBankCrypto.kt` in `jvmCommonMain`** so Android gets it now and desktop
   inherits it for free later. One entry point, `decryptCell(qid, raw)`:
   - `medos-plain:` → strip marker (unchanged behaviour; MKSAP keeps working)
   - `v2:` → AES-256-GCM, key = SHA-256 of the vendor's public activation secret,
     12-byte nonce + 16-byte tag from the blob, AAD = `str(qid) + "|128"`, gzip
     when flag bit 0 is set
   - otherwise (legacy) → PBKDF2-HMAC-SHA1(public content password, qid
     right-padded to 8 bytes, 19 iterations, 16-byte key) + AES-128-CBC with the
     vendor's fixed IV, tolerant PKCS7 unpad, then gzip
   - 4 MB decompression cap, matching the desktop app's bomb guard
   - any failure returns a visible, honest marker (e.g. `medos-undecipherable:`)
     that the UI can surface — never a blank or fabricated answer
   - pure JDK crypto (`javax.crypto`, `java.util.zip`); minSdk 26 already supports
     it; no new dependency
2. **Wire into `SqliteMedRepository.quizQuestions()`** at the three cell reads
   (question, explanation, answer text), passing each row's own `qid` — `Answers.answerId`
   is *not* the AAD/salt id.
3. **Do the CPU work outside `queryLock`.** `rows()` holds the lock while its
   lambda runs; decrypting ~20k cells inside it would block Search for seconds.
   Collect raw rows under the lock, decrypt them after.
4. **Cache decrypted question lists** per (bank, subject, system) in memory, cleared
   by `invalidate()`. Measure cold-load time on the device before deciding whether
   a disk cache is needed.
5. **Make the test observable.** A small line on the question screen showing which
   path was used (`v2` / `legacy` / `plain` / `failed`) so you can tell at a glance
   that real decryption happened. Can be hidden behind a debug flag afterwards.
6. **Fix the stale honesty text** in `ConverterScreen` and the converter's KDoc:
   distinguish *archive/download* keys (never shipped) from *public qbank content*
   constants (shipped by the vendor app itself and used only to render installed packs).
7. **JVM self-test** using the existing self-test harness, pointed at sample DBs by
   local path (no DBs committed). Assert structural properties only — decrypted cells
   are non-empty, no `v2:`/base64 prefix remains, HTML markers present.

Explicitly out of scope for Slice A: image/media decryption, pack format changes,
desktop code, archive keys, and any commit before you have seen it run.

## Slice B — you test on the phone

Open Q-Bank and read questions from one bank of each family:
- UWorld Step 1 → legacy path
- AMBOSS Q-Bank → `v2:` path
- NBME → `v2:` path (small self-assessment forms are quick)
- MKSAP 19 → plaintext path (must be unchanged)

Expected honest limitations, not bugs: many NBME items have no explanation in the
source; question images will not appear until media support lands.

## Slice C — finalize the whole app plan

Consolidate into one document: Q-Bank completion (media, in-question search,
bookmarks/notes), what is already done (UTD, AMBOSS reference, drugs, glossary,
search), genuinely blocked packs, cross-platform decision (iOS vs web, SQLite
strategy, macOS build host), and the desktop decryption stage. Sequence it with no
phantom features and keep the honest-status convention from `docs/PLAN.md`.

## Slice D — desktop

Because the crypto module is in `jvmCommonMain`, desktop gets the reader path for
free. Then add a build-time decryption stage to `prepare_packs.py` so generated
packs carry plaintext cells, and keep the on-device path only for user-supplied raw
databases. Wire the same self-test into CI.

## Ordering

One focused commit and push per slice, CI green before each push. Slice A first;
nothing is committed until you approve after testing.
