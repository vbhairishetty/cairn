package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** TM-16: hostile numbers are rejected before any costly BigDecimal arithmetic. */
class MoneyLimitsSecurityTest {

  private static final Duration LIMIT = Duration.ofMillis(200);
  private static final Money TEN_DOLLARS = Money.of("10.00");

  static Stream<Arguments> extremeAmounts() {
    return Stream.of(
        Arguments.argumentSet("1E-999999999", new BigDecimal("1E-999999999")),
        Arguments.argumentSet("1E+999999999", new BigDecimal("1E+999999999")),
        Arguments.argumentSet("1E+100000000", new BigDecimal("1E+100000000")),
        Arguments.argumentSet("1E-100000000", new BigDecimal("1E-100000000")),
        Arguments.argumentSet("1E+10000000", new BigDecimal("1E+10000000")),
        Arguments.argumentSet("1E-10000000", new BigDecimal("1E-10000000")),
        Arguments.argumentSet("1E+2147483647", new BigDecimal("1E+2147483647")),
        Arguments.argumentSet("1E-2147483647", new BigDecimal("1E-2147483647")),
        Arguments.argumentSet(
            "unscaled 1, scale Integer.MIN_VALUE",
            new BigDecimal(BigInteger.ONE, Integer.MIN_VALUE)));
  }

  @ParameterizedTest
  @MethodSource("extremeAmounts")
  void extremeAmountIsRejectedQuicklyByTheFactory(BigDecimal amount) {
    assertTimeoutPreemptively(
        LIMIT, () -> assertThatIllegalArgumentException().isThrownBy(() -> Money.of(amount)));
  }

  @ParameterizedTest
  @MethodSource("extremeAmounts")
  void extremeAmountIsRejectedQuicklyByTheConstructor(BigDecimal amount) {
    assertTimeoutPreemptively(
        LIMIT, () -> assertThatIllegalArgumentException().isThrownBy(() -> new Money(amount)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"1E-100000000", "1E+100000000"})
  void extremeRateIsRejectedQuickly(String rate) {
    BigDecimal value = new BigDecimal(rate);

    assertTimeoutPreemptively(
        LIMIT,
        () ->
            assertThatIllegalArgumentException()
                .isThrownBy(() -> TEN_DOLLARS.times(value))
                .withMessageContaining("rate"));
  }

  @Test
  void millionDigitStringIsRejectedQuickly() {
    String text = "9".repeat(1_000_000);

    assertTimeoutPreemptively(
        LIMIT, () -> assertThatIllegalArgumentException().isThrownBy(() -> Money.of(text)));
  }

  @Test
  void millionZeroDecimalsStringIsRejectedQuickly() {
    String text = "1." + "0".repeat(1_000_000);

    assertTimeoutPreemptively(
        LIMIT, () -> assertThatIllegalArgumentException().isThrownBy(() -> Money.of(text)));
  }
}
