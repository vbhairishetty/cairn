package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class JobSchedulerTest {

  private static final JobsProperties FAST =
      new JobsProperties(
          Duration.ofMillis(10),
          Duration.ofMinutes(10),
          Duration.ofMinutes(5),
          2,
          Duration.ofSeconds(30),
          true);

  @Test
  void errorEscapingAPollDoesNotStopLaterPolls(CapturedOutput output) {
    ThrowsOnceWorker worker = new ThrowsOnceWorker();
    JobScheduler scheduler = new JobScheduler(worker, FAST);

    scheduler.start();
    try {
      await().atMost(Duration.ofSeconds(10)).until(() -> worker.polls.get() >= 3);
    } finally {
      scheduler.stop();
      worker.close();
    }

    assertThat(output.getAll()).contains("java.lang.StackOverflowError").doesNotContain("ZZ-FAKE");
  }

  /** First poll throws an Error carrying synthetic document text; later polls find nothing. */
  private static final class ThrowsOnceWorker extends JobWorker {

    private final AtomicInteger polls = new AtomicInteger();

    ThrowsOnceWorker() {
      super(new JobRepository(null), List.of(), new RetryPolicy(), Clock.systemUTC(), FAST, "w");
    }

    @Override
    public boolean pollOnce() {
      if (polls.getAndIncrement() == 0) {
        throw new StackOverflowError("ZZ-FAKE-MEMBER-0000 copay text");
      }
      return false;
    }
  }
}
