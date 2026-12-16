package app.cairn.validate;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;

/** The value of a deductible or out-of-pocket maximum: an amount, or no limit at all. */
public sealed interface PlanLimit {

  /** Returns where the limit was read. */
  SourceRef source();

  /**
   * A limit with an amount.
   *
   * @param amount the limit, from 0.00 to 9,999,999.99
   * @param source where the limit was read
   */
  record Amount(Money amount, SourceRef source) implements PlanLimit {

    /** Checks the amount bounds and that the source is present. */
    public Amount {
      Checks.amount(amount, "amount");
      Checks.notNull(source, "source");
    }

    /** Returns the kind only, never the amount (TM-08). */
    @Override
    public String toString() {
      return "Amount[]";
    }
  }

  /**
   * The plan states no limit. Only an out-of-pocket maximum may be unlimited.
   *
   * @param source where the plan says so
   */
  record Unlimited(SourceRef source) implements PlanLimit {

    /** Checks that the source is present. */
    public Unlimited {
      Checks.notNull(source, "source");
    }

    /** Returns the kind only. */
    @Override
    public String toString() {
      return "Unlimited[]";
    }
  }
}
