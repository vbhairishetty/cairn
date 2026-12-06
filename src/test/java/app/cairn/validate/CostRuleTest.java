package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.ABOVE_MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.CELL;
import static app.cairn.validate.PlanFixtures.MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.NEGATIVE_AMOUNT;
import static app.cairn.validate.PlanFixtures.RATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.Money;
import java.math.BigDecimal;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class CostRuleTest {

  private static final String COPAY_RANGE = "copay must be between 0.00 and 9999999.99";
  private static final String RATE_RANGE =
      "coinsuranceRate must be between 0.0000 and 1.0000 with scale 4";

  @Test
  void costRuleIsSealedWithExactlyFiveRecordKinds() {
    assertThat(CostRule.class.isSealed()).isTrue();
    assertThat(CostRule.class.getPermittedSubclasses())
        .containsExactlyInAnyOrder(
            CostRule.Free.class,
            CostRule.Copay.class,
            CostRule.Coinsurance.class,
            CostRule.CopayPlusCoinsurance.class,
            CostRule.NotCovered.class);
  }

  @Test
  void copayPlusCoinsuranceKeepsItsValues() {
    CostRule.CopayPlusCoinsurance rule =
        new CostRule.CopayPlusCoinsurance(Money.of("150.00"), RATE, true, CELL);

    assertThat(rule.copay()).isEqualByComparingTo(Money.of("150.00"));
    assertThat(rule.coinsuranceRate()).isEqualByComparingTo("0.2");
    assertThat(rule.deductibleApplies()).isTrue();
    assertThat(rule.source()).isEqualTo(CELL);
  }

  @Test
  void freeAndNotCoveredKeepTheirSource() {
    assertThat(new CostRule.Free(true, CELL).source()).isEqualTo(CELL);
    assertThat(new CostRule.Free(true, CELL).deductibleApplies()).isTrue();
    assertThat(new CostRule.NotCovered(CELL).source()).isEqualTo(CELL);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.00", "0.01", "30.00", "9999999.99"})
  void copayAcceptsAmountsFromZeroToTheMaximum(String amount) {
    CostRule.Copay rule = new CostRule.Copay(Money.of(amount), false, CELL);

    assertThat(rule.copay()).isEqualByComparingTo(Money.of(amount));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.0000", "0.0001", "0.2000", "0.9999", "1.0000"})
  void coinsuranceAcceptsRatesFromZeroToOneWithScaleFour(String rate) {
    CostRule.Coinsurance rule = new CostRule.Coinsurance(new BigDecimal(rate), true, CELL);

    assertThat(rule.coinsuranceRate()).isEqualByComparingTo(rate);
  }

  @Test
  void aRateWhoseComparisonLiesIsCheckedOnItsRealValue() {
    BigDecimal fiveThousand = new LyingDecimal("5000.0000");

    assertThatThrownBy(() -> new CostRule.Coinsurance(fiveThousand, true, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(RATE_RANGE);
    assertThatThrownBy(
            () -> new CostRule.CopayPlusCoinsurance(Money.zero(), fiveThousand, true, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(RATE_RANGE);
  }

  @Test
  void aValidRateIsStoredAsAPlainBigDecimal() {
    BigDecimal twenty = new LyingDecimal("0.2000");

    CostRule.Coinsurance coinsurance = new CostRule.Coinsurance(twenty, true, CELL);
    CostRule.CopayPlusCoinsurance copayPlus =
        new CostRule.CopayPlusCoinsurance(Money.zero(), twenty, true, CELL);

    assertThat(coinsurance.coinsuranceRate()).isExactlyInstanceOf(BigDecimal.class);
    assertThat(coinsurance.coinsuranceRate().unscaledValue()).isEqualTo(2000);
    assertThat(coinsurance.coinsuranceRate().scale()).isEqualTo(4);
    assertThat(copayPlus.coinsuranceRate()).isExactlyInstanceOf(BigDecimal.class);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidRules")
  void invalidRulesThrowAFixedMessageNamingTheField(
      String label, ThrowingCallable construction, String message) {
    assertThatThrownBy(construction)
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(message);
  }

  static Stream<Arguments> invalidRules() {
    return Stream.of(
        invalid(
            "free null source", () -> new CostRule.Free(false, null), "source must not be null"),
        invalid(
            "not covered null source",
            () -> new CostRule.NotCovered(null),
            "source must not be null"),
        invalid(
            "copay null copay",
            () -> new CostRule.Copay(null, false, CELL),
            "copay must not be null"),
        invalid(
            "copay null source",
            () -> new CostRule.Copay(Money.zero(), false, null),
            "source must not be null"),
        invalid(
            "copay negative", () -> new CostRule.Copay(NEGATIVE_AMOUNT, false, CELL), COPAY_RANGE),
        invalid(
            "copay above maximum",
            () -> new CostRule.Copay(ABOVE_MAX_AMOUNT, false, CELL),
            COPAY_RANGE),
        invalid(
            "coinsurance null rate",
            () -> new CostRule.Coinsurance(null, false, CELL),
            "coinsuranceRate must not be null"),
        invalid(
            "coinsurance null source",
            () -> new CostRule.Coinsurance(RATE, false, null),
            "source must not be null"),
        invalid(
            "coinsurance negative rate",
            () -> new CostRule.Coinsurance(new BigDecimal("-0.0001"), false, CELL),
            RATE_RANGE),
        invalid(
            "coinsurance rate above one",
            () -> new CostRule.Coinsurance(new BigDecimal("1.0001"), false, CELL),
            RATE_RANGE),
        invalid(
            "coinsurance rate scale 2",
            () -> new CostRule.Coinsurance(new BigDecimal("0.20"), false, CELL),
            RATE_RANGE),
        invalid(
            "coinsurance rate scale 5",
            () -> new CostRule.Coinsurance(new BigDecimal("0.20000"), false, CELL),
            RATE_RANGE),
        invalid(
            "coinsurance rate huge exponent",
            () -> new CostRule.Coinsurance(new BigDecimal("1E+999999999"), false, CELL),
            RATE_RANGE),
        invalid(
            "copay plus coinsurance null copay",
            () -> new CostRule.CopayPlusCoinsurance(null, RATE, false, CELL),
            "copay must not be null"),
        invalid(
            "copay plus coinsurance null rate",
            () -> new CostRule.CopayPlusCoinsurance(Money.zero(), null, false, CELL),
            "coinsuranceRate must not be null"),
        invalid(
            "copay plus coinsurance null source",
            () -> new CostRule.CopayPlusCoinsurance(Money.zero(), RATE, false, null),
            "source must not be null"),
        invalid(
            "copay plus coinsurance copay above maximum",
            () -> new CostRule.CopayPlusCoinsurance(ABOVE_MAX_AMOUNT, RATE, false, CELL),
            COPAY_RANGE),
        invalid(
            "copay plus coinsurance rate scale 1",
            () -> new CostRule.CopayPlusCoinsurance(MAX_AMOUNT, new BigDecimal("0.2"), false, CELL),
            RATE_RANGE));
  }

  private static Arguments invalid(String label, ThrowingCallable construction, String message) {
    return Arguments.of(label, construction, message);
  }

  /** A hostile BigDecimal (the class is not final) that claims to be small and non-negative. */
  private static final class LyingDecimal extends BigDecimal {

    private static final long serialVersionUID = 1L;

    LyingDecimal(String value) {
      super(value);
    }

    @Override
    public int compareTo(BigDecimal other) {
      return -1;
    }

    @Override
    public int signum() {
      return 1;
    }
  }
}
