# Phase 2 preparation — MingMing data import (GATED)

Status: **plan preparation only.** `phone/docs/PHASED-PLAN.md` blocks Phase 2 until
the maintainer records the issue **and** an explicit data-policy approval. This
document is the material to approve or reject. It contains no import code, no
bundled data, no catalog fixture from licensed sources, and no schema change.

Allowed before approval: this document, the seam inventory below, acceptance
criteria, and the issue text draft.
Not allowed before approval: parser or repository changes, new catalog files, new
SQLite tables/columns, committing licensed text, or pushing anything related to
Phase 2.

## 1. What "import MingMing data" should mean here

MingMing content lands in the **same places the app already reads at runtime**:

```
<app data>/WSA/.../catalog/*.json      → MdCalcDefinitionParser → CalculatorCatalogRepository.loadMdCalc
<app data>/lexi/calc/calc.sqlite       → CalculatorCatalogRepository.loadLexi
native CalculatorRegistry (Kotlin)     → already compiled, never imported
```

Nothing new is invented. Phase 2 adds a third loader (or a third file under an
existing loader) that produces `CalculatorCatalogEntry` values, and nothing else.
If a requirement cannot be met by `CalculatorCatalogEntry` as it exists today, the
requirement is wrong — not the model.

That constraint is what makes the phase small, reversible, and reviewable, and it
is why the gate can be honest: there is no half-built import to remove if the
maintainer says no.

## 2. Seam inventory (read-only findings)

| Concern | Where it already lives |
| --- | --- |
| Catalog assembly, dedupe, sort | `CalculatorCatalogRepository.load` — joins Lexi + MDCalc, drops native duplicates by normalized title, `distinctBy(source:title)`, sorts by category then title |
| Availability taxonomy | `CalculatorCatalogRepository.classify` → `VALIDATED` / `REFERENCE` / `UNAVAILABLE_DATA` |
| Runtime-failure downgrade | `CalculatorCatalogRepository.effectiveStatus` — a failed formula is never shown as validated |
| Display purification | `CalculatorText.toReadableText` via `readableDescription` / `readable` |
| Entry identity + routing | `CalculatorCatalogEntry.id`, `source`, `localContent: LocalContentLocator` (`NativeCalculator`, `LexiDocument`, `UtdTopic`) |
| Catalog file discovery | `DatabaseManager.getMdCalcCatalogFile` (three candidate relative paths), `getLexiCalcDb`, `dataDirs` / `findExisting` |
| Imported definition model | `ImportedCalculatorDefinition`, `ImportedCalculatorField`, `ImportedCalculatorOutput`, `ImportedCalculationMessages`, `ImportedCalculationState` |
| Formula execution | `MdCalcFormulaEngine.evaluate` (Rhino, bounded), reached only from `CalculatorsScreen` |
| Search | `CalculatorCatalogEntry.searchText` consumed by the existing calculator search |
| Deep links | `CalculatorCatalogIds.normalize`, `resolveAfterLoad`, `resolveLocalUtdCalculatorLink`, `SearchService.localContentLocator`, `MainActivity`'s `calc://` scheme |

Two properties matter for import work:

- **`source` is display and routing metadata.** It is not an enum, so a new source
  string needs no model change, but `classify` already special-cases `"Native"`
  and `load` special-cases nothing — a new source flows through unchanged.
- **`id` must be stable.** `CalculatorCatalogIds.normalize` is the single
  canonicalization point used by catalog lookup and deep links, so an import must
  mint ids that normalize deterministically and never collide with
  `lexi_*`, `mdcalc_*`, or native ids.

## 3. FIX 1 — identity, display text, search text

Acceptance criteria (all testable without device data):

1. Every imported entry gets `id = "mingming_<stable source key>"`, where the key
   is stable across exports (not a row order, not a timestamp).
2. `title` and every field label pass through the readable-text helper; no raw
   HTML, entities, or markup reaches the UI.
3. `description` is either sourced from imported text or the existing neutral
   fallback wording; no marketing copy is invented.
4. `searchText` contains title, category/topic, and any imported synonyms, joined
   with spaces, so the existing calculator search finds the entry by every term
   the source uses.
5. `category` is derived from imported topic/system fields when present, else
   falls back to the existing `inferCategory(title)`. No new category vocabulary.
6. Duplicate titles against native, Lexi, or MDCalc entries do **not** upgrade to
   the imported copy: the native calculator wins (existing filter is preserved).

No new model fields. If an imported field has no home, it is dropped or folded
into `description`/`searchText`, not added to the schema.

## 4. FIX 2 — availability states and routing

1. Imported entry with display content only → `REFERENCE`, `localContent` pointing
   at whatever local artifact actually exists, or `null` when there is none.
2. Imported entry with an approved executable local formula → `VALIDATED` only
   after the Phase 1 formula path is fixed and the formula passes the engine's
   validator. Until then it stays `REFERENCE`. (See
   `PENDING-CALCULATOR-FORMULA-FIX.md` — the same field-selection bug would
   silently apply to any imported formula.)
3. Data present in configuration but file missing on device → `UNAVAILABLE_DATA`,
   never a crash and never an empty-looking validated calculator.
4. Existing filters survive: category filter, availability filter, and text search
   behave identically before and after import; an import must not reorder or
   relabel existing MDCalc/Lexi entries.
5. Deep links: only locators the app can actually resolve are emitted. No
   `calc://` URL is minted for an entry without a registered native calculator id.
6. Failure to load the import is logged and yields `emptyList()` — the same
   containment `loadLexi`/`loadMdCalc` already use. A broken import must never
   break the calculator catalog.

## 5. Data-policy checklist (must be answered in writing before code)

The maintainer's approval needs to cover, at minimum:

- [ ] License/terms for the MingMing source explicitly allow **offline local use**
      inside the app.
- [ ] They allow storing the derived text on the user's device
      (runtime pack, not committed to Git).
- [ ] They allow or forbid **redistribution** of the text, and whether any of it may
      be committed as a test fixture.
- [ ] Attribution/source wording required in the UI, if any.
- [ ] Exact scope approved: which calculators/sections, and whether executable
      formula logic is included or reference text only.
- [ ] Whether the content may be shipped inside the APK or must stay a separate
      downloaded pack.
- [ ] No patient data, credentials, or licensed third-party tables inside the
      imported text.
- [ ] Rollback: how the pack is removed, and that removal degrades to the current
      catalog without data loss.
- [ ] Confirmation that nothing here requires a schema change or a `versionCode`
      bump beyond the normal release flow.

Unanswered rows are open risks, not implicit approvals.

## 6. Issue text draft (for the maintainer to record)

> **Phase 2: import approved MingMing calculator/reference content**
>
> Goal: surface MingMing calculators and reference entries in the existing
> calculator catalog, alongside native, Lexi, and MDCalc entries.
>
> Scope: a runtime-loaded import through `CalculatorCatalogRepository`; no schema
> change; no licensed text committed to Git; no bundled data in the APK unless the
> data policy explicitly allows it.
>
> Requirements: stable ids, readable display text, searchable text, honest
> availability states (`REFERENCE` unless a formula is locally executable),
> preserved filters and deep links, contained load failures.
>
> Blocked on: recorded data-policy approval covering license, offline storage,
> redistribution/attribution, scope, and rollback (see
> `phone/docs/PHASE2-MINGMING-PREP.md`).
>
> Verification: isolated-fixture JVM tests for parsing/normalization/merging,
> existing catalog tests, full JVM suite, Android-test compilation, green CI.

## 7. Verification plan (for when the gate opens)

- **JVM, pure logic:** parser and merge tests with hand-written fixtures that
  contain **no licensed text** — markup labels, a stable id, one duplicate title
  against a fake native entry, one entry with a formula and one without.
  Extend `CalculatorCatalogRepositoryTest.kt` and add a MingMing parser test next
  to it.
- **Android test:** only the `Context`-dependent loading (file discovery, empty
  file, malformed JSON, missing directory) belongs in `app/src/androidTest/`.
- **Never** point a test at the developer's installed data pack
  (`PHASED-PLAN.md` rule).
- Then: full JVM suite, Android-test compilation, CI green on the push.
- No claim of device behavior without observed output; CI is the automated proof.

## 8. Stop conditions

Stop and ask the maintainer if:

- the data policy is ambiguous on redistribution or on executable formula logic;
- supporting an approved field would require a model or schema field;
- imported titles collide with native calculators in a way that changes which
  tool a user reaches;
- the import would need bundled licensed data to satisfy the requirement;
- the work starts to depend on the pending formula fix landing first (then
  sequence it: Phase 1 fix, verify, then Phase 2).

## 9. Open questions

1. Which MingMing calculators/sections are approved, and is there a canonical
   source identifier to build stable ids from?
2. Reference text only, or executable formulas too?
3. Pack shipped in the APK, or downloaded into the existing runtime data folder?
4. Required attribution wording, and where it should appear?
5. Who signs off on the recorded issue, and where is that record kept?
