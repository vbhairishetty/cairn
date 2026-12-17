package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks an extracted cell set against the rules of {@code extract.raw_cell} before anything is
 * written, so a bad set fails the attempt and the previous set stays. Pure logic.
 */
final class CellValidator {

  // Same limits as the raw_cell checks; 50 is the upload page limit.
  static final int MAX_PAGE = 50;
  static final int MAX_ROW = 9_999;
  static final int MAX_COL = 99;
  static final int MAX_TEXT_CHARACTERS = 2_000;
  // The line cap of the isolated extractor (T-019).
  static final int MAX_CELLS = 20_000;

  private CellValidator() {}

  /** Throws {@link InvalidCellsException} naming the first rule the cells break. */
  static void requireValid(List<ExtractedCell> cells) {
    if (cells.isEmpty()) {
      throw new InvalidCellsException(CellRule.NO_CELLS);
    }
    if (cells.size() > MAX_CELLS) {
      throw new InvalidCellsException(CellRule.TOO_MANY_CELLS);
    }
    Set<Position> seen = new HashSet<>();
    for (ExtractedCell cell : cells) {
      check(cell);
      if (!seen.add(new Position(cell.page(), cell.section(), cell.row(), cell.col()))) {
        throw new InvalidCellsException(CellRule.DUPLICATE_POSITION);
      }
    }
  }

  private static void check(ExtractedCell cell) {
    if (cell == null) {
      throw new InvalidCellsException(CellRule.NULL_CELL);
    }
    if (cell.page() < 1 || cell.page() > MAX_PAGE) {
      throw new InvalidCellsException(CellRule.PAGE_OUT_OF_RANGE);
    }
    if (cell.row() < 0 || cell.row() > MAX_ROW) {
      throw new InvalidCellsException(CellRule.ROW_OUT_OF_RANGE);
    }
    if (cell.col() < 0 || cell.col() > MAX_COL) {
      throw new InvalidCellsException(CellRule.COL_OUT_OF_RANGE);
    }
    if (cell.section() == null) {
      throw new InvalidCellsException(CellRule.NO_SECTION);
    }
    checkText(cell.text());
    Bbox box = cell.bbox();
    if (box != null
        && !(Double.isFinite(box.x0())
            && Double.isFinite(box.y0())
            && Double.isFinite(box.x1())
            && Double.isFinite(box.y1()))) {
      throw new InvalidCellsException(CellRule.BBOX_NOT_FINITE);
    }
  }

  // Postgres text cannot hold U+0000, and an unpaired surrogate is not valid UTF-8.
  private static void checkText(String text) {
    if (text == null || text.isEmpty()) {
      throw new InvalidCellsException(CellRule.NO_TEXT);
    }
    int characters = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\u0000') {
        throw new InvalidCellsException(CellRule.NUL_CHARACTER);
      }
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
          throw new InvalidCellsException(CellRule.UNPAIRED_SURROGATE);
        }
        i++;
      } else if (Character.isLowSurrogate(c)) {
        throw new InvalidCellsException(CellRule.UNPAIRED_SURROGATE);
      }
      characters++;
    }
    if (characters > MAX_TEXT_CHARACTERS) {
      throw new InvalidCellsException(CellRule.TEXT_TOO_LONG);
    }
  }

  private record Position(int page, CellSection section, int row, int col) {}
}
