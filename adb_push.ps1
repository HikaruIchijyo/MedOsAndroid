# MedOS Phase 0 — ADB push script
# Run from the PC with your Android phone connected via USB.
# Prerequisites: adb in PATH, USB debugging enabled, phone authorized.
#
# Remote base: /sdcard/Android/data/com.sanjay.medos/files/
# Estimated total: ~13 GB, ~20 min on USB 3

$REMOTE = "/sdcard/Android/data/com.sanjay.medos/files"
$DATA   = "D:\MedOS\data"

function Push($local, $remote) {
    Write-Host "`n>>> adb push $local -> $remote" -ForegroundColor Cyan
    adb push $local $remote
}

# Verify device is connected
$device = adb devices | Select-String "device$"
if (-not $device) {
    Write-Error "No ADB device found. Connect phone and authorize USB debugging."
    exit 1
}
Write-Host "Device found: $device" -ForegroundColor Green

# --- AMBOSS ---
Push "$DATA\amboss\amboss-2025.db"          "$REMOTE/amboss/amboss-2025.db"
Push "$DATA\amboss\Images\"                 "$REMOTE/media/amboss/"

# --- UpToDate ---
# utdasset_decrypted.sqlite is pushed as utdasset.sqlite (the app reads this name)
Push "$DATA\uptodate\utdasset_decrypted.sqlite"  "$REMOTE/uptodate/utdasset.sqlite"
Push "$DATA\uptodate\utdtoc.db"                  "$REMOTE/uptodate/utdtoc.db"
Push "$DATA\uptodate\fcontentsearch.db"          "$REMOTE/uptodate/fcontentsearch.db"
Push "$DATA\uptodate\utdqf.sqlite"               "$REMOTE/uptodate/utdqf.sqlite"
Push "$DATA\uptodate\utd_index.sqlite"           "$REMOTE/uptodate/utd_index.sqlite"
Push "$DATA\uptodate\unidex.en.sqlite"           "$REMOTE/uptodate/unidex.en.sqlite"

# --- Drugs ---
Push "$DATA\drug_reference.sqlite"  "$REMOTE/drugs/drug_reference.sqlite"

# --- Glossary & Concept Links ---
Push "$DATA\glossary.db"           "$REMOTE/glossary/glossary.db"
Push "$DATA\concept_links.sqlite"  "$REMOTE/glossary/concept_links.sqlite"

# --- Disease Reference ---
Push "$DATA\cliniccons_disease_reference.sqlite"  "$REMOTE/disease/cliniccons_disease_reference.sqlite"
Push "$DATA\reference_entities.sqlite"            "$REMOTE/disease/reference_entities.sqlite"

# --- Lexicomp (7 modules) ---
foreach ($mod in @("1-patch","calc","Cliniccons","e-TG","martindalf","mm","triselff")) {
    Push "$DATA\Lexi\$mod\"  "$REMOTE/lexi/$mod/"
}

# --- QBank ---
Push "$DATA\uworld\STEP-1-2026-march\uworldSTEP1-2026-march.db"  "$REMOTE/qbank/step1/uworldSTEP1-2026-march.db"
Push "$DATA\uworld\STEP2-2026-march\uworldSTEP2-2026-march.db"   "$REMOTE/qbank/step2/uworldSTEP2-2026-march.db"

# Push QBank HTML explanation files
Get-ChildItem "$DATA\uworld\STEP-1-2026-march\" -Filter "*.html" | ForEach-Object {
    adb push $_.FullName "$REMOTE/qbank/step1/$($_.Name)"
}
Get-ChildItem "$DATA\uworld\STEP2-2026-march\" -Filter "*.html" -ErrorAction SilentlyContinue | ForEach-Object {
    adb push $_.FullName "$REMOTE/qbank/step2/$($_.Name)"
}

# --- AO Data ---
Push "$DATA\ao\"  "$REMOTE/ao/"

Write-Host "`n=== All pushes complete ===" -ForegroundColor Green
Write-Host "Verify on device: adb shell ls $REMOTE" -ForegroundColor Yellow
