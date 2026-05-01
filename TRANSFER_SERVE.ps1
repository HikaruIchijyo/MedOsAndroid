#Requires -Version 5
<#
.SYNOPSIS
    Start the MedOS LAN transfer server on the current (old) computer.

.DESCRIPTION
    Serves data\, models\, and app\backend\.env over HTTP so the new
    computer can pull them with TRANSFER_PULL.ps1.

.EXAMPLE
    .\TRANSFER_SERVE.ps1
#>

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
Write-Host "Press Ctrl+C to stop when the transfer is finished." -ForegroundColor DarkGray
Write-Host ""

& $PythonExe $ServerScript
