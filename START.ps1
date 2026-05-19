#Requires -Version 5
<#
.SYNOPSIS
    MedOS portable launcher. Uses bundled runtimes in tools\ - no system
    Python or Node required. Double-click START.bat from any folder you
    unzipped this into. Logs land in app\backend.log and app\frontend.log.
    Stop with STOP.bat.
#>
param(
    [switch]$BackendOnly,
    [switch]$FrontendOnly,
    [switch]$NoBrowser
)

$ErrorActionPreference = "Stop"
$ROOT_DIR   = $PSScriptRoot
$TOOLS_PY   = Join-Path $ROOT_DIR "tools\python\python.exe"
$TOOLS_NODE = Join-Path $ROOT_DIR "tools\node\node.exe"
$APP_DIR    = Join-Path $ROOT_DIR "app"
$APP_START  = Join-Path $APP_DIR "START.ps1"

# Sanity checks
$missing = @()
if (-not (Test-Path $TOOLS_PY))   { $missing += "tools\python\python.exe" }
if (-not (Test-Path $TOOLS_NODE)) { $missing += "tools\node\node.exe" }
if (-not (Test-Path $APP_START))  { $missing += "app\START.ps1" }
if ($missing.Count -gt 0) {
    Write-Host ""
    Write-Host "  MedOS cannot start. Missing:" -ForegroundColor Red
    foreach ($m in $missing) { Write-Host "    - $m" -ForegroundColor Yellow }
    Write-Host ""
    Read-Host "Press Enter to close"
    exit 1
}

# Clear stale per-machine state from previous runs so the status page never
# shows ghost errors from an earlier failed boot.
foreach ($f in @("backend.log","backend.err","frontend.log","frontend.err","status.pid","backend.pid","frontend.pid")) {
    $p = Join-Path $APP_DIR $f
    if (Test-Path $p) { Remove-Item $p -Force -ErrorAction SilentlyContinue }
}

# Ensure desktop shortcut exists (cheap, idempotent, no admin needed).
# Points at launch.vbs so the app opens hidden with the MedOS icon.
$desktop = [Environment]::GetFolderPath("Desktop")
if (Test-Path $desktop) {
    $shortcut = Join-Path $desktop "MedOS.lnk"
    if (-not (Test-Path $shortcut)) {
        try {
            $vbs = Join-Path $ROOT_DIR "launch.vbs"
            $ico = Join-Path $ROOT_DIR "medos.ico"
            $sh  = New-Object -ComObject WScript.Shell
            $lnk = $sh.CreateShortcut($shortcut)
            $lnk.TargetPath       = "$env:WINDIR\System32\wscript.exe"
            $lnk.Arguments        = "`"$vbs`""
            $lnk.WorkingDirectory = $ROOT_DIR
            if (Test-Path $ico) { $lnk.IconLocation = "$ico,0" }
            $lnk.Description      = "MedOS - Clinical Intelligence Platform"
            $lnk.Save()
            Write-Host "  Created desktop shortcut: MedOS.lnk" -ForegroundColor Green
        } catch {
            Write-Host "  (could not create desktop shortcut: $($_.Exception.Message))" -ForegroundColor DarkYellow
        }
    }
}

# Ensure Windows Firewall lets other devices (phone, tablet) on the same Wi-Fi
# reach the app. Sentinel guards us from re-prompting UAC on every launch.
$fwSentinel = Join-Path $ROOT_DIR "tools\.firewall-checked"
if (-not (Test-Path $fwSentinel)) {
    # A rule is satisfied if ANY of the known display names exists for its slot.
    # "MedOS Dev *" names are leftovers from the old installer; we accept them.
    $candidates = @(
        @{ Slot = "Frontend"; Port = 3000; Names = @("MedOS Frontend (3000)", "MedOS Dev Frontend") },
        @{ Slot = "Backend";  Port = 8002; Names = @("MedOS Backend (8002)",  "MedOS Dev Backend") },
        @{ Slot = "Status";   Port = 4321; Names = @("MedOS Status (4321)",   "MedOS Dev Status") }
    )
    $needRules = $candidates | Where-Object {
        $found = $false
        foreach ($n in $_.Names) {
            if (Get-NetFirewallRule -DisplayName $n -ErrorAction SilentlyContinue) { $found = $true; break }
        }
        -not $found
    } | ForEach-Object {
        @{ Name = $_.Names[0]; Port = $_.Port }
    }
    if ($needRules.Count -eq 0) {
        New-Item -ItemType File -Path $fwSentinel -Force | Out-Null
    } else {
        $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
        if ($isAdmin) {
            foreach ($r in $needRules) {
                try {
                    New-NetFirewallRule -DisplayName $r.Name -Direction Inbound -Action Allow `
                        -Protocol TCP -LocalPort $r.Port -Profile Private,Domain | Out-Null
                    Write-Host "  Firewall: allowed $($r.Name)" -ForegroundColor Green
                } catch {
                    Write-Host "  Firewall: failed to allow $($r.Name) - $($_.Exception.Message)" -ForegroundColor DarkYellow
                }
            }
            New-Item -ItemType File -Path $fwSentinel -Force | Out-Null
        } else {
            # Self-elevate ALLOW_LAN.ps1 once. User sees UAC; localhost works either way.
            Write-Host "  First-run: requesting permission to open firewall for LAN access..." -ForegroundColor Cyan
            $allowLan = Join-Path $ROOT_DIR "ALLOW_LAN.ps1"
            if (Test-Path $allowLan) {
                try {
                    Start-Process powershell.exe -ArgumentList "-NoProfile","-ExecutionPolicy","Bypass","-WindowStyle","Hidden","-File","`"$allowLan`"","-Silent" -Verb RunAs -Wait -ErrorAction Stop
                } catch {
                    Write-Host "  (skipped - localhost still works; run ALLOW_LAN.bat later for phone/tablet access)" -ForegroundColor DarkYellow
                }
            }
            # Touch sentinel regardless so we don't pester on every launch
            New-Item -ItemType File -Path $fwSentinel -Force | Out-Null
        }
    }
}

# First-run: build .next if absent
$nextDir = Join-Path $APP_DIR ".next"
if (-not (Test-Path $nextDir)) {
    Write-Host ""
    Write-Host "  First launch - building frontend (1-3 min, one time only)..." -ForegroundColor Cyan
    $env:PATH = (Split-Path $TOOLS_NODE -Parent) + ";$env:PATH"
    Push-Location $APP_DIR
    try {
        & npm run build
        if ($LASTEXITCODE -ne 0) {
            Write-Host "  Frontend build failed (exit $LASTEXITCODE)." -ForegroundColor Red
            Read-Host "Press Enter to close"
            exit 1
        }
    } finally { Pop-Location }
    Write-Host "  Build complete." -ForegroundColor Green
}

# Delegate to app\START.ps1 (which picks up the bundled runtimes)
$fwd = @()
if ($BackendOnly)  { $fwd += "-BackendOnly" }
if ($FrontendOnly) { $fwd += "-FrontendOnly" }
if ($NoBrowser)    { $fwd += "-NoBrowser" }
& $APP_START @fwd
exit $LASTEXITCODE
