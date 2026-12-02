package app.cairn.extract.internal;

import java.util.Locale;

/** The SBC section a cell was found in, stored as {@code raw_cell.section}. */
enum CellSection {
  HEADER,
  IMPORTANT_QUESTIONS,
  SERVICES,
  EXCLUDED_SERVICES,
  COVERAGE_EXAMPLES,
  OTHER;

  /** Returns the value stored in the database. */
  String code() {
    return name().toLowerCase(Locale.ROOT);
  }
}
