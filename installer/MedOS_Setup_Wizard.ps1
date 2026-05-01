#Requires -Version 5
<#
.SYNOPSIS
    Graphical MedOS setup wizard.

.DESCRIPTION
    This script is packaged into MedOS_Setup.exe. It gives a visible,
    step-by-step installation flow for non-technical users:
    inspect files, install Python/Node, install dependencies, build, create
    shortcuts, open firewall ports, start MedOS, and show health checks.
#>

[CmdletBinding()]
param(
    [string]$PayloadZip = "",
    [string]$PayloadRoot = "",
    [string]$InstallRoot = "C:\MedOS"
)

$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

function Test-Admin {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($id)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Persist-And-Elevate {
    if (Test-Admin) { return }

    $persist = Join-Path $env:TEMP ("MedOS_Setup_" + [guid]::NewGuid().ToString("N"))
    New-Item -ItemType Directory -Path $persist -Force | Out-Null
    $scriptCopy = Join-Path $persist "MedOS_Setup_Wizard.ps1"
    Copy-Item -LiteralPath $PSCommandPath -Destination $scriptCopy -Force

    $args = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$scriptCopy`"", "-InstallRoot", "`"$InstallRoot`"")
    if ($PayloadZip) {
        $zipCopy = Join-Path $persist "MedOS_payload.zip"
        Copy-Item -LiteralPath $PayloadZip -Destination $zipCopy -Force
        $args += @("-PayloadZip", "`"$zipCopy`"")
    } elseif ($PayloadRoot) {
        $args += @("-PayloadRoot", "`"$PayloadRoot`"")
    }

    Start-Process -FilePath "powershell.exe" -ArgumentList $args -Verb RunAs | Out-Null
    [System.Windows.Forms.MessageBox]::Show(
        "MedOS Setup needs administrator permission. Continue in the new administrator window.",
        "MedOS Setup",
        [System.Windows.Forms.MessageBoxButtons]::OK,
        [System.Windows.Forms.MessageBoxIcon]::Information
    ) | Out-Null
    exit 0
}

Persist-And-Elevate

function Resolve-PayloadRoot {
    if ($PayloadRoot -and (Test-Path $PayloadRoot)) {
        return (Resolve-Path $PayloadRoot).Path
    }

    if ($PayloadZip -and (Test-Path $PayloadZip)) {
        $extract = Join-Path $env:TEMP ("MedOS_Payload_" + [guid]::NewGuid().ToString("N"))
        New-Item -ItemType Directory -Path $extract -Force | Out-Null
        Expand-Archive -LiteralPath $PayloadZip -DestinationPath $extract -Force
        return $extract
    }

    if (Test-Path (Join-Path $PSScriptRoot "app\package.json")) {
        return $PSScriptRoot
    }

    $parent = Split-Path $PSScriptRoot -Parent
    if ($parent -and (Test-Path (Join-Path $parent "app\package.json"))) {
        return $parent
    }

    return $PSScriptRoot
}

function Quote-Cmd {
    param([string]$Value)
    return '"' + ($Value -replace '"', '\"') + '"'
}

function Refresh-Path {
    $machine = [Environment]::GetEnvironmentVariable("Path", "Machine")
    $user = [Environment]::GetEnvironmentVariable("Path", "User")
    $env:Path = "$machine;$user"
}

function Test-PythonCandidate {
    param([string]$FilePath, [string[]]$Prefix = @())
    try {
        $out = & $FilePath @Prefix -c "import sys; print(sys.executable)" 2>&1
        if ($LASTEXITCODE -eq 0 -and $out) {
            return [pscustomobject]@{ FilePath = $FilePath; Prefix = $Prefix; Description = (($out | Select-Object -First 1) -as [string]) }
        }
    } catch { }
    return $null
}

function Get-PythonRuntime {
    Refresh-Path
    $py = Get-Command py -ErrorAction SilentlyContinue
    if ($py) {
        foreach ($ver in @("-3.12", "-3.11", "-3")) {
            $candidate = Test-PythonCandidate -FilePath $py.Source -Prefix @($ver)
            if ($candidate) { return $candidate }
        }
    }

    foreach ($path in @(
        "$env:LocalAppData\Programs\Python\Python312\python.exe",
        "$env:LocalAppData\Programs\Python\Python311\python.exe",
        "$env:ProgramFiles\Python312\python.exe",
        "$env:ProgramFiles\Python311\python.exe",
        "${env:ProgramFiles(x86)}\Python312\python.exe",
        "${env:ProgramFiles(x86)}\Python311\python.exe"
    )) {
        if ($path -and (Test-Path $path)) {
            $candidate = Test-PythonCandidate -FilePath $path
            if ($candidate) { return $candidate }
        }
    }

    foreach ($name in @("python", "python3")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) {
            $candidate = Test-PythonCandidate -FilePath $cmd.Source
            if ($candidate) { return $candidate }
        }
    }
    return $null
}

function Get-NpmRuntime {
    Refresh-Path
    foreach ($name in @("npm.cmd", "npm")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
    }
    foreach ($path in @("$env:ProgramFiles\nodejs\npm.cmd", "${env:ProgramFiles(x86)}\nodejs\npm.cmd")) {
        if ($path -and (Test-Path $path)) { return $path }
    }
    return $null
}

function New-Shortcut {
    param([string]$Name, [string]$TargetPath, [string]$WorkingDirectory, [string]$IconPath)
    $desktop = [Environment]::GetFolderPath("Desktop")
    $shortcutPath = Join-Path $desktop "$Name.lnk"
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut($shortcutPath)
    $shortcut.TargetPath = $TargetPath
    $shortcut.WorkingDirectory = $WorkingDirectory
    if ($IconPath -and (Test-Path $IconPath)) { $shortcut.IconLocation = $IconPath }
    $shortcut.Save()
    return $shortcutPath
}

function Wait-HttpOk {
    param([string]$Url, [int]$Seconds)
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
            if ($r.StatusCode -ge 200 -and $r.StatusCode -lt 500) { return $true }
        } catch { }
        Start-Sleep -Seconds 2
        [System.Windows.Forms.Application]::DoEvents()
    }
    return $false
}

$script:Form = New-Object System.Windows.Forms.Form
$script:Form.Text = "MedOS Setup"
$script:Form.Size = New-Object System.Drawing.Size(920, 680)
$script:Form.StartPosition = "CenterScreen"
$script:Form.MinimumSize = New-Object System.Drawing.Size(860, 620)

$title = New-Object System.Windows.Forms.Label
$title.Text = "MedOS Setup"
$title.Font = New-Object System.Drawing.Font("Segoe UI", 20, [System.Drawing.FontStyle]::Bold)
$title.AutoSize = $true
$title.Location = New-Object System.Drawing.Point(18, 14)
$script:Form.Controls.Add($title)

$subtitle = New-Object System.Windows.Forms.Label
$subtitle.Text = "Step-by-step installer for a new Windows PC"
$subtitle.Font = New-Object System.Drawing.Font("Segoe UI", 10)
$subtitle.AutoSize = $true
$subtitle.Location = New-Object System.Drawing.Point(22, 55)
$script:Form.Controls.Add($subtitle)

$pathLabel = New-Object System.Windows.Forms.Label
$pathLabel.Text = "Install folder"
$pathLabel.AutoSize = $true
$pathLabel.Location = New-Object System.Drawing.Point(22, 93)
$script:Form.Controls.Add($pathLabel)

$installBox = New-Object System.Windows.Forms.TextBox
$installBox.Text = $InstallRoot
$installBox.Location = New-Object System.Drawing.Point(110, 88)
$installBox.Size = New-Object System.Drawing.Size(610, 24)
$script:Form.Controls.Add($installBox)

$browseButton = New-Object System.Windows.Forms.Button
$browseButton.Text = "Browse"
$browseButton.Location = New-Object System.Drawing.Point(732, 87)
$browseButton.Size = New-Object System.Drawing.Size(75, 27)
$browseButton.Add_Click({
    $dlg = New-Object System.Windows.Forms.FolderBrowserDialog
    $dlg.Description = "Choose where MedOS should be installed"
    $dlg.SelectedPath = $installBox.Text
    if ($dlg.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) {
        $installBox.Text = $dlg.SelectedPath
    }
})
$script:Form.Controls.Add($browseButton)

$autoInstall = New-Object System.Windows.Forms.CheckBox
$autoInstall.Text = "Install missing Python and Node.js automatically with winget"
$autoInstall.Checked = $true
$autoInstall.AutoSize = $true
$autoInstall.Location = New-Object System.Drawing.Point(110, 120)
$script:Form.Controls.Add($autoInstall)

$startAfter = New-Object System.Windows.Forms.CheckBox
$startAfter.Text = "Start MedOS after setup"
$startAfter.Checked = $true
$startAfter.AutoSize = $true
$startAfter.Location = New-Object System.Drawing.Point(110, 145)
$script:Form.Controls.Add($startAfter)

$steps = @(
    "Inspect package and folder",
    "Install/check Python",
    "Install/check Node.js",
    "Create folders and .env",
    "Install Python dependencies",
    "Install Node packages and build",
    "Create desktop shortcuts",
    "Open firewall ports",
    "Start and health check"
)

$stepList = New-Object System.Windows.Forms.ListView
$stepList.View = [System.Windows.Forms.View]::Details
$stepList.FullRowSelect = $true
$stepList.GridLines = $true
$stepList.Location = New-Object System.Drawing.Point(22, 180)
$stepList.Size = New-Object System.Drawing.Size(360, 360)
[void]$stepList.Columns.Add("Step", 250)
[void]$stepList.Columns.Add("Status", 90)
foreach ($step in $steps) {
    $item = New-Object System.Windows.Forms.ListViewItem($step)
    [void]$item.SubItems.Add("Waiting")
    [void]$stepList.Items.Add($item)
}
$script:Form.Controls.Add($stepList)

$logBox = New-Object System.Windows.Forms.RichTextBox
$logBox.Location = New-Object System.Drawing.Point(400, 180)
$logBox.Size = New-Object System.Drawing.Size(480, 360)
$logBox.ReadOnly = $true
$logBox.Font = New-Object System.Drawing.Font("Consolas", 9)
$script:Form.Controls.Add($logBox)

$progress = New-Object System.Windows.Forms.ProgressBar
$progress.Location = New-Object System.Drawing.Point(22, 555)
$progress.Size = New-Object System.Drawing.Size(858, 18)
$progress.Minimum = 0
$progress.Maximum = $steps.Count
$script:Form.Controls.Add($progress)

$installButton = New-Object System.Windows.Forms.Button
$installButton.Text = "Install MedOS"
$installButton.Location = New-Object System.Drawing.Point(600, 590)
$installButton.Size = New-Object System.Drawing.Size(130, 34)
$script:Form.Controls.Add($installButton)

$openFolderButton = New-Object System.Windows.Forms.Button
$openFolderButton.Text = "Open Folder"
$openFolderButton.Location = New-Object System.Drawing.Point(738, 590)
$openFolderButton.Size = New-Object System.Drawing.Size(100, 34)
$openFolderButton.Add_Click({
    if (Test-Path $installBox.Text) { Start-Process $installBox.Text }
})
$script:Form.Controls.Add($openFolderButton)

$closeButton = New-Object System.Windows.Forms.Button
$closeButton.Text = "Close"
$closeButton.Location = New-Object System.Drawing.Point(22, 590)
$closeButton.Size = New-Object System.Drawing.Size(90, 34)
$closeButton.Add_Click({ $script:Form.Close() })
$script:Form.Controls.Add($closeButton)

function Log {
    param([string]$Message)
    $stamp = Get-Date -Format "HH:mm:ss"
    $logBox.AppendText("[$stamp] $Message`r`n")
    $logBox.SelectionStart = $logBox.TextLength
    $logBox.ScrollToCaret()
    [System.Windows.Forms.Application]::DoEvents()
}

function Set-Step {
    param([string]$Step, [string]$Status)
    foreach ($item in $stepList.Items) {
        if ($item.Text -eq $Step) {
            $item.SubItems[1].Text = $Status
            if ($Status -eq "OK") { $item.BackColor = [System.Drawing.Color]::FromArgb(225, 245, 234) }
            elseif ($Status -eq "WARN") { $item.BackColor = [System.Drawing.Color]::FromArgb(255, 248, 220) }
            elseif ($Status -eq "FAIL") { $item.BackColor = [System.Drawing.Color]::FromArgb(255, 230, 230) }
            elseif ($Status -eq "Running") { $item.BackColor = [System.Drawing.Color]::FromArgb(226, 239, 255) }
            break
        }
    }
    [System.Windows.Forms.Application]::DoEvents()
}

function Run-Cmd {
    param([string]$Command, [string]$WorkingDirectory = "")
    Log "> $Command"
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = "cmd.exe"
    $psi.Arguments = "/d /c $Command 2>&1"
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.CreateNoWindow = $true
    if ($WorkingDirectory) { $psi.WorkingDirectory = $WorkingDirectory }
    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()
    while (-not $proc.StandardOutput.EndOfStream) {
        $line = $proc.StandardOutput.ReadLine()
        if ($line) { Log $line }
    }
    $proc.WaitForExit()
    if ($proc.ExitCode -ne 0) {
        throw "Command failed with exit code $($proc.ExitCode): $Command"
    }
}

function Run-Robocopy {
    param([string]$Source, [string]$Destination)
    $excludeDirs = ".git .venv venv node_modules .next __pycache__ .idea .claude archive test-results"
    $excludeFiles = "*.log *.pid *.err *.pyc *.pyo *.tmp *.sqlite3 *.sqlite3-shm *.sqlite3-wal tsconfig.tsbuildinfo"
    $cmd = "robocopy $(Quote-Cmd $Source) $(Quote-Cmd $Destination) /E /R:1 /W:1 /XD $excludeDirs /XF $excludeFiles"
    Log "> $cmd"
    & robocopy $Source $Destination /E /R:1 /W:1 /XD .git .venv venv node_modules .next __pycache__ .idea .claude archive test-results /XF *.log *.pid *.err *.pyc *.pyo *.tmp *.sqlite3 *.sqlite3-shm *.sqlite3-wal tsconfig.tsbuildinfo | ForEach-Object { Log $_ }
    $code = $LASTEXITCODE
    if ($code -gt 7) { throw "robocopy failed with exit code $code" }
}

function Invoke-PythonDirect {
    param([object]$Python, [string[]]$Arguments)
    Log "> $($Python.FilePath) $($Python.Prefix + $Arguments -join ' ')"
    & $Python.FilePath @($Python.Prefix + $Arguments)
    if ($LASTEXITCODE -ne 0) { throw "Python command failed" }
}

function Install-WingetPackage {
    param([string]$Id, [string]$Name)
    if (-not $autoInstall.Checked) {
        Start-Process "https://learn.microsoft.com/windows/package-manager/winget/"
        throw "$Name is missing. Install it manually, then run MedOS Setup again."
    }
    $winget = Get-Command winget -ErrorAction SilentlyContinue
    if (-not $winget) {
        Start-Process "https://apps.microsoft.com/detail/9nblggh4nns1"
        throw "winget is missing. Install App Installer from Microsoft Store, then run MedOS Setup again."
    }
    Run-Cmd "$(Quote-Cmd $($winget.Source)) install --id $Id -e --accept-package-agreements --accept-source-agreements --silent"
    Refresh-Path
}

function Normalize-BackendEnv {
    param([string]$Root)
    $envFile = Join-Path $Root "app\backend\.env"
    if (-not (Test-Path $envFile)) { return }
    $map = [ordered]@{
        "LIBRARY_PATH" = (Join-Path $Root "data\books") -replace "\\", "/"
        "HARRISONS_PATH" = (Join-Path $Root "app\public\cliniccons_disease_database.json") -replace "\\", "/"
        "UTD_DB_PATH" = (Join-Path $Root "data\uptodate") -replace "\\", "/"
        "AMBOSS_DIR" = (Join-Path $Root "data\amboss") -replace "\\", "/"
        "STEP1_DB_PATH" = (Join-Path $Root "data\uworld\STEP-1-2026-march\uworldSTEP1-2026-march.db") -replace "\\", "/"
        "STEP2_DB_PATH" = (Join-Path $Root "data\uworld\STEP2-2026-march\uworldSTEP2-2026-march.db") -replace "\\", "/"
        "STEP3_DB_PATH" = (Join-Path $Root "data\uworld\STEP2-2026-march\STEP3-2026-march\uworldSTEP3-2026-march.db") -replace "\\", "/"
        "VECTORSTORE_PATH" = (Join-Path $Root "data\faiss\books_v1") -replace "\\", "/"
        "ANATOMY_DEFS_PATH" = (Join-Path $Root "data\anatomy") -replace "\\", "/"
        "GLOSSARY_DB" = (Join-Path $Root "data\glossary.db") -replace "\\", "/"
        "CONCEPT_LINKS_DB" = (Join-Path $Root "data\concept_links.sqlite") -replace "\\", "/"
        "DRUG_REF_DB" = (Join-Path $Root "data\drug_reference.sqlite") -replace "\\", "/"
        "LEXI_CALC_DIR" = (Join-Path $Root "data\Lexi\calc") -replace "\\", "/"
        "LEXI_CALC_DB" = (Join-Path $Root "data\Lexi\calc\calc.sqlite") -replace "\\", "/"
        "FAISS_DIR" = (Join-Path $Root "data\faiss") -replace "\\", "/"
        "BM25_DIR" = (Join-Path $Root "data\bm25") -replace "\\", "/"
        "MODELS_DIR" = (Join-Path $Root "models") -replace "\\", "/"
    }
    $lines = Get-Content $envFile
    $updated = foreach ($line in $lines) {
        if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=') {
            $key = $Matches[1]
            if ($map.Contains($key)) { "$key=$($map[$key])"; continue }
        }
        $line
    }
    Set-Content -Path $envFile -Value $updated -Encoding UTF8
}

function Inspect-Install {
    param([string]$Root)
    $required = @("app\package.json", "app\backend\requirements.txt", "START.bat", "STOP.bat", "medos.ico")
    foreach ($rel in $required) {
        $path = Join-Path $Root $rel
        if (Test-Path $path) { Log "Found $rel" } else { throw "Missing required file: $rel" }
    }
    $optional = @(
        "data\uptodate",
        "data\amboss",
        "data\uworld",
        "data\drug_reference.sqlite",
        "data\glossary.db",
        "data\concept_links.sqlite",
        "data\Lexi\calc\calc.sqlite",
        "data\faiss\books_v1",
        "models"
    )
    foreach ($rel in $optional) {
        $path = Join-Path $Root $rel
        if (Test-Path $path) { Log "Optional data present: $rel" } else { Log "Optional data missing: $rel" }
    }
    $books = Get-ChildItem -Path (Join-Path $Root "data\books") -Filter *.pdf -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1001
    if ($books) { Log "Books detected: at least $($books.Count) PDF files" } else { Log "Books not detected. Add them later from the Books page." }
}

function Run-Install {
    $installButton.Enabled = $false
    $InstallRoot = $installBox.Text.Trim()
    if (-not $InstallRoot) { throw "Install folder is required." }
    $payload = Resolve-PayloadRoot
    $progress.Value = 0

    try {
        Set-Step "Inspect package and folder" "Running"
        Log "Payload: $payload"
        Log "Install folder: $InstallRoot"
        New-Item -ItemType Directory -Path $InstallRoot -Force | Out-Null
        if ((Resolve-Path $payload).Path -ne (Resolve-Path $InstallRoot).Path) {
            Log "Copying MedOS files to install folder..."
            Run-Robocopy -Source $payload -Destination $InstallRoot
        } else {
            Log "Installer is running from the install folder."
        }
        Inspect-Install -Root $InstallRoot
        Set-Step "Inspect package and folder" "OK"
        $progress.Value = 1

        Set-Step "Install/check Python" "Running"
        $python = Get-PythonRuntime
        if (-not $python) {
            Install-WingetPackage -Id "Python.Python.3.12" -Name "Python 3.12"
            $python = Get-PythonRuntime
        }
        if (-not $python) {
            Start-Process "https://www.python.org/downloads/windows/"
            throw "Python is missing. Install Python with Add python.exe to PATH, then run setup again."
        }
        Log "Python found: $($python.Description)"
        Set-Step "Install/check Python" "OK"
        $progress.Value = 2

        Set-Step "Install/check Node.js" "Running"
        $npm = Get-NpmRuntime
        if (-not $npm) {
            Install-WingetPackage -Id "OpenJS.NodeJS.LTS" -Name "Node.js LTS"
            $npm = Get-NpmRuntime
        }
        if (-not $npm) {
            Start-Process "https://nodejs.org/en/download"
            throw "Node.js is missing. Install Node.js LTS, then run setup again."
        }
        Log "npm found: $npm"
        Set-Step "Install/check Node.js" "OK"
        $progress.Value = 3

        Set-Step "Create folders and .env" "Running"
        foreach ($dir in @("data", "models", "data\faiss", "data\bm25", "data\anatomy", "data\books", "data\Lexi", "data\ao")) {
            New-Item -ItemType Directory -Path (Join-Path $InstallRoot $dir) -Force | Out-Null
        }
        $envFile = Join-Path $InstallRoot "app\backend\.env"
        $envExample = Join-Path $InstallRoot "app\backend\.env.example"
        if (-not (Test-Path $envFile) -and (Test-Path $envExample)) {
            Copy-Item $envExample $envFile
            Log "Created app\backend\.env"
        }
        Normalize-BackendEnv -Root $InstallRoot
        Set-Step "Create folders and .env" "OK"
        $progress.Value = 4

        Set-Step "Install Python dependencies" "Running"
        $venvRoot = Join-Path $InstallRoot ".venv"
        $venvPython = Join-Path $venvRoot "Scripts\python.exe"
        if (-not (Test-Path $venvPython)) {
            if (Test-Path $venvRoot) {
                Log "Removing incomplete virtualenv."
                Remove-Item -LiteralPath $venvRoot -Recurse -Force
            }
            Invoke-PythonDirect -Python $python -Arguments @("-m", "venv", $venvRoot)
        }
        if (-not (Test-Path $venvPython)) { throw "Could not create Python virtual environment." }
        Run-Cmd "$(Quote-Cmd $venvPython) -m pip install --upgrade pip setuptools wheel"
        Run-Cmd "$(Quote-Cmd $venvPython) -m pip install -r $(Quote-Cmd (Join-Path $InstallRoot 'app\backend\requirements.txt'))"
        Set-Step "Install Python dependencies" "OK"
        $progress.Value = 5

        Set-Step "Install Node packages and build" "Running"
        Run-Cmd "$(Quote-Cmd $npm) install" -WorkingDirectory (Join-Path $InstallRoot "app")
        Run-Cmd "$(Quote-Cmd $npm) run build" -WorkingDirectory (Join-Path $InstallRoot "app")
        Set-Step "Install Node packages and build" "OK"
        $progress.Value = 6

        Set-Step "Create desktop shortcuts" "Running"
        $icon = Join-Path $InstallRoot "medos.ico"
        Log "Shortcut: $(New-Shortcut -Name 'MedOS' -TargetPath (Join-Path $InstallRoot 'START.bat') -WorkingDirectory $InstallRoot -IconPath $icon)"
        Log "Shortcut: $(New-Shortcut -Name 'MedOS Stop' -TargetPath (Join-Path $InstallRoot 'STOP.bat') -WorkingDirectory $InstallRoot -IconPath $icon)"
        Log "Shortcut: $(New-Shortcut -Name 'MedOS Dev' -TargetPath (Join-Path $InstallRoot 'START_DEV.bat') -WorkingDirectory $InstallRoot -IconPath $icon)"
        Set-Step "Create desktop shortcuts" "OK"
        $progress.Value = 7

        Set-Step "Open firewall ports" "Running"
        foreach ($rule in @(@("MedOS Frontend 3000", 3000), @("MedOS Backend 8002", 8002))) {
            $name = [string]$rule[0]
            $port = [int]$rule[1]
            if (-not (Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue)) {
                New-NetFirewallRule -DisplayName $name -Direction Inbound -Action Allow -Protocol TCP -LocalPort $port -Profile Private | Out-Null
                Log "Opened TCP $port"
            } else {
                Log "Firewall rule exists for TCP $port"
            }
        }
        Set-Step "Open firewall ports" "OK"
        $progress.Value = 8

        Set-Step "Start and health check" "Running"
        if ($startAfter.Checked) {
            & (Join-Path $InstallRoot "START.bat")
            $backendOk = Wait-HttpOk -Url "http://127.0.0.1:8002/health" -Seconds 90
            $frontendOk = Wait-HttpOk -Url "http://127.0.0.1:3000" -Seconds 120
            if ($backendOk) { Log "Backend health check passed." } else { Log "Backend did not answer yet. Check app\backend.err." }
            if ($frontendOk) { Log "Frontend health check passed." } else { Log "Frontend did not answer yet. Check app\frontend.err." }
            Start-Process "http://127.0.0.1:3000"
            if (-not ($backendOk -and $frontendOk)) { Set-Step "Start and health check" "WARN" } else { Set-Step "Start and health check" "OK" }
        } else {
            Log "Skipped start by user choice."
            Set-Step "Start and health check" "OK"
        }
        $progress.Value = 9

        [System.Windows.Forms.MessageBox]::Show(
            "MedOS setup is complete. Desktop shortcuts were created.",
            "MedOS Setup",
            [System.Windows.Forms.MessageBoxButtons]::OK,
            [System.Windows.Forms.MessageBoxIcon]::Information
        ) | Out-Null
    } catch {
        Log "ERROR: $($_.Exception.Message)"
        foreach ($item in $stepList.Items) {
            if ($item.SubItems[1].Text -eq "Running") { $item.SubItems[1].Text = "FAIL"; $item.BackColor = [System.Drawing.Color]::FromArgb(255, 230, 230) }
        }
        [System.Windows.Forms.MessageBox]::Show(
            "Setup stopped: $($_.Exception.Message)`r`n`r`nThe log window shows the exact failed step.",
            "MedOS Setup",
            [System.Windows.Forms.MessageBoxButtons]::OK,
            [System.Windows.Forms.MessageBoxIcon]::Error
        ) | Out-Null
    } finally {
        $installButton.Enabled = $true
    }
}

$installButton.Add_Click({ Run-Install })

Log "Ready. Click Install MedOS."
Log "If Python or Node.js is missing, setup will use winget or show the manual download link."
[void]$script:Form.ShowDialog()
