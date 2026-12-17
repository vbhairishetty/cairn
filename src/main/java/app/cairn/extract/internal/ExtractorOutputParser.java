package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import app.cairn.jobs.JobErrorCode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The grammar of the extraction child's output, checked strictly: one token line alone, or 1 to
 * 20,000 JSON cell lines with exactly six keys each. Anything else, including a legitimate document
 * over a cap, is an {@link ExtractionFailedException}. Pure logic; the output is document text and
 * never appears in an exception.
 */
final class ExtractorOutputParser {

  static final int MAX_LINE_BYTES = 16 * 1024;
  static final int MAX_LINES = CellValidator.MAX_CELLS;
  static final int MAX_STRING_LENGTH = 8_000;
  static final double MAX_COORDINATE = 10_000;

  private static final Set<String> KEYS = Set.of("page", "section", "row", "col", "text", "bbox");
  private static final Map<String, JobErrorCode> TOKENS =
      Map.of(
          "needs_ocr", JobErrorCode.NEEDS_OCR,
          "encrypted_pdf", JobErrorCode.ENCRYPTED_PDF,
          "too_many_pages", JobErrorCode.TOO_MANY_PAGES,
          "not_an_sbc", JobErrorCode.NOT_AN_SBC);
  private static final Map<String, CellSection> SECTIONS = sections();

  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                  .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
                  .streamReadConstraints(
                      StreamReadConstraints.builder()
                          .maxStringLength(MAX_STRING_LENGTH)
                          .maxNestingDepth(2)
                          .build())
                  .build())
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .build();

  private ExtractorOutputParser() {}

  /**
   * Parses the child's whole output.
   *
   * @param maxPages the page limit the child was given; no page may be above it
   * @throws ExtractionFailedException when any rule is broken
   */
  static ExtractionResult parse(byte[] output, int maxPages) {
    List<String> lines = lines(output);
    if (lines.size() == 1 && TOKENS.containsKey(lines.getFirst())) {
      return new ExtractionResult.Refused(TOKENS.get(lines.getFirst()));
    }
    List<ExtractedCell> cells = new ArrayList<>(lines.size());
    Set<Position> seen = new HashSet<>();
    int lastPage = 0;
    int lastRow = -1;
    int lastCol = -1;
    for (String line : lines) {
      ExtractedCell cell = cell(line, maxPages);
      // Within a page, (row, col) strictly increases, row first; a row may hold several cells.
      boolean samePage = cell.page() == lastPage;
      if (cell.page() < lastPage
          || (samePage && cell.row() < lastRow)
          || (samePage && cell.row() == lastRow && cell.col() <= lastCol)
          || !seen.add(new Position(cell.page(), cell.section(), cell.row(), cell.col()))) {
        throw new ExtractionFailedException();
      }
      lastPage = cell.page();
      lastRow = cell.row();
      lastCol = cell.col();
      cells.add(cell);
    }
    return new ExtractionResult.Cells(cells);
  }

  // Lines end in a line feed, including the last; none is empty, longer than 16 KB, bad UTF-8 or
  // holds a carriage return.
  private static List<String> lines(byte[] output) {
    if (output.length == 0 || output[output.length - 1] != '\n') {
      throw new ExtractionFailedException();
    }
    List<String> lines = new ArrayList<>();
    int start = 0;
    for (int i = 0; i < output.length; i++) {
      // The child ends lines with a line feed only.
      if (output[i] == '\r') {
        throw new ExtractionFailedException();
      }
      if (output[i] == '\n') {
        int length = i - start;
        if (length == 0 || length > MAX_LINE_BYTES || lines.size() == MAX_LINES) {
          throw new ExtractionFailedException();
        }
        lines.add(decode(output, start, length));
        start = i + 1;
      }
    }
    return lines;
  }

  private static String decode(byte[] output, int start, int length) {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(ByteBuffer.wrap(output, start, length)).toString();
    } catch (CharacterCodingException e) {
      throw new ExtractionFailedException();
    }
  }

  private static ExtractedCell cell(String line, int maxPages) {
    JsonNode node;
    try {
      node = JSON.readTree(line);
    } catch (JacksonException e) {
      throw new ExtractionFailedException();
    }
    if (node == null
        || !node.isObject()
        || node.size() != KEYS.size()
        || !KEYS.containsAll(node.propertyNames())) {
      throw new ExtractionFailedException();
    }
    int page = integer(node.get("page"), 1, maxPages);
    CellSection section = section(node.get("section"));
    int row = integer(node.get("row"), 0, CellValidator.MAX_ROW);
    int col = integer(node.get("col"), 0, CellValidator.MAX_COL);
    String text = text(node.get("text"));
    return new ExtractedCell(page, section, row, col, text, bbox(node.get("bbox")));
  }

  // Only a JSON integer: no string, decimal, exponent or boolean is coerced.
  private static int integer(JsonNode node, int min, int max) {
    if (!node.isInt() || node.intValue() < min || node.intValue() > max) {
      throw new ExtractionFailedException();
    }
    return node.intValue();
  }

  private static CellSection section(JsonNode node) {
    CellSection section = node.isString() ? SECTIONS.get(node.stringValue()) : null;
    if (section == null) {
      throw new ExtractionFailedException();
    }
    return section;
  }

  private static String text(JsonNode node) {
    if (!node.isString()) {
      throw new ExtractionFailedException();
    }
    String text = node.stringValue();
    int characters = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isISOControl(c) || Character.isLowSurrogate(c)) {
        throw new ExtractionFailedException();
      }
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
          throw new ExtractionFailedException();
        }
        i++;
      }
      characters++;
    }
    if (characters < 1
        || characters > CellValidator.MAX_TEXT_CHARACTERS
        || !text.equals(TextExtractorMain.clean(text))) {
      throw new ExtractionFailedException();
    }
    return text;
  }

  private static Bbox bbox(JsonNode node) {
    if (!node.isArray() || node.size() != 4) {
      throw new ExtractionFailedException();
    }
    double[] values = new double[4];
    for (int i = 0; i < 4; i++) {
      JsonNode value = node.get(i);
      if (!value.isNumber()) {
        throw new ExtractionFailedException();
      }
      values[i] = value.doubleValue();
      if (!Double.isFinite(values[i]) || values[i] < 0 || values[i] > MAX_COORDINATE) {
        throw new ExtractionFailedException();
      }
    }
    return new Bbox(values[0], values[1], values[2], values[3]);
  }

  private static Map<String, CellSection> sections() {
    Map<String, CellSection> sections = new HashMap<>();
    for (CellSection section : CellSection.values()) {
      sections.put(section.code(), section);
    }
    return Map.copyOf(sections);
  }

  private record Position(int page, CellSection section, int row, int col) {}
}
