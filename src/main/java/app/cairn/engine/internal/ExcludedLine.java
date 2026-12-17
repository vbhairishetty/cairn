package app.cairn.engine.internal;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;

/**
 * The breakdown line of an {@link CostEvent.Excluded} event.
 *
 * @param price the excluded amount
 * @param priceSource where the amount came from
 */
public record ExcludedLine(Money price, SourceRef priceSource) {

  /** Returns the kind only, never the price (TM-08). */
  @Override
  public String toString() {
    return "ExcludedLine[]";
  }
}
