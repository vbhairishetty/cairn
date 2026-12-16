package app.cairn.validate;

import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Network;

/**
 * One limit of a plan, keyed by kind, tier and network.
 *
 * @param kind the kind of limit
 * @param tier individual or family
 * @param network the network it applies to
 * @param limit the amount, or no limit
 */
public record LimitEntry(LimitKind kind, LimitTier tier, Network network, PlanLimit limit) {

  /** Checks that every part is present. */
  public LimitEntry {
    Checks.notNull(kind, "kind");
    Checks.notNull(tier, "tier");
    Checks.notNull(network, "network");
    Checks.notNull(limit, "limit");
  }

  /** Returns the codes and the limit's kind only, never the amount (TM-08). */
  @Override
  public String toString() {
    return "LimitEntry[kind="
        + kind.code()
        + ", tier="
        + tier.code()
        + ", network="
        + network.code()
        + ", limit="
        + limit.getClass().getSimpleName()
        + "]";
  }
}
