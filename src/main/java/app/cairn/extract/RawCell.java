package app.cairn.extract;

import java.util.UUID;

/**
 * One extracted cell. {@code text} is document text and personal data: callers never log it, and
 * {@link #toString()} leaves it out.
 */
public record RawCell(UUID id, int page, CellSection section, int row, int col, String text) {

  /** Prints the id, page, section, row and column, never the text. */
  @Override
  public String toString() {
    return "RawCell[id="
        + id
        + ", page="
        + page
        + ", section="
        + section
        + ", row="
        + row
        + ", col="
        + col
        + "]";
  }
}
