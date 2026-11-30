package app.cairn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * TM-08 for logs: boots the whole app, drives the paths that log, and scans what the console
 * appender wrote. This class scans its own output only. Failures name the value, never print it.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    // A property no other test sets gives this class its own context, so startup logs are scanned.
    properties = "cairn.test.log-privacy=true")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class LogPrivacyTest {

  private static final Path GOLDEN =
      Path.of("src/test/resources/fixtures/sbc/kaiser-seattle-most-standard-2026.golden.json");
  private static final Logger LOG = LoggerFactory.getLogger("app.cairn.LogPrivacyTest");

  // Obviously fake profile values.
  private static final Map<String, String> PROFILE_VALUES =
      Map.of(
          "fake member id", "FAKE-MEMBER-000-TESTONLY",
          "fake person", "Testy McFakeperson",
          "fake birth date", "1900-01-01");

  private static final List<String> PRINT_FORMS =
      List.of("Money[amount=", "DocumentCell[", "UserEntered[", "Assumption[", "Computed[");

  private static Map<String, String> documentValues;

  @Autowired private WebApplicationContext webContext;

  @BeforeAll
  static void loadGoldenValues() throws IOException {
    String json = Files.readString(GOLDEN);
    documentValues = new LinkedHashMap<>();
    collect(JsonParserFactory.getJsonParser().parseMap(json), documentValues, new int[] {0});
    assertThat(documentValues).as("golden source values found").isNotEmpty();
  }

  // Every source.text longer than 20 characters, and every dollar amount of 4 or more characters.
  private static void collect(Object node, Map<String, String> found, int[] index) {
    if (node instanceof Map<?, ?> map) {
      Object source = map.get("source");
      if (source instanceof Map<?, ?> sourceMap && sourceMap.get("text") instanceof String text) {
        if (text.length() > 20 || (text.startsWith("$") && text.length() >= 4)) {
          found.put("golden source.text #" + index[0]++, text);
        }
      }
      map.values().forEach(child -> collect(child, found, index));
    } else if (node instanceof List<?> list) {
      list.forEach(child -> collect(child, found, index));
    }
  }

  @Test
  void noPersonalValueDocumentTextOrRecordFormReachesTheConsole(CapturedOutput output)
      throws Exception {
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).build();
    // The framework logs a WARN for a path value that is not a UUID (T-013 security S3).
    mvc.perform(get("/api/v1/jobs/{id}", "not-a-uuid")).andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/jobs/{id}", PROFILE_VALUES.get("fake member id")))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/jobs/{id}", documentValues.values().iterator().next()))
        .andExpect(status().isBadRequest());
    logValuesTheWrongWay();

    List<String> found = new ArrayList<>();
    String text = output.getAll();
    PRINT_FORMS.forEach(form -> flag(text, form, "record form " + form, found));
    PROFILE_VALUES.forEach((name, value) -> flag(text, value, "profile value: " + name, found));
    documentValues.forEach((name, value) -> flag(text, value, name, found));
    flag(text, "not-a-uuid", "malformed path value", found);

    assertThat(output.getAll()).as("console output was captured").contains("\"@timestamp\"");
    assertThat(found).as("values found in the logs, by name").isEmpty();
  }

  @Test
  void noPersonalValueReachesTheLogsOnAnErrorPath(CapturedOutput output) {
    String fixtureText = documentValues.values().iterator().next();

    LOG.error("failed", new IllegalStateException(fixtureText));

    List<String> found = new ArrayList<>();
    flag(output.getAll(), fixtureText, "exception message", found);
    assertThat(found).as("values found in the logs, by name").isEmpty();
  }

  // Each call is something code must not do. The scrubber is the fallback under test.
  private void logValuesTheWrongWay() {
    LOG.info("cell {}", new SourceRef.DocumentCell(UUID.randomUUID()));
    LOG.info("entered {}", new SourceRef.UserEntered("premium", Instant.EPOCH));
    LOG.info("assumed {}", new SourceRef.Assumption("fake label", "fake source"));
    LOG.info(
        "computed {}",
        new SourceRef.Computed(List.of(new SourceRef.DocumentCell(UUID.randomUUID()))));
    LOG.info("paid {}", Money.of("1500.00"));
    documentValues.values().forEach(value -> LOG.info("text \"{}\"", value));
    LOG.warn("profile \"{}\"", PROFILE_VALUES.get("fake person") + " and more text");
  }

  private static void flag(String text, String value, String name, List<String> found) {
    if (text.contains(value)) {
      found.add(name);
    }
  }
}
