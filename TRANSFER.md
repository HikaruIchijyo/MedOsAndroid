# Transfer Guide

Use this when moving MedOS to another Windows computer on the same Wi-Fi/LAN.

## Short Answer

Use the LAN transfer scripts from the old computer. They copy the portable app
payload and local offline data while skipping generated dependencies and junk:

- app source, setup scripts, and public assets
- `data\` databases and indexes
- `models\`
- `app\backend\.env`

Books are excluded by default because they are large and you said they will be
handled another way. Put them later in `data\books` or update `LIBRARY_PATH`.

The transfer intentionally skips these:

- `.git\`
- `.idea\`, `.claude\`
- `.venv\`
- `app\node_modules\`
- `app\.next\`
- `app\backend\*.sqlite3` rebuildable caches
- `*.log`, `*.pid`, `*.err`
- browser check/profile folders such as `.chrome-qbank-check*` and `.edge-qbank-*`

## Easiest Installer EXE

On the old computer, build a normal Windows-style setup EXE:

```powershell
.\BUILD_MEDOS_INSTALLER.cmd
```

This creates:

```text
dist\MedOS_Setup.exe
```

The builder uses a local MedOS bootstrapper, not IExpress/MakeCAB.

Copy `MedOS_Setup.exe` to the new PC and double-click it. The wizard shows each
step visually: folder inspection, Python check/install, Node.js check/install,
Python packages, Node packages, build, desktop shortcuts, firewall, start, and
health checks.

The EXE contains the MedOS code and installer workarounds. It does not contain
large private data, books, models, `.venv`, `node_modules`, or `.next`. Put data
in `C:\MedOS\data` by LAN transfer, USB, or the Books page folder rebuild.

## New Computer Steps

## LAN Wi-Fi Transfer

Both computers must be on the same Wi-Fi or Ethernet network.

**Old computer** - start the server:

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_SERVE.ps1
```

It prints your LAN IP and the exact command to run on the new computer. Leave it running.

**New computer** - create an empty `MedOS` folder, open PowerShell inside it,
then run the command printed by the old computer. It looks like this:

```powershell
Invoke-WebRequest -Uri http://192.168.1.42:9876/TRANSFER_PULL.ps1 -OutFile TRANSFER_PULL.ps1
powershell -ExecutionPolicy Bypass -File .\TRANSFER_PULL.ps1 -From 192.168.1.42
```

This downloads the app payload, `data\` except books, `models\`, and
`app\backend\.env` with progress bars. It skips completed files, resumes
partial downloads, verifies final file sizes, and rewrites local `.env` paths
for the new folder.

Interrupted? Just re-run - it resumes where it left off and skips completed files.

When finished, press Ctrl+C on the old computer to stop the server.

On the new computer, install dependencies, create desktop shortcuts, and launch:

```powershell
.\INSTALL_NEW_PC.cmd
```

`INSTALL_NEW_PC.cmd` installs or verifies Python and Node.js, builds the app,
creates desktop shortcuts for MedOS, MedOS Stop, and MedOS Dev, opens the local
firewall ports when run as administrator, and starts the app.

If you really want to include books in the LAN transfer, start the old computer
with:

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_SERVE.ps1 -IncludeBooks
```

## GitHub + Data Only

If you already cloned the GitHub repo on the new computer:

```powershell
git clone https://github.com/sarangdoctor/Living-Book.git MedOS
cd MedOS
powershell -ExecutionPolicy Bypass -File .\SETUP_NEW_PC.ps1
```

Then run the same LAN pull command from inside that clone.

## USB / External Drive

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
