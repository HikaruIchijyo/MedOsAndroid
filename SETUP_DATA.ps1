#Requires -Version 5
<#
.SYNOPSIS
    MedOS data directory setup.
    Creates junctions from D:\MedOS\data\* to the real data sources on D:\ML,
    and copies small files (harrisons_database.json) to the new location.
    Safe to run multiple times.
#>

$DATA   = "D:\MedOS\data"
$ML     = "D:\ML\data\net.imedicaldoctor.imd\files"
$ML_OLD = "D:\ML\medos"

function Make-Junction {
    param([string]$Link, [string]$Target)
    if (Test-Path $Target) {
        if (Test-Path $Link) {
            $item = Get-Item $Link -Force
            if ($item.Attributes -match "ReparsePoint") {
                Write-Host "  [OK] Junction exists: $Link" -ForegroundColor DarkGray
                return
            }
            # Directory exists but is not a junction — remove if empty
            $contents = Get-ChildItem $Link -Force -ErrorAction SilentlyContinue
            if ($contents) {
                Write-Host "  [SKIP] $Link is a non-empty directory, not replacing." -ForegroundColor Yellow
                return
            }
            Remove-Item $Link -Force
        }
        New-Item -ItemType Junction -Path $Link -Target $Target | Out-Null
        Write-Host "  [CREATED] $Link  ->  $Target" -ForegroundColor Green
    } else {
        Write-Host "  [MISSING SOURCE] $Target — skipping" -ForegroundColor Red
    }
}

Write-Host "`nMedOS data setup" -ForegroundColor Cyan
Write-Host "Data root: $DATA" -ForegroundColor DarkGray

# ── Junctions ──────────────────────────────────────────────────────────────
Write-Host "`nCreating junctions..." -ForegroundColor Cyan

Make-Junction "$DATA\uptodate" "$ML\imduptodate2026-3-5"
Make-Junction "$DATA\amboss"   "$ML\amboss-2025"
Make-Junction "$DATA\uworld"   "$ML\STEP2-2026-march"
Make-Junction "$DATA\books"    "E:\books\MED"

# ── Copy harrisons_database.json to new public folder ─────────────────────
$src  = "$ML_OLD\public\harrisons_database.json"
$dst  = "D:\MedOS\app\public\harrisons_database.json"
New-Item -ItemType Directory -Path (Split-Path $dst) -Force | Out-Null
if (Test-Path $src) {
    if (-not (Test-Path $dst)) {
        Copy-Item $src $dst
        Write-Host "  [COPIED] harrisons_database.json" -ForegroundColor Green
    } else {
        Write-Host "  [OK] harrisons_database.json already present" -ForegroundColor DarkGray
    }
} else {
    Write-Host "  [MISSING] $src — harrisons will be empty" -ForegroundColor Yellow
}

# ── Ensure other required dirs exist ──────────────────────────────────────
Write-Host "`nEnsuring data subdirs..." -ForegroundColor Cyan
@("faiss", "bm25", "models", "anatomy") | ForEach-Object {
    $p = if ($_ -eq "models") { "D:\MedOS\models" } else { "$DATA\$_" }
    New-Item -ItemType Directory -Path $p -Force | Out-Null
    Write-Host "  [OK] $p" -ForegroundColor DarkGray
}

# ── Clear stale library index (auto-rebuilt by backend on next start) ─────
Write-Host "`nClearing stale library index..." -ForegroundColor Cyan
$indexPath = "D:\MedOS\app\backend\library_index.sqlite3"
if (Test-Path $indexPath) {
    Remove-Item $indexPath -Force
    Write-Host "  [CLEARED] Library index — will be rebuilt from E:\books\MED on next start" -ForegroundColor Green
} else {
    Write-Host "  [OK] No stale index found" -ForegroundColor DarkGray
}

Write-Host "`nSetup complete." -ForegroundColor Green
Write-Host "Run  .\START.ps1  to launch MedOS." -ForegroundColor Cyan
