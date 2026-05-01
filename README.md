# MedOS

MedOS is a local Windows app with a Next.js frontend and FastAPI backend.

## Same-Wi-Fi Transfer

For the easiest new-PC setup, create a normal Windows installer on the old PC:

```powershell
.\BUILD_MEDOS_INSTALLER.cmd
```

Then copy `dist\MedOS_Setup.exe` to the new PC and double-click it. The setup
wizard installs/verifies Python and Node.js, builds MedOS, creates shortcuts,
opens firewall ports, starts the app, and shows exactly which step failed if
something is missing. This builder does not use IExpress or MakeCAB.

On the old computer:

```powershell
powershell -ExecutionPolicy Bypass -File .\TRANSFER_SERVE.ps1
```

On the new computer, create an empty `MedOS` folder, open PowerShell inside it,
and run the command printed by the old computer. After transfer:

```powershell
.\INSTALL_NEW_PC.cmd
```

The LAN transfer copies the app, `data\` databases, `models\`, and
`app\backend\.env`. It skips `.venv`, `node_modules`, `.next`, logs, browser
profiles, and rebuildable backend caches. Books are skipped by default; add
them later under `data\books` or update `LIBRARY_PATH`.

See `TRANSFER.md` for details and the `-IncludeBooks` option.

## Fresh Computer Setup From GitHub

1. Install Git, Node.js LTS, and Python 3.11 or newer.
2. Clone the repo:

```powershell
git clone https://github.com/sarangdoctor/Living-Book.git MedOS
cd MedOS
```

3. Run the setup script:

```powershell
powershell -ExecutionPolicy Bypass -File .\SETUP_NEW_PC.ps1
```

4. Copy the private/offline data folders from the old computer, or link them:

```powershell
powershell -ExecutionPolicy Bypass -File .\SETUP_DATA.ps1
```

5. Edit `app\backend\.env` for API keys or custom data paths.
6. Launch:

```powershell
.\START.bat
```

Use `START_DEV.bat` for hot-reload development and `STOP.bat` to shut down.

## What Comes From GitHub

These are the important repo-managed folders and files:

- `app\` - frontend, backend, public assets, scripts, package files.
- `docs\` - project notes and handoff docs.
- `START.bat`, `START_DEV.bat`, `STOP.bat`, `launch.vbs`, `launch_dev.vbs` - Windows launchers.
- `SETUP_NEW_PC.ps1` - installs local dependencies after cloning.
- `SETUP_DATA.ps1` - creates expected data folders or junctions.
- `medos.ico` - app icon.

## What Does Not Come From GitHub

These are machine-local and must be recreated, rebuilt, or copied separately:

- `data\` - large licensed/offline medical content and generated indexes.
- `models\` - local embedding/reranker/model files.
- `app\backend\.env` - local secrets and path overrides.
- `.venv\` - Python virtual environment, recreated by `SETUP_NEW_PC.ps1`.
- `app\node_modules\` - Node packages, recreated by `npm install`.
- `app\.next\` - production build output, recreated by `npm run build`.
- Logs, PID files, IDE folders, browser profiles, and test output.

## Transfer Checklist

On the old computer, copy these if you want the same offline functionality:

- `data\`
- `models\`
- `app\backend\.env`

On the new computer:

1. Clone the GitHub repo.
2. Run `.\SETUP_NEW_PC.ps1`.
3. Put copied `data\` and `models\` at the repo root, or run `.\SETUP_DATA.ps1` with source paths.
4. Put `.env` back at `app\backend\.env`.
5. Run `START.bat`.
