package app.cairn.validate;

import app.cairn.common.Network;
import app.cairn.common.Service;

/**
 * One cost rule of a plan, keyed by service and network.
 *
 * @param service the SBC service row
 * @param network the network column
 * @param rule what the plan charges
 */
public record RuleEntry(Service service, Network network, CostRule rule) {

  /** Checks that every part is present. */
  public RuleEntry {
    Checks.notNull(service, "service");
    Checks.notNull(network, "network");
    Checks.notNull(rule, "rule");
  }

  /** Returns the codes and the rule's kind only, never its amounts or rate (TM-08). */
  @Override
  public String toString() {
    return "RuleEntry[service="
        + service.code()
        + ", network="
        + network.code()
        + ", rule="
        + rule.getClass().getSimpleName()
        + "]";
  }
}
