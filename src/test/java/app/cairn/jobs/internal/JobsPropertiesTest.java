package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class JobsPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

  @Test
  void defaultsAreAOneSecondPollATenMinuteLeaseAndARunningWorker() {
    runner.run(context -> {
      JobsProperties properties = context.getBean(JobsProperties.class);

      assertThat(properties.pollInterval()).isEqualTo(Duration.ofSeconds(1));
      assertThat(properties.lease()).isEqualTo(Duration.ofMinutes(10));
      assertThat(properties.workerEnabled()).isTrue();
    });
  }

  @Test
  void valuesBindFromConfiguration() {
    runner
        .withPropertyValues(
            "cairn.jobs.poll-interval=250ms",
            "cairn.jobs.lease=5m",
            "cairn.jobs.worker-enabled=false")
        .run(context -> {
          JobsProperties properties = context.getBean(JobsProperties.class);

          assertThat(properties.pollInterval()).isEqualTo(Duration.ofMillis(250));
          assertThat(properties.lease()).isEqualTo(Duration.ofMinutes(5));
          assertThat(properties.workerEnabled()).isFalse();
        });
  }

  @ParameterizedTest(name = "poll-interval={0}, lease={1} is rejected")
  @CsvSource({"0s, 10m", "-1s, 10m", "1s, 0s", "1s, -1m", "10m, 10m", "20m, 10m"})
  void invalidDurationsStopTheContext(String pollInterval, String lease) {
    runner
        .withPropertyValues("cairn.jobs.poll-interval=" + pollInterval, "cairn.jobs.lease=" + lease)
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .hasRootCauseInstanceOf(IllegalArgumentException.class));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(JobsProperties.class)
  static class PropertiesOnly {}
}
