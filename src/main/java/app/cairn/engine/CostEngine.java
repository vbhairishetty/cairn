package app.cairn.engine;

import app.cairn.common.CoverageTier;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import app.cairn.engine.internal.Breakdown;
import app.cairn.engine.internal.CostCalculator;
import app.cairn.engine.internal.CostEvent;
import app.cairn.validate.PlanLimit;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Computes a plan's yearly cost with the six-step algorithm of design section 6. Stateless, pure
 * and deterministic; callers construct it directly.
 */
public final class CostEngine {

  // Director decision 2026-12-02 (D8a): an unprinted ER physician row is priced with the facility.
  private static final SourceRef ER_PHYSICIAN_SOURCE =
      new SourceRef.Assumption(
          "emergency room physician priced with the emergency room facility rule",
          "director decision 2026-12-02");

  private static final int MAX_EXPECTED_COUNT = 1000;

  /** Creates the engine. */
  public CostEngine() {}

  /**
   * Estimates the yearly cost of the plan for the usage, coverage tier and prices. Returns {@code
   * NotComparable} when a premium field is missing, then {@code MissingPrices} when a used service
   * has no price, and otherwise the estimate.
   *
   * @throws EngineInputException if an argument is null, or the plan does not print an emergency
   *     room physician row and the usage has more physician than facility visits
   */
  public EstimateResult estimate(
      ValidatedPlan plan, UsageProfile usage, CoverageTier tier, PriceAssumptions prices) {
    Inputs.notNull(plan, "plan");
    Inputs.notNull(usage, "usage");
    Inputs.notNull(tier, "tier");
    Inputs.notNull(prices, "prices");
    if (!(plan.premiums() instanceof Premiums.Known premiums)) {
      Premiums.Missing missing = (Premiums.Missing) plan.premiums();
      return new EstimateResult.NotComparable(
          missing.perPaycheckMissing(), missing.paychecksPerYearMissing());
    }
    Set<Service> unpriced = EnumSet.noneOf(Service.class);
    for (Service service : Service.values()) {
      if (count(usage, service) > 0 && !prices.prices().containsKey(service)) {
        unpriced.add(service);
      }
    }
    if (!unpriced.isEmpty()) {
      return new EstimateResult.MissingPrices(unpriced);
    }
    Breakdown breakdown =
        CostCalculator.run(plan, tier.limitTier(), usage.network(), events(plan, usage, prices));
    Money annual = premiums.annual();
    Money hsaCredit = plan.employerHsaContribution();
    // Never clamped: a negative total is a net gain.
    Money total = annual.plus(breakdown.counted()).plus(breakdown.notCounted()).minus(hsaCredit);
    return new EstimateResult.Estimated(
        new Estimate(
            total,
            annual,
            premiums.source(),
            breakdown.counted(),
            breakdown.notCounted(),
            hsaCredit,
            plan.hsaSource(),
            breakdown.lines(),
            breakdown.noRule(),
            breakdown.noRule().isEmpty()));
  }

  /**
   * Returns the low, expected and high estimates and the worst case of the plan (design section 6).
   * Each estimate is independent; the worst case uses the in-network limits of the tier.
   *
   * <p>Any scenario's {@link #estimate} may throw the emergency room rule (R1a), so this method
   * throws when any of LOW, EXPECTED or HIGH would; LOW can throw where EXPECTED only misses a
   * price. The profile, web and CLI cards reject {@code er_physician} above {@code er_facility} at
   * entry (TASKS.md).
   *
   * @throws EngineInputException if an argument is null, an expected count is above 1,000, or
   *     {@link #estimate} throws for any scenario's usage
   */
  public ScenarioSet scenarios(
      ValidatedPlan plan, UsageProfile expected, CoverageTier tier, PriceAssumptions prices) {
    checkExpected(expected);
    Inputs.notNull(plan, "plan");
    Inputs.notNull(tier, "tier");
    Inputs.notNull(prices, "prices");
    return new ScenarioSet(
        estimate(plan, lowUsage(expected), tier, prices),
        estimate(plan, expected, tier, prices),
        estimate(plan, highUsage(expected), tier, prices),
        worstCase(plan, tier));
  }

  /**
   * Returns the usage of a scenario: half of each expected count rounded down, the expected profile
   * itself, or twice each count plus one emergency room visit.
   *
   * @throws EngineInputException if an argument is null or an expected count is above 1,000
   */
  public static UsageProfile scenarioUsage(Scenario scenario, UsageProfile expected) {
    Inputs.notNull(scenario, "scenario");
    checkExpected(expected);
    return switch (scenario) {
      case LOW -> lowUsage(expected);
      case EXPECTED -> expected;
      case HIGH -> highUsage(expected);
    };
  }

  // A user enters at most 1,000, so HIGH (2 x 1,000 + 1) stays within the UsageProfile bound.
  private static void checkExpected(UsageProfile expected) {
    Inputs.notNull(expected, "expected usage");
    for (int count : expected.counts().values()) {
      if (count > MAX_EXPECTED_COUNT) {
        throw new EngineInputException("expected counts must be at most 1000");
      }
    }
  }

  // Keeps every service, so a count that halves to 0 stays as an entry.
  private static UsageProfile lowUsage(UsageProfile expected) {
    Map<Service, Integer> counts = new EnumMap<>(Service.class);
    expected.counts().forEach((service, count) -> counts.put(service, count / 2));
    return new UsageProfile(counts, expected.network());
  }

  private static UsageProfile highUsage(UsageProfile expected) {
    Map<Service, Integer> counts = new EnumMap<>(Service.class);
    expected.counts().forEach((service, count) -> counts.put(service, count * 2));
    counts.merge(Service.ER_FACILITY, 1, Integer::sum);
    counts.merge(Service.ER_PHYSICIAN, 1, Integer::sum);
    return new UsageProfile(counts, expected.network());
  }

  // Not simulated: exact tier and in-network lookups, never the profile's network, no fallback.
  private static WorstCase worstCase(ValidatedPlan plan, CoverageTier tier) {
    if (!(plan.premiums() instanceof Premiums.Known premiums)) {
      Premiums.Missing missing = (Premiums.Missing) plan.premiums();
      return new WorstCase.NotComparable(
          missing.perPaycheckMissing(), missing.paychecksPerYearMissing());
    }
    LimitTier limitTier = tier.limitTier();
    Optional<PlanLimit> medical = plan.limit(LimitKind.OOP_MAX, limitTier, Network.IN_NETWORK);
    Optional<PlanLimit> pharmacy = plan.limit(LimitKind.RX_OOP_MAX, limitTier, Network.IN_NETWORK);
    if (!(medical.orElse(null) instanceof PlanLimit.Amount medicalMax)) {
      return new WorstCase.NoMaximum();
    }
    if (pharmacy.orElse(null) instanceof PlanLimit.Unlimited) {
      return new WorstCase.NoMaximum();
    }
    Money total = premiums.annual().plus(medicalMax.amount());
    List<SourceRef> sources = new ArrayList<>(List.of(premiums.source(), medicalMax.source()));
    if (pharmacy.orElse(null) instanceof PlanLimit.Amount pharmacyMax) {
      total = total.plus(pharmacyMax.amount());
      sources.add(pharmacyMax.source());
    }
    // Never clamped: a negative total is a net gain.
    total = total.minus(plan.employerHsaContribution());
    sources.add(plan.hsaSource());
    return new WorstCase.Bounded(total, new SourceRef.Computed(sources));
  }

  // Service enum order, then count. ER_FACILITY and ER_PHYSICIAN are adjacent, so a merge keeps it.
  private static List<CostEvent> events(
      ValidatedPlan plan, UsageProfile usage, PriceAssumptions prices) {
    int facilityVisits = count(usage, Service.ER_FACILITY);
    int physicianVisits = count(usage, Service.ER_PHYSICIAN);
    boolean physicianNotPrinted = plan.notPrinted().contains(Service.ER_PHYSICIAN);
    if (physicianNotPrinted && physicianVisits > facilityVisits) {
      throw new EngineInputException("emergency physician visits exceed facility visits");
    }
    // Without a facility rule nothing is merged, so both services end up without a rule.
    boolean merge =
        physicianNotPrinted && plan.rule(Service.ER_FACILITY, usage.network()).isPresent();
    List<CostEvent> events = new ArrayList<>();
    for (Service service : Service.values()) {
      if (merge && service == Service.ER_PHYSICIAN) {
        continue;
      }
      int count = count(usage, service);
      for (int i = 0; i < count; i++) {
        PriceAssumption price = prices.prices().get(service);
        if (merge && service == Service.ER_FACILITY && i < physicianVisits) {
          events.add(mergedErVisit(price, prices.prices().get(Service.ER_PHYSICIAN)));
        } else {
          events.add(new CostEvent.Covered(service, price.price(), price.source()));
        }
      }
    }
    return events;
  }

  private static CostEvent mergedErVisit(PriceAssumption facility, PriceAssumption physician) {
    return new CostEvent.CoveredAs(
        Service.ER_FACILITY,
        facility.price().plus(physician.price()),
        new SourceRef.Computed(List.of(facility.source(), physician.source())),
        ER_PHYSICIAN_SOURCE);
  }

  private static int count(UsageProfile usage, Service service) {
    return usage.counts().getOrDefault(service, 0);
  }
}
