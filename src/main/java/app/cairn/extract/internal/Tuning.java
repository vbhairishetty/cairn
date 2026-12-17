package app.cairn.extract.internal;

/**
 * Lengths (in points) and counts the services table reader uses to find columns and cells.
 *
 * @param minShapeHeight shapes at least this tall give column boundaries
 * @param minEdgeCount a boundary needs at least this many shape edges
 * @param boundaryMerge shape edges this close together form one boundary
 * @param spanTolerance how far a cell shape may fall short of its column's boundaries
 * @param edgeMerge top and bottom edges this close together are one edge
 * @param minCellHeight a gap between edges must be taller than this to be a cell
 */
record Tuning(
    double minShapeHeight,
    int minEdgeCount,
    double boundaryMerge,
    double spanTolerance,
    double edgeMerge,
    double minCellHeight) {

  /** The values measured on the fixtures (T-028b). */
  static final Tuning DEFAULT = new Tuning(10, 3, 8, 3, 1, 3);
}
