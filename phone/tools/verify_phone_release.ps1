[CmdletBinding()]
param(
    [string]$PhoneRoot = '',
    [switch]$ProbeFailure
)

$ErrorActionPreference = 'Stop'
if (-not $PhoneRoot) { $PhoneRoot = Split-Path -Parent $PSScriptRoot }
$javaHome = 'C:\Program Files\Android\Android Studio\jbr'
$sdkRoot = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$gradle = Join-Path $PhoneRoot 'gradlew.bat'
$adb = Join-Path $sdkRoot 'platform-tools\adb.exe'
$releaseApk = Join-Path $PhoneRoot 'app\build\outputs\apk\release\app-release.apk'
$versionTest = Join-Path $PSScriptRoot 'test_version_metadata.ps1'
$expectedSignerSha256 = 'DE04AC5E4CB531E223431ACABEE2A77CD48DCC93A9C465F8F58A5A07E76DD6F1'
$powerShellExecutable = @(
    [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName
    (Join-Path $PSHOME 'pwsh.exe')
    (Join-Path $PSHOME 'powershell.exe')
) | Select-Object -Unique | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1

function Write-Result {
    param(
        [ValidateSet('PASS', 'FAIL', 'SKIPPED')][string]$Status,
        [string]$Stage,
        [string]$Detail = ''
    )
    $suffix = if ($Detail) { " $Detail" } else { '' }
    Write-Output "$Status stage=$Stage$suffix"
}

function Invoke-Required {
    param(
        [string]$Stage,
        [string]$Executable,
        [string[]]$Arguments = @()
    )
    if (-not (Test-Path -LiteralPath $Executable -PathType Leaf)) {
        Write-Result FAIL $Stage "missing=$Executable"
        throw "Required executable is missing: $Executable"
    }
    & $Executable @Arguments
    $exitCode = $LASTEXITCODE
    if ($null -eq $exitCode) { $exitCode = 0 }
    if ($exitCode -ne 0) {
        Write-Result FAIL $Stage "exit=$exitCode"
        throw "Required stage failed: $Stage ($exitCode)"
    }
    Write-Result PASS $Stage
}

function Write-SmokeResult {
    param([string]$Root)

    $resultsRoot = Join-Path $Root 'app\build\outputs\androidTest-results\connected'
    $reports = @(
        Get-ChildItem -LiteralPath $resultsRoot -Recurse -Filter '*.xml' -File -ErrorAction SilentlyContinue
    )
    $cases = @(
        foreach ($report in $reports) {
            [xml]$document = Get-Content -LiteralPath $report.FullName -Raw
            $document.SelectNodes("//testcase[@classname='com.example.myapplication.MedOSSmokeTest']")
        }
    )
    if ($cases.Count -eq 0) {
        Write-Result FAIL 'smoke_navigation' 'reason=result_missing'
        throw 'MedOS smoke result was not produced.'
    }
    $failed = @($cases | Where-Object {
        $_.SelectSingleNode('failure') -or $_.SelectSingleNode('error')
    }).Count
    if ($failed -gt 0) {
        Write-Result FAIL 'smoke_navigation' "failed=$failed total=$($cases.Count)"
        throw 'MedOS smoke journey failed.'
    }
    $skipped = @($cases | Where-Object { $_.SelectSingleNode('skipped') }).Count
    if ($skipped -gt 0) {
        Write-Result SKIPPED 'smoke_navigation' "reason=offline_fixture_missing skipped=$skipped total=$($cases.Count)"
    } else {
        Write-Result PASS 'smoke_navigation' "total=$($cases.Count)"
    }
}

try {
    if (-not $powerShellExecutable) {
        Write-Result FAIL 'powershell_runtime' "root=$PSHOME"
        throw 'No PowerShell child executable is available.'
    }
    if ($ProbeFailure) {
        Invoke-Required -Stage 'failure_probe' -Executable $powerShellExecutable -Arguments @('-NoProfile', '-Command', 'exit 23')
        throw 'Failure probe unexpectedly returned success.'
    }

    if (-not (Test-Path -LiteralPath $javaHome -PathType Container)) {
        Write-Result FAIL 'java_home' "missing=$javaHome"
        throw "Android Studio JBR is missing: $javaHome"
    }
    $env:JAVA_HOME = $javaHome
    $env:Path = "$javaHome\bin;$env:Path"

    Invoke-Required -Stage 'version_metadata' -Executable $powerShellExecutable `
        -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $versionTest)
    Invoke-Required -Stage 'unit' -Executable $gradle `
        -Arguments @('-p', $PhoneRoot, ':app:testDebugUnitTest', '--no-daemon', '--stacktrace')
    Invoke-Required -Stage 'lint' -Executable $gradle `
        -Arguments @('-p', $PhoneRoot, ':app:lintDebug', '--no-daemon', '--stacktrace')
    Invoke-Required -Stage 'debug_apk' -Executable $gradle `
        -Arguments @('-p', $PhoneRoot, ':app:assembleDebug', '--no-daemon', '--stacktrace')
    Invoke-Required -Stage 'android_test_compile' -Executable $gradle `
        -Arguments @('-p', $PhoneRoot, ':app:compileDebugAndroidTestKotlin', '--no-daemon', '--stacktrace')

    if (Test-Path -LiteralPath $adb -PathType Leaf) {
        $deviceOutput = @(& $adb devices)
        if ($LASTEXITCODE -ne 0) {
            Write-Result FAIL 'adb_devices' "exit=$LASTEXITCODE"
            throw 'adb device discovery failed.'
        }
        $devices = @($deviceOutput | Where-Object { $_ -match '^\S+\s+device(?:\s|$)' })
        if ($devices.Count -gt 0) {
            Write-Result PASS 'adb_device' "count=$($devices.Count)"
            Invoke-Required -Stage 'connected_android_tests' -Executable $gradle `
                -Arguments @('-p', $PhoneRoot, ':app:connectedDebugAndroidTest', '--no-daemon', '--stacktrace')
            Write-SmokeResult -Root $PhoneRoot
        } else {
            Write-Result SKIPPED 'connected_android_tests' 'reason=no_adb_device'
        }
    } else {
        Write-Result SKIPPED 'connected_android_tests' 'reason=adb_missing'
    }

    $releaseBuildStartedUtc = [DateTime]::UtcNow
    Invoke-Required -Stage 'release_apk' -Executable $gradle `
        -Arguments @('-p', $PhoneRoot, ':app:assembleRelease', '--rerun-tasks', '--no-build-cache', '--no-daemon', '--stacktrace')

    if (-not (Test-Path -LiteralPath $releaseApk -PathType Leaf)) {
        Write-Result FAIL 'release_artifact' "missing=$releaseApk"
        throw 'Release APK was not produced.'
    }
    $artifact = Get-Item -LiteralPath $releaseApk
    if ($artifact.LastWriteTimeUtc -lt $releaseBuildStartedUtc.AddSeconds(-2)) {
        Write-Result FAIL 'release_artifact' "reason=stale modified_utc=$($artifact.LastWriteTimeUtc.ToString('o'))"
        throw 'Release APK was not freshly produced by this invocation.'
    }
    Write-Result PASS 'release_artifact' "path=$($artifact.FullName) bytes=$($artifact.Length)"

    $buildToolsRoot = Join-Path $sdkRoot 'build-tools'
    if (-not (Test-Path -LiteralPath $buildToolsRoot -PathType Container)) {
        Write-Result FAIL 'build_tools' "missing=$buildToolsRoot"
        throw "Android build-tools are missing: $buildToolsRoot"
    }
    $apkSigner = Get-ChildItem -LiteralPath $buildToolsRoot -Directory -ErrorAction Stop |
        Sort-Object { [version]$_.Name } -Descending |
        ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } |
        Select-Object -First 1
    if (-not $apkSigner) {
        Write-Result FAIL 'apk_signature' "reason=tool_missing root=$buildToolsRoot"
        throw "apksigner.bat not found under $buildToolsRoot"
    }
    $signatureOutput = @(& $apkSigner verify --verbose --print-certs $releaseApk)
    $signatureExit = $LASTEXITCODE
    $signatureOutput | Write-Output
    if ($signatureExit -ne 0) {
        Write-Result FAIL 'apk_signature' "exit=$signatureExit"
        throw "APK signature verification failed ($signatureExit)."
    }
    Write-Result PASS 'apk_signature'
    $signerDigests = @(
        $signatureOutput | ForEach-Object {
            if ($_ -match 'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})') {
                $Matches[1].ToUpperInvariant()
            }
        }
    )
    if ($signerDigests.Count -ne 1 -or $signerDigests[0] -ne $expectedSignerSha256) {
        $observed = if ($signerDigests.Count -eq 0) { 'none' } else { $signerDigests -join ',' }
        Write-Result FAIL 'signer_identity' "expected=$expectedSignerSha256 observed=$observed"
        throw 'Release APK signer does not match the established MedOS identity.'
    }
    Write-Result PASS 'signer_identity' "sha256=$expectedSignerSha256"

    $sha256 = (Get-FileHash -LiteralPath $releaseApk -Algorithm SHA256).Hash.ToUpperInvariant()
    Write-Result PASS 'sha256' "hash=$sha256"
    Write-Output "ARTIFACT path=$($artifact.FullName) bytes=$($artifact.Length) sha256=$sha256"
    Write-Result PASS 'release_verification'
} catch {
    Write-Result FAIL 'release_verification' "message=$($_.Exception.Message.Replace(' ', '_'))"
    exit 1
}
