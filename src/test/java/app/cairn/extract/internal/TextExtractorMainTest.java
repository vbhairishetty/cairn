package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import app.cairn.documents.SyntheticPdfs;
import app.cairn.extract.CellSection;
import app.cairn.extract.internal.ExtractTestPdfs.Page;
import app.cairn.extract.internal.ExtractTestPdfs.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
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

  /** T-028b S4: only the runs of services lines are kept for the table step. */
  @Test
  void onlyTheRunsOfServicesLinesAreKeptForTheTableStep() throws IOException {
    byte[] pdf = tablePdf();
    try (PDDocument document = Loader.loadPDF(pdf)) {
      TextExtractorMain.Stripped stripped = TextExtractorMain.strip(document);
      List<CellSection> sections =
          SectionLocator.locate(
                  stripped.lines().stream()
                      .map(line -> new SectionLocator.Line(line.page(), line.text()))
                      .toList())
              .sections();

      Map<Integer, List<TextRun>> runs = TextExtractorMain.servicesRuns(stripped, sections);

      assertThat(runs.keySet()).containsExactly(1, 2);
      assertThat(runs.get(1)).extracting(TextRun::line).doesNotContain(0).contains(1, 2, 3, 4);
      assertThat(runs.get(2)).extracting(TextRun::line).containsOnly(0);
      assertThat(stripped.runsByPage().get(2)).extracting(TextRun::line).contains(0, 1);
    }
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

  // T-028b criteria 5 and 6: a page whose shapes give no table keeps its line cells.

  @ParameterizedTest
  @MethodSource("refusedShapeResults")
  void aPageWhoseShapesGiveNoTableKeepsItsLineCells(ShapeResult shapes) throws IOException {
    Path file = write(tablePdf());

    TextExtractorMain.Result result = TextExtractorMain.run(file, 50, page -> shapes);

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines().stream().map(TextExtractorMainTest::cell).toList())
        .containsExactlyElementsOf(TABLE_PDF_LINES);
  }

  static Stream<ShapeResult> refusedShapeResults() {
    return Stream.of(
        new ShapeResult.TooMany(),
        new ShapeResult.Rotated(),
        new ShapeResult.Failed(),
        new ShapeResult.Shapes(List.of()),
        new ShapeResult.Shapes(List.of(new PageShape(1, 2, 3, 4))));
  }

  @Test
  void aServicesPageWithADrawnTableIsEmittedCellByCellWithRowsCountedInEmissionOrder()
      throws IOException {
    Path file = write(tablePdf());

    TextExtractorMain.Result result = TextExtractorMain.run(file, 50);

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines().stream().map(TextExtractorMainTest::cell).toList())
        .containsExactly(
            "1 important_questions 0 0 Important Questions Answers FAKE",
            "1 services 1 0 Common Medical Event",
            "1 services 1 1 Services You May Need",
            "1 services 1 2 Network Provider",
            "1 services 1 3 Out-of-Network Provider",
            "1 services 1 4 Limitations",
            "1 services 2 0 If you visit",
            "1 services 2 1 Primary care visit",
            "1 services 2 2 FAKE-15 copay",
            "1 services 2 3 Not covered",
            "1 services 2 4 None",
            "1 services 3 1 Specialist visit",
            "1 services 3 2 FAKE-50 copay",
            "1 services 3 3 Not covered",
            "1 services 3 4 Prior approval",
            "1 services 4 0 Page 1 of 2",
            "2 services 0 0 Important Questions FAKE",
            "2 coverage_examples 1 0 About these Coverage Examples: FAKE");
  }

  @Test
  void aRunRightOfTheTableOnALineWithTableCellsIsPrintedAfterTheTableAsAColumnZeroCell()
      throws IOException {
    Path file = write(tablePdf(List.of(new Text(594, 642, 8, "Pg 2"))));

    TextExtractorMain.Result table = TextExtractorMain.run(file, 50);
    TextExtractorMain.Result lines =
        TextExtractorMain.run(file, 50, page -> new ShapeResult.TooMany());

    assertThat(table.lines().stream().map(TextExtractorMainTest::cell).toList())
        .containsExactly(
            "1 important_questions 0 0 Important Questions Answers FAKE",
            "1 services 1 0 Common Medical Event",
            "1 services 1 1 Services You May Need",
            "1 services 1 2 Network Provider",
            "1 services 1 3 Out-of-Network Provider",
            "1 services 1 4 Limitations",
            "1 services 2 0 If you visit",
            "1 services 2 1 Primary care visit",
            "1 services 2 2 FAKE-15 copay",
            "1 services 2 3 Not covered",
            "1 services 2 4 None",
            "1 services 3 1 Specialist visit",
            "1 services 3 2 FAKE-50 copay",
            "1 services 3 3 Not covered",
            "1 services 3 4 Prior approval",
            "1 services 4 0 Pg 2",
            "1 services 5 0 Page 1 of 2",
            "2 services 0 0 Important Questions FAKE",
            "2 coverage_examples 1 0 About these Coverage Examples: FAKE");
    assertThat(servicesWords(table)).isEqualTo(servicesWords(lines));
  }

  /**
   * T-028b S1: an in-network value ending 2 points left of a boundary and an out-of-network value
   * starting 3 points right of it are one run (gap 5 points), so the page must keep its lines.
   */
  @Test
  void aRunStraddlingAColumnBoundaryKeepsThePagesLinesByteForByte() throws IOException {
    double inNetworkEnd = 370 - 2;
    Path file =
        write(
            tablePdf(
                List.of(
                    new Text(inNetworkEnd - ExtractTestPdfs.width("FAKE-15", 8), 642, 8, "FAKE-15"),
                    new Text(373, 642, 8, "FAKE-60")),
                List.of("FAKE-15 copay", "Not covered")));

    TextExtractorMain.Result result = TextExtractorMain.run(file, 50);
    TextExtractorMain.Result lines =
        TextExtractorMain.run(file, 50, page -> new ShapeResult.TooMany());

    assertThat(result).isEqualTo(lines);
    assertThat(result.lines().stream().map(TextExtractorMainTest::cell).toList())
        .contains("1 services 2 0 If you visit Primary care visit FAKE-15 FAKE-60 None");
  }

  @Test
  void aTableCellsBoxIsTheUnionOfItsRuns() throws IOException {
    TextExtractorMain.Result result = TextExtractorMain.run(write(tablePdf()), 50);

    String line =
        result.lines().stream()
            .filter(l -> json(l).get("text").stringValue().equals("Primary care visit"))
            .findFirst()
            .orElseThrow();
    double[] box = box(line);
    assertThat(box[0]).isCloseTo(135, within(TOLERANCE));
    assertThat(box[1])
        .isCloseTo(792 - 642 - 8 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(box[2])
        .isCloseTo(135 + ExtractTestPdfs.width("Primary care visit", 8), within(TOLERANCE));
    assertThat(box[3]).isCloseTo(792 - 642, within(TOLERANCE));
  }

  @Test
  void theTableAndTheLinesCarryTheSameWordsOnTheServicesPage() throws IOException {
    Path file = write(tablePdf());

    TextExtractorMain.Result table = TextExtractorMain.run(file, 50);
    TextExtractorMain.Result lines =
        TextExtractorMain.run(file, 50, page -> new ShapeResult.TooMany());

    assertThat(servicesWords(table)).isNotEmpty().isEqualTo(servicesWords(lines));
    assertThat(table.lines()).isNotEqualTo(lines.lines());
  }

  // T-028b criterion 1: runs.

  @Test
  void aLineSplitsIntoRunsAtGapsOverSixPointsAndKeepsItsLineCell() throws IOException {
    String first = "Alpha beta";
    double gamma = 72 + ExtractTestPdfs.width(first, 10) + 5.5;
    double delta = gamma + ExtractTestPdfs.width("gamma", 10) + 6.5;
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 10, first),
                new Text(gamma, 700, 10, "gamma"),
                new Text(delta, 700, 10, "delta")),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Stripped stripped = strip(pdf, 6);

    assertThat(stripped.lines().getFirst().text()).isEqualTo("Alpha beta gamma delta");
    assertThat(stripped.runsByPage().get(1))
        .extracting(TextRun::line, TextRun::text)
        .containsExactly(tuple(0, "Alpha beta gamma"), tuple(0, "delta"));
    TextRun run = stripped.runsByPage().get(1).getLast();
    assertThat(run.x0()).isCloseTo(delta, within(TOLERANCE));
    assertThat(run.x1()).isCloseTo(delta + ExtractTestPdfs.width("delta", 10), within(TOLERANCE));
    assertThat(run.y0())
        .isCloseTo(92 - 10 * ExtractTestPdfs.GLYPH_HEIGHT_PER_POINT, within(TOLERANCE));
    assertThat(run.y1()).isCloseTo(92, within(TOLERANCE));
  }

  /**
   * Helvetica's x, y, z, v and s are 500 units wide, so at 8 points each is exactly 4.0 points and
   * every position here is exact in float: "xyz" from 72 ends at 84.0, so the gaps are 6.0 and
   * 6.0078125 (6 plus 1/128).
   */
  @Test
  void aGapOfExactlySixPointsKeepsOneRunAndAGapJustOverSplits() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 8, "xyz"),
                new Text(90, 700, 8, "vxs"),
                new Text(72, 650, 8, "xyz"),
                new Text(90.0078125, 650, 8, "vxs")),
            ExtractTestPdfs.headingsPage());

    assertThat(strip(pdf, 6).runsByPage().get(1))
        .extracting(TextRun::line, TextRun::text)
        .containsExactly(tuple(0, "xyz vxs"), tuple(1, "xyz"), tuple(1, "vxs"));
  }

  @ParameterizedTest
  @CsvSource({"5, 3", "7, 1"})
  void theRunSplitIsAParameterOfTheStripStep(double split, int runs) throws IOException {
    double second = 72 + ExtractTestPdfs.width("one", 10) + 5.5;
    double third = second + ExtractTestPdfs.width("two", 10) + 6.5;
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 10, "one"),
                new Text(second, 700, 10, "two"),
                new Text(third, 700, 10, "three")),
            ExtractTestPdfs.headingsPage());

    assertThat(strip(pdf, split).runsByPage().get(1)).hasSize(runs);
  }

  @Test
  void twoFontSizesOnOneLineCloseTogetherAreOneRun() throws IOException {
    double second = 72 + ExtractTestPdfs.width("FAKE-15", 8) + 3;
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(72, 700, 8, "FAKE-15"), new Text(second, 700, 11, "copay")),
            ExtractTestPdfs.headingsPage());

    assertThat(strip(pdf, 6).runsByPage().get(1))
        .extracting(TextRun::text)
        .containsExactly("FAKE-15 copay");
  }

  @Test
  void runTextIsCleanedLikeLineText() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(new Text(72, 700, 12, "  Co\u0001pay\u0002per visit FAKE  ")),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Stripped stripped = strip(pdf, 6);

    assertThat(stripped.runsByPage().get(1))
        .extracting(TextRun::text)
        .containsExactly("Co pay per visit FAKE");
    assertThat(stripped.lines().getFirst().text()).isEqualTo("Co pay per visit FAKE");
  }

  @Test
  void runsCarryTheRowOfTheirLineCell() throws IOException {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 12, "First line FAKE"),
                new Text(72, 680, 12, "\u0001 \u0002"),
                new Text(72, 660, 12, "Second line FAKE")),
            ExtractTestPdfs.headingsPage());

    TextExtractorMain.Stripped stripped = strip(pdf, 6);

    assertThat(stripped.lines().stream().filter(c -> c.page() == 1).map(ExtractedCell::text))
        .containsExactly("First line FAKE", "Second line FAKE");
    assertThat(stripped.runsByPage().get(1))
        .extracting(TextRun::line, TextRun::text)
        .containsExactly(tuple(0, "First line FAKE"), tuple(1, "Second line FAKE"));
    assertThat(stripped.runsByPage().get(2)).extracting(TextRun::line).containsExactly(0, 1);
  }

  private TextExtractorMain.Stripped strip(byte[] pdf, double split) throws IOException {
    try (PDDocument document = Loader.loadPDF(pdf)) {
      return TextExtractorMain.strip(document, split);
    }
  }

  private static final List<String> TABLE_PDF_LINES =
      List.of(
          "1 important_questions 0 0 Important Questions Answers FAKE",
          "1 services 1 0 Common Medical Event Services You May Need Network Provider"
              + " Out-of-Network Provider Limitations",
          "1 services 2 0 If you visit Primary care visit FAKE-15 copay Not covered None",
          "1 services 3 0 Specialist visit FAKE-50 copay Not covered Prior approval",
          "1 services 4 0 Page 1 of 2",
          "2 services 0 0 Important Questions FAKE",
          "2 coverage_examples 1 0 About these Coverage Examples: FAKE");

  // A services page with a five-column table drawn as filled rectangles, then the headings page.
  private static byte[] tablePdf() {
    return tablePdf(List.of());
  }

  private static byte[] tablePdf(List<Text> extra) {
    return tablePdf(extra, List.of());
  }

  // The table PDF with extra texts, and without the texts whose content is in {@code drop}.
  private static byte[] tablePdf(List<Text> extra, List<String> drop) {
    double[] xs = {30, 130, 250, 370, 490, 590};
    double[] ys = {700, 660, 630, 600};
    List<ExtractTestPdfs.Rect> rectangles = new ArrayList<>();
    for (int r = 0; r + 1 < ys.length; r++) {
      for (int c = 0; c + 1 < xs.length; c++) {
        rectangles.add(
            new ExtractTestPdfs.Rect(xs[c], ys[r + 1], xs[c + 1] - xs[c], ys[r] - ys[r + 1]));
      }
    }
    List<Text> texts =
        new ArrayList<>(
            List.of(
                new Text(72, 740, 8, "Important Questions Answers FAKE"),
                new Text(35, 680, 8, "Common Medical Event"),
                new Text(135, 680, 8, "Services You May Need"),
                new Text(255, 680, 8, "Network Provider"),
                new Text(375, 680, 8, "Out-of-Network Provider"),
                new Text(495, 680, 8, "Limitations"),
                new Text(35, 642, 8, "If you visit"),
                new Text(135, 642, 8, "Primary care visit"),
                new Text(255, 642, 8, "FAKE-15 copay"),
                new Text(375, 642, 8, "Not covered"),
                new Text(495, 642, 8, "None"),
                new Text(135, 612, 8, "Specialist visit"),
                new Text(255, 612, 8, "FAKE-50 copay"),
                new Text(375, 612, 8, "Not covered"),
                new Text(495, 612, 8, "Prior approval"),
                new Text(500, 100, 8, "Page 1 of 2")));
    texts.removeIf(text -> drop.contains(text.content()));
    texts.addAll(extra);
    return ExtractTestPdfs.pdfWithRectangles(
        rectangles, new Page(PDRectangle.LETTER, null, 0, texts), ExtractTestPdfs.headingsPage());
  }

  // Every word of the services cells on page 1, sorted.
  private static List<String> servicesWords(TextExtractorMain.Result result) {
    return result.lines().stream()
        .map(TextExtractorMainTest::json)
        .filter(n -> n.get("page").intValue() == 1)
        .filter(n -> n.get("section").stringValue().equals("services"))
        .flatMap(n -> Arrays.stream(n.get("text").stringValue().split(" ")))
        .sorted()
        .toList();
  }

  private static String cell(String line) {
    return position(line) + " " + json(line).get("text").stringValue();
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
