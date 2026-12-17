package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import app.cairn.extract.CellSection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The public SBC fixtures, their services-table expectation files (T-028b criterion 7), and the
 * table rows read back from cells. Fixture text is compared, never printed.
 */
final class ServicesTableFixtures {

  static final Path FIXTURES = Path.of("src/test/resources/fixtures/sbc");
  static final List<String> NAMES =
      List.of(
          "kaiser-seattle-most-standard-2026",
          "aetna-seattle-most-preventive-2026",
          "premera-standard-ppo-2026");

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ServicesTableFixtures() {}

  /** One cell placed on a page, from the child's output or from the reader. */
  record Placed(int page, int row, int col, String text) {}

  /** One service row: its page and its text by column. */
  record ServiceRow(int page, Map<Integer, String> cells) {}

  /** One cell of a continuation row. */
  record Continuation(int page, int col, String text) {}

  /** The service rows and continuation cells of every table page, in page and row order. */
  record Table(List<ServiceRow> rows, List<Continuation> continuations) {}

  /**
   * The fixture PDF. Skips only outside CI; in CI a missing fixture passes the assumption and fails
   * the assertion.
   */
  static Path pdf(String name) {
    Path pdf = FIXTURES.resolve("pdf").resolve(name + ".pdf");
    assumeThat(Files.isRegularFile(pdf) || System.getenv("CI") != null)
        .as("run scripts/fixtures/fetch-sbc-fixtures.sh to fetch the SBC fixtures")
        .isTrue();
    assertThat(pdf).as("the SBC fixtures must be fetched in CI").isRegularFile();
    return pdf;
  }

  /** The expectation file, checked against its schema before it is used. */
  static JsonNode expectation(String name) {
    JsonNode schema = JSON.readTree(FIXTURES.resolve("services-table.schema.json").toFile());
    JsonNode file = JSON.readTree(FIXTURES.resolve(name + ".services-table.json").toFile());
    assertThat(new JsonSchemaSubset(schema).errors(file)).as("schema errors").isEmpty();
    assertThat(file.get("fixture").stringValue()).isEqualTo(name + ".pdf");
    return file;
  }

  static JsonNode golden(String name) {
    return JSON.readTree(FIXTURES.resolve(name + ".golden.json").toFile());
  }

  /** The golden source text of a service in a network. */
  static String goldenText(JsonNode golden, String service, String network) {
    for (JsonNode rule : golden.get("cost_rules")) {
      if (rule.get("service").stringValue().equals(service)
          && rule.get("network").stringValue().equals(network)) {
        return rule.get("source").get("text").stringValue();
      }
    }
    throw new AssertionError("no golden rule for a service of the expectation file");
  }

  /** The output of the production child, started the way production starts it. */
  static byte[] childOutput(Path dataDir, Path pdf) throws Exception {
    IsolatedTextExtractor extractor =
        new IsolatedTextExtractor(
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
    Path file =
        Files.copy(
            pdf, dataDir.resolve("extract").resolve("extract-" + UUID.randomUUID() + ".part"));
    Process process = extractor.processBuilder(file).start();
    try {
      process.getOutputStream().close();
      byte[] output = process.getInputStream().readAllBytes();
      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isZero();
      return output;
    } finally {
      process.destroyForcibly().waitFor();
    }
  }

  /**
   * Reads the tables back from placed services cells. A page is a table page when any of its cells
   * has a column of 1 or more; its table starts at the title row (the row whose service cell is
   * "Services You May Need"), may go on with one continuation row (no service cell), and then has
   * one row per service cell. Rows after those are the lines outside the table.
   */
  static Table table(List<Placed> cells) {
    Map<Integer, Map<Integer, Map<Integer, String>>> pages = new TreeMap<>();
    for (Placed cell : cells) {
      pages
          .computeIfAbsent(cell.page(), page -> new TreeMap<>())
          .computeIfAbsent(cell.row(), row -> new LinkedHashMap<>())
          .put(cell.col(), cell.text());
    }
    List<ServiceRow> rows = new ArrayList<>();
    List<Continuation> continuations = new ArrayList<>();
    for (Map.Entry<Integer, Map<Integer, Map<Integer, String>>> page : pages.entrySet()) {
      List<Map<Integer, String>> pageRows = new ArrayList<>(page.getValue().values());
      int title = -1;
      for (int i = 0; i < pageRows.size() && title < 0; i++) {
        String service = pageRows.get(i).get(1);
        if (service != null && SectionLocator.normalize(service).equals("servicesyoumayneed")) {
          title = i;
        }
      }
      if (title < 0) {
        continue;
      }
      int next = title + 1;
      if (next < pageRows.size() && !pageRows.get(next).containsKey(1)) {
        for (Map.Entry<Integer, String> cell : pageRows.get(next).entrySet()) {
          continuations.add(new Continuation(page.getKey(), cell.getKey(), cell.getValue()));
        }
        next++;
      }
      while (next < pageRows.size() && pageRows.get(next).containsKey(1)) {
        rows.add(new ServiceRow(page.getKey(), pageRows.get(next)));
        next++;
      }
    }
    return new Table(rows, continuations);
  }

  /** The services cells of parsed child output. */
  static List<Placed> servicesCells(List<ExtractedCell> cells) {
    return cells.stream()
        .filter(cell -> cell.section() == CellSection.SERVICES)
        .map(cell -> new Placed(cell.page(), cell.row(), cell.col(), cell.text()))
        .toList();
  }
}
