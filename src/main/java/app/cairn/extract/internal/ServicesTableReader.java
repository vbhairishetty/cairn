package app.cairn.extract.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Reads the SBC services table of one page from its text runs and drawn shapes (T-028b). Pure logic
 * that runs inside the extraction child on untrusted PDFs: it never logs, never throws (any failure
 * is an empty result, so the page keeps its line cells), and apart from sorting does linear work.
 *
 * <p>Only shapes that reach into the y-range of the runs are used. Columns: the left and right
 * edges of shapes at least {@code minShapeHeight} tall merge into boundary clusters; a cluster with
 * at least {@code minEdgeCount} edges is a boundary at its middle. Five or six columns are
 * accepted: medical event, service, two or three networks, limitations. Cells: the top and bottom
 * edges of shapes that cover a column from its left to its right boundary (within {@code
 * spanTolerance}) merge within {@code edgeMerge}; a gap between edges taller than {@code
 * minCellHeight} is a cell. Rows follow the service column (column 1): a title row, an optional
 * continuation row, then one row per service cell.
 */
final class ServicesTableReader {

  /** Most service rows a page may hold. */
  static final int MAX_SERVICE_ROWS = 60;

  private static final int SERVICE = 1;
  private static final String TITLE = "servicesyoumayneed";

  private ServicesTableReader() {}

  /**
   * The table's non-empty cells, rows in order and columns in order within a row, or empty when the
   * page does not hold a table this reader trusts. Never throws.
   *
   * @param runs the runs of the page's services lines
   * @param shapes every shape of the page
   */
  static Optional<List<TableCell>> read(List<TextRun> runs, List<PageShape> shapes, Tuning tuning) {
    return readTable(runs, shapes, tuning).map(Table::cells);
  }

  /** The cells and the runs outside the table box, so the caller can emit those as lines. */
  record Table(List<TableCell> cells, List<TextRun> outside) {
    Table {
      cells = List.copyOf(cells);
      outside = List.copyOf(outside);
    }
  }

  /** As {@link #read}, with the runs outside the table box. Never throws. */
  static Optional<Table> readTable(List<TextRun> runs, List<PageShape> shapes, Tuning tuning) {
    try {
      Reading reading = new Reading(runs, shapes, tuning);
      List<TableCell> cells = reading.cells();
      return cells == null ? Optional.empty() : Optional.of(new Table(cells, reading.outside));
    } catch (RuntimeException | StackOverflowError e) {
      return Optional.empty();
    }
  }

  /** One cell found from the shapes, with the runs that fall in it. */
  private static final class Cell {
    private final int col;
    private final double top;
    private final double bottom;
    private final List<TextRun> runs = new ArrayList<>();
    private boolean straddled;
    private boolean straddledOutOfNetworks;
    private String text;

    Cell(int col, double top, double bottom) {
      this.col = col;
      this.top = top;
      this.bottom = bottom;
    }

    double middle() {
      return (top + bottom) / 2;
    }

    double overlap(Cell other) {
      return Math.min(bottom, other.bottom) - Math.max(top, other.top);
    }

    String text() {
      if (text == null) {
        List<TextRun> ordered = new ArrayList<>(runs);
        ordered.sort(Comparator.comparingInt(TextRun::line).thenComparingDouble(TextRun::x0));
        StringBuilder joined = new StringBuilder();
        for (TextRun run : ordered) {
          joined.append(run.text()).append(' ');
        }
        text = TextExtractorMain.clean(joined.toString());
      }
      return text;
    }
  }

  /** The state of reading one page; each step returns null where the page falls back. */
  private static final class Reading {
    private final List<TextRun> runs;
    private final List<PageShape> shapes;
    private final Tuning tuning;
    private final List<TextRun> outside = new ArrayList<>();

    Reading(List<TextRun> runs, List<PageShape> shapes, Tuning tuning) {
      this.runs = runs;
      this.shapes = shapes;
      this.tuning = tuning;
    }

    List<TableCell> cells() {
      if (runs.isEmpty()) {
        return null;
      }
      List<PageShape> region = region();
      double[] bounds = boundaries(region);
      if (bounds.length != 6 && bounds.length != 7) {
        return null;
      }
      int columns = bounds.length - 1;
      List<List<Cell>> byColumn = new ArrayList<>(columns);
      for (int c = 0; c < columns; c++) {
        byColumn.add(columnCells(region, c, bounds[c], bounds[c + 1]));
      }
      if (!assignRuns(bounds, byColumn)) {
        return null;
      }
      return rows(byColumn, columns);
    }

    // Shapes that reach into the y-range from the top of the highest run to the bottom of the
    // lowest. Reaching in, not a middle inside, so a heading's rectangle drawn just above its text
    // counts (T-028b criterion 8).
    private List<PageShape> region() {
      double top = Double.MAX_VALUE;
      double bottom = -Double.MAX_VALUE;
      for (TextRun run : runs) {
        top = Math.min(top, run.y0());
        bottom = Math.max(bottom, run.y1());
      }
      List<PageShape> region = new ArrayList<>();
      for (PageShape shape : shapes) {
        if (shape.y1() >= top && shape.y0() <= bottom) {
          region.add(shape);
        }
      }
      return region;
    }

    private double[] boundaries(List<PageShape> region) {
      double[] edges = new double[region.size() * 2];
      int count = 0;
      for (PageShape shape : region) {
        if (shape.y1() - shape.y0() >= tuning.minShapeHeight()) {
          edges[count++] = shape.x0();
          edges[count++] = shape.x1();
        }
      }
      Arrays.sort(edges, 0, count);
      double[] bounds = new double[8];
      int found = 0;
      int start = 0;
      for (int i = 1; i <= count; i++) {
        if (i == count || edges[i] - edges[i - 1] > tuning.boundaryMerge()) {
          if (i - start >= tuning.minEdgeCount()) {
            if (found == bounds.length) {
              // More boundaries than any accepted table has.
              return new double[0];
            }
            bounds[found++] = (edges[start] + edges[i - 1]) / 2;
          }
          start = i;
        }
      }
      return Arrays.copyOf(bounds, found);
    }

    // Cells of one column, top to bottom.
    private List<Cell> columnCells(List<PageShape> region, int col, double left, double right) {
      double[] edges = new double[region.size() * 2];
      int count = 0;
      for (PageShape shape : region) {
        if (shape.x0() <= left + tuning.spanTolerance()
            && shape.x1() >= right - tuning.spanTolerance()) {
          edges[count++] = shape.y0();
          edges[count++] = shape.y1();
        }
      }
      Arrays.sort(edges, 0, count);
      List<Cell> cells = new ArrayList<>();
      // Edges within edgeMerge of each other are one edge, from its first value to its last.
      double previousEnd = Double.NaN;
      int start = 0;
      for (int i = 1; i <= count; i++) {
        if (i == count || edges[i] - edges[i - 1] > tuning.edgeMerge()) {
          if (!Double.isNaN(previousEnd) && edges[start] - previousEnd > tuning.minCellHeight()) {
            cells.add(new Cell(col, previousEnd, edges[start]));
          }
          previousEnd = edges[i - 1];
          start = i;
        }
      }
      return cells;
    }

    // Each run goes to the cell, in the column holding its x0, that holds its vertical middle. A
    // run in the table box but in no cell, or straddling its column or cell, fails the page; a run
    // outside the box is kept for the caller.
    private boolean assignRuns(double[] bounds, List<List<Cell>> byColumn) {
      double top = Double.MAX_VALUE;
      double bottom = -Double.MAX_VALUE;
      for (List<Cell> column : byColumn) {
        for (Cell cell : column) {
          top = Math.min(top, cell.top);
          bottom = Math.max(bottom, cell.bottom);
        }
      }
      for (TextRun run : runs) {
        double middle = (run.y0() + run.y1()) / 2;
        if (run.x0() < bounds[0]
            || run.x0() >= bounds[bounds.length - 1]
            || middle < top
            || middle > bottom) {
          outside.add(run);
          continue;
        }
        int col = column(bounds, run.x0());
        Cell cell = containing(byColumn.get(col), middle);
        if (cell == null) {
          return false;
        }
        // Checked once the title row is known: only a title-row heading inside the network
        // columns may straddle.
        if (straddles(run, cell, bounds[col], bounds[col + 1])) {
          cell.straddled = true;
          cell.straddledOutOfNetworks |= !withinNetworks(run, bounds);
        }
        cell.runs.add(run);
      }
      return true;
    }

    // A run that reaches across a boundary of its column, or past the top or bottom of its cell,
    // cannot be placed without guessing (T-028b S1).
    private boolean straddles(TextRun run, Cell cell, double left, double right) {
      return run.x0() < left - tuning.spanTolerance()
          || run.x1() > right + tuning.spanTolerance()
          || run.y0() < cell.top - tuning.edgeMerge()
          || run.y1() > cell.bottom + tuning.edgeMerge();
    }

    // Within the network columns: from the left boundary of the first (column 2) to the right
    // boundary of the last (the left boundary of limitations), within the span tolerance.
    private boolean withinNetworks(TextRun run, double[] bounds) {
      return run.x0() >= bounds[2] - tuning.spanTolerance()
          && run.x1() <= bounds[bounds.length - 2] + tuning.spanTolerance();
    }

    private static int column(double[] bounds, double x) {
      int col = 0;
      while (col < bounds.length - 2 && x >= bounds[col + 1]) {
        col++;
      }
      return col;
    }

    // Binary search over cells sorted top to bottom, which do not overlap.
    private static Cell containing(List<Cell> cells, double y) {
      int low = 0;
      int high = cells.size() - 1;
      while (low <= high) {
        int mid = (low + high) >>> 1;
        Cell cell = cells.get(mid);
        if (y < cell.top) {
          high = mid - 1;
        } else if (y > cell.bottom) {
          low = mid + 1;
        } else {
          return cell;
        }
      }
      return null;
    }

    private List<TableCell> rows(List<List<Cell>> byColumn, int columns) {
      List<Cell> services = byColumn.get(SERVICE);
      if (services.isEmpty()
          || !TITLE.equals(SectionLocator.normalize(services.getFirst().text()))) {
        return null;
      }
      Cell title = services.getFirst();
      for (List<Cell> column : byColumn) {
        for (Cell cell : column) {
          boolean inTitle = cell.middle() >= title.top && cell.middle() <= title.bottom;
          if (cell.straddled && (!inTitle || cell.straddledOutOfNetworks)) {
            return null;
          }
        }
      }
      boolean continuation = services.size() > 1 && services.get(1).text().isEmpty();
      int firstService = continuation ? 2 : 1;
      if (services.size() - firstService > MAX_SERVICE_ROWS) {
        return null;
      }
      for (int i = firstService; i < services.size(); i++) {
        if (services.get(i).text().isEmpty()) {
          return null;
        }
      }
      List<List<Cell>> rows = new ArrayList<>(services.size());
      for (Cell service : services) {
        rows.add(new ArrayList<>(List.of(service)));
      }
      for (int c = 0; c < columns; c++) {
        if (c == SERVICE) {
          continue;
        }
        boolean network = c >= 2 && c < columns - 1;
        for (Cell cell : byColumn.get(c)) {
          if (cell.text().isEmpty()) {
            continue;
          }
          int row = rowOf(cell, services, continuation, network);
          if (row < 0) {
            return null;
          }
          rows.get(row).add(cell);
        }
      }
      return emit(rows, columns);
    }

    // The row a text cell of another column joins, or -1 when it fails the page.
    private int rowOf(Cell cell, List<Cell> services, boolean continuation, boolean network) {
      // Rows (title, continuation and service rows alike) the cell overlaps by more than a sliver;
      // a network cell over more than one fails the page before any other rule.
      int first = -1;
      int spanned = 0;
      int best = -1;
      double bestOverlap = 0;
      for (int i = 0; i < services.size(); i++) {
        double overlap = cell.overlap(services.get(i));
        if (overlap > tuning.minCellHeight()) {
          spanned++;
          if (first < 0) {
            first = i;
          }
        }
        // Strictly greater, so a tie goes to the upper row.
        if (overlap > bestOverlap) {
          bestOverlap = overlap;
          best = i;
        }
      }
      if (network && spanned > 1) {
        return -1;
      }
      Cell title = services.getFirst();
      if (cell.middle() >= title.top && cell.middle() <= title.bottom) {
        return 0;
      }
      // A cell reaching into the continuation row by no more than a sliver is not in it.
      if (continuation && cell.overlap(services.get(1)) > tuning.minCellHeight()) {
        return 1;
      }
      return spanned > 1 ? first : best;
    }

    // In the title row the cells of one column join top to bottom; elsewhere two cells in one
    // (row, col) fail the page.
    private static List<TableCell> emit(List<List<Cell>> rows, int columns) {
      List<TableCell> out = new ArrayList<>();
      for (int r = 0; r < rows.size(); r++) {
        List<List<Cell>> byCol = new ArrayList<>(columns);
        for (int c = 0; c < columns; c++) {
          byCol.add(new ArrayList<>());
        }
        for (Cell cell : rows.get(r)) {
          if (!cell.text().isEmpty()) {
            byCol.get(cell.col).add(cell);
          }
        }
        for (int c = 0; c < columns; c++) {
          List<Cell> here = byCol.get(c);
          if (here.isEmpty()) {
            continue;
          }
          if (here.size() > 1 && r > 0) {
            return null;
          }
          here.sort(Comparator.comparingDouble(cell -> cell.top));
          TableCell cell = tableCell(r, c, here);
          if (cell.text().codePointCount(0, cell.text().length())
              > CellValidator.MAX_TEXT_CHARACTERS) {
            return null;
          }
          out.add(cell);
        }
      }
      return out;
    }

    private static TableCell tableCell(int row, int col, List<Cell> cells) {
      StringBuilder joined = new StringBuilder();
      double x0 = Double.MAX_VALUE;
      double y0 = Double.MAX_VALUE;
      double x1 = -Double.MAX_VALUE;
      double y1 = -Double.MAX_VALUE;
      for (Cell cell : cells) {
        joined.append(cell.text()).append(' ');
        for (TextRun run : cell.runs) {
          x0 = Math.min(x0, run.x0());
          y0 = Math.min(y0, run.y0());
          x1 = Math.max(x1, run.x1());
          y1 = Math.max(y1, run.y1());
        }
      }
      return new TableCell(
          row, col, TextExtractorMain.clean(joined.toString()), new Bbox(x0, y0, x1, y1));
    }
  }
}
