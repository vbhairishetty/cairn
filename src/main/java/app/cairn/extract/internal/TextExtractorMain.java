package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
 * would print is dropped, since it can quote document bytes. Images are never decoded.
 *
 * <p>Pages with services lines also go through {@link ShapeCollector}, and {@link
 * ServicesTableReader} turns their services lines into table cells, several to a row (T-028b). Rows
 * are numbered per page in printed order. A page whose shapes or table the reader refuses prints
 * its services lines exactly as before, one cell per visual line.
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

  /** The line cells of the whole document and the runs of each page. */
  record Stripped(List<ExtractedCell> lines, Map<Integer, List<TextRun>> runsByPage) {}

  /** Strips the document once, with the default run split. */
  static Stripped strip(PDDocument document) throws IOException {
    return strip(document, TextLineStripper.RUN_SPLIT);
  }

  /** Strips the document once; package-private so tests can vary the run split. */
  static Stripped strip(PDDocument document, double runSplit) throws IOException {
    TextLineStripper stripper = new TextLineStripper(runSplit);
    stripper.writeText(document, Writer.nullWriter());
    return new Stripped(stripper.cells(), stripper.runsByPage());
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

  // The steps of T-028b: strip once, check for scans, find sections, then read the services table
  // of each page with services lines; a page without a table keeps its line cells.
  private static Result cells(PDDocument document, int pages, Function<PDPage, ShapeResult> shapes)
      throws IOException {
    Located located = locate(document, pages);
    if (located.refusal() != null) {
      return located.refusal();
    }
    Map<Integer, ServicesTableReader.Table> tables = new HashMap<>();
    for (Map.Entry<Integer, List<TextRun>> page : located.servicesRuns().entrySet()) {
      if (shapes.apply(document.getPage(page.getKey() - 1))
          instanceof ShapeResult.Shapes(List<PageShape> drawn)) {
        ServicesTableReader.readTable(page.getValue(), drawn, Tuning.DEFAULT)
            .ifPresent(table -> tables.put(page.getKey(), table));
      }
    }
    return new Result(0, emit(located.lines(), located.sections(), tables, located.servicesRuns()));
  }

  /** The lines, their sections and the services runs; or the token the child prints instead. */
  private record Located(
      Result refusal,
      List<ExtractedCell> lines,
      List<CellSection> sections,
      Map<Integer, List<TextRun>> servicesRuns) {}

  // Strips, checks for scans and finds sections. The runs of lines outside the services section
  // are not kept past this step: once it returns, nothing refers to them.
  private static Located locate(PDDocument document, int pages) throws IOException {
    Stripped stripped = strip(document);
    List<ExtractedCell> cells = stripped.lines();
    long characters = 0;
    for (ExtractedCell cell : cells) {
      characters += cell.text().codePointCount(0, cell.text().length());
    }
    if (characters < (long) MIN_CHARACTERS_PER_PAGE * pages) {
      return new Located(token("needs_ocr"), List.of(), List.of(), Map.of());
    }
    SectionLocator.Result located =
        SectionLocator.locate(
            cells.stream().map(cell -> new SectionLocator.Line(cell.page(), cell.text())).toList());
    if (!located.isSbc()) {
      return new Located(token("not_an_sbc"), List.of(), List.of(), Map.of());
    }
    List<CellSection> sections = located.sections();
    return new Located(null, cells, sections, servicesRuns(stripped, sections));
  }

  /**
   * The runs of each page's services lines, by page, for pages with any services line (an empty
   * list when those lines have no runs). Package-private for the in-process tests.
   */
  static Map<Integer, List<TextRun>> servicesRuns(Stripped stripped, List<CellSection> sections) {
    Map<Integer, Set<Integer>> servicesLines = new TreeMap<>();
    for (int i = 0; i < stripped.lines().size(); i++) {
      if (sections.get(i) == CellSection.SERVICES) {
        ExtractedCell line = stripped.lines().get(i);
        servicesLines.computeIfAbsent(line.page(), page -> new HashSet<>()).add(line.row());
      }
    }
    Map<Integer, List<TextRun>> runs = new TreeMap<>();
    for (Map.Entry<Integer, Set<Integer>> page : servicesLines.entrySet()) {
      List<TextRun> pageRuns = new ArrayList<>();
      for (TextRun run : stripped.runsByPage().getOrDefault(page.getKey(), List.of())) {
        if (page.getValue().contains(run.line())) {
          pageRuns.add(run);
        }
      }
      runs.put(page.getKey(), pageRuns);
    }
    return runs;
  }

  // Each page's cells with rows numbered from 0 in emission order. A page with a table prints the
  // lines before its services lines, the table rows, the services lines outside the table, then
  // the lines after; every other page prints its lines as the stripper found them.
  private static List<String> emit(
      List<ExtractedCell> cells,
      List<CellSection> sections,
      Map<Integer, ServicesTableReader.Table> tables,
      Map<Integer, List<TextRun>> servicesRuns) {
    List<String> out = new ArrayList<>(cells.size());
    int start = 0;
    while (start < cells.size()) {
      int page = cells.get(start).page();
      int end = start;
      while (end < cells.size() && cells.get(end).page() == page) {
        end++;
      }
      ServicesTableReader.Table table = tables.get(page);
      Counter row = new Counter();
      if (table == null) {
        for (int i = start; i < end; i++) {
          out.add(line(cells.get(i), sections.get(i), row));
        }
      } else {
        emitTablePage(
            cells.subList(start, end),
            sections.subList(start, end),
            table,
            servicesRuns.get(page),
            row,
            out);
      }
      start = end;
    }
    return out;
  }

  private static void emitTablePage(
      List<ExtractedCell> cells,
      List<CellSection> sections,
      ServicesTableReader.Table table,
      List<TextRun> runs,
      Counter row,
      List<String> out) {
    int first = sections.indexOf(CellSection.SERVICES);
    int last = sections.lastIndexOf(CellSection.SERVICES);
    for (int i = 0; i < first; i++) {
      out.add(line(cells.get(i), sections.get(i), row));
    }
    int tableRow = -1;
    for (TableCell cell : table.cells()) {
      if (cell.row() != tableRow) {
        tableRow = cell.row();
        row.next();
      }
      out.add(
          json(
              new ExtractedCell(
                  cells.getFirst().page(),
                  CellSection.SERVICES,
                  row.current(),
                  cell.col(),
                  cell.text(),
                  cell.bbox())));
    }
    Map<Integer, List<TextRun>> outsideByLine = byLine(table.outside());
    Map<Integer, List<TextRun>> runsByLine = byLine(runs);
    for (int i = first; i <= last; i++) {
      ExtractedCell line = cells.get(i);
      if (sections.get(i) != CellSection.SERVICES) {
        out.add(line(line, sections.get(i), row));
        continue;
      }
      List<TextRun> outside = outsideByLine.getOrDefault(line.row(), List.of());
      if (outside.size() == runsByLine.getOrDefault(line.row(), List.of()).size()) {
        // No run of this line is in the table: the line prints as it always did.
        out.add(line(line, CellSection.SERVICES, row));
      } else if (!outside.isEmpty()) {
        out.add(outsideRuns(line, outside, row));
      }
    }
    for (int i = last + 1; i < cells.size(); i++) {
      out.add(line(cells.get(i), sections.get(i), row));
    }
  }

  private static Map<Integer, List<TextRun>> byLine(List<TextRun> runs) {
    Map<Integer, List<TextRun>> byLine = new HashMap<>();
    for (TextRun run : runs) {
      byLine.computeIfAbsent(run.line(), line -> new ArrayList<>()).add(run);
    }
    return byLine;
  }

  // The runs of a line that lie outside the table, as one cell in x order.
  private static String outsideRuns(ExtractedCell line, List<TextRun> runs, Counter row) {
    List<TextRun> ordered = new ArrayList<>(runs);
    ordered.sort(Comparator.comparingDouble(TextRun::x0));
    StringBuilder text = new StringBuilder();
    double x0 = Double.MAX_VALUE;
    double y0 = Double.MAX_VALUE;
    double x1 = -Double.MAX_VALUE;
    double y1 = -Double.MAX_VALUE;
    for (TextRun run : ordered) {
      text.append(run.text()).append(' ');
      x0 = Math.min(x0, run.x0());
      y0 = Math.min(y0, run.y0());
      x1 = Math.max(x1, run.x1());
      y1 = Math.max(y1, run.y1());
    }
    row.next();
    return json(
        new ExtractedCell(
            line.page(),
            CellSection.SERVICES,
            row.current(),
            0,
            clean(text.toString()),
            new Bbox(x0, y0, x1, y1)));
  }

  // Only the section and the row change; page, column, text and box stay as the stripper found.
  private static String line(ExtractedCell cell, CellSection section, Counter row) {
    row.next();
    return json(
        new ExtractedCell(
            cell.page(), section, row.current(), cell.col(), cell.text(), cell.bbox()));
  }

  /** Rows of one page, counted from 0 in emission order. */
  private static final class Counter {
    private int value = -1;

    void next() {
      value++;
    }

    int current() {
      return value;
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
