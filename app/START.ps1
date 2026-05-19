#Requires -Version 5
<#
.SYNOPSIS
    MedOS launcher – starts backend, frontend, and a live status page in the browser.
    All processes run hidden (no terminal windows).
    Logs: app\backend.log / backend.err, app\frontend.log / frontend.err
    Stop: run STOP.bat from the MedOS root.
.EXAMPLE
    .\START.ps1
    .\START.ps1 -BackendOnly
    .\START.ps1 -FrontendOnly
    .\START.ps1 -NoBrowser
#>
param(
    [switch]$BackendOnly,
    [switch]$FrontendOnly,
    [switch]$NoBrowser
)

$APP_DIR      = $PSScriptRoot
$BACKEND_DIR  = Join-Path $APP_DIR "backend"
$ROOT_DIR     = Split-Path $APP_DIR -Parent

# Prefer bundled runtimes in tools/ (portable mode) over system Python/Node.
$BUNDLED_PY   = Join-Path $ROOT_DIR "tools\python\python.exe"
$BUNDLED_NODE = Join-Path $ROOT_DIR "tools\node"
$VENV_PYTHON  = Join-Path $ROOT_DIR ".venv\Scripts\python.exe"
if (Test-Path $BUNDLED_PY)         { $PYTHON_EXE = $BUNDLED_PY }
elseif (Test-Path $VENV_PYTHON)    { $PYTHON_EXE = $VENV_PYTHON }
else                               { $PYTHON_EXE = "python" }
if (Test-Path (Join-Path $BUNDLED_NODE "node.exe")) {
    $env:PATH = "$BUNDLED_NODE;$env:PATH"
}
$BACKEND_LOG  = Join-Path $APP_DIR "backend.log"
$BACKEND_ERR  = Join-Path $APP_DIR "backend.err"
$BACKEND_PID  = Join-Path $APP_DIR "backend.pid"
$FRONTEND_LOG = Join-Path $APP_DIR "frontend.log"
$FRONTEND_ERR = Join-Path $APP_DIR "frontend.err"
$FRONTEND_PID = Join-Path $APP_DIR "frontend.pid"
$STATUS_PID   = Join-Path $APP_DIR "status.pid"
$STATUS_PORT  = 4321

# ── Detect LAN IP (Wi-Fi preferred, then Ethernet) ────────────────────────
$lanIP = (Get-NetIPAddress -AddressFamily IPv4 |
    Where-Object {
        $_.InterfaceAlias -notmatch 'Loopback|WSL|vEthernet|Bluetooth' -and
        $_.IPAddress -notlike '169.*' -and $_.IPAddress -ne '127.0.0.1'
    } |
    Sort-Object { switch -Wildcard ($_.InterfaceAlias) { 'Wi-Fi*' { 0 } 'Ethernet*' { 1 } default { 2 } } } |
    Select-Object -First 1).IPAddress
if (-not $lanIP) { $lanIP = "localhost" }
$env:MEDOS_LAN_IP = $lanIP

# ── Kill any previous instances ────────────────────────────────────────────
foreach ($pidFile in @($BACKEND_PID, $FRONTEND_PID, $STATUS_PID)) {
    if (Test-Path $pidFile) {
        $oldPid = (Get-Content $pidFile -ErrorAction SilentlyContinue) -as [int]
        if ($oldPid) { taskkill /F /T /PID $oldPid 2>$null | Out-Null }
        Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
    }
}
foreach ($port in @(8002, 3000, $STATUS_PORT)) {
    $lines = & netstat -ano 2>$null | Select-String ":${port}\s+\S+\s+LISTENING"
    foreach ($line in $lines) {
        if ($line -match '(\d+)\s*$') {
            taskkill /F /T /PID $Matches[1] 2>$null | Out-Null
        }
    }
}
Start-Sleep -Milliseconds 400

# ── Start status server ────────────────────────────────────────────────────
# Opens a live browser status page at http://127.0.0.1:4321 showing backend
# and frontend startup progress. Auto-redirects to the app once both are up.
# Embeddable Python's _pth disables auto-adding the script dir to sys.path,
# so we set PYTHONPATH explicitly. Harmless for regular CPython too.
$env:PYTHONPATH = $APP_DIR
$sProc = Start-Process -FilePath $PYTHON_EXE `
    -ArgumentList "status_server.py" `
    -WorkingDirectory $APP_DIR `
    -WindowStyle Hidden -PassThru
$sProc.Id | Set-Content $STATUS_PID

# Wait up to 3 s for the status server to bind, then open the browser to it
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Milliseconds 100
    try {
        $null = Invoke-WebRequest -Uri "http://127.0.0.1:${STATUS_PORT}" `
            -UseBasicParsing -TimeoutSec 1 -ErrorAction Stop
        break
    } catch { }
}
if (-not $NoBrowser) {
    Start-Process "http://127.0.0.1:${STATUS_PORT}"
}

# ── Start backend hidden ───────────────────────────────────────────────────
if (-not $FrontendOnly) {
    "" | Set-Content $BACKEND_LOG -Encoding UTF8
    "" | Set-Content $BACKEND_ERR -Encoding UTF8

    $env:PYTHONPATH = $BACKEND_DIR
    $bProc = Start-Process -FilePath $PYTHON_EXE `
        -ArgumentList "main.py" `
        -WorkingDirectory $BACKEND_DIR `
        -RedirectStandardOutput $BACKEND_LOG `
        -RedirectStandardError $BACKEND_ERR `
        -WindowStyle Hidden -PassThru
    $bProc.Id | Set-Content $BACKEND_PID
}

# ── Start frontend hidden ──────────────────────────────────────────────────
# Serves the pre-built .next output (npm start = next start).
# Run "npm run build" in app\ first if you changed source code.
if (-not $BackendOnly) {
    "" | Set-Content $FRONTEND_LOG -Encoding UTF8
    "" | Set-Content $FRONTEND_ERR -Encoding UTF8

    $env:NODE_OPTIONS = "--max-old-space-size=4096"
    $fProc = Start-Process -FilePath "cmd.exe" `
        -ArgumentList "/c npm start -- --hostname 0.0.0.0 > `"$FRONTEND_LOG`" 2> `"$FRONTEND_ERR`"" `
        -WorkingDirectory $APP_DIR `
        -WindowStyle Hidden -PassThru
    $fProc.Id | Set-Content $FRONTEND_PID
}
# Status server watches ports 8002 + 3000 and handles browser redirect.
# No polling loop needed here.
