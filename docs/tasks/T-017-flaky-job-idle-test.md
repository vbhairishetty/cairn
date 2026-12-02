---
id: T-017
title: Fix the flaky JobWorkerPauseIT idle test
status: IN_PROGRESS
complexity: low
risk: low
agent: sde1-implementer
modules: [jobs]
branch: test/T-017-flaky-job-idle-test
depends_on: []
design_refs: [".claude/rules/testing.md#flaky-tests"]
threats: []
---

# T-017: Fix the flaky JobWorkerPauseIT idle test

## Goal

Make `JobWorkerPauseIT.awaitIdleReturnsTrueAtOnceWhenNothingRuns` deterministic, so a passing
`main` never turns red by chance.

## Context

The test failed once in three full runs during T-012 ("Expecting value to be true but was
false"). The T-012 independent reviewer measured the cause: `@BeforeEach` ends with
`jobs.resume()`, so the worker polls every 50 ms, and `JobWorker.pollOnce` counts every poll as
in flight while it runs its lease-recovery and claim queries. `awaitIdle(Duration.ZERO)`
returned false in 51 of 2,000 calls (2.6%) with the worker resumed, and 0 of 2,000 when paused.
The production meaning is right: delete-everything pauses the worker, then waits. Only the test
assumes a resumed worker is idle. `.claude/rules/testing.md` treats a flaky test as a bug.

## Acceptance criteria

1. Given the test, When it checks that nothing runs, Then it first calls `jobs.pause()`, waits
   with `assertThat(jobs.awaitIdle(WAIT)).isTrue()`, and then asserts
   `jobs.awaitIdle(Duration.ZERO)` is true.
2. Given the fixed test, When it runs 200 times in a loop (a throwaway harness, not committed),
   Then it never fails; the report shows the count.
3. Given the other `JobWorkerPauseIT` and `JobQueueIT` tests, When they are read, Then no other
   assertion assumes a resumed worker is idle; any that does is fixed the same way.

## Out of scope

- Any change to `JobWorker` or `JobQueue` production code.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/test/java/app/cairn/jobs/internal/JobWorkerPauseIT.java` | pause before asserting idle |

## Public API

none.

## Data

- None.

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| `JobWorkerPauseIT.awaitIdleReturnsTrueAtOnceWhenNothingRuns` (fixed) | integration | 1 |
| 200-run loop (evidence in the report) | integration | 2 |

## Security and privacy

- None.

## Gates

All gates in `/verify-gates` pass.

## Definition of done

- [ ] Every acceptance criterion has evidence
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
