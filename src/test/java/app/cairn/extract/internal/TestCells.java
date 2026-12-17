package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.util.List;
import java.util.stream.IntStream;

/** Valid cells with obviously fake text. */
final class TestCells {

  private TestCells() {}

  static ExtractedCell cell(int page, int row, int col, String text) {
    return new ExtractedCell(
        page, CellSection.SERVICES, row, col, text, new Bbox(10.5, 20.0, 110.25, 32.0));
  }

  /** {@code count} cells at distinct positions, texts {@code <prefix>-0}, {@code <prefix>-1}... */
  static List<ExtractedCell> cells(String prefix, int count) {
    return IntStream.range(0, count)
        .mapToObj(i -> cell(1 + i / 10_000, (i / 100) % 100, i % 100, prefix + "-" + i))
        .toList();
  }
}
