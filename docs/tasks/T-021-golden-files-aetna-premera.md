---
id: T-021
title: Write hand-checked golden files for the Aetna and Premera SBCs
status: IN_PROGRESS
complexity: medium
risk: medium
agent: orchestrator
modules: []
branch: test/T-021-golden-aetna-premera
depends_on: [T-020]
design_refs: [".claude/rules/testing.md#fixtures", "docs/designs/cairn.md#3-why-the-data-is-messy"]
threats: [TM-17]
---

# T-021: Write hand-checked golden files for the Aetna and Premera SBCs

## Goal

Give the parser, validator and reconciliation cards a trusted expected result for two more
insurers, so "SBCs from at least 3 different insurers extract correctly" can be tested.

## Context

- `kaiser-seattle-most-standard-2026.golden.json` (T-006) is the model: format
  `src/main/resources/schema/cairn-plan-v1.json` (the new files use v2, `cairn-plan-v2.json`, from T-023, director 2026-12-02), conventions in `SOURCES.md` (text joining,
  page splits, bare copays, ER mapping, deductible without a tier split).
- Golden JSON is checked by hand by the orchestrator before it is trusted (`testing.md`).
- Premera is a PPO: it prints in-network and out-of-network columns, so this is the first
  golden file with two networks. Aetna's POS prints the SBC on pages 1 to 7 and notices after.

## Acceptance criteria

1. Given each new fixture, Then `<name>.golden.json` validates against `cairn-plan-v2.json`
   with Python `jsonschema` (Draft 2020-12, format checker on), run locally as in T-006 and
   T-023 and recorded in `SOURCES.md`. There is no schema test in the build yet; the JSON
   Schema validator card adds it (TASKS.md).
2. Given each golden file, Then it records every limit (deductible and out-of-pocket per tier
   and network), every services row for every printed network with its type per the grammar
   and the director's rules, every coverage-example amount, and `source.page` and
   `source.text` for each value, using the Kaiser conventions.
3. Given a cell the grammar does not cover, Then it is listed in `SOURCES.md` under "Cells the
   grammar does not cover" for that fixture, with its text and page, not forced into a type.
4. Given `SOURCES.md`, Then each fixture's section says who checked the golden file, how
   (page images and text extraction compared), and when.
5. Given the independent reviewer, When it re-reads at least 10 values per file from the PDF
   pages itself, Then every one matches.

## Out of scope

- Any parser or extraction code. Changes to the plan schema (a new schema version would need
  its own card).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/test/resources/fixtures/sbc/aetna-seattle-most-preventive-2026.golden.json` | golden |
| create | `src/test/resources/fixtures/sbc/premera-standard-ppo-2026.golden.json` | golden |
| modify | `src/test/resources/fixtures/sbc/SOURCES.md` | how each was made, uncovered cells |

## Public API

none.

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| local `jsonschema` validation against v2 (recorded in `SOURCES.md`) | review | 1 |
| independent reviewer spot check (in the review report) | review | 5 |

## Security and privacy

- Trust boundaries touched: none (hand-written data from public documents).
- Threats: TM-17 (no personal data in fixtures).
- Personal data: none.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has evidence
- [ ] Gates pass
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- If a fixture's coverage-example rows do not all parse under the current grammar, "Done
  means" requires either a different fixture or a grammar extension; the orchestrator brings
  that choice to the director instead of guessing.

## Notes

- The orchestrator writes this card's content itself, so an independent reviewer that never
  saw the work checks it, as T-006 was checked.
