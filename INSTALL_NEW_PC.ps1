#Requires -Version 5
<#
.SYNOPSIS
    One-click MedOS installer for a fresh Windows PC.

.DESCRIPTION
    Installs or verifies Python and Node.js, creates the Python virtualenv,
    installs backend and frontend dependencies, builds the app, creates
    desktop shortcuts, opens firewall ports when elevated, and starts MedOS.

    Run from the MedOS root:
        .\INSTALL_NEW_PC.cmd
#>

[CmdletBinding()]
param(
    [string]$MedosRoot = $PSScriptRoot,
    [switch]$NoStart,
    [switch]$SkipRuntimeInstall,
    [switch]$NoElevate
)

$ErrorActionPreference = "Stop"

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "== $Message ==" -ForegroundColor Cyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "  [OK] $Message" -ForegroundColor Green
}

function Write-Warn {
    param([string]$Message)
    Write-Host "  [WARN] $Message" -ForegroundColor Yellow
}

function Test-Admin {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($id)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Refresh-Path {
    $machine = [Environment]::GetEnvironmentVariable("Path", "Machine")
    $user = [Environment]::GetEnvironmentVariable("Path", "User")
    $env:Path = "$machine;$user"
}

function Invoke-Checked {
    param(
        [string]$FilePath,
        [string[]]$Arguments,
        [string]$WorkingDirectory = ""
    )

    $old = Get-Location
    try {
        if ($WorkingDirectory) {
            Set-Location $WorkingDirectory
        }
        Write-Host "  > $FilePath $($Arguments -join ' ')" -ForegroundColor DarkGray
        & $FilePath @Arguments
        if ($LASTEXITCODE -ne 0) {
            throw "Command failed with exit code ${LASTEXITCODE}: $FilePath $($Arguments -join ' ')"
        }
    } finally {
        Set-Location $old
    }
}

function Test-PythonCandidate {
    param(
        [string]$FilePath,
        [string[]]$Prefix = @()
    )
    try {
        $out = & $FilePath @Prefix -c "import sys; print(sys.executable); print(sys.version)" 2>&1
        if ($LASTEXITCODE -eq 0 -and ($out -join "`n") -match "Python|python|\.exe") {
            return [pscustomobject]@{ FilePath = $FilePath; Prefix = $Prefix; Description = (($out | Select-Object -First 1) -as [string]) }
        }
    } catch {
        return $null
    }
    return $null
}

function Get-PythonRuntime {
    Refresh-Path

    $py = Get-Command py -ErrorAction SilentlyContinue
    if ($py) {
        foreach ($ver in @("-3.12", "-3.11", "-3")) {
            $candidate = Test-PythonCandidate -FilePath $py.Source -Prefix @($ver)
            if ($candidate) { return $candidate }
        }
    }

    $known = @(
        "$env:LocalAppData\Programs\Python\Python312\python.exe",
        "$env:LocalAppData\Programs\Python\Python311\python.exe",
        "$env:ProgramFiles\Python312\python.exe",
        "$env:ProgramFiles\Python311\python.exe",
        "${env:ProgramFiles(x86)}\Python312\python.exe",
        "${env:ProgramFiles(x86)}\Python311\python.exe"
    )
    foreach ($path in $known) {
        if ($path -and (Test-Path $path)) {
            $candidate = Test-PythonCandidate -FilePath $path
            if ($candidate) { return $candidate }
        }
    }

    foreach ($name in @("python", "python3")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) {
            $candidate = Test-PythonCandidate -FilePath $cmd.Source
            if ($candidate) { return $candidate }
        }
    }

    return $null
}

function Invoke-Python {
    param(
        [object]$Python,
        [string[]]$Arguments,
        [string]$WorkingDirectory = ""
    )
    Invoke-Checked -FilePath $Python.FilePath -Arguments @($Python.Prefix + $Arguments) -WorkingDirectory $WorkingDirectory
}

function Get-NpmRuntime {
    Refresh-Path
    $cmd = Get-Command npm.cmd -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $cmd = Get-Command npm -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    $known = @(
        "$env:ProgramFiles\nodejs\npm.cmd",
        "${env:ProgramFiles(x86)}\nodejs\npm.cmd"
    )
    foreach ($path in $known) {
        if ($path -and (Test-Path $path)) { return $path }
    }
    return $null
}

function Install-WingetPackage {
    param(
        [string]$Id,
        [string]$Name
    )

    if ($SkipRuntimeInstall) {
        throw "$Name is missing and -SkipRuntimeInstall was used."
    }

    $winget = Get-Command winget -ErrorAction SilentlyContinue
    if (-not $winget) {
        throw "winget is not installed. Install $Name manually, close PowerShell, then run INSTALL_NEW_PC.cmd again."
    }

    Write-Step "Installing $Name"
    & $winget.Source install --id $Id -e --accept-package-agreements --accept-source-agreements --silent
    if ($LASTEXITCODE -ne 0) {
        Write-Warn "Silent install failed. Retrying with normal winget UI."
        & $winget.Source install --id $Id -e --accept-package-agreements --accept-source-agreements
        if ($LASTEXITCODE -ne 0) {
            throw "winget could not install $Name. Install it manually, close PowerShell, then run INSTALL_NEW_PC.cmd again."
        }
    }
    Refresh-Path
}

function Ensure-Dir {
    param([string]$Path)
    New-Item -ItemType Directory -Path $Path -Force | Out-Null
}

function Remove-IncompleteVenv {
    param([string]$VenvRoot, [string]$Root)
    if (-not (Test-Path $VenvRoot)) { return }
    $venvFull = [IO.Path]::GetFullPath($VenvRoot)
    $rootFull = [IO.Path]::GetFullPath($Root)
    if (-not $rootFull.EndsWith("\")) { $rootFull = "$rootFull\" }
    if (-not $venvFull.StartsWith($rootFull, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to remove virtualenv outside MedOS root: $venvFull"
    }
    Remove-Item -LiteralPath $VenvRoot -Recurse -Force
}

function New-MedosShortcut {
    param(
        [string]$Name,
        [string]$TargetPath,
        [string]$WorkingDirectory,
        [string]$IconPath = ""
    )
    $desktop = [Environment]::GetFolderPath("Desktop")
    $shortcutPath = Join-Path $desktop "$Name.lnk"
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut($shortcutPath)
    $shortcut.TargetPath = $TargetPath
    $shortcut.WorkingDirectory = $WorkingDirectory
    if ($IconPath -and (Test-Path $IconPath)) {
        $shortcut.IconLocation = $IconPath
    }
    $shortcut.Save()
    Write-Ok "Desktop shortcut: $shortcutPath"
}

function Ensure-FirewallRule {
    param(
        [string]$Name,
        [int]$Port
    )
    if (-not (Get-Command New-NetFirewallRule -ErrorAction SilentlyContinue)) {
        return
    }
    $existing = Get-NetFirewallRule -DisplayName $Name -ErrorAction SilentlyContinue
    if ($existing) {
        Write-Ok "Firewall rule exists: $Name"
        return
    }
    New-NetFirewallRule -DisplayName $Name -Direction Inbound -Action Allow -Protocol TCP -LocalPort $Port -Profile Private | Out-Null
    Write-Ok "Firewall opened TCP $Port"
}

function Wait-HttpOk {
    param(
        [string]$Url,
        [int]$Seconds
    )
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
            if ($r.StatusCode -ge 200 -and $r.StatusCode -lt 500) { return $true }
        } catch { }
        Start-Sleep -Seconds 2
    }
    return $false
}

$Root = (Resolve-Path $MedosRoot).Path
$AppRoot = Join-Path $Root "app"
$BackendRoot = Join-Path $AppRoot "backend"
$ReqFile = Join-Path $BackendRoot "requirements.txt"
$PackageJson = Join-Path $AppRoot "package.json"
$VenvRoot = Join-Path $Root ".venv"
$VenvPython = Join-Path $VenvRoot "Scripts\python.exe"
$IconPath = Join-Path $Root "medos.ico"

if (-not (Test-Path $ReqFile) -or -not (Test-Path $PackageJson)) {
    throw "This does not look like a complete MedOS folder: $Root"
}

if (-not (Test-Admin) -and -not $NoElevate) {
    Write-Step "Requesting administrator permission"
    $args = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$PSCommandPath`"", "-MedosRoot", "`"$Root`"")
    if ($NoStart) { $args += "-NoStart" }
    if ($SkipRuntimeInstall) { $args += "-SkipRuntimeInstall" }
    Start-Process -FilePath "powershell.exe" -ArgumentList $args -Verb RunAs | Out-Null
    Write-Host "A new administrator window was opened. Continue there." -ForegroundColor Yellow
    exit 0
}

Write-Host ""
Write-Host "MedOS one-click new PC installer" -ForegroundColor Cyan
Write-Host "Root: $Root" -ForegroundColor DarkGray

Write-Step "Creating local folders"
foreach ($dir in @(
    (Join-Path $Root "data"),
    (Join-Path $Root "models"),
    (Join-Path $Root "data\faiss"),
    (Join-Path $Root "data\bm25"),
    (Join-Path $Root "data\anatomy"),
    (Join-Path $Root "data\books"),
    (Join-Path $Root "data\Lexi"),
    (Join-Path $Root "data\ao")
)) {
    Ensure-Dir $dir
    Write-Ok $dir
}

Write-Step "Preparing backend env"
$envExample = Join-Path $BackendRoot ".env.example"
$envFile = Join-Path $BackendRoot ".env"
if (-not (Test-Path $envFile)) {
    Copy-Item $envExample $envFile
    Write-Ok "Created app\backend\.env"
} else {
    Write-Ok "Existing app\backend\.env kept"
}

Write-Step "Checking Python"
$python = Get-PythonRuntime
if (-not $python) {
    Install-WingetPackage -Id "Python.Python.3.12" -Name "Python 3.12"
    $python = Get-PythonRuntime
}
if (-not $python) {
    Start-Process "https://www.python.org/downloads/windows/"
    throw "Python is still missing. Install Python with 'Add python.exe to PATH', then run INSTALL_NEW_PC.cmd again."
}
Write-Ok "Python: $($python.Description)"

Write-Step "Checking Node.js"
$npm = Get-NpmRuntime
if (-not $npm) {
    Install-WingetPackage -Id "OpenJS.NodeJS.LTS" -Name "Node.js LTS"
    $npm = Get-NpmRuntime
}
if (-not $npm) {
    Start-Process "https://nodejs.org/en/download"
    throw "Node.js is still missing. Install Node.js LTS, then run INSTALL_NEW_PC.cmd again."
}
Write-Ok "npm: $npm"

Write-Step "Creating Python virtual environment"
if (-not (Test-Path $VenvPython)) {
    if (Test-Path $VenvRoot) {
        Write-Warn "Removing incomplete virtualenv: $VenvRoot"
        Remove-IncompleteVenv -VenvRoot $VenvRoot -Root $Root
    }
    Invoke-Python -Python $python -Arguments @("-m", "venv", $VenvRoot)
    Write-Ok "Created .venv"
} else {
    Write-Ok "Existing .venv kept"
}
if (-not (Test-Path $VenvPython)) {
    throw "Virtualenv was not created correctly: $VenvPython"
}

Write-Step "Installing Python dependencies"
Invoke-Checked -FilePath $VenvPython -Arguments @("-m", "pip", "install", "--upgrade", "pip", "setuptools", "wheel")
Invoke-Checked -FilePath $VenvPython -Arguments @("-m", "pip", "install", "-r", $ReqFile)

Write-Step "Installing Node dependencies and building frontend"
Invoke-Checked -FilePath $npm -Arguments @("install") -WorkingDirectory $AppRoot
Invoke-Checked -FilePath $npm -Arguments @("run", "build") -WorkingDirectory $AppRoot

Write-Step "Creating desktop shortcuts"
New-MedosShortcut -Name "MedOS" -TargetPath (Join-Path $Root "START.bat") -WorkingDirectory $Root -IconPath $IconPath
New-MedosShortcut -Name "MedOS Stop" -TargetPath (Join-Path $Root "STOP.bat") -WorkingDirectory $Root -IconPath $IconPath
New-MedosShortcut -Name "MedOS Dev" -TargetPath (Join-Path $Root "START_DEV.bat") -WorkingDirectory $Root -IconPath $IconPath

Write-Step "Configuring firewall"
if (Test-Admin) {
    Ensure-FirewallRule -Name "MedOS Frontend 3000" -Port 3000
    Ensure-FirewallRule -Name "MedOS Backend 8002" -Port 8002
} else {
    Write-Warn "Not elevated; Windows may ask about firewall access on first start."
}

if (-not $NoStart) {
    Write-Step "Starting MedOS"
    & (Join-Path $Root "START.bat")
    $backendOk = Wait-HttpOk -Url "http://127.0.0.1:8002/health" -Seconds 90
    $frontendOk = Wait-HttpOk -Url "http://127.0.0.1:3000" -Seconds 120
    if ($backendOk) { Write-Ok "Backend is running" } else { Write-Warn "Backend did not answer yet. Check app\backend.err." }
    if ($frontendOk) { Write-Ok "Frontend is running" } else { Write-Warn "Frontend did not answer yet. Check app\frontend.err." }
    Start-Process "http://127.0.0.1:3000"
}

Write-Host ""
Write-Host "MedOS setup complete." -ForegroundColor Green
Write-Host "Open: http://127.0.0.1:3000" -ForegroundColor Cyan
Write-Host "Stop: .\STOP.bat" -ForegroundColor Cyan
