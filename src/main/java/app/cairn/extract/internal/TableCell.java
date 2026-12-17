package app.cairn.extract.internal;

/**
 * One non-empty cell of a services table. Document text, never logged.
 *
 * @param row the row within the table; the title row is 0
 * @param col the column index; the service column is 1
 * @param bbox the union of the cell's runs
 */
record TableCell(int row, int col, String text, Bbox bbox) {}
