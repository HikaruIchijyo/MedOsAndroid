#Requires -Version 5
<#
.SYNOPSIS
    Build dist\MedOS_Setup.exe using Windows IExpress.

.DESCRIPTION
    Creates a tracked-source payload ZIP from git HEAD, then wraps it with
    the graphical MedOS setup wizard into a self-extracting EXE.

    The EXE intentionally excludes machine-local data, models, .venv,
    node_modules, .next, logs, and secrets. Copy data separately or use the
    LAN transfer flow.
#>

[CmdletBinding()]
param(
    [string]$RepoRoot = "",
    [string]$OutputPath = "",
    [switch]$UseWorkingTree
)

$ErrorActionPreference = "Stop"
$ScriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { Split-Path -Parent $MyInvocation.MyCommand.Path }
if (-not $RepoRoot) {
    $RepoRoot = Split-Path $ScriptDir -Parent
}

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "== $Message ==" -ForegroundColor Cyan
}

function Require-Command {
    param([string]$Name)
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    if (-not $cmd) { throw "Required command not found: $Name" }
    return $cmd.Source
}

function Copy-FilteredTree {
    param([string]$Source, [string]$Destination)
    $excludeDirs = @(".git", ".venv", "venv", "node_modules", ".next", "__pycache__", ".idea", ".claude", "archive", "data", "models", "dist", "build")
    $excludeExts = @(".log", ".pid", ".err", ".pyc", ".pyo", ".tmp", ".sqlite3", ".sqlite3-shm", ".sqlite3-wal")
    New-Item -ItemType Directory -Path $Destination -Force | Out-Null

    $root = (Resolve-Path $Source).Path
    $rootWithSlash = if ($root.EndsWith("\")) { $root } else { "$root\" }
    Get-ChildItem -LiteralPath $root -Recurse -Force | ForEach-Object {
        $rel = $_.FullName.Substring($rootWithSlash.Length)
        $parts = $rel -split '[\\/]'
        if ($parts | Where-Object { $_ -in $excludeDirs }) { return }
        if (-not $_.PSIsContainer -and $_.Extension.ToLowerInvariant() -in $excludeExts) { return }
        if ($_.PSIsContainer) {
            New-Item -ItemType Directory -Path (Join-Path $Destination $rel) -Force | Out-Null
        } else {
            $target = Join-Path $Destination $rel
            New-Item -ItemType Directory -Path (Split-Path $target -Parent) -Force | Out-Null
            Copy-Item -LiteralPath $_.FullName -Destination $target -Force
        }
    }
}

$RepoRoot = (Resolve-Path $RepoRoot).Path
if (-not $OutputPath) {
    $OutputPath = Join-Path $RepoRoot "dist\MedOS_Setup.exe"
}
$OutputPath = [IO.Path]::GetFullPath($OutputPath)
$DistDir = Split-Path $OutputPath -Parent
$BuildRoot = Join-Path $RepoRoot "installer\build"
$SfxRoot = Join-Path $BuildRoot "sfx"
$SourceRoot = Join-Path $BuildRoot "source"
$PayloadZip = Join-Path $SfxRoot "MedOS_payload.zip"
$SedPath = Join-Path $BuildRoot "MedOS_Setup.sed"

Write-Step "Preparing build folders"
Remove-Item -LiteralPath $BuildRoot -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Path $SfxRoot,$SourceRoot,$DistDir -Force | Out-Null

Write-Step "Creating source payload"
if ($UseWorkingTree) {
    Copy-FilteredTree -Source $RepoRoot -Destination $SourceRoot
    Compress-Archive -Path (Join-Path $SourceRoot "*") -DestinationPath $PayloadZip -Force
} else {
    Require-Command "git" | Out-Null
    Push-Location $RepoRoot
    try {
        git archive --format=zip --output $PayloadZip HEAD
        if ($LASTEXITCODE -ne 0) { throw "git archive failed" }
    } finally {
        Pop-Location
    }
}

Copy-Item -LiteralPath (Join-Path $ScriptDir "run_setup.cmd") -Destination (Join-Path $SfxRoot "run_setup.cmd") -Force
Copy-Item -LiteralPath (Join-Path $ScriptDir "MedOS_Setup_Wizard.ps1") -Destination (Join-Path $SfxRoot "MedOS_Setup_Wizard.ps1") -Force

Write-Step "Writing IExpress config"
$sfxRootEsc = $SfxRoot.TrimEnd("\") + "\"
$outputEsc = $OutputPath
$sed = @"
[Version]
Class=IEXPRESS
SEDVersion=3
[Options]
PackagePurpose=InstallApp
ShowInstallProgramWindow=1
HideExtractAnimation=0
UseLongFileName=1
InsideCompressed=0
CAB_FixedSize=0
CAB_ResvCodeSigning=0
RebootMode=N
InstallPrompt=
DisplayLicense=
FinishMessage=
TargetName=$outputEsc
FriendlyName=MedOS Setup
AppLaunched=run_setup.cmd
PostInstallCmd=<None>
AdminQuietInstCmd=
UserQuietInstCmd=
SourceFiles=SourceFiles
[Strings]
FILE0="run_setup.cmd"
FILE1="MedOS_Setup_Wizard.ps1"
FILE2="MedOS_payload.zip"
[SourceFiles]
SourceFiles0=$sfxRootEsc
[SourceFiles0]
%FILE0%=
%FILE1%=
%FILE2%=
"@
Set-Content -Path $SedPath -Value $sed -Encoding ASCII

Write-Step "Building EXE"
$iexpress = Require-Command "iexpress.exe"
& $iexpress /N $SedPath
if ($LASTEXITCODE -ne 0) { throw "IExpress failed with exit code $LASTEXITCODE" }
if (-not (Test-Path $OutputPath)) { throw "Expected output was not created: $OutputPath" }

$sizeMb = [math]::Round((Get-Item $OutputPath).Length / 1MB, 1)
Write-Host ""
Write-Host "Created: $OutputPath ($sizeMb MB)" -ForegroundColor Green
Write-Host "Send this EXE to the new PC and double-click it." -ForegroundColor Cyan
