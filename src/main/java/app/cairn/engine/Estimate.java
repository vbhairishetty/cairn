package app.cairn.engine;

import app.cairn.common.Money;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.util.List;
import java.util.Set;

/**
 * A plan's yearly cost for one usage profile, with its line-by-line breakdown (design section 6).
 *
 * @param total premiums plus counted plus not counted minus the HSA credit; may be negative
 * @param premiums the yearly premiums
 * @param premiumsSource where the premiums came from
 * @param counted cost sharing that counts toward an out-of-pocket maximum
 * @param notCounted the price of services that are not covered
 * @param hsaCredit the employer HSA contribution
 * @param hsaSource where the HSA contribution came from
 * @param lines one line per priced event, unmodifiable, in event order
 * @param noRule services used but without a rule, unmodifiable and in service order
 * @param complete whether every used service had a rule
 */
public record Estimate(
    Money total,
    Money premiums,
    SourceRef premiumsSource,
    Money counted,
    Money notCounted,
    Money hsaCredit,
    SourceRef hsaSource,
    List<EstimateLine> lines,
    Set<Service> noRule,
    boolean complete) {

  /** Copies the lines and services into unmodifiable collections. */
  public Estimate {
    lines = List.copyOf(Inputs.notNull(lines, "lines"));
    noRule = Inputs.serviceSet(noRule, "noRule");
  }

  /**
   * Returns the number of services without a rule and the flag only, never amounts or the line
   * count, which equals the usage count (TM-08).
   */
  @Override
  public String toString() {
    return "Estimate[noRule=" + noRule.size() + ", complete=" + complete + "]";
  }
}
