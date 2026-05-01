#Requires -Version 5
<#
.SYNOPSIS
    Pull MedOS data from another computer on the same network.

.DESCRIPTION
    Connects to the transfer server running on the old computer,
    downloads data\, models\, and app\backend\.env into this repo.
    Skips files that already exist with the correct size.
    Resumes partially downloaded files automatically.

.EXAMPLE
    .\TRANSFER_PULL.ps1 -From 192.168.1.42

.EXAMPLE
    .\TRANSFER_PULL.ps1 -From 192.168.1.42 -Port 9876

.EXAMPLE
    .\TRANSFER_PULL.ps1 -From 192.168.1.42 -NoNormalizeEnvPaths
#>

[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$From,

    [int]$Port = 9876,

    [string]$MedosRoot = $PSScriptRoot,

    [switch]$NoNormalizeEnvPaths
)

$ErrorActionPreference = "Stop"
$Root    = (Resolve-Path $MedosRoot).Path
$baseUrl = "http://${From}:${Port}"

function ConvertTo-UrlPath {
    param([string]$Path)
    (($Path -split "/") | ForEach-Object { [System.Uri]::EscapeDataString($_) }) -join "/"
}

function ConvertTo-EnvPath {
    param([string]$RelativePath)
    (Join-Path $Root $RelativePath) -replace "\\", "/"
}

function Normalize-BackendEnvPaths {
    $envFile = Join-Path $Root "app\backend\.env"
    if (-not (Test-Path $envFile)) {
        return
    }

    $pathMap = [ordered]@{
        "LIBRARY_PATH"       = ConvertTo-EnvPath "data\books"
        "HARRISONS_PATH"     = ConvertTo-EnvPath "app\public\cliniccons_disease_database.json"
        "UTD_DB_PATH"        = ConvertTo-EnvPath "data\uptodate"
        "AMBOSS_DIR"         = ConvertTo-EnvPath "data\amboss"
        "STEP1_DB_PATH"      = ConvertTo-EnvPath "data\uworld\STEP-1-2026-march\uworldSTEP1-2026-march.db"
        "STEP2_DB_PATH"      = ConvertTo-EnvPath "data\uworld\STEP2-2026-march\uworldSTEP2-2026-march.db"
        "STEP3_DB_PATH"      = ConvertTo-EnvPath "data\uworld\STEP2-2026-march\STEP3-2026-march\uworldSTEP3-2026-march.db"
        "VECTORSTORE_PATH"   = ConvertTo-EnvPath "data\faiss\books_v1"
        "ANATOMY_DEFS_PATH"  = ConvertTo-EnvPath "data\anatomy"
        "GLOSSARY_DB"        = ConvertTo-EnvPath "data\glossary.db"
        "CONCEPT_LINKS_DB"   = ConvertTo-EnvPath "data\concept_links.sqlite"
        "DRUG_REF_DB"        = ConvertTo-EnvPath "data\drug_reference.sqlite"
        "LEXI_CALC_DIR"      = ConvertTo-EnvPath "data\Lexi\calc"
        "LEXI_CALC_DB"       = ConvertTo-EnvPath "data\Lexi\calc\calc.sqlite"
        "FAISS_DIR"          = ConvertTo-EnvPath "data\faiss"
        "BM25_DIR"           = ConvertTo-EnvPath "data\bm25"
        "MODELS_DIR"         = ConvertTo-EnvPath "models"
    }

    $changed = 0
    $lines = Get-Content $envFile
    $updated = foreach ($line in $lines) {
        if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=') {
            $key = $Matches[1]
            if ($pathMap.Contains($key)) {
                $changed++
                "$key=$($pathMap[$key])"
                continue
            }
        }
        $line
    }

    if ($changed -gt 0) {
        Set-Content -Path $envFile -Value $updated -Encoding UTF8
        Write-Host "Normalized $changed backend .env path settings for this computer." -ForegroundColor Green
    }
}

# Connectivity + manifest
Write-Host ""
Write-Host "MedOS LAN Transfer" -ForegroundColor Cyan
Write-Host "Server : $baseUrl" -ForegroundColor DarkGray
Write-Host "Target : $Root" -ForegroundColor DarkGray
Write-Host ""

try {
    $manifestResponse = Invoke-WebRequest -Uri "$baseUrl/manifest.json" `
        -UseBasicParsing -TimeoutSec 60 -ErrorAction Stop
} catch {
    Write-Host "Cannot reach transfer server at $baseUrl" -ForegroundColor Red
    Write-Host "Make sure TRANSFER_SERVE.ps1 is running on the old computer" -ForegroundColor Yellow
    Write-Host "and both computers are on the same Wi-Fi / LAN." -ForegroundColor Yellow
    exit 1
}

$parsed = $manifestResponse.Content | ConvertFrom-Json
$manifest = if ($parsed -is [array]) { $parsed } elseif ($null -eq $parsed) { @() } else { @($parsed) }

$totalSize = [long]0
foreach ($f in $manifest) {
    if ($null -ne $f.size) {
        $totalSize += [long]$f.size
    }
}
$totalFiles = $manifest.Count

Write-Host "Found $totalFiles files, $([math]::Round($totalSize / 1GB, 2)) GB total." -ForegroundColor Green
Write-Host ""

# Download loop
$downloaded   = [long]0
$skipped      = 0
$transferred  = 0
$failed       = @()

for ($i = 0; $i -lt $totalFiles; $i++) {
    $file      = $manifest[$i]
    $relPath   = $file.path -replace '/', '\'
    $localPath = Join-Path $Root $relPath

    # Prevent path traversal (arbitrary file overwrite)
    $resolvedLocalPath = [System.IO.Path]::GetFullPath($localPath)
    $rootWithSlash = if ($Root.EndsWith("\")) { $Root } else { "$Root\" }
    if (-not $resolvedLocalPath.StartsWith($rootWithSlash, [System.StringComparison]::OrdinalIgnoreCase)) {
        Write-Host "  [FAIL] Path traversal blocked: $($file.path)" -ForegroundColor Red
        $failed += $file.path
        continue
    }

    $localDir  = Split-Path $resolvedLocalPath -Parent
    $fileSize  = [long]$file.size
    $label     = "[{0,4}/{1}] {2}" -f ($i + 1), $totalFiles, $file.path

    # Skip if complete
    if (Test-Path $resolvedLocalPath) {
        $existSize = (Get-Item $resolvedLocalPath).Length
        if ($existSize -eq $fileSize) {
            $downloaded += $fileSize
            $skipped++
            Write-Progress -Id 0 -Activity "MedOS Transfer" `
                -Status ("{0:N2} GB / {1:N2} GB  ({2} skipped)" -f ($downloaded/1GB), ($totalSize/1GB), $skipped) `
                -PercentComplete ([math]::Min(100, ($downloaded / [math]::Max([long]1, $totalSize)) * 100))
            continue
        }
    }

    # Ensure directory
    if (-not (Test-Path $localDir)) {
        New-Item -ItemType Directory -Path $localDir -Force | Out-Null
    }

    $url = "$baseUrl/download/$(ConvertTo-UrlPath $file.path)"
    $fileDone = [long]0
    $fileStream = $null
    $stream = $null
    $response = $null

    try {
        $request = [System.Net.HttpWebRequest]::Create($url)
        $request.Method  = "GET"
        $request.Timeout = 30000

        # Resume support
        $startByte = [long]0
        if (Test-Path $resolvedLocalPath) {
            $startByte = (Get-Item $resolvedLocalPath).Length
            if ($startByte -gt 0 -and $startByte -lt $fileSize) {
                $request.AddRange([long]$startByte)
            } else {
                $startByte = 0
            }
        }

        $response   = $request.GetResponse()
        $stream     = $response.GetResponseStream()
        $statusCode = [int]$response.StatusCode
        if ($startByte -gt 0 -and $statusCode -eq 200) {
            # Server did not honor the range request, so overwrite instead.
            $startByte = 0
        }
        $fileMode   = if ($startByte -gt 0) { [IO.FileMode]::Append } else { [IO.FileMode]::Create }
        $fileStream = [IO.FileStream]::new($resolvedLocalPath, $fileMode)
        $buffer     = New-Object byte[] 1048576   # 1 MB
        $fileDone   = $startByte
        if ($startByte -gt 0) {
            $downloaded += $startByte
        }

        while (($read = $stream.Read($buffer, 0, $buffer.Length)) -gt 0) {
            $fileStream.Write($buffer, 0, $read)
            $fileDone    += $read
            $downloaded  += $read

            $filePct   = if ($fileSize -gt 0) { [math]::Min(100, ($fileDone / $fileSize) * 100) } else { 100 }
            $totalPct  = [math]::Min(100, ($downloaded / [math]::Max([long]1, $totalSize)) * 100)

            Write-Progress -Id 0 -Activity "MedOS Transfer" `
                -Status ("{0:N2} GB / {1:N2} GB" -f ($downloaded/1GB), ($totalSize/1GB)) `
                -PercentComplete $totalPct

            Write-Progress -Id 1 -Activity $label `
                -Status ("{0:N1} MB / {1:N1} MB" -f ($fileDone/1MB), ($fileSize/1MB)) `
                -PercentComplete $filePct
        }

        $fileStream.Close()
        $stream.Close()
        $response.Close()

        $finalSize = (Get-Item $resolvedLocalPath).Length
        if ($finalSize -ne $fileSize) {
            throw "size mismatch after download (expected $fileSize bytes, got $finalSize bytes)"
        }
        $transferred++

    } catch {
        if ($fileStream) { $fileStream.Close() }
        if ($stream) { $stream.Close() }
        if ($response) { $response.Close() }
        $failed += $file.path
        Write-Host "  [FAIL] $($file.path): $_" -ForegroundColor Red
        # Count remaining size as downloaded for progress accuracy
        $remaining = $fileSize - $fileDone
        $downloaded += $remaining
    }
}

Write-Progress -Id 0 -Activity "MedOS Transfer" -Completed
Write-Progress -Id 1 -Activity "Done" -Completed

# Summary
Write-Host ""
Write-Host "Transfer complete." -ForegroundColor Green
Write-Host "  Transferred : $transferred files" -ForegroundColor Cyan
Write-Host "  Skipped     : $skipped files (already present)" -ForegroundColor DarkGray
if ($failed.Count -gt 0) {
    Write-Host "  Failed      : $($failed.Count) files" -ForegroundColor Red
    foreach ($f in $failed) {
        Write-Host "    - $f" -ForegroundColor Red
    }
    Write-Host ""
    Write-Host "Re-run this script to retry failed files." -ForegroundColor Yellow
} else {
    New-Item -ItemType Directory -Path (Join-Path $Root "data\books") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $Root "models") -Force | Out-Null
    if (-not $NoNormalizeEnvPaths) {
        Normalize-BackendEnvPaths
    }
    Write-Host "Run .\SETUP_NEW_PC.ps1 if dependencies are not installed yet, then .\START.bat." -ForegroundColor Cyan
}
Write-Host ""
