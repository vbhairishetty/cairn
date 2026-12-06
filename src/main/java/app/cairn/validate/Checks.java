package app.cairn.validate;

import app.cairn.common.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Argument checks for the plan types. Messages name the field and never the value (TM-08), and
 * nulls are checked here rather than with {@code Objects.requireNonNull} so every failure is a
 * {@link ValidationException} with a fixed message.
 */
final class Checks {

  // A bound per value, so sums of many values still fit Money's 10 integer digits (TM-16).
  // The engine card bounds how many events are summed.
  private static final Money MAX_AMOUNT = Money.of("9999999.99");
  private static final int RATE_SCALE = 4;

  private Checks() {}

  static <T> T notNull(T value, String field) {
    if (value == null) {
      throw new ValidationException(field + " must not be null");
    }
    return value;
  }

  static Money amount(Money value, String field) {
    notNull(value, field);
    if (value.isNegative() || value.compareTo(MAX_AMOUNT) > 0) {
      throw new ValidationException(field + " must be between 0.00 and 9999999.99");
    }
    return value;
  }

  /**
   * Returns the rate as a plain {@code BigDecimal}, checked on that copy. BigDecimal is not final,
   * so a subclass could lie in {@code compareTo}; the copy is what the records store. Scale is
   * checked first, so an extreme exponent is rejected without arithmetic.
   */
  static BigDecimal rate(BigDecimal value, String field) {
    notNull(value, field);
    BigDecimal plain = new BigDecimal(value.unscaledValue(), value.scale());
    if (plain.scale() != RATE_SCALE || plain.signum() < 0 || plain.compareTo(BigDecimal.ONE) > 0) {
      throw new ValidationException(field + " must be between 0.0000 and 1.0000 with scale 4");
    }
    return plain;
  }

  /**
   * Copies the collection first and checks the copy, so a collection that shows different elements
   * on each read cannot pass the check with one view and be stored with another.
   */
  static <T> List<T> copyWithoutNulls(Collection<? extends T> values, String field) {
    notNull(values, field);
    List<T> copy;
    try {
      copy = new ArrayList<>(values);
    } catch (NullPointerException e) {
      // A hostile toArray; a fixed message and no cause, so nothing it carried escapes (TM-08).
      throw new ValidationException(field + " must not contain null");
    }
    for (T value : copy) {
      if (value == null) {
        throw new ValidationException(field + " must not contain null");
      }
    }
    return copy;
  }
}
