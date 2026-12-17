package app.cairn.engine;

import app.cairn.common.CoverageTier;
import app.cairn.common.Money;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import app.cairn.engine.internal.Breakdown;
import app.cairn.engine.internal.CostCalculator;
import app.cairn.engine.internal.CostEvent;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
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
