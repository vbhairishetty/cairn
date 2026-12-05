---
id: T-025
title: Bound every request in the upload-limits test and confirm the parse time limit under load
status: IN_PROGRESS
complexity: low
risk: medium
agent: sde1-implementer
modules: [web, documents]
branch: test/T-025-upload-limits-test-timeouts
depends_on: []
design_refs: [".claude/rules/testing.md#flaky-tests", "docs/threat-model.md"]
threats: [TM-01]
---

# T-025: Bound every request in the upload-limits test and confirm the parse time limit under load

## Goal

Find out whether the 30-second parse time limit for uploads holds when the machine is busy, and
make `UploadLimitsSecurityTest` fail fast with a clear message instead of hanging, so a slow
answer is either explained or fixed, never retried away.

## Context

- `UploadLimitsSecurityTest.everySpellingOfTheLargeBombIsRefusedWithoutHurtingTheServer` uploads
  9.7 MB PDFs whose compressed streams expand to about 9.5 GB (decompression bombs, TM-01). The
  server must refuse each with `422` `decompression_limit`. The PDF is opened only in a separate,
  heap-capped Java process with a 30-second limit (`cairn.documents.parse-timeout`).
- On 2026-12-03, during a full local build with a load average of about 6, the
  `SPACE_BEFORE_LINE_FEED` case failed with `HttpTimeoutException` after 198 seconds. The upload
  request has a 60-second client timeout; the CSRF-token request and the "unrelated request still
  answers" request in the same test have none. The class passed twice alone (slowest test
  1.1 seconds) and in the next full build; the T-022 reviewer ran it in 10.8 seconds.
- `.claude/rules/testing.md`: a test that fails intermittently is a bug; do not retry it until it
  passes.

## Acceptance criteria

1. Given every HTTP request in `UploadLimitsSecurityTest`, Then each has an explicit timeout
   (upload 60 s, every other request 10 s), and a timeout fails the test with a message naming
   which request stalled.
2. Given the `SPACE_BEFORE_LINE_FEED` case, When it runs 20 times under CPU oversubscription
   (twice as many busy processes as cores, in a throwaway harness, not committed), Then the
   report records, for each run, the server-side time from upload to answer (from the existing
   log line's `durationMs`, or a test-only measurement), the outcome, and the longest time.
2a. Given the separate PDF process alone (`IsolatedPageCounter.countInChild` with the STANDARD
   bomb, production heap and time limit), When it runs 20 times under the same CPU
   oversubscription, Then the report records for each run the child's start time, the answer
   time, the outcome and the exit path, and the longest time. (Added by the director on
   2026-12-04; reworded the same day, decision 2a-a, to what can be measured: a bomb runs the
   child out of memory long before 30 seconds, and every bomb spelling is refused by the decode
   budget on the real upload path, so the child's 30-second limit and self-halt are not reached
   under load. They stay covered by `IsolatedPageCounterTest`'s time-limit and killed-parent
   tests.)
3. Given those results, Then the report states whether the 30-second limit plus the 2-second
   self-halt held in every run. If it did not, stop and return NEEDS_DECISION with the evidence;
   do not raise any limit or timeout.
4. Given the server under that load, When the upload is refused, Then an unrelated `GET` answers
   within 1 second, as the test already asserts, and the assertion message names the elapsed time.
5. Given `docs/threat-model.md` TM-01, Then the row states the measured worst case under load, or
   the residual risk if the limit was exceeded.

## Out of scope

- Changing `cairn.documents.parse-timeout`, the slot cap or any production limit (a director
  decision if criterion 3 finds a problem).
- Renaming tests.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/test/java/app/cairn/web/internal/UploadLimitsSecurityTest.java` | request timeouts, clear messages |
| modify | `docs/threat-model.md` | TM-01 measured worst case |

## Public API

none.

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `UploadLimitsSecurityTest` (every request bounded) | security | 1, 4 |
| 20-run harness under load (evidence in the report) | security | 2, 3 |

## Security and privacy

- Trust boundaries touched: uploaded files (test inputs are synthetic).
- Threats: TM-01 (the parse time limit is the defense being measured).
- Personal data: none.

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

- If the test fails in CI before this card merges, it is not retried; the orchestrator brings it
  to the director.
