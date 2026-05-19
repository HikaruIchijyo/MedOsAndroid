#Requires -Version 5
<#
.SYNOPSIS
    Build a portable MedOS release zip. The output is a single self-contained
    archive - recipient unzips and double-clicks START.bat. No installer.

    Includes: app/ (with node_modules + .next), data/, models/, tools/ (bundled
    Python + Node), docs/, START.bat / STOP.bat / START.ps1, launchers.

    Excludes: archive/, .git/, .venv/, .claude/, .vscode/, .idea/, .tmp/,
    __pycache__/, *.log, *.pid, .next/cache (huge, regenerated on demand).

.PARAMETER OutDir
    Where to write the zip. Defaults to D:\ (one folder above the source).

.EXAMPLE
    .\PACK_RELEASE.ps1
    .\PACK_RELEASE.ps1 -OutDir C:\releases
#>
param(
    [string]$OutDir = (Split-Path $PSScriptRoot -Parent)
)

$ErrorActionPreference = "Stop"
$src   = $PSScriptRoot
$stamp = Get-Date -Format "yyyyMMdd-HHmm"
$name  = "MedOS-portable-$stamp"
$stage = Join-Path $env:TEMP $name
$zip   = Join-Path $OutDir "$name.zip"

if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stage | Out-Null

Write-Host ""
Write-Host "  Staging release at $stage" -ForegroundColor Cyan
Write-Host "  (this copies ~30+ GB and takes several minutes)" -ForegroundColor DarkGray

# robocopy is dramatically faster than Copy-Item for large trees.
$excludeDirs  = @("archive", ".git", ".venv", ".claude", ".vscode", ".idea", ".tmp", "__pycache__", "cache")
# Critically: never ship .env files - they hold the developer's personal API keys.
# .env.example is fine to ship (template only).
$excludeFiles = @("*.log", "*.pid", "backend.err", "frontend.err", "*.tmp", ".env", "*.env.local", ".env.backup", "tools\.firewall-checked")

$rcArgs = @(
    $src, $stage, "/E", "/NFL", "/NDL", "/NJH", "/NJS", "/NP", "/R:1", "/W:1", "/MT:8",
    "/XD"
) + $excludeDirs + @("/XF") + $excludeFiles

& robocopy @rcArgs | Out-Null
# robocopy exits 0-7 for success (8+ is error)
if ($LASTEXITCODE -ge 8) {
    Write-Host "  robocopy failed (exit $LASTEXITCODE)" -ForegroundColor Red
    exit 1
}

# Belt-and-suspenders: scan the staged tree for any .env that slipped through.
# robocopy's /XF should have caught them, but a single leaked key is catastrophic
# so we verify by hand.
$leakedEnvs = Get-ChildItem $stage -Recurse -Force -Filter ".env" -ErrorAction SilentlyContinue
foreach ($e in $leakedEnvs) {
    Remove-Item $e.FullName -Force -ErrorAction SilentlyContinue
    Write-Host "  Scrubbed: $($e.FullName.Substring($stage.Length+1))" -ForegroundColor Yellow
}

# Clean any per-machine state inside the staged copy
$cleanups = @(
    "app\backend.log", "app\backend.err", "app\backend.pid",
    "app\frontend.log", "app\frontend.err", "app\frontend.pid",
    "app\status.pid"
)
foreach ($c in $cleanups) {
    $p = Join-Path $stage $c
    if (Test-Path $p) { Remove-Item $p -Force -ErrorAction SilentlyContinue }
}

# Write a sanitized .env from the .env.example template, preserving only the
# non-personal data paths and the UTD decryption password (required for the
# bundled UpToDate dataset). API keys are intentionally LEFT BLANK so the AI
# features stay paused, returning the "Coming soon" message from /chat etc.
$stageEnvExample = Join-Path $stage "app\backend\.env.example"
$stageEnv        = Join-Path $stage "app\backend\.env"
if (Test-Path $stageEnvExample) {
    # Generate a fresh random session secret unique to this release
    $randBytes = New-Object byte[] 36
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($randBytes)
    $sessionSecret = [Convert]::ToBase64String($randBytes) -replace '[+/=]',''
    $sessionSecret = $sessionSecret.Substring(0, [Math]::Min(48, $sessionSecret.Length))

    # Read the UTD password from the developer's live .env (needed to decrypt
    # the bundled data\uptodate corpus). If absent, leave blank.
    $devEnv = Join-Path $src "app\backend\.env"
    $utdPwd = ""
    if (Test-Path $devEnv) {
        $line = (Get-Content $devEnv -ErrorAction SilentlyContinue | Where-Object { $_ -match '^\s*UTD_PASSWORD\s*=' } | Select-Object -First 1)
        if ($line -match '^\s*UTD_PASSWORD\s*=\s*(.*)\s*$') { $utdPwd = $Matches[1] }
    }

    $envContent = @"
# MedOS - per-recipient configuration. AI features are paused in this build.
# To enable AI later, fill in NVIDIA_API_KEY and/or GEMINI_API_KEY.

BACKEND_PORT=8002
ALLOWED_ORIGINS=http://localhost:3000

# AI credentials - intentionally blank in shipped builds.
NVIDIA_API_KEY=
NVIDIA_BASE_URL=https://integrate.api.nvidia.com/v1
NVIDIA_MODEL=meta/llama-3.3-70b-instruct
GEMINI_API_KEY=

# UTD decryption (bundled corpus).
UTD_PASSWORD=$utdPwd

# Session secret - unique to this install. Do not share.
MEDOS_SESSION_SECRET=$sessionSecret

# Skip slow reference warm-up on cold boot.
MEDOS_SKIP_REFERENCE_WARMUP=1
"@
    Set-Content -Path $stageEnv -Value $envContent -Encoding ASCII
    Write-Host "  Wrote sanitized .env (no API keys, fresh session secret)" -ForegroundColor Green
}

# Size report
$sizeGB = [math]::Round((Get-ChildItem $stage -Recurse -ErrorAction SilentlyContinue |
    Measure-Object Length -Sum).Sum / 1GB, 2)
Write-Host "  Staged size: $sizeGB GB" -ForegroundColor Green

Write-Host "  Compressing to $zip ..." -ForegroundColor Cyan
if (Test-Path $zip) { Remove-Item $zip -Force }
# Use Compress-Archive - slower than 7z but no external dep
Compress-Archive -Path "$stage\*" -DestinationPath $zip -CompressionLevel Optimal

$zipGB = [math]::Round((Get-Item $zip).Length / 1GB, 2)
Write-Host ""
Write-Host "  Release ready:" -ForegroundColor Green
Write-Host "    $zip  ($zipGB GB)" -ForegroundColor White
Write-Host ""
Write-Host "  Cleaning stage..." -ForegroundColor DarkGray
Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "  Done." -ForegroundColor Green
