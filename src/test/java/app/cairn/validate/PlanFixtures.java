package app.cairn.validate;

import app.cairn.common.CoverageScenario;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Synthetic sources and plan parts shared by the validate tests. */
final class PlanFixtures {

  static final UUID PLAN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
  static final SourceRef CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-000000000001"));
  static final SourceRef CELL_2 =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-000000000002"));
  static final Instant ENTERED_AT = Instant.parse("2026-11-01T12:00:00Z");
  static final SourceRef.UserEntered PREMIUM_ENTERED =
      new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT);
  static final SourceRef.UserEntered PAYCHECKS_ENTERED =
      new SourceRef.UserEntered("paychecks_per_year", ENTERED_AT);
  static final SourceRef PREMIUM_SOURCE =
      new SourceRef.Computed(List.of(PREMIUM_ENTERED, PAYCHECKS_ENTERED));
  static final SourceRef NO_HSA_SOURCE =
      new SourceRef.Assumption("no employer HSA contribution entered", "Cairn default");

  static final Money MAX_AMOUNT = Money.of("9999999.99");
  static final Money ABOVE_MAX_AMOUNT = Money.of("10000000.00");
  static final Money NEGATIVE_AMOUNT = Money.of("-0.01");
  static final BigDecimal RATE = new BigDecimal("0.2000");

  static final Premiums KNOWN_PREMIUMS = new Premiums.Known(Money.of("123.45"), 26, PREMIUM_SOURCE);

  private PlanFixtures() {}

  static CostRule copay(String amount) {
    return new CostRule.Copay(Money.of(amount), false, CELL);
  }

  static RuleEntry rule(Service service, Network network, CostRule rule) {
    return new RuleEntry(service, network, rule);
  }

  static LimitEntry limit(LimitKind kind, LimitTier tier, Network network, String amount) {
    return new LimitEntry(kind, tier, network, new PlanLimit.Amount(Money.of(amount), CELL));
  }

  static LimitEntry unlimited(LimitKind kind, LimitTier tier, Network network) {
    return new LimitEntry(kind, tier, network, new PlanLimit.Unlimited(CELL));
  }

  static CoverageExample example(CoverageScenario scenario) {
    return new CoverageExample(
        scenario,
        Money.of("12700.00"),
        Money.of("1500.00"),
        Money.of("20.00"),
        Money.of("1000.00"),
        Money.of("60.00"),
        Money.of("2580.00"),
        new SourceRef.Computed(List.of(CELL, CELL_2)));
  }
}
