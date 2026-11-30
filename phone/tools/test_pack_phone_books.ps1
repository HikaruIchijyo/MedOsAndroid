[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$caseRoot = Join-Path ([IO.Path]::GetTempPath()) ("medos-pack-books-{0}" -f [guid]::NewGuid().ToString('N'))
$medosRoot = Join-Path $caseRoot 'medos'
$dataRoot = Join-Path $medosRoot 'data'
$booksRoot = Join-Path $caseRoot 'books'
$firstAid = Join-Path $booksRoot 'USMLE\First Aid for the USMLE Step 1 2026.pdf'
$harrison = Join-Path $booksRoot "Internal Medicine\Harrison's Principles of Internal Medicine - 22nd edition.pdf"
$bundle = Join-Path $caseRoot 'phone-data.zip'
$collisionBundle = Join-Path $caseRoot 'phone-data-collision.zip'
$packScript = Join-Path $PSScriptRoot 'pack_phone.ps1'

try {
    New-Item -ItemType Directory -Path $dataRoot -Force | Out-Null
    New-Item -ItemType Directory -Path (Split-Path -Parent $firstAid) -Force | Out-Null
    New-Item -ItemType Directory -Path (Split-Path -Parent $harrison) -Force | Out-Null
    [IO.File]::WriteAllBytes($firstAid, [byte[]](1, 2, 3))
    [IO.File]::WriteAllBytes($harrison, [byte[]](4, 5, 6))

    & $packScript -Mode zip -Only books -MedOSRoot $medosRoot -BooksRoot $booksRoot -Out $bundle -IncludeUtd:$false

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($bundle)
    try {
        $actual = @($archive.Entries | ForEach-Object FullName | Sort-Object)
    } finally {
        $archive.Dispose()
    }

    $expected = @(
        'data/library/books/Internal Medicine/Harrison''s Principles of Internal Medicine - 22nd edition.pdf'
        'data/library/books/USMLE/First Aid for the USMLE Step 1 2026.pdf'
    ) | Sort-Object
    if (($actual -join "`n") -ne ($expected -join "`n")) {
        throw "Book bundle paths must preserve their BooksRoot-relative directories.`nExpected:`n$($expected -join "`n")`nActual:`n$($actual -join "`n")"
    }

    # The normal laptop layout must produce the same canonical book IDs without
    # an override, rather than flattening the PDF filenames on the phone.
    $defaultBooksRoot = Join-Path $dataRoot 'books'
    foreach ($sourcePdf in @($firstAid, $harrison)) {
        $relativePdf = [IO.Path]::GetRelativePath($booksRoot, $sourcePdf)
        $targetPdf = Join-Path $defaultBooksRoot $relativePdf
        New-Item -ItemType Directory -Path (Split-Path -Parent $targetPdf) -Force | Out-Null
        Copy-Item -LiteralPath $sourcePdf -Destination $targetPdf
    }
    & $packScript -Mode zip -Only books -MedOSRoot $medosRoot -Out $bundle -IncludeUtd:$false
    $archive = [IO.Compression.ZipFile]::OpenRead($bundle)
    try {
        $defaultActual = @($archive.Entries | ForEach-Object FullName | Sort-Object)
    } finally {
        $archive.Dispose()
    }
    if (($defaultActual -join "`n") -ne ($expected -join "`n")) {
        throw 'Default data/books packaging must preserve canonical book-relative paths.'
    }

    $externalOne = Join-Path $caseRoot 'external-one\Shared.pdf'
    $externalTwo = Join-Path $caseRoot 'external-two\Shared.pdf'
    New-Item -ItemType Directory -Path (Split-Path -Parent $externalOne) -Force | Out-Null
    New-Item -ItemType Directory -Path (Split-Path -Parent $externalTwo) -Force | Out-Null
    [IO.File]::WriteAllBytes($externalOne, [byte[]](7, 8, 9))
    [IO.File]::WriteAllBytes($externalTwo, [byte[]](10, 11, 12))

    $collisionRejected = $false
    try {
        & $packScript -Mode zip -Only books -MedOSRoot $medosRoot -BooksRoot $booksRoot `
            -ExtraBooks @($externalOne, $externalTwo) -Out $collisionBundle -IncludeUtd:$false
    } catch {
        $collisionRejected = $_.Exception.Message -match 'Duplicate phone bundle destination'
    }
    if (-not $collisionRejected) {
        throw 'Book bundle must reject different external PDFs that resolve to the same destination basename.'
    }

    Write-Output 'PASS stage=phone_book_pack_paths entries=2 collision_guard=pass'
} finally {
    $resolvedCase = [IO.Path]::GetFullPath($caseRoot)
    $resolvedTemp = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    if ($resolvedCase.StartsWith($resolvedTemp, [StringComparison]::OrdinalIgnoreCase) -and
        (Test-Path -LiteralPath $resolvedCase)) {
        [IO.Directory]::Delete($resolvedCase, $true)
    }
}
