package app.cairn.web.internal.logging;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.LogContext;
import app.cairn.common.Money;
import app.cairn.common.SourceRef;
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
  private MockEnvironment environment;
  private java.util.Properties yamlProperties;

  @BeforeEach
  void setUp() {
    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application.yml"));
    environment = new MockEnvironment();
    yamlProperties = yaml.getObject();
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

  private String yamlProperty(String key) {
    return yamlProperties.getProperty(key);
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

  @Test
  void keyValuePairsHoldingRecordsAreScrubbed() {
    logger
        .atInfo()
        .addKeyValue("amount", Money.of("1500.00"))
        .addKeyValue("source", new SourceRef.Assumption("fake label", "fake source"))
        .addKeyValue("attempts", 3)
        .addKeyValue("code", "needs_ocr")
        .log("event");

    assertThat(lines().get(0))
        .containsEntry("amount", "[money]")
        .containsEntry("source", "[source]")
        .containsEntry("attempts", 3)
        .containsEntry("code", "needs_ocr");
  }

  @Test
  void nestedContextRestoresOuterIds() {
    UUID outerJob = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    UUID outerDocument = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    UUID innerJob = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
    UUID innerDocument = UUID.fromString("00000000-0000-0000-0000-0000000000d2");

    try (LogContext outer = LogContext.forJob(outerJob, outerDocument)) {
      try (LogContext inner = LogContext.forJob(innerJob, innerDocument)) {
        logger.info("inner");
      }
      logger.info("outer again");
    }
    logger.info("none");

    assertThat(lines().get(0)).containsEntry("jobId", innerJob.toString());
    assertThat(lines().get(1))
        .containsEntry("jobId", outerJob.toString())
        .containsEntry("documentId", outerDocument.toString());
    assertThat(lines().get(2)).doesNotContainKeys("jobId", "documentId");
  }

  @Test
  void fileFormatMatchesConsoleFormat() {
    assertThat(environment.getProperty("logging.structured.format.file"))
        .isEqualTo(environment.getProperty("logging.structured.format.console"));
  }

  @Test
  void startupInfoLineIsTurnedOff() {
    // The startup line writes the OS user name and the working directory.
    assertThat(yamlProperty("spring.main.log-startup-info")).isEqualTo("false");
  }

  @Test
  void tomcatDoesNotLogInvalidHostValuesAtInfo() {
    // Tomcat logs the raw Host value of the first parse error at INFO (T-014).
    assertThat(yamlProperty("logging.level.org.apache.coyote.http11.Http11Processor"))
        .isEqualTo("WARN");
  }

  @Test
  void noFrameworkExceptionResolverIsSilenced() {
    // T-014 handles a type mismatch itself, so the T-015 override for it is gone.
    String prefix = "logging.level.org.springframework.web.servlet.mvc.";
    assertThat(yamlProperty(prefix + "support.DefaultHandlerExceptionResolver")).isNull();
    assertThat(yamlProperty(prefix + "annotation.ResponseStatusExceptionResolver")).isNull();
    assertThat(yamlProperty(prefix + "method.annotation.ExceptionHandlerExceptionResolver"))
        .isNull();
  }
}
