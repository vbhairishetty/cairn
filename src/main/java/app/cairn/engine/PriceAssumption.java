package app.cairn.engine;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;

/**
 * The price assumed for one use of a service.
 *
 * @param price the price, from 0.00 to 99,999.99
 * @param source where the price comes from, such as a seed price or a user entry
 */
public record PriceAssumption(Money price, SourceRef source) {

  // Bounded so that 31 medical services x 2,001 uses at this price still fit Money (TM-16).
  private static final Money MAX_PRICE = Money.of("99999.99");

  /** Checks the price bounds and that the source is present. */
  public PriceAssumption {
    Inputs.notNull(price, "price");
    if (price.isNegative() || price.compareTo(MAX_PRICE) > 0) {
      throw new EngineInputException("price must be between 0.00 and 99999.99");
    }
    Inputs.notNull(source, "source");
  }

  /** Returns the source kind only, never the price (TM-08). */
  @Override
  public String toString() {
    return "PriceAssumption[source=" + source.getClass().getSimpleName() + "]";
  }
}
