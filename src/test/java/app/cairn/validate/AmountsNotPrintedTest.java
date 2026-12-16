package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.CELL;
import static app.cairn.validate.PlanFixtures.ENTERED_AT;
import static app.cairn.validate.PlanFixtures.PLAN_ID;
import static app.cairn.validate.PlanFixtures.PREMIUM_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.CoverageScenario;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** TM-08: a stray log line of a plan type must not leak an amount, a rate or a source. */
class AmountsNotPrintedTest {

  // Distinctive values, so any fragment of them in toString is a leak.
  private static final Money AMOUNT = Money.of("8765.43");
  private static final Money HSA = Money.of("7531.19");
  private static final BigDecimal RATE = new BigDecimal("0.3719");
  private static final int PAYCHECKS = 52;
  private static final List<String> FRAGMENTS =
      List.of("8765", "765.43", "7531", "531.19", "3719", "0.37", "37.19", "52", "455802");

  private static final CostRule COPAY = new CostRule.Copay(AMOUNT, true, CELL);
  private static final CostRule COINSURANCE = new CostRule.Coinsurance(RATE, true, CELL);
  private static final CostRule COPAY_PLUS_COINSURANCE =
      new CostRule.CopayPlusCoinsurance(AMOUNT, RATE, false, CELL);
  private static final PlanLimit LIMIT = new PlanLimit.Amount(AMOUNT, CELL);
  private static final Premiums.Known PREMIUMS =
      new Premiums.Known(AMOUNT, PAYCHECKS, PREMIUM_SOURCE);
  private static final CoverageExample EXAMPLE =
      new CoverageExample(
          CoverageScenario.MANAGING_DIABETES, AMOUNT, AMOUNT, AMOUNT, AMOUNT, AMOUNT, AMOUNT, CELL);
  private static final LimitEntry LIMIT_ENTRY =
      new LimitEntry(LimitKind.OOP_MAX, LimitTier.FAMILY, Network.PREFERRED, LIMIT);
  private static final RuleEntry RULE_ENTRY =
      new RuleEntry(Service.SPECIALIST, Network.IN_NETWORK, COPAY_PLUS_COINSURANCE);

  @ParameterizedTest(name = "{0}")
  @MethodSource("typesHoldingAmounts")
  void toStringPrintsNoAmountOrRate(String type, Object value) {
    String printed = value.toString();

    assertThat(printed).isNotBlank();
    assertThat(FRAGMENTS).allSatisfy(fragment -> assertThat(printed).doesNotContain(fragment));
  }

  @Test
  void entriesPrintTheirCodesAndTheRuleOrLimitKind() {
    assertThat(RULE_ENTRY.toString())
        .isEqualTo("RuleEntry[service=specialist, network=in_network, rule=CopayPlusCoinsurance]");
    assertThat(LIMIT_ENTRY.toString())
        .isEqualTo("LimitEntry[kind=oop_max, tier=family, network=preferred, limit=Amount]");
    assertThat(EXAMPLE.toString()).isEqualTo("CoverageExample[scenario=managing_diabetes]");
  }

  @Test
  void planPrintsItsKindAndCounts() {
    assertThat(plan().toString())
        .isEqualTo(
            "ValidatedPlan[kind=medical, limits=1, rules=2, notPrinted=1, coverageExamples=1,"
                + " premiums=Known, copaysExemptFromDeductible=false]");
  }

  @Test
  void deductibleTreatmentPrintsTheFlagAndTheSourceKindOnly() {
    DeductibleTreatment entered =
        new DeductibleTreatment(true, new SourceRef.UserEntered("copays_exempt", ENTERED_AT));

    assertThat(DeductibleTreatment.NONE.toString())
        .isEqualTo("DeductibleTreatment[copaysExemptFromDeductible=false, source=Assumption]");
    assertThat(entered.toString())
        .isEqualTo("DeductibleTreatment[copaysExemptFromDeductible=true, source=UserEntered]");
  }

  @Test
  void missingPremiumsPrintTheFlagsOnly() {
    assertThat(new Premiums.Missing(true, false).toString())
        .isEqualTo("Missing[perPaycheckMissing=true, paychecksPerYearMissing=false]");
  }

  // A source printed in record form shows labels, field names or entry times (TM-08).
  @ParameterizedTest(name = "{0}")
  @MethodSource("typesHoldingSources")
  void toStringPrintsNoSourceRecord(String type, Object value) {
    String printed = value.toString();

    assertThat(printed)
        .doesNotContain("Assumption[")
        .doesNotContain("UserEntered[")
        .doesNotContain("DocumentCell[")
        .doesNotContain("Computed[")
        .doesNotContain("2026-11-01")
        .doesNotContain("12:00")
        .doesNotContain("copays_exempt")
        .doesNotContain("Cairn default");
  }

  static Stream<Arguments> typesHoldingSources() {
    SourceRef entered = new SourceRef.UserEntered("copays_exempt", ENTERED_AT);
    return Stream.concat(
        typesHoldingAmounts(),
        Stream.of(
            Arguments.of("DeductibleTreatment.NONE", DeductibleTreatment.NONE),
            Arguments.of("DeductibleTreatment entered", new DeductibleTreatment(true, entered)),
            Arguments.of("Premiums.Missing", new Premiums.Missing(false, true)),
            Arguments.of("PlanLimit.Unlimited", new PlanLimit.Unlimited(entered))));
  }

  static Stream<Arguments> typesHoldingAmounts() {
    return Stream.of(
        Arguments.of("ValidatedPlan", plan()),
        Arguments.of("Premiums.Known", PREMIUMS),
        Arguments.of("CostRule.Free", new CostRule.Free(true, CELL)),
        Arguments.of("CostRule.Copay", COPAY),
        Arguments.of("CostRule.Coinsurance", COINSURANCE),
        Arguments.of("CostRule.CopayPlusCoinsurance", COPAY_PLUS_COINSURANCE),
        Arguments.of("CostRule.NotCovered", new CostRule.NotCovered(CELL)),
        Arguments.of("PlanLimit.Amount", LIMIT),
        Arguments.of("LimitEntry", LIMIT_ENTRY),
        Arguments.of("RuleEntry", RULE_ENTRY),
        Arguments.of("CoverageExample", EXAMPLE));
  }

  private static ValidatedPlan plan() {
    return ValidatedPlan.of(
        PLAN_ID,
        PlanKind.MEDICAL,
        List.of(LIMIT_ENTRY),
        List.of(RULE_ENTRY, new RuleEntry(Service.PRIMARY_CARE, Network.IN_NETWORK, COPAY)),
        Set.of(Service.ER_PHYSICIAN),
        PREMIUMS,
        HSA,
        CELL,
        List.of(EXAMPLE),
        DeductibleTreatment.NONE);
  }
}
