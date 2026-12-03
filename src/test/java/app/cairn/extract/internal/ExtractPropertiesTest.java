package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/** Criterion 11: {@code cairn.extract} is a validated record with the card's defaults. */
class ExtractPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesOnly.class)
          .withPropertyValues("cairn.extract.work-dir=/synthetic/data/extract");

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(ExtractProperties.class)
  static class PropertiesOnly {}

  @Test
  void defaultsAreTheCardsValues() {
    runner.run(context -> {
      assertThat(context).hasNotFailed();
      ExtractProperties properties = context.getBean(ExtractProperties.class);
      assertThat(properties.workDir()).isEqualTo(Path.of("/synthetic/data/extract"));
      assertThat(properties.maxHeap()).isEqualTo(DataSize.ofMegabytes(256));
      assertThat(properties.maxOutput()).isEqualTo(DataSize.ofMegabytes(4));
      assertThat(properties.parseTimeout()).isEqualTo(Duration.ofSeconds(30));
    });
  }

  @Test
  void theApplicationDefaultPutsTheWorkFolderInTheDataDirectory() {
    new ApplicationContextRunner()
        .withUserConfiguration(PropertiesOnly.class)
        .withPropertyValues("cairn.documents.data-dir=/synthetic/data")
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .run(context ->
            assertThat(context.getBean(ExtractProperties.class).workDir())
                .isEqualTo(Path.of("/synthetic/data/extract")));
  }

  @Test
  void aMissingWorkFolderStopsStartup() {
    new ApplicationContextRunner()
        .withUserConfiguration(PropertiesOnly.class)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @CsvSource({
    "max-heap, 64MB",
    "max-output, 1MB",
    "max-output, 16MB",
    "parse-timeout, 1s",
    "parse-timeout, 2m"
  })
  void valuesAtTheBoundsAreAccepted(String key, String value) {
    runner
        .withPropertyValues("cairn.extract." + key + "=" + value)
        .run(context -> assertThat(context).hasNotFailed());
  }

  @ParameterizedTest
  @CsvSource({
    "max-heap, 63MB",
    "max-output, 1023KB",
    "max-output, 16385KB",
    "parse-timeout, 999ms",
    "parse-timeout, 121s"
  })
  void valuesOutsideTheBoundsStopStartupNamingTheSetting(String key, String value) {
    runner
        .withPropertyValues("cairn.extract." + key + "=" + value)
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessageContaining("cairn.extract." + key));
  }
}
