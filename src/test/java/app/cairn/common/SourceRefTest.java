package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SourceRefTest {

  private static final UUID CELL_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final Instant ENTERED_AT = Instant.parse("2026-11-01T12:00:00Z");

  @Test
  void sourceRefIsSealedWithExactlyFourRecordKinds() {
    Class<?>[] permitted = SourceRef.class.getPermittedSubclasses();

    assertThat(SourceRef.class.isSealed()).isTrue();
    assertThat(permitted)
        .containsExactlyInAnyOrder(
            SourceRef.DocumentCell.class,
            SourceRef.UserEntered.class,
            SourceRef.Assumption.class,
            SourceRef.Computed.class);
    assertThat(Arrays.stream(permitted).allMatch(Class::isRecord)).isTrue();
  }

  @Test
  void documentCellKeepsTheRawCellId() {
    SourceRef.DocumentCell cell = new SourceRef.DocumentCell(CELL_ID);

    assertThat(cell.rawCellId()).isEqualTo(CELL_ID);
  }

  @Test
  void documentCellRejectsNullId() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.DocumentCell(null))
        .withMessageContaining("rawCellId");
  }

  @Test
  void userEnteredKeepsTheFieldAndTime() {
    SourceRef.UserEntered entered = new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT);

    assertThat(entered.field()).isEqualTo("premium_per_paycheck");
    assertThat(entered.enteredAt()).isEqualTo(ENTERED_AT);
  }

  @Test
  void userEnteredRejectsNullField() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.UserEntered(null, ENTERED_AT))
        .withMessageContaining("field");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\t\n"})
  void userEnteredRejectsBlankField(String field) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new SourceRef.UserEntered(field, ENTERED_AT))
        .withMessageContaining("field");
  }

  @Test
  void userEnteredRejectsNullTime() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.UserEntered("premium_per_paycheck", null))
        .withMessageContaining("enteredAt");
  }

  @Test
  void assumptionKeepsTheLabelAndSource() {
    SourceRef.Assumption assumption =
        new SourceRef.Assumption("Primary care visit price", "seed price list");

    assertThat(assumption.label()).isEqualTo("Primary care visit price");
    assertThat(assumption.source()).isEqualTo("seed price list");
  }

  @Test
  void assumptionRejectsNullLabel() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.Assumption(null, "seed price list"))
        .withMessageContaining("label");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void assumptionRejectsBlankLabel(String label) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new SourceRef.Assumption(label, "seed price list"))
        .withMessageContaining("label");
  }

  @Test
  void assumptionRejectsNullSource() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.Assumption("Primary care visit price", null))
        .withMessageContaining("source");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void assumptionRejectsBlankSource(String source) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new SourceRef.Assumption("Primary care visit price", source))
        .withMessageContaining("source");
  }

  @Test
  void computedKeepsItsPartsInOrder() {
    SourceRef cell = new SourceRef.DocumentCell(CELL_ID);
    SourceRef entered = new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT);

    SourceRef.Computed computed = new SourceRef.Computed(List.of(cell, entered));

    assertThat(computed.parts()).containsExactly(cell, entered);
  }

  @Test
  void computedCopiesItsParts() {
    List<SourceRef> parts = new ArrayList<>();
    parts.add(new SourceRef.DocumentCell(CELL_ID));
    SourceRef.Computed computed = new SourceRef.Computed(parts);

    parts.add(new SourceRef.Assumption("Primary care visit price", "seed price list"));

    assertThat(computed.parts()).hasSize(1);
  }

  @Test
  void computedPartsAreUnmodifiable() {
    SourceRef.Computed computed =
        new SourceRef.Computed(List.of(new SourceRef.DocumentCell(CELL_ID)));
    List<SourceRef> parts = computed.parts();
    SourceRef extra = new SourceRef.DocumentCell(CELL_ID);

    assertThatThrownBy(() -> parts.add(extra)).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void computedCanNestAnotherComputed() {
    SourceRef inner = new SourceRef.Computed(List.of(new SourceRef.DocumentCell(CELL_ID)));

    SourceRef.Computed outer = new SourceRef.Computed(List.of(inner));

    assertThat(outer.parts()).containsExactly(inner);
  }

  @Test
  void computedRejectsNullParts() {
    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.Computed(null))
        .withMessageContaining("parts");
  }

  @Test
  void computedRejectsEmptyParts() {
    List<SourceRef> empty = List.of();

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new SourceRef.Computed(empty))
        .withMessageContaining("parts");
  }

  @Test
  void computedRejectsANullPart() {
    List<SourceRef> parts = new ArrayList<>();
    parts.add(null);

    assertThatNullPointerException()
        .isThrownBy(() -> new SourceRef.Computed(parts))
        .withMessageContaining("parts");
  }

  @Test
  void recordsWithEqualComponentsAreEqual() {
    SourceRef a = new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT);
    SourceRef b = new SourceRef.UserEntered("premium_per_paycheck", ENTERED_AT);

    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
  }
}
