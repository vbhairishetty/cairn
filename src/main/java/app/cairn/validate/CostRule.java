package app.cairn.validate;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;
import java.math.BigDecimal;

/**
 * What a plan charges for one service in one network, typed by the cost-sharing grammar (design
 * section 3). Copays are 0.00 to 9,999,999.99; rates are 0.0000 to 1.0000 with scale 4.
 */
public sealed interface CostRule {

  /** Returns the document cell or other source the rule was built from. */
  SourceRef source();

  /**
   * No charge, possibly only after the deductible.
   *
   * @param deductibleApplies whether the deductible must be met first
   * @param source where the rule was read
   */
  record Free(boolean deductibleApplies, SourceRef source) implements CostRule {

    /** Checks that the source is present. */
    public Free {
      Checks.notNull(source, "source");
    }

    /** Returns the kind and deductible flag only. */
    @Override
    public String toString() {
      return "Free[deductibleApplies=" + deductibleApplies + "]";
    }
  }

  /**
   * A fixed copay per event.
   *
   * @param copay the copay
   * @param deductibleApplies whether the deductible must be met first
   * @param source where the rule was read
   */
  record Copay(Money copay, boolean deductibleApplies, SourceRef source) implements CostRule {

    /** Checks the copay bounds and that the source is present. */
    public Copay {
      Checks.amount(copay, "copay");
      Checks.notNull(source, "source");
    }

    /** Returns the kind and deductible flag only, never the copay (TM-08). */
    @Override
    public String toString() {
      return "Copay[deductibleApplies=" + deductibleApplies + "]";
    }
  }

  /**
   * A share of the price.
   *
   * @param coinsuranceRate the share as a fraction, such as 0.2000 for 20%
   * @param deductibleApplies whether the deductible must be met first
   * @param source where the rule was read
   */
  record Coinsurance(BigDecimal coinsuranceRate, boolean deductibleApplies, SourceRef source)
      implements CostRule {

    /** Checks the rate bounds and scale, keeps a plain copy of the rate, and checks the source. */
    public Coinsurance {
      coinsuranceRate = Checks.rate(coinsuranceRate, "coinsuranceRate");
      Checks.notNull(source, "source");
    }

    /** Returns the kind and deductible flag only, never the rate (TM-08). */
    @Override
    public String toString() {
      return "Coinsurance[deductibleApplies=" + deductibleApplies + "]";
    }
  }

  /**
   * A copay and then a share of the rest of the price.
   *
   * @param copay the copay
   * @param coinsuranceRate the share of the rest as a fraction, such as 0.2000 for 20%
   * @param deductibleApplies whether the deductible must be met first
   * @param source where the rule was read
   */
  record CopayPlusCoinsurance(
      Money copay, BigDecimal coinsuranceRate, boolean deductibleApplies, SourceRef source)
      implements CostRule {

    /** Checks the copay and rate bounds, keeps a plain copy of the rate, and checks the source. */
    public CopayPlusCoinsurance {
      Checks.amount(copay, "copay");
      coinsuranceRate = Checks.rate(coinsuranceRate, "coinsuranceRate");
      Checks.notNull(source, "source");
    }

    /** Returns the kind and deductible flag only, never the copay or rate (TM-08). */
    @Override
    public String toString() {
      return "CopayPlusCoinsurance[deductibleApplies=" + deductibleApplies + "]";
    }
  }

  /**
   * The service is not covered; the patient pays the full price, outside the maximum.
   *
   * @param source where the rule was read
   */
  record NotCovered(SourceRef source) implements CostRule {

    /** Checks that the source is present. */
    public NotCovered {
      Checks.notNull(source, "source");
    }

    /** Returns the kind only. */
    @Override
    public String toString() {
      return "NotCovered[]";
    }
  }
}
