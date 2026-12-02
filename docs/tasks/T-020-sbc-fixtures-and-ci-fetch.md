---
id: T-020
title: Add Aetna and Premera SBC fixtures, fetch them in CI, and guard against committed PDFs
status: IN_PROGRESS
complexity: medium
risk: medium
agent: sde1-implementer
modules: []
branch: test/T-020-sbc-fixtures-ci-fetch
depends_on: []
design_refs: [".claude/rules/testing.md#fixtures", "docs/designs/cairn.md#2-users-and-v1-scope"]
threats: [TM-17]
---

# T-020: Add Aetna and Premera SBC fixtures, fetch them in CI, and guard against committed PDFs

## Goal

Give the golden tests three insurers (Kaiser, Aetna, Premera), as "Done means" requires, and
make CI download and verify them, so extraction tests run on real SBCs in every pull request.

## Context

- `src/test/resources/fixtures/sbc/MANIFEST` lists one fixture (Kaiser) as
  `<sha256> <name> <https url>`; `scripts/fixtures/fetch-sbc-fixtures.sh` downloads into the
  git-ignored `pdf/` folder, follows no redirects, caps 10 MB and checks the hash.
- TM-17 is "partly tested": the script's negative cases were run by hand in T-006 and the
  "no PDF tracked" guard is planned.
- The orchestrator chose the two new fixtures (director, 2026-12-02); both were downloaded on
  2026-12-02 and opened with PDFBox 3.0.8 in a throwaway JVM (not encrypted, text layer present):

| Name | Plan | Publisher | URL | SHA-256 | Bytes | Pages |
| --- | --- | --- | --- | --- | --- | --- |
| `aetna-seattle-most-preventive-2026.pdf` | THE CITY OF SEATTLE - MOST CITY: Aetna Choice POS II - Preventive Plan, 01/01/2026-12/31/2026 | City of Seattle, Human Resources (Benefits); Aetna | https://www.seattle.gov/documents/Departments/HumanResources/Benefits/Aetna/2026_MOST_Preventive_SBC.pdf | `76fafe6a8e4d455e616ad4bd2bfce1b53558be037df9e56c8d889eb57c723291` | 899,605 | 10 (SBC pages 1 to 7) |
| `premera-standard-ppo-2026.pdf` | Premera Blue Cross: Standard PPO, beginning on or after 01/01/2026 | Premera Blue Cross | https://www.premera.com/documents/053632_2026.pdf | `51e1704958c19fd43ee1f36916ab08989fa4185d0659c2918e6ffa4036cf57ed` | 1,325,804 | 7 |

## Acceptance criteria

1. Given `MANIFEST`, Then it lists the two new fixtures with the names, URLs and hashes above,
   and `SOURCES.md` has a section for each in the Kaiser format (plan, publisher, URL,
   SHA-256, size and pages, fetched date, personal-data check, golden file "added in T-021").
2. Given a fresh checkout, When `scripts/fixtures/fetch-sbc-fixtures.sh` runs, Then it prints
   `OK` for all three files.
3. Given the CI workflow, When a pull request runs, Then a step runs the fetch script before
   the Maven build, the build fails if the script fails, and the downloaded PDFs are never
   uploaded as artifacts or cached outside the job.
4. Given `git ls-files ':(icase)*.pdf'`, When `FixturePdfNotTrackedSecurityTest` runs, Then the
   list is empty; a test adds a mixed-case `x.Pdf` to a temporary git repository and shows the
   same check catches it.
5. Given the fetch script, When `FetchSbcFixturesScriptTest` runs it against a temporary copy
   with a stub `curl` on `PATH`, Then each negative case fails with exit code 1 or 2 and leaves
   no file: a wrong hash, a name with `..` or `/`, an `http://` URL, an empty MANIFEST, and a
   last line without a newline still being read.
6. Given `docs/threat-model.md`, Then TM-17 is `tested (T-020)` with these test names.

## Out of scope

- Golden JSON for the new fixtures (T-021) and extraction tests (T-019).
- Any change to the script's behavior beyond what a failing test proves is needed.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/test/resources/fixtures/sbc/MANIFEST`, `SOURCES.md` | two fixtures |
| modify | `.github/workflows/ci.yml` | fetch step before the build |
| create | `src/test/java/app/cairn/fixtures/FixturePdfNotTrackedSecurityTest.java` | criterion 4 |
| create | `src/test/java/app/cairn/fixtures/FetchSbcFixturesScriptTest.java` | criterion 5 |
| modify | `docs/threat-model.md` | TM-17 |

## Public API

none.

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `FixturePdfNotTrackedSecurityTest` | security | 4 |
| `FetchSbcFixturesScriptTest` | security | 2, 5 |
| CI run on the pull request (the fetch step's `OK` lines) | CI | 3 |

## Security and privacy

- Trust boundaries touched: files downloaded from the internet (fixtures), the CI workflow.
- Threats: TM-17.
- Personal data: none. Both PDFs are blank plan summaries published for all members.
- The CI change is a workflow change: the orchestrator asks the director before pushing.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none

## Notes

- The script's tests must not reach the network: they use a stub `curl` that copies a local
  file.
