package app.cairn.extract.internal;

/**
 * Consecutive words of one visual line with no gap wider than the run split between them, in the
 * same frame as {@link Bbox}. Document text, never logged.
 *
 * @param line the index of the visual line, the row its line cell has
 * @param text the words, cleaned like a line
 */
record TextRun(int line, String text, double x0, double y0, double x1, double y1) {}
