# What to test

This build carries the full fix batch: calculators/rendering (from the previous pass) plus the
Q-Bank review flow with its floating start dock, real Peek previews, PDF long-press
highlighting, settings tidy-up and new ZIP-import entry points. Focus on the sections below.

## Calculators
1. Open **Calculators** — the title shows the full catalog count (193). Search works; category
   chips filter (Dosing / Infusions, Toxicology, Pharmacokinetics, etc.). Open a calculator and
   confirm every field starts **empty** — no invented weight, age or reference number is prefilled,
   and the grey example text is only a hint. Leave the form untouched and confirm there is no result.
2. Open **Fomepizole dosing** — enter weight, pick treatment phase and hemodialysis timing; verify a
   dose (mg and mg/kg), interval and the HD/protocol notes appear.
3. Open **Lung blast injury** — set PaO2/FiO2, infiltrates, bronchopleural fistula and air embolism;
   verify the mild/moderate/severe grade and detail text update with the inputs.
4. Spot-check formula-native ones with known answers: BMI, BSA, IBW, Cockcroft-Gault CrCl, anion gap
   (+ corrected/delta), eGFR (CKD-EPI 2021), MELD / MELD-Na, FENa, QTc, 4T, CHA₂DS₂-VASc, Parkland.
   Every dropdown now shows its **question** as the field label (e.g. "CHF / LV dysfunction",
   "Age ≥ 75") above the current choice — no bare Yes/No without context. On **CHA₂DS₂-VASc**,
   choose "Yes (+2)" for both Age ≥ 75 and Prior stroke/TIA and confirm the score adds 2 for each;
   previously those answers read back as "No" and scored 0. Check the same on other weighted scores
   (HAS-BLED, Wells, CHA₂DS₂-VASc) and graded choices (Schwartz constant, formula pickers).
5. Open a **generated/worksheet** entry (e.g. an aminoglycoside level prediction) — confirm it opens
   a usable form and produces an output rather than a dead tap or crash. (These are template
   estimates, not validated source equations — review clinically before relying on them.)

## Rendering
6. Search for a name containing inline HTML (e.g. a title with `<i>…</i>`). Confirm the italic part
   renders italic even in a bold title, on both phone and desktop, and no literal `<i>` shows.
7. Open an installed clinical-reference library item whose text contains `<script>`/`<style>`/HTML comments. Confirm no
   raw JS/CSS/comment text appears — only the cleaned content. Encoded tags (`&lt;i&gt;`) and encoded
   `<style>` blocks are decoded before stripping, so no literal `<i>` or `.nowrap { … }` rule leaks
   into clinical reference or Q-Bank text either.

## Q-Bank: floating dock, resume and incorrect answers
8. Open **Q-Bank → any bank → a subject**. The tutor/timed switch, − / number / + stepper and
   Start button are a **floating dock pinned above the bottom**: scroll to the last subject and
   confirm the list reserves space so nothing is hidden behind it. Before selection the count is a
   neutral 40; after selecting a subject it auto-adjusts to the smaller of 40 and the questions
   actually available. Use − and + to change the block by one, or tap the count to type an exact
   number (e.g. 25) — leave it blank for "All". Confirm the summary and Start label track every
   change and the count never exceeds what is available.
9. Open Q-Bank again with a saved session: the **Resume session** card appears. Uninstall/hide the
   pack that session came from and reopen Q-Bank — the card still appears with a labelled fallback
   and tapping it does not crash.
10. Answer several questions, deliberately missing some, and finish the block. Return to the Q-Bank
    home: an **Incorrect answers · N** card appears. Open it and confirm each entry shows your
    answer, the correct answer and the explanation, with a bank filter when more than one bank is involved.
    The count is **live**: mark another answer wrong, go back, and the number/entry updates immediately
    with no reload. Long-press a question or explanation on this screen to search/highlight it like
    the readers. If a saved answer's pack was removed, a note explains it instead of looking empty.
11. Tap **Redo only these** — the player opens with only the missed questions ("Incorrect answers ·
    redo" in the header). Answering them correctly removes them from the incorrect list next time.
12. On the Incorrect screen, tap the clear icon and confirm in the dialog: the wrong records are
    removed while correct progress in the same bank stays.

## Peek preview
13. Long-press a search result whose summary was blank (topic, drug, glossary term, calculator, bank).
    The Peek sheet now shows real text from that item's source, not "No preview available". Items with
    no source text still fall back to their own summary.

## PDF long-press highlighting
14. Open a PDF book in the in-app reader, in **continuous** mode. Long-press a line: a highlight is
    created after the press; a small drag after the long press extends the selection. Ordinary
    vertical swipes still scroll the page list and do not create highlights. The page is a rendered
    bitmap, so long-pressing it is the highlight tool, not a text-selection menu.
15. In single-page mode, long-press still highlights, pinch zoom still works, drag-to-pan still works,
    and tapping an existing highlight still removes it. Highlight mode's immediate drag still works.
16. Long-press the **note text** in the reader's Highlights & notes dialog, the saved passage or note
    on the **Highlights** screen, and a book highlight note in the **Library**: each opens the Copy /
    Search / Highlight / Add-note menu. Long notes on cards still truncate to two or three lines.

## Settings, More and import entry points
17. Settings › Your data has **Backup & restore**; the More sheet no longer shows a second copy.
18. Settings › Tabs & startup lists the tab/pinning controls before the Startup toggles.
19. On a fresh install, onboarding offers **Import full app data (.zip)**: tapping it finishes
    onboarding, mounts the shell and opens the Import sheet. The same button appears at the top of
    Modules and opens the Import sheet there.

## Encrypted source ZIP import
20. Import the encrypted universal source ZIP from the Modules **Import** sheet (or put it in the
    inbox and tap Import). Instead of failing, the app asks for a **password**; enter it and the
    databases inside are decrypted, converted and installed one at a time. The secret stays in memory
    for that import only — it is never written to a log, a pack or settings, and the ~40 GB archive is
    never extracted to a plain copy.
21. The same archive also accepts its **three internal keys** as eight-hex-digit words separated by
    spaces (`k0 k1 k2`), for builds that hold the recovered keys outside the repository.
22. Enter a **wrong** password and confirm the dialog reports it and offers a retry without aborting
    the rest of the batch; **Skip** leaves that file pending and carries on with the other files.
23. On the **Convert** screen, an encrypted ZIP in the scanned folder shows an extra
    **Archive password (or three keys)** field. Fill it before converting an encrypted archive; the
    field clears as soon as the run starts. Ordinary, unencrypted databases and packs convert with
    the field left blank.

## Large raw-data ZIP import (e.g. medos-phone-data.zip)
24. Put an unencrypted source ZIP containing several SQLite databases (one over 1 GB) in the inbox
    and import it. It completes without the app abruptly dying: databases already installed from that
    same file are reported as **already installed** and skipped — no redundant conversion.
25. A database larger than 1 GB is copied verbatim into its pack (no `VACUUM INTO`) and its table list
    is shown without row counts. Open the installed pack and confirm its large database still lists
    tables on the **metadata-only** sheet (file, size, tables, row counts) — there is no generic row
    browser (Phase 9). Re-importing the same ZIP is fast and does not crash.

## Filters and tab history
26. On **Search**, pick a source filter, open a result, then come back — the same source filter is
    still selected. Do the same with a **Calculators** category chip: it survives a detail round-trip.
27. Switch between top-level tabs and confirm each returns to the screen you left, and Back walks that
    tab's own history rather than jumping to its root.

## Regression sanity
28. Back navigation out of a question block still asks before leaving; browser tabs, bookmarks,
    notes, highlights and the Library still work; backups still export and restore.

## Device gate — Open-with / Share-to, discovery & navigation (pending)

> Requires a real device and a source app (Files, Telegram). **Never use real medical data** —
> use only the synthetic `tools/testdata/user-deck-fixture.zip` and throwaway packs. This is a
> pending acceptance gate, not a blocker for the code merge.

29. **Share-to / Open-with** — from Files, tap the synthetic `tools/testdata/user-deck-fixture.zip`
    and choose MedOS as the open-with target. The **Import sheet opens by itself**, shows progress,
    and ends with a visible success line in the log. Repeat from Telegram's share sheet with the
    same file: same result, imported once (no duplicate).
30. **Visible failure** — share a file MedOS cannot import (e.g. a plain `.txt`). An **Import failed**
    dialog appears with the reason; dismissing it leaves the app usable. No silent no-op.
31. **Unknown DB discovery** — with an installed pack that contains a nested database with
    its own manifest (e.g. at `data/nested-vendor-db-pediatrics-2024/`), open **Modules**.
    The database appears under **Databases · N** (unknown-schema ones first), and tapping it opens a
    **metadata-only** screen showing file, size, tables and row counts — never a row browser. The
    family/subject label comes from the source path, never invented.
32. **Q-Bank recent opens populated** — start a block in a bank/subject, leave, then tap the **Recent**
    entry from Home. It opens that subject with questions, not "No question is available".
    Re-import the bank so ids change (or restore a backup with the old numeric route) and tap the
    recent again: it still resolves to the right subject, or prunes itself and lands on the Q-Bank
    picker with the family preselected.
33. **More pin persists** — in **More**, pin an unpinned tile with its pin icon; the bottom bar updates
    immediately. Restart the app: the pin persists. "Edit navigation" opens the existing Navigation
    settings screen; unpinning there returns the tile to More.
34. **Installed-first ordering** — with both installed and pending packs present, **Modules** lists
    installed modules first and a separate **Pending import · N** section at the bottom; counts and
    empty states are correct and tapping behaviour is unchanged.
