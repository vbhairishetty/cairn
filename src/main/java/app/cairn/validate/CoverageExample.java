package app.cairn.validate;

import app.cairn.common.CoverageScenario;
import app.cairn.common.Money;
import app.cairn.common.SourceRef;

/**
 * The amounts an SBC prints for one coverage example, each from 0.00 to 9,999,999.99.
 *
 * @param scenario which coverage example
 * @param totalExampleCost the printed total example cost
 * @param deductible the printed "Deductibles" amount
 * @param copays the printed "Copayments" amount
 * @param coinsurance the printed "Coinsurance" amount
 * @param notCovered the printed "Limits or exclusions" amount
 * @param total the printed total the patient would pay
 * @param source one {@code SourceRef.Computed} over the printed cells
 */
public record CoverageExample(
    CoverageScenario scenario,
    Money totalExampleCost,
    Money deductible,
    Money copays,
    Money coinsurance,
    Money notCovered,
    Money total,
    SourceRef source) {

  /** Checks that every part is present and every amount is within bounds. */
  public CoverageExample {
    Checks.notNull(scenario, "scenario");
    Checks.amount(totalExampleCost, "totalExampleCost");
    Checks.amount(deductible, "deductible");
    Checks.amount(copays, "copays");
    Checks.amount(coinsurance, "coinsurance");
    Checks.amount(notCovered, "notCovered");
    Checks.amount(total, "total");
    Checks.notNull(source, "source");
  }

  /** Returns the scenario code only, never the amounts (TM-08). */
  @Override
  public String toString() {
    return "CoverageExample[scenario=" + scenario.code() + "]";
  }
}
