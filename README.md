# MedOS

MedOS is a local Windows app — Next.js frontend + FastAPI backend — for offline medical reference.

---

## Android development

The native Android project lives in [`phone/`](phone/). See the [Android contribution guide](phone/CONTRIBUTING.md) for team roles, setup, and the issue-to-pull-request workflow.

## Quickstart: SSD / Copy-Paste Transfer

**This is the primary way to move MedOS to a new PC.**

1. Copy the entire MedOS folder to a USB drive or SSD (the folder containing `START.bat`).
2. On the new PC, paste it anywhere — `C:\MedOS`, `D:\MedOS`, `E:\SomeFolder\MedOS`, wherever.
3. Double-click **`INSTALL_NEW_PC.cmd`** inside that folder.

If you use Anki, run this once on the old PC before copying the folder:

```powershell
.\PACK_ANKI.ps1
```

That copies your Anki profile into `data\anki\collection.anki2` and
`data\anki\collection.media\`, so the cards travel with the MedOS folder.

The installer handles everything automatically:

- Installs Python and Node.js if missing (via winget — needs internet once)
- Detects whether the copied `.venv` is usable on this machine; recreates it if not
- Reinstalls Python packages (`pip install -r requirements.txt`)
- Rebuilds the frontend (`npm install` + `npm run build`)
- Rewrites all paths in `app\backend\.env` for the new location
- Creates **MedOS**, **MedOS Stop**, and **MedOS Dev** desktop shortcuts
- Opens firewall ports 3000 and 8002
- Starts MedOS and opens the browser

> **Data travels with the folder.** `data\`, `models\`, and `app\backend\.env` live inside the folder you copied, so they land on the new PC automatically. The app works at whatever drive/path you paste it.

---

## Same-LAN Transfer (Wi-Fi / Ethernet)

Use this when the data is large and both computers are on the same network.

**Old computer — start the server:**

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_SERVE.ps1
```

It prints the exact command to run on the new computer. Leave it running.

**New computer — pull data then install:**

```powershell
# Command printed by the old computer, e.g.:
powershell -ExecutionPolicy Bypass -File .\TRANSFER_PULL.ps1 -From 192.168.1.42

# Then install:
.\INSTALL_NEW_PC.cmd
```

See [TRANSFER.md](TRANSFER.md) for details and the `-IncludeBooks` option.

---

## Build a Setup EXE (code-only, data separately)

Builds a self-contained Windows installer that includes the app code but not data:

```powershell
.\BUILD_MEDOS_INSTALLER.cmd
```

Copy `dist\MedOS_Setup.exe` to the new PC and double-click it. The setup opens
in the default browser, shows each install step, writes a full log, and handles
Python, Node.js, build, shortcuts, firewall, and first launch. Add `data\` and
`models\` separately afterward.

---

## GitHub Clone Flow

For a fresh clone without any existing data:

```powershell
git clone https://github.com/sarangdoctor/Living-Book.git MedOS
cd MedOS
powershell -ExecutionPolicy Bypass -File .\SETUP_NEW_PC.ps1
```

Then copy or link data:

```powershell
powershell -ExecutionPolicy Bypass -File .\SETUP_DATA.ps1 -SourceRoot "F:\data\files" -BooksSource "F:\books\MED"
```

Edit `app\backend\.env` for API keys, then launch:

```powershell
.\START.bat
```

---

## Daily Use

- **Start (production):** `START.bat` or the MedOS desktop shortcut
- **Start (dev / hot-reload):** `START_DEV.bat`
- **Stop:** `STOP.bat` or the MedOS Stop shortcut
- **Backend logs:** `app\backend.log` / `app\backend.err`
- **Frontend logs:** `app\frontend.log` / `app\frontend.err`
- **Open app:** <http://127.0.0.1:3000>

---

## Project Structure

See [PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md) for a full map of routes, components, and data layout.

---

## What the Folder Contains

**Tracked by git (always present):**

- `app\` — Next.js frontend + FastAPI backend
- `START.bat`, `START_DEV.bat`, `STOP.bat`, `launch.vbs`, `launch_dev.vbs` — launchers
- `INSTALL_NEW_PC.cmd` / `.ps1` — post-transfer one-click installer
- `PACK_ANKI.ps1` — copies your local Anki collection into `data\anki\` before transfer
- `SETUP_NEW_PC.ps1` — dependency setup after GitHub clone
- `SETUP_DATA.ps1` — data folder / junction setup
- `TRANSFER_SERVE.ps1`, `TRANSFER_PULL.ps1`, `transfer_server.py` — LAN transfer
- `BUILD_MEDOS_INSTALLER.cmd`, `installer\` — installer builder
- `medos.ico` — app icon

**Machine-local, not in git — copied or rebuilt per machine:**

- `data\` — licensed/offline medical content and generated indexes
- `models\` — embedding/reranker model files
- `app\backend\.env` — secrets and path overrides (auto-normalized by installer)
- `.venv\` — Python virtualenv (recreated by installer when copied from a different machine)
- `app\node_modules\` — Node packages (reinstalled by installer)
- `app\.next\` — production build output (rebuilt by installer)
