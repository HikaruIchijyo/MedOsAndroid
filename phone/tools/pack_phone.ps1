<#
.SYNOPSIS
    Build / deploy the MINIMAL MedOS phone data bundle, read straight from D:\MedOS\data.

.DESCRIPTION
    One manifest drives both outputs so they never diverge:
      -Mode zip   -> stream the selected files directly into a single .zip
                     (no intermediate staging copy on disk)
      -Mode adb   -> adb push the selected files straight onto the phone at
                     /sdcard/Android/data/<pkg>/files/data
      -Mode both  -> do both

    Size strategy (keeps the bundle ~9 GB instead of ~16 GB with zero content loss):
      * UpToDate ships the 3 GB ENCRYPTED utdasset.sqlite (+ unidex index) and the app
        decrypts topics/graphics on-device (UtdCrypto.kt) — the 7.7 GB pre-decrypted DB,
        the redundant search DB, and thumbs are dropped.
      * QBank media is decrypted at pack time (the app serves media via plain file://),
        per-bank into a temp dir that is removed after push/zip.
      * Books: only First Aid 2026 + Harrison 22e (override with -ExtraBooks).
      * First Aid: derive Android-compatible FTS4 on the SSD; preserve the desktop index.
      * Everything heavy is streamed/pushed from source — no duplicate copy is staged.

.EXAMPLE
    pwsh tools/pack_phone.ps1 -DryRun
    pwsh tools/pack_phone.ps1 -Mode zip
    pwsh tools/pack_phone.ps1 -Mode adb -Device emulator-5554
#>
[CmdletBinding()]
param(
    [ValidateSet('zip','adb','both')]
    [string]$Mode = 'zip',
    [string]$MedOSRoot = 'D:\MedOS',
    [string]$BooksRoot = (Join-Path $MedOSRoot 'data\books'),
    [string]$FirstAidBuildRoot = 'F:\MedOS-ReleaseWork\android\firstaid',
    [string]$Out = '',                              # zip path (default: SSD release-work folder)
    [string]$Package = 'com.example.myapplication',
    [string]$Device = '',
    [string]$Adb = '',
    [string[]]$ExtraBooks = @(),                     # extra PDF paths to include
    [string[]]$Only = @(),                           # limit to these groups (e.g. qbank,amboss) for incremental re-push
    [switch]$IncludeUtd = $true,
    [switch]$IncludeThumbs,                          # ship uptodate/thumbs.db (off = smaller)
    [switch]$Compress,                               # zip with Optimal (smaller, slower) vs NoCompression
    [switch]$Wsa,                                     # WSA: stage in /data/local/tmp then run-as cp to app internal storage
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$DataRoot    = Join-Path $MedOSRoot 'data'
if (-not (Test-Path -LiteralPath $DataRoot)) { throw "MedOS data not found: $DataRoot" }
if (-not $Out) { $Out = 'F:\MedOS-ReleaseWork\android\medos-phone-data.zip' }

# ── QBank / UTD content password (iMedicalDoctor family; same as the app uses) ──
$ContentPassword = 'hs;d,hghdk[;ak'
[byte[]]$PayloadIv = 0x11,0x73,0x69,0x66,0x67,0x68,0x6f,0x6b,0x6c,0x7a,0x78,0x77,0x76,0x62,0x6e,0x6d

# Files/dirs never worth shipping (used when walking trees).
$TreeExclude = @('__pycache__','_cache','_fa_snippet_cache','bm25','faiss','anki','.tmp','.cache')
$FileExclude = @('*.sqlite-wal','*.sqlite-shm','*.db-wal','*.db-shm','*-journal','*.log',
                 '*.ankiaddon','info.vbe','cookie.txt','users.sqlite','qbank_state.sqlite3','anki_progress.sqlite')

# ─────────────────────────────────────────────────────────────────────────────
#  QBank media decryption (AES-128-CBC / PKCS7 / PBKDF2-HMAC-SHA1, 19 iters)
# ─────────────────────────────────────────────────────────────────────────────
function Get-PayloadKey([string]$Salt) {
    while ($Salt.Length -lt 8) { $Salt += ' ' }
    $saltBytes = [Text.Encoding]::UTF8.GetBytes($Salt)
    $d = [Security.Cryptography.Rfc2898DeriveBytes]::new($ContentPassword, $saltBytes, 19,
            [Security.Cryptography.HashAlgorithmName]::SHA1)
    try { return $d.GetBytes(16) } finally { $d.Dispose() }
}
function Test-PlainMedia([byte[]]$d) {
    if ($d.Length -ge 3 -and $d[0] -eq 0xff -and $d[1] -eq 0xd8 -and $d[2] -eq 0xff) { return $true }   # jpeg
    if ($d.Length -ge 8 -and $d[0] -eq 0x89 -and $d[1] -eq 0x50 -and $d[2] -eq 0x4e -and $d[3] -eq 0x47) { return $true } # png
    if ($d.Length -ge 3 -and $d[0] -eq 0x47 -and $d[1] -eq 0x49 -and $d[2] -eq 0x46) { return $true }   # gif
    if ($d.Length -ge 12 -and $d[0] -eq 0x52 -and $d[1] -eq 0x49 -and $d[2] -eq 0x46 -and $d[3] -eq 0x46 -and $d[8] -eq 0x57 -and $d[9] -eq 0x45 -and $d[10] -eq 0x42 -and $d[11] -eq 0x50) { return $true } # webp
    if ($d.Length -ge 3 -and $d[0] -eq 0x49 -and $d[1] -eq 0x44 -and $d[2] -eq 0x33) { return $true }   # mp3/id3
    if ($d.Length -ge 2 -and $d[0] -eq 0xff -and (($d[1] -band 0xe0) -eq 0xe0)) { return $true }        # mpeg
    if ($d.Length -ge 8 -and $d[4] -eq 0x66 -and $d[5] -eq 0x74 -and $d[6] -eq 0x79 -and $d[7] -eq 0x70) { return $true } # mp4
    return $false
}
function Remove-Pkcs7([byte[]]$d) {
    if ($d.Length -eq 0) { return $d }
    $pad = [int]$d[$d.Length-1]
    if ($pad -lt 1 -or $pad -gt 16 -or $pad -gt $d.Length) { return $d }
    for ($i=$d.Length-$pad; $i -lt $d.Length; $i++) { if ([int]$d[$i] -ne $pad) { return $d } }
    $o = New-Object byte[] ($d.Length-$pad); [Array]::Copy($d,0,$o,0,$d.Length-$pad); return $o
}
function ConvertFrom-EncryptedMedia([string]$SrcFile) {
    [byte[]]$data = [IO.File]::ReadAllBytes($SrcFile)
    if ((Test-PlainMedia $data) -or ($data.Length % 16 -ne 0)) { return $data }
    $aes = [Security.Cryptography.Aes]::Create()
    try {
        $aes.Mode = 'CBC'; $aes.Padding = 'None'
        $aes.Key = Get-PayloadKey ([IO.Path]::GetFileName($SrcFile)); $aes.IV = $PayloadIv
        $dec = $aes.CreateDecryptor()
        try { return Remove-Pkcs7 ($dec.TransformFinalBlock($data,0,$data.Length)) } finally { $dec.Dispose() }
    } catch { Write-Warning "media decrypt failed for $SrcFile; shipping raw"; return $data }
    finally { $aes.Dispose() }
}

# ─────────────────────────────────────────────────────────────────────────────
#  Build the manifest (Src -> device-relative Dst under data/)
# ─────────────────────────────────────────────────────────────────────────────
function New-Item2($group,$src,$dst,$kind) {
    [pscustomobject]@{ Group=$group; Src=$src; Dst=$dst; Kind=$kind }
}
$M = [Collections.Generic.List[object]]::new()
function Add-If($group,$rel,$dst,$kind='file') {
    $src = if ([IO.Path]::IsPathRooted($rel)) { $rel } else { Join-Path $DataRoot $rel }
    if (Test-Path -LiteralPath $src) { $M.Add((New-Item2 $group $src $dst $kind)) }
    else { Write-Warning "skip (missing): $src" }
}

# Core reference DBs
Add-If 'drugs'     'drug_reference.sqlite'      'drugs/drug_reference.sqlite'
Add-If 'glossary'  'glossary.db'                'glossary/glossary.db'
Add-If 'glossary'  'concept_links.sqlite'       'glossary/concept_links.sqlite'
Add-If 'reference' 'reference_lookup.sqlite'    'reference/reference_lookup.sqlite'
Add-If 'search'    'search/global_search.sqlite' 'search/global_search.sqlite'
Add-If 'firstaid'  'firstaid_index.sqlite'      'firstaid/firstaid_index.sqlite'
Add-If 'library'   'book_chapter_index.sqlite'  'library/book_chapter_index.sqlite'

# UMLS hub: trimmed concept DB (names/ICD codes/synonyms/definitions) + the two
# small concept-tag DBs that drive cross-source "Related content".
Add-If 'umls'      'umls_lite.sqlite'           'umls/umls_lite.sqlite'
Add-If 'concepts'  'content_concepts.sqlite'    'concepts/content_concepts.sqlite'
Add-If 'concepts'  'paragraph_concepts.sqlite'  'concepts/paragraph_concepts.sqlite'

# Readers (ortho/AO + 3D/anatomy intentionally dropped)
Add-If 'amboss'    'amboss'                     'amboss'    'tree'

# Clinic Consult disease reference (search source "diseases") — the 3 MB DB +
# the algorithm-image JPGs (~291 MB) that back clinical-image search results.
Add-If 'cliniccons' 'cliniccons_disease_reference.sqlite' 'cliniccons/cliniccons_disease_reference.sqlite'
Add-If 'cliniccons' 'Lexi/Cliniccons/img'                 'cliniccons/img'   'tree'

# ACLS algorithm poster images — the real AHA/AAP reference charts (one per
# algorithm id, e.g. cardiac-arrest.jpg). No DB; direct filename lookup.
Add-If 'acls'       'acls/img'                             'acls/img'         'tree'
# AHA 2025 provider manuals (PDF only — epubs are dropped). Opened in-app.
$aclsDir = Join-Path $DataRoot 'acls'
if (Test-Path -LiteralPath $aclsDir) {
    Get-ChildItem -LiteralPath $aclsDir -Filter '*.pdf' -File | ForEach-Object {
        $M.Add((New-Item2 'acls' $_.FullName "acls/$($_.Name)" 'file'))
    }
}

# UWorld reference library — Docs/TOC (v2-crypto, decrypted on-device by
# UWorldCrypto.decryptLibraryDoc) + the Images folder. Drop base/ (dead CSS the
# app re-styles) and the 0-byte crypto stubs.
$uwlibDir = Join-Path $DataRoot 'uworldstep1library-March-2026'
if (Test-Path -LiteralPath $uwlibDir) {
    $uwdb = Get-ChildItem -LiteralPath $uwlibDir -Filter '*.db' -File | Select-Object -First 1
    if ($uwdb) { $M.Add((New-Item2 'uworld-library' $uwdb.FullName "uworld-library/$($uwdb.Name)" 'file')) }
    $uwImg = Join-Path $uwlibDir 'Images'
    if (Test-Path -LiteralPath $uwImg) { $M.Add((New-Item2 'uworld-library' $uwImg 'uworld-library/Images' 'tree')) }
} else { Write-Warning "skip uworld-library (missing): $uwlibDir" }

# UpToDate — encrypted DB + index only (decrypted on-device); drop the 7.7 GB decrypted DB,
# fcontentsearch.db, and (by default) thumbs.
if ($IncludeUtd) {
    Add-If 'uptodate' 'uptodate/utdasset.sqlite'  'uptodate/utdasset.sqlite'
    Add-If 'uptodate' 'uptodate/unidex.en.sqlite' 'uptodate/unidex.en.sqlite'
    Add-If 'uptodate' 'uptodate/utdtoc.db'        'uptodate/utdtoc.db'   # hierarchical specialty→topic TOC (20 MB)
    if ($IncludeThumbs) { Add-If 'uptodate' 'uptodate/thumbs.db' 'uptodate/thumbs.db' }
}

# Calculators
Add-If 'calc' 'Lexi\calc\calc.sqlite' 'lexi/calc/calc.sqlite'
Add-If 'calc' 'WSA\mdcalc-live\catalog\mdcalc-live-catalog.compact.json' 'WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json'

# QBank (db + decrypted media, one entry per step)
$banks = @{ 'step1'='uworld\STEP-1-2026-march'; 'step2'='uworld\STEP2-2026-march'; 'step3'='uworld\STEP3-2026-march' }
foreach ($b in 'step1','step2','step3') {
    $bd = Join-Path $DataRoot $banks[$b]
    if (-not (Test-Path -LiteralPath $bd)) { Write-Warning "skip qbank (missing): $bd"; continue }
    $db = Get-ChildItem -LiteralPath $bd -Filter '*.db' -File | Select-Object -First 1
    if ($db) { $M.Add((New-Item2 'qbank' $db.FullName "qbank/$b/$($db.Name)" 'file')) }
    $mediaE = Join-Path $bd 'media-E'
    if (Test-Path -LiteralPath $mediaE) { $M.Add((New-Item2 'qbank' $mediaE "qbank/$b/media" 'qbankmedia')) }
}

# AMBOSS qbanks — UWorld-shaped schema, same media crypto; plaintext stems in
# Search_content. Auto-discovered on-device by the dynamic bank registry.
$ambossBanks = [ordered]@{
    'amboss-step1' = 'Amboss - USMLE Step 12025'
    'amboss-step2' = 'Amboss - USMLE Step 2 CK2025'
    'amboss-step3' = 'Amboss - USMLE Step 32025'
    'amboss-abim-2025' = 'Amboss - Internal Medicine (ABIM)2025'
    'uworld-abim-2026-march' = 'INTERNAL-2026-march'
}
foreach ($b in $ambossBanks.Keys) {
    $bd = Join-Path $DataRoot $ambossBanks[$b]
    if (-not (Test-Path -LiteralPath $bd)) { Write-Warning "skip amboss qbank (missing): $bd"; continue }
    $db = Get-ChildItem -LiteralPath $bd -File | Where-Object { $_.Extension -eq '.db' } | Select-Object -First 1
    if ($db) { $M.Add((New-Item2 'qbank' $db.FullName "qbank/$b/$($db.Name)" 'file')) }
    $mediaE = Join-Path $bd 'media-E'
    if (Test-Path -LiteralPath $mediaE) { $M.Add((New-Item2 'qbank' $mediaE "qbank/$b/media" 'qbankmedia')) }
}

# NBME self-assessments and CMS forms use the same native question reader and v2 crypto.
# Keep bank keys identical to the desktop so progress can move between devices.
$assessmentRoot = Join-Path $DataRoot 'Assesment'
if (Test-Path -LiteralPath $assessmentRoot) {
    foreach ($form in (Get-ChildItem -LiteralPath $assessmentRoot -Directory | Sort-Object Name)) {
        if ($form.Name -notmatch '^nbme-(.+)-(\d+)$') { continue }
        $subject = $Matches[1]
        $formNumber = $Matches[2]
        $bankKey = if ($subject -match '^[123]$') { "nbme-$subject-$formNumber" }
            else { 'cms-' + (($subject.ToLowerInvariant() -replace '[^a-z0-9]+','-').Trim('-')) + "-$formNumber" }
        $db = Join-Path $form.FullName ($form.Name + '.db')
        if (-not (Test-Path -LiteralPath $db -PathType Leaf)) { continue }
        $M.Add((New-Item2 'assessments' $db "qbank/$bankKey/$($form.Name).db" 'file'))
        $media = Join-Path $form.FullName 'media-E'
        if (Test-Path -LiteralPath $media) { $M.Add((New-Item2 'assessments' $media "qbank/$bankKey/media" 'qbankmedia')) }
    }
}

# Books — First Aid + Harrison only (+ any -ExtraBooks)
$defaultBooks = @(
    (Join-Path $BooksRoot 'USMLE\First Aid for the USMLE Step 1 2026.pdf'),
    (Join-Path $BooksRoot "Internal Medicine\Harrison's Principles of Internal Medicine - 22nd edition.pdf")
)
$resolvedBooksRoot = [IO.Path]::GetFullPath($BooksRoot).TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)
$booksRootPrefix = $resolvedBooksRoot + [IO.Path]::DirectorySeparatorChar
foreach ($pdf in ($defaultBooks + $ExtraBooks)) {
    if (-not (Test-Path -LiteralPath $pdf -PathType Leaf)) { Write-Warning "skip book (missing): $pdf"; continue }
    $resolvedPdf = [IO.Path]::GetFullPath((Get-Item -LiteralPath $pdf).FullName)
    $bookRelativePath = if ($resolvedPdf.StartsWith($booksRootPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        [IO.Path]::GetRelativePath($resolvedBooksRoot, $resolvedPdf)
    } else {
        [IO.Path]::GetFileName($resolvedPdf)
    }
    $bookRelativePath = $bookRelativePath.Replace('\', '/')
    $M.Add((New-Item2 'books' $resolvedPdf "library/books/$bookRelativePath" 'file'))
}

$onlySet = @($Only | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ($onlySet.Count) {
    $M = [Collections.Generic.List[object]]@($M | Where-Object { $onlySet -contains $_.Group })
    if (-not $M.Count) { throw "No manifest items match -Only $($onlySet -join ',')" }
}

$destinationCollisions = @(
    $M |
        Group-Object -Property { $_.Dst.Replace('\', '/').ToLowerInvariant() } |
        Where-Object Count -gt 1
)
if ($destinationCollisions.Count) {
    $collisionDetails = @($destinationCollisions | ForEach-Object {
        "  $($_.Name): $(@($_.Group | ForEach-Object Src) -join ', ')"
    }) -join "`n"
    throw "Duplicate phone bundle destination(s):`n$collisionDetails"
}

# ─────────────────────────────────────────────────────────────────────────────
#  Size helpers
# ─────────────────────────────────────────────────────────────────────────────
function Get-Excluded([IO.FileInfo]$f) {
    foreach ($p in $FileExclude) { if ($f.Name -like $p) { return $true } }
    foreach ($d in $TreeExclude) { if ($f.FullName -match "[\\/]$([Regex]::Escape($d))[\\/]") { return $true } }
    return $false
}
function Get-TreeFiles([string]$root) {
    Get-ChildItem -LiteralPath $root -Recurse -File | Where-Object { -not (Get-Excluded $_) }
}
function Get-ItemSize($it) {
    switch ($it.Kind) {
        'file'       { (Get-Item -LiteralPath $it.Src).Length }
        'tree'       { (Get-TreeFiles $it.Src | Measure-Object Length -Sum).Sum }
        'qbankmedia' { (Get-ChildItem -LiteralPath $it.Src -Recurse -File | Measure-Object Length -Sum).Sum }
        default      { 0 }
    }
}
function Format-GB($bytes) { '{0,8:N2} GB' -f ($bytes/1GB) }

# ── Report ───────────────────────────────────────────────────────────────────
Write-Host "MedOS phone bundle  (source: $DataRoot)" -ForegroundColor Cyan
$total = 0L
$M | Group-Object Group | ForEach-Object {
    $sz = ($_.Group | ForEach-Object { Get-ItemSize $_ } | Measure-Object -Sum).Sum
    $total += $sz
    '{0,-10} {1}' -f $_.Name, (Format-GB $sz)
}
Write-Host ('-'*26)
Write-Host ('{0,-10} {1}' -f 'TOTAL', (Format-GB $total)) -ForegroundColor Green
Write-Host "Dropped: utdasset_decrypted.sqlite (7.7G), fcontentsearch.db, full umls.sqlite (4.5G->umls_lite 247M), rxnorm.sqlite (958M; baked into drug_reference), ao/ortho+3D, anki, reference_entities, all books except First Aid + Harrison." -ForegroundColor DarkGray

if ($DryRun) { Write-Host "`n(dry run — nothing written)" -ForegroundColor Yellow; return }

# Android SQLite does not consistently provide FTS5. Build a separate accelerator
# from the exact source regions before either output consumes this shared manifest.
$firstAidItems = @($M | Where-Object Group -eq 'firstaid')
if ($firstAidItems.Count) {
    $resolvedFirstAidBuildRoot = [IO.Path]::GetFullPath($FirstAidBuildRoot)
    $firstAidDriveRoot = [IO.Path]::GetPathRoot($resolvedFirstAidBuildRoot)
    if (-not (Test-Path -LiteralPath $firstAidDriveRoot -PathType Container)) {
        throw "First Aid staging drive is unavailable: $firstAidDriveRoot"
    }
    $python = (Get-Command python -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $firstAidBuilder = Join-Path $PSScriptRoot 'build_phone_firstaid_index.py'
    $derivedFirstAidIndex = Join-Path $resolvedFirstAidBuildRoot 'firstaid_index.sqlite'
    & $python $firstAidBuilder --input $firstAidItems[0].Src --output $derivedFirstAidIndex
    if ($LASTEXITCODE -ne 0) { throw 'First Aid Android index conversion failed; no bundle was written.' }
    $firstAidItems[0].Src = $derivedFirstAidIndex
}

# ─────────────────────────────────────────────────────────────────────────────
#  ZIP mode — stream entries straight from source (no staging copy)
# ─────────────────────────────────────────────────────────────────────────────
function Invoke-ZipBuild {
    Add-Type -AssemblyName System.IO.Compression | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null
    $level = if ($Compress) { [IO.Compression.CompressionLevel]::Optimal } else { [IO.Compression.CompressionLevel]::NoCompression }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Out) | Out-Null
    if (Test-Path -LiteralPath $Out) { Remove-Item -LiteralPath $Out -Force }
    $zip = [IO.Compression.ZipFile]::Open($Out, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($it in $M) {
            switch ($it.Kind) {
                'file' { Add-FileEntry $zip $it.Src "data/$($it.Dst)" $level }
                'tree' {
                    $base = (Resolve-Path -LiteralPath $it.Src).Path
                    foreach ($f in Get-TreeFiles $it.Src) {
                        $rel = $f.FullName.Substring($base.Length).TrimStart('\','/').Replace('\','/')
                        Add-FileEntry $zip $f.FullName "data/$($it.Dst)/$rel" $level
                    }
                }
                'qbankmedia' {
                    $base = (Resolve-Path -LiteralPath $it.Src).Path
                    foreach ($f in (Get-ChildItem -LiteralPath $it.Src -Recurse -File)) {
                        $rel = $f.FullName.Substring($base.Length).TrimStart('\','/').Replace('\','/')
                        Add-BytesEntry $zip (ConvertFrom-EncryptedMedia $f.FullName) "data/$($it.Dst)/$rel" $level
                    }
                    Write-Host "  zipped+decrypted media: $($it.Dst)"
                }
            }
            Write-Host "  + $($it.Dst)"
        }
    } finally { $zip.Dispose() }
    Write-Host "ZIP ready: $Out  ($('{0:N2} GB' -f ((Get-Item $Out).Length/1GB)))" -ForegroundColor Green
}
function Add-FileEntry($zip,$src,$entryName,$level) {
    $e = $zip.CreateEntry($entryName, $level); $os = $e.Open()
    try { $fs = [IO.File]::OpenRead($src); try { $fs.CopyTo($os) } finally { $fs.Dispose() } }
    finally { $os.Dispose() }
}
function Add-BytesEntry($zip,[byte[]]$bytes,$entryName,$level) {
    $e = $zip.CreateEntry($entryName, $level); $os = $e.Open()
    try { $os.Write($bytes,0,$bytes.Length) } finally { $os.Dispose() }
}

# ─────────────────────────────────────────────────────────────────────────────
#  ADB mode — push straight from source (qbank media decrypted via per-bank temp)
# ─────────────────────────────────────────────────────────────────────────────
function Resolve-Adb {
    if ($Adb -and (Test-Path -LiteralPath $Adb)) { return $Adb }
    $def = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
    if (Test-Path -LiteralPath $def) { return $def }
    $c = Get-Command adb -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    throw 'adb not found; pass -Adb <path to adb.exe>'
}
function Invoke-AdbDeploy {
    $adb = Resolve-Adb
    $adbArgs = @(); if ($Device.Trim()) { $adbArgs += @('-s',$Device.Trim()) }
    # WSA can't let the app read adb-pushed Android/data (scoped-storage FUSE); stage in
    # /data/local/tmp and run-as cp into internal storage (DatabaseManager reads filesDir/data).
    $remoteBase = if ($Wsa) { "/data/local/tmp/medos/data" } else { "/sdcard/Android/data/$Package/files/data" }
    if ($Wsa) { & $adb @adbArgs shell "rm -rf /data/local/tmp/medos" | Out-Null }
    & $adb @adbArgs shell "mkdir -p '$remoteBase'" | Out-Null
    foreach ($it in $M) {
        $remote = "$remoteBase/$($it.Dst)"
        $parent = $remote.Substring(0, $remote.LastIndexOf('/'))
        & $adb @adbArgs shell "mkdir -p '$parent'" | Out-Null
        & $adb @adbArgs shell "rm -rf '$remote'" | Out-Null
        if ($it.Kind -eq 'qbankmedia') {
            $tmp = Join-Path ([IO.Path]::GetTempPath()) ("medos_" + [Guid]::NewGuid().ToString('N'))
            New-Item -ItemType Directory -Force -Path $tmp | Out-Null
            try {
                $base = (Resolve-Path -LiteralPath $it.Src).Path
                foreach ($f in (Get-ChildItem -LiteralPath $it.Src -Recurse -File)) {
                    $rel = $f.FullName.Substring($base.Length).TrimStart('\','/')
                    $dest = Join-Path $tmp $rel
                    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dest) | Out-Null
                    [IO.File]::WriteAllBytes($dest, (ConvertFrom-EncryptedMedia $f.FullName))
                }
                Write-Host "  push (decrypted media): $($it.Dst)"
                & $adb @adbArgs push "$tmp" "$remote" | Out-Null
            } finally { Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue }
        } else {
            Write-Host "  push: $($it.Dst)"
            & $adb @adbArgs push "$($it.Src)" "$remote" | Out-Null
        }
        if ($LASTEXITCODE -ne 0) { throw "adb push failed for $($it.Dst)" }
    }
    if ($Wsa) {
        Write-Host "Copying into app internal storage (WSA run-as)…"
        & $adb @adbArgs shell "run-as $Package sh -c 'rm -rf files/data && cp -r /data/local/tmp/medos/data files/data'"
        if ($LASTEXITCODE -ne 0) { throw "run-as copy failed (build must be debuggable + installed)" }
        & $adb @adbArgs shell "rm -rf /data/local/tmp/medos" | Out-Null
        Write-Host "Data synced to app internal storage (WSA)." -ForegroundColor Green
    } else {
        Write-Host "Data synced to device: $remoteBase" -ForegroundColor Green
    }
}

if ($Mode -in 'zip','both') { Invoke-ZipBuild }
if ($Mode -in 'adb','both') { Invoke-AdbDeploy }
