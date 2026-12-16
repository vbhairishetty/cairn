package app.cairn.validate;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;
import java.math.BigDecimal;
import java.util.Set;

/** The employee's premiums for a plan, or which of the two premium fields are still missing. */
public sealed interface Premiums {

  /**
   * Both premium fields are known.
   *
   * @param perPaycheck the premium per paycheck, from 0.00 to 9,999,999.99
   * @param paychecksPerYear 12, 24, 26 or 52
   * @param source a {@code SourceRef.Computed} of the two user-entered fields {@code
   *     premium_per_paycheck} and {@code paychecks_per_year}
   */
  record Known(Money perPaycheck, int paychecksPerYear, SourceRef source) implements Premiums {

    private static final Set<Integer> PAY_FREQUENCIES = Set.of(12, 24, 26, 52);

    /** Checks the premium bounds, the pay frequency and that the source is present. */
    public Known {
      Checks.amount(perPaycheck, "perPaycheck");
      if (!PAY_FREQUENCIES.contains(paychecksPerYear)) {
        throw new ValidationException("paychecksPerYear must be one of 12, 24, 26, 52");
      }
      Checks.notNull(source, "source");
    }

    /** Returns the yearly premium: the premium per paycheck times the paychecks per year. */
    public Money annual() {
      return perPaycheck.times(BigDecimal.valueOf(paychecksPerYear));
    }

    /** Returns the kind only, never the premium or pay frequency (TM-08). */
    @Override
    public String toString() {
      return "Known[]";
    }
  }

  /**
   * At least one premium field is missing, so the plan cannot be compared yet.
   *
   * @param perPaycheckMissing whether {@code premium_per_paycheck} is missing
   * @param paychecksPerYearMissing whether {@code paychecks_per_year} is missing
   */
  record Missing(boolean perPaycheckMissing, boolean paychecksPerYearMissing) implements Premiums {

    /** Checks that at least one field is missing. */
    public Missing {
      if (!perPaycheckMissing && !paychecksPerYearMissing) {
        throw new ValidationException("perPaycheckMissing or paychecksPerYearMissing must be true");
      }
    }

    /** Returns the two flags only; written out so a field added later is not printed by default. */
    @Override
    public String toString() {
      return "Missing[perPaycheckMissing="
          + perPaycheckMissing
          + ", paychecksPerYearMissing="
          + paychecksPerYearMissing
          + "]";
    }
  }
}
