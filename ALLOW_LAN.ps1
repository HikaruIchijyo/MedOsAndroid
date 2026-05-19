#Requires -Version 5
<#
.SYNOPSIS
    Opens Windows Firewall for the three MedOS ports (3000, 8002, 4321) so
    other devices on the same Wi-Fi can reach the app. Self-elevates if
    needed. Safe to re-run.
#>
param([switch]$Silent)

# Self-elevate if not already admin
$current = [Security.Principal.WindowsIdentity]::GetCurrent()
$isAdmin = ([Security.Principal.WindowsPrincipal]$current).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Write-Host "  Requesting admin (UAC will prompt)..." -ForegroundColor Cyan
    $argList = @("-NoProfile","-ExecutionPolicy","Bypass","-File","`"$PSCommandPath`"")
    if ($Silent) { $argList += "-Silent" }
    Start-Process powershell.exe -ArgumentList $argList -Verb RunAs
    exit
}

$rules = @(
    @{ Name = "MedOS Frontend (3000)"; Port = 3000 },
    @{ Name = "MedOS Backend (8002)";  Port = 8002 },
    @{ Name = "MedOS Status (4321)";   Port = 4321 }
)

foreach ($r in $rules) {
    $existing = Get-NetFirewallRule -DisplayName $r.Name -ErrorAction SilentlyContinue
    if ($existing) {
        Write-Host "  Already allowed: $($r.Name)" -ForegroundColor DarkGray
    } else {
        New-NetFirewallRule -DisplayName $r.Name `
            -Direction Inbound -Action Allow -Protocol TCP `
            -LocalPort $r.Port -Profile Private,Domain | Out-Null
        Write-Host "  Allowed: $($r.Name)" -ForegroundColor Green
    }
}

Write-Host ""
Write-Host "  Done. Other devices on your Wi-Fi can now reach MedOS." -ForegroundColor Green
$lan = (Get-NetIPAddress -AddressFamily IPv4 |
    Where-Object { $_.InterfaceAlias -notmatch 'Loopback|WSL|vEthernet|Bluetooth' -and $_.IPAddress -notlike '169.*' -and $_.IPAddress -ne '127.0.0.1' } |
    Sort-Object { switch -Wildcard ($_.InterfaceAlias) { 'Wi-Fi*' { 0 } 'Ethernet*' { 1 } default { 2 } } } |
    Select-Object -First 1).IPAddress
if ($lan) {
    Write-Host "  Try: http://${lan}:3000" -ForegroundColor White
}
Write-Host ""
if (-not $Silent) { Read-Host "Press Enter to close" }
