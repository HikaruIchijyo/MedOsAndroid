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

Then restore the local data:

- Preferred simple layout: copy old `data\` and `models\` into the new repo root.
- External-drive layout: keep the large source folders elsewhere and run:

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
