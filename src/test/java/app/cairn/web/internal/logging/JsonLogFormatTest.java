package app.cairn.web.internal.logging;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.LogContext;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

/** Runs Spring's structured encoder with the logging settings from application.yml. */
class JsonLogFormatTest {

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private LoggerContext context;
  private Logger logger;

  @BeforeEach
  void setUp() {
    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application.yml"));
    MockEnvironment environment = new MockEnvironment();
    yaml.getObject()
        .forEach((key, value) -> {
          if (key.toString().startsWith("logging.structured.")) {
            environment.setProperty(key.toString(), value.toString());
          }
        });
    String format = environment.getProperty("logging.structured.format.console");
    assertThat(format).as("logging.structured.format.console").isNotBlank();

    context = new LoggerContext();
    context.setMDCAdapter(MDC.getMDCAdapter());
    context.putObject(Environment.class.getName(), environment);
    StructuredLogEncoder encoder = new StructuredLogEncoder();
    encoder.setContext(context);
    encoder.setFormat(format);
    encoder.start();
    OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
    appender.setContext(context);
    appender.setEncoder(encoder);
    appender.setOutputStream(bytes);
    appender.start();
    logger = context.getLogger("app.cairn.test");
    logger.addAppender(appender);
  }

  @AfterEach
  void tearDown() {
    context.stop();
    MDC.clear();
  }

  private List<Map<String, Object>> lines() {
    return bytes
        .toString(StandardCharsets.UTF_8)
        .lines()
        .map(line -> JsonParserFactory.getJsonParser().parseMap(line))
        .toList();
  }

  @Test
  void eachEventIsOneJsonObjectPerLineWithTimestampLevelLoggerAndMessage() {
    logger.info("first {}", "one");
    logger.warn("second");

    assertThat(lines()).hasSize(2);
    assertThat(lines().get(0).get("@timestamp")).isNotNull();
    assertThat(lines().get(0))
        .containsEntry("level", "INFO")
        .containsEntry("logger_name", "app.cairn.test")
        .containsEntry("message", "first one");
    assertThat(lines().get(1)).containsEntry("level", "WARN");
  }

  @Test
  void jobIdAndDocumentIdFromTheLogContextAreWritten() {
    UUID jobId = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    UUID documentId = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

    try (LogContext ignored = LogContext.forJob(jobId, documentId)) {
      logger.info("inside");
    }
    logger.info("outside");

    assertThat(lines().get(0))
        .containsEntry("jobId", jobId.toString())
        .containsEntry("documentId", documentId.toString());
    assertThat(lines().get(1)).doesNotContainKeys("jobId", "documentId");
  }

  @Test
  void messagesAreScrubbedBeforeTheyAreWritten() {
    logger.info("paid $1,500.00 for \"Up to a 90-day supply (retail / mail order)\"");

    assertThat(lines().get(0)).containsEntry("message", "paid [amount] for [text]");
  }

  @Test
  void stackTracesAreWrittenWithoutExceptionMessages() {
    logger.error(
        "failed", new IllegalStateException("Up to a 90-day supply (retail / mail order)"));

    Object trace = lines().get(0).get("stack_trace");
    assertThat(trace).isInstanceOf(String.class);
    assertThat((String) trace)
        .doesNotContain("90-day")
        .startsWith("java.lang.IllegalStateException");
  }
}
