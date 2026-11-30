package app.cairn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * TM-08 for logs: boots the whole app, drives the paths that log, and scans what the console
 * appender wrote. LogPrivacyListener scans the whole test run; this class makes the targeted
 * requests. Failures name the value, never print it.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    // A property no other test sets gives this class its own context, so startup logs are scanned.
    properties = "cairn.test.log-privacy=true")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class LogPrivacyTest {

  private static final Logger LOG = LoggerFactory.getLogger("app.cairn.LogPrivacyTest");

  @Autowired private WebApplicationContext webContext;

  @Test
  void noPersonalValueDocumentTextOrRecordFormReachesTheConsole(CapturedOutput output)
      throws Exception {
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).build();
    // The framework logs a WARN for a path value that is not a UUID (T-013 security S3).
    mvc.perform(get("/api/v1/jobs/{id}", "not-a-uuid")).andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/jobs/{id}", LogPrivacyScan.PROFILE_VALUES.get("fake member id")))
        .andExpect(status().isBadRequest());
    // A value with no spaces or reserved characters, so URL encoding does not change it.
    mvc.perform(get("/api/v1/jobs/{id}", pathSafeDocumentValue()))
        .andExpect(status().isBadRequest());
    logValuesTheWrongWay();

    List<String> found = new ArrayList<>(LogPrivacyScan.offences(output.getAll()));
    if (output.getAll().contains("not-a-uuid")) {
      found.add("malformed path value");
    }

    assertThat(output.getAll()).as("console output was captured").contains("\"@timestamp\"");
    assertThat(found).as("values found in the logs, by name").isEmpty();
  }

  @Test
  void noPersonalValueReachesTheLogsOnAnErrorPath(CapturedOutput output) {
    LOG.error("failed", new IllegalStateException(firstDocumentValue()));

    List<String> found = LogPrivacyScan.offences(output.getAll());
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
    LOG.atInfo()
        .addKeyValue("amount", Money.of("1500.00"))
        .addKeyValue("source", new SourceRef.Assumption("fake label", "fake source"))
        .log("key-value pairs");
    LogPrivacyScan.documentValues().values().forEach(value -> LOG.info("text \"{}\"", value));
    LOG.warn("profile \"{}\"", LogPrivacyScan.PROFILE_VALUES.get("fake person") + " and more text");
  }

  private static String firstDocumentValue() {
    return LogPrivacyScan.documentValues().values().iterator().next();
  }

  private static String pathSafeDocumentValue() {
    return LogPrivacyScan.documentValues().values().stream()
        .filter(value -> value.matches("[A-Za-z0-9$,._-]+"))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("no path-safe golden value"));
  }
}
