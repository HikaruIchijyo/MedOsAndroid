# What to test (build after `ad3948c`)

This build fixes the CI compile error and refreshes the calculator/docs work. Focus on these.

## Calculators (main change)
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
6. From a calculator result, check Reset/Copy/history and that opening as a tab shows a sensible
   preview.

## Rendering fixes
7. Search for a name containing inline HTML (e.g. a title with `<i>…</i>`). Confirm the italic part
   renders italic even in a bold title, on both phone and desktop, and no literal `<i>` shows.
8. Open a UWorld/UTD library item whose text contains `<script>`/`<style>`/HTML comments. Confirm no
   raw JS/CSS/comment text appears — only the cleaned content.

## Regression sanity
9. PDF reader still opens; drag-to-highlight in highlight mode still works and tap-to-remove still
   removes a highlight. (Long-press-to-highlight is NOT part of this build — see open items.)
10. Q-Bank opens a block from the subject screen; the stepper and Start button still work; an
    in-progress session still offers Resume.

## Known open items (NOT in this build)
- Full "Incorrect questions" review screen (all wrong answers across banks).
- Inline/always-visible stepper placement and unconditional Resume card on the Q-Bank main screen.
- PDF long-press-to-select (currently highlight-mode drag only).
- Peek card showing real repository preview text instead of a mostly blank summary.
- Backup & restore de-duplicated out of More; Navigation settings reordered (tabs above toggles).
- "Import full app data (.zip)" entry points on startup and Modules screens.
