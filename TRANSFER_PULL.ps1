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
#>

[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$From,

    [int]$Port = 9876,

    [string]$MedosRoot = $PSScriptRoot
)

$ErrorActionPreference = "Stop"
$Root    = (Resolve-Path $MedosRoot).Path
$baseUrl = "http://${From}:${Port}"

# ── Connectivity check ─────────────────────────────────────────────────────
Write-Host ""
Write-Host "MedOS LAN Transfer" -ForegroundColor Cyan
Write-Host "Server : $baseUrl" -ForegroundColor DarkGray
Write-Host "Target : $Root" -ForegroundColor DarkGray
Write-Host ""

try {
    $null = Invoke-WebRequest -Uri "$baseUrl/manifest.json" `
        -UseBasicParsing -TimeoutSec 5 -ErrorAction Stop
} catch {
    Write-Host "Cannot reach transfer server at $baseUrl" -ForegroundColor Red
    Write-Host "Make sure TRANSFER_SERVE.ps1 is running on the old computer" -ForegroundColor Yellow
    Write-Host "and both computers are on the same Wi-Fi / LAN." -ForegroundColor Yellow
    exit 1
}

# ── Get manifest ───────────────────────────────────────────────────────────
$manifest = (Invoke-WebRequest -Uri "$baseUrl/manifest.json" `
    -UseBasicParsing -TimeoutSec 10).Content | ConvertFrom-Json

$totalSize  = ($manifest | Measure-Object -Property size -Sum).Sum
$totalFiles = $manifest.Count

Write-Host "Found $totalFiles files, $([math]::Round($totalSize / 1GB, 2)) GB total." -ForegroundColor Green
Write-Host ""

# ── Download loop ──────────────────────────────────────────────────────────
$downloaded   = [long]0
$skipped      = 0
$transferred  = 0
$failed       = @()

for ($i = 0; $i -lt $totalFiles; $i++) {
    $file      = $manifest[$i]
    $relPath   = $file.path -replace '/', '\'
    $localPath = Join-Path $Root $relPath
    $localDir  = Split-Path $localPath -Parent
    $fileSize  = [long]$file.size
    $label     = "[{0,4}/{1}] {2}" -f ($i + 1), $totalFiles, $file.path

    # Skip if complete
    if (Test-Path $localPath) {
        $existSize = (Get-Item $localPath).Length
        if ($existSize -eq $fileSize) {
            $downloaded += $fileSize
            $skipped++
            Write-Progress -Id 0 -Activity "MedOS Transfer" `
                -Status ("{0:N2} GB / {1:N2} GB  ({2} skipped)" -f ($downloaded/1GB), ($totalSize/1GB), $skipped) `
                -PercentComplete ([math]::Min(100, ($downloaded / [math]::Max(1, $totalSize)) * 100))
            continue
        }
    }

    # Ensure directory
    if (-not (Test-Path $localDir)) {
        New-Item -ItemType Directory -Path $localDir -Force | Out-Null
    }

    $url = "$baseUrl/download/$($file.path)"

    try {
        $request = [System.Net.HttpWebRequest]::Create($url)
        $request.Method  = "GET"
        $request.Timeout = 30000

        # Resume support
        $startByte = [long]0
        if (Test-Path $localPath) {
            $startByte = (Get-Item $localPath).Length
            if ($startByte -gt 0 -and $startByte -lt $fileSize) {
                $request.AddRange([long]$startByte)
            } else {
                $startByte = 0
            }
        }

        $response   = $request.GetResponse()
        $stream     = $response.GetResponseStream()
        $fileMode   = if ($startByte -gt 0) { [IO.FileMode]::Append } else { [IO.FileMode]::Create }
        $fileStream = [IO.FileStream]::new($localPath, $fileMode)
        $buffer     = New-Object byte[] 1048576   # 1 MB
        $fileDone   = $startByte

        while (($read = $stream.Read($buffer, 0, $buffer.Length)) -gt 0) {
            $fileStream.Write($buffer, 0, $read)
            $fileDone    += $read
            $downloaded  += $read

            $filePct   = if ($fileSize -gt 0) { [math]::Min(100, ($fileDone / $fileSize) * 100) } else { 100 }
            $totalPct  = [math]::Min(100, ($downloaded / [math]::Max(1, $totalSize)) * 100)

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
        $transferred++

    } catch {
        if ($fileStream) { $fileStream.Close() }
        $failed += $file.path
        Write-Host "  [FAIL] $($file.path): $_" -ForegroundColor Red
        # Count remaining size as downloaded for progress accuracy
        $remaining = $fileSize - $fileDone
        $downloaded += $remaining
    }
}

Write-Progress -Id 0 -Activity "MedOS Transfer" -Completed
Write-Progress -Id 1 -Activity "Done" -Completed

# ── Summary ────────────────────────────────────────────────────────────────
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
}
Write-Host ""
