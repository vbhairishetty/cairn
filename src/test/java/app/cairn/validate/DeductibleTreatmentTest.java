package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.CELL;
import static app.cairn.validate.PlanFixtures.CELL_2;
import static app.cairn.validate.PlanFixtures.PREMIUM_ENTERED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.SourceRef;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class DeductibleTreatmentTest {

  private static final String EXEMPT_SOURCE =
      "source must be a document cell or a user entry when copaysExemptFromDeductible is true";

  @Test
  void noneIsNotExemptAndLabeledAsACairnDefault() {
    assertThat(DeductibleTreatment.NONE.copaysExemptFromDeductible()).isFalse();
    assertThat(DeductibleTreatment.NONE.source())
        .isEqualTo(
            new SourceRef.Assumption(
                "no copay exemption found in the plan document", "Cairn default"));
  }

  @Test
  void exemptionMayComeFromADocumentCell() {
    DeductibleTreatment treatment = new DeductibleTreatment(true, CELL);

    assertThat(treatment.copaysExemptFromDeductible()).isTrue();
    assertThat(treatment.source()).isEqualTo(CELL);
  }

  @Test
  void exemptionMayComeFromAUserEntry() {
    DeductibleTreatment treatment = new DeductibleTreatment(true, PREMIUM_ENTERED);

    assertThat(treatment.source()).isEqualTo(PREMIUM_ENTERED);
  }

  @ParameterizedTest
  @MethodSource("anySource")
  void noExemptionAcceptsAnySource(SourceRef source) {
    DeductibleTreatment treatment = new DeductibleTreatment(false, source);

    assertThat(treatment.copaysExemptFromDeductible()).isFalse();
  }

  @ParameterizedTest
  @MethodSource("assumedOrComputed")
  void exemptionRejectsAnAssumedOrComputedSource(SourceRef source) {
    assertThatThrownBy(() -> new DeductibleTreatment(true, source))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(EXEMPT_SOURCE);
  }

  @Test
  void rejectsNullSource() {
    assertThatThrownBy(() -> new DeductibleTreatment(false, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("source must not be null");
  }

  static Stream<SourceRef> assumedOrComputed() {
    return Stream.of(
        new SourceRef.Assumption("copays assumed exempt", "Cairn default"),
        new SourceRef.Computed(List.of(CELL, CELL_2)));
  }

  static Stream<SourceRef> anySource() {
    return Stream.concat(Stream.of(CELL, PREMIUM_ENTERED), assumedOrComputed());
  }
}
