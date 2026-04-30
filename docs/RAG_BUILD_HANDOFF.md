# MedOS RAG Build — Handoff Plan for Friend's PC

**Version:** 1.0 (v1 indexes, no UMLS, no image retrieval)
**Date:** 2026-04-28
**Author:** Sanjay (clinician-owner)
**Recipient:** Friend (AI developer, technical)
**Estimated build clock time:** ~12–16 hours of GPU time, spread across 2–3 days
**Estimated friend work time:** ~4 hours hands-on (rest is unattended GPU runs)

---

## 0. What you're being asked to do

Pre-build three FAISS + BM25 indexes for a personal medical reference app called MedOS. The indexes will be returned as ~10–15 GB of artifacts and dropped into Sanjay's running app. **You are not building or running the app itself** — only the data artifacts.

You'll be running existing Python scripts (with two patches), feeding them three corpora (UpToDate, AMBOSS/UWorld/QBank-style, medical textbooks), and producing three index folders.

You are matched on hardware (RTX 5070 / 64 GB / 1 TB / Win 11), so all sizing is identical to Sanjay's setup. No translation needed.

---

## 1. Hardware and software requirements

### 1.1 Confirmed friend hardware

| Resource | Spec | Adequate? |
|---|---|---|
| GPU | RTX 5070, 12 GB VRAM | Yes — fits `bge-large` at batch 128 with headroom |
| CPU | Modern desktop x86_64 | Yes |
| RAM | 64 GB | Yes — entire pipeline ≤ 18 GB peak |
| Disk | 1 TB free | Yes — needs ~150 GB working space |
| OS | Windows 11 | Yes — all instructions assume Win11 + PowerShell |

### 1.2 Software prerequisites

You need to install these before starting:

| Tool | Version | Install command | Verify |
|---|---|---|---|
| Python | 3.12.x | https://www.python.org/downloads/release/python-3127/ — pick Windows installer 64-bit | `py -3.12 --version` |
| Git | latest | https://git-scm.com/download/win | `git --version` |
| CUDA Toolkit | 12.1 or 12.4 | https://developer.nvidia.com/cuda-12-4-0-download-archive | `nvcc --version` |
| Tesseract OCR | 5.3+ | https://github.com/UB-Mannheim/tesseract/wiki — install + add `C:\Program Files\Tesseract-OCR` to PATH | `tesseract --version` |
| 7-Zip | latest | https://www.7-zip.org/ | for unpacking the bundle |

NLTK punkt data (downloaded inside script first run, but you can pre-fetch):
```powershell
py -3.12 -c "import nltk; nltk.download('punkt'); nltk.download('punkt_tab')"
```

### 1.3 Reasonable transfer mediums

Sanjay will ship you everything via one of:
- External NVMe SSD (preferred, ~70–100 GB transfer)
- Google Drive / OneDrive split into chunks (slower, OK)
- LAN if you happen to be co-located

Do not pull anything from a public source on your own — all data is already curated and packaged.

---

## 2. What you'll receive

A single archive `medos_rag_handoff_v1.zip` (or a folder if too large to zip), containing:

```
medos_rag_handoff_v1/
├── README_FRIEND.md                          # short copy of this doc
├── source_data/
│   ├── uptodate/                             # ~7.7 GB — UTD decrypted SQLite bundle
│   │   ├── fcontentsearch.db                 (879 MB — FTS plain text)
│   │   ├── unidex.en.sqlite                  (106 MB — title index)
│   │   ├── utdtoc.db                         ( 21 MB — TOC tree)
│   │   ├── thumbs.db                         (216 MB — base64 JPEG thumbs)
│   │   └── (other UTD files — kept for completeness, not all required)
│   ├── amboss/                               # ~1.3 GB — AMBOSS decrypted bundle
│   ├── uworld/                               # ~500 MB — UWorld STEP2 FTS
│   └── books/                                # ~50–80 GB — 50 medical PDFs
│       ├── Harrison's_22e/
│       ├── Nelson's_Pediatrics_22e/
│       ├── Robbins_Pathology_10e/
│       └── ... (47 more)
├── prebuilt_artifacts/                        # DO NOT REBUILD — ship back as-is
│   ├── glossary.db                           # 30,738 entries, ~50 MB
│   └── concept_links.sqlite                  # 24,015 edges, ~10 MB
├── medos_app_backend/                         # the relevant slice of the codebase
│   ├── config.py
│   ├── scripts/
│   │   ├── rag/
│   │   │   ├── build_books.py                # ⚠ patched version inside this bundle
│   │   │   ├── build_utd.py                  # ⚠ patched version inside this bundle
│   │   │   └── build_guidelines.py           # gated until guideline PDFs exist
│   │   └── helpers/
│   │       ├── token_chunker.py              # NEW — tokenizer-aware splitter
│   │       ├── checkpointer.py               # NEW — incremental save/resume
│   │       └── verify_index.py               # NEW — sanity-checks an index
│   ├── requirements.txt
│   └── .env.example
├── models/                                    # ~4 GB — pre-downloaded from HuggingFace
│   ├── bge-large-en-v1.5/                    # 1.34 GB
│   └── bge-reranker-v2-m3/                   # 2.27 GB
└── docs/
    ├── RAG_BUILD_HANDOFF.md                   # this file
    ├── PHASE1_COMPLETE.md                     # context on what's already built
    └── known_quirks.md                        # gotchas Sanjay has hit
```

**Total bundle size:** ~70–85 GB.

**Why the models are shipped pre-downloaded:** HuggingFace download is gated and sometimes flaky. Bundle includes them already. You can delete after build if you want the disk back.

---

## 3. Decisions locked into this plan

These have been decided. Don't second-guess unless you find an actual bug.

| # | Decision | Rationale |
|---|---|---|
| D1 | Embedding model: `BAAI/bge-large-en-v1.5` (1024-dim, local copy in bundle) | Proven, medical-competent, 12 GB VRAM-friendly. A/B against `MedEmbed-large-v0.1` is post-launch only. |
| D2 | Reranker: `BAAI/bge-reranker-v2-m3` | Best open medical reranker; already on disk |
| D3 | Three separate indexes (`utd_v1`, `books_v1`, `guidelines_qbank_v1`); do NOT merge | Easier to debug, version, and reason about. Only merge if eval proves it helps. |
| D4 | Hybrid retrieval = BM25 + dense + RRF + cross-encoder rerank | Industry standard for medical RAG |
| D5 | UMLS enrichment is **deferred 2 months** (license pending). Build v1 without CUI tags. | Don't block v1 on a license that's coming |
| D6 | Image retrieval is **deferred to v1.2+** | Out of scope for this handoff |
| D7 | Token-aware chunking (not character-based as in original `build_books.py`) | Original script under-fills chunks (~100 tokens vs 512 budget). Patched version included. |
| D8 | Checkpointing every 5,000 chunks | A 6-hour build crashing at hour 5 is unacceptable without resume |
| D9 | Default device = `cuda` | We have a GPU, use it |
| D10 | Index format: FAISS `IndexFlatIP` for ≤300K vectors, `IndexHNSWFlat(M=32)` above | Auto-switch in patched script |

### What's deferred to v1.1+

After you return v1, Sanjay will run an enrichment pass himself when UMLS license arrives:

- **v1.1:** Add CUI tags to `metadata.parquet` (one pass over all chunks via scispacy + UMLS linker). Does **not** touch FAISS or BM25 — friend's work survives intact.
- **v1.2:** CLIP-embed thumbnails from `thumbs.db` and AMBOSS image dir. Separate image index.
- **v1.3:** Eval harness with 100+ hand-written clinical queries; recall@8 baseline.

You are responsible for v1 only. The rest is Sanjay's problem.

---

## 4. The three indexes — overview

### 4.1 Build order (smallest first)

| # | Index | Source | Estimated chunks | Build time | Status before you start |
|---|---|---|---|---|---|
| 1 | `utd_v1` | UpToDate FTS plain text | ~200K | ~5 hrs | Source data ready |
| 2 | `books_v1` | 50 medical PDFs | ~450K | ~10 hrs | Source data ready (PDFs in bundle) |
| 3 | `guidelines_qbank_v1` | Guidelines PDFs + UWorld + AMBOSS | ~80K | ~1.5 hrs | **GATED** — guideline PDFs not in bundle |

**Order rationale:** UTD first (medium size, simplest source). Books second (largest, longest, needs OCR fallback). Guidelines last (gated; if PDFs aren't ready when you finish books, just build the UWorld+AMBOSS portion and document the gap).

### 4.2 Output structure (every index)

```
data/faiss/<index_name>/
├── index.faiss              # FAISS vectors (1024-dim, normalized)
├── metadata.parquet         # chunk_id, doc_id, title, section, page, source
└── config.json              # build params, chunk count, model name, timestamp

data/bm25/<index_name>/
└── bm25.pkl                 # rank_bm25 object + chunk_id list (no full text — saves RAM)
```

Note: Sanjay's existing scripts put `bm25.pkl` inside the `faiss/` dir. The patched scripts move it to a parallel `bm25/` dir so each artifact is independently sized. Cleaner.

---

## 5. Day 0 — Setup (~2 hours, one-time)

### 5.1 Unpack the bundle

```powershell
# Pick your working drive — anywhere with 200 GB+ free
mkdir D:\MedOS_RAG
cd D:\MedOS_RAG
7z x medos_rag_handoff_v1.zip
```

After unpack, your tree should match Section 2.

### 5.2 Create Python virtual environment

```powershell
cd D:\MedOS_RAG\medos_app_backend
py -3.12 -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install --upgrade pip
```

If `Activate.ps1` fails with execution-policy errors:
```powershell
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
```

### 5.3 Install dependencies

```powershell
# Torch first — make sure CUDA wheel matches your CUDA toolkit
pip install torch==2.4.1 --index-url https://download.pytorch.org/whl/cu121

# Everything else
pip install -r requirements.txt
```

`requirements.txt` (already in bundle, contents for reference):
```
sentence-transformers==3.1.1
transformers==4.45.2
faiss-cpu==1.8.0
numpy==1.26.4
pandas==2.2.3
pyarrow==17.0.0
rank-bm25==0.2.2
nltk==3.9.1
pymupdf==1.24.11
pytesseract==0.3.13
Pillow==10.4.0
tqdm==4.66.5
orjson==3.10.7
python-dotenv==1.0.1
```

`faiss-cpu` is intentional — `faiss-gpu` Windows builds are unreliable and CPU FAISS is plenty fast at our scale.

### 5.4 Configure paths via `.env`

```powershell
copy .env.example .env
notepad .env
```

Set these values (adjust drive letters to match where you unpacked):
```
MEDOS_ROOT=D:\MedOS_RAG
LIBRARY_PATH=D:\MedOS_RAG\source_data\books
UTD_DB_PATH=D:\MedOS_RAG\source_data\uptodate
AMBOSS_DIR=D:\MedOS_RAG\source_data\amboss
STEP2_DB_PATH=D:\MedOS_RAG\source_data\uworld
MODELS_DIR=D:\MedOS_RAG\models
FAISS_DIR=D:\MedOS_RAG\output\faiss
BM25_DIR=D:\MedOS_RAG\output\bm25
EMBED_MODEL=D:\MedOS_RAG\models\bge-large-en-v1.5
RERANKER_MODEL=D:\MedOS_RAG\models\bge-reranker-v2-m3
```

The model names point at **local folders** so HuggingFace doesn't try to download. Verify they exist:
```powershell
dir D:\MedOS_RAG\models\bge-large-en-v1.5
# Should show config.json, model.safetensors (~1.34 GB), tokenizer files
```

### 5.5 Smoke test — confirm GPU + model load + embed one sentence

```powershell
python -c "from sentence_transformers import SentenceTransformer; m = SentenceTransformer(r'D:\MedOS_RAG\models\bge-large-en-v1.5', device='cuda'); v = m.encode(['acute myocardial infarction'], normalize_embeddings=True); print(v.shape, v.dtype, 'cuda OK')"
```

Expected output:
```
(1, 1024) float32 cuda OK
```

If you see `cpu` or a CUDA error: fix CUDA install before going further. Don't proceed with the heavy build until this works.

### 5.6 Pre-download NLTK data

```powershell
python -c "import nltk; nltk.download('punkt'); nltk.download('punkt_tab')"
```

### 5.7 Verify Tesseract is on PATH

```powershell
tesseract --version
```

Expected: prints version 5.x. If "not recognized" — add `C:\Program Files\Tesseract-OCR` to system PATH and reopen PowerShell.

You're done with setup. Disk used so far: ~80 GB (bundle) + ~6 GB (Python venv + torch).

---

## 6. Day 1 — UTD index (`utd_v1`, ~5 hours)

### 6.1 What it does

Reads UpToDate's plain-text FTS column from `fcontentsearch.db`, joins with `unidex.en.sqlite` for titles and `utdtoc.db` for category/specialty, chunks at 512 tokens with 64 overlap, embeds with `bge-large`, builds FAISS + BM25.

### 6.2 Pre-flight

Open `medos_app_backend/scripts/rag/build_utd.py` and check the top — it should reference paths from `config.py` only, no hardcoded `D:\` paths. (Patched version in bundle already does this.)

### 6.3 Run

```powershell
cd D:\MedOS_RAG\medos_app_backend
.\.venv\Scripts\Activate.ps1
python -m scripts.rag.build_utd --device cuda --batch 128
```

You'll see:
```
=== MedOS UTD index builder ===
Loading FTS database... 22,406 topics
Joining titles + TOC... 21,550 with titles, 21,318 with category
Chunking (512 tok, 64 overlap, sentence-aware)... 198,432 chunks
Embedding 198,432 chunks @ batch=128 on cuda...
  5000/198432 (2.5%)  ETA: 4h53m
  10000/198432 (5.0%)  [checkpoint saved]
  ...
Building FAISS IndexFlatIP (n=198432, dim=1024)...
Building BM25 (rank_bm25)...
Saved → output/faiss/utd_v1/  (198432 vectors)
Saved → output/bm25/utd_v1/   (198432 entries)
```

### 6.4 If it crashes

Just rerun the same command. The patched script reads `output/faiss/utd_v1/embed_checkpoint.json` and resumes from the last 5000-chunk multiple. You lose at most ~40 seconds of work.

### 6.5 Verify

```powershell
python -m scripts.helpers.verify_index --index utd_v1
```

This script:
- Checks all four files exist (`index.faiss`, `metadata.parquet`, `config.json`, `bm25.pkl`).
- Asserts vector count matches metadata row count.
- Runs 5 canned queries and prints top-3 hits per query.

Canned queries:
1. "treatment of hypothyroidism"
2. "diabetic ketoacidosis management"
3. "antibiotics for community-acquired pneumonia"
4. "stages of pressure ulcer"
5. "acute kidney injury workup"

If top-3 for each look topically relevant (titles mentioning the right disease/topic), you pass. Eyeball check; trust your medical-domain intuition.

If results look obviously wrong (e.g., query 1 returns thyroid-unrelated chunks), stop and post the output to Sanjay before continuing.

---

## 7. Day 2 — Books index (`books_v1`, ~10 hours)

### 7.1 What it does

Walks `source_data/books/`, opens every PDF with PyMuPDF, extracts text per page, OCR-fallbacks pages with <60 chars (rare for text-PDFs but covers the few scanned pages in some books), token-aware chunks at 512/64, embeds + indexes.

### 7.2 Time-saver: do a 1-book dry run first

Before the 10-hour build, prove the script works on one book. Pick a smallish one (~500 pages):

```powershell
python -m scripts.rag.build_books `
    --device cuda --batch 128 `
    --library "D:\MedOS_RAG\source_data\books\Harrison's_22e" `
    --out "D:\MedOS_RAG\output\faiss\test_books"
```

Should finish in ~10 minutes. Open `output/faiss/test_books/config.json` — confirm `total_chunks` is reasonable (~5000–10000 for one large book) and that `dim=1024`. Then delete the `test_books` folder.

If the dry run fails, **don't kick off the 10-hour build** — fix it first.

### 7.3 Run the full build

```powershell
python -m scripts.rag.build_books --device cuda --batch 128
```

Expect ~10 hours. The patched script:
- Pre-counts pages first so the ETA is accurate.
- Checkpoints every 5K chunks.
- Logs OCR usage per book (you'll see e.g. "12 pages OCR'd in Atlas of Pathology" — fine).
- Skips PDFs that fail to open and logs them at the end.

### 7.4 Watching it run

You don't need to babysit, but a healthy run looks like:

```
[1/50] Harrison's_22e/Harrisons_Principles_22e.pdf  4203 pages
   Extracting…  4203/4203   (12 OCR fallbacks)
[2/50] Nelson_Pediatrics_22e.pdf  3892 pages
   Extracting…  3892/3892   (0 OCR fallbacks)
...
Total: 451,238 chunks across 50 books
Embedding chunk 5000/451238 (1.1%)  GPU 78°C  ETA: 9h 47m
[checkpoint saved at 5000]
...
```

Reasonable GPU temps for RTX 5070 under sustained load: 70–82°C. If you're hitting 90°C, your case airflow is suspect — pause the build, fix airflow.

### 7.5 If a book fails

Common failures:
- **Encrypted PDF** (some PDFs have a "owner password" even if no user password): the script logs the file and skips. Fine.
- **Corrupt PDF**: same.
- **PyMuPDF version mismatch**: fixed by `pip install --upgrade pymupdf`.
- **Out of memory on a 5000-page book during single-doc load**: the script processes page-by-page so this is rare. If it happens, drop batch to 64.

At the end you'll get a summary:
```
Built books_v1: 451,238 chunks from 47 of 50 PDFs
Failed: 
  - source_data/books/SomeOldBook.pdf (encrypted)
  - source_data/books/CorruptScan.pdf (PyMuPDF: bad EOF)
  - source_data/books/Foreign_Language.pdf (low text density: skipped)
```

Three or fewer failures is acceptable. Send the failure list back with the artifacts.

### 7.6 Verify

```powershell
python -m scripts.helpers.verify_index --index books_v1
```

Canned queries for books:
1. "mechanism of ACE inhibitor cough"
2. "stages of mitosis"
3. "differential diagnosis of acute abdominal pain"
4. "Wolff-Parkinson-White ECG findings"
5. "neonatal jaundice management"

Same eyeball check as UTD.

---

## 8. Day 3 — Guidelines + QBank index (`guidelines_qbank_v1`, ~1.5 hours)

### 8.1 The gating problem

Sanjay does **not yet have** the guideline PDFs collected. UWorld and AMBOSS sources are ready.

You have **two ways forward**:

**Option (a)** — Sanjay sends guideline PDFs in a follow-up package. You build the full index when they arrive.

**Option (b)** — Build now from UWorld + AMBOSS only. Sanjay rebuilds with guidelines later himself.

**Default to (b).** Don't wait. Sanjay will figure out the guideline source list and run the rebuild on his own machine when ready (he'll have the patched script you return).

### 8.2 Run

```powershell
python -m scripts.rag.build_guidelines --device cuda --batch 128 --skip-guidelines
```

The `--skip-guidelines` flag tells the script to ingest only UWorld + AMBOSS. Expected output:
```
=== Guidelines + QBank index builder ===
SKIPPED: guidelines (no PDFs found / --skip-guidelines)
Loading UWorld STEP2 explanations... 6,832 questions
Loading AMBOSS articles... 6,953 articles
Total: 41,800 chunks (vs 80,000 with guidelines)
Embedding...
Saved → output/faiss/guidelines_qbank_v1/
```

### 8.3 Chunking note

This index uses **384/48** (size/overlap) instead of 512/64. Guidelines and Q-bank explanations are denser; smaller chunks → better top-k precision for "what does AHA recommend for ..." queries. The script handles this automatically.

### 8.4 Verify

```powershell
python -m scripts.helpers.verify_index --index guidelines_qbank_v1
```

Canned queries:
1. "anticoagulation in atrial fibrillation"
2. "sepsis early management"
3. "USMLE: ACL injury sign"
4. "AMBOSS: stable angina workup"
5. "DKA insulin protocol"

---

## 9. Patched scripts — what changed and why

You'll find the originals in `medos_app_backend/scripts/rag/_originals/` for reference. The active scripts are the patched versions. Three changes per script:

### 9.1 Token-aware chunking

**Old (broken):** `RecursiveCharacterTextSplitter(chunk_size=512, chunk_overlap=64, length_function=len)` — splits at 512 *characters*, which tokenizes to ~100–130 tokens. Wastes 75% of the embedder's 512-token capacity.

**New:** `helpers/token_chunker.py` uses `bge-large`'s own tokenizer, splits at 512 *tokens*, sentence-boundary aware, with proper prefix preservation:
```python
prefix = f"{title} — {section}\n\n"
# chunk = prefix + sentence-packed body
```

Result: chunks are ~4× richer, retrieval quality goes up materially.

### 9.2 Checkpointing

**Old (broken):** in-memory `vecs.append(v)` then `np.vstack` at the end. Crash → lose everything.

**New:** `helpers/checkpointer.py` writes partial `vecs.npy` + `chunk_ids.npy` + `embed_checkpoint.json` every 5K chunks. Crash → resume on rerun.

### 9.3 GPU default + auto-HNSW

**Old:** `--device cpu` default; `IndexFlatIP` always.

**New:** `--device cuda` default; auto-switches to `IndexHNSWFlat(M=32, efConstruction=200)` when `n > 300_000`. Books index will be HNSW; UTD and guidelines+QBank stay Flat.

### 9.4 Run patched scripts identically to originals

Same CLI as before; everything's a drop-in. Just call `python -m scripts.rag.build_<corpus> --device cuda --batch 128`.

---

## 10. What to send back to Sanjay

When all three indexes verify cleanly, package this and ship back:

```
medos_rag_built_v1.zip
└── output/
    ├── faiss/
    │   ├── utd_v1/
    │   │   ├── index.faiss
    │   │   ├── metadata.parquet
    │   │   └── config.json
    │   ├── books_v1/
    │   │   ├── index.faiss
    │   │   ├── metadata.parquet
    │   │   └── config.json
    │   └── guidelines_qbank_v1/
    │       └── ... (same)
    ├── bm25/
    │   ├── utd_v1/bm25.pkl
    │   ├── books_v1/bm25.pkl
    │   └── guidelines_qbank_v1/bm25.pkl
    └── build_logs/
        ├── utd_v1.log              # full stdout from the build
        ├── books_v1.log
        ├── guidelines_qbank_v1.log
        └── failures.txt            # any PDFs that failed
```

**Estimated return size:** 12–15 GB.

Plus a short `BUILD_NOTES.md` you write covering:
- Total clock time per index
- Final chunk counts per index
- Any deviations from this plan
- Any surprises or recommendations

---

## 11. Troubleshooting cheatsheet

| Symptom | Likely cause | Fix |
|---|---|---|
| `CUDA out of memory` | Batch too large | Drop `--batch 128` to `--batch 64` then `--batch 32` |
| `RuntimeError: CUDA error: device-side assert triggered` | Stale CUDA context | Restart Python; if persists, reboot |
| `No module named 'pytesseract'` | Tesseract Python wrapper missing | `pip install pytesseract` |
| `TesseractNotFoundError` | Tesseract binary not on PATH | Add `C:\Program Files\Tesseract-OCR` to PATH |
| PDF extracts all garbage / empty | Corrupt or encrypted PDF | Script logs and skips; fine |
| Embedding speed crashes from 100/s to 5/s | Thermal throttling | Check GPU temps; improve airflow; rerun |
| `numpy.core._exceptions._ArrayMemoryError` | Trying to vstack 450K × 1024 in one go | Patched script flushes incrementally; if you see this, you're running the un-patched version |
| Verify queries return nonsense | Wrong model loaded / corrupted index | Delete output dir, rerun build |
| Build seems stuck at "Loading FTS database" >5 min | SQLite vacuum needed | `sqlite3 fcontentsearch.db "VACUUM;"` then rerun |

---

## 12. Sanity-check timeline

If everything goes smoothly:

| Day | Hours hands-on | Hours unattended (GPU) |
|---|---|---|
| Day 0 (setup) | 2 | 0 |
| Day 1 (UTD) | 0.5 | 5 |
| Day 2 (Books) | 0.5 | 10 |
| Day 3 (Guidelines+QBank) | 0.5 | 1.5 |
| Day 4 (verify + package) | 1 | 0 |
| **Total** | **4.5 hours** | **16.5 hours** |

If you hit setup/troubleshooting issues: add 2–6 hours.

---

## 13. Out of scope for this handoff

Do **not** do these — they're for Sanjay to do later:

1. UMLS / scispacy entity tagging (license pending; v1.1 enrichment pass).
2. Image retrieval / CLIP-embedding thumbnails (v1.2).
3. Eval harness with hand-written queries (v1.3).
4. Wiring `/chat` endpoint to use the new indexes (Sanjay's app integration).
5. Frontend changes.
6. Reranker performance tuning / ONNX quantization.
7. Building the unified `unified_v1` merged index (only if eval shows it's better).

If you spot something tempting, write it in `BUILD_NOTES.md` and move on.

---

## 14. Communication

- **For build progress / questions / blockers:** message Sanjay directly. Don't wait until end-of-day for a 5-minute question.
- **For decisions outside D1–D10 above:** ask. Don't decide silently.
- **For minor decisions (batch size, retry counts, where to put a temp file):** decide and document in `BUILD_NOTES.md`.

---

## 15. Definition of done

You're done when **all** of these are true:

- [ ] `output/faiss/utd_v1/` has `index.faiss`, `metadata.parquet`, `config.json`.
- [ ] `output/bm25/utd_v1/bm25.pkl` exists.
- [ ] `output/faiss/books_v1/` has `index.faiss`, `metadata.parquet`, `config.json`.
- [ ] `output/bm25/books_v1/bm25.pkl` exists.
- [ ] `output/faiss/guidelines_qbank_v1/` has `index.faiss`, `metadata.parquet`, `config.json`.
- [ ] `output/bm25/guidelines_qbank_v1/bm25.pkl` exists.
- [ ] `verify_index.py` passes for all three indexes (canned queries return relevant top-3).
- [ ] All three `config.json` files show `model: ".../bge-large-en-v1.5"` and `dim: 1024`.
- [ ] Build logs (full stdout) saved per index in `output/build_logs/`.
- [ ] `BUILD_NOTES.md` written with timing, chunk counts, deviations.
- [ ] Failed-PDFs list in `output/build_logs/failures.txt` (even if empty).
- [ ] Everything zipped into `medos_rag_built_v1.zip`.

When done, ship the zip back. That's it. Thanks for the help.

---

## Appendix A — File paths reference

```
# Friend's machine
D:\MedOS_RAG\                            # working root
├── source_data\                         # Sanjay's data dump (read-only)
│   ├── uptodate\
│   ├── amboss\
│   ├── uworld\
│   └── books\
├── medos_app_backend\                   # the code slice
│   ├── .venv\                           # Python virtualenv
│   ├── .env                             # paths config
│   ├── config.py
│   ├── scripts\rag\
│   │   ├── build_utd.py                 # patched
│   │   ├── build_books.py               # patched
│   │   └── build_guidelines.py          # patched
│   ├── scripts\helpers\
│   │   ├── token_chunker.py
│   │   ├── checkpointer.py
│   │   └── verify_index.py
│   └── requirements.txt
├── models\
│   ├── bge-large-en-v1.5\
│   └── bge-reranker-v2-m3\
└── output\                              # what you're producing
    ├── faiss\
    └── bm25\
```

## Appendix B — `.env.example` template

```
# Path overrides — adjust drive letters to match your unpacked location
MEDOS_ROOT=D:\MedOS_RAG
LIBRARY_PATH=D:\MedOS_RAG\source_data\books
UTD_DB_PATH=D:\MedOS_RAG\source_data\uptodate
AMBOSS_DIR=D:\MedOS_RAG\source_data\amboss
STEP2_DB_PATH=D:\MedOS_RAG\source_data\uworld
MODELS_DIR=D:\MedOS_RAG\models
FAISS_DIR=D:\MedOS_RAG\output\faiss
BM25_DIR=D:\MedOS_RAG\output\bm25

# Models — point at LOCAL folders so HF doesn't try to download
EMBED_MODEL=D:\MedOS_RAG\models\bge-large-en-v1.5
RERANKER_MODEL=D:\MedOS_RAG\models\bge-reranker-v2-m3

# Backend port (irrelevant for friend, kept for completeness)
BACKEND_PORT=8002

# API keys — NOT NEEDED for the build, leave blank
NVIDIA_API_KEY=
GEMINI_API_KEY=
```

## Appendix C — Sanjay's side (what happens after return)

For your awareness, not for you to do:

1. Sanjay copies your `output/` into `D:\MedOS\data\faiss\` and `D:\MedOS\data\bm25\`.
2. Restarts MedOS backend; `GET /health` reports the three indexes loaded.
3. Wires `/chat` endpoint to do hybrid retrieval (BM25 + FAISS + RRF + cross-encoder rerank).
4. Tests `/chat` end-to-end with frontend.
5. **Two months later**, when UMLS license arrives:
   - Runs an enrichment script that tags each chunk in `metadata.parquet` with UMLS CUIs.
   - FAISS and BM25 untouched. Friend's work persists.
6. Image retrieval (v1.2) is a separate parallel build Sanjay does himself.

---

**End of handoff.** The plan is self-contained; you should not need to message Sanjay for anything other than blockers. Good luck.
