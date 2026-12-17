package app.cairn.engine;

/** A simulated usage scenario of design section 6. */
public enum Scenario {
  /** Half of each expected count, rounded down. */
  LOW,
  /** The expected usage profile itself. */
  EXPECTED,
  /** Twice each expected count, plus one emergency room visit. */
  HIGH
}
