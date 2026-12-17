package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.extract.CellSection;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Criterion 9: each storage rule, and the limits that are still allowed. */
class CellValidatorTest {

  private static final Bbox BOX = new Bbox(1, 2, 3, 4);

  static Stream<Arguments> invalidSets() {
    return Stream.of(
        invalid("empty list", List.of(), CellRule.NO_CELLS),
        invalid("page 0", List.of(cell(0, 0, 0)), CellRule.PAGE_OUT_OF_RANGE),
        invalid("page 51", List.of(cell(51, 0, 0)), CellRule.PAGE_OUT_OF_RANGE),
        invalid("row -1", List.of(cell(1, -1, 0)), CellRule.ROW_OUT_OF_RANGE),
        invalid("row 10000", List.of(cell(1, 10_000, 0)), CellRule.ROW_OUT_OF_RANGE),
        invalid("col -1", List.of(cell(1, 0, -1)), CellRule.COL_OUT_OF_RANGE),
        invalid("col 100", List.of(cell(1, 0, 100)), CellRule.COL_OUT_OF_RANGE),
        invalid("no section", List.of(withSection(null)), CellRule.NO_SECTION),
        invalid("null text", List.of(withText(null)), CellRule.NO_TEXT),
        invalid("empty text", List.of(withText("")), CellRule.NO_TEXT),
        invalid("2,001 characters", List.of(withText("x".repeat(2001))), CellRule.TEXT_TOO_LONG),
        invalid(
            "2,001 characters, some outside the BMP",
            List.of(withText("😀".repeat(1000) + "x".repeat(1001))),
            CellRule.TEXT_TOO_LONG),
        invalid("U+0000", List.of(withText("FAKE\u0000TEXT")), CellRule.NUL_CHARACTER),
        invalid(
            "unpaired high surrogate",
            List.of(withText("FAKE\uD83DTEXT")),
            CellRule.UNPAIRED_SURROGATE),
        invalid(
            "high surrogate at the end",
            List.of(withText("FAKE\uD83D")),
            CellRule.UNPAIRED_SURROGATE),
        invalid(
            "unpaired low surrogate", List.of(withText("\uDE00FAKE")), CellRule.UNPAIRED_SURROGATE),
        invalid(
            "bbox NaN", List.of(withBox(new Bbox(Double.NaN, 0, 1, 1))), CellRule.BBOX_NOT_FINITE),
        invalid(
            "bbox infinite y0",
            List.of(withBox(new Bbox(0, Double.POSITIVE_INFINITY, 1, 1))),
            CellRule.BBOX_NOT_FINITE),
        invalid(
            "bbox infinite x1",
            List.of(withBox(new Bbox(0, 0, Double.NEGATIVE_INFINITY, 1))),
            CellRule.BBOX_NOT_FINITE),
        invalid(
            "bbox NaN y1",
            List.of(withBox(new Bbox(0, 0, 1, Double.NaN))),
            CellRule.BBOX_NOT_FINITE),
        invalid(
            "duplicate position",
            List.of(cell(3, 4, 5), cell(3, 4, 5)),
            CellRule.DUPLICATE_POSITION));
  }

  static Stream<Arguments> validSets() {
    return Stream.of(
        Arguments.argumentSet("lowest page, row and col", List.of(cell(1, 0, 0))),
        Arguments.argumentSet("highest page, row and col", List.of(cell(50, 9_999, 99))),
        Arguments.argumentSet("2,000 characters", List.of(withText("x".repeat(2000)))),
        Arguments.argumentSet(
            "2,000 characters outside the BMP", List.of(withText("😀".repeat(2000)))),
        Arguments.argumentSet("one character", List.of(withText("x"))),
        Arguments.argumentSet("no bbox", List.of(withBox(null))),
        Arguments.argumentSet(
            "negative bbox", List.of(withBox(new Bbox(-1, -2, -3, -Double.MAX_VALUE)))),
        Arguments.argumentSet(
            "same position in two sections",
            List.of(
                new ExtractedCell(1, CellSection.HEADER, 0, 0, "FAKE", BOX),
                new ExtractedCell(1, CellSection.OTHER, 0, 0, "FAKE", BOX))),
        Arguments.argumentSet(
            "same row and col on two pages", List.of(cell(1, 0, 0), cell(2, 0, 0))));
  }

  @ParameterizedTest
  @MethodSource("invalidSets")
  void eachBrokenRuleIsNamedWithAFixedMessage(List<ExtractedCell> cells, CellRule rule) {
    assertThatThrownBy(() -> CellValidator.requireValid(cells))
        .isInstanceOfSatisfying(
            InvalidCellsException.class, e -> assertThat(e.rule()).isEqualTo(rule))
        .hasMessageNotContaining("FAKE")
        .hasMessageNotContaining("xxx");
  }

  @ParameterizedTest
  @MethodSource("validSets")
  void cellsAtTheLimitsPass(List<ExtractedCell> cells) {
    assertThatCode(() -> CellValidator.requireValid(cells)).doesNotThrowAnyException();
  }

  @Test
  void moreThanMaxCellsIsRejected() {
    List<ExtractedCell> cells = TestCells.cells("FAKE", CellValidator.MAX_CELLS + 1);

    assertThatThrownBy(() -> CellValidator.requireValid(cells))
        .isInstanceOfSatisfying(
            InvalidCellsException.class,
            e -> assertThat(e.rule()).isEqualTo(CellRule.TOO_MANY_CELLS));
  }

  @Test
  void exactlyMaxCellsPass() {
    List<ExtractedCell> cells = TestCells.cells("FAKE", CellValidator.MAX_CELLS);

    assertThatCode(() -> CellValidator.requireValid(cells)).doesNotThrowAnyException();
  }

  @Test
  void aNullCellIsRejected() {
    assertThatThrownBy(() -> CellValidator.requireValid(Arrays.asList(cell(1, 0, 0), null)))
        .isInstanceOfSatisfying(
            InvalidCellsException.class, e -> assertThat(e.rule()).isEqualTo(CellRule.NULL_CELL));
  }

  private static Arguments invalid(String name, List<ExtractedCell> cells, CellRule rule) {
    return Arguments.argumentSet(name, cells, rule);
  }

  private static ExtractedCell cell(int page, int row, int col) {
    return new ExtractedCell(page, CellSection.SERVICES, row, col, "FAKE", BOX);
  }

  private static ExtractedCell withSection(CellSection section) {
    return new ExtractedCell(1, section, 0, 0, "FAKE", BOX);
  }

  private static ExtractedCell withText(String text) {
    return new ExtractedCell(1, CellSection.SERVICES, 0, 0, text, BOX);
  }

  private static ExtractedCell withBox(Bbox box) {
    return new ExtractedCell(1, CellSection.SERVICES, 0, 0, "FAKE", box);
  }
}
