package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MoneyProperties {

  private static final long SEED = 5_005L;
  private static final int CASES = 1_000;
  private static final String NAME = "seed " + SEED + " case {0}: {1}, {2}";
  private static final String NAME3 = "seed " + SEED + " case {0}: {1}, {2}, {3}";

  // A third of the range, so the sum of three draws always fits in numeric(12,2).
  private static final long THIRD_OF_RANGE = MoneyGenerator.MAX_CENTS / 3;
  private static final long HALF_OF_RANGE = MoneyGenerator.MAX_CENTS / 2;

  static Stream<Arguments> pairsWithinHalfRange() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(i ->
            Arguments.of(
                i,
                MoneyGenerator.within(random, HALF_OF_RANGE),
                MoneyGenerator.within(random, HALF_OF_RANGE)));
  }

  static Stream<Arguments> triplesWithinThirdRange() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(i ->
            Arguments.of(
                i,
                MoneyGenerator.within(random, THIRD_OF_RANGE),
                MoneyGenerator.within(random, THIRD_OF_RANGE),
                MoneyGenerator.within(random, THIRD_OF_RANGE)));
  }

  static Stream<Arguments> nonNegativeAmountsAndUnitRates() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(i ->
            Arguments.of(i, MoneyGenerator.nonNegative(random), MoneyGenerator.unitRate(random)));
  }

  static Stream<Arguments> anyAmountsAndUnitRates() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(
            i -> Arguments.of(i, MoneyGenerator.any(random), MoneyGenerator.unitRate(random)));
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("pairsWithinHalfRange")
  void plusIsCommutative(int caseIndex, Money a, Money b) {
    Money left = a.plus(b);

    Money right = b.plus(a);

    assertThat(left).isEqualTo(right);
  }

  @ParameterizedTest(name = NAME3)
  @MethodSource("triplesWithinThirdRange")
  void plusIsAssociative(int caseIndex, Money a, Money b, Money c) {
    Money left = a.plus(b).plus(c);

    Money right = a.plus(b.plus(c));

    assertThat(left).isEqualTo(right);
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("pairsWithinHalfRange")
  void minusUndoesPlus(int caseIndex, Money a, Money b) {
    Money roundTrip = a.plus(b).minus(b);

    assertThat(roundTrip).isEqualTo(a);
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("nonNegativeAmountsAndUnitRates")
  void unitRateOfNonNegativeAmountStaysBetweenZeroAndTheAmount(
      int caseIndex, Money amount, BigDecimal rate) {
    Money product = amount.times(rate);

    assertThat(product).isBetween(Money.zero(), amount);
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("anyAmountsAndUnitRates")
  void timesKeepsScaleTwo(int caseIndex, Money amount, BigDecimal rate) {
    Money product = amount.times(rate);

    assertThat(product.amount().scale()).isEqualTo(2);
  }
}
