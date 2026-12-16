package app.cairn.extract.internal;

/**
 * The bounding box of one filled or stroked subpath, in points, in the page as displayed: the
 * origin is the top-left of the crop box and y grows downward, like {@link Bbox}. Each value is
 * clamped to the crop box and rounded to 2 decimals.
 */
record PageShape(float x0, float y0, float x1, float y1) {}
