# Drug data (`<drug-reference>.sqlite`)

A deep dive into the drug database — the most complex source. 192 MB, 2,663 drugs. Built from
a drug reference, a clinical reference, terminology and regulatory labels. Build
metadata lives in `build_meta` (e.g. `drug_count=2663`, `rxcui_match_rate=0.8840`,
`structured_dosing_rate=0.9283`, `rx_ready_dosing_rate=0.0894`).

## Identity & presentation

| Table | Rows | Role |
|---|---|---|
| `drugs` | 2,663 | Canonical drug: `drug_id`, `generic_name`, `drug_class`, links to source/ref-entity ids, regulatory + black-box flags |
| `drug_quick_info` | 2,668 | Denormalised card: `generic_name, brand_names, drug_class, dose_snippet, bbw_snippet, regulatory_status, search_text` — the primary read model for lists/cards |
| `drug_aliases` | 13,543 | Names/synonyms with terminology `tty`, `matched_rxcui` |
| `drug_brands` | 5,556 | Brand names (country) |
| `drug_ingredients` / `drug_strengths` / `drug_dose_forms` / `drug_ndc` | 2,889 / 24,521 / 16,802 / 68,676 | Ingredients, strengths, forms/routes, NDC packages |
| `drug_atc`, `drug_class_nodes`, `drug_class_membership`, `drug_class_tags` | 1,502 / 1,202 / 3,478 / 2,669 | ATC codes and therapeutic class hierarchy/tags |
| `drug_terminology_links`, `drug_id_aliases`, `terminology_dedupe_candidates` | 2,347 / 5 / 18 | terminology linking, dedupe history |

## Clinical sections (the source text)

`drug_sections` (57,107 rows): `drug_id, section_key, source, content_html, content_text,
content_len`. This is the full monograph body, split by section — dosing, warnings, interactions,
etc. Structured tables below are extracted from these sections and each row keeps a
`source_section_id` back-reference.

## Structured dosing — `drug_dosing_rules` (35,773 rows)

The core of the dose calculator. Columns:

- **Identity/context:** `drug_id`, `indication_id`, `population` (`adult` 21,654 / `pediatric`
  14,119), `route`, `dose_form`, `schedule_context`, `is_prn`, `prn_reason`, `notes`.
- **Weight-based dose:** `mg_per_kg_low`, `mg_per_kg_high`, `max_mg_per_kg_day`, `max_mg_per_kg_dose`.
- **Fixed dose:** `fixed_dose_low`, `fixed_dose_high`, `dose_unit`, `dose_basis` (`per_dose` 9,873 /
  `per_day` 7,988 / null 17,912).
- **Frequency/duration:** `divisions_per_day`, `frequency_code`, `default_duration_days`,
  `duration_low_days`, `duration_high_days`.
- **Ceilings:** `max_mg_per_day`, `max_mg_per_dose` (see also `drug_dose_ceilings`, 1,433 rows).
- **Bounds:** `min_age_years`/`max_age_years`, `min_weight_kg`/`max_weight_kg`.
- **Provenance/quality:** `source_name`, `source_priority`, `source_section_id`, `confidence`,
  `extraction_method`, `review_status` (unreviewed 26,136 / needs_review 9,632 / reviewed 5),
  `parse_warnings`, `rx_ready` (5,964 rows).
- `drug_dose_notes` (267) holds free-form dosing caveats.

## Safety, interactions, adjustments

| Table | Rows | Role |
|---|---|---|
| `drug_indications` | 22,170 | `indication_text`, rank, SNOMED, source section, confidence/review, `label_status` |
| `drug_interactions_quick` | 12,270 | `interacting_rxcui/name`, severity, mechanism, source section |
| `drug_side_effects_quick` | 11,943 | effect text, frequency, confidence/review |
| `drug_warnings_quick` | 4,982 | warning text, severity, confidence/review |
| `drug_adverse_events` | 6,544 | terminology adverse event CUIs, kind (e.g. contraindication), source MED-RT |
| `drug_mechanism` | 6,865 | terminology mechanism CUIs, kind class/drug |
| `drug_indications_terminology` | 5,757 | terminology indication CUIs (`may_treat`) |
| `drug_renal_adjust` | 5,388 | `crcl_min/max`, `adjustment_factor`, `adjustment_text` |
| `drug_hepatic_adjust` | 3,366 | `child_pugh_class`, `adjustment_factor`, `adjustment_text` |

## Extraction quality gates

- `clinical_extraction_runs` (16) — one row per extraction run (versions, totals).
- `clinical_extraction_issues` (48,502) — `issue_type`, `severity`, `message`, `source_section_id`,
  `suggested_action` — the parse/debug log.
- `drug_review_queue` (2,429) — triage: `priority_score`, reason, current/target tier, assignee, status.
- `drug_fts` (FTS5) — `drug_id UNINDEXED, generic_name, brand_names, drug_class, indications`.

## Dose resolution order (contract for the dose screen)

Given a drug + patient (age, weight, CrCl/hepatic) + indication + route/form:

1. **Indication** — filter `drug_dosing_rules` by `indication_id` (fall back to indication-less
   rules when none).
2. **Population** — `adult` vs `pediatric` from age.
3. **Route/form** — narrow by `route` and `dose_form`.
4. **Weight-or-fixed** — if `mg_per_kg_low/high` present, compute from weight; otherwise use
   `fixed_dose_low/high` + `dose_unit`; respect `dose_basis` (per_dose vs per_day).
5. **Ceiling** — cap with `max_mg_per_dose`, `max_mg_per_day`, and the per-kg maxima (and
   `drug_dose_ceilings`).
6. **Organ adjustment** — apply `drug_renal_adjust` by CrCl band and `drug_hepatic_adjust` by
   Child–Pugh class.
7. **Units/duration** — format with `dose_unit`, `divisions_per_day`/`frequency_code`,
   `default_duration_days`; mark `is_prn` with `prn_reason`.

**Safety gate:** prefer rows with `review_status='reviewed'` and `rx_ready=1`; if none, surface the
result as draft/unconfirmed with `confidence`, `parse_warnings` and `source_section_id` so the UI
can show provenance. Never present an unreviewed parsed dose as a verified recommendation.
