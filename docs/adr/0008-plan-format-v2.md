# 0008. Plan format version 2

Status: Proposed
Date: 2026-12-03
Deciders: Director

## Context

The plan format (`src/main/resources/schema/cairn-plan-v1.json`) holds a normalized SBC. While
writing the Aetna and Premera golden files (T-021), three facts turned up that version 1 cannot
hold without guessing (director decision, 2026-12-02):

- Premera prints a pharmacy deductible, separate from the medical deductible ("For pharmacy:
  In-network: $250 Individual / $750 Family. Out-of-network: $250 Individual / $750 Family").
- Aetna prints a prescription out-of-pocket limit inside its out-of-pocket limit ("Prescription
  drugs: Individual $1,200 / Family $3,600").
- Premera's coverage period is "Beginning on or after 01/01/2026" with no end date, but version 1
  requires `coverage_period.end` to be a date.

Changing the format requires a new version number (architecture.md).

## Options considered

### New version with three additive changes (chosen)
- Pros: Nothing is forced into a wrong field. Version 1 files stay valid under version 1.
  A missing end date is stated (`open_ended`), not invented.
- Cons: Two schema files to keep until version 1 is retired.

### Fill the missing end date (for example the end of the plan year)
- Pros: No schema change.
- Cons: Cairn would show a date the document does not print. Rejected (rule 6: never guess).

### Fold pharmacy limits into `deductible` and `oop_max`
- Pros: No schema change.
- Cons: Mixes two different limits, so the engine would apply the wrong one. Rejected.

## Decision

Add `cairn-plan-v2.json` (`$id` `urn:cairn:schema:plan:v2`). It is version 1 with exactly these
changes:

- `schema_version` is `"2"`.
- `limits[].kind` also allows `rx_deductible` and `rx_oop_max`.
- `header.coverage_period.end` may be null. `open_ended` is required: `true` with a null `end`,
  `false` with a date. Cairn never fills in a missing end.

Version 1 is not edited. The Kaiser golden file moves to version 2 with only `schema_version` and
`"open_ended": false` changed. T-021 writes the Aetna and Premera golden files against version 2.

## Consequences

- The normalizer and the engine adopt version 2 in their own task cards. Until then neither reads
  the new limit kinds or an open-ended period, and the `normalize.plan.coverage_end` column
  becomes nullable in the card that builds it (design section 5 is updated).
- Golden files are checked against version 2 locally with `jsonschema` until the JSON Schema
  validator card adds an automated test (recorded in `SOURCES.md`).
- The rules for pharmacy limits in the cost engine are decided in a later card.
