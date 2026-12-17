package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** T-028b decision Q5: the test-only schema checker accepts the files and rejects broken copies. */
class JsonSchemaSubsetTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Path FIXTURES = Path.of("src/test/resources/fixtures/sbc");

  @ParameterizedTest
  @ValueSource(
      strings = {
        "kaiser-seattle-most-standard-2026",
        "aetna-seattle-most-preventive-2026",
        "premera-standard-ppo-2026"
      })
  void everyExpectationFileIsValid(String fixture) {
    JsonNode file = JSON.readTree(FIXTURES.resolve(fixture + ".services-table.json").toFile());

    assertThat(checker().errors(file)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("brokenCopies")
  void aBrokenCopyIsRejected(String name, Consumer<ObjectNode> breakIt) {
    ObjectNode copy = kaiser();
    breakIt.accept(copy);

    assertThat(checker().errors(copy)).isNotEmpty();
  }

  static Stream<Arguments> brokenCopies() {
    return Stream.of(
        broken("unknown top-level property", f -> f.put("extra", 1)),
        broken("unknown row property", f -> row(f).put("note", "x")),
        broken("missing in_network", f -> row(f).remove("in_network")),
        broken("empty services", f -> row(f).putArray("services")),
        broken("duplicate services", f -> ((ArrayNode) row(f).get("services")).add("primary_care")),
        broken("untrimmed text", f -> row(f).put("service_text", " x")),
        broken("empty text", f -> row(f).put("in_network", "")),
        broken("text over 2000", f -> row(f).put("in_network", "x".repeat(2_001))),
        broken("string col", f -> continuation(f).put("col", "4")),
        broken(
            "network column 7", f -> ((ObjectNode) f.get("network_columns")).put("in_network", 7)),
        broken("page 0", f -> row(f).put("page", 0)),
        broken("no rows", f -> f.putArray("rows")),
        broken("bad fixture name", f -> f.put("fixture", "../x.pdf")),
        broken("missing continuations", f -> f.remove("continuations")));
  }

  @Test
  void aSchemaWithAKeywordTheCheckerDoesNotKnowIsRefused() {
    ObjectNode schema =
        (ObjectNode) JSON.readTree(FIXTURES.resolve("services-table.schema.json").toFile());
    ((ObjectNode) schema.get("properties").get("fixture")).put("format", "uri");

    assertThatThrownBy(() -> new JsonSchemaSubset(schema))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aSchemaOfAnotherDraftIsRefused() {
    ObjectNode schema =
        (ObjectNode) JSON.readTree(FIXTURES.resolve("services-table.schema.json").toFile());
    schema.put("$schema", "http://json-schema.org/draft-07/schema#");

    assertThatThrownBy(() -> new JsonSchemaSubset(schema))
        .isInstanceOf(IllegalArgumentException.class);
  }

  static JsonSchemaSubset checker() {
    return new JsonSchemaSubset(
        JSON.readTree(FIXTURES.resolve("services-table.schema.json").toFile()));
  }

  private static Arguments broken(String name, Consumer<ObjectNode> breakIt) {
    return Arguments.of(name, breakIt);
  }

  private static ObjectNode kaiser() {
    return (ObjectNode)
        JSON.readTree(
            FIXTURES.resolve("kaiser-seattle-most-standard-2026.services-table.json").toFile());
  }

  private static ObjectNode row(ObjectNode file) {
    return (ObjectNode) file.get("rows").get(0);
  }

  private static ObjectNode continuation(ObjectNode file) {
    return (ObjectNode) file.get("continuations").get(0);
  }
}
