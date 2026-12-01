# PENDING — imported MDCalc formulas never evaluate

Status: **recorded, intentionally not implemented.** Phase 1 work continues; this
fix is parked until the maintainer says to land it. It is a parser/data-selection
bug, not a formula-engine capability gap, so it should be a small, testable change
with no schema or bundled-data edits.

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

## Intended patch (not applied)

1. **Parser** — swap the sources, keep execution text raw:
   - `formula = readable(calculator.text("formula"))` — human-readable scoring text.
   - `equationLogicText = calculator.text("equationLogicText")?.trim()?.takeIf { it.isNotBlank() }`
     — untouched executable JS.
2. **`CalculatorCatalogRepository` (~144)** — availability is decided by the
   executable field:
   `executable = definition?.fields?.isNotEmpty() == true && !definition.equationLogicText.isNullOrBlank()`
3. **`CalculatorsScreen` (~772)** — execute the executable field:
   `MdCalcFormulaEngine.evaluate(definition.equationLogicText.orEmpty(), safeInputs)`.
4. **`CalculatorsScreen` (~838, `ImportedReferenceContent`)** — show
   `definition.formula` (readable HTML table) as the local scoring notes. Today it
   shows the parser-purified JS under "Local equation notes", which is neither
   useful nor stable.
5. **Tests** — add a parser/regression test in
   `phone/app/src/test/java/com/example/myapplication/data/` with a fixture that
   has an HTML `formula` and a JS `equationLogicText`, asserting:
   - `formula` comes back as plain text without tags,
   - `equationLogicText` still starts with `var calc_output` and keeps
     `&&`, `<`, `>`, and newlines,
   - `MdCalcFormulaEngine.evaluate(definition.equationLogicText!!, inputs)` returns
     the expected output for that fixture.
   Extend, do not replace, `MdCalcFormulaEngineTest.kt`.

No model field is added, so this stays inside Phase 1's "no schema change" rule.
`ImportedCalculatorDefinition` already carries both strings.

## What this fix does not guarantee

Step 1–3 make the correct script reach the engine. Whether an individual formula
then passes the validator is a separate question:

- The catalog formulas commonly use `parseFloat`, `calc_output.push`,
  `toFixed`, `Math.*`, and mixed string output (`value: severity`,
  `value_text: ''`). The engine supports a deliberate subset.
- The validator's failure detail is collapsed to a generic message before it
  reaches the UI (`FormulaFailureReason.UNSUPPORTED_OPERATION`), so a genuine
  unsupported construct is indistinguishable from a wrong input.

So: land the field-selection fix first, then re-measure. Only if real formulas
still fail should a second, narrow change relax specific validator rules or keep
the concrete rejection reason in the error (message text only, still mapped to the
existing enum). Do not widen the engine "just in case".

## Verification when it is un-parked

- New parser regression test plus `MdCalcFormulaEngineTest`, focused JVM tests.
- Full JVM suite and Android-test compilation (`check`, `:app:compileDebugAndroidTestSources`).
- Manual sanity on one radio-based score and one `AIRQ`-style formula on a device
  build — reported as observed or not claimed at all; CI is the only automated proof.
- One commit on `dev`, Checker review, maintainer confirmation, then
  `--force-with-lease` to `HikaruIchijyo/MedOsAndroid:dev` and a green CI run.

## Explicitly out of scope here

- Any schema, database, or bundled-catalog change.
- Committing the MDCalc catalog or any licensed content (it stays a runtime file).
- The MingMing import (Phase 2), which is separately gated.
