# Imported MDCalc formulas never evaluate

Status: **implemented.** The parser now hands the executable field to the engine,
keeps that field raw, and the engine validates structure instead of running a
type-inference pass, so the bundled JavaScript subset actually reaches Rhino.
This is a parser/data-selection bug first, followed by a validator-capability
gap that had to be closed for the corpus to run locally.

## Symptom

Every imported MDCalc calculator shows the generic local failure:

> This formula uses unsupported local operations. Reference details are shown below.

The fields render, input validation passes, and the press of Calculate always ends
in `FormulaFailureReason.UNSUPPORTED_OPERATION` (or `STATIC_VALIDATION`) from
`MdCalcFormulaEngine`'s static validator, for every calculator in the catalog.

## Root cause

The live catalog stores two different strings per calculator:

| JSON field | Content | Real example start |
| --- | --- | --- |
| `formula` | HTML scoring/interpretation table for display | ` <table>…` |
| `equationLogicText` | executable JavaScript | `var calc_output = [];` |

`MdCalcDefinitionParser.parseCalculator` reads the **display** field into the model
slot the UI executes:

```kotlin
// phone/app/src/main/java/com/example/myapplication/data/MdCalcDefinitionParser.kt
formula = calculator.text("formula"),                       // HTML table
equationLogicText = readable(calculator.text("equationLogicText")),  // JS, but purified for display
```

`CalculatorsScreen` then hands that HTML to the JS engine:

```kotlin
// CalculatorsScreen.kt ~772
MdCalcFormulaEngine.evaluate(definition.formula.orEmpty(), safeInputs)
```

HTML is not JavaScript, so Rhino's parser fails and the validator reports
`UNSUPPORTED_OPERATION` with the generic message. Nothing about the calculator's
logic is ever reached.

### Catalog evidence

Device file (runtime data, never committed):
`/sdcard/Android/data/com.example.myapplication/files/data/WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json`
— 17,437,433 bytes, `count: 830`, exported from MDCalc 5.4.7.

Counted with BusyBox `grep -c` on the whole-file JSON:

- `"equationLogicText"` keys: **830**
- `"equationLogicText": "var calc_output` (executable JS): **781**
- `"equationLogicText": ""` (empty): **3**
- `"formula": " <` (HTML display): **809**
- `"formula": "var ` (executable JS): **0**

So the executable text exists for nearly every entry and is never the field the
app executes. The remaining non-`var calc_output` entries need to be looked at
individually before any claim is made about full coverage.

### Second, smaller defect in the same path

`equationLogicText` is run through `CalculatorText.toReadableText` at parse time,
which strips anything shaped like an HTML tag and collapses whitespace. JavaScript
is full of that shape:

- `a < b` / `<` comparisons and `->`-like fragments can be eaten by the tag regex.
- Multi-line formulas get re-indented, which is harmless for JS but makes the
  stored string no longer byte-identical to the catalog.
- Entity decoding rewrites `&amp;&amp;`-style sequences, so `&&` may come back as `&`.

The parser must keep the executable string raw and only purify text at display
time (the UI already calls `readable(...)` on its own display strings).

## Applied patch

1. **Parser** — swap the sources, keep execution text raw:
   - `formula = readable(calculator.text("formula"))` — human-readable scoring text.
   - `equationLogicText = calculator.text("equationLogicText")?.trim()?.takeIf { it.isNotBlank() }`
     — untouched executable JS.
2. **`CalculatorCatalogRepository` (~144)** — availability is decided by the
   executable field:
   `executable = definition?.fields?.isNotEmpty() == true && !definition.equationLogicText.isNullOrBlank()`
3. **`CalculatorsScreen` (~772)** — execute the executable field:
   `MdCalcFormulaEngine.evaluate(definition.equationLogicText.orEmpty(), safeInputs)`,
   with an 8 s coroutine timeout because structural validation may parse a large script.
4. **`CalculatorsScreen` (~838, `ImportedReferenceContent`)** — show
   `definition.formula` (already readable) as the local scoring notes instead of
   the executable script.
5. **Engine** — `MdCalcFormulaEngine` no longer type-infers the script. It keeps a
   hardened Rhino scope, bounded AST structure, a narrow text-growth guard and the
   instruction/wall-clock budget. The budget is the real boundary; the subset of
   JavaScript the corpus uses (truthiness, `switch`, functions, arrays, dates,
   `null`/`undefined`, `typeof`, `console` no-ops) is allowed.
6. **Tests** — the parser regression fixture and the engine suite cover the field
   swap, the untouched operators, and the newly supported JavaScript subset. All
   fixtures are synthetic; no catalog data is committed.

## What this fix does not guarantee

Step 1–3 make the correct script reach the engine. Whether an individual formula
then passes the validator is a separate question:

- The catalog formulas commonly use `parseFloat`, `calc_output.push`,
  `toFixed`, `Math.*`, and mixed string output (`value: severity`,
  `value_text: ''`). The engine supports a deliberate subset.
- The validator's rejection detail now reaches the UI for unsupported/static
  failures: `ImportedCalculationMessages.failure` appends the engine's message as
  one sanitised line (whitespace collapsed, control characters stripped, capped at
  160 characters) after the existing headline, and falls back to the headline when
  the detail is blank or repeats it. Every other reason stays headline-only, and
  the detail argument is only ever the engine's `FormulaRejected.message` — never
  inputs, the snapshot, the formula source, or catalog text.

The field-selection fix and the bounded rejection-detail fix are both delivered on
`features`. A rejected formula now names what failed — for example a parse failure
versus self-referential text growth — without exposing Rhino internals. The
engine's hardening, instruction budget, and wall clock are unchanged; unsupported
constructs are still rejected rather than executed.

## Verification

```sh
./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon
./gradlew :app:compileDebugAndroidTestKotlin --no-daemon
```

Covered classes: `MdCalcFormulaEngineTest` (field selection, parser regression,
rejection-detail messages), `ImportedCalculationStateTest` (reason-specific
failure text, single-line sanitised detail, cap, headline fallback),
`CalculatorRegistryValidationTest`, `CalculatorCatalogRepositoryTest`, and
`RhinoCalculatorSmokeTest`.

## Explicitly out of scope here

- Any schema, database, or bundled-catalog change.
- Committing the MDCalc catalog or any licensed content (it stays a runtime file).
- The MingMing import (Phase 2), which is separately gated.
