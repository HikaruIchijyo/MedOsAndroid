param(
    [string]$Serial = "emulator-5554",
    [string]$AndroidSdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$MedOSRoot = "D:\MedOS",
    [switch]$InternalAppData,
    [switch]$FullClinicalData,
    [switch]$WithUtdImages,
    [switch]$WithAmbossImages
)

$ErrorActionPreference = "Stop"

$adb = Join-Path $AndroidSdk "platform-tools\adb.exe"
if (-not (Test-Path -LiteralPath $adb)) {
    throw "adb.exe not found at $adb"
}

$packageName = "com.example.myapplication"
$externalTarget = "/sdcard/Android/data/$packageName/files/data"
$internalTarget = "files/data"
$target = if ($InternalAppData) { $internalTarget } else { $externalTarget }
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$chunkStageDir = Join-Path $repoRoot ".tmp-adb-chunks"

function Quote-Sh {
    param([string]$Value)
    return "'" + $Value.Replace("'", "'\''") + "'"
}

function Restart-AdbTransport {
    Write-Warning "Restarting ADB transport for $Serial"
    & $adb kill-server | Out-Null
    Start-Sleep -Seconds 2
    & $adb start-server | Out-Null
    & $adb wait-for-device | Out-Null
    for ($i = 0; $i -lt 30; $i++) {
        $state = (& $adb -s $Serial get-state 2>$null)
        $boot = (& $adb -s $Serial shell getprop sys.boot_completed 2>$null)
        if ($state -eq "device" -and (($boot | Out-String).Trim()) -eq "1") {
            return
        }
        Start-Sleep -Seconds 2
    }
}

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Args)
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        & $adb -s $Serial @Args
        if ($LASTEXITCODE -eq 0) {
            return
        }
        if ($attempt -lt 3) {
            Write-Warning "adb failed on attempt ${attempt}: $($Args -join ' ')"
            Restart-AdbTransport
        }
    }
    throw "adb failed: $($Args -join ' ')"
}

function Remove-RemoteFile {
    param([string]$Path)
    & $adb -s $Serial shell ("rm -f " + (Quote-Sh $Path))
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "Could not remove temporary remote file: $Path"
    }
}

function Get-RemoteFileSize {
    param([string]$Path)
    $rawOutput = & $adb -s $Serial shell ("stat -c %s " + (Quote-Sh $Path) + " 2>/dev/null")
    if ($null -eq $rawOutput) {
        return -1L
    }
    $output = ($rawOutput | Out-String).Trim()
    if ([string]::IsNullOrWhiteSpace($output)) {
        return -1L
    }
    $first = ($output -split "\s+")[0]
    $size = 0L
    if ([long]::TryParse($first, [ref]$size)) {
        return $size
    }
    return -1L
}

function Get-AppFileSize {
    param([string]$Path)
    $rawOutput = & $adb -s $Serial shell ("run-as $packageName stat -c %s " + (Quote-Sh $Path) + " 2>/dev/null")
    if ($null -eq $rawOutput) {
        return -1L
    }
    $output = ($rawOutput | Out-String).Trim()
    if ([string]::IsNullOrWhiteSpace($output)) {
        return -1L
    }
    $first = ($output -split "\s+")[0]
    $size = 0L
    if ([long]::TryParse($first, [ref]$size)) {
        return $size
    }
    return -1L
}

function Push-FileVerified {
    param(
        [string]$Source,
        [string]$Destination
    )

    $expected = (Get-Item -LiteralPath $Source).Length
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        & $adb -s $Serial push -Z $Source $Destination
        if ($LASTEXITCODE -eq 0) {
            return
        }

        Start-Sleep -Seconds 1
        $actual = Get-RemoteFileSize $Destination
        if ($actual -eq $expected) {
            Write-Warning "adb push returned an error, but remote size matches for $Destination; continuing."
            return
        }

        if ($attempt -lt 3) {
            Write-Warning "adb push failed on attempt ${attempt}: $Destination"
            Restart-AdbTransport
        }
    }

    $actual = Get-RemoteFileSize $Destination
    throw "adb failed: push $Source $Destination (expected $expected bytes, found $actual bytes)"
}

function Invoke-AppShell {
    param([string]$Command)
    Invoke-Adb shell ("run-as $packageName sh -c " + (Quote-Sh $Command))
}

function Write-ChunkToAppFile {
    param(
        [string]$RemoteChunk,
        [string]$PartDestination,
        [long]$Offset,
        [long]$ChunkSize
    )

    $expectedAfter = $Offset + $ChunkSize
    $seek = [long]($Offset / 1MB)
    $command = "dd if=" + (Quote-Sh $RemoteChunk) +
        " of=" + (Quote-Sh $PartDestination) +
        " bs=1048576 seek=$seek conv=notrunc 2>/dev/null"

    for ($attempt = 1; $attempt -le 3; $attempt++) {
        & $adb -s $Serial shell ("run-as $packageName sh -c " + (Quote-Sh $command))
        $after = Get-AppFileSize $PartDestination
        if ($after -eq $expectedAfter) {
            return
        }
        if ($after -gt $expectedAfter) {
            throw "chunk write overshot $PartDestination (expected $expectedAfter bytes, found $after bytes)"
        }
        if ($attempt -lt 3) {
            Write-Warning "chunk write did not complete on attempt ${attempt}: $RemoteChunk"
            Restart-AdbTransport
        }
    }

    $actual = Get-AppFileSize $PartDestination
    throw "chunk write failed: $RemoteChunk -> $PartDestination (expected $expectedAfter bytes, found $actual bytes)"
}

function Move-AppPartFile {
    param(
        [string]$PartDestination,
        [string]$Destination,
        [long]$Expected
    )

    $command = "mv -f " + (Quote-Sh $PartDestination) + " " + (Quote-Sh $Destination)
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        & $adb -s $Serial shell ("run-as $packageName sh -c " + (Quote-Sh $command))
        $actual = Get-AppFileSize $Destination
        if ($actual -eq $Expected) {
            return
        }
        if ($attempt -lt 3) {
            Write-Warning "move did not verify on attempt ${attempt}: $Destination"
            Restart-AdbTransport
        }
    }

    $actualFinal = Get-AppFileSize $Destination
    $actualPart = Get-AppFileSize $PartDestination
    throw "move failed: $PartDestination -> $Destination (final $actualFinal bytes, part $actualPart bytes, expected $Expected bytes)"
}

function Push-LargeInternalFile {
    param(
        [string]$Source,
        [string]$Destination,
        [long]$Expected
    )

    $destDir = $Destination -replace "/[^/]+$", ""
    $partDestination = "$Destination.part"
    $safeName = ([IO.Path]::GetFileName($Source) -replace "[^A-Za-z0-9._-]", "_")
    $chunkLimit = [long](64MB)
    $buffer = [byte[]]::new([int](4MB))

    New-Item -ItemType Directory -Force -Path $chunkStageDir | Out-Null
    Invoke-Adb shell ("run-as $packageName mkdir -p " + (Quote-Sh $destDir))

    $currentSize = Get-AppFileSize $partDestination
    if ($currentSize -lt 0) {
        $currentSize = 0L
    }
    $validResume = ($currentSize -eq 0L) -or
        ($currentSize -eq $Expected) -or
        (($currentSize -lt $Expected) -and (($currentSize % $chunkLimit) -eq 0L))
    if (-not $validResume) {
        Write-Warning "Discarding incomplete partial file: $partDestination ($currentSize bytes)"
        Invoke-AppShell ("rm -f " + (Quote-Sh $partDestination))
        $currentSize = 0L
    }
    if ($currentSize -eq $Expected) {
        Move-AppPartFile $partDestination $Destination $Expected
        return
    }
    if ($currentSize -gt 0L) {
        Write-Host "Resuming $Destination from $currentSize bytes"
    }

    $chunkIndex = [int]($currentSize / $chunkLimit)

    $inputStream = [IO.File]::OpenRead($Source)
    try {
        $inputStream.Position = $currentSize
        while ($inputStream.Position -lt $inputStream.Length) {
            $chunkOffset = $inputStream.Position
            $chunkName = "medos_${safeName}_{0:D4}.part" -f $chunkIndex
            $chunkPath = Join-Path $chunkStageDir $chunkName
            $tmp = "/data/local/tmp/$chunkName"
            $remaining = [Math]::Min($chunkLimit, $inputStream.Length - $inputStream.Position)

            $outputStream = [IO.File]::Create($chunkPath)
            try {
                while ($remaining -gt 0) {
                    $toRead = [int][Math]::Min($buffer.Length, $remaining)
                    $read = $inputStream.Read($buffer, 0, $toRead)
                    if ($read -le 0) {
                        break
                    }
                    $outputStream.Write($buffer, 0, $read)
                    $remaining -= $read
                }
            } finally {
                $outputStream.Dispose()
            }

            $chunkSize = (Get-Item -LiteralPath $chunkPath).Length
            Push-FileVerified $chunkPath $tmp
            Write-ChunkToAppFile $tmp $partDestination $chunkOffset $chunkSize
            Remove-RemoteFile $tmp
            Remove-Item -LiteralPath $chunkPath -Force
            $chunkIndex++
        }
    } finally {
        $inputStream.Dispose()
        Get-ChildItem -LiteralPath $chunkStageDir -Filter "medos_${safeName}_*.part" -ErrorAction SilentlyContinue |
            Remove-Item -Force -ErrorAction SilentlyContinue
    }

    Move-AppPartFile $partDestination $Destination $Expected
    $actual = Get-AppFileSize $Destination
    if ($actual -ne $Expected) {
        throw "chunked copy failed: $Destination (expected $Expected bytes, found $actual bytes)"
    }
}

function Push-File {
    param(
        [string]$Source,
        [string]$Destination
    )
    if (-not (Test-Path -LiteralPath $Source)) {
        Write-Warning "Missing source: $Source"
        return
    }
    $destDir = $Destination -replace "/[^/]+$", ""
    if ($InternalAppData) {
        $expected = (Get-Item -LiteralPath $Source).Length
        $existing = Get-AppFileSize $Destination
        if ($existing -eq $expected) {
            Write-Host "App file already matches: $Destination"
            return
        }

        if ($expected -gt [long](64MB)) {
            Write-Host "Chunking large file: $Destination"
            Push-LargeInternalFile $Source $Destination $expected
            return
        }

        $safeName = ([IO.Path]::GetFileName($Source) -replace "[^A-Za-z0-9._-]", "_")
        $tmp = "/data/local/tmp/medos_$safeName"
        Push-FileVerified $Source $tmp
        Invoke-Adb shell ("run-as $packageName mkdir -p " + (Quote-Sh $destDir))
        Invoke-Adb shell ("run-as $packageName cp " + (Quote-Sh $tmp) + " " + (Quote-Sh $Destination))
        Invoke-Adb shell ("rm -f " + (Quote-Sh $tmp))
    } else {
        Invoke-Adb shell "mkdir -p '$destDir'"
        Push-FileVerified $Source $Destination
    }
}

function Push-Dir {
    param(
        [string]$Source,
        [string]$Destination
    )
    if (-not (Test-Path -LiteralPath $Source)) {
        Write-Warning "Missing source dir: $Source"
        return
    }
    if ($InternalAppData) {
        Write-Warning "Directory sync is skipped for internal app data: $Source. Push image folders to external storage or use a larger emulator image."
        return
    }
    Invoke-Adb shell "mkdir -p '$Destination'"
    Invoke-Adb push -Z $Source $Destination
}

if ($InternalAppData) {
    Invoke-Adb shell "run-as $packageName mkdir -p '$target/search' '$target/firstaid' '$target/library/books/USMLE' '$target/library/books/Internal Medicine' '$target/uptodate' '$target/amboss' '$target/drugs' '$target/glossary' '$target/qbank/step1' '$target/qbank/step2'"
} else {
    Invoke-Adb shell "mkdir -p '$target/search' '$target/firstaid' '$target/library/books/USMLE' '$target/library/books/Internal Medicine' '$target/uptodate' '$target/amboss' '$target/drugs' '$target/glossary' '$target/qbank/step1' '$target/qbank/step2'"
}

$phoneData = Resolve-Path (Join-Path $PSScriptRoot "..\data")

if ($InternalAppData) {
    # Copy the largest files first. Internal sync temporarily needs source + destination space.
    Push-File (Join-Path $MedOSRoot "data\books\Internal Medicine\Harrison's Principles of Internal Medicine - 22nd edition.pdf") "$target/library/books/Internal Medicine/Harrisons Principles of Internal Medicine - 22nd edition.pdf"
    Push-File (Join-Path $MedOSRoot "data\books\USMLE\First Aid for the USMLE Step 1 2026.pdf") "$target/library/books/USMLE/First Aid for the USMLE Step 1 2026.pdf"
    Push-File (Join-Path $MedOSRoot "data\search\global_search.sqlite") "$target/search/global_search.sqlite"
    Push-File (Join-Path $MedOSRoot "data\firstaid_index.sqlite") "$target/firstaid/firstaid_index.sqlite"
    Push-File (Join-Path $MedOSRoot "data\book_chapter_index.sqlite") "$target/library/book_chapter_index.sqlite"
    Push-File (Join-Path $phoneData "uptodate\utd_graphics.db") "$target/uptodate/utd_graphics.db"
} else {
    Push-File (Join-Path $MedOSRoot "data\search\global_search.sqlite") "$target/search/global_search.sqlite"
    Push-File (Join-Path $MedOSRoot "data\firstaid_index.sqlite") "$target/firstaid/firstaid_index.sqlite"
    Push-File (Join-Path $MedOSRoot "data\book_chapter_index.sqlite") "$target/library/book_chapter_index.sqlite"
    Push-File (Join-Path $MedOSRoot "data\books\USMLE\First Aid for the USMLE Step 1 2026.pdf") "$target/library/books/USMLE/First Aid for the USMLE Step 1 2026.pdf"
    Push-File (Join-Path $MedOSRoot "data\books\Internal Medicine\Harrison's Principles of Internal Medicine - 22nd edition.pdf") "$target/library/books/Internal Medicine/Harrisons Principles of Internal Medicine - 22nd edition.pdf"
    Push-File (Join-Path $phoneData "uptodate\utd_graphics.db") "$target/uptodate/utd_graphics.db"
}

if ($FullClinicalData) {
    # Copy largest databases first. Internal sync temporarily needs source + destination space.
    Push-File (Join-Path $phoneData "uptodate\utd_content.db") "$target/uptodate/utd_content.db"
    Push-File (Join-Path $phoneData "amboss\amboss.db") "$target/amboss/amboss.db"
    Push-File (Join-Path $phoneData "uptodate\fcontentsearch.db") "$target/uptodate/fcontentsearch.db"
    Push-File (Join-Path $phoneData "uptodate\unidex.en.sqlite") "$target/uptodate/unidex.en.sqlite"
    Push-File (Join-Path $phoneData "uptodate\utdtoc.db") "$target/uptodate/utdtoc.db"
    Push-File (Join-Path $phoneData "uptodate\utdqf.sqlite") "$target/uptodate/utdqf.sqlite"
    Push-File (Join-Path $phoneData "uptodate\utd_index.sqlite") "$target/uptodate/utd_index.sqlite"
    Push-File (Join-Path $phoneData "drugs\drug_reference.sqlite") "$target/drugs/drug_reference.sqlite"
    Push-File (Join-Path $phoneData "glossary\glossary.db") "$target/glossary/glossary.db"
    Push-File (Join-Path $phoneData "glossary\concept_links.sqlite") "$target/glossary/concept_links.sqlite"
    Push-File (Join-Path $phoneData "qbank\step1\uworldSTEP1-2026-march.db") "$target/qbank/step1/uworldSTEP1-2026-march.db"
    Push-File (Join-Path $phoneData "qbank\step2\uworldSTEP2-2026-march.db") "$target/qbank/step2/uworldSTEP2-2026-march.db"
}

if ($WithUtdImages) {
    Push-Dir (Join-Path $phoneData "uptodate\images") "$target/uptodate/"
}

if ($WithAmbossImages) {
    Push-Dir (Join-Path $phoneData "amboss\images") "$target/amboss/"
}

Write-Host "Synced MedOS phone data to ${Serial}:$target"
