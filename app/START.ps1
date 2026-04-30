#Requires -Version 5
<#
.SYNOPSIS
    MedOS launcher – backend and frontend both run hidden (no terminal windows).
    Logs: app\backend.log, app\frontend.log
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
$BACKEND_LOG  = Join-Path $APP_DIR "backend.log"
$BACKEND_ERR  = Join-Path $APP_DIR "backend.err"
$BACKEND_PID  = Join-Path $APP_DIR "backend.pid"
$FRONTEND_PID = Join-Path $APP_DIR "frontend.pid"

# ── Kill any previous instances ────────────────────────────────────────────
foreach ($pidFile in @($BACKEND_PID, $FRONTEND_PID)) {
    if (Test-Path $pidFile) {
        $oldPid = (Get-Content $pidFile -ErrorAction SilentlyContinue) -as [int]
        if ($oldPid) { taskkill /F /T /PID $oldPid 2>$null | Out-Null }
        Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
    }
}
foreach ($port in @(8002, 3000)) {
    $lines = & netstat -ano 2>$null | Select-String ":${port}\s+\S+\s+LISTENING"
    foreach ($line in $lines) {
        if ($line -match '(\d+)\s*$') {
            taskkill /F /T /PID $Matches[1] 2>$null | Out-Null
        }
    }
}
Start-Sleep -Milliseconds 500

# ── Start backend hidden ───────────────────────────────────────────────────
if (-not $FrontendOnly) {
    "" | Set-Content $BACKEND_LOG -Encoding UTF8
    "" | Set-Content $BACKEND_ERR -Encoding UTF8

    $bProc = Start-Process -FilePath "cmd.exe" `
        -ArgumentList "/c python main.py > `"$BACKEND_LOG`" 2> `"$BACKEND_ERR`"" `
        -WorkingDirectory $BACKEND_DIR `
        -WindowStyle Hidden -PassThru

    $bProc.Id | Set-Content $BACKEND_PID
}

# ── Start frontend hidden ──────────────────────────────────────────────────
# Uses pre-built .next output (npm start = next start), not dev mode.
# Dev mode (npm run dev) triggers on-demand compilation; start serves the build directly.
if (-not $BackendOnly) {
    $env:NODE_OPTIONS="--max-old-space-size=4096"
    $fProc = Start-Process -FilePath "cmd.exe" `
        -ArgumentList "/k npm start" `
        -WorkingDirectory $APP_DIR `
        -WindowStyle Hidden -PassThru

    $fProc.Id | Set-Content $FRONTEND_PID

    # Poll HTTP – open browser the moment Next.js serves its first page (max 60 s)
    for ($i = 0; $i -lt 120; $i++) {
        Start-Sleep -Milliseconds 500
        if ($fProc.HasExited) { break }
        try {
            $r = Invoke-WebRequest -Uri "http://localhost:3000" `
                -UseBasicParsing -TimeoutSec 2 -ErrorAction Stop
            if ($r.StatusCode -ge 100) { break }
        } catch { }
    }
}

# ── Open browser ───────────────────────────────────────────────────────────
if (-not $NoBrowser) {
    Start-Process "http://localhost:3000"
}
