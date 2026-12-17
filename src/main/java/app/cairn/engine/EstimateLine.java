package app.cairn.engine;

import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;

/**
 * What one event cost. {@code deductible + copay + coinsurance = share}; a not-covered event has
 * {@code notCovered = price} and a share of zero.
 *
 * @param service the service priced
 * @param network the network priced
 * @param price the price of the event
 * @param deductible the part paid toward the deductible
 * @param copay the copay part
 * @param coinsurance the coinsurance part, rounded half up to cents
 * @param notCovered the price of a not-covered event, outside the maximum
 * @param share what counts toward the out-of-pocket maximum
 * @param capped whether the out-of-pocket maximum reduced the share
 * @param ruleSource where the rule came from, or the labeled assumption used instead
 * @param priceSource where the price came from
 */
public record EstimateLine(
    Service service,
    Network network,
    Money price,
    Money deductible,
    Money copay,
    Money coinsurance,
    Money notCovered,
    Money share,
    boolean capped,
    SourceRef ruleSource,
    SourceRef priceSource) {

  /** Returns the codes and the capped flag only, never amounts (TM-08). */
  @Override
  public String toString() {
    return "EstimateLine[service="
        + service.code()
        + ", network="
        + network.code()
        + ", capped="
        + capped
        + "]";
  }
}
