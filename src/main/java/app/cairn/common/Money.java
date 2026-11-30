package app.cairn.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A US dollar amount with exactly two decimal places, matching a Postgres {@code numeric(12,2)}
 * column. Amounts may be negative. Addition and subtraction are exact; {@link #times} rounds to
 * cents, half up.
 *
 * @param amount the amount in dollars, always with scale 2
 */
public record Money(BigDecimal amount) implements Comparable<Money> {

  private static final int SCALE = 2;
  private static final int MAX_INTEGER_DIGITS = 10;
  private static final Pattern PLAIN_DECIMAL = Pattern.compile("-?\\d+(\\.\\d+)?");
  private static final Money ZERO = new Money(BigDecimal.ZERO);

  /**
   * Normalizes the amount to scale 2.
   *
   * @throws NullPointerException if the amount is null
   * @throws IllegalArgumentException if it has non-zero digits past the cents or more than 10
   *     integer digits
   */
  public Money {
    Objects.requireNonNull(amount, "amount must not be null");
    try {
      amount = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("amount must not have more than two decimal places", e);
    }
    if (amount.precision() - amount.scale() > MAX_INTEGER_DIGITS) {
      throw new IllegalArgumentException("amount must not have more than 10 integer digits");
    }
  }

  /** Returns the money value for the amount, normalized to scale 2. */
  public static Money of(BigDecimal amount) {
    return new Money(amount);
  }

  /**
   * Returns the money value for plain decimal text such as {@code "1500.00"} or {@code "-12.5"}.
   * Currency symbols, grouping separators, signs other than a leading minus, exponents and spaces
   * are rejected.
   */
  public static Money of(String amount) {
    Objects.requireNonNull(amount, "amount must not be null");
    if (!PLAIN_DECIMAL.matcher(amount).matches()) {
      throw new IllegalArgumentException("amount must be plain decimal text");
    }
    return new Money(new BigDecimal(amount));
  }

  /** Returns $0.00. */
  public static Money zero() {
    return ZERO;
  }

  /** Returns the exact sum of this amount and the other. */
  public Money plus(Money other) {
    Objects.requireNonNull(other, "other must not be null");
    return new Money(amount.add(other.amount));
  }

  /** Returns the exact difference of this amount minus the other; it may be negative. */
  public Money minus(Money other) {
    Objects.requireNonNull(other, "other must not be null");
    return new Money(amount.subtract(other.amount));
  }

  /**
   * Returns this amount multiplied by a rate (0.2000 for 20%), rounded to cents half up. Half up
   * rounds away from zero, so -16.665 becomes -16.67.
   */
  public Money times(BigDecimal rate) {
    Objects.requireNonNull(rate, "rate must not be null");
    return new Money(amount.multiply(rate).setScale(SCALE, RoundingMode.HALF_UP));
  }

  /** Returns the smaller of two amounts, or {@code a} when they are equal. */
  public static Money min(Money a, Money b) {
    Objects.requireNonNull(a, "a must not be null");
    Objects.requireNonNull(b, "b must not be null");
    return a.compareTo(b) <= 0 ? a : b;
  }

  /** Returns true when the amount is below zero. */
  public boolean isNegative() {
    return amount.signum() < 0;
  }

  /** Returns true when the amount is exactly zero. */
  public boolean isZero() {
    return amount.signum() == 0;
  }

  /** Orders amounts by value. */
  @Override
  public int compareTo(Money other) {
    return amount.compareTo(other.amount);
  }
}
