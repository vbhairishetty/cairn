---
id: T-023
title: Add version 2 of the plan format for pharmacy limits and open-ended coverage periods
status: IN_PROGRESS
complexity: low
risk: medium
agent: sde1-implementer
modules: []
branch: feat/T-023-plan-format-v2
depends_on: []
design_refs: ["docs/designs/cairn.md#5-data-model", ".claude/rules/architecture.md#data-ownership"]
threats: []
---

# T-023: Add version 2 of the plan format for pharmacy limits and open-ended coverage periods

## Goal

Let golden files and, later, the normalizer record three facts real SBCs print that version 1
cannot hold, instead of forcing them into fields or guessing: a separate pharmacy deductible, a
separate prescription out-of-pocket limit, and a coverage period with no printed end date.

## Context

- `src/main/resources/schema/cairn-plan-v1.json` (`$id` `urn:cairn:schema:plan:v1`) is the plan
  format. Changing it requires a new version number (architecture.md).
- Director decision 2026-12-02 (T-021 findings): Premera's SBC prints a pharmacy deductible
  ("For pharmacy: In-network: $250 Individual / $750 Family. Out-of-network: $250 Individual /
  $750 Family") and a coverage period "Beginning on or after 01/01/2026" with no end; Aetna's
  prints "Prescription drugs: Individual $1,200 / Family $3,600" inside its out-of-pocket limit.
  Version 1 requires `coverage_period.end` and has only `deductible` and `oop_max` limits.
- No JSON Schema validator is in the build yet (a later card adds one with an ADR). Golden files
  are validated locally with Python `jsonschema` 4.23.0, as in T-006, and the result is recorded
  in `SOURCES.md`.

## Acceptance criteria

1. Given `src/main/resources/schema/cairn-plan-v2.json` (`$id` `urn:cairn:schema:plan:v2`), Then
   it is version 1 with exactly these changes: `schema_version` is `"2"`; `limits[].kind` also
   allows `rx_deductible` and `rx_oop_max`; `header.coverage_period.end` may be `null`, and when
   it is null the period has `"open_ended": true` (required in v2, `false` when an end is
   printed). Version 1 is unchanged.
2. Given the Kaiser golden file, When it is moved to v2, Then only `schema_version` and
   `"open_ended": false` change, and it validates against v2.
3. Given eight deliberately broken copies (an `rx_oop_max` with a bad amount, a null end with
   `open_ended` false, an end with `open_ended` true, an unknown limit kind, `schema_version`
   "1" under v2, and three from T-006's set), Then each is rejected by `jsonschema` against v2;
   the commands and results are recorded in `SOURCES.md`.
4. Given `docs/designs/cairn.md` section 5, Then it names v2, the two limit kinds and the
   open-ended period, and says a missing end is never filled in by Cairn.
5. Given `docs/adr/0008-plan-format-v2.md`, Then it records why v2 exists, the three facts, and
   that the normalizer and engine adopt v2 in their own cards.

## Out of scope

- Golden files for Aetna and Premera (T-021 writes them against v2).
- Any Java code, normalizer or engine change; the prescription grammar (T-024).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/resources/schema/cairn-plan-v2.json` | the new version |
| modify | `src/test/resources/fixtures/sbc/kaiser-seattle-most-standard-2026.golden.json` | move to v2 |
| modify | `src/test/resources/fixtures/sbc/SOURCES.md` | validation record |
| modify | `docs/designs/cairn.md` | section 5 |
| create | `docs/adr/0008-plan-format-v2.md` | decision record |

## Public API

none.

## Data

- None (a JSON format, not a table).

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| local `jsonschema` validation of the golden file and the eight broken copies (recorded in `SOURCES.md`) | review | 1, 2, 3 |

## Security and privacy

- Trust boundaries touched: none. Personal data: none.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has evidence
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none

## Notes

- The automated schema test arrives with the JSON Schema validator card (TASKS.md).
