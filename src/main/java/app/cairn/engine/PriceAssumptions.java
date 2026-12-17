package app.cairn.engine;

import app.cairn.common.Service;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * The assumed price of each service.
 *
 * @param prices the price per service; a service that is absent has no price yet
 */
public record PriceAssumptions(Map<Service, PriceAssumption> prices) {

  /** Copies the prices into an unmodifiable map in service order. */
  public PriceAssumptions {
    Inputs.notNull(prices, "prices");
    EnumMap<Service, PriceAssumption> copy = new EnumMap<>(Service.class);
    for (Map.Entry<Service, PriceAssumption> entry : prices.entrySet()) {
      if (entry.getKey() == null) {
        throw new EngineInputException("prices must not contain a null service");
      }
      if (entry.getValue() == null) {
        throw new EngineInputException("prices must not contain a null price");
      }
      copy.put(entry.getKey(), entry.getValue());
    }
    prices = Collections.unmodifiableMap(copy);
  }

  /** Returns the number of priced services only, never the prices (TM-08). */
  @Override
  public String toString() {
    return "PriceAssumptions[services=" + prices.size() + "]";
  }
}
