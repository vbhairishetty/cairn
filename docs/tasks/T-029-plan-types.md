---
id: T-029
title: Add the shared plan types and the validated plan the engine reads
status: IN_PROGRESS
complexity: medium
risk: high
agent: sde2-implementer
modules: [common, validate]
branch: feat/T-029-plan-types
depends_on: []
design_refs: ["docs/designs/cairn.md#4-architecture", "docs/designs/cairn.md#5-data-model", "docs/designs/cairn.md#6-cost-engine-and-how-we-prove-it-is-correct"]
threats: [TM-16, TM-08]
---

# T-029: Add the shared plan types and the validated plan the engine reads

## Goal

Define, once, the immutable types the engine (T-030, T-031), reconciliation and the validate
builder share, so those cards build against one agreed shape. Types, invariants and the agreed
design wording only; nothing builds them from the database yet.

## Context

- Design section 4: `common` holds the shared value types; `validate` exposes `ValidatedPlan`;
  the engine reads only that. Plan format v2 (`cairn-plan-v2.json`, ADR 0008) defines the 36
  services, networks, limit kinds, tiers, rule shapes and coverage-example fields.
- `java-coding.md`: records, defensive copies, `Optional` only as a return type, no `null`
  collections, Javadoc on every public type and method, a module base exception.
- Two readiness reviews on 2026-12-05 shaped this card. Follow-ups queued before v0.1.0: the
  normalize card stores `not_printed` (so single-"Emergency room care" SBCs get `ER_PHYSICIAN`
  in `notPrinted`) and the copay-exemption fact; the validate builder card builds
  `ValidatedPlan`.
- D2a (director, 2026-12-05): the engine handles, in v0.1.0, (1) a plan-level "copays are exempt
  from the deductible" fact (Premera: for "$150 copay + 20% coinsurance" the deductible applies
  to the coinsurance part only), and (2) separate pharmacy limits (`rx_deductible`,
  `rx_oop_max`) for the four drug services. This card carries both in the types and updates
  design section 6 (wording below); T-030 implements them.
- `normalize.internal.CostSharingParser` already takes the exemption flag and folds it into bare
  copays (`deductible_applies = false` when no deductible phrase is printed).

## Public API

Every enum below has `String code()` (the schema string) and `static Optional<X> fromCode(String)`.

```java
// common (plain enums, no Spring)
public enum Service { /* the 36 cairn-plan-v2 services, in schema order */ ; public boolean isPharmacy(); }
  // isPharmacy: GENERIC_RX, PREFERRED_BRAND_RX, NON_PREFERRED_BRAND_RX, SPECIALTY_RX
public enum Network { IN_NETWORK, PREFERRED, OUT_OF_NETWORK }
public enum LimitTier { INDIVIDUAL, FAMILY }
public enum CoverageTier { SELF, SELF_SPOUSE, SELF_CHILDREN, FAMILY; public LimitTier limitTier(); }
public enum LimitKind { DEDUCTIBLE, OOP_MAX, RX_DEDUCTIBLE, RX_OOP_MAX }
public enum PlanKind { MEDICAL, DENTAL, VISION }
public enum CoverageScenario { HAVING_BABY, MANAGING_DIABETES, SIMPLE_FRACTURE }

// validate (root package = public API)
/** Module base exception: a plan type was constructed with invalid data (a programmer error). */
public class ValidationException extends RuntimeException { public ValidationException(String message); }
public sealed interface PlanLimit { SourceRef source();
  record Amount(Money amount, SourceRef source) implements PlanLimit {}
  record Unlimited(SourceRef source) implements PlanLimit {} }
public sealed interface CostRule { SourceRef source();
  record Free(boolean deductibleApplies, SourceRef source) implements CostRule {}
  record Copay(Money copay, boolean deductibleApplies, SourceRef source) implements CostRule {}
  record Coinsurance(BigDecimal coinsuranceRate, boolean deductibleApplies, SourceRef source) implements CostRule {}
  record CopayPlusCoinsurance(Money copay, BigDecimal coinsuranceRate, boolean deductibleApplies, SourceRef source) implements CostRule {}
  record NotCovered(SourceRef source) implements CostRule {} }
public sealed interface Premiums {
  record Known(Money perPaycheck, int paychecksPerYear, SourceRef source) implements Premiums { public Money annual(); }
  record Missing(boolean perPaycheckMissing, boolean paychecksPerYearMissing) implements Premiums {} }
public record DeductibleTreatment(boolean copaysExemptFromDeductible, SourceRef source) {
  public static final DeductibleTreatment NONE; }
public record CoverageExample(CoverageScenario scenario, Money totalExampleCost, Money deductible,
    Money copays, Money coinsurance, Money notCovered, Money total, SourceRef source) {}
public record LimitEntry(LimitKind kind, LimitTier tier, Network network, PlanLimit limit) {}
public record RuleEntry(Service service, Network network, CostRule rule) {}
public final class ValidatedPlan {
  public static ValidatedPlan of(UUID planId, PlanKind kind, List<LimitEntry> limits, List<RuleEntry> rules,
      Set<Service> notPrinted, Premiums premiums, Money employerHsaContribution, SourceRef hsaSource,
      List<CoverageExample> coverageExamples, DeductibleTreatment deductibleTreatment);
  public UUID planId(); public PlanKind kind();
  public Optional<CostRule> rule(Service service, Network network);
  public Optional<PlanLimit> limit(LimitKind kind, LimitTier tier, Network network);
  public Optional<CoverageExample> coverageExample(CoverageScenario scenario);
  public Set<Service> notPrinted(); public Premiums premiums();
  public Money employerHsaContribution(); public SourceRef hsaSource();
  public DeductibleTreatment deductibleTreatment();
  public List<RuleEntry> rules(); public List<LimitEntry> limits(); public List<CoverageExample> coverageExamples();
}
```

## Acceptance criteria

1. Given `Service`, Then it has exactly the 36 values of `cairn-plan-v2.json`'s service enum, in
   schema order, each `code()` equal to the schema string; `fromCode` round-trips every code and
   is empty otherwise; `isPharmacy()` is true for exactly the four `_rx` services. A test reads the
   schema file and compares.
2. Given the other six enums, Then codes are `in_network`, `preferred`, `out_of_network`;
   `individual`, `family`; `self`, `self_spouse`, `self_children`, `family`; `deductible`,
   `oop_max`, `rx_deductible`, `rx_oop_max`; `medical`, `dental`, `vision`; `having_baby`,
   `managing_diabetes`, `simple_fracture`; `CoverageTier.limitTier()` maps `SELF` to
   `INDIVIDUAL` and the others to `FAMILY`.
3. Given any constructor or factory, Then every invalid input throws
   `ValidationException(String)` with a fixed message naming the field, never a value, including
   a null argument or a null element (checked before any copy; a deliberate departure from
   `Objects.requireNonNull`, so messages stay fixed for TM-08). Invalid means: a copay, premium,
   limit amount, HSA contribution or coverage-example amount below 0.00 or above 9,999,999.99 (so
   engine sums fit `Money`); a rate outside 0.0000 to 1.0000 or with a scale other than 4
   (deliberate: rates are written `0.2000`); `paychecksPerYear` not in {12, 24, 26, 52}; a
   `Missing` with both flags false; a `DeductibleTreatment` that is `true` with a source other
   than `DocumentCell` or `UserEntered`. These signal invalid construction, not a failed
   validation: the validate builder checks values before it builds.
4. Given `ValidatedPlan.of`, Then it rejects: a duplicate (kind, tier, network) limit; a
   duplicate (service, network) rule; a duplicate coverage-example scenario; a service both in
   `notPrinted` and in the rules; a rule whose service does not belong to the plan's kind (dental
   services only on `DENTAL`, vision services only on `VISION`, the rest only on `MEDICAL`); an
   `RX_DEDUCTIBLE` or `RX_OOP_MAX` limit on a non-`MEDICAL` plan; a `PlanLimit.Unlimited` for
   `DEDUCTIBLE` or `RX_DEDUCTIBLE`. Lookups (`rule`, `limit` including the rx kinds,
   `coverageExample`) return `Optional.empty()` when absent.
5. Given two plans built from equal inputs in any order, Then they are equal, have equal hash
   codes, and iterate `rules()`, `limits()`, `notPrinted()` (an `EnumSet` copy, exposed
   unmodifiable) and `coverageExamples()` in one canonical order (enum ordinals: service then
   network; kind then tier then network; scenario); changing the caller's inputs afterwards
   changes nothing.
6. Given `Premiums.Known.annual()`, Then it is `perPaycheck` times `paychecksPerYear` as `Money`
   (for example 123.45 times 26 is 3,209.70).
7. Given `toString` of every type that holds an amount or rate (`ValidatedPlan`,
   `Premiums.Known`, every `CostRule`, `PlanLimit.Amount`, `LimitEntry`, `RuleEntry`,
   `CoverageExample`), Then it prints no amounts or rates (kinds, codes and counts only), so a
   stray log line cannot leak user-entered premiums or plan values (TM-08); one parameterized
   test covers all of them.
8. Given the defaults, Then: no HSA contribution entered is `Money.zero()` with
   `SourceRef.Assumption("no employer HSA contribution entered", "Cairn default")`;
   `DeductibleTreatment.NONE` is `false` with
   `SourceRef.Assumption("no copay exemption found in the plan document", "Cairn default")`;
   `Premiums.Known.source` is a `SourceRef.Computed` of the two user-entered fields
   (`premium_per_paycheck`, `paychecks_per_year`). Javadoc states all three.
9. Given the module boundaries, Then `common` gains no dependency and no Spring annotation,
   `validate` uses only `common`, and `ModularityTest` stays green unchanged. Design section 4's
   "Shared types" sentence and the module table's `common` row, and
   `.claude/rules/architecture.md`'s `common` line, list the three enums added to `common`
   (`LimitKind`, `PlanKind`, `CoverageScenario`); section 4's sentence on `ValidatedPlan`
   mentions the deductible treatment.
10. Given design section 6, Then it is changed exactly as in "Design wording" below and nothing
    else in it changes; the independent reviewer checks the text against this card line by line.
11. Given every public type and method in these root packages, Then it has a one- or
    two-sentence Javadoc (java-coding.md).

## Design wording (D2a, approved with this card)

Replace the algorithm block's lines from `ded_left` through `deductible_part` with:

```
ded_left    = limits.deductible(network)          # 0 if none
oop_left    = limits.oop_max(network)             # "no maximum" if unlimited or absent
rx_ded_left = limits.rx_deductible(network)       # absent: pharmacy services use ded_left
rx_oop_left = limits.rx_oop_max(network)          # absent: pharmacy services use oop_left
                                                  # each looked up for the exact tier and network
counted     = 0                                   # counts toward an out-of-pocket maximum
not_counted = 0                                   # "not covered": never capped

for each event, in order:     # scenarios: the Service enum order of section 5, then count
                               # reconciliation: date of service; same-date lines keep CMS guide order
    price = event.price          # the price assumption, or the CMS claim amount in reconciliation
    rule  = plan.rule(event.service, network)
    ded   = rx_ded_left if event.service is pharmacy and rx_ded_left is present else ded_left
    oop   = rx_oop_left if event.service is pharmacy and rx_oop_left is present else oop_left
    if service is preventive and network is in_network or preferred: share = 0      # step 1, wins over a missing rule
    else if rule is missing: record the service as "no rule", skip the event, mark the estimate incomplete
    else switch rule.type:
        not_covered: not_counted += price; continue                               # step 6
        free:
            if not rule.deductible_applies: share = 0
            else: share = deductible_part(price)
        copay:
            if not rule.deductible_applies: share = min(copay, price)             # step 2
            else: share = deductible_part(price) + min(copay, rest)               # steps 3, 4
        coinsurance:
            if not rule.deductible_applies: share = rate * price
            else: share = deductible_part(price) + rate * rest                    # steps 3, 4
        copay_plus_coinsurance:
            if plan.copays_exempt_from_deductible and rule.deductible_applies:
                copay_part = min(copay, price)                                    # step 2
                base = deductible_part(price - copay_part); rest = price - copay_part - base
                share = copay_part + base + rate * rest                           # steps 3, 4
            else:
                base  = deductible_part(price) if rule.deductible_applies else 0; rest = price - base
                share = base + min(copay, rest) + rate * max(rest - copay, 0)
    share = round_half_up_to_cents(share)
    share = min(share, oop); oop -= share; counted += share                       # step 5

deductible_part(price): part = min(price, ded); ded -= part; rest = price - part; return part
                        # ded and oop name the selected counter: subtracting reduces that one only
```

Add after "The six steps in words":

> **Pharmacy limits.** The four drug services use the plan's separate pharmacy deductible when it
> prints one for the tier and network, and the medical deductible otherwise; the same holds,
> independently, for the out-of-pocket maximum. A payment reduces only the deductible and only
> the maximum it was counted against. A separate pharmacy maximum of "no maximum" means drug
> payments are not capped and do not count toward the medical maximum.
>
> **Copays exempt from the deductible.** When the plan says copays do not apply to the
> deductible, a "copay plus coinsurance" service charges the copay first, and the deductible and
> coinsurance apply only to the rest of the price. Bare copays already arrive with
> `deductible_applies = false` from the parser, and the engine does not apply the plan fact to
> them again. On such a plan, a "copay plus coinsurance" cell that says "after deductible" is
> still treated as exempt (known limit: the rule type has one deductible flag).

Also in section 6:
- Worst case row: "premiums plus the in-network out-of-pocket maximum, plus the separate
  in-network pharmacy maximum when the plan prints one, minus the HSA contribution. If either
  maximum is `unlimited`, there is no worst-case number ..." (rest unchanged).
- Property-test row: "never exceeds premiums plus the maximums".
- Known simplifications: add "drug costs a plan says do not count toward the out-of-pocket
  maximum (Cairn counts them)".
- Reconciliation, after the two cap bullets: "Drug lines use the plan's self-only pharmacy
  limits when it prints them."

## Out of scope

- Building `ValidatedPlan` from data (the validate builder card); `not_printed` and the
  copay-exemption fact in `normalize` (the normalize card); the engine (T-030) and scenarios
  (T-031).
- Limitation notes and `not_printed` reasons: the UI reads them from `normalize` (intentional).
- Per-field provenance of coverage examples: one `source` (a `Computed` over the printed cells).
- Pharmacy costs printed as "does not apply to the out-of-pocket limit" (Kaiser): a known
  simplification (wording above), not modelled.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/common/Service.java`, `Network.java`, `LimitTier.java`, `CoverageTier.java`, `LimitKind.java`, `PlanKind.java`, `CoverageScenario.java` | shared enums |
| create | `src/main/java/app/cairn/validate/ValidatedPlan.java`, `PlanLimit.java`, `CostRule.java`, `Premiums.java`, `DeductibleTreatment.java`, `CoverageExample.java`, `LimitEntry.java`, `RuleEntry.java`, `ValidationException.java` | public types |
| modify | `docs/designs/cairn.md` (section 4 shared types, module table and `ValidatedPlan` sentence; section 6 per "Design wording"), `.claude/rules/architecture.md` (`common` line) | criteria 9, 10 |
| create | `src/test/java/app/cairn/common/SharedEnumsTest.java` | criteria 1, 2 |
| create | `src/test/java/app/cairn/validate/ValidatedPlanTest.java`, `CostRuleTest.java`, `PremiumsTest.java`, `DeductibleTreatmentTest.java`, `CoverageExampleTest.java`, `AmountsNotPrintedTest.java` | criteria 3 to 8 |

## Data

- No tables. The copay-exemption fact is not in plan format v2; where normalize stores it is
  decided before the normalize card (director). Until the builder maps it, every plan builds with
  `DeductibleTreatment.NONE`.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `SharedEnumsTest` (reads `cairn-plan-v2.json`) | unit | 1, 2 |
| `ValidatedPlanTest`, `CostRuleTest`, `PremiumsTest`, `DeductibleTreatmentTest`, `CoverageExampleTest`, `AmountsNotPrintedTest` | unit | 3 to 8 |
| `ModularityTest` (unchanged) | architecture | 9 |
| Independent reviewer: design text against "Design wording", line by line | review | 9, 10 |

## Security and privacy

- Trust boundaries touched: none (types only).
- Threats: TM-16 (amounts bounded so engine sums fit `Money`; rates bounded), TM-08 (`toString`
  prints no amounts).
- Personal data: premiums and HSA values are user-entered plan data; no personal fields.

## Gates

All gates in `/verify-gates` must pass; `validate` line coverage at least 80%.

## Definition of done

- [ ] Every acceptance criterion has a passing test or the named review check
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none (the exemption's storage is decided before the normalize card, not here)
