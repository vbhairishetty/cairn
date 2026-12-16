package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import app.cairn.documents.SyntheticPdfs;
import app.cairn.extract.internal.ExtractTestPdfs.Page;
import app.cairn.extract.internal.ExtractTestPdfs.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * T-019 criteria 1 and 9 and T-027 criterion 5: the child's lines, sections, boxes and refusals,
 * run in this JVM. A PDF that should print cells ends with {@link ExtractTestPdfs#headingsPage}, so
 * the section locator accepts it as an SBC.
 */
class TextExtractorMainTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final double TOLERANCE = 0.5;

  @TempDir Path dir;

  @Test
  void eachNonBlankVisualLineIsOneCellWithItsSectionAndRowsCountingFromZeroOnEachPage()
      throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 12, "FAKE Health Plan summary of benefits"),
                new Text(72, 650, 12, "Important Questions Answers Why This Matters:"),
                new Text(72, 600, 12, "Overall deductible FAKE-500")),
            Page.letter(
                new Text(72, 700, 12, "About these Coverage Examples:"),
                new Text(72, 650, 12, "Total Example Cost FAKE")));

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines()).hasSize(5);
    assertThat(result.lines().stream().map(TextExtractorMainTest::position).toList())
        .containsExactly(
            "1 header 0 0",
            "1 important_questions 1 0",
            "1 important_questions 2 0",
            "2 coverage_examples 0 0",
            "2 coverage_examples 1 0");
    assertThat(result.lines().stream().map(line -> json(line).get("text").stringValue()).toList())
        .containsExactly(
            "FAKE Health Plan summary of benefits",
            "Important Questions Answers Why This Matters:",
            "Overall deductible FAKE-500",
            "About these Coverage Examples:",
            "Total Example Cost FAKE");
  }

  @Test
  void aBrochureWithOnlyTheCoverageExamplesHeadingIsNotAnSbcAndPrintsNoCells() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 12, "FAKE International Student Plan brochure"),
                new Text(72, 650, 12, "About these Coverage Examples:"),
                new Text(72, 600, 12, "Policy maximum FAKE per covered person per year")));

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("not_an_sbc")));
  }

  @Test
  void aScannedBrochureStillNeedsOcrBecauseTheScanCheckRunsFirst() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(Page.letter(new Text(72, 650, 12, "About these Coverage Examples:")));

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("needs_ocr")));
  }

  @Test
  void eachLineHasExactlyTheSixKeys() throws IOException {
    TextExtractorMain.Result result =
        run(
            ExtractTestPdfs.pdf(
                Page.letter(new Text(72, 700, 12, "A".repeat(60))), ExtractTestPdfs.headingsPage()),
            50);

    assertThat(json(result.lines().getFirst()).propertyNames())
        .containsExactlyInAnyOrder("page", "section", "row", "col", "text", "bbox");
  }

  @Test
  void boxOnAnUnrotatedPageIsMeasuredFromTheTopLeft() throws IOException {
    String line = "Specialist visit FAKE copay applies here for every visit";
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(72, 700, 12, line)), ExtractTestPdfs.headingsPage());

    double[] box = box(run(pdf, 50).lines().getFirst());

    assertThat(box[0]).isCloseTo(72, within(TOLERANCE));
    assertThat(box[1])
        .isCloseTo(92 - 12 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(box[2]).isCloseTo(72 + ExtractTestPdfs.width(line, 12), within(TOLERANCE));
    assertThat(box[3]).isCloseTo(92, within(TOLERANCE));
  }

  /**
   * A 612 x 792 page shown rotated 90 degrees is 792 wide and 612 tall. Text drawn up the unrotated
   * page from (30, 20) reads left to right at the top-left of the displayed page.
   */
  @Test
  void boxOnAPageRotated90DegreesIsInTheDisplayedPage() throws IOException {
    String line = "Rotated page line with enough letters to pass the check";
    byte[] pdf =
        ExtractTestPdfs.pdf(
            new Page(PDRectangle.LETTER, null, 90, List.of(new Text(30, 20, 12, line))),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Result result = run(pdf, 50);
    double[] box = box(result.lines().getFirst());

    assertThat(json(result.lines().getFirst()).get("text").stringValue()).isEqualTo(line);
    assertThat(box[0]).isCloseTo(20, within(TOLERANCE));
    assertThat(box[1])
        .isCloseTo(30 - 12 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(box[2]).isCloseTo(20 + ExtractTestPdfs.width(line, 12), within(TOLERANCE));
    assertThat(box[2]).isLessThanOrEqualTo(792);
    assertThat(box[3]).isCloseTo(30, within(TOLERANCE));
  }

  /**
   * About 749 points: wider than the unrotated page (612), narrower than the displayed one (792).
   */
  @Test
  void boxOnARotatedPageIsClampedToTheDisplayedWidthNotTheUnrotatedWidth() throws IOException {
    String line = "Rotated landscape line ".repeat(6).strip();
    byte[] pdf =
        ExtractTestPdfs.pdf(
            new Page(PDRectangle.LETTER, null, 90, List.of(new Text(30, 20, 12, line))),
            ExtractTestPdfs.headingsPage());

    double[] box = box(run(pdf, 50).lines().getFirst());

    assertThat(box[2]).isCloseTo(20 + ExtractTestPdfs.width(line, 12), within(TOLERANCE));
    assertThat(box[2]).isGreaterThan(612);
  }

  /**
   * Crop box (100, 100) 400 x 600 shown rotated 90 degrees: 600 wide and 400 tall. Text going up
   * from (150, 200) starts 100 points from the displayed left and sits 50 points from its top.
   */
  @Test
  void boxOnARotatedPageWithAnOffsetCropBoxIsInTheDisplayedCropBox() throws IOException {
    String line = "Rotated page with an offset crop box and enough text";
    PDRectangle crop = new PDRectangle(100, 100, 400, 600);
    byte[] pdf =
        ExtractTestPdfs.pdf(
            new Page(PDRectangle.LETTER, crop, 90, List.of(new Text(150, 200, 10, line))),
            ExtractTestPdfs.headingsPage());

    double[] box = box(run(pdf, 50).lines().getFirst());

    assertThat(box[0]).isCloseTo(100, within(TOLERANCE));
    assertThat(box[1])
        .isCloseTo(50 - 10 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(box[2]).isCloseTo(100 + ExtractTestPdfs.width(line, 10), within(TOLERANCE));
    assertThat(box[3]).isCloseTo(50, within(TOLERANCE));
  }

  @Test
  void boxOnAPageWhoseCropBoxIsNotAtTheOriginIsMeasuredFromTheCropBox() throws IOException {
    String line = "Cropped page line with enough letters here to pass the check";
    PDRectangle crop = new PDRectangle(100, 100, 400, 600);
    byte[] pdf =
        ExtractTestPdfs.pdf(
            new Page(PDRectangle.LETTER, crop, 0, List.of(new Text(150, 600, 10, line))),
            ExtractTestPdfs.headingsPage());

    double[] box = box(run(pdf, 50).lines().getFirst());

    assertThat(box[0]).isCloseTo(50, within(TOLERANCE));
    assertThat(box[1])
        .isCloseTo(100 - 10 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(box[2]).isCloseTo(50 + ExtractTestPdfs.width(line, 10), within(TOLERANCE));
    assertThat(box[3]).isCloseTo(100, within(TOLERANCE));
  }

  @Test
  void textOutsideTheCropBoxIsKeptWithItsBoxClampedToTheCropBox() throws IOException {
    String inside = "Inside the crop box with enough letters to count";
    String outside = "Outside above and left of the crop box";
    PDRectangle crop = new PDRectangle(100, 100, 400, 600);
    byte[] pdf =
        ExtractTestPdfs.pdf(
            new Page(
                PDRectangle.LETTER,
                crop,
                0,
                List.of(new Text(20, 750, 10, outside), new Text(150, 600, 10, inside))),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result.lines()).hasSize(4);
    JsonNode first = json(result.lines().getFirst());
    assertThat(first.get("text").stringValue()).isEqualTo(outside);
    double[] box = box(result.lines().getFirst());
    assertThat(box[0]).isZero();
    assertThat(box[1]).isZero();
    assertThat(box[2]).isCloseTo(20 + ExtractTestPdfs.width(outside, 10) - 100, within(TOLERANCE));
    assertThat(box[3]).isZero();
  }

  @Test
  void boxValuesAreRoundedToTwoDecimals() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(72.123, 700.456, 11.7, "A".repeat(60))),
            ExtractTestPdfs.headingsPage());

    String line = run(pdf, 50).lines().getFirst();

    assertThat(line).containsPattern("\"bbox\":\\[[0-9]+\\.[0-9]{1,2}(,[0-9]+\\.[0-9]{1,2}){3}\\]");
  }

  @Test
  void controlCharactersBecomeSpacesAndWhitespaceRunsCollapse() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(
                    72,
                    700,
                    12,
                    "  Co\u0001pay\u0002per   visit  FAKE amount line for the plan year  ")),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(json(result.lines().getFirst()).get("text").stringValue())
        .isEqualTo("Co pay per visit FAKE amount line for the plan year");
  }

  @Test
  void aLineOfExactly2000CharactersIsEmitted() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(10, 700, 0.5, "i".repeat(2_000))), ExtractTestPdfs.headingsPage());

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result.exitCode()).isZero();
    assertThat(json(result.lines().getFirst()).get("text").stringValue()).hasSize(2_000);
  }

  @Test
  void aLineOver2000CharactersFailsTheChildWithExit5AndNoOutput() throws IOException {
    byte[] pdf = ExtractTestPdfs.pdf(Page.letter(new Text(10, 700, 0.5, "i".repeat(2_001))));

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result.exitCode()).isEqualTo(TextExtractorMain.UNREADABLE_EXIT);
    assertThat(result.lines()).isEmpty();
  }

  @Test
  void averageOf49CharactersPerPageNeedsOcrAndPrintsNoCells() throws IOException {
    TextExtractorMain.Result result = run(ExtractTestPdfs.lettersPerPage(49, 49), 50);

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines()).containsExactly("needs_ocr");
  }

  @Test
  void averageOf50CharactersPerPagePassesTheScanCheckAndReachesTheSbcCheck() throws IOException {
    TextExtractorMain.Result result = run(ExtractTestPdfs.lettersPerPage(50, 50), 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("not_an_sbc")));
  }

  @Test
  void aBlankPageAmongTextPagesCountsTowardsThePageCountAndHasNoRows() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(20, 700, 8, "Important Questions " + "A".repeat(100))),
            Page.letter(),
            Page.letter(new Text(20, 700, 8, "About these Coverage Examples: " + "A".repeat(29))));

    TextExtractorMain.Result result = run(pdf, 50);

    assertThat(result.lines().stream().map(TextExtractorMainTest::position).toList())
        .containsExactly("1 important_questions 0 0", "3 coverage_examples 0 0");
  }

  @Test
  void aBlankPageThatPullsTheAverageUnder50NeedsOcr() throws IOException {
    TextExtractorMain.Result result = run(ExtractTestPdfs.lettersPerPage(100, 0, 49), 50);

    assertThat(result.lines()).containsExactly("needs_ocr");
  }

  @Test
  void aPdfThatNeedsAUserPasswordIsEncrypted() throws IOException {
    TextExtractorMain.Result result = run(ExtractTestPdfs.encryptedWithUserPassword(), 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("encrypted_pdf")));
  }

  @Test
  void aPdfEncryptedWithAnOwnerPasswordOnlyIsEncrypted() throws IOException {
    TextExtractorMain.Result result = run(SyntheticPdfs.encryptedWithOwnerPasswordOnly(), 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("encrypted_pdf")));
  }

  @Test
  void morePagesThanTheLimitArgumentAreTooManyPages() throws IOException {
    TextExtractorMain.Result result = run(ExtractTestPdfs.textPages(3), 2);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(0, List.of("too_many_pages")));
  }

  @Test
  void exactlyThePageLimitIsExtracted() throws IOException {
    Page text = Page.letter(new Text(20, 700, 8, "A".repeat(60)));
    byte[] pdf = ExtractTestPdfs.pdf(text, text, ExtractTestPdfs.headingsPage());

    TextExtractorMain.Result result = run(pdf, 3);

    assertThat(result.lines()).hasSize(4);
  }

  @Test
  void aFileThatIsNotAPdfFailsTheChildWithExit5() throws IOException {
    TextExtractorMain.Result result = run(SyntheticPdfs.magicBytesThenGarbage(), 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(5, List.of()));
  }

  @Test
  void aPdfWithNoPagesFailsTheChildWithExit5() throws IOException {
    TextExtractorMain.Result result = run(SyntheticPdfs.withoutPages(), 50);

    assertThat(result).isEqualTo(new TextExtractorMain.Result(5, List.of()));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "plain text|plain text",
        "'  leading and trailing  '|leading and trailing",
        "'tab\tand\nnew line'|tab and new line",
        "'no break figure narrow'|no break figure narrow",
        "'c0\u0000\u001fc1\u0080\u009fend'|c0 c1 end",
        "'\u0001\u0085 '|''",
      })
  void cleaningReplacesControlsCollapsesWhitespaceAndTrims(String raw, String expected) {
    assertThat(TextExtractorMain.clean(raw)).isEqualTo(expected);
  }

  @Test
  void shapesAreCollectedOnlyOnPagesWithServicesLines() throws IOException {
    Path file = write(servicesPdf());
    List<Integer> collected = new ArrayList<>();

    TextExtractorMain.Result result =
        TextExtractorMain.run(
            file,
            50,
            page -> {
              collected.add(Math.round(page.getMediaBox().getHeight()) - 792);
              return new ShapeResult.Shapes(List.of());
            });

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines().stream().map(TextExtractorMainTest::position).toList())
        .containsExactly(
            "1 important_questions 0 0",
            "1 important_questions 1 0",
            "2 services 0 0",
            "2 services 1 0",
            "3 services 0 0",
            "4 coverage_examples 0 0",
            "4 coverage_examples 1 0");
    assertThat(collected).containsExactly(2, 3);
  }

  @ParameterizedTest
  @MethodSource("shapeResults")
  void noShapeResultChangesTheOutput(ShapeResult shapes) throws IOException {
    Path file = write(servicesPdf());
    TextExtractorMain.Result expected =
        TextExtractorMain.run(file, 50, page -> new ShapeResult.Shapes(List.of()));

    TextExtractorMain.Result result = TextExtractorMain.run(file, 50, page -> shapes);

    assertThat(result).isEqualTo(expected);
    assertThat(result).isEqualTo(TextExtractorMain.run(file, 50));
  }

  static Stream<ShapeResult> shapeResults() {
    return Stream.of(
        new ShapeResult.Shapes(List.of(new PageShape(1, 2, 3, 4))),
        new ShapeResult.Shapes(List.of()),
        new ShapeResult.TooMany(),
        new ShapeResult.Rotated(),
        new ShapeResult.Failed());
  }

  // Four pages, told apart in the collector by media box height (792 plus the page number).
  private static byte[] servicesPdf() {
    return ExtractTestPdfs.pdf(
        page(
            1,
            new Text(72, 700, 12, "Important Questions Answers Why This Matters: FAKE"),
            new Text(72, 650, 12, "What is the overall deductible? FAKE-500 per person")),
        page(
            2,
            new Text(72, 700, 12, "Common Medical Event Services You May Need FAKE"),
            new Text(72, 650, 12, "Primary care visit to treat an injury FAKE-30 copay")),
        page(3, new Text(72, 700, 12, "Specialist visit FAKE-50 copay after deductible")),
        page(
            4,
            new Text(72, 700, 12, "About these Coverage Examples: FAKE"),
            new Text(72, 650, 12, "Total Example Cost FAKE-12,700")));
  }

  private static Page page(int number, Text... texts) {
    return new Page(new PDRectangle(612, 792 + number), null, 0, List.of(texts));
  }

  private Path write(byte[] pdf) throws IOException {
    return Files.write(dir.resolve("extract-" + UUID.randomUUID() + ".part"), pdf);
  }

  private TextExtractorMain.Result run(byte[] pdf, int maxPages) throws IOException {
    Path file = Files.write(dir.resolve("extract-" + UUID.randomUUID() + ".part"), pdf);
    return TextExtractorMain.run(file, maxPages);
  }

  private static JsonNode json(String line) {
    return JSON.readTree(line);
  }

  private static String position(String line) {
    JsonNode node = json(line);
    return node.get("page").intValue()
        + " "
        + node.get("section").stringValue()
        + " "
        + node.get("row").intValue()
        + " "
        + node.get("col").intValue();
  }

  private static double[] box(String line) {
    JsonNode bbox = json(line).get("bbox");
    return new double[] {
      bbox.get(0).doubleValue(),
      bbox.get(1).doubleValue(),
      bbox.get(2).doubleValue(),
      bbox.get(3).doubleValue()
    };
  }
}
