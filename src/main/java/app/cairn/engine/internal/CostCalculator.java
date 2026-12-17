package app.cairn.engine.internal;

import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import app.cairn.engine.EstimateLine;
import app.cairn.validate.CostRule;
import app.cairn.validate.PlanLimit;
import app.cairn.validate.ValidatedPlan;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The cost algorithm of design section 6, run over priced events in the order given. Pure and
 * deterministic: each run keeps its own deductible and maximum counters.
 */
public final class CostCalculator {

  // The rule source of a step 1 line; moves to versioned rule data with the rules card.
  private static final SourceRef PREVENTIVE_SOURCE =
      new SourceRef.Assumption(
          "in-network preventive care has no cost sharing", "design section 6, step 1");

  private final ValidatedPlan plan;
  private final Network network;
  private final boolean copaysExempt;
  private final Counter deductible;
  private final Counter maximum;
  private final Counter rxDeductible;
  private final Counter rxMaximum;
  private final List<EstimateLine> lines = new ArrayList<>();
  private final List<ExcludedLine> excluded = new ArrayList<>();
  private final Set<Service> noRule = EnumSet.noneOf(Service.class);
  private Money counted = Money.zero();
  private Money notCounted = Money.zero();

  private CostCalculator(ValidatedPlan plan, LimitTier tier, Network network) {
    this.plan = plan;
    this.network = network;
    this.copaysExempt = plan.deductibleTreatment().copaysExemptFromDeductible();
    // Each limit is looked up for the exact tier and network, with no fallback.
    this.deductible =
        plan.limit(LimitKind.DEDUCTIBLE, tier, network)
            .map(Counter::of)
            .orElseGet(() -> Counter.amount(Money.zero()));
    this.maximum =
        plan.limit(LimitKind.OOP_MAX, tier, network).map(Counter::of).orElseGet(Counter::unlimited);
    // An absent pharmacy limit is the medical counter itself, so drug payments reduce that one.
    this.rxDeductible =
        plan.limit(LimitKind.RX_DEDUCTIBLE, tier, network).map(Counter::of).orElse(deductible);
    this.rxMaximum =
        plan.limit(LimitKind.RX_OOP_MAX, tier, network).map(Counter::of).orElse(maximum);
  }

  /**
   * Runs the events through the plan's rules for one tier and network and returns the breakdown.
   * Inputs are not bounded here; a sum too large for {@code Money} throws its exception.
   */
  public static Breakdown run(
      ValidatedPlan plan, LimitTier tier, Network network, List<CostEvent> events) {
    Objects.requireNonNull(plan, "plan must not be null");
    Objects.requireNonNull(tier, "tier must not be null");
    Objects.requireNonNull(network, "network must not be null");
    Objects.requireNonNull(events, "events must not be null");
    CostCalculator calculator = new CostCalculator(plan, tier, network);
    events.forEach(calculator::add);
    return new Breakdown(
        calculator.counted,
        calculator.notCounted,
        calculator.lines,
        calculator.excluded,
        calculator.noRule);
  }

  private void add(CostEvent event) {
    switch (event) {
      case CostEvent.Covered c -> cover(c.service(), c.price(), c.priceSource(), CostRule::source);
      case CostEvent.CoveredAs c ->
          cover(c.service(), c.price(), c.priceSource(), rule -> c.ruleSource());
      case CostEvent.Excluded e -> {
        notCounted = notCounted.plus(e.price());
        excluded.add(new ExcludedLine(e.price(), e.priceSource()));
      }
    }
  }

  private void cover(
      Service service,
      Money price,
      SourceRef priceSource,
      Function<CostRule, SourceRef> ruleSource) {
    if (service == Service.PREVENTIVE
        && (network == Network.IN_NETWORK || network == Network.PREFERRED)) {
      // Step 1 comes before the rule lookup, so it wins over a missing rule.
      lines.add(
          line(service, price, Parts.NONE, Money.zero(), false, PREVENTIVE_SOURCE, priceSource));
      return;
    }
    Optional<CostRule> found = plan.rule(service, network);
    if (found.isEmpty()) {
      noRule.add(service);
      return;
    }
    CostRule rule = found.get();
    Counter ded = service.isPharmacy() ? rxDeductible : deductible;
    Counter max = service.isPharmacy() ? rxMaximum : maximum;
    Parts owed = parts(rule, price, ded);
    Money share = owed.share();
    // Step 5, then R3a: only the deductible part actually paid reduces the deductible.
    Money paid = max.cap(share);
    max.reduce(paid);
    counted = counted.plus(paid);
    Parts kept = owed.trim(share.minus(paid));
    ded.reduce(kept.deductible());
    notCounted = notCounted.plus(kept.notCovered());
    boolean capped = paid.compareTo(share) < 0;
    lines.add(line(service, price, kept, paid, capped, ruleSource.apply(rule), priceSource));
  }

  // Steps 2 to 4 and 6. ded.cap(x) is deductible_part(x) before the counter is reduced.
  private Parts parts(CostRule rule, Money price, Counter ded) {
    return switch (rule) {
      case CostRule.NotCovered n -> Parts.notCovered(price);
      case CostRule.Free f ->
          Parts.inOrder(base(f.deductibleApplies(), price, ded), Money.zero(), Money.zero());
      case CostRule.Copay c -> {
        Money base = base(c.deductibleApplies(), price, ded);
        yield Parts.inOrder(base, Money.min(c.copay(), price.minus(base)), Money.zero());
      }
      case CostRule.Coinsurance c -> {
        Money base = base(c.deductibleApplies(), price, ded);
        yield Parts.inOrder(base, Money.zero(), price.minus(base).times(c.coinsuranceRate()));
      }
      case CostRule.CopayPlusCoinsurance c when copaysExempt && c.deductibleApplies() -> {
        Money copay = Money.min(c.copay(), price);
        Money afterCopay = price.minus(copay);
        Money base = ded.cap(afterCopay);
        yield Parts.copayFirst(base, copay, afterCopay.minus(base).times(c.coinsuranceRate()));
      }
      case CostRule.CopayPlusCoinsurance c -> {
        Money base = base(c.deductibleApplies(), price, ded);
        Money rest = price.minus(base);
        Money copay = Money.min(c.copay(), rest);
        yield Parts.inOrder(base, copay, rest.minus(copay).times(c.coinsuranceRate()));
      }
    };
  }

  private static Money base(boolean deductibleApplies, Money price, Counter ded) {
    return deductibleApplies ? ded.cap(price) : Money.zero();
  }

  private EstimateLine line(
      Service service,
      Money price,
      Parts parts,
      Money share,
      boolean capped,
      SourceRef ruleSource,
      SourceRef priceSource) {
    return new EstimateLine(
        service,
        network,
        price,
        parts.deductible(),
        parts.copay(),
        parts.coinsurance(),
        parts.notCovered(),
        share,
        capped,
        ruleSource,
        priceSource);
  }

  /**
   * The parts of one event's cost. The coinsurance part is already rounded half up to cents and the
   * others are exact, so the share is their exact sum.
   */
  private record Parts(
      Money deductible, Money copay, Money coinsurance, Money notCovered, boolean copayFirst) {

    static final Parts NONE = inOrder(Money.zero(), Money.zero(), Money.zero());

    static Parts inOrder(Money deductible, Money copay, Money coinsurance) {
      return new Parts(deductible, copay, coinsurance, Money.zero(), false);
    }

    static Parts copayFirst(Money deductible, Money copay, Money coinsurance) {
      return new Parts(deductible, copay, coinsurance, Money.zero(), true);
    }

    static Parts notCovered(Money price) {
      return new Parts(Money.zero(), Money.zero(), Money.zero(), price, false);
    }

    Money share() {
      return deductible.plus(copay).plus(coinsurance);
    }

    /**
     * Removes {@code excess} in reverse order of accrual: coinsurance, then copay, then deductible;
     * for the copay-first (exempt) branch, coinsurance, then deductible, then copay.
     */
    Parts trim(Money excess) {
      Money coinsuranceCut = Money.min(excess, coinsurance);
      Money left = excess.minus(coinsuranceCut);
      Money deductibleCut;
      Money copayCut;
      if (copayFirst) {
        deductibleCut = Money.min(left, deductible);
        copayCut = Money.min(left.minus(deductibleCut), copay);
      } else {
        copayCut = Money.min(left, copay);
        deductibleCut = Money.min(left.minus(copayCut), deductible);
      }
      return new Parts(
          deductible.minus(deductibleCut),
          copay.minus(copayCut),
          coinsurance.minus(coinsuranceCut),
          notCovered,
          copayFirst);
    }
  }

  /** A running deductible or out-of-pocket maximum; an unlimited one never stops a payment. */
  private static final class Counter {

    private final boolean unlimited;
    private Money left;

    private Counter(boolean unlimited, Money left) {
      this.unlimited = unlimited;
      this.left = left;
    }

    static Counter of(PlanLimit limit) {
      return switch (limit) {
        case PlanLimit.Amount a -> amount(a.amount());
        case PlanLimit.Unlimited u -> unlimited();
      };
    }

    static Counter amount(Money amount) {
      return new Counter(false, amount);
    }

    static Counter unlimited() {
      return new Counter(true, Money.zero());
    }

    /** Returns the part of {@code amount} this counter allows, without reducing it. */
    Money cap(Money amount) {
      return unlimited ? amount : Money.min(amount, left);
    }

    void reduce(Money amount) {
      if (!unlimited) {
        left = left.minus(amount);
      }
    }
  }
}
