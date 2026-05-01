# Transfer Guide

Use this when moving MedOS to another Windows computer.

## Short Answer

Download the GitHub repo, then copy these machine-local items from the old computer:

- `data\`
- `models\`
- `app\backend\.env`

Do not copy these:

- `.git\`
- `.idea\`, `.claude\`
- `.venv\`
- `app\node_modules\`
- `app\.next\`
- `*.log`, `*.pid`, `*.err`
- browser check/profile folders such as `.chrome-qbank-check*` and `.edge-qbank-*`

## New Computer Steps

```powershell
git clone https://github.com/sarangdoctor/Living-Book.git MedOS
cd MedOS
powershell -ExecutionPolicy Bypass -File .\SETUP_NEW_PC.ps1
```

Then restore the local data — pick **one** method below.

### Option A: LAN Wi-Fi Transfer (recommended)

Both computers must be on the same Wi-Fi or Ethernet network.

**Old computer** — start the server:

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_SERVE.ps1
```

It prints your LAN IP (e.g. `192.168.1.42`). Leave it running.

**New computer** — pull everything:

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_PULL.ps1 -From 192.168.1.42
```

This downloads `data\`, `models\`, and `app\backend\.env` with progress bars.
Interrupted? Just re-run — it resumes where it left off and skips completed files.

When finished, press Ctrl+C on the old computer to stop the server.

### Option B: USB / External Drive

- Copy old `data\` and `models\` into the new repo root.
- Or keep the large source folders elsewhere and run:

```powershell
powershell -ExecutionPolicy Bypass -File .\SETUP_DATA.ps1 -SourceRoot "F:\iMedicalDoctor\files" -BooksSource "F:\books\MED"
```

Finally restore or edit:

```text
app\backend\.env
```

Then launch:

```powershell
.\START.bat
```

## Expected Data Layout

The backend defaults to these paths relative to the repo root:

```text
data\uptodate
data\amboss
data\uworld
data\books
data\Lexi
data\faiss
data\bm25
data\anatomy
data\ao
models
```

If your folders live somewhere else, set overrides in `app\backend\.env`.
