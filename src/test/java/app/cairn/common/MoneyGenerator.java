package app.cairn.common;

import java.math.BigDecimal;
import java.util.SplittableRandom;

/** Draws valid Money values and rates from a seeded random source for property tests. */
final class MoneyGenerator {

  /** The largest number of cents a numeric(12,2) column holds. */
  static final long MAX_CENTS = 999_999_999_999L;

  private MoneyGenerator() {}

  /**
   * Any valid amount, negative, zero or positive. About one draw in four is an edge value (zero,
   * one cent either side of zero, or the maximum of either sign).
   */
  static Money any(SplittableRandom random) {
    return within(random, MAX_CENTS);
  }

  /**
   * An amount whose absolute value is at most {@code limitCents}, so sums of a few draws stay in
   * range.
   */
  static Money within(SplittableRandom random, long limitCents) {
    if (limitCents < 1 || limitCents > MAX_CENTS) {
      throw new IllegalArgumentException("limitCents must be between 1 and " + MAX_CENTS);
    }
    long cents =
        switch (random.nextInt(20)) {
          case 0 -> 0L;
          case 1 -> limitCents;
          case 2 -> -limitCents;
          case 3 -> 1L;
          case 4 -> -1L;
          default -> random.nextLong(-limitCents, limitCents + 1);
        };
    return Money.of(BigDecimal.valueOf(cents, 2));
  }

  /** A non-negative amount anywhere in range, including zero and the maximum. */
  static Money nonNegative(SplittableRandom random) {
    Money money = any(random);
    return money.isNegative() ? Money.zero().minus(money) : money;
  }

  /** A rate in [0, 1] with four decimals, matching numeric(5,4), including both ends. */
  static BigDecimal unitRate(SplittableRandom random) {
    int basisPoints =
        switch (random.nextInt(20)) {
          case 0 -> 0;
          case 1 -> 10_000;
          case 2 -> 5_000;
          default -> random.nextInt(10_001);
        };
    return BigDecimal.valueOf(basisPoints, 4);
  }
}
