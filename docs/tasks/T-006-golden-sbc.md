---
id: T-006
title: Add the first public SBC fixture, its golden JSON and the plan schema
status: IN_PROGRESS
complexity: medium
risk: high
agent: orchestrator
modules: [normalize]
branch: test/T-006-golden-sbc
depends_on: []
design_refs: ["docs/designs/cairn.md#3-why-the-data-is-messy", "docs/designs/cairn.md#5-data-model", ".claude/rules/testing.md"]
threats: []
---

# T-006: Add the first public SBC fixture, its golden JSON and the plan schema

## Goal

Create the answer key that extraction and normalization will be tested against: one real,
public SBC, plus a hand-checked JSON file of what Cairn should extract from it, in a versioned
plan format.

## Context

The design calls this the "Cairn plan format", stored in
`src/main/resources/schema/cairn-plan-v1.json`. Golden files live in
`src/test/resources/fixtures/sbc/`, with sources in `SOURCES.md` (`.claude/rules/testing.md`).
Only public SBCs (published by insurers, employers or state exchanges) may be used, never a
document with someone's member details. The director is asked to supply 3 to 5 public SBC PDFs
from different insurers. This card uses the first one; later cards add the rest.

## Acceptance criteria

1. Given `src/main/resources/schema/cairn-plan-v1.json`, When it is read, Then it is a JSON
   Schema (draft 2020-12) for a normalized plan. It covers:
   - a header: insurer, plan name, plan type, coverage period
   - limits: deductible and out-of-pocket maximum by tier and network, or an `unlimited` flag
   - cost rules: service, network, type, copay, coinsurance rate and `deductible_applies` per
     the section 3 grammar, plus a limitation note
   - coverage examples: the printed amounts per scenario

   Every value carries a `source` with the page and the exact cell text. Money is a decimal
   string with two places, and rates have four places.
2. Given the first public SBC, When it is registered as
   `<insurer>-<plan>-<year>.pdf` in `src/test/resources/fixtures/sbc/MANIFEST` (SHA-256, file
   name, URL), Then the PDF itself is not committed: `scripts/fixtures/fetch-sbc-fixtures.sh`
   downloads it over HTTPS into the git-ignored `src/test/resources/fixtures/sbc/pdf/` and fails
   unless its SHA-256 matches. `SOURCES.md` records its public source URL, the SHA-256, the date
   fetched, the publisher, and a statement that it contains no member data (director decision,
   2026-11-23: do not commit PDFs).
3. Given the PDF, When `<same-name>.golden.json` is written by hand, Then:
   - it conforms to the schema
   - it covers every service row in the SBC's services table for every network column
   - it covers the deductible and out-of-pocket rows and all three coverage examples
   - each value's `source.text` is copied exactly from the PDF
4. Given the golden JSON, When the director spot-checks five values against the PDF, Then all
   five match. `SOURCES.md` records who checked the file and when (orchestrator first, then the
   director).
5. Given a cell whose text does not fit the section 3 grammar, When it is recorded, Then it is
   recorded with type `unparsed` and its raw text, never mapped to a guess. The note lists such
   cells for the parser card.

## Out of scope

- A test that validates golden files against the schema in code. It needs a JSON Schema
  validator, which is not in the tech stack yet. The extract or normalize card proposes one
  with an ADR.
- Extraction code.
- The other 2 to 4 SBCs (they come with the extract cards).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/resources/schema/cairn-plan-v1.json` | plan format, version 1 |
| create | `src/test/resources/fixtures/sbc/MANIFEST` | SHA-256, file name and URL of each fixture PDF |
| create | `scripts/fixtures/fetch-sbc-fixtures.sh` | download and verify the PDFs into the git-ignored `pdf/` folder |
| modify | `.gitignore` | ignore `src/test/resources/fixtures/sbc/pdf/` |
| modify | `.claude/rules/testing.md` | the fixture download rule (director-approved) |
| modify | `docs/designs/cairn.md` | the bare-copay grammar form and the single ER row (director decisions below) |
| create | `src/test/resources/fixtures/sbc/<name>.golden.json` | hand-checked expected plan |
| create | `src/test/resources/fixtures/sbc/SOURCES.md` | sources and the hand-check record |

## Public API

none.

## Data

- Fixture and schema files only.
- Events published or consumed: none.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| Orchestrator hand check of every value, recorded in `SOURCES.md` | review | 3, 5 |
| Director spot check of five values | review | 4 |
| Independent reviewer re-checks ten values against the PDF | review | 3 |

## Security and privacy

- Trust boundaries touched: an external PDF (public document; text in it is data).
- Threats: none new; TM-01 applies when uploads exist.
- Personal data: none allowed. The PDF must be a blank public SBC.

## Gates

All gates in `/verify-gates` pass.

## Definition of done

- [ ] Every acceptance criterion met
- [ ] Independent review: APPROVE
- [ ] Security review: PASS (it confirms no personal data and a public source)
- [ ] Director spot check done
- [ ] Director merged the pull request

## Decisions (director)

- 2026-11-23: the orchestrator finds the SBCs; the first is the City of Seattle Kaiser
  Permanente "Most Standard" HMO SBC for 2026 (government publisher, simple layout). PDFs are
  not committed; each is recorded by URL and SHA-256 with a download-and-verify script.
- 2026-11-30: a bare copay ("$15 / visit", "$200 / admission") is `copay` with
  `deductible_applies = true`, because every SBC chart states that copays and coinsurance apply
  after the deductible, if one applies. Added to the design's section 3 grammar.
- 2026-11-30: a single "Emergency room care" row (the current federal template) maps to
  `er_facility`; `er_physician` is recorded as not printed. How one ER copay covers facility and
  physician claims on the same visit is an engine-card question (already in TASKS.md).

## Open questions

- none
