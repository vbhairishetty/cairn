package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ParsedCostRuleTest {

  private static final String RATE_MESSAGE =
      "coinsurance rate must be from 0.0000 to 1.0000 with scale 4";

  @Test
  void copayOfZeroIsAccepted() {
    Copay copay = new Copay(Money.zero(), true);

    assertThat(copay.copay()).isEqualTo(Money.of("0.00"));
  }

  @Test
  void negativeCopayIsRejectedWithoutItsValueInTheMessage() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Copay(Money.of("-12.34"), true))
        .withMessage("copay must be at least 0.00 with scale 2");
  }

  @Test
  void negativeCopayInCopayPlusCoinsuranceIsRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new CopayPlusCoinsurance(Money.of("-0.01"), new BigDecimal("0.2000"), true))
        .withMessage("copay must be at least 0.00 with scale 2");
  }

  @Test
  void nullCopayIsRejected() {
    assertThatNullPointerException()
        .isThrownBy(() -> new Copay(null, true))
        .withMessage("copay must not be null");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"0.0000", "0.1250", "1.0000"})
  void rateFromZeroToOneWithScaleFourIsAccepted(String rate) {
    Coinsurance coinsurance = new Coinsurance(new BigDecimal(rate), true);

    assertThat(coinsurance.coinsuranceRate()).isEqualTo(new BigDecimal(rate));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"-0.0001", "1.0001", "0.2", "0.20000", "20.0000"})
  void rateOutsideTheRangeOrScaleIsRejectedWithoutItsValueInTheMessage(String rate) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Coinsurance(new BigDecimal(rate), true))
        .withMessage(RATE_MESSAGE);
  }

  @Test
  void badRateInCopayPlusCoinsuranceIsRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new CopayPlusCoinsurance(Money.of("15.00"), new BigDecimal("1.5000"), true))
        .withMessage(RATE_MESSAGE);
  }

  @Test
  void nullRateIsRejected() {
    assertThatNullPointerException()
        .isThrownBy(() -> new Coinsurance(null, true))
        .withMessage("coinsurance rate must not be null");
  }

  @Test
  void nullReasonIsRejected() {
    assertThatNullPointerException()
        .isThrownBy(() -> new Unparsed(null))
        .withMessage("reason must not be null");
  }
}
