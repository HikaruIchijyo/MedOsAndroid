#Requires -Version 5
<#
.SYNOPSIS
    Configure local MedOS data folders.

.DESCRIPTION
    The GitHub repo intentionally does not include large licensed/offline data.
    This script creates the expected data folders under the current repo and,
    when source paths exist, creates Windows junctions to those source folders.

    Safe to run multiple times. Existing non-empty folders are not replaced.

.EXAMPLE
    .\SETUP_DATA.ps1

.EXAMPLE
    .\SETUP_DATA.ps1 -SourceRoot "F:\iMedicalDoctor\files" -BooksSource "F:\books\MED"
#>

[CmdletBinding()]
param(
    [string]$MedosRoot = $PSScriptRoot,
    [string]$SourceRoot = "",
    [string]$BooksSource = "",
    [string]$LegacyPublic = ""
)

$ErrorActionPreference = "Stop"

$Root = (Resolve-Path $MedosRoot).Path
$DataRoot = Join-Path $Root "data"
$ModelsRoot = Join-Path $Root "models"
$AppRoot = Join-Path $Root "app"
$BackendRoot = Join-Path $AppRoot "backend"
$PublicRoot = Join-Path $AppRoot "public"

function Ensure-Dir {
    param([string]$Path)
    New-Item -ItemType Directory -Path $Path -Force | Out-Null
}

function Is-ReparsePoint {
    param([string]$Path)
    if (-not (Test-Path $Path)) { return $false }
    return [bool]((Get-Item $Path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)
}

function Link-DataFolder {
    param(
        [string]$Name,
        [string]$Target
    )

    $link = Join-Path $DataRoot $Name

    if (-not (Test-Path $Target)) {
        Ensure-Dir $link
        Write-Host "  [MISSING SOURCE] $Target" -ForegroundColor Yellow
        Write-Host "    Created empty folder instead: $link" -ForegroundColor DarkGray
        return
    }

    if (Test-Path $link) {
        if (Is-ReparsePoint $link) {
            Write-Host "  [OK] Junction already exists: $link" -ForegroundColor DarkGray
            return
        }

        $contents = Get-ChildItem $link -Force -ErrorAction SilentlyContinue
        if ($contents) {
            Write-Host "  [KEEP] Existing non-empty folder: $link" -ForegroundColor Yellow
            return
        }

        Remove-Item $link -Force
    }

    New-Item -ItemType Junction -Path $link -Target $Target | Out-Null
    Write-Host "  [CREATED] $link -> $Target" -ForegroundColor Green
}

Write-Host ""
Write-Host "MedOS data setup" -ForegroundColor Cyan
Write-Host "Repo root: $Root" -ForegroundColor DarkGray
Write-Host "Data root: $DataRoot" -ForegroundColor DarkGray

Ensure-Dir $DataRoot
Ensure-Dir $ModelsRoot
Ensure-Dir $PublicRoot

Write-Host ""
if ($SourceRoot) {
    Write-Host "Creating data links or placeholders..." -ForegroundColor Cyan
    Link-DataFolder "uptodate" (Join-Path $SourceRoot "imduptodate2026-3-5")
    Link-DataFolder "amboss"   (Join-Path $SourceRoot "amboss-2025")
    Link-DataFolder "uworld"   (Join-Path $SourceRoot "STEP2-2026-march")
    if ($BooksSource) {
        Link-DataFolder "books" $BooksSource
    } else {
        Ensure-Dir (Join-Path $DataRoot "books")
        Write-Host "  [SKIP] No -BooksSource given, created empty books folder." -ForegroundColor Yellow
    }
} else {
    Write-Host "[SKIP] No -SourceRoot given, skipping junction creation." -ForegroundColor Yellow
    Write-Host "  To link source data, run:" -ForegroundColor DarkGray
    Write-Host "  .\SETUP_DATA.ps1 -SourceRoot 'X:\path\to\files' -BooksSource 'Y:\path\to\books'" -ForegroundColor DarkGray
}

Write-Host ""
Write-Host "Ensuring generated-data folders..." -ForegroundColor Cyan
@("faiss", "bm25", "anatomy", "Lexi", "ao") | ForEach-Object {
    $path = Join-Path $DataRoot $_
    Ensure-Dir $path
    Write-Host "  [OK] $path" -ForegroundColor DarkGray
}
Write-Host "  [OK] $ModelsRoot" -ForegroundColor DarkGray

if ($LegacyPublic) {
    Write-Host ""
    Write-Host "Copying optional public database..." -ForegroundColor Cyan
    $harrisonsSrc = Join-Path $LegacyPublic "harrisons_database.json"
    $harrisonsDst = Join-Path $PublicRoot "harrisons_database.json"
    if ((Test-Path $harrisonsSrc) -and -not (Test-Path $harrisonsDst)) {
        Copy-Item $harrisonsSrc $harrisonsDst
        Write-Host "  [COPIED] harrisons_database.json" -ForegroundColor Green
    } elseif (Test-Path $harrisonsDst) {
        Write-Host "  [OK] harrisons_database.json already present" -ForegroundColor DarkGray
    } else {
        Write-Host "  [SKIP] $harrisonsSrc not found" -ForegroundColor Yellow
    }
}

Write-Host ""
Write-Host "Clearing stale generated indexes..." -ForegroundColor Cyan
$libraryIndex = Join-Path $BackendRoot "library_index.sqlite3"
if (Test-Path $libraryIndex) {
    Remove-Item $libraryIndex -Force
    Write-Host "  [CLEARED] $libraryIndex" -ForegroundColor Green
} else {
    Write-Host "  [OK] No library index found" -ForegroundColor DarkGray
}

Write-Host ""
Write-Host "Data setup complete." -ForegroundColor Green
Write-Host "Run .\SETUP_NEW_PC.ps1 for dependencies, then START.bat to launch." -ForegroundColor Cyan
