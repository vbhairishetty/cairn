package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.ABOVE_MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.NEGATIVE_AMOUNT;
import static app.cairn.validate.PlanFixtures.PREMIUM_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PremiumsTest {

  private static final String PER_PAYCHECK_RANGE =
      "perPaycheck must be between 0.00 and 9999999.99";
  private static final String PAYCHECKS = "paychecksPerYear must be one of 12, 24, 26, 52";

  @Test
  void premiumsIsSealedWithKnownAndMissing() {
    assertThat(Premiums.class.isSealed()).isTrue();
    assertThat(Premiums.class.getPermittedSubclasses())
        .containsExactlyInAnyOrder(Premiums.Known.class, Premiums.Missing.class);
  }

  @Test
  void annualIsPerPaycheckTimesPaychecksPerYear() {
    Premiums.Known known = new Premiums.Known(Money.of("123.45"), 26, PREMIUM_SOURCE);

    assertThat(known.annual()).isEqualByComparingTo(Money.of("3209.70"));
  }

  @ParameterizedTest
  @CsvSource({
    "0.00, 12, 0.00",
    "100.00, 12, 1200.00",
    "100.00, 24, 2400.00",
    "100.00, 26, 2600.00",
    "100.00, 52, 5200.00",
    "9999999.99, 52, 519999999.48"
  })
  void annualMultipliesExactlyForEveryAllowedPayFrequency(
      String perPaycheck, int paychecks, String annual) {
    Premiums.Known known = new Premiums.Known(Money.of(perPaycheck), paychecks, PREMIUM_SOURCE);

    assertThat(known.annual()).isEqualByComparingTo(Money.of(annual));
  }

  @Test
  void knownKeepsItsSource() {
    Premiums.Known known = new Premiums.Known(MAX_AMOUNT, 52, PREMIUM_SOURCE);

    assertThat(known.source()).isEqualTo(PREMIUM_SOURCE);
    assertThat(known.perPaycheck()).isEqualByComparingTo(MAX_AMOUNT);
    assertThat(known.paychecksPerYear()).isEqualTo(52);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 11, 13, 25, 27, 51, 53, -26, Integer.MAX_VALUE, Integer.MIN_VALUE})
  void knownRejectsPayFrequenciesOutsideTheFourAllowed(int paychecks) {
    assertThatThrownBy(() -> new Premiums.Known(Money.of("100.00"), paychecks, PREMIUM_SOURCE))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(PAYCHECKS);
  }

  @Test
  void knownRejectsNegativePerPaycheck() {
    assertThatThrownBy(() -> new Premiums.Known(NEGATIVE_AMOUNT, 26, PREMIUM_SOURCE))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(PER_PAYCHECK_RANGE);
  }

  @Test
  void knownRejectsPerPaycheckAboveTheMaximum() {
    assertThatThrownBy(() -> new Premiums.Known(ABOVE_MAX_AMOUNT, 26, PREMIUM_SOURCE))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(PER_PAYCHECK_RANGE);
  }

  @Test
  void knownRejectsNullPerPaycheck() {
    assertThatThrownBy(() -> new Premiums.Known(null, 26, PREMIUM_SOURCE))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("perPaycheck must not be null");
  }

  @Test
  void knownRejectsNullSource() {
    assertThatThrownBy(() -> new Premiums.Known(Money.of("100.00"), 26, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("source must not be null");
  }

  @ParameterizedTest
  @CsvSource({"true, true", "true, false", "false, true"})
  void missingNamesAtLeastOneMissingField(boolean perPaycheck, boolean paychecks) {
    Premiums.Missing missing = new Premiums.Missing(perPaycheck, paychecks);

    assertThat(missing.perPaycheckMissing()).isEqualTo(perPaycheck);
    assertThat(missing.paychecksPerYearMissing()).isEqualTo(paychecks);
  }

  @Test
  void missingRejectsNothingMissing() {
    assertThatThrownBy(() -> new Premiums.Missing(false, false))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("perPaycheckMissing or paychecksPerYearMissing must be true");
  }
}
