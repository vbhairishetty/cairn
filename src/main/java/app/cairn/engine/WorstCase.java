package app.cairn.engine;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;

/** The not-simulated worst case of a plan. toString prints the variant only. */
public sealed interface WorstCase {

  /**
   * Premiums plus the in-network maximums minus the HSA contribution; never clamped.
   *
   * @param total the worst-case yearly cost; may be negative
   * @param source the computed source: premiums, the maximums used, then the HSA contribution
   */
  record Bounded(Money total, SourceRef source) implements WorstCase {

    /** Checks that the total and the source are present. */
    public Bounded {
      Inputs.notNull(total, "total");
      Inputs.notNull(source, "source");
    }

    /** Returns the variant only, never the total (TM-08). */
    @Override
    public String toString() {
      return "Bounded[]";
    }
  }

  /** The in-network maximum is missing, or a maximum is unlimited, so there is no number. */
  record NoMaximum() implements WorstCase {

    /** Returns the variant only. */
    @Override
    public String toString() {
      return "NoMaximum[]";
    }
  }

  /**
   * A premium field is missing, so the plan cannot be compared.
   *
   * @param perPaycheckMissing whether {@code premium_per_paycheck} is missing
   * @param paychecksPerYearMissing whether {@code paychecks_per_year} is missing
   */
  record NotComparable(boolean perPaycheckMissing, boolean paychecksPerYearMissing)
      implements WorstCase {

    /** Returns the variant only. */
    @Override
    public String toString() {
      return "NotComparable[]";
    }
  }
}
