#Requires -Version 5
<#
.SYNOPSIS
    Build dist\MedOS_Setup.exe using a local Windows bootstrapper.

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

function Get-CSharpCompiler {
    $cmd = Get-Command "csc.exe" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    $candidates = @(
        (Join-Path $env:WINDIR "Microsoft.NET\Framework64\v4.0.30319\csc.exe"),
        (Join-Path $env:WINDIR "Microsoft.NET\Framework\v4.0.30319\csc.exe")
    )
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }
    throw "C# compiler not found. This Windows PC needs the built-in .NET Framework compiler to build MedOS_Setup.exe."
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

function Write-BootstrapperSource {
    param([string]$Path)
    $source = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Windows.Forms;

internal static class Program
{
    private static readonly byte[] Marker = Encoding.ASCII.GetBytes("MEDOS_SFX_PAYLOAD_V1");

    [STAThread]
    private static int Main()
    {
        try
        {
            string exePath = Process.GetCurrentProcess().MainModule.FileName;
            string root = Path.Combine(Path.GetTempPath(), "MedOS_Setup_" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(root);

            string zipPath = Path.Combine(root, "package.zip");
            ExtractPayload(exePath, zipPath);

            string filesDir = Path.Combine(root, "files");
            string launchScript = Path.Combine(root, "launch.ps1");
            File.WriteAllText(launchScript, BuildLaunchScript(zipPath, filesDir), Encoding.UTF8);

            string powerShell = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.System),
                "WindowsPowerShell\\v1.0\\powershell.exe");
            if (!File.Exists(powerShell))
            {
                powerShell = "powershell.exe";
            }

            ProcessStartInfo psi = new ProcessStartInfo();
            psi.FileName = powerShell;
            psi.Arguments = "-NoProfile -ExecutionPolicy Bypass -File " + QuoteArg(launchScript);
            psi.WorkingDirectory = root;
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            Process.Start(psi);
            return 0;
        }
        catch (Exception ex)
        {
            MessageBox.Show(
                "MedOS Setup could not start.\r\n\r\n" + ex.Message,
                "MedOS Setup",
                MessageBoxButtons.OK,
                MessageBoxIcon.Error);
            return 1;
        }
    }

    private static string BuildLaunchScript(string zipPath, string filesDir)
    {
        return
            "$ErrorActionPreference = 'Stop'\r\n" +
            "$zip = " + PsSingle(zipPath) + "\r\n" +
            "$files = " + PsSingle(filesDir) + "\r\n" +
            "New-Item -ItemType Directory -Path $files -Force | Out-Null\r\n" +
            "Expand-Archive -LiteralPath $zip -DestinationPath $files -Force\r\n" +
            "$run = Join-Path $files 'run_setup.cmd'\r\n" +
            "Start-Process -FilePath $env:ComSpec -ArgumentList @('/c', ('\"' + $run + '\"')) -WorkingDirectory $files\r\n";
    }

    private static string PsSingle(string value)
    {
        return "'" + value.Replace("'", "''") + "'";
    }

    private static string QuoteArg(string value)
    {
        return "\"" + value.Replace("\"", "\\\"") + "\"";
    }

    private static void ExtractPayload(string exePath, string zipPath)
    {
        using (FileStream input = File.OpenRead(exePath))
        {
            int trailerLength = 8 + Marker.Length;
            if (input.Length <= trailerLength)
            {
                throw new InvalidDataException("The setup payload is missing.");
            }

            byte[] trailer = new byte[trailerLength];
            input.Seek(-trailerLength, SeekOrigin.End);
            int read = input.Read(trailer, 0, trailer.Length);
            if (read != trailer.Length)
            {
                throw new InvalidDataException("The setup payload trailer could not be read.");
            }

            for (int i = 0; i < Marker.Length; i++)
            {
                if (trailer[8 + i] != Marker[i])
                {
                    throw new InvalidDataException("The setup payload marker is invalid.");
                }
            }

            long payloadLength = BitConverter.ToInt64(trailer, 0);
            if (payloadLength <= 0 || payloadLength > input.Length - trailerLength)
            {
                throw new InvalidDataException("The setup payload length is invalid.");
            }

            input.Seek(input.Length - trailerLength - payloadLength, SeekOrigin.Begin);
            using (FileStream output = File.Create(zipPath))
            {
                CopyExactly(input, output, payloadLength);
            }
        }
    }

    private static void CopyExactly(Stream input, Stream output, long bytesToCopy)
    {
        byte[] buffer = new byte[1024 * 1024];
        long remaining = bytesToCopy;
        while (remaining > 0)
        {
            int wanted = remaining > buffer.Length ? buffer.Length : (int)remaining;
            int read = input.Read(buffer, 0, wanted);
            if (read <= 0)
            {
                throw new EndOfStreamException("The setup payload ended early.");
            }
            output.Write(buffer, 0, read);
            remaining -= read;
        }
    }
}
'@
    Set-Content -Path $Path -Value $source -Encoding ASCII
}

function Add-SfxPayload {
    param(
        [string]$BootstrapExe,
        [string]$PayloadZip,
        [string]$OutputPath
    )

    Copy-Item -LiteralPath $BootstrapExe -Destination $OutputPath -Force
    $payload = [IO.File]::ReadAllBytes($PayloadZip)
    $length = [BitConverter]::GetBytes([Int64]$payload.Length)
    $marker = [Text.Encoding]::ASCII.GetBytes("MEDOS_SFX_PAYLOAD_V1")

    $stream = [IO.File]::Open($OutputPath, [IO.FileMode]::Append, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $stream.Write($payload, 0, $payload.Length)
        $stream.Write($length, 0, $length.Length)
        $stream.Write($marker, 0, $marker.Length)
    } finally {
        $stream.Dispose()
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
$ArchiveRoot = Join-Path $BuildRoot "archive"
$HeadZip = Join-Path $BuildRoot "head.zip"
$PayloadZip = Join-Path $SfxRoot "MedOS_payload.zip"
$SfxZip = Join-Path $BuildRoot "MedOS_sfx.zip"
$BootstrapSource = Join-Path $BuildRoot "MedOS_Setup_Bootstrapper.cs"
$BootstrapExe = Join-Path $BuildRoot "MedOS_Setup_Bootstrapper.exe"

Write-Step "Preparing build folders"
Remove-Item -LiteralPath $BuildRoot -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Path $SfxRoot,$SourceRoot,$DistDir -Force | Out-Null

Write-Step "Creating source payload"
if ($UseWorkingTree) {
    Copy-FilteredTree -Source $RepoRoot -Destination $SourceRoot
} else {
    Require-Command "git" | Out-Null
    Push-Location $RepoRoot
    try {
        git archive --format=zip --output $HeadZip HEAD
        if ($LASTEXITCODE -ne 0) { throw "git archive failed" }
    } finally {
        Pop-Location
    }
    New-Item -ItemType Directory -Path $ArchiveRoot -Force | Out-Null
    Expand-Archive -LiteralPath $HeadZip -DestinationPath $ArchiveRoot -Force
    Copy-FilteredTree -Source $ArchiveRoot -Destination $SourceRoot
}
Compress-Archive -Path (Join-Path $SourceRoot "*") -DestinationPath $PayloadZip -Force

Copy-Item -LiteralPath (Join-Path $ScriptDir "run_setup.cmd") -Destination (Join-Path $SfxRoot "run_setup.cmd") -Force
Copy-Item -LiteralPath (Join-Path $ScriptDir "MedOS_Setup_Wizard.ps1") -Destination (Join-Path $SfxRoot "MedOS_Setup_Wizard.ps1") -Force
Compress-Archive -Path (Join-Path $SfxRoot "*") -DestinationPath $SfxZip -Force

Write-Step "Compiling bootstrapper"
Write-BootstrapperSource -Path $BootstrapSource
$csc = Get-CSharpCompiler
& $csc /nologo /target:winexe /platform:anycpu /optimize+ "/out:$BootstrapExe" "/reference:System.Windows.Forms.dll" $BootstrapSource
if ($LASTEXITCODE -ne 0) { throw "C# bootstrapper build failed with exit code $LASTEXITCODE" }

Write-Step "Assembling EXE"
Add-SfxPayload -BootstrapExe $BootstrapExe -PayloadZip $SfxZip -OutputPath $OutputPath
if (-not (Test-Path $OutputPath)) { throw "Expected output was not created: $OutputPath" }

$sizeMb = [math]::Round((Get-Item $OutputPath).Length / 1MB, 1)
Write-Host ""
Write-Host "Created: $OutputPath ($sizeMb MB)" -ForegroundColor Green
Write-Host "Send this EXE to the new PC and double-click it." -ForegroundColor Cyan
