# Windows desktop development

Use this guide for a fresh Windows x64 checkout of the Windows collaboration branch. The dependency and runtime instructions were checked against `06674a9c9dfa7d7be50c15d9b2528350f7deafd5`. Record the exact commit you build and use the base agreed for your issue when starting a contribution. [Windows baseline PR #3](https://github.com/sarangdoctor/Living-Book/pull/3), [contributor workflow](../CONTRIBUTING.md#3-pick-a-base-and-create-the-task-branch)

## Get the source and build

Install Git, Node.js 22 x64 with npm, and CPython 3.12 x64 with the Python launcher. The release runtime records the exact Node and Python builds. Run these PowerShell commands from a new source directory's parent. On Sanjay’s workstation, use `F:\MedOS-ReleaseWork` for the checkout. [Pinned runtime inputs](https://github.com/sarangdoctor/Living-Book/blob/06674a9c9dfa7d7be50c15d9b2528350f7deafd5/tools/release/runtime-lock.json)

```powershell
git clone --branch codex/windows-collaboration https://github.com/sarangdoctor/Living-Book.git Living-Book-Windows
Set-Location Living-Book-Windows
git rev-parse HEAD
node --version
npm.cmd --version
py -3.12 --version

py -3.12 -m venv .venv
& .\.venv\Scripts\python.exe -m pip install -r .\app\backend\requirements-core.txt

Push-Location .\app
npm.cmd ci
npm.cmd run build
Pop-Location
```

The core Python requirements cover ordinary backend work. For the pinned Windows wheel set, replace the core install command with `& .\.venv\Scripts\python.exe -m pip install --require-hashes --only-binary=:all: -r .\app\backend\requirements-lock\windows-x64-py312.txt`. The full `requirements.txt` adds the optional AI stack. AI chat work also requires compatible model dependencies and its own authorized credentials or test fixtures. [Frontend lockfile](https://github.com/sarangdoctor/Living-Book/blob/06674a9c9dfa7d7be50c15d9b2528350f7deafd5/app/package-lock.json), [native backend dependencies](https://github.com/sarangdoctor/Living-Book/blob/06674a9c9dfa7d7be50c15d9b2528350f7deafd5/docs/NATIVE-BACKEND-DEPENDENCIES.md)

## Run a loopback smoke test in a lab

Use a disposable Windows VM or separate test host with a clean Windows and browser profile. Start with an empty `data\` under the checkout or add synthetic fixtures. Keep installed data, Anki state, credentials, inherited path overrides and all live `.env` files out of the lab. The stock dev frontend proxies API requests to `127.0.0.1:8002`. Check that ports 8002 and 3000 are free on the lab host. Some launch or stop scripts terminate existing listeners on these ports, so keep those scripts off a shared host. [Lab safety](../CONTRIBUTING.md#4-use-the-lab-environment), [Next.js dev routing](https://github.com/sarangdoctor/Living-Book/blob/06674a9c9dfa7d7be50c15d9b2528350f7deafd5/app/next.config.ts)

In one PowerShell window, start the backend from the checkout root. These settings point Anki to the lab and disable torrent auto-start and reference warm-up for the smoke test.

```powershell
$env:MEDOS_ROOT = (Get-Location).Path
$env:ANKI_COLLECTION = Join-Path $env:MEDOS_ROOT 'data\anki\collection.anki2'
$env:ANKI_MEDIA_DIR = Join-Path $env:MEDOS_ROOT 'data\anki\collection.media'
$env:BACKEND_PORT = '8002'
$env:ALLOWED_ORIGINS = 'http://127.0.0.1:3000'
$env:MEDOS_SKIP_REFERENCE_WARMUP = '1'
New-Item -ItemType Directory -Path .\data -Force | Out-Null
if (Test-Path -LiteralPath .\data\torrent_state.json) {
    throw 'Use a fresh lab data directory for this smoke test.'
}
'{"auto_seed_on_start":false}' | Set-Content -LiteralPath .\data\torrent_state.json -Encoding Ascii
& .\.venv\Scripts\python.exe -m uvicorn main:app --app-dir .\app\backend --host 127.0.0.1 --port 8002 --no-proxy-headers
```

In a second window, start Next.js in dev mode from the checkout root.

```powershell
Set-Location .\app
npm.cmd run dev -- --hostname 127.0.0.1 --port 3000
```

In a third window, check the direct and proxied health endpoints. Both should return `ok`. Open `http://127.0.0.1:3000` in the lab browser. Missing content and empty search results are expected in an empty lab. Press Ctrl+C in each server window when finished. [Backend configuration example](https://github.com/sarangdoctor/Living-Book/blob/06674a9c9dfa7d7be50c15d9b2528350f7deafd5/app/backend/.env.example)

```powershell
(Invoke-RestMethod 'http://127.0.0.1:8002/health').status
(Invoke-RestMethod 'http://127.0.0.1:3000/api/health').status
```

## Run focused checks

From the checkout root, run the checks that match your change. These examples cover frontend state and status behavior, the PDF QBank parser, and Setup Center manifests using synthetic inputs.

```powershell
node --test app/tests/status-bar-lan-url.test.cjs app/tests/qbank-workspace-state.test.mjs
& .\.venv\Scripts\python.exe -B -m unittest tests.setup_center.test_manifest

Push-Location .\app\backend
& ..\..\.venv\Scripts\python.exe -B -m unittest discover -s tests -p test_pdf_qbank_parser.py
Pop-Location
```

For a frontend change, repeat `npm.cmd run build` from `app\` and record the tested commit and results in the pull request. [Verification guide](MAINTAINER.md)
