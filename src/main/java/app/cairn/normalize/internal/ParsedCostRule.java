package app.cairn.normalize.internal;

import app.cairn.common.Money;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The typed result of parsing one cost-sharing cell. Constructors check their invariants; their
 * messages never include the value or the cell text (TM-08).
 */
sealed interface ParsedCostRule {

  /** No cost to the member, before or after the deductible. */
  record Free(boolean deductibleApplies) implements ParsedCostRule {}

  /** A fixed copay of at least $0.00. */
  record Copay(Money copay, boolean deductibleApplies) implements ParsedCostRule {
    public Copay {
      checkCopay(copay);
    }
  }

  /** A coinsurance rate from 0.0000 to 1.0000. */
  record Coinsurance(BigDecimal coinsuranceRate, boolean deductibleApplies)
      implements ParsedCostRule {
    public Coinsurance {
      checkRate(coinsuranceRate);
    }
  }

  /** A copay plus a coinsurance rate on the same service. */
  record CopayPlusCoinsurance(Money copay, BigDecimal coinsuranceRate, boolean deductibleApplies)
      implements ParsedCostRule {
    public CopayPlusCoinsurance {
      checkCopay(copay);
      checkRate(coinsuranceRate);
    }
  }

  /** The service is not covered. */
  record NotCovered() implements ParsedCostRule {}

  /** The grammar does not cover the cell; the reason says why. */
  record Unparsed(UnparsedReason reason) implements ParsedCostRule {
    public Unparsed {
      Objects.requireNonNull(reason, "reason must not be null");
    }
  }

  private static void checkCopay(Money copay) {
    Objects.requireNonNull(copay, "copay must not be null");
    if (copay.isNegative() || copay.amount().scale() != 2) {
      throw new IllegalArgumentException("copay must be at least 0.00 with scale 2");
    }
  }

  private static void checkRate(BigDecimal rate) {
    Objects.requireNonNull(rate, "coinsurance rate must not be null");
    if (rate.scale() != 4 || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
      throw new IllegalArgumentException(
          "coinsurance rate must be from 0.0000 to 1.0000 with scale 4");
    }
  }
}
