---
id: T-015
title: Add JSON logs with scrubbing and the log-privacy test
status: IN_PROGRESS
complexity: medium
risk: medium
agent: sde1-implementer
modules: [web, common]
branch: feat/T-015-json-logs-scrubbing
depends_on: []
design_refs: ["docs/designs/cairn.md#8-privacy-reliability-testing-cicd-observability-and-git", ".claude/rules/data-and-privacy.md"]
threats: [TM-08]
---

# T-015: Add JSON logs with scrubbing and the log-privacy test

## Goal

Log in structured JSON with `jobId` and `documentId`, and prove with a test that no personal
value, document text or money amount ever reaches the logs.

## Context

- Design section 8: structured JSON logs with `jobId` and `documentId`, never personal data.
  Logs never contain document text or personal values, and a test fails if they do.
- `.claude/rules/data-and-privacy.md`: a test scans log output during the test run for known
  fixture personal values and fails if it finds one.
- Spring Boot 4.1 has built-in structured logging (`logging.structured.format.console`); use
  it rather than a new dependency, if it fits. No dependency outside the tech stack.
- T-005 security S3: `Money` and `SourceRef` records print their values in `toString`, so they
  must never be logged; include fixture amounts and assumption labels in the scanned values.
- MDC keys `jobId` and `documentId` are set by later code (jobs worker, upload); this card
  provides the format and the helper, and T-012 and T-013 use them if they merge first.

## Acceptance criteria

1. Given the app running with default settings, Then console logs are one JSON object per line
   with timestamp, level, logger, message and any MDC `jobId` and `documentId`.
2. Given a log call whose message or arguments contain a value from the scrubbing list (an
   amount pattern such as `$1,500.00`, or text longer than a set length from a document
   field), Then the written line has it replaced with a placeholder. The scrubber is a
   fallback; code must not log such values in the first place.
3. Given `LogPrivacyTest`, When the test suite's logs are captured, Then none of these appear:
   the record print forms that carry values (`Money[amount=`, `DocumentCell[`, `UserEntered[`,
   `Assumption[`, `Computed[`), the synthetic profile values used in fixtures, and distinctive
   document text from the golden file (every `source.text` longer than 20 characters). Bare
   numbers are not scanned, because ordinary log lines contain them. The test fails with the
   offending value's name or index, never the value itself.
4. Given an exception logged by the app, Then the stack trace contains no document text (the
   test throws an exception whose message is a fixture value and checks it is scrubbed).
5. Given `docs/threat-model.md`, Then TM-08 lists `LogPrivacyTest` and is marked tested for
   logs (error responses remain for `ErrorResponseTest`).

## Out of scope

- Metrics (observability card).
- Error-response checks beyond logs (`ErrorResponseTest`, with the first API card that returns
  errors; T-012 covers its own).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/main/resources/application.yml` | structured JSON console logging |
| create | `src/main/java/app/cairn/web/internal/logging/...` (or the module the implementer justifies) | scrubbing converter or layout hook, MDC helper |
| create | `src/test/java/app/cairn/LogPrivacyTest.java` and supporting capture | TM-08 |
| modify | `docs/threat-model.md` | TM-08 status |

## Public API

none (an MDC helper may be added to `common` only if it has no Spring dependency).

## Data

- None.

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| `JsonLogFormatTest` | unit | 1 |
| `LogScrubberTest` (table of inputs and expected scrubbed output) | unit | 2, 4 |
| `LogPrivacyTest` | security (TM-08) | 3 |

## Security and privacy

- Trust boundaries touched: none; logs are an output.
- Threats: TM-08.
- Personal data: the test fixtures are synthetic.

## Gates

All gates in `/verify-gates` pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- Whether `LogPrivacyTest` scans the whole suite's logs (one capture across test classes) or
  each test class's own output; the implementer proposes one and the reviewer checks it.
