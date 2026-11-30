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
  private static final int MAX_INPUT_SCALE = 20;
  private static final int MAX_RATE_SCALE = 10;
  private static final int MAX_RATE_INTEGER_DIGITS = 4;
  private static final int MAX_TEXT_LENGTH = 32;
  private static final Pattern PLAIN_DECIMAL = Pattern.compile("-?\\d+(\\.\\d+)?");
  private static final Money ZERO = new Money(BigDecimal.ZERO);

  /**
   * Normalizes the amount to scale 2. The bounds are checked before any rescaling, so an extreme
   * exponent or scale is rejected without costly arithmetic (TM-16).
   *
   * @throws NullPointerException if the amount is null
   * @throws IllegalArgumentException if it has more than 10 integer digits, a scale above 20, or
   *     non-zero digits past the cents
   */
  public Money {
    Objects.requireNonNull(amount, "amount must not be null");
    if (amount.scale() > MAX_INPUT_SCALE) {
      throw new IllegalArgumentException("amount must not have more than 20 decimal places");
    }
    if (integerDigits(amount) > MAX_INTEGER_DIGITS) {
      throw new IllegalArgumentException("amount must not have more than 10 integer digits");
    }
    try {
      amount = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("amount must not have more than two decimal places", e);
    }
  }

  /** Returns the money value for the amount, normalized to scale 2. */
  public static Money of(BigDecimal amount) {
    return new Money(amount);
  }

  /**
   * Returns the money value for plain decimal text such as {@code "1500.00"} or {@code "-12.5"}.
   * Currency symbols, grouping separators, signs other than a leading minus, exponents and spaces
   * are rejected, and so is text longer than 32 characters.
   */
  public static Money of(String amount) {
    Objects.requireNonNull(amount, "amount must not be null");
    if (amount.length() > MAX_TEXT_LENGTH) {
      throw new IllegalArgumentException("amount text must not be longer than 32 characters");
    }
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
   * rounds away from zero, so -16.665 becomes -16.67. The rate may be negative or above 1, but it
   * must have at most 10 decimal places and at most 4 integer digits; this is checked before
   * multiplying (TM-16).
   *
   * @throws IllegalArgumentException if the rate is outside those bounds or the result has more
   *     than 10 integer digits
   */
  public Money times(BigDecimal rate) {
    Objects.requireNonNull(rate, "rate must not be null");
    if (rate.scale() > MAX_RATE_SCALE || integerDigits(rate) > MAX_RATE_INTEGER_DIGITS) {
      throw new IllegalArgumentException(
          "rate must have at most 10 decimal places and 4 integer digits");
    }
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

  // Counted in long so an extreme scale such as Integer.MIN_VALUE cannot overflow the check.
  private static long integerDigits(BigDecimal value) {
    return (long) value.precision() - value.scale();
  }

  /** Orders amounts by value. */
  @Override
  public int compareTo(Money other) {
    return amount.compareTo(other.amount);
  }
}
