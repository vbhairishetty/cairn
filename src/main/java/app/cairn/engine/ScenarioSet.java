package app.cairn.engine;

/**
 * The four results for one plan: the low, expected and high estimates and the worst case. toString
 * prints variant names only.
 *
 * @param low the estimate for the low scenario
 * @param expected the estimate for the expected scenario
 * @param high the estimate for the high scenario
 * @param worst the not-simulated worst case
 */
public record ScenarioSet(
    EstimateResult low, EstimateResult expected, EstimateResult high, WorstCase worst) {

  /** Checks that every result is present. */
  public ScenarioSet {
    Inputs.notNull(low, "low");
    Inputs.notNull(expected, "expected");
    Inputs.notNull(high, "high");
    Inputs.notNull(worst, "worst");
  }

  /** Returns the variant names only, never amounts or counts (TM-08). */
  @Override
  public String toString() {
    return "ScenarioSet[low="
        + low.getClass().getSimpleName()
        + ", expected="
        + expected.getClass().getSimpleName()
        + ", high="
        + high.getClass().getSimpleName()
        + ", worst="
        + worst.getClass().getSimpleName()
        + "]";
  }
}
