package app.cairn.extract.internal;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Entry point of the extraction child: opens one PDF with PDFBox under a capped heap and prints its
 * text lines, so a hostile file can exhaust only this process. Started by {@link
 * IsolatedTextExtractor} with fixed arguments: the generated file path, the page limit and the time
 * limit in milliseconds.
 *
 * <p>Output is exactly one token line ({@code needs_ocr}, {@code encrypted_pdf}, {@code
 * too_many_pages} or {@code not_an_sbc}) or 1 or more JSON cell lines, each tagged with its SBC
 * section by {@link SectionLocator}, then exit 0. A file PDFBox cannot read, or a line over 2,000
 * characters, exits 5 with no output. Out of memory exits 3 through {@code
 * -XX:+ExitOnOutOfMemoryError}; the child's own deadline exits 4. Everything PDFBox or a logger
 * would print is dropped, since it can quote document bytes. Images are never decoded. Pages with
 * services lines also go through {@link ShapeCollector}, whose result is not used yet.
 */
public final class TextExtractorMain {

  /** Exit status when the process halts itself at its deadline. */
  static final int DEADLINE_EXIT = 4;

  /** Exit status when PDFBox cannot read the file or a line is too long. */
  static final int UNREADABLE_EXIT = 5;

  /** Below this many characters per page on average, the PDF is treated as scanned. */
  static final int MIN_CHARACTERS_PER_PAGE = 50;

  /** Longest line, in characters (code points), the child emits. */
  static final int MAX_LINE_CHARACTERS = CellValidator.MAX_TEXT_CHARACTERS;

  // How long after the parent's time limit the child halts itself if the parent is gone.
  private static final long GRACE_MILLIS = 2_000;
  private static final Result UNREADABLE = new Result(UNREADABLE_EXIT, List.of());
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private TextExtractorMain() {}

  /** What the child prints, one entry per line, and its exit status. */
  record Result(int exitCode, List<String> lines) {
    Result {
      lines = List.copyOf(lines);
    }
  }

  /** Arguments: the file to open, the most pages it may have, and the time limit in ms. */
  public static void main(String[] args) {
    startDeadline(Long.parseLong(args[2]) + GRACE_MILLIS);
    PrintStream result = System.out;
    PrintStream nowhere =
        new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
    System.setOut(nowhere);
    System.setErr(nowhere);
    Result outcome = run(Path.of(args[0]), Integer.parseInt(args[1]));
    for (String line : outcome.lines()) {
      byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
      result.write(bytes, 0, bytes.length);
      result.write('\n');
    }
    result.flush();
    System.exit(result.checkError() ? UNREADABLE_EXIT : outcome.exitCode());
  }

  // The parent kills this process at its time limit; if the parent crashed or was killed first,
  // nothing would, so the process halts itself a little later.
  static void startDeadline(long millis) {
    Thread deadline =
        new Thread(
            () -> {
              try {
                Thread.sleep(millis);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              Runtime.getRuntime().halt(DEADLINE_EXIT);
            },
            "extractor-deadline");
    deadline.setDaemon(true);
    deadline.start();
  }

  /**
   * Opens the file and returns what the child prints. The cells are all collected before anything
   * is printed, so a scanned PDF prints only {@code needs_ocr} and a document with fewer than 2 of
   * the 3 required SBC headings only {@code not_an_sbc}; the scan check runs first. Package-private
   * so tests can run it in-process.
   */
  static Result run(Path file, int maxPages) {
    return run(file, maxPages, ShapeCollector::collect);
  }

  /** As {@link #run(Path, int)}, with the shape collector replaceable by tests. */
  static Result run(Path file, int maxPages, Function<PDPage, ShapeResult> shapes) {
    try {
      return open(file, maxPages, shapes);
    } catch (InvalidPasswordException e) {
      return token("encrypted_pdf");
    } catch (IOException | RuntimeException | StackOverflowError e) {
      // Any failure to read the file; memory exhaustion exits the process instead.
      return UNREADABLE;
    }
  }

  private static Result open(Path file, int maxPages, Function<PDPage, ShapeResult> shapes)
      throws IOException {
    // The heap limit of this process bounds memory, so PDFBox keeps everything in memory.
    try (RandomAccessReadBufferedFile source = new RandomAccessReadBufferedFile(file.toFile());
        PDDocument document =
            Loader.loadPDF(
                source, "", null, null, MemoryUsageSetting.setupMainMemoryOnly().streamCache)) {
      if (document.isEncrypted()) {
        return token("encrypted_pdf");
      }
      // Walks the page tree, so a false /Count cannot hide pages.
      int pages = 0;
      for (PDPage ignored : document.getPages()) {
        pages++;
        if (pages > maxPages) {
          return token("too_many_pages");
        }
      }
      if (pages == 0) {
        return UNREADABLE;
      }
      return cells(document, pages, shapes);
    }
  }

  private static Result cells(PDDocument document, int pages, Function<PDPage, ShapeResult> shapes)
      throws IOException {
    TextLineStripper stripper = new TextLineStripper();
    stripper.writeText(document, Writer.nullWriter());
    List<ExtractedCell> cells = stripper.cells();
    long characters = 0;
    for (ExtractedCell cell : cells) {
      characters += cell.text().codePointCount(0, cell.text().length());
    }
    if (characters < (long) MIN_CHARACTERS_PER_PAGE * pages) {
      return token("needs_ocr");
    }
    SectionLocator.Result located =
        SectionLocator.locate(
            cells.stream().map(cell -> new SectionLocator.Line(cell.page(), cell.text())).toList());
    if (!located.isSbc()) {
      return token("not_an_sbc");
    }
    collectShapes(document, cells, located.sections(), shapes);
    List<String> lines = new ArrayList<>(cells.size());
    for (int i = 0; i < cells.size(); i++) {
      ExtractedCell cell = cells.get(i);
      // Only the section changes; page, row, column and text stay as the stripper found them.
      lines.add(
          json(
              new ExtractedCell(
                  cell.page(),
                  located.sections().get(i),
                  cell.row(),
                  cell.col(),
                  cell.text(),
                  cell.bbox())));
    }
    return new Result(0, lines);
  }

  // Shapes of each page with services lines, one page at a time. Nothing uses them yet (the table
  // reader is T-028b); a page whose collection stops (too many, rotated, failed) keeps its lines.
  private static void collectShapes(
      PDDocument document,
      List<ExtractedCell> cells,
      List<CellSection> sections,
      Function<PDPage, ShapeResult> shapes) {
    Set<Integer> servicesPages = new HashSet<>();
    for (int i = 0; i < cells.size(); i++) {
      if (sections.get(i) == CellSection.SERVICES) {
        servicesPages.add(cells.get(i).page());
      }
    }
    int number = 0;
    for (PDPage page : document.getPages()) {
      number++;
      if (servicesPages.contains(number)) {
        ShapeResult unused = shapes.apply(page);
      }
    }
  }

  private static String json(ExtractedCell cell) {
    Map<String, Object> line = new LinkedHashMap<>();
    line.put("page", cell.page());
    line.put("section", cell.section().code());
    line.put("row", cell.row());
    line.put("col", cell.col());
    line.put("text", cell.text());
    Bbox box = cell.bbox();
    line.put("bbox", new double[] {box.x0(), box.y0(), box.x1(), box.y1()});
    return JSON.writeValueAsString(line);
  }

  private static Result token(String token) {
    return new Result(0, List.of(token));
  }

  /**
   * Replaces C0 and C1 control characters with a space, collapses runs of whitespace (including
   * no-break and other Unicode spaces) to one space, and trims.
   */
  static String clean(String text) {
    StringBuilder out = new StringBuilder(text.length());
    boolean pendingSpace = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
        pendingSpace = out.length() > 0;
      } else {
        if (pendingSpace) {
          out.append(' ');
          pendingSpace = false;
        }
        out.append(c);
      }
    }
    return out.toString();
  }
}
