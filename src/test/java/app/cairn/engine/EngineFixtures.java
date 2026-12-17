package app.cairn.engine;

import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import app.cairn.validate.CostRule;
import app.cairn.validate.DeductibleTreatment;
import app.cairn.validate.LimitEntry;
import app.cairn.validate.PlanLimit;
import app.cairn.validate.Premiums;
import app.cairn.validate.RuleEntry;
import app.cairn.validate.ValidatedPlan;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Synthetic plans, rules and sources shared by the engine tests. No personal data. */
public final class EngineFixtures {

  public static final UUID PLAN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000e0");
  public static final SourceRef CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c1"));
  public static final SourceRef RULE_CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c2"));
  public static final SourceRef EXEMPT_CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c3"));
  public static final SourceRef PRICE_SOURCE =
      new SourceRef.Assumption("typical price", "synthetic test price");
  public static final SourceRef OTHER_PRICE_SOURCE =
      new SourceRef.Assumption("other typical price", "synthetic test price");
  private static final Instant ENTERED_AT = Instant.parse("2026-11-01T12:00:00Z");
  public static final SourceRef PREMIUM_SOURCE =
      new SourceRef.Computed(
          List.of(
              new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT),
              new SourceRef.UserEntered("paychecks_per_year", ENTERED_AT)));
  public static final SourceRef HSA_SOURCE =
      new SourceRef.UserEntered("employer_hsa_contribution", ENTERED_AT);
  public static final SourceRef PREVENTIVE_SOURCE =
      new SourceRef.Assumption(
          "in-network preventive care has no cost sharing", "design section 6, step 1");
  public static final SourceRef ER_SOURCE =
      new SourceRef.Assumption(
          "emergency room physician priced with the emergency room facility rule",
          "director decision 2026-12-02");

  private EngineFixtures() {}

  public static Money money(String amount) {
    return Money.of(amount);
  }

  public static BigDecimal rate(String rate) {
    return new BigDecimal(rate);
  }

  public static CostRule free(boolean deductibleApplies) {
    return new CostRule.Free(deductibleApplies, RULE_CELL);
  }

  public static CostRule copay(String copay, boolean deductibleApplies) {
    return new CostRule.Copay(money(copay), deductibleApplies, RULE_CELL);
  }

  public static CostRule coinsurance(String rate, boolean deductibleApplies) {
    return new CostRule.Coinsurance(rate(rate), deductibleApplies, RULE_CELL);
  }

  public static CostRule copayPlusCoinsurance(
      String copay, String rate, boolean deductibleApplies) {
    return new CostRule.CopayPlusCoinsurance(
        money(copay), rate(rate), deductibleApplies, RULE_CELL);
  }

  public static CostRule notCovered() {
    return new CostRule.NotCovered(RULE_CELL);
  }

  public static PlanBuilder plan() {
    return new PlanBuilder();
  }

  /** Builds a medical plan; every part defaults to empty, known premiums and no HSA. */
  public static final class PlanBuilder {

    private final List<LimitEntry> limits = new ArrayList<>();
    private final List<RuleEntry> rules = new ArrayList<>();
    private final Set<Service> notPrinted = EnumSet.noneOf(Service.class);
    private Premiums premiums = new Premiums.Known(money("100.00"), 12, PREMIUM_SOURCE);
    private Money hsa = Money.zero();
    private DeductibleTreatment treatment = DeductibleTreatment.NONE;

    private PlanBuilder() {}

    public PlanBuilder limit(LimitKind kind, LimitTier tier, Network network, String amount) {
      limits.add(new LimitEntry(kind, tier, network, new PlanLimit.Amount(money(amount), CELL)));
      return this;
    }

    /** An in-network individual limit. */
    public PlanBuilder limit(LimitKind kind, String amount) {
      return limit(kind, LimitTier.INDIVIDUAL, Network.IN_NETWORK, amount);
    }

    /** An in-network individual limit of "no maximum". */
    public PlanBuilder unlimited(LimitKind kind) {
      limits.add(
          new LimitEntry(
              kind, LimitTier.INDIVIDUAL, Network.IN_NETWORK, new PlanLimit.Unlimited(CELL)));
      return this;
    }

    public PlanBuilder rule(Service service, Network network, CostRule rule) {
      rules.add(new RuleEntry(service, network, rule));
      return this;
    }

    /** An in-network rule. */
    public PlanBuilder rule(Service service, CostRule rule) {
      return rule(service, Network.IN_NETWORK, rule);
    }

    public PlanBuilder notPrinted(Service service) {
      notPrinted.add(service);
      return this;
    }

    public PlanBuilder premiums(Premiums value) {
      premiums = value;
      return this;
    }

    public PlanBuilder hsa(String amount) {
      hsa = money(amount);
      return this;
    }

    public PlanBuilder copaysExempt() {
      treatment = new DeductibleTreatment(true, EXEMPT_CELL);
      return this;
    }

    public ValidatedPlan build() {
      return ValidatedPlan.of(
          PLAN_ID,
          PlanKind.MEDICAL,
          limits,
          rules,
          notPrinted,
          premiums,
          hsa,
          HSA_SOURCE,
          List.of(),
          treatment);
    }
  }
}
