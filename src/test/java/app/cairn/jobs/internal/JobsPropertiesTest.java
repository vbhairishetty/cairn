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
  void defaultsAreAOneSecondPollATenMinuteLeaseAFiveMinuteHandlerLimitAndARunningWorker() {
    runner.run(context -> {
      JobsProperties properties = context.getBean(JobsProperties.class);

      assertThat(properties.pollInterval()).isEqualTo(Duration.ofSeconds(1));
      assertThat(properties.lease()).isEqualTo(Duration.ofMinutes(10));
      assertThat(properties.handlerTimeout()).isEqualTo(Duration.ofMinutes(5));
      assertThat(properties.maxStuckHandlers()).isEqualTo(2);
      assertThat(properties.stopWait()).isEqualTo(Duration.ofSeconds(30));
      assertThat(properties.workerEnabled()).isTrue();
    });
  }

  @Test
  void valuesBindFromConfiguration() {
    runner
        .withPropertyValues(
            "cairn.jobs.poll-interval=250ms",
            "cairn.jobs.lease=5m",
            "cairn.jobs.handler-timeout=90s",
            "cairn.jobs.max-stuck-handlers=4",
            "cairn.jobs.stop-wait=5s",
            "cairn.jobs.worker-enabled=false")
        .run(context -> {
          JobsProperties properties = context.getBean(JobsProperties.class);

          assertThat(properties.pollInterval()).isEqualTo(Duration.ofMillis(250));
          assertThat(properties.lease()).isEqualTo(Duration.ofMinutes(5));
          assertThat(properties.handlerTimeout()).isEqualTo(Duration.ofSeconds(90));
          assertThat(properties.maxStuckHandlers()).isEqualTo(4);
          assertThat(properties.stopWait()).isEqualTo(Duration.ofSeconds(5));
          assertThat(properties.workerEnabled()).isFalse();
        });
  }

  @ParameterizedTest(name = "poll-interval={0}, lease={1}, handler-timeout={2} is rejected")
  @CsvSource({
    "0s, 10m, 5m",
    "-1s, 10m, 5m",
    "1s, 0s, 5m",
    "1s, -1m, 5m",
    "10m, 10m, 5m",
    "20m, 10m, 5m",
    "1s, 10m, 0s",
    "1s, 10m, -1s",
    "1s, 10m, 10m",
    "1s, 10m, 11m"
  })
  void invalidDurationsStopTheContext(String pollInterval, String lease, String handlerTimeout) {
    runner
        .withPropertyValues(
            "cairn.jobs.poll-interval=" + pollInterval,
            "cairn.jobs.lease=" + lease,
            "cairn.jobs.handler-timeout=" + handlerTimeout)
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .hasRootCauseInstanceOf(IllegalArgumentException.class));
  }

  @ParameterizedTest(name = "{0} is rejected")
  @CsvSource({
    "cairn.jobs.max-stuck-handlers=0",
    "cairn.jobs.max-stuck-handlers=-1",
    "cairn.jobs.stop-wait=0s",
    "cairn.jobs.stop-wait=-1s"
  })
  void invalidStuckCapOrStopWaitStopsTheContext(String setting) {
    runner
        .withPropertyValues(setting)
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
