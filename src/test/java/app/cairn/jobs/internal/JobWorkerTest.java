package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.jobs.JobHandler;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobWorkerTest {

  private final JobsProperties properties =
      new JobsProperties(
          Duration.ofSeconds(1),
          Duration.ofMinutes(10),
          Duration.ofMinutes(5),
          2,
          Duration.ofSeconds(30),
          true);

  @Test
  void twoHandlersForTheSameTypeStopStartup() {
    List<JobHandler> handlers = List.of(new ScriptedJobHandler(), new ScriptedJobHandler());

    assertThatThrownBy(() ->
            new JobWorker(
                new JobRepository(null),
                handlers,
                new RetryPolicy(),
                Clock.systemUTC(),
                properties,
                "worker-test"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("extract");
  }
}
