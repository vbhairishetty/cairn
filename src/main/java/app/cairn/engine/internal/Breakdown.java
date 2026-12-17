package app.cairn.engine.internal;

import app.cairn.common.Money;
import app.cairn.common.Service;
import app.cairn.engine.EstimateLine;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The result of running events through a plan, without premiums or the HSA credit.
 *
 * @param counted cost sharing that counts toward an out-of-pocket maximum
 * @param notCounted not-covered and excluded amounts
 * @param lines one line per covered event that had a rule, in event order, unmodifiable
 * @param excluded one line per excluded event, in event order, unmodifiable
 * @param noRule services without a rule, in service order, unmodifiable
 */
public record Breakdown(
    Money counted,
    Money notCounted,
    List<EstimateLine> lines,
    List<ExcludedLine> excluded,
    Set<Service> noRule) {

  /** Copies the collections into unmodifiable ones. */
  public Breakdown {
    lines = List.copyOf(lines);
    excluded = List.copyOf(excluded);
    EnumSet<Service> copy = EnumSet.noneOf(Service.class);
    copy.addAll(noRule);
    noRule = Collections.unmodifiableSet(copy);
  }

  /**
   * Returns the number of services without a rule only, never amounts or line counts, which equal
   * the usage or claim counts (TM-08).
   */
  @Override
  public String toString() {
    return "Breakdown[noRule=" + noRule.size() + "]";
  }
}
