#Requires -Version 5
<#
.SYNOPSIS
    Start the MedOS LAN transfer server on the current (old) computer.

.DESCRIPTION
    Serves data\, models\, and app\backend\.env over HTTP so the new
    computer can pull them with TRANSFER_PULL.ps1.

.EXAMPLE
    .\TRANSFER_SERVE.ps1

.EXAMPLE
    .\TRANSFER_SERVE.ps1 -IncludeBooks -Port 9877
#>

[CmdletBinding()]
param(
    [int]$Port = 9876,
    [switch]$IncludeBooks
)

$Root        = $PSScriptRoot
$VenvPython  = Join-Path $Root ".venv\Scripts\python.exe"
$PythonExe   = if (Test-Path $VenvPython) { $VenvPython } else { "python" }
$ServerScript = Join-Path $Root "transfer_server.py"

if (-not (Test-Path $ServerScript)) {
    Write-Host "Missing $ServerScript" -ForegroundColor Red
    exit 1
}

Write-Host ""
Write-Host "Starting MedOS transfer server..." -ForegroundColor Cyan
Write-Host "Port: $Port" -ForegroundColor DarkGray
if ($IncludeBooks) {
    Write-Host "Books: included" -ForegroundColor Yellow
    $env:MEDOS_TRANSFER_INCLUDE_BOOKS = "1"
} else {
    Write-Host "Books: excluded (add books later under data\books)" -ForegroundColor DarkGray
    Remove-Item Env:\MEDOS_TRANSFER_INCLUDE_BOOKS -ErrorAction SilentlyContinue
}
Write-Host "Press Ctrl+C to stop when the transfer is finished." -ForegroundColor DarkGray
Write-Host ""

$env:MEDOS_TRANSFER_PORT = [string]$Port
& $PythonExe $ServerScript
