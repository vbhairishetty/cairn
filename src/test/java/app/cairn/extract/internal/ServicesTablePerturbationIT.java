package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.extract.CellSection;
import app.cairn.extract.internal.ServicesTableFixtures.Placed;
import app.cairn.extract.internal.ServicesTableFixtures.ServiceRow;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * T-028b criteria 1 and 8: the steps of the child, run in this JVM on the three fixtures, still
 * give every network cell of the expectation files when the shapes alone are moved by up to 0.5
 * points, the runs alone by up to 2 points (each coordinate independently, 20 draws each), each
 * measured {@link Tuning} range is set to either end, or the run split is 5 or 7 points. A failure
 * at these bounds is reported, never fixed by lowering the jitter. Without a fixture the test skips
 * locally and fails in CI.
 */
class ServicesTablePerturbationIT {

  /** Seed of every draw; a case's display name gives the seed and its index. */
  static final long SEED = 20261216L;

  private static final int DRAWS = 20;
  private static final double SHAPE_JITTER = 0.5;
  private static final double RUN_JITTER = 2;

  /** How one case changes the inputs of the reader. */
  record Change(String name, double runSplit, Tuning tuning, double shapeJitter, double runJitter) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<Arguments> cases() {
    List<Change> changes = new ArrayList<>();
    for (int i = 0; i < DRAWS; i++) {
      changes.add(new Change("shapes jittered, draw " + i, 6, Tuning.DEFAULT, SHAPE_JITTER, 0));
    }
    for (int i = 0; i < DRAWS; i++) {
      changes.add(new Change("runs jittered, draw " + i, 6, Tuning.DEFAULT, 0, RUN_JITTER));
    }
    Tuning d = Tuning.DEFAULT;
    changes.add(tuning("boundary merge 6", withBoundaryMerge(d, 6)));
    changes.add(tuning("boundary merge 12", withBoundaryMerge(d, 12)));
    changes.add(tuning("edge count 3", withEdgeCount(d, 3)));
    changes.add(tuning("edge count 6", withEdgeCount(d, 6)));
    changes.add(tuning("span tolerance 1.5", withSpanTolerance(d, 1.5)));
    changes.add(tuning("span tolerance 4.5", withSpanTolerance(d, 4.5)));
    changes.add(new Change("run split 5", 5, d, 0, 0));
    changes.add(new Change("run split 7", 7, d, 0, 0));
    List<Arguments> cases = new ArrayList<>();
    int index = 0;
    for (String fixture : ServicesTableFixtures.NAMES) {
      for (Change change : changes) {
        cases.add(Arguments.of(fixture, change, index++));
      }
    }
    return cases.stream();
  }

  @ParameterizedTest(name = "{0}: {1} (seed " + SEED + ", case {2})")
  @MethodSource("cases")
  void theNetworkCellsHold(String fixture, Change change, int index) throws IOException {
    Path pdf = ServicesTableFixtures.pdf(fixture);
    JsonNode expected = ServicesTableFixtures.expectation(fixture);
    SplittableRandom random = new SplittableRandom(SEED + index);

    List<Placed> cells = new ArrayList<>();
    try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
      TextExtractorMain.Stripped stripped = TextExtractorMain.strip(document, change.runSplit());
      List<CellSection> sections =
          SectionLocator.locate(
                  stripped.lines().stream()
                      .map(line -> new SectionLocator.Line(line.page(), line.text()))
                      .toList())
              .sections();
      Map<Integer, List<TextRun>> runs = TextExtractorMain.servicesRuns(stripped, sections);
      for (Map.Entry<Integer, List<TextRun>> page : runs.entrySet()) {
        ShapeResult.Shapes shapes =
            (ShapeResult.Shapes) ShapeCollector.collect(document.getPage(page.getKey() - 1));
        List<TableCell> table =
            ServicesTableReader.read(
                    jitterRuns(page.getValue(), change.runJitter(), random),
                    jitterShapes(shapes.shapes(), change.shapeJitter(), random),
                    change.tuning())
                .orElseThrow(() -> new AssertionError("page " + page.getKey() + " fell back"));
        for (TableCell cell : table) {
          cells.add(new Placed(page.getKey(), cell.row(), cell.col(), cell.text()));
        }
      }
    }

    List<ServiceRow> rows = ServicesTableFixtures.table(cells).rows();
    assertThat(networkCells(rows, expected)).isEqualTo(expectedNetworkCells(expected));
  }

  // Page, in-network and out-of-network text of each row.
  private static List<List<Object>> networkCells(List<ServiceRow> rows, JsonNode expected) {
    int in = expected.get("network_columns").get("in_network").intValue();
    int out = expected.get("network_columns").get("out_of_network").intValue();
    return rows.stream()
        .map(row -> Arrays.<Object>asList(row.page(), row.cells().get(in), row.cells().get(out)))
        .toList();
  }

  private static List<List<Object>> expectedNetworkCells(JsonNode expected) {
    List<List<Object>> cells = new ArrayList<>();
    for (JsonNode row : expected.get("rows")) {
      cells.add(
          Arrays.asList(
              row.get("page").intValue(),
              row.get("in_network").stringValue(),
              row.get("out_of_network").stringValue()));
    }
    return cells;
  }

  private static List<TextRun> jitterRuns(
      List<TextRun> runs, double jitter, SplittableRandom random) {
    if (jitter == 0) {
      return runs;
    }
    return runs.stream()
        .map(run ->
            new TextRun(
                run.line(),
                run.text(),
                run.x0() + move(jitter, random),
                run.y0() + move(jitter, random),
                run.x1() + move(jitter, random),
                run.y1() + move(jitter, random)))
        .toList();
  }

  private static List<PageShape> jitterShapes(
      List<PageShape> shapes, double jitter, SplittableRandom random) {
    if (jitter == 0) {
      return shapes;
    }
    return shapes.stream()
        .map(shape ->
            new PageShape(
                (float) (shape.x0() + move(jitter, random)),
                (float) (shape.y0() + move(jitter, random)),
                (float) (shape.x1() + move(jitter, random)),
                (float) (shape.y1() + move(jitter, random))))
        .toList();
  }

  private static double move(double jitter, SplittableRandom random) {
    return random.nextDouble(-jitter, jitter);
  }

  private static Change tuning(String name, Tuning tuning) {
    return new Change(name, 6, tuning, 0, 0);
  }

  private static Tuning withBoundaryMerge(Tuning t, double value) {
    return new Tuning(
        t.minShapeHeight(),
        t.minEdgeCount(),
        value,
        t.spanTolerance(),
        t.edgeMerge(),
        t.minCellHeight());
  }

  private static Tuning withEdgeCount(Tuning t, int value) {
    return new Tuning(
        t.minShapeHeight(),
        value,
        t.boundaryMerge(),
        t.spanTolerance(),
        t.edgeMerge(),
        t.minCellHeight());
  }

  private static Tuning withSpanTolerance(Tuning t, double value) {
    return new Tuning(
        t.minShapeHeight(),
        t.minEdgeCount(),
        t.boundaryMerge(),
        value,
        t.edgeMerge(),
        t.minCellHeight());
  }
}
