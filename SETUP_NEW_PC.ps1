#Requires -Version 5
<#
.SYNOPSIS
    Prepare a fresh Windows computer after cloning MedOS from GitHub.

.DESCRIPTION
    Creates local runtime folders, creates app\backend\.env from the example
    when needed, installs Python backend dependencies into .venv, installs
    Node dependencies, and builds the Next.js frontend.

    Large licensed/offline data is not downloaded by this script. Copy data\
    and models\ from the old computer or run SETUP_DATA.ps1 to link to local
    source folders.
#>

[CmdletBinding()]
param(
    [string]$MedosRoot = $PSScriptRoot,
    [switch]$SkipPython,
    [switch]$SkipNode,
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"

$Root = (Resolve-Path $MedosRoot).Path
$AppRoot = Join-Path $Root "app"
$BackendRoot = Join-Path $AppRoot "backend"
$DataRoot = Join-Path $Root "data"
$ModelsRoot = Join-Path $Root "models"
$VenvRoot = Join-Path $Root ".venv"
$VenvPython = Join-Path $VenvRoot "Scripts\python.exe"

function Ensure-Dir {
    param([string]$Path)
    New-Item -ItemType Directory -Path $Path -Force | Out-Null
}

function Require-Command {
    param([string]$Name)
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    if (-not $cmd) {
        throw "Required command '$Name' was not found on PATH."
    }
    return $cmd.Source
}

Write-Host ""
Write-Host "MedOS new-computer setup" -ForegroundColor Cyan
Write-Host "Repo root: $Root" -ForegroundColor DarkGray

Write-Host ""
Write-Host "Creating local folders..." -ForegroundColor Cyan
@(
    $DataRoot,
    $ModelsRoot,
    (Join-Path $DataRoot "faiss"),
    (Join-Path $DataRoot "bm25"),
    (Join-Path $DataRoot "anatomy"),
    (Join-Path $DataRoot "books"),
    (Join-Path $DataRoot "Lexi"),
    (Join-Path $DataRoot "ao")
) | ForEach-Object {
    Ensure-Dir $_
    Write-Host "  [OK] $_" -ForegroundColor DarkGray
}

Write-Host ""
Write-Host "Preparing backend .env..." -ForegroundColor Cyan
$envExample = Join-Path $BackendRoot ".env.example"
$envFile = Join-Path $BackendRoot ".env"
if (-not (Test-Path $envFile)) {
    Copy-Item $envExample $envFile
    Write-Host "  [CREATED] $envFile" -ForegroundColor Green
    Write-Host "  Edit this file for API keys or custom data paths." -ForegroundColor Yellow
} else {
    Write-Host "  [OK] Existing .env kept" -ForegroundColor DarkGray
}

if (-not $SkipPython) {
    Write-Host ""
    Write-Host "Installing Python backend dependencies..." -ForegroundColor Cyan

    if (-not (Test-Path $VenvPython)) {
        if (Test-Path $VenvRoot) {
            Write-Host "  [CLEAN] Removing incomplete virtualenv: $VenvRoot" -ForegroundColor Yellow
            Remove-Item $VenvRoot -Recurse -Force
        }
        $pyLauncher = Get-Command py -ErrorAction SilentlyContinue
        if ($pyLauncher) {
            & py -3 -m venv $VenvRoot
        } else {
            Require-Command "python" | Out-Null
            & python -m venv $VenvRoot
        }
        if (-not (Test-Path $VenvPython)) {
            throw "Python could not create .venv. Install Python 3.11+ from python.org with 'Add python.exe to PATH', then re-run this script."
        }
        Write-Host "  [CREATED] $VenvRoot" -ForegroundColor Green
    } else {
        Write-Host "  [OK] Existing virtualenv kept" -ForegroundColor DarkGray
    }

    $reqFile = Join-Path $BackendRoot "requirements.txt"
    if (-not (Test-Path $reqFile)) {
        throw "Missing $reqFile - is the repo clone complete?"
    }
    & $VenvPython -m pip install --upgrade pip
    & $VenvPython -m pip install -r $reqFile
}

if (-not $SkipNode) {
    Write-Host ""
    Write-Host "Installing Node frontend dependencies..." -ForegroundColor Cyan
    Require-Command "npm" | Out-Null
    Push-Location $AppRoot
    try {
        npm install
        if (-not $SkipBuild) {
            npm run build
        }
    } finally {
        Pop-Location
    }
}

Write-Host ""
Write-Host "Setup complete." -ForegroundColor Green
Write-Host "Next steps:" -ForegroundColor Cyan
Write-Host "  1. Copy data\ and models\ from the old computer, or run SETUP_DATA.ps1."
Write-Host "  2. Edit app\backend\.env for API keys and custom paths."
Write-Host "  3. Run START.bat."
