package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Runs the real background scheduler with a short poll interval and the system clock. */
@SpringBootTest(
    classes = CairnApplication.class,
    properties = {
      "cairn.jobs.worker-enabled=true",
      "cairn.jobs.poll-interval=50ms",
      "cairn.extract.handler-enabled=false"
    })
@Import({TestcontainersConfiguration.class, JobWorkerPauseIT.GateConfiguration.class})
class JobWorkerPauseIT {

  private static final Duration WAIT = Duration.ofSeconds(10);

  @Autowired private JobQueue jobs;
  @Autowired private GatedJobHandler handler;
  @Autowired private JdbcClient jdbc;
  @Autowired private JobRepository repository;

  @BeforeEach
  void cleanQueue() {
    jobs.pause();
    handler.open();
    assertThat(jobs.awaitIdle(WAIT)).isTrue();
    jdbc.sql("delete from jobs.job").update();
    handler.resetCalls();
    jobs.resume();
  }

  @AfterEach
  void releaseHandler() {
    handler.open();
  }

  @Test
  void schedulerRunsAQueuedJob() {
    UUID id = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());

    await().atMost(WAIT).until(() -> status(id) == JobStatus.DONE);
  }

  @Test
  void schedulerKeepsRunningAfterAHandlerThrowsAnError() {
    UUID failing = UUID.randomUUID();
    handler.throwFor(failing, new StackOverflowError());
    UUID a = jobs.enqueue(JobType.EXTRACT, failing);
    await()
        .atMost(WAIT)
        .until(() -> jobs.status(a).orElseThrow().lastErrorCode() == JobErrorCode.INTERNAL_ERROR);

    UUID b = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());

    await().atMost(WAIT).until(() -> status(b) == JobStatus.DONE);
    assertThat(status(a)).isEqualTo(JobStatus.QUEUED);
  }

  @Test
  void stoppingWhileAHandlerRunsLeavesOtherQueuedJobsUntouched() {
    jobs.pause();
    JobsProperties shortStop =
        new JobsProperties(
            Duration.ofMillis(50),
            Duration.ofMinutes(10),
            Duration.ofMinutes(5),
            2,
            Duration.ofMillis(200),
            true);
    JobWorker own =
        new JobWorker(
            repository, List.of(handler), new RetryPolicy(), Clock.systemUTC(), shortStop, "stop");
    JobScheduler scheduler = new JobScheduler(own, shortStop);
    handler.close();
    UUID a = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
    scheduler.start();
    await().atMost(WAIT).until(() -> handler.calls() == 1);
    UUID b = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
    UUID c = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());

    try {
      scheduler.stop();
    } finally {
      handler.open();
      own.close();
    }

    assertThat(handler.calls()).isEqualTo(1);
    assertThat(List.of(a, b, c))
        .allSatisfy(id -> {
          JobView view = jobs.status(id).orElseThrow();
          assertThat(view.status()).isEqualTo(JobStatus.QUEUED);
          assertThat(view.attempts()).isZero();
          assertThat(view.lastErrorCode()).isNull();
        });
  }

  @Test
  void pausedWorkerClaimsNoNewJob() {
    jobs.pause();

    UUID id = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());

    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(2))
        .until(() -> status(id) == JobStatus.QUEUED);
    assertThat(handler.calls()).isZero();
  }

  @Test
  void resumeRestartsClaiming() {
    jobs.pause();
    UUID id = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());

    jobs.resume();

    await().atMost(WAIT).until(() -> status(id) == JobStatus.DONE);
  }

  @Test
  void awaitIdleReturnsFalseWhileAJobIsStillRunning() {
    handler.close();
    jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
    await().atMost(WAIT).until(() -> handler.calls() == 1);
    jobs.pause();

    boolean idle = jobs.awaitIdle(Duration.ofMillis(200));

    assertThat(idle).isFalse();
  }

  @Test
  void awaitIdleReturnsTrueOnceTheRunningJobFinishes() {
    handler.close();
    UUID id = jobs.enqueue(JobType.EXTRACT, UUID.randomUUID());
    await().atMost(WAIT).until(() -> handler.calls() == 1);
    jobs.pause();

    handler.open();
    boolean idle = jobs.awaitIdle(WAIT);

    assertThat(idle).isTrue();
    assertThat(status(id)).isEqualTo(JobStatus.DONE);
  }

  @Test
  void awaitIdleReturnsTrueAtOnceWhenNothingRuns() {
    // A resumed worker counts each poll as in flight, so stop it first.
    jobs.pause();
    assertThat(jobs.awaitIdle(WAIT)).isTrue();

    boolean idle = jobs.awaitIdle(Duration.ZERO);

    assertThat(idle).isTrue();
  }

  private JobStatus status(UUID id) {
    return jobs.status(id).orElseThrow().status();
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class GateConfiguration {

    @Bean
    GatedJobHandler gatedJobHandler() {
      return new GatedJobHandler();
    }
  }

  /** Extract handler that blocks while its gate is closed. */
  static final class GatedJobHandler implements JobHandler {

    private final AtomicReference<CountDownLatch> gate =
        new AtomicReference<>(new CountDownLatch(0));
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<UUID> failFor = new AtomicReference<>();
    private final AtomicReference<Error> error = new AtomicReference<>();

    void close() {
      gate.set(new CountDownLatch(1));
    }

    void open() {
      gate.get().countDown();
    }

    void resetCalls() {
      calls.set(0);
      failFor.set(null);
    }

    void throwFor(UUID documentId, Error error) {
      failFor.set(documentId);
      this.error.set(error);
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
      if (documentId.equals(failFor.get())) {
        throw error.get();
      }
      try {
        if (!gate.get().await(30, TimeUnit.SECONDS)) {
          return JobOutcome.failure(JobErrorCode.PARSE_TIMEOUT);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return JobOutcome.failure(JobErrorCode.INTERNAL_ERROR);
      }
      return JobOutcome.success();
    }
  }
}
