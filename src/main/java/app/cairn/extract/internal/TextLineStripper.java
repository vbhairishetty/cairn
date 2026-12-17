package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Collects one cell per non-blank visual line, in reading order, and splits each such line into
 * {@link TextRun}s for the services table reader (T-028b). The only PDFBox text engine the
 * extraction child runs: it reads text operators and never renders a page or decodes an image
 * (ChildDoesNotRenderTest).
 *
 * <p>Boxes are in the page as displayed (after {@code /Rotate}), in points, with the origin at the
 * top-left of the displayed crop box and y growing downward. PDFBox's direction-adjusted positions
 * are already in that frame.
 *
 * <p>A word is a token with no whitespace. PDFBox hands over whole chunks of a line, often with the
 * PDF's own space glyphs inside, so each chunk is split at whitespace here; when a chunk's length
 * differs from its position count (PDFBox expanded a ligature, say), the chunk is one word. A run
 * ends where the gap from one word's last position to the next word's first is over the run split.
 */
final class TextLineStripper extends PDFTextStripper {

  /** Default largest gap, in points, inside a run. */
  static final double RUN_SPLIT = 6;

  private final double runSplit;
  private final List<ExtractedCell> cells = new ArrayList<>();
  private final Map<Integer, List<TextRun>> runsByPage = new HashMap<>();
  private final StringBuilder line = new StringBuilder();
  private final List<TextPosition> positions = new ArrayList<>();
  private final List<Word> words = new ArrayList<>();
  private boolean wordOpen;
  private int row;
  private double displayedWidth;
  private double displayedHeight;

  TextLineStripper() {
    this(RUN_SPLIT);
  }

  TextLineStripper(double runSplit) {
    this.runSplit = runSplit;
    setSortByPosition(true);
  }

  /** The cells collected so far. */
  List<ExtractedCell> cells() {
    return cells;
  }

  /** The runs of each page with any, by 1-based page number. */
  Map<Integer, List<TextRun>> runsByPage() {
    return runsByPage;
  }

  @Override
  protected void startPage(PDPage page) {
    row = 0;
    clearLine();
    PDRectangle crop = page.getCropBox();
    boolean quarterTurn = page.getRotation() % 180 != 0;
    displayedWidth = quarterTurn ? crop.getHeight() : crop.getWidth();
    displayedHeight = quarterTurn ? crop.getWidth() : crop.getHeight();
  }

  @Override
  protected void writeString(String text, List<TextPosition> textPositions) {
    line.append(text);
    positions.addAll(textPositions);
    if (text.length() == textPositions.size()) {
      for (int i = 0; i < text.length(); i++) {
        char c = text.charAt(i);
        if (isSpace(c)) {
          wordOpen = false;
        } else {
          openWord().add(c, textPositions.get(i));
        }
      }
    } else {
      openWord().add(text, textPositions);
    }
  }

  @Override
  protected void writeWordSeparator() {
    line.append(' ');
    wordOpen = false;
  }

  @Override
  protected void writeLineSeparator() throws IOException {
    endLine();
  }

  @Override
  protected void endPage(PDPage page) throws IOException {
    endLine();
  }

  // The same notion of whitespace as TextExtractorMain.clean.
  private static boolean isSpace(char c) {
    return Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c);
  }

  private Word openWord() {
    if (!wordOpen) {
      words.add(new Word());
      wordOpen = true;
    }
    return words.getLast();
  }

  private void endLine() throws IOException {
    String text = TextExtractorMain.clean(line.toString());
    if (!text.isEmpty() && !positions.isEmpty()) {
      if (text.codePointCount(0, text.length()) > TextExtractorMain.MAX_LINE_CHARACTERS) {
        // Real SBC lines are far shorter; the child fails rather than cut the text.
        throw new IOException("line too long");
      }
      cells.add(
          new ExtractedCell(getCurrentPageNo(), CellSection.OTHER, row, 0, text, box(positions)));
      addRuns();
      row++;
    }
    clearLine();
  }

  private void addRuns() {
    int start = 0;
    for (int i = 1; i <= words.size(); i++) {
      if (i == words.size() || gap(words.get(i - 1), words.get(i)) > runSplit) {
        addRun(words.subList(start, i));
        start = i;
      }
    }
  }

  // A word without positions never ends a run.
  private static double gap(Word left, Word right) {
    if (left.positions.isEmpty() || right.positions.isEmpty()) {
      return 0;
    }
    TextPosition last = left.positions.getLast();
    TextPosition first = right.positions.getFirst();
    return first.getXDirAdj() - (last.getXDirAdj() + last.getWidthDirAdj());
  }

  private void addRun(List<Word> run) {
    StringBuilder joined = new StringBuilder();
    List<TextPosition> runPositions = new ArrayList<>();
    for (Word word : run) {
      joined.append(word.text).append(' ');
      runPositions.addAll(word.positions);
    }
    String text = TextExtractorMain.clean(joined.toString());
    if (text.isEmpty() || runPositions.isEmpty()) {
      return;
    }
    Bbox box = box(runPositions);
    runsByPage
        .computeIfAbsent(getCurrentPageNo(), page -> new ArrayList<>())
        .add(new TextRun(row, text, box.x0(), box.y0(), box.x1(), box.y1()));
  }

  private void clearLine() {
    line.setLength(0);
    positions.clear();
    words.clear();
    wordOpen = false;
  }

  private Bbox box(List<TextPosition> from) {
    double x0 = Double.MAX_VALUE;
    double y0 = Double.MAX_VALUE;
    double x1 = -Double.MAX_VALUE;
    double y1 = -Double.MAX_VALUE;
    for (TextPosition position : from) {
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

  /** Text and positions of one word of the current line. */
  private static final class Word {
    private final StringBuilder text = new StringBuilder();
    private final List<TextPosition> positions = new ArrayList<>();

    void add(char c, TextPosition position) {
      text.append(c);
      positions.add(position);
    }

    void add(String chunk, List<TextPosition> chunkPositions) {
      text.append(chunk);
      positions.addAll(chunkPositions);
    }
  }
}
