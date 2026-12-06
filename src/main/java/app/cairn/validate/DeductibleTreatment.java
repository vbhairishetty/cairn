package app.cairn.validate;

import app.cairn.common.SourceRef;

/**
 * Whether the plan says copays are exempt from the deductible (design section 6). When true, a
 * "copay plus coinsurance" service charges the copay first and applies the deductible to the rest.
 *
 * @param copaysExemptFromDeductible whether copays are exempt from the deductible
 * @param source where the fact came from; a document cell or a user entry when the fact is true
 */
public record DeductibleTreatment(boolean copaysExemptFromDeductible, SourceRef source) {

  /**
   * No exemption: {@code false}, with {@code SourceRef.Assumption("no copay exemption found in the
   * plan document", "Cairn default")}.
   */
  public static final DeductibleTreatment NONE =
      new DeductibleTreatment(
          false,
          new SourceRef.Assumption(
              "no copay exemption found in the plan document", "Cairn default"));

  /** Checks that the source is present, and that an exemption is read or entered, not assumed. */
  public DeductibleTreatment {
    Checks.notNull(source, "source");
    if (copaysExemptFromDeductible
        && !(source instanceof SourceRef.DocumentCell || source instanceof SourceRef.UserEntered)) {
      throw new ValidationException(
          "source must be a document cell or a user entry when copaysExemptFromDeductible is true");
    }
  }

  /** Returns the flag and the source kind only, never the source's label, field or time (TM-08). */
  @Override
  public String toString() {
    return "DeductibleTreatment[copaysExemptFromDeductible="
        + copaysExemptFromDeductible
        + ", source="
        + source.getClass().getSimpleName()
        + "]";
  }
}
