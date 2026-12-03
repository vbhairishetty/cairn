package app.cairn.extract.internal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Collects one cell per non-blank visual line, in reading order. The only PDFBox stream engine the
 * extraction child runs: it reads text operators and never renders a page or decodes an image
 * (ChildDoesNotRenderTest).
 *
 * <p>Boxes are in the page as displayed (after {@code /Rotate}), in points, with the origin at the
 * top-left of the displayed crop box and y growing downward. PDFBox's direction-adjusted positions
 * are already in that frame.
 */
final class TextLineStripper extends PDFTextStripper {

  private final List<ExtractedCell> cells = new ArrayList<>();
  private final StringBuilder line = new StringBuilder();
  private final List<TextPosition> positions = new ArrayList<>();
  private int row;
  private double displayedWidth;
  private double displayedHeight;

  TextLineStripper() {
    setSortByPosition(true);
  }

  /** The cells collected so far. */
  List<ExtractedCell> cells() {
    return cells;
  }

  @Override
  protected void startPage(PDPage page) {
    row = 0;
    line.setLength(0);
    positions.clear();
    PDRectangle crop = page.getCropBox();
    boolean quarterTurn = page.getRotation() % 180 != 0;
    displayedWidth = quarterTurn ? crop.getHeight() : crop.getWidth();
    displayedHeight = quarterTurn ? crop.getWidth() : crop.getHeight();
  }

  @Override
  protected void writeString(String text, List<TextPosition> textPositions) {
    line.append(text);
    positions.addAll(textPositions);
  }

  @Override
  protected void writeWordSeparator() {
    line.append(' ');
  }

  @Override
  protected void writeLineSeparator() throws IOException {
    endLine();
  }

  @Override
  protected void endPage(PDPage page) throws IOException {
    endLine();
  }

  private void endLine() throws IOException {
    String text = TextExtractorMain.clean(line.toString());
    if (!text.isEmpty() && !positions.isEmpty()) {
      if (text.codePointCount(0, text.length()) > TextExtractorMain.MAX_LINE_CHARACTERS) {
        // Real SBC lines are far shorter; the child fails rather than cut the text.
        throw new IOException("line too long");
      }
      cells.add(new ExtractedCell(getCurrentPageNo(), CellSection.OTHER, row++, 0, text, box()));
    }
    line.setLength(0);
    positions.clear();
  }

  private Bbox box() {
    double x0 = Double.MAX_VALUE;
    double y0 = Double.MAX_VALUE;
    double x1 = -Double.MAX_VALUE;
    double y1 = -Double.MAX_VALUE;
    for (TextPosition position : positions) {
      x0 = Math.min(x0, position.getXDirAdj());
      x1 = Math.max(x1, position.getXDirAdj() + position.getWidthDirAdj());
      y0 = Math.min(y0, position.getYDirAdj() - position.getHeightDir());
      y1 = Math.max(y1, position.getYDirAdj());
    }
    return new Bbox(
        fit(x0, displayedWidth),
        fit(y0, displayedHeight),
        fit(x1, displayedWidth),
        fit(y1, displayedHeight));
  }

  // Clamped to the displayed crop box, then rounded to 2 decimals.
  private static double fit(double value, double max) {
    return Math.round(Math.clamp(value, 0, max) * 100) / 100.0;
  }
}
