package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import app.cairn.extract.CellSection;
import app.cairn.jobs.JobErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** Criteria 7 and 8 (T-019) and 6 (T-027): the strict grammar of the child's output. */
class ExtractorOutputParserTest {

  private static final int MAX_PAGES = 50;
  private static final String BOX = "[1,2,3.5,4.25]";

  @Test
  void validLinesBecomeCellsInOrder() {
    String output =
        line(1, "other", 0, 0, "Deductible FAKE")
            + line(1, "other", 3, 0, "Copay FAKE")
            + line(3, "other", 0, 0, "Emergency FAKE");

    ExtractionResult result = parse(output);

    assertThat(result)
        .isEqualTo(
            new ExtractionResult.Cells(
                List.of(
                    new ExtractedCell(
                        1, CellSection.OTHER, 0, 0, "Deductible FAKE", new Bbox(1, 2, 3.5, 4.25)),
                    new ExtractedCell(
                        1, CellSection.OTHER, 3, 0, "Copay FAKE", new Bbox(1, 2, 3.5, 4.25)),
                    new ExtractedCell(
                        3, CellSection.OTHER, 0, 0, "Emergency FAKE", new Bbox(1, 2, 3.5, 4.25)))));
  }

  @Test
  void keysMayComeInAnyOrderAndEverySectionIsAccepted() {
    String output =
        "{\"bbox\":[0,0,10000,10000],\"text\":\"x\",\"col\":99,\"row\":9999,"
            + "\"section\":\"coverage_examples\",\"page\":50}\n";

    ExtractionResult result = parse(output);

    assertThat(result)
        .isEqualTo(
            new ExtractionResult.Cells(
                List.of(
                    new ExtractedCell(
                        50,
                        CellSection.COVERAGE_EXAMPLES,
                        9999,
                        99,
                        "x",
                        new Bbox(0, 0, 10000, 10000)))));
  }

  @Test
  void cellsMayShareARowWithIncreasingColumns() {
    String output =
        line(1, "services", 0, 0, "Event FAKE")
            + line(1, "services", 0, 1, "Service FAKE")
            + line(1, "services", 0, 3, "Cost FAKE")
            + line(1, "services", 1, 0, "Next FAKE")
            + line(2, "services", 0, 2, "Other page FAKE");

    ExtractionResult result = parse(output);

    assertThat(((ExtractionResult.Cells) result).cells())
        .extracting(ExtractedCell::page, ExtractedCell::row, ExtractedCell::col)
        .containsExactly(
            tuple(1, 0, 0), tuple(1, 0, 1), tuple(1, 0, 3), tuple(1, 1, 0), tuple(2, 0, 2));
  }

  @Test
  void rowsAreNumberedPerPageAcrossSections() {
    String output =
        line(1, "header", 0, 0, "Header FAKE")
            + line(1, "important_questions", 1, 0, "Question FAKE")
            + line(1, "services", 2, 1, "Service FAKE");

    assertThat(((ExtractionResult.Cells) parse(output)).cells()).hasSize(3);
  }

  @ParameterizedTest
  @CsvSource({"header", "important_questions", "services", "excluded_services", "other"})
  void eachSectionCodeIsAccepted(String section) {
    ExtractionResult result = parse(line(1, section, 0, 0, "x"));

    assertThat(((ExtractionResult.Cells) result).cells().getFirst().section().code())
        .isEqualTo(section);
  }

  @Test
  void textOf2000CodePointsOutsideTheBasicPlaneIsAccepted() {
    String text = "𝐀".repeat(2_000);

    ExtractionResult result = parse(line(1, "other", 0, 0, text));

    assertThat(((ExtractionResult.Cells) result).cells().getFirst().text()).isEqualTo(text);
  }

  @Test
  void twentyThousandLinesAreAccepted() {
    ExtractionResult result = parse(lines(20_000));

    assertThat(((ExtractionResult.Cells) result).cells()).hasSize(20_000);
  }

  @ParameterizedTest
  @CsvSource({
    "needs_ocr, NEEDS_OCR",
    "encrypted_pdf, ENCRYPTED_PDF",
    "too_many_pages, TOO_MANY_PAGES",
    "not_an_sbc, NOT_AN_SBC"
  })
  void aTokenLineAloneIsARefusal(String token, JobErrorCode code) {
    assertThat(parse(token + "\n")).isEqualTo(new ExtractionResult.Refused(code));
  }

  static Stream<Arguments> brokenOutputs() {
    String valid = line(1, "other", 0, 0, "x");
    String sixKeysBut = "{\"page\":1,\"section\":\"other\",\"row\":0,\"col\":0,\"text\":\"x\",";
    return Stream.of(
        broken("empty output", ""),
        broken("no final line feed", valid.strip()),
        broken("blank line", valid + "\n"),
        broken("carriage return before the line feed", valid.strip() + "\r\n"),
        broken("line over 16 KB", "{" + " ".repeat(16_400) + valid.substring(1)),
        broken("more than 20,000 lines", lines(20_001)),
        broken("token followed by a cell", "needs_ocr\n" + valid),
        broken("cell followed by a token", valid + "needs_ocr\n"),
        broken("token twice", "needs_ocr\nneeds_ocr\n"),
        broken("unknown token", "not_a_token\n"),
        broken("not_an_sbc followed by a cell", "not_an_sbc\n" + valid),
        broken("not_an_sbc twice", "not_an_sbc\nnot_an_sbc\n"),
        broken("token in another case", "Needs_ocr\n"),
        broken("token with a space", "needs_ocr \n"),
        broken("not an object: array", "[1]\n"),
        broken("not an object: string", "\"x\"\n"),
        broken("not an object: number", "1\n"),
        broken(
            "missing key",
            "{\"page\":1,\"section\":\"other\",\"row\":0,\"col\":0,\"text\":\"x\"}\n"),
        broken("extra key", sixKeysBut + "\"bbox\":" + BOX + ",\"extra\":1}\n"),
        broken(
            "duplicate key",
            "{\"page\":1,\"page\":1,\"section\":\"other\",\"row\":0,\"col\":0,"
                + "\"text\":\"x\",\"bbox\":[1,2,3,4]}\n"),
        broken("two objects on one line", valid.strip() + valid),
        broken("trailing token", valid.strip() + " x\n"),
        broken("trailing comma", valid.strip().replace("]}", "],}") + "\n"),
        broken("page as a string", raw("\"1\"", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page as a decimal", raw("1.0", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page in exponent form", raw("1e0", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page as a boolean", raw("true", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page null", raw("null", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page zero", line(0, "other", 0, 0, "x")),
        broken("page above the limit", line(MAX_PAGES + 1, "other", 0, 0, "x")),
        broken("page beyond int", raw("4294967297", "\"other\"", "0", "0", "\"x\"", BOX)),
        broken("page decreases", line(2, "other", 0, 0, "x") + line(1, "other", 1, 0, "y")),
        broken("unknown section", line(1, "tables", 0, 0, "x")),
        broken("section in upper case", line(1, "OTHER", 0, 0, "x")),
        broken("section as a number", raw("1", "5", "0", "0", "\"x\"", BOX)),
        broken("row negative", line(1, "other", -1, 0, "x")),
        broken("row above 9,999", line(1, "other", 10_000, 0, "x")),
        broken("row as a string", raw("1", "\"other\"", "\"0\"", "0", "\"x\"", BOX)),
        broken("row as a decimal", raw("1", "\"other\"", "0.5", "0", "\"x\"", BOX)),
        broken(
            "row decreases within a page",
            line(1, "other", 2, 0, "x") + line(1, "other", 1, 0, "y")),
        broken("col negative", line(1, "other", 0, -1, "x")),
        broken("col above 99", line(1, "other", 0, 100, "x")),
        broken("col as a string", raw("1", "\"other\"", "0", "\"0\"", "\"x\"", BOX)),
        broken("duplicate position", line(1, "other", 0, 0, "x") + line(1, "other", 0, 0, "y")),
        broken(
            "col repeated within a row", line(1, "other", 0, 1, "x") + line(1, "other", 0, 1, "y")),
        broken(
            "col decreases within a row",
            line(1, "other", 0, 1, "x") + line(1, "other", 0, 0, "y")),
        broken(
            "row decreases after a row of several cells",
            line(1, "other", 1, 0, "x")
                + line(1, "other", 1, 1, "y")
                + line(1, "other", 0, 2, "z")),
        broken(
            "position repeated in another section",
            line(1, "services", 0, 0, "x") + line(1, "other", 0, 0, "y")),
        broken("text empty", line(1, "other", 0, 0, "")),
        broken("text over 2,000 characters", line(1, "other", 0, 0, "a".repeat(2_001))),
        broken("text over the string length limit", line(1, "other", 0, 0, "a".repeat(8_001))),
        broken("text with a C0 control", line(1, "other", 0, 0, "a\\u0001b")),
        broken("text with a NUL", line(1, "other", 0, 0, "a\\u0000b")),
        broken("text with a C1 control", line(1, "other", 0, 0, "a\\u0085b")),
        broken("text with a tab", line(1, "other", 0, 0, "a\\tb")),
        broken("text with a no-break space", line(1, "other", 0, 0, "a\\u00a0b")),
        broken("text not collapsed", line(1, "other", 0, 0, "a  b")),
        broken("text with a leading space", line(1, "other", 0, 0, " a")),
        broken("text with a trailing space", line(1, "other", 0, 0, "a ")),
        broken("text with an unpaired surrogate", line(1, "other", 0, 0, "a\\ud800b")),
        broken("text as a number", raw("1", "\"other\"", "0", "0", "5", BOX)),
        broken("text null", raw("1", "\"other\"", "0", "0", "null", BOX)),
        broken("bbox with three numbers", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,3]")),
        broken("bbox with five numbers", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,3,4,5]")),
        broken("bbox with a string", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,3,\"4\"]")),
        broken("bbox nested", raw("1", "\"other\"", "0", "0", "\"x\"", "[[1],2,3,4]")),
        broken("bbox negative", raw("1", "\"other\"", "0", "0", "\"x\"", "[-0.01,2,3,4]")),
        broken("bbox above 10,000", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,10000.01,4]")),
        broken("bbox infinite", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,1e400,4]")),
        broken("bbox not a number", raw("1", "\"other\"", "0", "0", "\"x\"", "[1,2,NaN,4]")),
        broken("bbox not an array", raw("1", "\"other\"", "0", "0", "\"x\"", "{\"a\":1}")),
        broken("bbox null", raw("1", "\"other\"", "0", "0", "\"x\"", "null")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("brokenOutputs")
  void outputThatBreaksTheGrammarFailsWithTheFixedException(String rule, byte[] output) {
    assertThatThrownBy(() -> ExtractorOutputParser.parse(output, MAX_PAGES))
        .isExactlyInstanceOf(ExtractionFailedException.class)
        .hasMessage(ExtractionFailedException.MESSAGE)
        .hasNoCause()
        .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
  }

  @Test
  void invalidUtf8BytesInsideTextFail() {
    byte[] valid = line(1, "other", 0, 0, "ab").getBytes(StandardCharsets.UTF_8);
    int a = new String(valid, StandardCharsets.UTF_8).indexOf("ab");
    valid[a] = (byte) 0xC3;
    valid[a + 1] = (byte) 0x28;

    assertThatThrownBy(() -> ExtractorOutputParser.parse(valid, MAX_PAGES))
        .isExactlyInstanceOf(ExtractionFailedException.class);
  }

  @Test
  void aLineOfExactly16KbIsAccepted() {
    String valid = line(1, "other", 0, 0, "x");
    String padded = "{" + " ".repeat(16 * 1024 - valid.length() + 1) + valid.substring(1);

    assertThat(padded.length()).isEqualTo(16 * 1024 + 1);
    assertThat(parse(padded)).isInstanceOf(ExtractionResult.Cells.class);
  }

  @Test
  void aLineOneByteOver16KbFails() {
    String valid = line(1, "other", 0, 0, "x");
    String padded = "{" + " ".repeat(16 * 1024 - valid.length() + 2) + valid.substring(1);

    assertThatThrownBy(() -> parse(padded)).isExactlyInstanceOf(ExtractionFailedException.class);
  }

  @Test
  void thePageBoundIsThePageLimitGivenToTheChild() {
    byte[] page3 = line(3, "other", 0, 0, "x").getBytes(StandardCharsets.UTF_8);
    byte[] page4 = line(4, "other", 0, 0, "x").getBytes(StandardCharsets.UTF_8);

    assertThat(ExtractorOutputParser.parse(page3, 3)).isInstanceOf(ExtractionResult.Cells.class);
    assertThatThrownBy(() -> ExtractorOutputParser.parse(page4, 3))
        .isExactlyInstanceOf(ExtractionFailedException.class);
  }

  private static ExtractionResult parse(String output) {
    return ExtractorOutputParser.parse(output.getBytes(StandardCharsets.UTF_8), MAX_PAGES);
  }

  private static Arguments broken(String rule, String output) {
    return Arguments.of(rule, output.getBytes(StandardCharsets.UTF_8));
  }

  static String line(int page, String section, int row, int col, String text) {
    return raw(
        Integer.toString(page),
        "\"" + section + "\"",
        Integer.toString(row),
        Integer.toString(col),
        "\"" + text + "\"",
        BOX);
  }

  private static String raw(
      String page, String section, String row, String col, String text, String bbox) {
    return "{\"page\":"
        + page
        + ",\"section\":"
        + section
        + ",\"row\":"
        + row
        + ",\"col\":"
        + col
        + ",\"text\":"
        + text
        + ",\"bbox\":"
        + bbox
        + "}\n";
  }

  /** Valid lines, 10,000 rows a page. */
  static String lines(int count) {
    return IntStream.range(0, count)
        .mapToObj(i -> line(1 + i / 10_000, "other", i % 10_000, 0, "cell " + i))
        .collect(Collectors.joining());
  }
}
