package app.cairn.engine;

import app.cairn.common.Network;
import app.cairn.common.Service;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * How many times a year each service is used, and in which network.
 *
 * @param counts uses per service, each from 0 to 2,001; a service that is absent is not used
 * @param network the network the services are used in
 */
public record UsageProfile(Map<Service, Integer> counts, Network network) {

  private static final int MAX_COUNT = 2001;

  /** Copies the counts into an unmodifiable map in service order and checks every count. */
  public UsageProfile {
    Inputs.notNull(counts, "counts");
    EnumMap<Service, Integer> copy = new EnumMap<>(Service.class);
    for (Map.Entry<Service, Integer> entry : counts.entrySet()) {
      Service service = entry.getKey();
      Integer count = entry.getValue();
      if (service == null) {
        throw new EngineInputException("counts must not contain a null service");
      }
      if (count == null) {
        throw new EngineInputException("counts must not contain a null count");
      }
      if (count < 0 || count > MAX_COUNT) {
        throw new EngineInputException("counts must be between 0 and 2001");
      }
      copy.put(service, count);
    }
    counts = Collections.unmodifiableMap(copy);
    Inputs.notNull(network, "network");
  }

  /** Creates an in-network usage profile. */
  public UsageProfile(Map<Service, Integer> counts) {
    this(counts, Network.IN_NETWORK);
  }

  /** Returns the number of services and the network only, never the counts (TM-08). */
  @Override
  public String toString() {
    return "UsageProfile[services=" + counts.size() + ", network=" + network.code() + "]";
  }
}
