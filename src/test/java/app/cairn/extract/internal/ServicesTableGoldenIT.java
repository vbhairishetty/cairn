package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.extract.internal.ServicesTableFixtures.Continuation;
import app.cairn.extract.internal.ServicesTableFixtures.ServiceRow;
import app.cairn.extract.internal.ServicesTableFixtures.Table;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * T-028b criterion 7: for each public SBC fixture, the real child prints its services table as 30
 * service rows that match the hand-checked expectation file, and every network cell equals the
 * golden {@code source.text}. The child's output is parsed by the production parser. Text is
 * compared, never printed. Without a fixture the test skips locally and fails in CI.
 */
class ServicesTableGoldenIT {

  @TempDir Path dataDir;

  @ParameterizedTest(name = "{0}")
  @MethodSource("fixtures")
  void theChildPrintsTheServicesTableOfTheExpectationFile(String fixture) throws Exception {
    Path pdf = ServicesTableFixtures.pdf(fixture);
    JsonNode expected = ServicesTableFixtures.expectation(fixture);
    JsonNode golden = ServicesTableFixtures.golden(fixture);

    byte[] output = ServicesTableFixtures.childOutput(dataDir, pdf);

    ExtractionResult.Cells cells = (ExtractionResult.Cells) ExtractorOutputParser.parse(output, 50);
    Table table = ServicesTableFixtures.table(ServicesTableFixtures.servicesCells(cells.cells()));
    int in = expected.get("network_columns").get("in_network").intValue();
    int out = expected.get("network_columns").get("out_of_network").intValue();
    assertThat(table.rows()).hasSize(30).hasSameSizeAs(list(expected.get("rows")));
    for (int i = 0; i < table.rows().size(); i++) {
      ServiceRow row = table.rows().get(i);
      JsonNode want = expected.get("rows").get(i);
      assertThat(row.page()).as("page of row %d", i).isEqualTo(want.get("page").intValue());
      assertThat(row.cells().get(1))
          .as("service text of row %d", i)
          .isEqualTo(want.get("service_text").stringValue());
      assertThat(row.cells().get(in))
          .as("in-network text of row %d", i)
          .isEqualTo(want.get("in_network").stringValue());
      assertThat(row.cells().get(out))
          .as("out-of-network text of row %d", i)
          .isEqualTo(want.get("out_of_network").stringValue());
      if (want.has("limitations")) {
        assertThat(row.cells().get(Math.max(in, out) + 1))
            .as("limitations text of row %d", i)
            .isEqualTo(want.get("limitations").stringValue());
      }
      for (JsonNode service : want.get("services")) {
        assertThat(row.cells().get(in))
            .as("golden in-network text of row %d", i)
            .isEqualTo(
                ServicesTableFixtures.goldenText(golden, service.stringValue(), "in_network"));
        assertThat(row.cells().get(out))
            .as("golden out-of-network text of row %d", i)
            .isEqualTo(
                ServicesTableFixtures.goldenText(golden, service.stringValue(), "out_of_network"));
      }
    }
    List<Continuation> continuations = new ArrayList<>();
    for (JsonNode cell : expected.get("continuations")) {
      continuations.add(
          new Continuation(
              cell.get("page").intValue(),
              cell.get("col").intValue(),
              cell.get("text").stringValue()));
    }
    assertThat(table.continuations()).isEqualTo(continuations);
  }

  static List<String> fixtures() {
    return ServicesTableFixtures.NAMES;
  }

  private static List<JsonNode> list(JsonNode array) {
    List<JsonNode> items = new ArrayList<>();
    array.forEach(items::add);
    return items;
  }
}
