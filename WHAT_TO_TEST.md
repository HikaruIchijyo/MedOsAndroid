# What to test

This build carries the full fix batch: calculators/rendering (from the previous pass) plus the
Q-Bank review flow, inline stepper, real Peek previews, PDF long-press highlighting, settings tidy-up
and new ZIP-import entry points. Focus on the sections below.

## Calculators
1. Open **Calculators** — the title shows the full catalog count (191). Search works; category
   chips filter (Dosing / Infusions, Toxicology, Pharmacokinetics, etc.).
2. Open **Fomepizole dosing** — enter weight, pick treatment phase and hemodialysis timing; verify a
   dose (mg and mg/kg), interval and the HD/protocol notes appear.
3. Open **Lung blast injury** — set PaO2/FiO2, infiltrates, bronchopleural fistula and air embolism;
   verify the mild/moderate/severe grade and detail text update with the inputs.
4. Spot-check formula-native ones with known answers: BMI, BSA, IBW, Cockcroft-Gault CrCl, anion gap
   (+ corrected/delta), eGFR (CKD-EPI 2021), MELD / MELD-Na, FENa, QTc, 4T, CHA₂DS₂-VASc, Parkland.
5. Open a **generated/worksheet** entry (e.g. an aminoglycoside level prediction) — confirm it opens
   a usable form and produces an output rather than a dead tap or crash. (These are template
   estimates, not validated source equations — review clinically before relying on them.)

## Rendering
6. Search for a name containing inline HTML (e.g. a title with `<i>…</i>`). Confirm the italic part
   renders italic even in a bold title, on both phone and desktop, and no literal `<i>` shows.
7. Open a UWorld/UTD library item whose text contains `<script>`/`<style>`/HTML comments. Confirm no
   raw JS/CSS/comment text appears — only the cleaned content.

## Q-Bank: inline stepper, resume and incorrect answers
8. Open **Q-Bank → any bank → a subject**. The tutor/timed switch, −/+ stepper and Start button are
   now a normal card in the list (not a floating bar): scroll to the last subject and confirm nothing
   is hidden behind a dock. Tap the count number — a dialog opens; type an exact number (e.g. 25) and
   confirm the summary updates. Leave it blank and confirm it shows "All".
9. Open Q-Bank again with a saved session: the **Resume session** card appears. Uninstall/hide the
   pack that session came from and reopen Q-Bank — the card still appears with a labelled fallback
   and tapping it does not crash.
10. Answer several questions, deliberately missing some, and finish the block. Return to the Q-Bank
    home: an **Incorrect answers · N** card appears. Open it and confirm each entry shows your
    answer, the correct answer and the explanation, with a bank filter when more than one bank is involved.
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
    vertical swipes still scroll the page list and do not create highlights.
15. In single-page mode, long-press still highlights, pinch zoom still works, drag-to-pan still works,
    and tapping an existing highlight still removes it. Highlight mode's immediate drag still works.

## Settings, More and import entry points
16. Settings › Your data has **Backup & restore**; the More sheet no longer shows a second copy.
17. Settings › Tabs & startup lists the tab/pinning controls before the Startup toggles.
18. On a fresh install, onboarding offers **Import full app data (.zip)**: tapping it finishes
    onboarding, mounts the shell and opens the Import sheet. The same button appears at the top of
    Modules and opens the Import sheet there.

## Regression sanity
19. Back navigation out of a question block still asks before leaving; browser tabs, bookmarks,
    notes, highlights and the Library still work; backups still export and restore.
