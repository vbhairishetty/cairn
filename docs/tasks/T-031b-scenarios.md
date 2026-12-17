---
id: T-031b
title: Give every plan its low, expected, high and worst-case cost
status: IN_PROGRESS
complexity: medium
risk: high
agent: sde2-implementer
modules: [engine]
branch: feat/T-031b-scenarios
depends_on: [T-031a]
design_refs: ["docs/designs/cairn.md#6-cost-engine-and-how-we-prove-it-is-correct"]
threats: [TM-16, TM-08]
---

# T-031b: Give every plan its low, expected, high and worst-case cost

## Goal

Return the four scenario numbers design section 6 promises for every plan: low, expected and high
(simulated) and worst case (not simulated).

## Context

- T-030 (merged): `CostEngine.estimate(plan, usage, tier, prices)` returns `EstimateResult`
  (`Estimated`, `NotComparable`, `MissingPrices`); R1a throws `EngineInputException` when more
  `er_physician` than `er_facility` visits on a plan without a physician row. T-031a: `UsageProfile`
  accepts counts 0 to 2,001; a user-entered count is at most 1,000 (profile, web and CLI cards).
- Design section 6 "Scenarios shown for every plan": Low is half of each expected count, rounded
  down; Expected is the profile; High is twice each expected count plus one emergency room visit
  (`er_facility` and `er_physician`); Worst case is premiums plus the in-network out-of-pocket
  maximum, plus the separate in-network pharmacy maximum when the plan prints one, minus the HSA
  contribution, or "no maximum" when either is unlimited.
- Readiness review of the earlier T-031 (2026-12-16) asked to define: counts above 1,000, kept zero
  counts, the worst case with an absent maximum, its source list, and precedence.

## Public API (engine root)

```java
/** A simulated usage scenario. */
public enum Scenario { LOW, EXPECTED, HIGH }
/** The not-simulated worst case. toString prints the variant only. */
public sealed interface WorstCase {
  record Bounded(Money total, SourceRef source) implements WorstCase {}
  record NoMaximum() implements WorstCase {}
  record NotComparable(boolean perPaycheckMissing, boolean paychecksPerYearMissing) implements WorstCase {}
}
/** The four results for one plan. toString prints variant names only. */
public record ScenarioSet(EstimateResult low, EstimateResult expected, EstimateResult high, WorstCase worst) {}
// CostEngine
public ScenarioSet scenarios(ValidatedPlan plan, UsageProfile expected, CoverageTier tier, PriceAssumptions prices);
public static UsageProfile scenarioUsage(Scenario scenario, UsageProfile expected);
```

## Acceptance criteria

1. Given `scenarioUsage` for any scenario (EXPECTED included), Then:
   - a null scenario throws `EngineInputException("scenario must not be null")` and a null profile
     `EngineInputException("expected usage must not be null")`;
   - any expected count above 1,000 throws `EngineInputException("expected counts must be at most
     1000")`;
   - otherwise: LOW is each count / 2 rounded down, keeping every
   service of the profile (a result of 0 stays as an entry); EXPECTED is the profile; HIGH is 2 x
   each count, plus 1 `ER_FACILITY` and 1 `ER_PHYSICIAN` (entries created when absent); the network is
   kept. Worked example: `{PRIMARY_CARE: 5, ER_FACILITY: 0}` gives LOW exactly
   `{PRIMARY_CARE: 2, ER_FACILITY: 0}` and HIGH exactly
   `{PRIMARY_CARE: 10, ER_FACILITY: 1, ER_PHYSICIAN: 1}`; an expected ER count of 1,000 gives HIGH 2,001 (other
   services 2,000); 1,001 is rejected for every scenario.
2. Given `scenarios`, Then it first checks the expected profile with the criterion 1 rule (once,
   before computing anything), then returns low, expected and high as `estimate` of each scenario's
   usage, each independently `Estimated`, `NotComparable` or `MissingPrices` (a missing ER price
   affects only HIGH, tested). It adds no R1a check of its own: R1a throws when `estimate` of
   any scenario's usage would throw (premiums known and that scenario's used services all priced);
   because LOW halves counts, LOW can throw where EXPECTED returns `MissingPrices` (security S1,
   pinned by a test); with missing
   premiums or a missing price the three results are returned as `estimate` gives them (both
   combinations tested). HIGH and LOW keep R1a when EXPECTED does (2p+1 <= 2f+1 and
   floor(p/2) <= floor(f/2) when p <= f).
3. Given the worst case, with limits looked up for `tier.limitTier()` and `IN_NETWORK` exactly (never
   the profile's network, no fallback), Then in this order: missing premiums give `NotComparable`
   with the premiums flags; a medical maximum that is absent or `Unlimited` gives `NoMaximum`; a
   separate pharmacy maximum that is `Unlimited` gives `NoMaximum`; otherwise `Bounded(premiums +
   medical maximum + pharmacy maximum when present - HSA contribution)`, never clamped, with source
   `Computed([premiums source, medical maximum source, pharmacy maximum source when present, HSA
   source])` in that order (the HSA source is included even when the contribution is 0, as in
   `Estimate`). Plan limits and premiums are bounded by T-029 (each limit at most 9,999,999.99), so the
   largest worst case, 519,999,999.48 + 2 x 9,999,999.99, fits `Money`. Worked rows: premiums 2,400.00, medical 6,000.00, pharmacy 1,500.00, HSA
   500.00 gives 9,400.00; with no pharmacy maximum 7,900.00; with an `Unlimited` pharmacy maximum
   `NoMaximum`; with no medical maximum `NoMaximum`; with premiums 600.00, medical 1,000.00, HSA
   2,000.00 gives -400.00.
4. Given design section 6's Worst case row, Then "If either maximum is `unlimited`" becomes "If the
   in-network maximum is missing, or either maximum is `unlimited`" (the absent case the engine
   already treats as no maximum); nothing else in the row changes.
5. Given `toString` of `Scenario`, `WorstCase` (`Bounded`, `NoMaximum`, `NotComparable`) and
   `ScenarioSet`, Then it prints no amounts or usage counts (TM-08), added to
   `EngineAmountsNotPrintedSecurityTest`; the canonical constructors reject null components with a
   fixed-message `EngineInputException` (`"<component> must not be null"`, with the record
   component's name, for example `"low must not be null"`).
6. Given every public type and method, including the nested `WorstCase` records, Then it has a one-
   or two-sentence Javadoc. Tests refer to `WorstCase.NotComparable` qualified, to keep it apart from
   `EstimateResult.NotComparable`.
7. Given TM-16, Then `EngineBoundsSecurityTest` gains the cases expected 1,000 (accepted, HIGH
   computed) and 1,001 (rejected), and TM-16's T-030 clause adds "`scenarioUsage` rejects an expected
   count above 1,000 before doubling (T-031b)".

## Out of scope

- Property tests and generators (T-031c); storing estimates and the comparisons API.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/engine/Scenario.java`, `WorstCase.java`, `ScenarioSet.java` | public API |
| modify | `src/main/java/app/cairn/engine/CostEngine.java` | `scenarios`, `scenarioUsage` |
| modify | `docs/designs/cairn.md` (section 6 Worst case row) | criterion 4 |
| create | `src/test/java/app/cairn/engine/ScenarioUsageTest.java`, `ScenariosTest.java`, `WorstCaseTest.java` | criteria 1 to 3 |
| modify | `src/test/java/app/cairn/engine/EngineAmountsNotPrintedSecurityTest.java`, `EngineBoundsSecurityTest.java` | criteria 5, 7 |
| modify | `docs/threat-model.md` (TM-16) | criterion 7 |

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `ScenarioUsageTest` | unit | 1 |
| `ScenariosTest` | unit | 2 |
| `ScenariosTest.lowCanThrowTheEmergencyRuleWhenExpectedOnlyMissesAPrice` (security S1) | unit | 2 |
| `WorstCaseTest` (every worked row, precedence, exact source list) | unit | 3 |
| `EngineAmountsNotPrintedSecurityTest` | security | 5 |
| `EngineBoundsSecurityTest` | security | 7 |

## Security and privacy

- Threats: TM-16 (expected counts capped at 1,000 before doubling), TM-08 (no amounts printed).

## Gates

All gates in `/verify-gates` must pass; `engine` line coverage at least 80%.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none (the Worst case row wording in criterion 4 is approved with the card)
