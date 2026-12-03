---
id: T-022
title: Make the foreign-host large-body test independent of socket buffers
status: IN_PROGRESS
complexity: low
risk: low
agent: sde1-implementer
modules: [web]
branch: test/T-022-host-check-body-test
depends_on: []
design_refs: [".claude/rules/testing.md#flaky-tests", "docs/threat-model.md"]
threats: [TM-11]
---

# T-022: Make the foreign-host large-body test independent of socket buffers

## Goal

Replace the byte-count bound in
`HostHeaderSecurityTest.foreignHostPutWithAHugeFormBodyIsRefusedBeforeTheBodyIsRead` with a check
that does not depend on operating-system buffers or machine load, so `main` cannot turn red by
chance while the test still fails if anything reads a request body before the Host check.

## Context

- T-014 added the test after the security review found that Spring Boot's `FormContentFilter`
  read whole urlencoded PUT bodies before the Host check (TM-11). The fix turned that filter off
  and made `HostHeaderFilter` the first servlet filter.
- The test streams a declared 50 MB body in 1 MB chunks and asserts the client wrote less than
  8 MB before the `421`. How much the client manages to write depends on socket buffer sizes and
  load, not only on the server. It failed once in three full runs on 2026-12-02 (T-020 round 1)
  and passed on reruns. The T-014 reviewer predicted this. `testing.md` treats a flaky test as a
  bug.

## Acceptance criteria

1. Given a raw-socket `PUT /api/v1/documents` with `Host: evil.example`, an urlencoded content
   type and `Content-Length: 52428800`, When the client sends only the request head and no body
   bytes at all, Then the server answers `421` within 5 seconds. If any filter tried to read the
   body, it would wait for bytes that never come and no response would arrive in time.
2. Given the same request with `Host: localhost` and no token, When only the head is sent, Then
   the server answers `403` `csrf_failed` within 5 seconds (no filter before CSRF reads the body).
3. Given the old byte-bound assertion, Then it is removed; the test's name and Javadoc say what
   it now proves.
4. Given mutations in a throwaway copy, When `spring.mvc.formcontent.filter.enabled` is set back
   to true, or `HostHeaderFilter`'s order is moved after the security chain, Then the two tests
   together catch both: the moved Host check fails criterion 1's test (not `421`), and the form
   content filter fails criterion 2's test (no response within 5 seconds), because the Host check
   answers a foreign host before the form filter runs. The report shows each failure. (Corrected
   by the orchestrator on 2026-12-03 after the implementer showed the original wording could not
   hold.)
5. Given the fixed test, When the class runs 50 times in a loop (a throwaway harness, not
   committed), Then it never fails; the report shows the count and the command.

## Out of scope

- Any change to production code or to `RawHttp` beyond a helper that sends only a head and reads
  the response with a timeout.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/test/java/app/cairn/web/internal/HostHeaderSecurityTest.java` | criteria 1 to 3 |
| modify | `src/test/java/app/cairn/web/internal/RawHttp.java` | head-only send with a read timeout, if needed |
| modify | `docs/threat-model.md` | TM-11 test description |

## Public API

none.

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `HostHeaderSecurityTest#foreignHostPutIsRefusedWithoutWaitingForItsBody` | security | 1, 3 |
| `HostHeaderSecurityTest#loopbackPutWithoutATokenIsRefusedWithoutWaitingForItsBody` | security | 2 |
| mutation runs and the 50-run loop (evidence in the report) | security | 4, 5 |

## Security and privacy

- Trust boundaries touched: none new (HTTP requests, in tests only).
- Threats: TM-11 (no request body is read before the Host check); the test becomes deterministic.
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

- If the test fails in CI before this card merges, quarantine it with
  `@Disabled("flaky: T-022")` only after the director agrees.
