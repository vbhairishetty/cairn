package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

  @Test
  void wholeAmountIsNormalizedToTwoDecimals() {
    Money money = Money.of(new BigDecimal("30"));

    assertThat(money.amount()).isEqualByComparingTo("30.00");
    assertThat(money.amount().scale()).isEqualTo(2);
  }

  @Test
  void canonicalConstructorAlsoNormalizesScale() {
    Money money = new Money(new BigDecimal("7.5"));

    assertThat(money.amount().scale()).isEqualTo(2);
    assertThat(money).isEqualTo(Money.of("7.50"));
  }

  @Test
  void trailingZerosBeyondCentsAreAccepted() {
    Money money = Money.of(new BigDecimal("30.000"));

    assertThat(money).isEqualTo(Money.of("30.00"));
  }

  @Test
  void exponentFormBigDecimalIsNormalized() {
    Money money = Money.of(new BigDecimal("1E+3"));

    assertThat(money).isEqualTo(Money.of("1000.00"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"30.005", "0.001", "-0.001", "1.234567"})
  void moreThanTwoDecimalsIsRejected(String amount) {
    BigDecimal value = new BigDecimal(amount);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> Money.of(value))
        .withMessageContaining("two decimal places");
  }

  @Test
  void nullAmountIsRejectedWithItsName() {
    assertThatNullPointerException()
        .isThrownBy(() -> Money.of((BigDecimal) null))
        .withMessageContaining("amount");
  }

  @Test
  void nullTextIsRejectedWithItsName() {
    assertThatNullPointerException()
        .isThrownBy(() -> Money.of((String) null))
        .withMessageContaining("amount");
  }

  @Test
  void noFactoryTakesADoubleOrAFloat() {
    Method[] methods = Money.class.getDeclaredMethods();

    assertThat(Arrays.stream(methods).flatMap(m -> Arrays.stream(m.getParameterTypes())))
        .doesNotContain(double.class, float.class, Double.class, Float.class);
  }

  @ParameterizedTest
  @CsvSource({"1500.00, 1500", "0, 0.00", "-12.5, -12.50", "0.10, 0.1"})
  void sameValueWithDifferentScaleIsEqualWithSameHashCode(String left, String right) {
    Money a = Money.of(left);
    Money b = Money.of(right);

    assertThat(a).isEqualTo(b);
    assertThat(a.hashCode()).isEqualTo(b.hashCode());
  }

  @Test
  void differentValuesAreNotEqual() {
    assertThat(Money.of("1500.00")).isNotEqualTo(Money.of("1500.01"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"$1,500", "1,500.00", "1e3", "+5", " 5", "5 ", "", "abc", "5.", "-"})
  void textThatIsNotPlainDecimalIsRejected(String text) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> Money.of(text))
        .withMessageContaining("plain decimal");
  }

  @ParameterizedTest
  @CsvSource({
    "1000.00, 250.50, 1250.50",
    "100.00, -250.00, -150.00",
    "0.00, 0.00, 0.00",
    "0.01, 0.02, 0.03",
    "-5000000000.00, -4999999999.99, -9999999999.99"
  })
  void plusAddsExactly(String a, String b, String expected) {
    Money sum = Money.of(a).plus(Money.of(b));

    assertThat(sum).isEqualTo(Money.of(expected));
  }

  @ParameterizedTest
  @CsvSource({
    "100.00, 250.00, -150.00",
    "1250.50, 250.50, 1000.00",
    "0.00, 0.01, -0.01",
    "-1.00, -1.00, 0.00"
  })
  void minusSubtractsExactlyAndMayGoNegative(String a, String b, String expected) {
    Money difference = Money.of(a).minus(Money.of(b));

    assertThat(difference).isEqualTo(Money.of(expected));
  }

  @Test
  void plusRejectsNull() {
    Money money = Money.zero();

    assertThatNullPointerException()
        .isThrownBy(() -> money.plus(null))
        .withMessageContaining("other");
  }

  @Test
  void minusRejectsNull() {
    Money money = Money.zero();

    assertThatNullPointerException()
        .isThrownBy(() -> money.minus(null))
        .withMessageContaining("other");
  }

  @Test
  void plusBeyondTheColumnRangeIsRejected() {
    Money max = Money.of("9999999999.99");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> max.plus(Money.of("0.01")))
        .withMessageContaining("10 integer digits");
  }

  @Test
  void minusBeyondTheColumnRangeIsRejected() {
    Money min = Money.of("-9999999999.99");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> min.minus(Money.of("0.01")))
        .withMessageContaining("10 integer digits");
  }

  @ParameterizedTest
  @CsvSource({
    "12700.00, 0.2000, 2540.00",
    "33.33, 0.5000, 16.67",
    "-33.33, 0.5000, -16.67",
    "33.33, -0.5000, -16.67",
    "0.01, 0.5000, 0.01",
    "0.01, 0.4999, 0.00",
    "-0.01, 0.5000, -0.01",
    "100.00, 0.0000, 0.00",
    "100.00, 1.0000, 100.00",
    "100.00, 1.5, 150.00",
    "9999999999.99, 1.0000, 9999999999.99"
  })
  void timesRoundsHalfUpToCents(String amount, String rate, String expected) {
    Money product = Money.of(amount).times(new BigDecimal(rate));

    assertThat(product).isEqualTo(Money.of(expected));
    assertThat(product.amount().scale()).isEqualTo(2);
  }

  @Test
  void timesRejectsNullRate() {
    Money money = Money.of("10.00");

    assertThatNullPointerException()
        .isThrownBy(() -> money.times(null))
        .withMessageContaining("rate");
  }

  @Test
  void timesBeyondTheColumnRangeIsRejected() {
    Money max = Money.of("9999999999.99");
    BigDecimal rate = new BigDecimal("2");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> max.times(rate))
        .withMessageContaining("10 integer digits");
  }

  @ParameterizedTest
  @CsvSource({"30.00, 25.00, 25.00", "25.00, 30.00, 25.00", "-1.00, 0.00, -1.00", "5.00, 5, 5.00"})
  void minReturnsTheSmallerAmount(String a, String b, String expected) {
    Money smaller = Money.min(Money.of(a), Money.of(b));

    assertThat(smaller).isEqualTo(Money.of(expected));
  }

  @Test
  void minRejectsNullArguments() {
    Money money = Money.zero();

    assertThatNullPointerException().isThrownBy(() -> Money.min(null, money));
    assertThatNullPointerException().isThrownBy(() -> Money.min(money, null));
  }

  @Test
  void zeroIsZeroDollarsWithScaleTwo() {
    Money zero = Money.zero();

    assertThat(zero.amount()).isEqualByComparingTo("0.00");
    assertThat(zero.amount().scale()).isEqualTo(2);
    assertThat(zero).isEqualTo(Money.of("0"));
  }

  @ParameterizedTest
  @CsvSource({"-0.01, true, false", "0.00, false, true", "0.01, false, false", "-0, false, true"})
  void signPredicatesDescribeTheAmount(String amount, boolean negative, boolean zero) {
    Money money = Money.of(amount);

    assertThat(money.isNegative()).isEqualTo(negative);
    assertThat(money.isZero()).isEqualTo(zero);
  }

  @ParameterizedTest
  @CsvSource({
    "1.00, 2.00, -1",
    "2.00, 1.00, 1",
    "1.00, 1, 0",
    "-5.00, 0.00, -1",
    "-9999999999.99, 9999999999.99, -1"
  })
  void compareToOrdersByAmount(String a, String b, int expectedSign) {
    int result = Money.of(a).compareTo(Money.of(b));

    assertThat(Integer.signum(result)).isEqualTo(expectedSign);
  }

  @ParameterizedTest
  @CsvSource({
    "1.00000000000000000000, 1.00",
    "-0.00000000000000000000, 0.00",
    "12.34000000000000000000, 12.34"
  })
  void scaleUpToTwentyIsAcceptedWhenTheExtraDigitsAreZero(String amount, String expected) {
    Money money = Money.of(new BigDecimal(amount));

    assertThat(money).isEqualTo(Money.of(expected));
  }

  @ParameterizedTest
  @ValueSource(strings = {"1.000000000000000000000", "0.000000000000000000000"})
  void scaleAboveTwentyIsRejectedEvenWhenTheExtraDigitsAreZero(String amount) {
    BigDecimal value = new BigDecimal(amount);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> Money.of(value))
        .withMessageContaining("20 decimal places");
  }

  @ParameterizedTest
  @CsvSource({
    "0.2000000000, 2.00",
    "-0.5000000000, -5.00",
    "9999.9999999999, 100000.00",
    "-9999, -99990.00"
  })
  void rateWithinTenDecimalsAndFourIntegerDigitsIsAccepted(String rate, String expected) {
    Money product = Money.of("10.00").times(new BigDecimal(rate));

    assertThat(product).isEqualTo(Money.of(expected));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.20000000000", "10000", "-10000", "10000.5"})
  void rateBeyondTenDecimalsOrFourIntegerDigitsIsRejected(String rate) {
    Money money = Money.of("10.00");
    BigDecimal value = new BigDecimal(rate);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> money.times(value))
        .withMessageContaining("rate");
  }

  @ParameterizedTest
  @CsvSource({
    "-1234567890.00000000000000000000, -1234567890.00",
    "00000000000000000000000000001.00, 1.00"
  })
  void textOfThirtyTwoCharactersIsAccepted(String text, String expected) {
    Money money = Money.of(text);

    assertThat(text).hasSize(32);
    assertThat(money).isEqualTo(Money.of(expected));
  }

  @ParameterizedTest
  @ValueSource(strings = {"000000000000000000000000000001.00", "-1234567890.000000000000000000000"})
  void textOfThirtyThreeCharactersIsRejected(String text) {
    assertThat(text).hasSize(33);
    assertThatIllegalArgumentException()
        .isThrownBy(() -> Money.of(text))
        .withMessageContaining("32 characters");
  }

  @ParameterizedTest
  @ValueSource(strings = {"9999999999.99", "-9999999999.99", "0.00", "1234567890"})
  void amountsWithinTenIntegerDigitsAreAccepted(String amount) {
    Money money = Money.of(amount);

    assertThat(money.amount()).isEqualByComparingTo(amount);
  }

  @ParameterizedTest
  @ValueSource(strings = {"10000000000", "10000000000.00", "-10000000000", "99999999999.99"})
  void amountsWithMoreThanTenIntegerDigitsAreRejected(String amount) {
    BigDecimal value = new BigDecimal(amount);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> Money.of(value))
        .withMessageContaining("10 integer digits");
  }
}
