package app.cairn.extract.internal;

import app.cairn.extract.CellSection;

/**
 * One cell as an extractor found it. Not validated here: the handler checks every cell before the
 * transaction, so a bad cell from any extractor fails the attempt instead of being stored.
 *
 * @param row zero-based row index within the section on the page
 * @param col zero-based column index within the row
 * @param text the cell text exactly as the PDF printed it; document text, never logged
 * @param bbox where the cell sits, or null when the extractor does not know
 */
record ExtractedCell(int page, CellSection section, int row, int col, String text, Bbox bbox) {}
