package app.cairn.extract.internal;

/**
 * Where a cell sits on its page, in PDF points. Stored as the JSON array {@code [x0,y0,x1,y1]}. The
 * handler rejects a box with a NaN or infinite component before anything is stored.
 */
record Bbox(double x0, double y0, double x1, double y1) {}
