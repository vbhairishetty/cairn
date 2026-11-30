package app.cairn.jobs.internal;

import static app.cairn.jobs.internal.JobsTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

/** TM-18: handler calls that ignore their interrupt cannot pile up threads or hide from idle. */
@JobsIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class JobWorkerResilienceSecurityTest {

  private static final JobsProperties SHORT_LIMIT_CAP_TWO =
      new JobsProperties(
          Duration.ofSeconds(1),
          Duration.ofMinutes(10),
          Duration.ofMillis(100),
          2,
          Duration.ofSeconds(1),
          false);

  @Autowired private JobQueue jobs;
  @Autowired private JobRepository repository;
  @Autowired private MutableClock clock;
  @Autowired private JdbcClient jdbc;

  private final StubbornJobHandler handler = new StubbornJobHandler();
  private JobWorker worker;

  @BeforeEach
  void cleanQueue() {
    jdbc.sql("delete from jobs.job").update();
    clock.set(START);
    worker =
        new JobWorker(
            repository,
            List.of(handler),
            new RetryPolicy(),
            clock,
            SHORT_LIMIT_CAP_TWO,
            "worker-resilience");
  }

  @AfterEach
  void releaseStuckThreads() {
    handler.release();
    await().atMost(Duration.ofSeconds(10)).until(() -> handler.running() == 0);
    worker.close();
  }

  @Test
  void eachTimedOutJobFailsWithParseTimeoutAfterOneAttempt() {
    UUID document = UUID.randomUUID();
    UUID id = jobs.enqueue(JobType.EXTRACT, document);

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, document, JobStatus.FAILED, 1, JobErrorCode.PARSE_TIMEOUT));
  }

  @Test
  void stuckCallsAtTheCapStopClaimingAndHoldNoMoreThreads(CapturedOutput output) {
    enqueueSpacedJobs(4);
    worker.pollOnce();
    worker.pollOnce();

    boolean third = worker.pollOnce();
    boolean fourth = worker.pollOnce();

    assertThat(third).isFalse();
    assertThat(fourth).isFalse();
    assertThat(handler.running()).isEqualTo(2);
    assertThat(handler.calls()).isEqualTo(2);
    assertThat(queuedUnattempted()).isEqualTo(2);
    assertThat(output.getAll().split("job handler calls stuck count=2", -1)).hasSize(2);
  }

  @Test
  void releasingStuckCallsLetsClaimingResume() {
    enqueueSpacedJobs(3);
    worker.pollOnce();
    worker.pollOnce();
    handler.release();
    await().atMost(Duration.ofSeconds(10)).until(() -> handler.running() == 0);

    boolean worked = worker.pollOnce();

    assertThat(worked).isTrue();
    assertThat(handler.calls()).isEqualTo(3);
    assertThat(
            jdbc.sql("select count(*) from jobs.job where status = 'done'")
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void awaitIdleWaitsForATimedOutCallThatIsStillRunning() {
    jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
    worker.pollOnce();
    worker.pause();

    boolean idleWhileStuck = worker.awaitIdle(Duration.ofMillis(200));
    handler.release();
    boolean idleAfterRelease = worker.awaitIdle(Duration.ofSeconds(10));

    assertThat(idleWhileStuck).isFalse();
    assertThat(idleAfterRelease).isTrue();
  }

  private void enqueueSpacedJobs(int count) {
    for (int i = 0; i < count; i++) {
      jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
      clock.advance(Duration.ofSeconds(1));
    }
  }

  private int queuedUnattempted() {
    return jdbc.sql("select count(*) from jobs.job where status = 'queued' and attempts = 0")
        .query(Integer.class)
        .single();
  }

  /**
   * Blocks until released and swallows every interrupt, like a parser stuck in a loop. Once
   * released, later calls succeed at once.
   */
  private static final class StubbornJobHandler implements JobHandler {

    private final CountDownLatch released = new CountDownLatch(1);
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger calls = new AtomicInteger();

    void release() {
      released.countDown();
    }

    int running() {
      return running.get();
    }

    int calls() {
      return calls.get();
    }

    @Override
    public JobType type() {
      return JobType.EXTRACT;
    }

    @Override
    public JobOutcome handle(UUID documentId) {
      calls.incrementAndGet();
      running.incrementAndGet();
      try {
        awaitIgnoringInterrupts();
        return JobOutcome.success();
      } finally {
        running.decrementAndGet();
      }
    }

    private void awaitIgnoringInterrupts() {
      while (true) {
        try {
          released.await();
          return;
        } catch (InterruptedException ignored) {
          // Deliberately ignored: this handler models one that cannot be stopped.
        }
      }
    }
  }
}
