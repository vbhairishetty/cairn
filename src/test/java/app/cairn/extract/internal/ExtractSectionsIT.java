package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import app.cairn.extract.CellSection;
import app.cairn.extract.internal.ExtractTestPdfs.Page;
import app.cairn.extract.internal.ExtractTestPdfs.Text;
import app.cairn.jobs.JobErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;

/**
 * T-027 criteria 4 and 5: the real child, started the way production starts it, tags the lines of
 * the three public SBC fixtures with their sections and refuses a brochure. Cell text is checked by
 * containment and never printed. Without a fixture the test skips locally and fails in CI.
 */
class ExtractSectionsIT {

  private static final Path FIXTURES = Path.of("src/test/resources/fixtures/sbc/pdf");
  private static final Map<String, ExtractionResult> RESULTS = new ConcurrentHashMap<>();

  @TempDir static Path dataDir;

  @ParameterizedTest(name = "{0} page {1}: {3}")
  @CsvSource(
      delimiter = '|',
      value = {
        "kaiser-seattle-most-standard-2026|1|City Of Seattle – Most Standard|HEADER",
        "kaiser-seattle-most-standard-2026|1|Important Questions Answers Why This Matters"
            + "|IMPORTANT_QUESTIONS",
        "kaiser-seattle-most-standard-2026|2|Emergency room care|SERVICES",
        "kaiser-seattle-most-standard-2026|4|Excluded Services & Other Covered Services"
            + "|EXCLUDED_SERVICES",
        "kaiser-seattle-most-standard-2026|5|Language Access Services|OTHER",
        "kaiser-seattle-most-standard-2026|6|Peg is Having a Baby|COVERAGE_EXAMPLES",
        "aetna-seattle-most-preventive-2026|1|THE CITY OF SEATTLE - MOST CITY|HEADER",
        "aetna-seattle-most-preventive-2026|3|Emergency room care|SERVICES",
        "aetna-seattle-most-preventive-2026|5|Cosmetic surgery|EXCLUDED_SERVICES",
        "aetna-seattle-most-preventive-2026|7|Total Example Cost|COVERAGE_EXAMPLES",
        "aetna-seattle-most-preventive-2026|8|Assistive Technology|OTHER",
        "premera-standard-ppo-2026|3|Emergency room care|SERVICES",
        "premera-standard-ppo-2026|5|Your Rights to Continue Coverage|OTHER",
        "premera-standard-ppo-2026|6|Managing Joe|COVERAGE_EXAMPLES",
        "premera-standard-ppo-2026|7|Notice of availability and nondiscrimination|OTHER"
      })
  void everyLineContainingTheTextOnThePageIsInTheSection(
      String fixture, int page, String contains, CellSection expected) {
    List<CellSection> sections =
        cells(fixture).stream()
            .filter(cell -> cell.page() == page && cell.text().contains(contains))
            .map(ExtractedCell::section)
            .toList();

    assertThat(sections).as("sections of the matching lines").isNotEmpty().containsOnly(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "kaiser-seattle-most-standard-2026",
        "aetna-seattle-most-preventive-2026",
        "premera-standard-ppo-2026"
      })
  void eachFixtureHasEverySectionAndStartsWithTheHeader(String fixture) {
    List<CellSection> sections = cells(fixture).stream().map(ExtractedCell::section).toList();

    assertThat(sections)
        .contains(
            CellSection.HEADER,
            CellSection.IMPORTANT_QUESTIONS,
            CellSection.SERVICES,
            CellSection.EXCLUDED_SERVICES,
            CellSection.COVERAGE_EXAMPLES,
            CellSection.OTHER);
    assertThat(sections.getFirst()).isEqualTo(CellSection.HEADER);
  }

  @Test
  void aBrochureWithOneRequiredHeadingIsRefusedAsNotAnSbc() {
    byte[] pdf =
        ExtractTestPdfs.pdf(
            Page.letter(
                new Text(72, 700, 12, "FAKE International Student Plan brochure"),
                new Text(72, 650, 12, "About these Coverage Examples:"),
                new Text(72, 600, 12, "Policy maximum FAKE per covered person per year")));

    ExtractionResult result = extractor().extract(UUID.randomUUID(), new ByteArrayInputStream(pdf));

    assertThat(result).isEqualTo(new ExtractionResult.Refused(JobErrorCode.NOT_AN_SBC));
  }

  private static List<ExtractedCell> cells(String fixture) {
    Path pdf = FIXTURES.resolve(fixture + ".pdf");
    // Skips only outside CI; in CI a missing fixture passes the assumption and fails the assertion.
    assumeThat(Files.isRegularFile(pdf) || System.getenv("CI") != null)
        .as("run scripts/fixtures/fetch-sbc-fixtures.sh to fetch the SBC fixtures")
        .isTrue();
    assertThat(pdf).as("the SBC fixtures must be fetched in CI").isRegularFile();
    ExtractionResult result = RESULTS.computeIfAbsent(fixture, name -> extract(pdf));
    assertThat(result).isInstanceOf(ExtractionResult.Cells.class);
    return ((ExtractionResult.Cells) result).cells();
  }

  private static ExtractionResult extract(Path pdf) {
    try (InputStream in = Files.newInputStream(pdf)) {
      return extractor().extract(UUID.randomUUID(), in);
    } catch (IOException e) {
      throw new IllegalStateException("cannot read the fixture", e);
    }
  }

  // The production child and its default limits.
  private static IsolatedTextExtractor extractor() {
    return new IsolatedTextExtractor(
        new ExtractProperties(
            dataDir.resolve("extract"),
            DataSize.ofMegabytes(256),
            DataSize.ofMegabytes(4),
            Duration.ofSeconds(30)),
        50,
        10L * 1024 * 1024,
        TextExtractorMain.class.getName(),
        Path.of(System.getProperty("java.home")),
        handle -> {},
        step -> {});
  }
}
