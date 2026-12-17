---
id: T-031a
title: Raise the engine's usage count cap to 2,001 so the High scenario fits
status: IN_PROGRESS
complexity: low
risk: medium
agent: sde1-implementer
modules: [engine]
branch: feat/T-031a-engine-count-cap
depends_on: [T-030]
design_refs: ["docs/designs/cairn.md#6-cost-engine-and-how-we-prove-it-is-correct"]
threats: [TM-16]
---

# T-031a: Raise the engine's usage count cap to 2,001 so the High scenario fits

## Goal

The High scenario doubles each expected count and adds one emergency room visit, so a user count
of 1,000 becomes 2,001 and exceeded the engine's 1,000 cap (T-030 security L1). Director decision
c (2026-12-16): the engine accepts 0 to 2,001; the profile a user enters stays capped at 1,000 by
the profile, web and CLI cards.

## Context

- `engine.UsageProfile` rejects counts outside 0 to 1,000 with
  `EngineInputException("counts must be between 0 and 1000")`; `EngineBoundsSecurityTest` pins the
  edges and a largest-input case (31 medical services at the cap and the price cap; 30 are charged
  because in-network preventive is $0).
- Design section 6 says: "Usage counts are bounded to 0 to 1,000 per service and price assumptions
  to $0.00 to $99,999.99, so every sum fits `Money`." TM-16's T-030 clause says "counts 0 to 1,000"
  and "largest reachable total about 3.62 billion". `PriceAssumption.java` has the comment "36
  services x 1,000 uses".
- TASKS.md has the note "T-031 (T-030 security L1, director decision pending)".

## Acceptance criteria

1. Given `UsageProfile`, Then counts 0 to 2,001 are accepted and anything else throws
   `EngineInputException("counts must be between 0 and 2001")`; tests at -1, 0, 2,001, 2,002,
   `Integer.MIN_VALUE` and `Integer.MAX_VALUE`.
2. Given the largest-input case (31 medical services at 2,001 and price 99,999.99, largest premiums
   9,999,999.99 x 52), Then `notCounted` (and `counted` in the counted variant) is
   6,002,999,399.70, premiums 519,999,999.48, total 6,522,999,399.18, lines 62,031, finishing within
   5 s; the bound for all 31 charged services is 6,723,099,379.17, under `Money`'s limit.
3. Given the docs, Then design section 6's sentence reads "Usage counts are bounded to 0 to 2,001
   per service (twice the 1,000 a user can enter, plus one, so the High scenario fits) and price
   assumptions to $0.00 to $99,999.99, so every sum fits `Money`."; TM-16's T-030 clause says
   "counts 0 to 2,001" and "largest reachable total about 6.72 billion"; the `PriceAssumption`
   comment says "31 medical services x 2,001 uses".
4. Given TASKS.md, Then the pending T-031 note is replaced by "T-031 (director decision c,
   2026-12-16): the engine accepts counts 0 to 2,001; profile, web and CLI cards cap a user-entered
   count at 1,000 and reject more with a 400 or a CLI usage error."

## Out of scope

- Scenarios (T-031b) and property tests (T-031c); the profile, web and CLI caps.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/main/java/app/cairn/engine/UsageProfile.java`, `PriceAssumption.java` (comment) | criterion 1, 3 |
| modify | `src/test/java/app/cairn/engine/EngineBoundsSecurityTest.java` | criteria 1, 2 |
| modify | `docs/designs/cairn.md` (section 6), `docs/threat-model.md` (TM-16), `TASKS.md` | criteria 3, 4 |

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `EngineBoundsSecurityTest` (updated edges and largest inputs) | security | 1, 2 |

## Security and privacy

- Threats: TM-16 (a higher cap; every sum still fits `Money`). No new input path.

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

- none (decision c and the wording are approved)
