package app.cairn.extract.internal;

/** The checks every extracted cell set must pass before it is stored. */
enum CellRule {
  NO_CELLS,
  TOO_MANY_CELLS,
  NULL_CELL,
  PAGE_OUT_OF_RANGE,
  ROW_OUT_OF_RANGE,
  COL_OUT_OF_RANGE,
  NO_SECTION,
  NO_TEXT,
  TEXT_TOO_LONG,
  NUL_CHARACTER,
  UNPAIRED_SURROGATE,
  BBOX_NOT_FINITE,
  DUPLICATE_POSITION
}
