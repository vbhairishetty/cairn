package app.cairn.jobs.internal;

import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** A movable clock and a scripted extract handler for the jobs integration tests. */
@TestConfiguration(proxyBeanMethods = false)
class JobsTestConfiguration {

  static final Instant START = Instant.parse("2026-11-30T10:00:00Z");

  @Bean
  @Primary
  MutableClock testClock() {
    return new MutableClock(START);
  }

  @Bean
  ScriptedJobHandler scriptedJobHandler() {
    return new ScriptedJobHandler();
  }
}
