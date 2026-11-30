param(
    [string]$MedOSRoot = "D:\MedOS",
    [string]$OutDir = "$(Split-Path -Parent $PSScriptRoot)\build\phone-data-bundle",
    [switch]$Zip
)

$ErrorActionPreference = "Stop"

$sourceData = Join-Path $MedOSRoot "data"
if (-not (Test-Path -LiteralPath $sourceData)) {
    throw "MedOS data directory not found: $sourceData"
}

$outData = Join-Path $OutDir "data"
if (Test-Path -LiteralPath $OutDir) {
    Remove-Item -LiteralPath $OutDir -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $outData | Out-Null

function Copy-IfExists {
    param(
        [string]$Source,
        [string]$Destination
    )
    if (Test-Path -LiteralPath $Source) {
        $parent = Split-Path -Parent $Destination
        New-Item -ItemType Directory -Force -Path $parent | Out-Null
        Copy-Item -LiteralPath $Source -Destination $Destination -Force
    } else {
        Write-Warning "Missing source: $Source"
    }
}

function Copy-TreeClean {
    param(
        [string]$Source,
        [string]$Destination
    )
    if (-not (Test-Path -LiteralPath $Source)) {
        Write-Warning "Missing source tree: $Source"
        return
    }
    New-Item -ItemType Directory -Force -Path $Destination | Out-Null
    robocopy $Source $Destination /E /XD "__pycache__" "_fa_snippet_cache" "bm25" "faiss" "anki" ".tmp" ".cache" /XF "*.sqlite-wal" "*.sqlite-shm" "*.db-wal" "*.db-shm" "*.log" "users.sqlite" "qbank_state.sqlite3" "anki_progress.sqlite" | Out-Null
    if ($LASTEXITCODE -gt 7) {
        throw "robocopy failed for $Source -> $Destination with exit code $LASTEXITCODE"
    }
}

$QbankContentPassword = "hs;d,hghdk[;ak"
[byte[]]$QbankIv = 0x11,0x73,0x69,0x66,0x67,0x68,0x6f,0x6b,0x6c,0x7a,0x78,0x77,0x76,0x62,0x6e,0x6d

function Get-QbankPayloadKey {
    param([string]$Salt)
    while ($Salt.Length -lt 8) {
        $Salt += " "
    }
    $saltBytes = [System.Text.Encoding]::UTF8.GetBytes($Salt)
    $derive = [System.Security.Cryptography.Rfc2898DeriveBytes]::new(
        $QbankContentPassword,
        $saltBytes,
        19,
        [System.Security.Cryptography.HashAlgorithmName]::SHA1
    )
    try {
        return $derive.GetBytes(16)
    } finally {
        $derive.Dispose()
    }
}

function Test-PlainMediaBytes {
    param([byte[]]$Data)
    if ($Data.Length -ge 3 -and $Data[0] -eq 0xff -and $Data[1] -eq 0xd8 -and $Data[2] -eq 0xff) { return $true }
    if ($Data.Length -ge 8 -and $Data[0] -eq 0x89 -and $Data[1] -eq 0x50 -and $Data[2] -eq 0x4e -and $Data[3] -eq 0x47) { return $true }
    if ($Data.Length -ge 3 -and $Data[0] -eq 0x47 -and $Data[1] -eq 0x49 -and $Data[2] -eq 0x46) { return $true }
    if ($Data.Length -ge 12 -and $Data[0] -eq 0x52 -and $Data[1] -eq 0x49 -and $Data[2] -eq 0x46 -and $Data[3] -eq 0x46 -and $Data[8] -eq 0x57 -and $Data[9] -eq 0x45 -and $Data[10] -eq 0x42 -and $Data[11] -eq 0x50) { return $true }
    if ($Data.Length -ge 10 -and $Data[0] -eq 0x49 -and $Data[1] -eq 0x44 -and $Data[2] -eq 0x33) { return $true }
    if ($Data.Length -ge 2 -and $Data[0] -eq 0xff -and (($Data[1] -band 0xe0) -eq 0xe0)) { return $true }
    if ($Data.Length -ge 8 -and $Data[4] -eq 0x66 -and $Data[5] -eq 0x74 -and $Data[6] -eq 0x79 -and $Data[7] -eq 0x70) { return $true }
    return $false
}

function Remove-Pkcs7Padding {
    param([byte[]]$Data)
    if ($Data.Length -eq 0) { return $Data }
    $pad = [int]$Data[$Data.Length - 1]
    if ($pad -lt 1 -or $pad -gt 16 -or $pad -gt $Data.Length) { return $Data }
    for ($i = $Data.Length - $pad; $i -lt $Data.Length; $i++) {
        if ([int]$Data[$i] -ne $pad) { return $Data }
    }
    $count = $Data.Length - $pad
    $out = New-Object byte[] $count
    [Array]::Copy($Data, 0, $out, 0, $count)
    return $out
}

function Convert-QbankMediaFile {
    param(
        [string]$Source,
        [string]$Destination
    )
    $parent = Split-Path -Parent $Destination
    New-Item -ItemType Directory -Force -Path $parent | Out-Null
    [byte[]]$data = [System.IO.File]::ReadAllBytes($Source)
    if ((Test-PlainMediaBytes $data) -or ($data.Length % 16 -ne 0)) {
        [System.IO.File]::WriteAllBytes($Destination, $data)
        return
    }
    $aes = [System.Security.Cryptography.Aes]::Create()
    try {
        $aes.Mode = [System.Security.Cryptography.CipherMode]::CBC
        $aes.Padding = [System.Security.Cryptography.PaddingMode]::None
        $aes.Key = Get-QbankPayloadKey (Split-Path -Leaf $Source)
        $aes.IV = $QbankIv
        $decryptor = $aes.CreateDecryptor()
        try {
            [byte[]]$plain = $decryptor.TransformFinalBlock($data, 0, $data.Length)
            $plain = Remove-Pkcs7Padding $plain
            [System.IO.File]::WriteAllBytes($Destination, $plain)
        } finally {
            $decryptor.Dispose()
        }
    } catch {
        Write-Warning "Could not decrypt QBank media '$Source'; copying original bytes. $($_.Exception.Message)"
        [System.IO.File]::WriteAllBytes($Destination, $data)
    } finally {
        $aes.Dispose()
    }
}

function Convert-QbankMediaDirectory {
    param([string]$BankDir)
    $mediaE = Join-Path $BankDir "media-E"
    $media = Join-Path $BankDir "media"
    if (-not (Test-Path -LiteralPath $mediaE)) {
        return
    }
    if (Test-Path -LiteralPath $media) {
        Remove-Item -LiteralPath $media -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $media | Out-Null
    $files = @(Get-ChildItem -LiteralPath $mediaE -File -Recurse)
    $index = 0
    foreach ($file in $files) {
        $index += 1
        if ($index % 500 -eq 0) {
            Write-Host "  decrypted $index / $($files.Count) QBank media files from $(Split-Path -Leaf $BankDir)"
        }
        $relative = $file.FullName.Substring($mediaE.Length)
        $relative = $relative.TrimStart([System.IO.Path]::DirectorySeparatorChar).TrimStart([System.IO.Path]::AltDirectorySeparatorChar)
        Convert-QbankMediaFile -Source $file.FullName -Destination (Join-Path $media $relative)
    }
    Remove-Item -LiteralPath $mediaE -Recurse -Force
}

# Core reference databases
Copy-IfExists (Join-Path $sourceData "drug_reference.sqlite") (Join-Path $outData "drugs\drug_reference.sqlite")
Copy-IfExists (Join-Path $sourceData "glossary.db") (Join-Path $outData "glossary\glossary.db")
Copy-IfExists (Join-Path $sourceData "concept_links.sqlite") (Join-Path $outData "glossary\concept_links.sqlite")
Copy-IfExists (Join-Path $sourceData "reference_lookup.sqlite") (Join-Path $outData "reference\reference_lookup.sqlite")
Copy-IfExists (Join-Path $sourceData "search\global_search.sqlite") (Join-Path $outData "search\global_search.sqlite")
Copy-IfExists (Join-Path $sourceData "firstaid_index.sqlite") (Join-Path $outData "firstaid\firstaid_index.sqlite")
Copy-IfExists (Join-Path $sourceData "book_chapter_index.sqlite") (Join-Path $outData "library\book_chapter_index.sqlite")

# Reader data
Copy-TreeClean (Join-Path $sourceData "amboss") (Join-Path $outData "amboss")
Copy-TreeClean (Join-Path $sourceData "uptodate") (Join-Path $outData "uptodate")
Copy-TreeClean (Join-Path $sourceData "ao") (Join-Path $outData "ao")

# Lexi calculator DB and MDCalc metadata for searchable catalog entries.
Copy-IfExists (Join-Path $sourceData "Lexi\calc\calc.sqlite") (Join-Path $outData "lexi\calc\calc.sqlite")
Copy-IfExists (Join-Path $sourceData "WSA\mdcalc-live\catalog\mdcalc-live-catalog.compact.json") (Join-Path $outData "WSA\mdcalc-live\catalog\mdcalc-live-catalog.compact.json")

# QBank remains separate per step on Android.
Copy-TreeClean (Join-Path $sourceData "uworld\STEP-1-2026-march") (Join-Path $outData "qbank\step1")
Copy-TreeClean (Join-Path $sourceData "uworld\STEP2-2026-march") (Join-Path $outData "qbank\step2")
Copy-TreeClean (Join-Path $sourceData "uworld\STEP3-2026-march") (Join-Path $outData "qbank\step3")

# Normalize media folder name for Android repository lookup, while preserving media-E when present.
foreach ($bank in "step1","step2","step3") {
    $bankDir = Join-Path $outData "qbank\$bank"
    Convert-QbankMediaDirectory -BankDir $bankDir
}

Write-Host "Phone data bundle staged at: $OutDir"

if ($Zip) {
    $zipPath = "$OutDir.zip"
    if (Test-Path -LiteralPath $zipPath) {
        Remove-Item -LiteralPath $zipPath -Force
    }
    Compress-Archive -LiteralPath $outData -DestinationPath $zipPath -Force
    Write-Host "Zip created: $zipPath"
}
