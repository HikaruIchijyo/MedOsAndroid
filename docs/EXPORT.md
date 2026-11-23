# Exporting questions (Anki and PDF)

Phase 4 power feature. Available in **Q-Bank → pick a source → Export questions**, one file per bank
in the currently selected family. Files are written to the shared MedOs folder next to backups
(`/sdcard/MedOs` on Android, `~/MedOs` on desktop), so nothing leaves the device until the user
moves or shares the file.

## Anki

One `.txt` deck per bank in Anki's plain-text interchange format:

```
Front<TAB>Back<TAB>Tags
```

Front = prompt + numbered options; back = correct answer + source explanation + hint (when present);
tags = `medos`, the bank name and `wrong` for wrong-answer decks. Newlines inside a field become
`<br>`, tabs become spaces, so every note is exactly one line.

**Wrong answers only:** Q-Bank › Incorrect answers has a download button that exports the currently
filtered misses as `wrong`-tagged decks, one per bank.

**Import in Anki:** File › Import › select the file › Note type **Basic** › Separator **Tab** ›
enable **Allow HTML** › Import.

## PDF

One `.pdf` per bank, produced by a small dependency-free writer (`PdfExport.kt`) that emits a valid
PDF 1.4 with Helvetica text and a correct cross-reference table. Each question is a block with
prompt, options, correct answer and explanation, paginated to about 50 lines per A4 page. Text is
ASCII-only (unsupported characters become `?`) — images and styling are deliberately not embedded.

## Checks

```
./gradlew :desktopApp:run --args="--anki-export-selftest"
./gradlew :desktopApp:run --args="--pdf-export-selftest"
./gradlew :desktopApp:run --args="--pdf-export-dump /tmp/out.pdf"
```

`--external-qbank-check <zip>` also builds an Anki deck from the imported bank, so a third-party
pack is verified from import through to a real export.
