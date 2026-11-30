param(
    [string]$BuildFile = (Join-Path (Split-Path -Parent $PSScriptRoot) 'app\build.gradle.kts')
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $BuildFile -PathType Leaf)) {
    Write-Output "FAIL stage=version_metadata reason=missing_build_file path=$BuildFile"
    exit 1
}

$text = Get-Content -LiteralPath $BuildFile -Raw
$versionCodes = [regex]::Matches($text, '(?m)^\s*versionCode\s*=\s*(\d+)\s*$')
$versionNames = [regex]::Matches($text, '(?m)^\s*versionName\s*=\s*"([^"]+)"\s*$')

$observedCode = if ($versionCodes.Count -eq 1) { $versionCodes[0].Groups[1].Value } else { "count=$($versionCodes.Count)" }
$observedName = if ($versionNames.Count -eq 1) { $versionNames[0].Groups[1].Value } else { "count=$($versionNames.Count)" }

if ($versionCodes.Count -ne 1 -or $observedCode -ne '5' -or
    $versionNames.Count -ne 1 -or $observedName -ne '1.2.0') {
    Write-Output "FAIL stage=version_metadata expected_code=5 expected_name=1.2.0 observed_code=$observedCode observed_name=$observedName"
    exit 1
}

Write-Output 'PASS stage=version_metadata versionCode=5 versionName=1.2.0'
