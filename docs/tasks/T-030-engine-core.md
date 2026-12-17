---
id: T-030
title: Compute a plan's yearly cost with the six-step engine
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [engine]
branch: feat/T-030-engine-core
depends_on: [T-029]
design_refs: ["docs/designs/cairn.md#6-cost-engine-and-how-we-prove-it-is-correct", "docs/designs/cairn.md#4-architecture"]
threats: [TM-16, TM-08]
---

# T-030: Compute a plan's yearly cost with the six-step engine

## Goal

Given a validated plan, a usage profile, a coverage tier and price assumptions, compute the
yearly cost with a line-by-line breakdown exactly as design section 6 specifies (including the
D2a pharmacy limits and copay exemption), as a pure, deterministic function. The core takes a
list of priced events, so the reconciliation card can feed it CMS claims later.

## Context

- Design section 6 (as updated by T-029) is the algorithm: the pseudocode block, the six steps,
  "Pharmacy limits" and "Copays exempt from the deductible". T-029 (merged) gives
  `validate.ValidatedPlan`, `CostRule`, `PlanLimit`, `Premiums`, `DeductibleTreatment` and the
  `common` enums. `Money` (`plus`, `minus`, `times(BigDecimal)`, `min`) is in `common`.
- `engine` may depend on `common`, `validate` and `rules`; this card uses only the first two.
- Director decisions that shape this card:
  - 2026-12-02: when a plan does not print `er_physician` (`notPrinted` holds it) and has an
    `er_facility` rule, price `er_physician` with the `er_facility` rule, labeled an assumption.
  - D8a (2026-12-04): that substituted price is merged into the facility event, so the facility
    copay is charged once per visit.
  - D2a (2026-12-05): pharmacy limits and the plan-level copay exemption.
- Hand-worked cases already agreed (TASKS.md, T-021 review):
  `copayPlusCoinsuranceAppliesDeductibleToCoinsurancePartWhenPlanExemptsCopays` (unmet $1,250
  deductible, $357.31 claim, "$150 copay + 20%": copay $150.00, deductible $207.31, coinsurance
  $0.00); `rxRuleUsesRxDeductibleWhenPlanPrintsOne` ($300 brand claim, rx deductible $250, 20%
  after: deductible $250.00, coinsurance $10.00).
- T-029 security S4: plan amounts are bounded per value only; this card bounds the inputs so
  sums fit `Money`.
- Out of this card (T-031): scenarios (low, expected, high, worst), property tests.
- The core charges cost sharing per event. CMS claims list one visit as several same-day lines;
  the reconciliation card merges same-visit claims before calling the core (TASKS.md note updated
  in this card's close-out). Reconciliation lives in the `engine` module, since the core is
  internal. Each CMS claim needs a distinct `priceSource`, and lines are matched to claims by it.
- Wiring: `web` and `cli` construct `CostEngine` (no Spring bean); `engine/package-info.java`
  already allows `common`, `validate` and `rules`.

## Public API (engine root package)

```java
public final class CostEngine {                       // stateless; public no-arg constructor
  public EstimateResult estimate(ValidatedPlan plan, UsageProfile usage, CoverageTier tier,
      PriceAssumptions prices);
}
public record UsageProfile(Map<Service, Integer> counts, Network network) {   // counts 0..1,000
  public UsageProfile(Map<Service, Integer> counts) { this(counts, Network.IN_NETWORK); } }
public record PriceAssumption(Money price, SourceRef source) {}               // 0.00..99,999.99
public record PriceAssumptions(Map<Service, PriceAssumption> prices) {}
public sealed interface EstimateResult {
  record Estimated(Estimate estimate) implements EstimateResult {}
  record NotComparable(boolean perPaycheckMissing, boolean paychecksPerYearMissing) implements EstimateResult {}
  record MissingPrices(Set<Service> services) implements EstimateResult {}   // used, but no price
}
public record Estimate(Money total, Money premiums, SourceRef premiumsSource, Money counted,
    Money notCounted, Money hsaCredit, SourceRef hsaSource, List<EstimateLine> lines,
    Set<Service> noRule, boolean complete) {}
public record EstimateLine(Service service, Network network, Money price, Money deductible,
    Money copay, Money coinsurance, Money notCovered, Money share, boolean capped,
    SourceRef ruleSource, SourceRef priceSource) {}
/** Module base exception: an engine input was constructed out of bounds (a programmer error). */
public class EngineInputException extends RuntimeException { public EngineInputException(String message); }
```

Internal (`engine.internal`), the reconciliation-ready core:

```java
sealed interface CostEvent {
  record Covered(Service service, Money price, SourceRef priceSource) implements CostEvent {}
  record CoveredAs(Service service, Money price, SourceRef priceSource, SourceRef ruleSource)
      implements CostEvent {}   // priced with service's rule, but the line shows this ruleSource
  record Excluded(Money price, SourceRef priceSource) implements CostEvent {}   // never capped
}
record Breakdown(Money counted, Money notCounted, List<EstimateLine> lines,
    List<ExcludedLine> excluded, Set<Service> noRule) {}
record ExcludedLine(Money price, SourceRef priceSource) {}
final class CostCalculator {
  static Breakdown run(ValidatedPlan plan, LimitTier tier, Network network, List<CostEvent> events);
}
```

## Acceptance criteria

1. Given `CostCalculator.run`, Then it follows the section 6 pseudocode line for line, in the
   order the events are given: limits for the given tier and the exact network (no fallback to
   another network); step 1 (in-network or preferred preventive is $0, before the rule lookup);
   a missing rule adds the service to `noRule` and emits no line; `not_covered` adds the full
   price to `notCounted` (line with `notCovered = price`, `share = 0`); `free`, `copay`,
   `coinsurance` and `copay_plus_coinsurance` per the pseudocode, with the exempt branch when
   `plan.deductibleTreatment().copaysExemptFromDeductible()` and the rule's deductible applies;
   `ded` and `oop` select the pharmacy counters for `Service.isPharmacy()` when the plan has
   that limit for the tier and network, else the medical ones; `Excluded` events add to
   `notCounted` only. "No maximum" applies when the selected maximum is `Unlimited` or absent;
   an absent deductible is $0.
2. Given each line, Then `deductible + copay + coinsurance = share` exactly; the coinsurance part
   is rounded half up to cents and the others are exact; when step 5 caps the share, the parts are
   reduced in reverse order of accrual (coinsurance, then copay, then deductible; for the exempt
   branch, coinsurance, then deductible, then copay) and `capped` is true. The deductible counter
   is reduced only by the deductible part actually paid after the cap (director R3a, 2026-12-16);
   with one shared maximum this equals the old pseudocode. `CapAllocationTest` includes the
   cross-counter case: medical deductible $3,000 shared with drugs, separate rx maximum $1,500, a
   $5,000 drug claim with 20% after: share capped at $1,500.00, all deductible, the medical
   deductible left at $1,500.00; a following $2,000 medical claim with 20% after pays $1,500.00 +
   $100.00 = $1,600.00.
3. Given each step, Then `CostCalculatorStepsTest` has a hand-worked case, including: a $1,000
   claim against a $1,500 deductible with 20% after ($1,000.00, all deductible); a claim spanning
   the deductible ($300 left, $500 claim, 20% after: $340.00 = $300.00 + $40.00); a copay above the
   price ($30 copay, $20 claim: $20.00); copay plus coinsurance with the deductible met ($250 copay,
   20%, $1,250 claim: $450.00); the cap reached mid-event ($300 deductible left, $100 out-of-pocket left, $500 claim, 20% after:
   uncapped $340.00 = $300.00 + $40.00, capped share $100.00 = deductible $100.00, coinsurance
   $0.00, `capped` true); the exempt branch capped (Premera case with $100 out-of-pocket left:
   copay $100.00, deductible $0.00, coinsurance $0.00); a
   not-covered service never capped; preferred preventive $0; a missing rule; the two agreed D2a
   cases from Context; a pharmacy claim with no rx deductible using the medical one ($200 left on the
   medical deductible, $300 generic claim, 20% after: $220.00, and the medical counter at $0); an
   rx maximum of "no maximum" leaving the medical maximum untouched ($5,000 specialty claim, 50%
   after a met deductible: $2,500.00 counted, medical maximum left unchanged).
4. Given `CostEngine.estimate`, Then: `Premiums.Missing` returns `NotComparable` with its two
   flags; otherwise events are built in `Service` enum order, `count` events of `prices[service]`
   each; tier maps with `CoverageTier.limitTier()`; `premiums = Premiums.Known.annual()`,
   `hsaCredit = plan.employerHsaContribution()`, `total = premiums + counted + notCounted -
   hsaCredit` (never clamped); `complete = noRule.isEmpty()`. A service with a count above 0 and no
   price assumption gives `MissingPrices` listing every such service (a return value, not an
   exception; `NotComparable` is checked first). `premiumsSource` is `Known.source()` and
   `hsaSource` is `plan.hsaSource()`.
5. Given a plan whose `notPrinted` holds `ER_PHYSICIAN` (D8a; director R1a, 2026-12-16), Then:
   if the usage has more `er_physician` events than `er_facility` events, `estimate` throws
   `EngineInputException("emergency physician visits exceed facility visits")` (every producer,
   the High scenario and `--er`, sets both counts equal, so this is a caller bug). Otherwise each
   `er_physician` event is merged into one `er_facility` event: price = facility price + physician
   price, priced once with the `ER_FACILITY` rule, so a facility copay is charged once per visit;
   the line has `service = ER_FACILITY`, `priceSource = Computed` of both prices and, through
   `CoveredAs`, `ruleSource = Assumption("emergency room physician priced with the emergency room
   facility rule", "director decision 2026-12-02")`. `ER_FACILITY` and `ER_PHYSICIAN` are adjacent
   in `Service` order, so event order is unchanged. If the plan has no `ER_FACILITY` rule for the
   network, both services go to `noRule` and no ER line is emitted. Without `ER_PHYSICIAN` in
   `notPrinted`, nothing is merged. Worked example: facility $1,000 and physician $300, "$150
   copay + 20%", deductible met: one line, price $1,300.00, share $150.00 + 20% x $1,150.00 =
   $380.00.
6. Given step 1, Then a preventive line's `ruleSource` is
   `Assumption("in-network preventive care has no cost sharing", "design section 6, step 1")`
   (moved to versioned rule data by the rules card; logged in TASKS.md).
7. Given bounds (TM-16, T-029 S4), Then `UsageProfile` rejects counts outside 0 to 1,000 and
   `PriceAssumption` rejects prices outside 0.00 to 99,999.99, both with fixed-message
   `EngineInputException`; a null map, key, value or network is rejected the same way; maps are
   copied into `EnumMap`s and every list and set the engine returns is unmodifiable. With 36
   services at the maximum count and price and the largest premiums (9,999,999.99 x 52), every sum
   fits `Money` (a medical plan holds at most 31 services, so the largest reachable total is about
   3.62 billion, under 10 integer digits) and one estimate
   finishes in under 5 seconds (a generous bound). `CostCalculator.run` itself is not bounded:
   reconciliation's CMS claims are bounded rule data, and an overflow there throws `Money`'s
   exception, which is accepted.
8. Given the engine, Then it is pure: no Spring annotations, no I/O, no clock, no logging, no
   `double` or `float`; money compared with `compareTo`; `ModularityTest` stays green; an
   ArchUnit test in `engine` asserts no `double`/`float` fields or `java.util.logging`/SLF4J use
   in `app.cairn.engine..`.
9. Given `toString` of `Estimate`, `EstimateLine`, `UsageProfile`, `PriceAssumption`,
   `PriceAssumptions`, every `EstimateResult` variant and the internal `CostEvent` variants,
   `Breakdown` and `ExcludedLine`, Then it prints no amounts (TM-08), like the T-029 types.
10. Given design section 6, Then the scenario and CLI lines that add `er_physician` events say it
    is priced with the facility rule when not printed (D8a), with wording the director approves
    with this card: "When the plan does not print an emergency room physician row, the physician
    price is added to the facility visit and priced once with the facility rule." Section 6 also
    gains one sentence each for the cap allocation rule (criterion 2) and the input bounds
    (criterion 7), worded as in those criteria. For R3a, the algorithm block changes as below and
    nothing else in it changes:

    ```
        share = round_half_up_to_cents(share)
        paid  = min(share, oop); oop -= paid; counted += paid                        # step 5
        if paid < share: trim (share - paid) from the parts in reverse order of accrual
        ded  += the deductible part trimmed                                          # R3a
    ```

    and "Only the deductible part of a payment reduces the deductible" becomes "Only the
    deductible part actually paid reduces the deductible; a part a maximum stopped does not." 

## Out of scope

- Scenarios (low, expected, high, worst) and property tests (T-031).
- Building `ValidatedPlan` from data; storing price assumptions; reconciliation (it will call
  `CostCalculator.run` with dated CMS claims and `Excluded` items).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/engine/CostEngine.java`, `UsageProfile.java`, `PriceAssumption.java`, `PriceAssumptions.java`, `EstimateResult.java`, `Estimate.java`, `EstimateLine.java`, `EngineInputException.java` | public API |
| create | `src/main/java/app/cairn/engine/internal/CostCalculator.java`, `CostEvent.java`, `Breakdown.java`, `ExcludedLine.java` | the algorithm |
| modify | `docs/designs/cairn.md` (section 6 scenario row and the CLI `--er` line) | criterion 10 |
| create | `src/test/java/app/cairn/engine/internal/CostCalculatorStepsTest.java`, `CapAllocationTest.java`, `src/test/java/app/cairn/engine/CostEngineTest.java`, `ErPhysicianMergeTest.java`, `EngineBoundsSecurityTest.java`, `EnginePurityTest.java`, `EngineAmountsNotPrintedSecurityTest.java` | criteria 1 to 9 |

## Data

- None (pure logic).

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `CostCalculatorStepsTest` (one nested class per step; hand-worked numbers) | unit | 1, 3, 6 |
| `CapAllocationTest` | unit | 2 |
| `CostEngineTest` (premiums, HSA, negative total, NotComparable, missing price) | unit | 4 |
| `ErPhysicianMergeTest` | unit | 5 |
| `EngineBoundsSecurityTest` (TM-16) | security | 7 |
| `EnginePurityTest` (ArchUnit), `ModularityTest` | architecture | 8 |
| `EngineAmountsNotPrintedSecurityTest` (TM-08) | security | 9 |

## Security and privacy

- Trust boundaries touched: none directly; inputs will later come from user-entered profiles and
  price assumptions, so they are bounded here.
- Threats: TM-16 (bounded counts and prices, sums fit `Money`), TM-08 (no logging, no amounts in
  `toString` or exception messages).
- Personal data: none.

## Gates

All gates in `/verify-gates` must pass; `engine` line coverage at least 80%.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Decisions during implementation (orchestrator, 2026-12-16)

- Check order: `NotComparable` (missing premiums), then `MissingPrices`, then the R1a check (more
  emergency physician than facility visits throws).
- Section 6: the R3a sentence replaces "Only the deductible part of a payment reduces the
  deductible", and the original clause "copays and coinsurance do not" stays as its own sentence,
  "Copays and coinsurance do not reduce it."
- `engine/Inputs.java` (package-private null and copy helper) and public types inside
  `engine.internal` (called from the root package; still hidden from other modules).

## Open questions

- none (criterion 10's wording is approved with the card)
